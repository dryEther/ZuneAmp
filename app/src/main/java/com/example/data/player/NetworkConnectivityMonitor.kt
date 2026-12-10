package com.example.data.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NetworkType(val label: String) {
    WIFI("Wi-Fi"),
    CELLULAR("Cellular"),
    ETHERNET("Ethernet"),
    OTHER("Other"),
    DISCONNECTED("Disconnected")
}

data class NetworkConnectivityState(
    val type: NetworkType = NetworkType.WIFI,
    val isMetered: Boolean = false,
    val isConnected: Boolean = true,
    val downstreamBandwidthKbps: Int = 0,
    val measuredThroughputKbps: Int = 0,
    val recentRebufferCount: Int = 0,
    val signalStrengthDbm: Int = Int.MIN_VALUE,
    val signalLevel: Int = 4, // 0 (None/Very Weak), 1 (Poor), 2 (Moderate), 3 (Good), 4 (Great)
    val isSignalMostlyWeak: Boolean = false,
    val weakSignalRatio: Float = 0f,
    val shouldBufferAggressively: Boolean = false
)

/**
 * Monitors network state transitions, cellular/non-Wi-Fi signal strength history,
 * and real-time HTTP streaming throughput.
 *
 * When not on Wi-Fi, tracks signal strength over a rolling sample window. If the signal has been
 * mostly weak (e.g., dead zones, highway/train transit, low bars), automatically activates
 * aggressive opportunistic buffering whenever the network becomes good (strong cellular signal
 * recovery or Wi-Fi connection).
 */
class NetworkConnectivityMonitor(private val context: Context) {

    companion object {
        private const val TAG = "NetworkConnectivity"
        private const val THROUGHPUT_STALE_MS = 10 * 60 * 1000L // 10 minutes
        private const val THROUGHPUT_HISTORY_WINDOW_SIZE = 12
        private const val SIGNAL_HISTORY_WINDOW_SIZE = 24
        private const val MIN_SAMPLES_FOR_MOSTLY_WEAK = 3
        private const val MOSTLY_WEAK_THRESHOLD_RATIO = 0.50f
        private const val WEAK_SIGNAL_PERSISTENCE_MS = 30 * 60 * 1000L // Remember weak signal history for 30 min so Wi-Fi/good-signal recovery buffers aggressively
        private const val TTFB_SPIKE_DECAY_MS = 90_000L
    }

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val telephonyManager =
        context.applicationContext.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager

    @Volatile
    private var measuredThroughputKbps: Int = 0

    @Volatile
    private var lastThroughputSampleTimeMs: Long = 0L

    @Volatile
    private var recentRebufferCount: Int = 0

    @Volatile
    private var lastRebufferTimeMs: Long = 0L

    @Volatile
    private var latestNonWifiSignalLevel: Int = 4

    @Volatile
    private var latestNonWifiSignalDbm: Int = Int.MIN_VALUE

    @Volatile
    private var lastMostlyWeakTimestampMs: Long = 0L

    @Volatile
    private var recentTtfbSpikeCount: Int = 0

    @Volatile
    private var lastTtfbSpikeTimeMs: Long = 0L

    // Rolling window of non-Wi-Fi signal levels (0..4) where <= 1 is weak
    private val nonWifiSignalLevelHistory = ArrayDeque<Int>(SIGNAL_HISTORY_WINDOW_SIZE)
    private val signalHistoryLock = Any()

    // Rolling window of measured transfer throughput samples (kbps) for stability/jitter scoring
    private val throughputSampleHistory = ArrayDeque<Int>(THROUGHPUT_HISTORY_WINDOW_SIZE)
    private val throughputHistoryLock = Any()

    private val _connectivityState = MutableStateFlow(queryCurrentNetworkState())
    val connectivityState: StateFlow<NetworkConnectivityState> = _connectivityState.asStateFlow()

    private val _stabilitySnapshot = MutableStateFlow(computeStabilitySnapshot(_connectivityState.value))
    val stabilitySnapshot: StateFlow<NetworkStabilitySnapshot> = _stabilitySnapshot.asStateFlow()

    var onNetworkSwitched: ((oldState: NetworkConnectivityState, newState: NetworkConnectivityState) -> Unit)? = null
    var onAdaptiveBitrateChanged: ((newBitrateKbps: Int, qualityLabel: String) -> Unit)? = null
    var onAggressiveBufferOpportunityChanged: ((shouldBufferAggressively: Boolean, state: NetworkConnectivityState) -> Unit)? = null
    var onStabilitySnapshotUpdated: ((snapshot: NetworkStabilitySnapshot) -> Unit)? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: android.telephony.PhoneStateListener? = null
    private var isRegistered = false

    init {
        registerCallback()
        registerSignalStrengthTracker()
    }

