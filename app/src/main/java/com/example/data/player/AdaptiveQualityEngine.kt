package com.example.data.player

import com.example.model.AudioQualityTier
import com.example.model.Track
import kotlin.math.min

/**
 * Real-time stability and throughput snapshot computed from continuous proxy transfer sampling,
 * throughput variance/jitter, TTFB latency spikes, cellular signal-bar history, and rebuffer events.
 */
data class NetworkStabilitySnapshot(
    val transportType: NetworkType = NetworkType.WIFI,
    val isConnected: Boolean = true,
    val isMetered: Boolean = false,
    val sustainedThroughputKbps: Int = 15_000,
    val throughputJitterRatio: Float = 0f,
    val stabilityScore: Float = 1.0f, // 0.0 (severe instability) .. 1.0 (rock-solid)
    val recentRebufferCount: Int = 0,
    val signalLevel: Int = 4, // 0..4
    val isSignalMostlyWeak: Boolean = false,
    val isSurvivalModeActive: Boolean = false,
    val recommendedLookaheadTracks: Int = 2, // 3..5 in survival mode, 1..2 on steady high-tier
    val hasMeasuredSamples: Boolean = false
) {
    val isWifiOrEthernet: Boolean
        get() = transportType == NetworkType.WIFI || transportType == NetworkType.ETHERNET

    val isCellularOrMetered: Boolean
        get() = transportType == NetworkType.CELLULAR || (isMetered && !isWifiOrEthernet)
}

/**
 * Planned prefetch job emitted by the Two-Pass / Three-Pass Queue Prefetch Planner.
 */
data class QueuePrefetchDirective(
    val track: Track,
    val ratingKey: String,
    val queueOffset: Int, // 1 = immediate next, 2..5 = lookahead
    val targetTier: AudioQualityTier,
    val maxPrefetchBytes: Long, // <= 0L means download full track
    val isSurvivalPass: Boolean,
    val isQualityPromotion: Boolean
)

/**
 * Decision emitted by [AdaptiveAbrLadderController] during active playback.
 */
sealed class AbrSwitchDecision {
    data object Hold : AbrSwitchDecision()
    data class Upgrade(val targetTier: AudioQualityTier, val reason: String) : AbrSwitchDecision()
    data class Downgrade(val targetTier: AudioQualityTier, val reason: String) : AbrSwitchDecision()
}

/**
 * Pure, deterministic state machine governing uninterrupted, best-quality adaptive streaming:
 * 1. Transport-aware starting quality:
 *    - Unmetered Wi-Fi / Ethernet starts directly at [AudioQualityTier.ORIGINAL] unless Wi-Fi
 *      recently suffered a confirmed stall/step-down within [WIFI_DEGRADATION_MEMORY_MS].
 *    - Fresh Mobile Data / Metered sessions start at medium-high [AudioQualityTier.HIGH_192]
 *      (192 kbps Opus, clamped to any user Mobile Data Saver cap), and once real unthrottled
 *      throughput is measured, immediately jump to the exact highest sustainable tier on the next track.
 * 2. Zero-glitch quality transitions:
 *    - Quality upgrades are NEVER applied mid-song (avoiding Plex transcode offset frame-drift glitches).
 *      Instead, upgrades take effect cleanly at track boundaries while background prefetch prepares
 *      upcoming tracks at the optimal tier.
 *    - Mid-song intervention fires ONLY for emergency stall protection: when buffer is critically low
 *      and actively draining slower than playback (or actually rebuffering), buffer-fill velocity
 *      estimates the real link throughput and drops in ONE direct jump to the highest tier that
 *      buffers faster than playback (~1.35x headroom).
 * 3. Multi-pass queue prefetch planning:
 *    - Builds a 3–5 track compact survival cushion on weak cellular corridors.
 *    - Automatically promotes survival-cached upcoming tracks (+1..+3) back to [AudioQualityTier.ORIGINAL]
 *      when returning to Wi-Fi.
 */