    /**
     * Maps raw dBm or OS signal value into a normalized 0..4 signal level:
     * 0 = Very Weak (<= -115 dBm), 1 = Weak (-114..-103 dBm), 2 = Moderate (-102..-93 dBm),
     * 3 = Good (-92..-83 dBm), 4 = Strong (>= -82 dBm).
     */
    fun classifySignalDbmToLevel(dbm: Int): Int {
        if (dbm == Int.MIN_VALUE || dbm == Int.MAX_VALUE) return 4
        return when {
            dbm in 0..4 -> dbm // Already a 0..4 bar level
            dbm <= -115 -> 0
            dbm <= -103 -> 1
            dbm <= -93 -> 2
            dbm <= -83 -> 3
            else -> 4
        }
    }

    /**
     * Records a non-Wi-Fi signal strength sample (level 0..4 and optional raw dBm).
     * Automatically ignored when currently connected to Wi-Fi or Ethernet unless [forceRecordNonWifi] is true.
     */
    fun recordNonWifiSignalSample(
        signalLevel: Int,
        signalDbm: Int = Int.MIN_VALUE,
        forceRecordNonWifi: Boolean = false
    ) {
        val currentType = _connectivityState.value.type
        if (!forceRecordNonWifi && (currentType == NetworkType.WIFI || currentType == NetworkType.ETHERNET)) {
            return
        }
        val clampedLevel = signalLevel.coerceIn(0, 4)
        latestNonWifiSignalLevel = clampedLevel
        if (signalDbm != Int.MIN_VALUE && signalDbm != Int.MAX_VALUE) {
            latestNonWifiSignalDbm = signalDbm
        }

        val wasAggressive = _connectivityState.value.shouldBufferAggressively
        synchronized(signalHistoryLock) {
            if (nonWifiSignalLevelHistory.size >= SIGNAL_HISTORY_WINDOW_SIZE) {
                nonWifiSignalLevelHistory.removeFirst()
            }
            nonWifiSignalLevelHistory.addLast(clampedLevel)
        }

        val updated = enrichWithSignalTelemetry(_connectivityState.value)
        _connectivityState.value = updated
        publishStabilitySnapshot(updated)
        if (updated.shouldBufferAggressively != wasAggressive) {
            onAggressiveBufferOpportunityChanged?.invoke(updated.shouldBufferAggressively, updated)
        }
    }

    private fun computeSignalHistoryMetrics(): Pair<Boolean, Float> {
        synchronized(signalHistoryLock) {
            val total = nonWifiSignalLevelHistory.size
            if (total == 0) {
                return false to 0f
            }
            val weakCount = nonWifiSignalLevelHistory.count { it <= 1 }
            val ratio = weakCount.toFloat() / total.toFloat()
            val mostlyWeakNow = total >= MIN_SAMPLES_FOR_MOSTLY_WEAK && ratio >= MOSTLY_WEAK_THRESHOLD_RATIO
            if (mostlyWeakNow) {
                lastMostlyWeakTimestampMs = System.currentTimeMillis()
            }
            val recentlyMostlyWeak = lastMostlyWeakTimestampMs > 0L &&
                (System.currentTimeMillis() - lastMostlyWeakTimestampMs) <= WEAK_SIGNAL_PERSISTENCE_MS &&
                ratio >= 0.35f
            return (mostlyWeakNow || recentlyMostlyWeak) to ratio
        }
    }

    /**
     * Determines whether the current network condition is "good" enough to opportunistically
     * fill deep audio buffers and prefetch upcoming tracks when the non-Wi-Fi signal history is mostly weak.
     */
    fun isNetworkCurrentlyGoodForBuffering(
        state: NetworkConnectivityState = _connectivityState.value,
        signalLevel: Int = latestNonWifiSignalLevel
    ): Boolean {
        if (!state.isConnected) return false
        val effectiveSpeed = resolveEffectiveNetworkSpeedKbps()
        if (state.type == NetworkType.WIFI || state.type == NetworkType.ETHERNET) {
            return effectiveSpeed >= 1200
        }
        // On Cellular / non-Wi-Fi: network is good when signal level is >= 3 (Good/Great)
        // OR when signal is at least Moderate (level >= 2) with healthy measured/link bandwidth (>= 1400 kbps)
        return (signalLevel >= 3 && effectiveSpeed >= 800) ||
            (signalLevel >= 2 && (measuredThroughputKbps >= 1400 || state.downstreamBandwidthKbps >= 2000))
    }

    private fun enrichWithSignalTelemetry(base: NetworkConnectivityState): NetworkConnectivityState {
        val (mostlyWeak, weakRatio) = computeSignalHistoryMetrics()
        val effectiveLevel = if (base.type == NetworkType.WIFI || base.type == NetworkType.ETHERNET) {
            4
        } else {
            latestNonWifiSignalLevel
        }
        val goodNow = isNetworkCurrentlyGoodForBuffering(base, effectiveLevel)
        val aggressive = mostlyWeak && goodNow
        return base.copy(
            measuredThroughputKbps = measuredThroughputKbps,
            recentRebufferCount = recentRebufferCount,
            signalStrengthDbm = latestNonWifiSignalDbm,
            signalLevel = effectiveLevel,
            isSignalMostlyWeak = mostlyWeak,
            weakSignalRatio = weakRatio,
            shouldBufferAggressively = aggressive
        )
    }