class AdaptiveAbrLadderController(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val SWITCH_COOLDOWN_MS = 15_000L
        const val MIN_REMAINING_TRACK_MS_FOR_SWITCH = 15_000L
        const val MIN_POSITION_MS_FOR_DOWNGRADE = 8_000L

        const val EMERGENCY_DOWNGRADE_SUSTAIN_MS = 2_000L
        const val WIFI_DEGRADATION_MEMORY_MS = 60_000L

        const val EMERGENCY_BUFFER_FLOOR_MS = 5_000L
        const val URGENT_STARVATION_BUFFER_MS = 2_500L
        const val HEALTHY_BUFFER_CEILING_MS = 20_000L

        const val OPTIMAL_HEADROOM_MULTIPLIER = 1.35f
        const val CELLULAR_HEADROOM_MULTIPLIER = 1.45f
        const val UNSTABLE_CELLULAR_HEADROOM_MULTIPLIER = 1.75f
        const val WIFI_ORIGINAL_RECOVERY_MULTIPLIER = 1.45f

        const val WIFI_NEXT_TRACK_ORIGINAL_PREFIX_BYTES = 4L * 1024L * 1024L // 4 MB lossless head buffer
        const val WIFI_STRONG_NEXT_TRACK_PREFIX_BYTES = 6L * 1024L * 1024L // 6 MB deep lossless head buffer
        const val STEADY_SKIP_PREFIX_BYTES = 1280L * 1024L // 1.25 MB instant-skip cushion
    }

    private var lastSwitchTimeMs: Long = 0L
    private var downgradeConditionSinceMs: Long = 0L
    private var lastObservedBufferMs: Long = -1L
    private var lastObservedWallMs: Long = 0L
    private var lastWifiDegradationTimeMs: Long = 0L
    private var lastWifiSustainableTier: AudioQualityTier = AudioQualityTier.ORIGINAL
    private var lastTrackKey: String = ""
    private var midSongDowngradeCountForTrack: Int = 0

    /**
     * Smoothed ratio of buffer fill speed relative to playback consumption:
     * - >= 1.0f: buffering faster than or equal to playback (healthy)
     * - < 0.85f: buffer actively draining slower than playback
     */
    var currentBufferFillVelocity: Float = 1.0f
        private set

    fun onTrackChanged(ratingKey: String) {
        if (ratingKey != lastTrackKey) {
            lastTrackKey = ratingKey
            downgradeConditionSinceMs = 0L
            lastObservedBufferMs = -1L
            lastObservedWallMs = 0L
            currentBufferFillVelocity = 1.0f
            lastSwitchTimeMs = 0L
            midSongDowngradeCountForTrack = 0
        }
    }

    fun onSwitchCommitted(newTier: AudioQualityTier, snapshot: NetworkStabilitySnapshot) {
        val now = clockMs()
        lastSwitchTimeMs = now
        downgradeConditionSinceMs = 0L
        lastObservedBufferMs = -1L
        lastObservedWallMs = 0L
        currentBufferFillVelocity = 1.0f
        if (!newTier.isOriginal) {
            midSongDowngradeCountForTrack += 1
        }
        if (snapshot.isWifiOrEthernet && !newTier.isOriginal) {
            lastWifiDegradationTimeMs = now
            lastWifiSustainableTier = newTier
        } else if (snapshot.isWifiOrEthernet && newTier.isOriginal) {
            lastWifiDegradationTimeMs = 0L
            lastWifiSustainableTier = AudioQualityTier.ORIGINAL
        }
    }

    fun onSwitchAborted() {
        downgradeConditionSinceMs = clockMs()
    }

    /**
     * Resolves the maximum allowed quality tier given transport and user settings.
     */
    fun resolveMaxAllowedTier(
        snapshot: NetworkStabilitySnapshot,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean
    ): AudioQualityTier {
        if (bitPerfectActive && (!alwaysTranscodeOnMobileData || !snapshot.isCellularOrMetered)) {
            return AudioQualityTier.ORIGINAL
        }
        if (alwaysTranscodeOnMobileData && snapshot.isCellularOrMetered) {
            return AudioQualityTier.capFromMaxBitrateKbps(mobileDataMaxBitrateKbps)
        }
        if (!adaptiveStreamingEnabled) {
            return AudioQualityTier.ORIGINAL
        }
        return AudioQualityTier.ORIGINAL
    }

    /**
     * Resolves the optimal quality tier when starting a new remote track (applied cleanly at
     * track boundaries with zero mid-song glitch):
     * - Unmetered Wi-Fi / Ethernet: starts directly at [AudioQualityTier.ORIGINAL] unless Wi-Fi
     *   recently suffered a confirmed stall/step-down within [WIFI_DEGRADATION_MEMORY_MS] without
     *   subsequent throughput recovery.
     * - Mobile Data / Metered: fresh sessions start at medium-high [AudioQualityTier.HIGH_192]
     *   (192 kbps Opus, clamped to user Mobile Data Saver cap). Once real unthrottled samples
     *   arrive, jumps directly to the highest sustainable tier with ~1.45x headroom.
     */
    fun resolveInitialTierForNewTrack(
        snapshot: NetworkStabilitySnapshot,
        sourceBitrateKbps: Int,
        isLosslessSource: Boolean,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean,
        isAvailableOffline: Boolean
    ): AudioQualityTier {
        if (isAvailableOffline) return AudioQualityTier.ORIGINAL
        val cap = resolveMaxAllowedTier(
            snapshot = snapshot,
            alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = adaptiveStreamingEnabled,
            bitPerfectActive = bitPerfectActive
        )
        if (bitPerfectActive && cap == AudioQualityTier.ORIGINAL) return AudioQualityTier.ORIGINAL
        // When Adaptive Server-Side Transcoding is OFF, strictly honor the deterministic server policy:
        // Original direct play on Wi-Fi / unrestricted networks, or exact configured server-side bitrate cap
        // on Mobile Data when Automatic Server-Side Transcoding on Mobile Data is enabled.
        if (!adaptiveStreamingEnabled) {
            return cap
        }
        if (!snapshot.isConnected) return AudioQualityTier.SURVIVAL_64

        val now = clockMs()
        val effectiveSourceKbps = sourceBitrateKbps.coerceAtLeast(if (isLosslessSource) 950 else 320)

        // 1. Unmetered Wi-Fi / Ethernet: Original-first policy
        if (snapshot.isWifiOrEthernet && !snapshot.isMetered) {
            val wifiRecentlyDegraded = lastWifiDegradationTimeMs > 0L &&
                (now - lastWifiDegradationTimeMs) <= WIFI_DEGRADATION_MEMORY_MS

            // If throughput has clearly recovered above Original + headroom with zero recent rebuffers,
            // clear degradation memory immediately so the very next track resumes Original quality.
            val wifiRecovered = snapshot.hasMeasuredSamples &&
                snapshot.recentRebufferCount == 0 &&
                snapshot.sustainedThroughputKbps >= (effectiveSourceKbps * WIFI_ORIGINAL_RECOVERY_MULTIPLIER).toInt()
            if (wifiRecentlyDegraded && wifiRecovered) {
                lastWifiDegradationTimeMs = 0L
                lastWifiSustainableTier = AudioQualityTier.ORIGINAL
                return cap
            }

            val severelyCongestedWifi = snapshot.hasMeasuredSamples &&
                snapshot.recentRebufferCount >= 2 &&
                snapshot.sustainedThroughputKbps < (effectiveSourceKbps * 0.90f).toInt()

            if (!wifiRecentlyDegraded && !severelyCongestedWifi) {
                return cap
            }

            val sustainable = highestSustainableTierForSpeed(
                speedKbps = snapshot.sustainedThroughputKbps,
                stabilityScore = snapshot.stabilityScore,
                sourceBitrateKbps = effectiveSourceKbps,
                isLosslessSource = isLosslessSource,
                cap = cap,
                safetyMultiplier = OPTIMAL_HEADROOM_MULTIPLIER
            )
            return if (wifiRecentlyDegraded && !snapshot.hasMeasuredSamples) {
                minTier(lastWifiSustainableTier, cap)
            } else if (wifiRecentlyDegraded) {
                minTier(sustainable, cap)
            } else {
                sustainable
            }
        }

        // 2. Cellular / Metered network:
        // Extreme weak-signal / confirmed survival corridor
        if (snapshot.isSurvivalModeActive) {
            return minTier(
                if (snapshot.sustainedThroughputKbps < 220 || snapshot.signalLevel <= 0 || snapshot.recentRebufferCount >= 2) {
                    AudioQualityTier.SURVIVAL_64
                } else {
                    AudioQualityTier.LOW_96
                },
                cap
            )
        }

        // Fresh cellular session with no unthrottled samples yet: start at medium-high 192 kbps Opus
        // (respecting Mobile Data Saver cap and dropping to 128 kbps only on 1-bar signal).
        if (!snapshot.hasMeasuredSamples) {
            val defaultMobileStart = if (snapshot.signalLevel <= 1) {
                AudioQualityTier.BALANCED_128
            } else {
                AudioQualityTier.HIGH_192
            }
            return minTier(defaultMobileStart, cap)
        }

        // Measured cellular session: directly pick the highest tier that buffers safely faster than playback
        val cellularMultiplier = if (snapshot.stabilityScore < 0.70f) {
            UNSTABLE_CELLULAR_HEADROOM_MULTIPLIER
        } else {
            CELLULAR_HEADROOM_MULTIPLIER
        }
        return highestSustainableTierForSpeed(
            speedKbps = snapshot.sustainedThroughputKbps,
            stabilityScore = snapshot.stabilityScore,
            sourceBitrateKbps = effectiveSourceKbps,
            isLosslessSource = isLosslessSource,
            cap = cap,
            safetyMultiplier = cellularMultiplier
        )
    }

    /**
     * Evaluates mid-song buffer health using real-time buffer-fill velocity.
     *
     * Policy:
     * - NEVER emits [AbrSwitchDecision.Upgrade] mid-song (eliminates all mid-song upgrade glitches).
     *   Upgrades are applied cleanly at the next track boundary.
     * - Emits [AbrSwitchDecision.Downgrade] ONLY in genuine emergency stall / starvation conditions
     *   (buffer critically low < 5s and actively draining slower than playback, or an actual rebuffer
     *   stall occurs), stepping down in ONE direct jump to the highest tier that buffers faster than
     *   playback (~1.35x headroom).
     */
    fun evaluateMidSongTransition(
        activeTier: AudioQualityTier,
        isPlayingFromLocalCache: Boolean,
        isOfflineDownloaded: Boolean,
        positionMs: Long,
        durationMs: Long,
        bufferedAheadMs: Long,
        snapshot: NetworkStabilitySnapshot,
        sourceBitrateKbps: Int,
        isLosslessSource: Boolean,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean,
        isCurrentlyBuffering: Boolean = false
    ): AbrSwitchDecision {
        val now = clockMs()
        if (isOfflineDownloaded || bitPerfectActive || !snapshot.isConnected || isPlayingFromLocalCache) {
            resetTimers(bufferedAheadMs, now)
            return AbrSwitchDecision.Hold
        }
        if (!adaptiveStreamingEnabled) {
            resetTimers(bufferedAheadMs, now)
            return AbrSwitchDecision.Hold
        }
        // Never downgrade while a freshly started uncached track is still completing initial buffering.
        // Initial connection/buffering at position 0..8s is NOT a mid-song stall.
        if (positionMs < MIN_POSITION_MS_FOR_DOWNGRADE) {
            resetTimers(bufferedAheadMs, now)
            return AbrSwitchDecision.Hold
        }
        val remainingMs = if (durationMs > 0L) (durationMs - positionMs) else Long.MAX_VALUE
        if (remainingMs < MIN_REMAINING_TRACK_MS_FOR_SWITCH) {
            resetTimers(bufferedAheadMs, now)
            return AbrSwitchDecision.Hold
        }

        val cap = resolveMaxAllowedTier(
            snapshot = snapshot,
            alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = adaptiveStreamingEnabled,
            bitPerfectActive = bitPerfectActive
        )

        // Update buffer-fill velocity (ratio of download rate to playback consumption rate).
        // Ignore top-of-buffer sawtooth (>= 20s buffered) where ExoPlayer intentionally pauses fetches.
        val prevBuffer = lastObservedBufferMs
        val prevWall = lastObservedWallMs
        val deltaWallMs = if (prevWall > 0L) (now - prevWall) else 0L
        val bufferDropped = prevBuffer >= 0L && bufferedAheadMs + 400L < prevBuffer
        if (prevBuffer >= 0L && deltaWallMs in 500L..12_000L) {
            if (bufferedAheadMs >= HEALTHY_BUFFER_CEILING_MS && !isCurrentlyBuffering) {
                currentBufferFillVelocity = 1.5f
            } else {
                val deltaBufMs = bufferedAheadMs - prevBuffer
                val instantVelocity = (1.0f + (deltaBufMs.toFloat() / deltaWallMs.toFloat()))
                    .coerceIn(0.05f, 6.0f)
                currentBufferFillVelocity = ((currentBufferFillVelocity * 0.45f) + (instantVelocity * 0.55f))
                    .coerceIn(0.05f, 6.0f)
            }
        }
        lastObservedBufferMs = bufferedAheadMs
        lastObservedWallMs = now

        // Already at lowest survival rung — nothing lower to step down to, and never upgrade mid-song.
        if (activeTier == AudioQualityTier.SURVIVAL_64) {
            downgradeConditionSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        // Prevent repeated rate cycling on a single track:
        // On unmetered Wi-Fi/Ethernet, allow at most ONE emergency step-down per track and ONLY when
        // measured throughput is genuinely below the active stream's bitrate (never on healthy Wi-Fi!).
        val isUnmeteredWifi = snapshot.isWifiOrEthernet && !snapshot.isMetered
        if (isUnmeteredWifi && midSongDowngradeCountForTrack >= 1) {
            downgradeConditionSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        // Cooldown between consecutive emergency step-downs. Never bypass cooldown after a switch
        // has already been performed on this track so the player can never rapidly cycle transcode rates.
        val inCooldown = lastSwitchTimeMs > 0L && (now - lastSwitchTimeMs) < SWITCH_COOLDOWN_MS
        if (inCooldown) {
            return AbrSwitchDecision.Hold
        }

        val effectiveSourceKbps = sourceBitrateKbps.coerceAtLeast(if (isLosslessSource) 950 else 320)
        val activeBitrate = activeTier.effectiveBitrateKbps(effectiveSourceKbps).coerceAtLeast(64)
        val throughputRatio = snapshot.sustainedThroughputKbps.toFloat() / activeBitrate.toFloat()

        // On unmetered Wi-Fi, ignore transient buffering blips unless measured transfer samples
        // confirm the link truly cannot sustain the active bitrate.
        if (isUnmeteredWifi && (!snapshot.hasMeasuredSamples || throughputRatio >= 1.15f)) {
            downgradeConditionSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        // Detect genuine starvation: buffer is low AND draining slower than playback, OR actively rebuffering.
        val isActivelyDraining = bufferedAheadMs < HEALTHY_BUFFER_CEILING_MS &&
            (bufferDropped || currentBufferFillVelocity < 0.85f)
        val criticallyLowAndDraining = bufferedAheadMs in 1L until EMERGENCY_BUFFER_FLOOR_MS && isActivelyDraining
        val stallingNow = isCurrentlyBuffering &&
            bufferedAheadMs < EMERGENCY_BUFFER_FLOOR_MS + 1_000L &&
            (!isUnmeteredWifi || (snapshot.hasMeasuredSamples && throughputRatio < 1.0f))
        val recentStallWithLowBuffer = snapshot.recentRebufferCount >= 1 &&
            bufferedAheadMs < EMERGENCY_BUFFER_FLOOR_MS + 1_000L &&
            (isActivelyDraining || throughputRatio < 1.35f)
        val criticallyStarvingLowSpeed = bufferedAheadMs in 1L until URGENT_STARVATION_BUFFER_MS &&
            snapshot.hasMeasuredSamples &&
            throughputRatio < 1.15f

        val emergencyDetected = criticallyLowAndDraining ||
            stallingNow ||
            recentStallWithLowBuffer ||
            criticallyStarvingLowSpeed

        if (!emergencyDetected) {
            downgradeConditionSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        val urgentStarvation = (bufferedAheadMs in 1L until URGENT_STARVATION_BUFFER_MS && isActivelyDraining) ||
            (stallingNow && !isUnmeteredWifi) ||
            snapshot.recentRebufferCount >= 2

        if (downgradeConditionSinceMs == 0L) {
            downgradeConditionSinceMs = now
        }

        if (urgentStarvation || (now - downgradeConditionSinceMs) >= EMERGENCY_DOWNGRADE_SUSTAIN_MS) {
            // Estimate real effective bandwidth from both buffer-fill velocity and measured HTTP speed
            // so we jump directly in ONE step to the optimal tier that buffers faster than playback.
            val velocityEstKbps = if (currentBufferFillVelocity < 0.95f) {
                (activeBitrate * currentBufferFillVelocity.coerceIn(0.12f, 0.95f)).toInt().coerceAtLeast(48)
            } else {
                Int.MAX_VALUE
            }
            val effectiveSpeedKbps = when {
                snapshot.hasMeasuredSamples && velocityEstKbps < Int.MAX_VALUE ->
                    min(snapshot.sustainedThroughputKbps, velocityEstKbps)
                velocityEstKbps < Int.MAX_VALUE -> velocityEstKbps
                else -> snapshot.sustainedThroughputKbps
            }

            val safeLowerCap = minTier(activeTier.nextLower(), cap)
            val optimalTarget = highestSustainableTierForSpeed(
                speedKbps = effectiveSpeedKbps,
                stabilityScore = snapshot.stabilityScore,
                sourceBitrateKbps = effectiveSourceKbps,
                isLosslessSource = isLosslessSource,
                cap = safeLowerCap,
                safetyMultiplier = OPTIMAL_HEADROOM_MULTIPLIER
            )
            return AbrSwitchDecision.Downgrade(
                targetTier = optimalTarget,
                reason = "Emergency stall protection (buf=${bufferedAheadMs}ms, vel=${"%.2f".format(currentBufferFillVelocity)}x, est=${effectiveSpeedKbps}kbps)"
            )
        }

        return AbrSwitchDecision.Hold
    }

    /**
     * Multi-pass adaptive queue prefetch planner:
     * - Weak / Unstable Network (Survival Mode): prioritizes compact 64–96 kbps full survival copies
     *   for the next 3–5 upcoming tracks so playback rolls uninterrupted through dead zones.
     * - Good Cellular / Strong Wi-Fi:
     *   - Pass 1: Ensures immediate Track +1 has generous headroom at the exact optimal target tier
     *     (Original lossless prefix on Wi-Fi, or optimal transcode/Original on cellular).
     *   - Pass 2: Promotes any survival-only buffered upcoming tracks (+1..+3) up to Original / stronger tier.
     *   - Pass 3: Adds a fast-skip head cushion for Track +2 so skipping feels instantaneous.
     */
    fun buildQueuePrefetchPlan(
        upcomingTracks: List<Track>,
        existingCachedTierByKey: Map<String, AudioQualityTier?>,
        hasDirectPrefixByKey: Map<String, Boolean>,
        offlineKeys: Set<String>,
        snapshot: NetworkStabilitySnapshot,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean,
        desiredLookaheadTracks: Int = 0
    ): List<QueuePrefetchDirective> {
        if (!snapshot.isConnected || upcomingTracks.isEmpty()) return emptyList()

        val directives = mutableListOf<QueuePrefetchDirective>()
        val cap = resolveMaxAllowedTier(
            snapshot = snapshot,
            alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = adaptiveStreamingEnabled,
            bitPerfectActive = bitPerfectActive
        )

        // Survival mode: only when Adaptive Server-Side Transcoding is enabled (never force 64-96 kbps
        // survival transcodes when adaptive transcoding is off or Bit-Perfect is active).
        if (adaptiveStreamingEnabled && snapshot.isSurvivalModeActive && !bitPerfectActive) {
            val survivalTier = minTier(
                if (snapshot.sustainedThroughputKbps < 260 || snapshot.signalLevel <= 1 || snapshot.recentRebufferCount >= 2) {
                    AudioQualityTier.SURVIVAL_64
                } else {
                    AudioQualityTier.LOW_96
                },
                cap
            )
            val baseSurvivalCount = snapshot.recommendedLookaheadTracks.coerceIn(3, 5)
            val lookaheadCount = if (desiredLookaheadTracks > 0) {
                maxOf(baseSurvivalCount, desiredLookaheadTracks).coerceIn(3, 10)
            } else {
                baseSurvivalCount
            }
            for ((idx, track) in upcomingTracks.take(lookaheadCount).withIndex()) {
                val key = track.ratingKey.ifBlank { track.id }
                if (key.isBlank() || key in offlineKeys) continue
                val existingTier = existingCachedTierByKey[key]
                // Skip if we already have at least the survival tier (or higher) cached completely
                if (existingTier != null && existingTier.rank >= survivalTier.rank) continue
                directives.add(
                    QueuePrefetchDirective(
                        track = track,
                        ratingKey = key,
                        queueOffset = idx + 1,
                        targetTier = survivalTier,
                        maxPrefetchBytes = 0L, // Full compact survival copy (~1.2-1.8 MB) so dead zones never interrupt
                        isSurvivalPass = true,
                        isQualityPromotion = false
                    )
                )
            }
            return directives
        }

        // Healthy / Recovering network:
        // Determine optimal target tier for upcoming tracks (and promote any survival-cached tracks)
        val baseSteadyLookahead = snapshot.recommendedLookaheadTracks.coerceIn(2, 4)
        val steadyLookahead = if (desiredLookaheadTracks > 0) {
            desiredLookaheadTracks.coerceIn(2, 10)
        } else {
            baseSteadyLookahead
        }
        val steadyAllowedNonPromoCount = if (desiredLookaheadTracks > 0) {
            desiredLookaheadTracks.coerceIn(2, 10)
        } else {
            2
        }
        for ((idx, track) in upcomingTracks.take(steadyLookahead).withIndex()) {
            val key = track.ratingKey.ifBlank { track.id }
            if (key.isBlank() || key in offlineKeys) continue
            val isLossless = MusicPlayerManager.isLosslessTrack(track)
            val sourceKbps = parseEstimatedTrackBitrateKbps(track, isLossless)
            val targetTier = resolveInitialTierForNewTrack(
                snapshot = snapshot,
                sourceBitrateKbps = sourceKbps,
                isLosslessSource = isLossless,
                alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
                mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
                adaptiveStreamingEnabled = adaptiveStreamingEnabled,
                bitPerfectActive = bitPerfectActive,
                isAvailableOffline = false
            )

            val existingTier = existingCachedTierByKey[key]
            val hasDirectPrefix = hasDirectPrefixByKey[key] == true

            // Already cached at or above target tier
            if (existingTier != null && existingTier.rank >= targetTier.rank) continue
            // Immediate next or skip track already has an Original direct-play prefix when targeting Original
            if (targetTier.isOriginal && existingTier == null && hasDirectPrefix) continue

            val isPromotion = existingTier != null && targetTier.isHigherThan(existingTier)
            // Keep steady-network lookahead within configured predictive runway
            if (idx >= steadyAllowedNonPromoCount && !isPromotion && !snapshot.isSignalMostlyWeak) {
                continue
            }

            val prefetchBytes = when {
                !targetTier.isOriginal -> 0L // Complete transcoded Ogg file (cannot byte-range stitch transcodes cleanly)
                isPromotion -> 0L // Full Original download to atomically replace survival cache on Wi-Fi
                idx == 0 && snapshot.stabilityScore >= 0.75f && snapshot.sustainedThroughputKbps >= 6_000 ->
                    WIFI_STRONG_NEXT_TRACK_PREFIX_BYTES
                idx == 0 -> WIFI_NEXT_TRACK_ORIGINAL_PREFIX_BYTES
                else -> STEADY_SKIP_PREFIX_BYTES
            }

            directives.add(
                QueuePrefetchDirective(
                    track = track,
                    ratingKey = key,
                    queueOffset = idx + 1,
                    targetTier = targetTier,
                    maxPrefetchBytes = prefetchBytes,
                    isSurvivalPass = false,
                    isQualityPromotion = isPromotion
                )
            )
        }

        return directives
    }

    fun highestSustainableTierForSpeed(
        speedKbps: Int,
        stabilityScore: Float,
        sourceBitrateKbps: Int,
        isLosslessSource: Boolean,
        cap: AudioQualityTier,
        safetyMultiplier: Float
    ): AudioQualityTier {
        val stabilityPenalty = when {
            stabilityScore < 0.35f -> 1.45f
            stabilityScore < 0.55f -> 1.25f
            stabilityScore < 0.70f -> 1.10f
            else -> 1.0f
        }
        val effectiveMargin = safetyMultiplier * stabilityPenalty
        val candidates = AudioQualityTier.entries.filter { it.rank <= cap.rank }.reversed()
        for (tier in candidates) {
            val needed = (tier.effectiveBitrateKbps(
                sourceBitrateKbps = sourceBitrateKbps.coerceAtLeast(if (isLosslessSource) 950 else 320)
            ) * effectiveMargin).toInt()
            if (speedKbps >= needed) {
                return tier
            }
        }
        return AudioQualityTier.SURVIVAL_64
    }

    private fun resetTimers(bufferedAheadMs: Long, nowMs: Long) {
        downgradeConditionSinceMs = 0L
        lastObservedBufferMs = bufferedAheadMs
        lastObservedWallMs = nowMs
    }

    private fun minTier(a: AudioQualityTier, b: AudioQualityTier): AudioQualityTier =
        if (a.rank <= b.rank) a else b

    fun parseEstimatedTrackBitrateKbps(track: Track?, isLossless: Boolean): Int {
        if (track == null) return if (isLossless) 950 else 320
        val match = Regex("(\\d{2,5})\\s*kbps", RegexOption.IGNORE_CASE).find(track.bitrate)
        val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (parsed != null && parsed in 48..9999) return parsed
        return if (isLossless) 950 else 320
    }
}