    private fun registerSignalStrengthTracker() {
        val tm = telephonyManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = object : android.telephony.TelephonyCallback(),
                    android.telephony.TelephonyCallback.SignalStrengthsListener {
                    override fun onSignalStrengthsChanged(signalStrength: android.telephony.SignalStrength) {
                        val level = signalStrength.level.coerceIn(0, 4)
                        val dbm = signalStrength.cellSignalStrengths.firstOrNull()?.dbm ?: Int.MIN_VALUE
                        recordNonWifiSignalSample(signalLevel = level, signalDbm = dbm)
                    }
                }
                tm.registerTelephonyCallback(context.mainExecutor, cb)
                telephonyCallback = cb
            } else {
                @Suppress("DEPRECATION")
                val listener = object : android.telephony.PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onSignalStrengthsChanged(signalStrength: android.telephony.SignalStrength?) {
                        if (signalStrength == null) return
                        val level = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            signalStrength.level.coerceIn(0, 4)
                        } else {
                            3
                        }
                        recordNonWifiSignalSample(signalLevel = level)
                    }
                }
                @Suppress("DEPRECATION")
                tm.listen(listener, android.telephony.PhoneStateListener.LISTEN_SIGNAL_STRENGTHS)
                legacyPhoneStateListener = listener
            }
        } catch (e: Exception) {
            Log.w(TAG, "Signal strength listener registration skipped: ${e.message}")
        }
    }

    /**
     * Synchronously re-queries Android's [ConnectivityManager] and updates [connectivityState]
     * so playback never acts on a stale disconnected snapshot after background/resume transitions.
     */
    fun refreshConnectivityNow(): NetworkConnectivityState {
        val fresh = queryCurrentNetworkState()
        _connectivityState.value = fresh
        publishStabilitySnapshot(fresh)
        return fresh
    }

    private fun queryCurrentNetworkState(): NetworkConnectivityState {
        val cm = connectivityManager ?: return NetworkConnectivityState(
            type = NetworkType.WIFI,
            isMetered = false,
            isConnected = true
        )
        return try {
            val activeNet = cm.activeNetwork
            if (activeNet == null) {
                NetworkConnectivityState(type = NetworkType.DISCONNECTED, isMetered = false, isConnected = false)
            } else {
                val caps = cm.getNetworkCapabilities(activeNet)
                resolveState(caps)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query initial network state", e)
            NetworkConnectivityState(type = NetworkType.WIFI, isMetered = false, isConnected = true)
        }
    }

    private fun resolveState(capabilities: NetworkCapabilities?): NetworkConnectivityState {
        if (capabilities == null) {
            return enrichWithSignalTelemetry(
                NetworkConnectivityState(type = NetworkType.DISCONNECTED, isMetered = false, isConnected = false)
            )
        }
        val hasWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val hasCellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val hasEthernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val hasVpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        // Treat active LAN Wi-Fi, Ethernet, and split-tunnel VPNs as reachable even if Android omits NET_CAPABILITY_INTERNET
        val isConnected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            hasWifi ||
            hasEthernet ||
            hasVpn
        val isMetered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            !hasWifi &&
            !hasEthernet
        val bandwidth = capabilities.linkDownstreamBandwidthKbps

        val type = when {
            hasWifi -> NetworkType.WIFI
            hasCellular -> NetworkType.CELLULAR
            hasEthernet -> NetworkType.ETHERNET
            hasVpn -> NetworkType.OTHER
            else -> if (isConnected) NetworkType.OTHER else NetworkType.DISCONNECTED
        }

        // Extract OS-reported signal strength when not on Wi-Fi
        if (type != NetworkType.WIFI && type != NetworkType.ETHERNET && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rawSignal = capabilities.signalStrength
            if (rawSignal != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && rawSignal != Int.MIN_VALUE) {
                val level = classifySignalDbmToLevel(rawSignal)
                latestNonWifiSignalDbm = rawSignal
                latestNonWifiSignalLevel = level
                synchronized(signalHistoryLock) {
                    if (nonWifiSignalLevelHistory.size >= SIGNAL_HISTORY_WINDOW_SIZE) {
                        nonWifiSignalLevelHistory.removeFirst()
                    }
                    nonWifiSignalLevelHistory.addLast(level)
                }
            } else if (bandwidth in 1..450) {
                // Weak downstream cellular link bandwidth also indicates weak non-Wi-Fi signal
                latestNonWifiSignalLevel = 1
                synchronized(signalHistoryLock) {
                    if (nonWifiSignalLevelHistory.size >= SIGNAL_HISTORY_WINDOW_SIZE) {
                        nonWifiSignalLevelHistory.removeFirst()
                    }
                    nonWifiSignalLevelHistory.addLast(1)
                }
            }
        }

        return enrichWithSignalTelemetry(
            NetworkConnectivityState(
                type = type,
                isMetered = isMetered,
                isConnected = isConnected,
                downstreamBandwidthKbps = bandwidth,
                measuredThroughputKbps = measuredThroughputKbps,
                recentRebufferCount = recentRebufferCount
            )
        )
    }

    private fun registerCallback() {
        val cm = connectivityManager ?: return
        try {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val caps = cm.getNetworkCapabilities(network)
                    updateState(resolveState(caps))
                }

                override fun onLost(network: Network) {
                    val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                    updateState(resolveState(caps))
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    updateState(resolveState(networkCapabilities))
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, callback)
            }
            networkCallback = callback
            isRegistered = true
            Log.i(TAG, "NetworkConnectivityMonitor registered successfully")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callback (expected in limited mock test environments)", e)
        }
    }

    private fun updateState(newState: NetworkConnectivityState) {
        val oldState = _connectivityState.value
        val wasAggressive = oldState.shouldBufferAggressively
        val transportChanged = oldState.type != newState.type ||
            oldState.isMetered != newState.isMetered ||
            oldState.isConnected != newState.isConnected
        if (transportChanged) {
            // Reset stale throughput history when switching transport interfaces
            measuredThroughputKbps = 0
            recentRebufferCount = 0
            recentTtfbSpikeCount = 0
            synchronized(throughputHistoryLock) {
                throughputSampleHistory.clear()
            }
            Log.i(TAG, "Network switched: ${oldState.type} -> ${newState.type} (metered=${newState.isMetered})")
        }
        val enriched = enrichWithSignalTelemetry(newState)
        _connectivityState.value = enriched
        publishStabilitySnapshot(enriched)
        if (transportChanged) {
            onNetworkSwitched?.invoke(oldState, enriched)
        }
        if (enriched.shouldBufferAggressively != wasAggressive) {
            onAggressiveBufferOpportunityChanged?.invoke(enriched.shouldBufferAggressively, enriched)
        }
    }

    /**
     * Records a real-world HTTP transfer throughput sample (from Plex stream or prefetch chunks).
     * Uses an asymmetric EWMA that reacts quickly to network drops and recovers conservatively.
     * Also infers non-Wi-Fi signal quality when OS radio dBm is unavailable.
     */
    fun recordTransferSample(bytesTransferred: Long, durationMs: Long) {
        if (bytesTransferred < 8 * 1024L || durationMs <= 0L) return
        val prevBitrate = resolveRecommendedAudioBitrateKbps(isLosslessSource = true)
        val wasAggressive = _connectivityState.value.shouldBufferAggressively
        val sampleKbps = ((bytesTransferred * 8L) / durationMs).toInt().coerceIn(32, 100_000)
        val current = measuredThroughputKbps
        val updated = when {
            current <= 0 -> sampleKbps
            sampleKbps < current -> ((current * 0.35f) + (sampleKbps * 0.65f)).toInt()
            else -> ((current * 0.70f) + (sampleKbps * 0.30f)).toInt()
        }.coerceIn(32, 100_000)

        measuredThroughputKbps = updated
        lastThroughputSampleTimeMs = System.currentTimeMillis()
        synchronized(throughputHistoryLock) {
            if (throughputSampleHistory.size >= THROUGHPUT_HISTORY_WINDOW_SIZE) {
                throughputSampleHistory.removeFirst()
            }
            throughputSampleHistory.addLast(sampleKbps)
        }
        // If sustained transfer is healthy (> 1200 kbps), decay past rebuffer & TTFB spike penalties
        if (sampleKbps >= 1200 && recentRebufferCount > 0) {
            recentRebufferCount = (recentRebufferCount - 1).coerceAtLeast(0)
        }
        if (sampleKbps >= 900 && recentTtfbSpikeCount > 0) {
            recentTtfbSpikeCount = (recentTtfbSpikeCount - 1).coerceAtLeast(0)
        }
        val curType = _connectivityState.value.type
        if (curType != NetworkType.WIFI && curType != NetworkType.ETHERNET) {
            val inferredLevel = when {
                sampleKbps < 220 -> 0
                sampleKbps < 480 -> 1
                sampleKbps < 1100 -> 2
                sampleKbps < 2400 -> 3
                else -> 4
            }
            if (latestNonWifiSignalDbm == Int.MIN_VALUE) {
                recordNonWifiSignalSample(signalLevel = inferredLevel)
            }
        }
        val enriched = enrichWithSignalTelemetry(_connectivityState.value)
        _connectivityState.value = enriched
        publishStabilitySnapshot(enriched)
        val nextBitrate = resolveRecommendedAudioBitrateKbps(isLosslessSource = true)
        if (nextBitrate != prevBitrate) {
            onAdaptiveBitrateChanged?.invoke(nextBitrate, getAdaptiveQualityLabel(nextBitrate, isOggTranscode = nextBitrate > 0))
        }
        if (enriched.shouldBufferAggressively != wasAggressive) {
            onAggressiveBufferOpportunityChanged?.invoke(enriched.shouldBufferAggressively, enriched)
        }
    }

    /**
     * Records a slow server response (high time-to-first-byte) or an ExoPlayer mid-stream rebuffer stall.
     * Immediately steps down the estimated network throughput so Plex Ogg transcoding downshifts
     * to a smaller bitrate stream, and logs a weak non-Wi-Fi signal event when not on Wi-Fi.
     */
    fun recordSlowResponseOrStall(ttfbMs: Long = 1500L, isRebufferStall: Boolean = false) {
        val prevBitrate = resolveRecommendedAudioBitrateKbps(isLosslessSource = true)
        val wasAggressive = _connectivityState.value.shouldBufferAggressively
        val now = System.currentTimeMillis()
        if (isRebufferStall) {
            recentRebufferCount = (recentRebufferCount + 1).coerceAtMost(5)
            lastRebufferTimeMs = now
        }
        if (ttfbMs >= 1500L) {
            recentTtfbSpikeCount = (recentTtfbSpikeCount + 1).coerceAtMost(5)
            lastTtfbSpikeTimeMs = now
        }
        val curState = _connectivityState.value
        val curType = curState.type
        val isUnmeteredWifiOrEth = (curType == NetworkType.WIFI || curType == NetworkType.ETHERNET) && !curState.isMetered
        if (curType != NetworkType.WIFI && curType != NetworkType.ETHERNET && (isRebufferStall || ttfbMs >= 2500L)) {
            recordNonWifiSignalSample(signalLevel = if (isRebufferStall) 0 else 1)
        }
        // On unmetered Wi-Fi/Ethernet, a single Plex NAS wake-up / transcode startup TTFB spike
        // (without an actual playback rebuffer stall) must NOT slash measuredThroughputKbps down
        // to survival rates. Only penalize throughput on confirmed rebuffer stalls or slow cellular/metered links.
        val penalizedThroughput = when {
            isRebufferStall && recentRebufferCount >= 3 -> 180
            isRebufferStall && recentRebufferCount == 2 -> 320
            isRebufferStall -> {
                val base = if (measuredThroughputKbps > 0) measuredThroughputKbps else 900
                (base * 0.50f).toInt().coerceIn(180, 650)
            }
            isUnmeteredWifiOrEth -> -1 // Record TTFB telemetry only; do not poison Wi-Fi throughput
            ttfbMs >= 3500L -> 240
            ttfbMs >= 2000L -> {
                val base = if (measuredThroughputKbps > 0) measuredThroughputKbps else 1100
                (base * 0.65f).toInt().coerceIn(260, 850)
            }
            else -> -1
        }
        if (penalizedThroughput > 0) {
            measuredThroughputKbps = penalizedThroughput
            lastThroughputSampleTimeMs = now
            synchronized(throughputHistoryLock) {
                if (throughputSampleHistory.size >= THROUGHPUT_HISTORY_WINDOW_SIZE) {
                    throughputSampleHistory.removeFirst()
                }
                throughputSampleHistory.addLast(penalizedThroughput)
            }
        }
        val enriched = enrichWithSignalTelemetry(_connectivityState.value)
        _connectivityState.value = enriched
        publishStabilitySnapshot(enriched)
        val nextBitrate = resolveRecommendedAudioBitrateKbps(isLosslessSource = true)
        if (nextBitrate != prevBitrate) {
            onAdaptiveBitrateChanged?.invoke(nextBitrate, getAdaptiveQualityLabel(nextBitrate, isOggTranscode = nextBitrate > 0))
        }
        if (enriched.shouldBufferAggressively != wasAggressive) {
            onAggressiveBufferOpportunityChanged?.invoke(enriched.shouldBufferAggressively, enriched)
        }
    }

    /**
     * Allows unit tests or diagnostics to inject a specific network state, signal level, and measured throughput.
     */
    fun overrideNetworkStateForTesting(
        type: NetworkType = _connectivityState.value.type,
        isMetered: Boolean = _connectivityState.value.isMetered,
        isConnected: Boolean = _connectivityState.value.isConnected,
        downstreamBandwidthKbps: Int = _connectivityState.value.downstreamBandwidthKbps,
        measuredKbps: Int = measuredThroughputKbps,
        rebufferCount: Int = recentRebufferCount,
        signalLevel: Int? = null,
        signalDbm: Int = latestNonWifiSignalDbm,
        clearSignalHistory: Boolean = false
    ) {
        val wasAggressive = _connectivityState.value.shouldBufferAggressively
        if (clearSignalHistory) {
            synchronized(signalHistoryLock) {
                nonWifiSignalLevelHistory.clear()
                lastMostlyWeakTimestampMs = 0L
            }
        }
        measuredThroughputKbps = measuredKbps
        lastThroughputSampleTimeMs = if (measuredKbps > 0) System.currentTimeMillis() else 0L
        recentRebufferCount = rebufferCount
        if (signalLevel != null) {
            latestNonWifiSignalLevel = signalLevel.coerceIn(0, 4)
            latestNonWifiSignalDbm = signalDbm
            if (type != NetworkType.WIFI && type != NetworkType.ETHERNET) {
                synchronized(signalHistoryLock) {
                    if (nonWifiSignalLevelHistory.size >= SIGNAL_HISTORY_WINDOW_SIZE) {
                        nonWifiSignalLevelHistory.removeFirst()
                    }
                    nonWifiSignalLevelHistory.addLast(latestNonWifiSignalLevel)
                }
            }
        }
        val base = NetworkConnectivityState(
            type = type,
            isMetered = isMetered,
            isConnected = isConnected,
            downstreamBandwidthKbps = downstreamBandwidthKbps,
            measuredThroughputKbps = measuredKbps,
            recentRebufferCount = rebufferCount
        )
        val enriched = enrichWithSignalTelemetry(base)
        _connectivityState.value = enriched
        publishStabilitySnapshot(enriched)
        if (enriched.shouldBufferAggressively != wasAggressive) {
            onAggressiveBufferOpportunityChanged?.invoke(enriched.shouldBufferAggressively, enriched)
        }
    }

    /**
     * Computes a normalized [NetworkStabilitySnapshot] combining sustained throughput, rolling
     * throughput variance (coefficient of variation / jitter), signal-bar quality, TTFB spikes,
     * and recent rebuffer stalls.
     */
    fun computeStabilitySnapshot(
        state: NetworkConnectivityState = _connectivityState.value
    ): NetworkStabilitySnapshot {
        val now = System.currentTimeMillis()
        if (recentTtfbSpikeCount > 0 && lastTtfbSpikeTimeMs > 0L && (now - lastTtfbSpikeTimeMs) > TTFB_SPIKE_DECAY_MS) {
            recentTtfbSpikeCount = 0
        }

        val samplesCopy = synchronized(throughputHistoryLock) { throughputSampleHistory.toList() }
        val hasMeasuredSamples = samplesCopy.isNotEmpty() || (measuredThroughputKbps > 0 && lastThroughputSampleTimeMs > 0L)
        val jitterRatio = if (samplesCopy.size >= 3) {
            val mean = samplesCopy.average().coerceAtLeast(1.0)
            val variance = samplesCopy.map { val d = it - mean; d * d }.average()
            (kotlin.math.sqrt(variance) / mean).toFloat().coerceIn(0f, 1.5f)
        } else {
            0f
        }

        val sustainedSpeed = resolveEffectiveNetworkSpeedKbps()

        var score = when {
            !state.isConnected -> 0.0f
            state.type == NetworkType.ETHERNET -> 0.96f
            state.type == NetworkType.WIFI && !state.isMetered -> 0.90f
            state.type == NetworkType.WIFI -> 0.78f
            else -> when (state.signalLevel) {
                4 -> 0.84f
                3 -> 0.74f
                2 -> 0.56f
                1 -> 0.34f
                else -> 0.18f
            }
        }

        // Penalize erratic throughput variance/jitter
        score -= (jitterRatio * 0.35f).coerceAtMost(0.35f)
        // Penalize recent rebuffer stalls & TTFB latency spikes
        score -= (recentRebufferCount * 0.16f).coerceAtMost(0.45f)
        score -= (recentTtfbSpikeCount * 0.08f).coerceAtMost(0.24f)
        // Penalize very slow sustained throughput
        if (state.isConnected && hasMeasuredSamples) {
            when {
                sustainedSpeed < 220 -> score -= 0.30f
                sustainedSpeed < 450 -> score -= 0.18f
                sustainedSpeed < 850 -> score -= 0.08f
                sustainedSpeed >= 3_500 && recentRebufferCount == 0 && jitterRatio < 0.25f -> score += 0.08f
            }
        }
        // Account for historically weak cellular transit corridor
        if (state.isSignalMostlyWeak && state.type == NetworkType.CELLULAR && state.signalLevel <= 2) {
            score -= 0.12f
        }
        val clampedScore = score.coerceIn(0f, 1f)

        val isUnmeteredWifiOrEth = (state.type == NetworkType.WIFI || state.type == NetworkType.ETHERNET) && !state.isMetered
        val isWeakOrUnstable = if (isUnmeteredWifiOrEth) {
            // On unmetered Wi-Fi / Ethernet, require confirmed congestion (repeated rebuffer stalls
            // or >= 3 sustained low-throughput samples) before entering 64-96 kbps Survival Mode.
            !state.isConnected ||
                recentRebufferCount >= 2 ||
                (samplesCopy.size >= 3 && sustainedSpeed < 350) ||
                (clampedScore < 0.40f && hasMeasuredSamples && sustainedSpeed < 450)
        } else {
            !state.isConnected ||
                clampedScore < 0.52f ||
                (state.type == NetworkType.CELLULAR && state.signalLevel <= 1) ||
                (hasMeasuredSamples && sustainedSpeed < 500) ||
                recentRebufferCount >= 2
        }

        val lookaheadTracks = when {
            !state.isConnected -> 0
            isWeakOrUnstable && (clampedScore < 0.35f || state.signalLevel <= 1 || recentRebufferCount >= 2 || state.isSignalMostlyWeak) -> 5
            isWeakOrUnstable -> 3
            state.shouldBufferAggressively -> 4
            state.type == NetworkType.CELLULAR -> 2
            else -> 2
        }

        return NetworkStabilitySnapshot(
            transportType = state.type,
            isConnected = state.isConnected,
            isMetered = state.isMetered,
            sustainedThroughputKbps = sustainedSpeed,
            throughputJitterRatio = jitterRatio,
            stabilityScore = clampedScore,
            recentRebufferCount = recentRebufferCount,
            signalLevel = state.signalLevel,
            isSignalMostlyWeak = state.isSignalMostlyWeak,
            isSurvivalModeActive = isWeakOrUnstable,
            recommendedLookaheadTracks = lookaheadTracks,
            hasMeasuredSamples = hasMeasuredSamples
        )
    }

    private fun publishStabilitySnapshot(state: NetworkConnectivityState) {
        val snap = computeStabilitySnapshot(state)
        _stabilitySnapshot.value = snap
        onStabilitySnapshotUpdated?.invoke(snap)
    }

    /**
     * Computes the effective usable network speed in kbps by combining real-world measured HTTP
     * throughput to the Plex server with OS link bandwidth and transport characteristics.
     */
    fun resolveEffectiveNetworkSpeedKbps(): Int {
        val state = _connectivityState.value
        if (!state.isConnected) return 120

        val now = System.currentTimeMillis()
        val hasFreshMeasured = measuredThroughputKbps > 0 &&
            (lastThroughputSampleTimeMs == 0L || (now - lastThroughputSampleTimeMs) <= THROUGHPUT_STALE_MS)
        val osBw = state.downstreamBandwidthKbps

        val baseSpeed = when {
            hasFreshMeasured && osBw > 0 -> minOf(measuredThroughputKbps, osBw)
            hasFreshMeasured -> measuredThroughputKbps
            state.type == NetworkType.ETHERNET -> if (osBw > 0) osBw else 25_000
            state.type == NetworkType.WIFI && !state.isMetered -> if (osBw > 0) osBw else 15_000
            state.type == NetworkType.WIFI -> if (osBw > 0) osBw else 3_000
            osBw in 1..2400 -> osBw
            state.type == NetworkType.CELLULAR -> when {
                osBw >= 25_000 && state.signalLevel >= 3 -> (osBw / 5).coerceIn(4_500, 15_000)
                osBw >= 8_000 && state.signalLevel >= 2 -> (osBw / 5).coerceIn(2_000, 6_000)
                osBw > 2_400 -> (osBw / 3).coerceIn(1_200, 3_500)
                state.signalLevel >= 3 -> 2_200
                else -> 950
            }
            state.isMetered -> if (osBw > 2_400) (osBw / 4).coerceIn(1_500, 6_000) else 1_100
            else -> if (osBw > 0) osBw else 10_000
        }

        return when {
            recentRebufferCount >= 3 -> minOf(baseSpeed, 200)
            recentRebufferCount == 2 -> minOf(baseSpeed, 380)
            recentRebufferCount == 1 -> minOf(baseSpeed, 750)
            else -> baseSpeed
        }
    }

    /**
     * Returns true when the active connection is Cellular / Mobile Data.
     */
    fun isOnMobileData(): Boolean {
        val state = _connectivityState.value
        return state.type == NetworkType.CELLULAR ||
            (state.isMetered && state.type != NetworkType.WIFI && state.type != NetworkType.ETHERNET)
    }

    /**
     * Resolves the recommended audio streaming bitrate (in kbps) based on real-time measured
     * network speed, link capabilities, rebuffer history, mobile data saver settings, and offline availability:
     * - If [isAvailableOffline] is true (track is downloaded or in local smart cache): returns `0`
     *   so the local file plays directly at full quality with zero mobile data usage.
     * - If [alwaysTranscodeOnMobileData] is true and [isOnMobileData] is true: always returns a
     *   transcoded Ogg bitrate capped at [mobileDataMaxBitrateKbps] (stepping down further if the
     *   cellular connection is very slow) to save mobile data.
     * - Otherwise returns `0` (Original Direct Stream — including native FLAC / lossless) whenever
     *   [bitPerfectActive] is true OR on Wi-Fi / Ethernet / fast internet (`>= 2400` kbps on unmetered
     *   Wi-Fi/Ethernet, or `>= 3500` kbps on any connection) with no recent rebuffers.
     */
    fun resolveRecommendedAudioBitrateKbps(
        isLosslessSource: Boolean = false,
        bitPerfectActive: Boolean = false,
        alwaysTranscodeOnMobileData: Boolean = false,
        mobileDataMaxBitrateKbps: Int = 128,
        isAvailableOffline: Boolean = false
    ): Int {
        if (isAvailableOffline) return 0

        val state = _connectivityState.value
        val onMobileData = isOnMobileData()
        val mobileCap = mobileDataMaxBitrateKbps.coerceIn(64, 320)

        if (alwaysTranscodeOnMobileData && onMobileData) {
            if (!state.isConnected) return minOf(64, mobileCap)
            val effectiveSpeed = resolveEffectiveNetworkSpeedKbps()
            val speedBasedRate = when {
                effectiveSpeed < 240 -> 64
                effectiveSpeed in 240..499 -> 96
                effectiveSpeed in 500..999 -> 128
                effectiveSpeed in 1000..1799 -> 192
                effectiveSpeed in 1800..2399 -> 256
                else -> 320
            }
            return minOf(mobileCap, speedBasedRate)
        }

        if (bitPerfectActive) return 0
        if (!state.isConnected) return 64

        val effectiveSpeed = resolveEffectiveNetworkSpeedKbps()
        val isUnmeteredWifiOrEthernet = !state.isMetered &&
            (state.type == NetworkType.WIFI || state.type == NetworkType.ETHERNET || state.type == NetworkType.OTHER)

        return when {
            effectiveSpeed < 240 -> 64
            effectiveSpeed in 240..499 -> 96
            effectiveSpeed in 500..999 -> 128
            effectiveSpeed in 1000..1799 -> 192
            effectiveSpeed in 1800..2399 -> if (isLosslessSource || state.isMetered || state.type == NetworkType.CELLULAR) 256 else 0
            effectiveSpeed in 2400..3499 -> {
                if (isUnmeteredWifiOrEthernet && recentRebufferCount == 0) {
                    // Fast enough on Wi-Fi/Ethernet (>= 2.4 Mbps) to direct-stream FLAC/Original natively
                    0
                } else if (isLosslessSource) {
                    320
                } else {
                    0
                }
            }
            else -> {
                // Fast connection (>= 3500 kbps): stream FLAC and all original formats directly (0)
                0
            }
        }
    }

    /**
     * Human-readable label for the active adaptive audio streaming quality.
     */
    fun getAdaptiveQualityLabel(
        recommendedBitrate: Int = resolveRecommendedAudioBitrateKbps(),
        isOggTranscode: Boolean = recommendedBitrate > 0,
        isAvailableOffline: Boolean = false
    ): String {
        val state = _connectivityState.value
        if (isAvailableOffline) {
            return "Offline Local (Zero Data)"
        }
        if (!isOggTranscode && recommendedBitrate == 0) {
            return "Original (${state.type.label})"
        }
        return when (recommendedBitrate) {
            0 -> "Original (${state.type.label})"
            320 -> "OGG 320 kbps High (${state.type.label})"
            256 -> "OGG 256 kbps Balanced (${state.type.label})"
            192 -> "OGG 192 kbps Adaptive (${state.type.label})"
            128 -> "OGG 128 kbps Smooth (${state.type.label})"
            96 -> "OGG 96 kbps Data Saver (${state.type.label})"
            else -> "OGG 64 kbps Slow-Net Saver (${state.type.label})"
        }
    }

    fun release() {
        val callback = networkCallback
        if (isRegistered && callback != null) {
            try {
                connectivityManager?.unregisterNetworkCallback(callback)
            } catch (e: Exception) {
                Log.w(TAG, "Error unregistering network callback", e)
            }
            networkCallback = null
            isRegistered = false
        }
        val tm = telephonyManager
        if (tm != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val cb = telephonyCallback as? android.telephony.TelephonyCallback
                    if (cb != null) {
                        tm.unregisterTelephonyCallback(cb)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val listener = legacyPhoneStateListener
                    if (listener != null) {
                        @Suppress("DEPRECATION")
                        tm.listen(listener, android.telephony.PhoneStateListener.LISTEN_NONE)
                    }
                }
            } catch (_: Exception) {}
            telephonyCallback = null
            legacyPhoneStateListener = null
        }
    }
}
