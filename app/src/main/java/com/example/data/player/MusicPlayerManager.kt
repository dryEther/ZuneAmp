package com.example.data.player

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import com.example.data.local.TrackListeningHabitEntity
import com.example.model.AbrTransitionPhase
import com.example.model.AbrTransitionState
import com.example.model.Album
import com.example.model.AtmosphereTransitionVariant
import com.example.model.AtmosphereType
import com.example.model.AudioQualityTier
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.data.sync.LocalSonicAnalysisWorker
import com.example.model.PlexSonicAnalysisStatus
import com.example.model.SonicEngineMode
import com.example.model.Track
import com.example.model.TrackBufferVisualState
import com.example.model.VisualizerMode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sin

/**
 * Robust MusicPlayerManager powered by AndroidX Media3 ExoPlayer with aggressive LoadControl
 * pre-buffering (250ms playback threshold, 60s max buffer, 30s back-buffer), app-focus connection
 * and audio warm-up, OkHttp-backed local proxy/cache, bit-perfect USB DAC routing, and Zune soundscapes.
 */
class MusicPlayerManager(private val context: Context) {

    private val playerScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    @Volatile
    private var exoPlayer: ExoPlayer? = null
    private var progressJob: Job? = null
    private var streamLoadJob: Job? = null
    private var preBufferJob: Job? = null
    @Volatile
    private var intendedPlayWhenReady: Boolean = false

    private inline fun runOnPlayerMainThread(crossinline block: () -> Unit) {
        val mainLooper = try { Looper.getMainLooper() } catch (_: Exception) { null }
        if (mainLooper == null || Looper.myLooper() == mainLooper) {
            block()
        } else {
            playerScope.launch {
                block()
            }
        }
    }

    private val httpClient: OkHttpClient = getSharedHttpClient()
    private val loopbackHttpClient: OkHttpClient = getLoopbackHttpClient()

    val audioCacheManager = PlexAudioCacheManager(context, httpClient)
    var onActiveServerHealed: ((healedUrl: String) -> Unit)? = null
    var onRequestServerRouteDiscovery: ((reason: String) -> Unit)? = null
    @Volatile
    private var lastRouteDiscoveryRequestMs: Long = 0L
    private var activeServerUrl: String = ""
    private var activeToken: String = ""
    private var activeMusicSectionId: String = ""
    private var candidateUrls: List<String> = emptyList()
    @Volatile
    private var sonicCapabilityState: com.example.model.PlexSonicCapabilityState =
        com.example.model.PlexSonicCapabilityState()
    private var plexSonicDataSourceProvider: (() -> PlexSonicDataSource?)? = null
    private var djFreezeOriginTrack: Track? = null
    private val djSessionUsedKeys = LinkedHashSet<String>()
    private val fallbackPlexApiClient by lazy { com.example.data.remote.PlexApiClient() }

    /**
     * Aggressive LoadControl mirroring Spotify and Plexamp low-latency streaming:
     * - bufferForPlaybackMs = 250ms: Starts rendering audio decoders in ~0.25s rather than 2.5s+
     * - bufferForPlaybackAfterRebufferMs = 1,000ms: Rapid resumption upon network blips
     * - minBufferMs = 15,000ms: Keeps 15s in memory ahead of read head
     * - maxBufferMs = 60,000ms: Sustained deep buffer for train / tunnel / packet loss resilience
     * - backBufferDurationMs = 30,000ms: Retains 30s in memory for instantaneous zero-latency rewinds
     */
    val adaptiveLoadControl = AdaptiveTransitLoadControl()
    val networkMonitor = NetworkConnectivityMonitor(context)
    val abrController = AdaptiveAbrLadderController()

    private val okHttpDataSourceFactory = OkHttpDataSource.Factory(loopbackHttpClient)
        .setUserAgent("Zune-Plexamp/1.0 (Android)")

    private val dataSourceFactory = DefaultDataSource.Factory(context, okHttpDataSourceFactory)

    private val extractorsFactory = DefaultExtractorsFactory()
        .setConstantBitrateSeekingEnabled(true)
        .setConstantBitrateSeekingAlwaysEnabled(true)

    private val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)

    val parametricEqDspController = ParametricEqDspController()

    private val seamlessAbrCoordinator = SeamlessAbrHandoffCoordinator(
        context = context,
        scope = playerScope,
        mediaSourceFactory = mediaSourceFactory,
        parametricEqDspController = parametricEqDspController
    )

    private var primaryPlayerListener: Player.Listener? = null
    @Volatile
    private var activePlayingTier: AudioQualityTier = AudioQualityTier.ORIGINAL
    @Volatile
    private var isPlayingFromLocalCacheFile: Boolean = false
    @Volatile
    private var lastAbrEvaluationRealtimeMs: Long = 0L
    @Volatile
    private var hasTrackStartedPlayback: Boolean = false
    @Volatile
    var isOfflineModeForced: Boolean = false
        private set
    var onOfflinePlaybackBlocked: ((Track?) -> Unit)? = null

    fun setOfflineModeForced(enabled: Boolean) {
        isOfflineModeForced = enabled
        if (enabled) {
            preBufferJob?.cancel()
            preBufferJob = null
            prefetchPlanJob?.cancel()
            prefetchPlanJob = null
            pendingResumeOnNetworkRestore = false
            val activeKey = _playbackState.value.currentTrack?.let { it.ratingKey.ifBlank { it.id } }.orEmpty()
            playerScope.launch(Dispatchers.IO) {
                audioCacheManager.cancelAllPrefetchesExcept(activeKey)
            }
        }
        refreshQueueBufferStates()
    }

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    init {
        ensureServerCredentialsLoaded()

        audioCacheManager.onCandidateRouteRecovered = { healedUrl ->
            val normalizedOrigin = com.example.data.remote.PlexApiClient.normalizeServerUrl(healedUrl)
            if (normalizedOrigin.isNotBlank() && normalizedOrigin != activeServerUrl) {
                activeServerUrl = normalizedOrigin
                PlaybackDiagnosticsLog.updateEnvironment(activeServerUrl = normalizedOrigin)
                onActiveServerHealed?.invoke(normalizedOrigin)
            }
        }
        audioCacheManager.onResolveFreshStreamUrl = { key ->
            resolveDirectPartUrlByRatingKey(key)?.also { resolved ->
                onStreamUrlResolved?.invoke(key, resolved)
            }
        }
        audioCacheManager.onTransferBandwidthSample = { bytesTransferred, durationMs ->
            networkMonitor.recordTransferSample(bytesTransferred, durationMs)
        }
        audioCacheManager.onSlowStreamDetected = { ttfbMs ->
            networkMonitor.recordSlowResponseOrStall(ttfbMs = ttfbMs, isRebufferStall = false)
        }
        audioCacheManager.shouldYieldBackgroundPrefetch = {
            val state = _playbackState.value
            val buffered = maxOf(state.bufferedAheadMs, adaptiveLoadControl.lastObservedBufferedDurationMs)
            state.isPlaying && !isPlayingFromLocalCacheFile && buffered in 1L..16_000L
        }
        audioCacheManager.onCacheStateChanged = {
            refreshQueueBufferStates()
        }

        networkMonitor.onNetworkSwitched = { oldState, newState ->
            handleNetworkSwitch(oldState, newState)
        }
        networkMonitor.onStabilitySnapshotUpdated = { snapshot ->
            val prevSurvival = _playbackState.value.isSurvivalBufferingActive
            val netState = networkMonitor.connectivityState.value
            adaptiveLoadControl.updateFromStability(snapshot, netState.shouldBufferAggressively)
            _playbackState.update {
                it.copy(
                    networkStabilityScore = snapshot.stabilityScore,
                    isSurvivalBufferingActive = snapshot.isSurvivalModeActive,
                    isTransitBufferingActive = snapshot.isCellularOrMetered ||
                        snapshot.isSurvivalModeActive ||
                        netState.shouldBufferAggressively
                )
            }
            if (snapshot.isSurvivalModeActive && !prevSurvival && _playbackState.value.queue.isNotEmpty()) {
                Log.i(
                    "MusicPlayerManager",
                    "Network instability detected (score=${"%.2f".format(snapshot.stabilityScore)}, speed=${snapshot.sustainedThroughputKbps}kbps). Launching multi-track survival lookahead..."
                )
                prefetchNextTrackInQueue(maxLookahead = snapshot.recommendedLookaheadTracks)
            }
        }
        networkMonitor.onAdaptiveBitrateChanged = { _, _ ->
            val track = _playbackState.value.currentTrack
            if (!currentSettings.adaptiveAudioStreamingEnabled || isPlayingFromLocalCacheFile) {
                val fixedTier = if (isPlayingFromLocalCacheFile) activePlayingTier else resolveTargetTierForTrack(track)
                val fixedLabel = resolveQualityLabelForTrack(track, fixedTier.bitrateKbps)
                _playbackState.update {
                    it.copy(
                        effectiveAudioBitrateKbps = fixedTier.bitrateKbps,
                        adaptiveAudioQualityLabel = fixedLabel
                    )
                }
            } else {
                // Keep live quality display aligned with the actual playing stream tier while playing,
                // so a background throughput sample never falsely flips an active Original stream into transcode mode.
                val displayBitrate = if (_playbackState.value.isPlaying && activePlayingTier.isOriginal && !networkMonitor.isOnMobileData()) {
                    0
                } else {
                    resolveTargetBitrateForTrack(track)
                }
                val label = resolveQualityLabelForTrack(track, displayBitrate)
                _playbackState.update {
                    it.copy(
                        effectiveAudioBitrateKbps = displayBitrate,
                        adaptiveAudioQualityLabel = label
                    )
                }
            }
        }
        networkMonitor.onAggressiveBufferOpportunityChanged = { shouldBufferAggressively, netState ->
            val snap = networkMonitor.computeStabilitySnapshot(netState)
            adaptiveLoadControl.updateFromStability(snap, shouldBufferAggressively)
            _playbackState.update {
                it.copy(
                    isTransitBufferingActive = shouldBufferAggressively || netState.type == NetworkType.CELLULAR || netState.isMetered,
                    networkStabilityScore = snap.stabilityScore,
                    isSurvivalBufferingActive = snap.isSurvivalModeActive
                )
            }
            if (shouldBufferAggressively) {
                Log.i(
                    "MusicPlayerManager",
                    "Signal history mostly weak (${(netState.weakSignalRatio * 100).toInt()}% weak) and network is now good (level=${netState.signalLevel}); buffering aggressively!"
                )
                prefetchNextTrackInQueue(maxLookahead = 5)
            }
        }

        val currentNet = networkMonitor.connectivityState.value
        val initialSnap = networkMonitor.computeStabilitySnapshot(currentNet)
        val isTransit = currentNet.type == NetworkType.CELLULAR || currentNet.isMetered
        adaptiveLoadControl.updateFromStability(initialSnap, currentNet.shouldBufferAggressively)
        PlaybackDiagnosticsLog.updateEnvironment(
            networkLabel = currentNet.type.label,
            activeServerUrl = activeServerUrl.takeIf { it.isNotBlank() }
        )
        _playbackState.update {
            it.copy(
                networkType = currentNet.type.label,
                isTransitBufferingActive = isTransit || currentNet.shouldBufferAggressively || initialSnap.isSurvivalModeActive,
                networkStabilityScore = initialSnap.stabilityScore,
                isSurvivalBufferingActive = initialSnap.isSurvivalModeActive
            )
        }
    }

    private fun ensureServerCredentialsLoaded() {
        if (activeServerUrl.isNotBlank() && activeToken.isNotBlank() && candidateUrls.isNotEmpty()) return
        try {
            val storage = com.example.data.local.PlexServerStorage(context)
            val activeServer = storage.getActiveServer() ?: return
            if (activeServerUrl.isBlank()) {
                activeServerUrl = com.example.data.remote.PlexApiClient.normalizeServerUrl(activeServer.serverUrl)
            }
            if (activeToken.isBlank()) {
                activeToken = activeServer.token.trim()
            }
            if (candidateUrls.isEmpty()) {
                val persistedForActive = storage.getCandidateUrls(activeServer.id)
                val allServers = storage.getAllServers().map { it.serverUrl }
                candidateUrls = (persistedForActive + allServers)
                    .map { com.example.data.remote.PlexApiClient.normalizeServerUrl(it) }
                    .filter { it.isNotBlank() }
                    .distinct()
            }
            if (activeServerUrl.isNotBlank()) {
                PlaybackDiagnosticsLog.updateEnvironment(activeServerUrl = activeServerUrl)
            }
        } catch (_: Exception) {}
    }

    fun updateActiveServer(serverUrl: String, token: String, candidates: List<String> = emptyList()) {
        val normalized = com.example.data.remote.PlexApiClient.normalizeServerUrl(serverUrl)
        activeServerUrl = normalized
        activeToken = token.trim()
        val mergedCandidates = (listOf(normalized) + candidates)
            .map { com.example.data.remote.PlexApiClient.normalizeServerUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()
        candidateUrls = mergedCandidates
        PlaybackDiagnosticsLog.updateEnvironment(activeServerUrl = normalized)
        PlaybackDiagnosticsLog.record(
            DiagnosticCategory.ROUTE,
            "Active server updated: ${PlaybackDiagnosticsLog.classifyServerRouteType(normalized)} (${PlaybackDiagnosticsLog.extractSafeHost(normalized)}), ${mergedCandidates.size} route(s)"
        )
    }

    fun configureSonicGuestDj(
        sectionId: String,
        dataSourceProvider: (() -> PlexSonicDataSource?)? = null
    ) {
        if (sectionId.isNotBlank()) {
            activeMusicSectionId = sectionId.trim()
        }
        if (dataSourceProvider != null) {
            plexSonicDataSourceProvider = dataSourceProvider
        }
    }

    fun updateSonicCapability(state: com.example.model.PlexSonicCapabilityState) {
        sonicCapabilityState = state
        val shouldForceDjOff = !state.isGuestDjEnabled && currentSettings.djMode != DjMode.OFF
        if (shouldForceDjOff) {
            djQueueJob?.cancel()
            autoRefillJob?.cancel()
            currentSettings = currentSettings.copy(djMode = DjMode.OFF)
            djFreezeOriginTrack = null
            djSessionUsedKeys.clear()
        }
        _playbackState.update { cur ->
            cur.copy(
                sonicAnalysisStatus = if (state.isGuestDjEnabled) PlexSonicAnalysisStatus.ENABLED else state.status,
                sonicAnalysisMessage = state.detailMessage,
                djMode = if (shouldForceDjOff) DjMode.OFF else cur.djMode,
                smartShuffleSummary = if (shouldForceDjOff) "" else cur.smartShuffleSummary
            )
        }
        if (shouldForceDjOff && (_playbackState.value.queue.isNotEmpty() || originalQueue.isNotEmpty())) {
            reapplyActiveShuffleQueueAsync()
        }
    }

    private fun resolveActiveSonicDataSource(): PlexSonicDataSource? {
        plexSonicDataSourceProvider?.invoke()?.let { return it }
        if (activeServerUrl.isBlank() || activeToken.isBlank()) return null
        return PlexApiSonicDataSource(
            plexApiClient = fallbackPlexApiClient,
            serverUrl = activeServerUrl,
            token = activeToken,
            sectionId = activeMusicSectionId
        )
    }

    private fun requestServerRouteDiscoveryIfNeeded(reason: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRouteDiscoveryRequestMs < 12_000L) return
        lastRouteDiscoveryRequestMs = now
        PlaybackDiagnosticsLog.record(
            DiagnosticCategory.ROUTE,
            "Requesting plex.tv remote route discovery ($reason)"
        )
        onRequestServerRouteDiscovery?.invoke(reason)
    }

    /**
     * Resolves the best server base URL for the current network transport.
     * On Cellular/Mobile Data, if [activeServerUrl] is a local LAN address (including dashed
     * `.plex.direct` LAN hostnames like `192-168-1-50.<id>.plex.direct`), immediately promotes
     * a known Remote WAN (or Plex Relay) candidate — or triggers `plex.tv` discovery if none is saved.
     */
    private fun resolveEffectiveServerUrl(): String {
        ensureServerCredentialsLoaded()
        val current = com.example.data.remote.PlexApiClient.normalizeServerUrl(activeServerUrl)
        val isOnCellular = networkMonitor.isOnMobileData()
        if (isOnCellular && current.isNotBlank() && isLocalLanAddress(current)) {
            val nonLanCandidates = candidateUrls.filter { it.isNotBlank() && !isLocalLanAddress(it) }
            val preferredExternal = nonLanCandidates.firstOrNull { !PlaybackDiagnosticsLog.isPlexRelayUrl(it) }
                ?: nonLanCandidates.firstOrNull()
            if (!preferredExternal.isNullOrBlank()) {
                val normalizedExt = com.example.data.remote.PlexApiClient.normalizeServerUrl(preferredExternal)
                if (normalizedExt.isNotBlank() && !normalizedExt.equals(current, ignoreCase = true)) {
                    Log.i(
                        "MusicPlayerManager",
                        "On Mobile Data: promoting remote route ${PlaybackDiagnosticsLog.extractSafeHost(normalizedExt)} over LAN ${PlaybackDiagnosticsLog.extractSafeHost(current)}"
                    )
                    activeServerUrl = normalizedExt
                    PlaybackDiagnosticsLog.updateEnvironment(activeServerUrl = normalizedExt)
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.ROUTE,
                        "Auto-switched from LAN to ${PlaybackDiagnosticsLog.classifyServerRouteType(normalizedExt)} (${PlaybackDiagnosticsLog.extractSafeHost(normalizedExt)}) for Mobile Data"
                    )
                    onActiveServerHealed?.invoke(normalizedExt)
                    return normalizedExt
                }
            } else {
                requestServerRouteDiscoveryIfNeeded("lan_route_on_cellular")
            }
        }
        return current
    }

    fun clearPlaybackErrorBanner() {
        _playbackState.update { if (it.playbackErrorBanner.isBlank()) it else it.copy(playbackErrorBanner = "") }
    }

    /**
     * Called by ViewModel after `plex.tv` route discovery heals the active server URL on cellular/Wi-Fi.
     * Automatically restarts playback if the active track stalled or failed waiting for a reachable route.
     */
    fun retryActiveTrackAfterRouteHeal() {
        runOnPlayerMainThread {
            val state = _playbackState.value
            val track = state.currentTrack ?: return@runOnPlayerMainThread
            val isStuckOrFailed = !state.isPlaying ||
                state.isBuffering ||
                state.playbackErrorBanner.isNotBlank() ||
                pendingResumeOnNetworkRestore
            if (!isStuckOrFailed) return@runOnPlayerMainThread

            fallbackAttemptCount = 0
            consecutiveTrackFailureCount = 0
            pendingResumeOnNetworkRestore = false
            _playbackState.update { it.copy(playbackErrorBanner = "", isBuffering = true) }
            PlaybackDiagnosticsLog.record(
                DiagnosticCategory.PLAYER,
                "Retrying '${track.title}' on healed server route"
            )
            loadAndStart(
                url = getPlayableUrl(track),
                isFallback = false,
                startPositionMs = state.positionMs,
                autoPlay = true
            )
        }
    }



    private var originalQueue: List<Track> = emptyList()
    private var libraryCatalog: List<Track> = emptyList()
    @Volatile
    private var libraryIndexByKey: Map<String, Track> = emptyMap()
    @Volatile
    private var cachedCatalogIndex: LibraryCatalogIndex? = null
    @Volatile
    private var activeMixSession: MixSessionState? = null
    private var djQueueJob: Job? = null
    private var autoRefillJob: Job? = null
    private var playTrackPrepareJob: Job? = null
    private var queueBufferStatesJob: Job? = null
    private var catalogCacheWriteJob: Job? = null
    private val playRequestSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private var listeningHabitsMap: Map<String, TrackListeningHabitEntity> = emptyMap()
    private var currentAttemptUrl: String? = null
    private var fallbackAttemptCount: Int = 0
    private var codecReclaimRetryCount: Int = 0
    private var isNaturalCompletion: Boolean = false
    var onStreamUrlResolved: ((ratingKey: String, directUrl: String) -> Unit)? = null
    var onTrackStarted: ((Track) -> Unit)? = null
    var onTrackSkipped: ((track: Track, listenedMs: Long) -> Unit)? = null
    var onTrackCompleted: ((track: Track, listenedMs: Long) -> Unit)? = null
    var onRemoteToggleFavorite: ((Track) -> Unit)? = null
    var onPlaybackModesChanged: ((shuffle: Boolean, repeatMode: RepeatMode) -> Unit)? = null
    var onDjQueuePopulated: ((djMode: DjMode, queue: List<Track>, summary: String) -> Unit)? = null

    val persistentClientIdentifier: String by lazy {
        com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context)
    }

    /**
     * Single persistent Plex media session identifier reused across all track changes, transcode
     * streams, and metadata fetches so the Plex server reuses a single playback session without
     * repetitive session handshakes.
     */
    val persistentMediaSessionId: String by lazy {
        com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context)
    }

    private val transcodeSessionSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private var bufferingWatchdogJob: Job? = null
    private var prefetchPlanJob: Job? = null
    private var fallbackRecoveryJob: Job? = null
    @Volatile
    private var isTransitioningMediaItem: Boolean = false
    @Volatile
    private var pendingResumeOnNetworkRestore: Boolean = false
    @Volatile
    private var consecutiveTrackFailureCount: Int = 0

    private fun safeQueryParam(uri: Uri?, name: String): String? {
        if (uri == null || !uri.isHierarchical) return null
        return try {
            uri.getQueryParameter(name)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun safeHeaderValue(raw: String?, fallback: String = ""): String {
        val cleaned = raw
            ?.trim()
            ?.filter { it == '\t' || it in '\u0020'..'\u007e' }
            .orEmpty()
        return cleaned.ifEmpty { fallback }
    }

    /**
     * Generates a Plex transcoder session identifier scoped by [scopeTag] (e.g. `play`, `pf`, `abr`, `rec`)
     * while keeping [persistentMediaSessionId] as its prefix so Plex never confuses background prefetches,
     * standby ABR decks, or fallback retries with the active live playback session.
     */
    internal fun allocateScopedPlexSessionId(scopeTag: String? = null): String {
        val baseSession = persistentMediaSessionId
            .trim()
            .ifBlank { com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID }
        val cleanScope = scopeTag
            ?.trim()
            ?.replace(Regex("[^a-zA-Z0-9_-]"), "")
            ?.takeIf { it.isNotBlank() }
            ?: return baseSession
        return "${baseSession}_${cleanScope}_${transcodeSessionSeq.incrementAndGet()}"
    }

    /**
     * Stamps a fresh scoped Plex transcoder session ID onto a `/music/:/transcode/` URL so each
     * live track load, retry, or ABR switch gets a clean transcoder slot on Plex Media Server.
     */
    internal fun withFreshTranscodeSession(url: String, scopeTag: String): String {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || !cleanUrl.contains("/music/:/transcode/", ignoreCase = true)) return cleanUrl
        val scopedId = allocateScopedPlexSessionId(scopeTag)
        var updated = if (cleanUrl.contains("session=")) {
            cleanUrl.replace(Regex("session=[^&]+"), "session=$scopedId")
        } else {
            val sep = if (cleanUrl.contains("?")) "&" else "?"
            "$cleanUrl${sep}session=$scopedId"
        }
        updated = if (updated.contains("X-Plex-Session-Identifier=")) {
            updated.replace(Regex("X-Plex-Session-Identifier=[^&]+"), "X-Plex-Session-Identifier=$scopedId")
        } else {
            "$updated&X-Plex-Session-Identifier=$scopedId"
        }
        return updated
    }

    /**
     * Unified LRU disk cache manager for album artwork and track metadata so metadata enrichment
     * and artwork lookups remain O(1) even when the local library index is very large.
     */
    val libraryCacheManager: com.example.data.local.LibraryCacheManager by lazy {
        com.example.data.local.LibraryCacheManager.getInstance(context)
    }

    private val atmosphereEngine = AtmosphereAudioEngine(context)
    val atmosphereSnapshot: StateFlow<AtmosphereEngineSnapshot> = atmosphereEngine.snapshot
    private var currentSettings: PlaybackSettings = PlaybackSettings()
    private var crossfadeTriggeredForCurrentTrack: Boolean = false
    @Volatile
    private var lastTrackLoadRealtimeMs: Long = 0L
    @Volatile
    private var activeLoadedMediaId: String = ""
    @Volatile
    private var completedTrackMediaId: String = ""
    @Volatile
    private var prefetchedNextForCurrentTrack: Boolean = false
    private var lastPrefetchedTargetTier: AudioQualityTier? = null
    @Volatile
    private var transcodeSeekOffsetMs: Long = 0L

    companion object {
        @Volatile
        private var sharedHttpClientInstance: OkHttpClient? = null
        @Volatile
        private var loopbackHttpClientInstance: OkHttpClient? = null

        /**
         * Shared process-wide OkHttpClient for upstream Plex API / stream traffic with a high-capacity
         * Dispatcher (avoids OkHttp's default 5-per-host cap starving track #6) and persistent ConnectionPool.
         */
        fun getSharedHttpClient(): OkHttpClient {
            val existing = sharedHttpClientInstance
            if (existing != null) return existing
            return synchronized(this) {
                sharedHttpClientInstance ?: com.example.data.remote.ZuneHttpClientProvider.plexClientBuilder()
                    .dispatcher(okhttp3.Dispatcher().apply {
                        maxRequests = 64
                        maxRequestsPerHost = 32
                    })
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build()
                    .also { sharedHttpClientInstance = it }
            }
        }

        /**
         * Dedicated OkHttpClient for ExoPlayer's loopback proxy requests (127.0.0.1) so active
         * media decoding never competes with upstream Plex calls or background prefetches for
         * OkHttp Dispatcher slots or connection pool entries.
         */
        fun getLoopbackHttpClient(): OkHttpClient {
            val existing = loopbackHttpClientInstance
            if (existing != null) return existing
            return synchronized(this) {
                loopbackHttpClientInstance ?: com.example.data.remote.ZuneHttpClientProvider.loopbackClientBuilder()
                    .build()
                    .also { loopbackHttpClientInstance = it }
            }
        }

        /**
         * Cycles RepeatMode in standard order: OFF -> ALL -> ONE -> OFF.
         */
        fun cycleRepeatMode(current: RepeatMode): RepeatMode = when (current) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }

        sealed class SeekAction {
            /** Seek directly inside ExoPlayer's active timeline / RAM buffer without re-requesting the stream. */
            data class InMemorySeek(val playerTargetMs: Long) : SeekAction()

            /** Re-request a Direct Play (/library/parts/) stream at the target position. */
            data class ReloadDirectAtPosition(val targetPositionMs: Long) : SeekAction()

            /** Re-request a Plex Universal Transcode segment with &offset=<offsetSeconds> from Plex. */
            data class ReloadTranscodeWithOffset(
                val offsetSeconds: Long,
                val targetPositionMs: Long
            ) : SeekAction()
        }

        /**
         * Determines whether a scrub to [targetPositionMs] can execute inside ExoPlayer's live RAM
         * buffer (accounting for both [transcodeSeekOffsetMs] and [backBufferDurationMs] eviction)
         * or must re-request the appropriate segment from the Plex server.
         */
        fun resolveSeekAction(
            targetPositionMs: Long,
            activeUrl: String,
            isPlayingLocalFile: Boolean,
            transcodeSeekOffsetMs: Long,
            currentLocalPositionMs: Long,
            bufferedLocalPositionMs: Long,
            backBufferDurationMs: Long,
            playerDurationMs: Long,
            playerSeekable: Boolean
        ): SeekAction {
            val safeTarget = targetPositionMs.coerceAtLeast(0L)
            if (isPlayingLocalFile) {
                return SeekAction.InMemorySeek(playerTargetMs = safeTarget)
            }

            val isPlexTranscodeEndpoint = activeUrl.contains("/music/:/transcode/", ignoreCase = true)
            if (isPlexTranscodeEndpoint) {
                val safeOffset = transcodeSeekOffsetMs.coerceAtLeast(0L)
                val safeCurrentLocal = currentLocalPositionMs.coerceAtLeast(0L)
                val safeBufferedLocal = bufferedLocalPositionMs.coerceAtLeast(safeCurrentLocal)
                val safeBackBuffer = backBufferDurationMs.coerceAtLeast(0L)

                // ExoPlayer evicts samples older than (currentLocalPositionMs - backBufferDurationMs).
                // Keep a 1.5s margin inside the back-buffer floor once eviction starts, and 500ms inside the forward buffer ceiling.
                val backBufferMarginMs = if (safeCurrentLocal > safeBackBuffer) 1_500L else 0L
                val retainedLocalStartMs = (safeCurrentLocal - safeBackBuffer + backBufferMarginMs).coerceAtLeast(0L)
                val inMemoryStartAbsoluteMs = safeOffset + retainedLocalStartMs
                val inMemoryEndAbsoluteMs = safeOffset + (safeBufferedLocal - 500L).coerceAtLeast(0L)

                val hasValidTimeline = playerSeekable && playerDurationMs > 0L && playerDurationMs != C.TIME_UNSET
                if (hasValidTimeline &&
                    safeTarget >= inMemoryStartAbsoluteMs &&
                    safeTarget <= inMemoryEndAbsoluteMs
                ) {
                    return SeekAction.InMemorySeek(
                        playerTargetMs = (safeTarget - safeOffset).coerceAtLeast(0L)
                    )
                }

                return SeekAction.ReloadTranscodeWithOffset(
                    offsetSeconds = safeTarget / 1000L,
                    targetPositionMs = safeTarget
                )
            }

            val hasValidDirectTimeline = playerSeekable && playerDurationMs > 0L && playerDurationMs != C.TIME_UNSET
            return if (hasValidDirectTimeline) {
                SeekAction.InMemorySeek(playerTargetMs = safeTarget)
            } else {
                SeekAction.ReloadDirectAtPosition(targetPositionMs = safeTarget)
            }
        }

        /**
         * Returns true when we requested a Plex transcode with [transcodeSeekOffsetMs] > 0,
         * yet ExoPlayer loaded a stream whose reported [playerDurationMs] already equals (or exceeds)
         * the full [trackDurationMs] — meaning the server served the full file from 0:00
         * (e.g. direct-play/direct-stream ignored `&offset=`, or container header kept full duration)
         * instead of a trimmed remaining tail of `(trackDurationMs - transcodeSeekOffsetMs)`.
         */
        fun isFullStreamServedDespiteTranscodeOffset(
            playerDurationMs: Long,
            trackDurationMs: Long,
            transcodeSeekOffsetMs: Long
        ): Boolean {
            if (transcodeSeekOffsetMs < 2_000L) return false
            if (playerDurationMs <= 0L || playerDurationMs == C.TIME_UNSET) return false
            if (trackDurationMs <= 0L) return false
            val expectedTailMs = (trackDurationMs - transcodeSeekOffsetMs).coerceAtLeast(0L)
            val fullThresholdMs = maxOf(trackDurationMs - 5_000L, (trackDurationMs * 0.90f).toLong())
            return playerDurationMs >= fullThresholdMs &&
                (playerDurationMs + transcodeSeekOffsetMs) > (trackDurationMs + 5_000L) &&
                (playerDurationMs - expectedTailMs) >= 2_000L
        }

        /**
         * Resolves the full track duration in milliseconds, properly adding [transcodeSeekOffsetMs]
         * when ExoPlayer reports only the remaining tail duration of an offset Plex transcode,
         * while guarding against double-counting when the server delivered a full 0:00 stream.
         */
        fun resolveEffectiveTrackDurationMs(
            playerDurationMs: Long,
            trackDurationMs: Long,
            transcodeSeekOffsetMs: Long
        ): Long {
            val validPlayerDur = playerDurationMs.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
            val safeOffset = transcodeSeekOffsetMs.coerceAtLeast(0L)
            if (isFullStreamServedDespiteTranscodeOffset(validPlayerDur, trackDurationMs, safeOffset)) {
                return maxOf(trackDurationMs, validPlayerDur)
            }
            val impliedTotalPlayerDur = if (validPlayerDur > 0L) validPlayerDur + safeOffset else 0L
            return when {
                trackDurationMs > 0L && safeOffset > 0L -> maxOf(trackDurationMs, impliedTotalPlayerDur)
                trackDurationMs > 0L && impliedTotalPlayerDur in 1L until (trackDurationMs * 0.5f).toLong() -> trackDurationMs
                impliedTotalPlayerDur > 0L -> impliedTotalPlayerDur
                else -> trackDurationMs
            }
        }

        private val KBPS_PARSE_REGEX = Regex("(\\d{2,5})\\s*kbps", RegexOption.IGNORE_CASE)

        /**
         * Determines whether [track] is a lossless or high-bitrate uncompressed source
         * (e.g. FLAC, ALAC, WAV, AIFF, DSD, PCM, 24-bit/32-bit, or > 320 kbps).
         */
        fun isLosslessTrack(track: Track): Boolean {
            val upperFormat = track.format.uppercase()
            val upperBitrate = track.bitrate.uppercase()
            val lowerUrl = track.streamUrl.lowercase().substringBefore('?')
            if (upperFormat.contains("FLAC") || upperFormat.contains("ALAC") ||
                upperFormat.contains("WAV") || upperFormat.contains("AIFF") ||
                upperFormat.contains("DSD") || upperFormat.contains("PCM") ||
                upperFormat.contains("LOSSLESS") || upperFormat.contains("HI-RES") ||
                upperBitrate.contains("FLAC") || upperBitrate.contains("ALAC") ||
                upperBitrate.contains("WAV") || upperBitrate.contains("AIFF") ||
                upperBitrate.contains("DSD") || upperBitrate.contains("PCM") ||
                upperBitrate.contains("LOSSLESS") || upperBitrate.contains("HI-RES") ||
                upperBitrate.contains("24-BIT") || upperBitrate.contains("32-BIT") ||
                lowerUrl.endsWith(".flac") || lowerUrl.endsWith(".wav") ||
                lowerUrl.endsWith(".alac") || lowerUrl.endsWith(".aiff") ||
                lowerUrl.endsWith(".aif") || lowerUrl.endsWith(".dsf") ||
                lowerUrl.endsWith(".dff") || lowerUrl.endsWith(".ape") ||
                lowerUrl.endsWith(".wv")
            ) {
                return true
            }
            val parsedKbps = KBPS_PARSE_REGEX.find(track.bitrate)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            return parsedKbps > 320
        }

        private fun isSameTrack(a: Track, b: Track): Boolean {
            val aKey = a.ratingKey.ifBlank { a.id }
            val bKey = b.ratingKey.ifBlank { b.id }
            return (aKey.isNotBlank() && aKey == bKey) || (a.id.isNotBlank() && a.id == b.id)
        }

        /**
         * Builds the ordered playback queue for the given [shuffle] and [smartShuffle] states,
         * keeping [anchorTrack] at index 0 when shuffling and restoring [originalQueue] order when unshuffled.
         */
        fun buildOrderedQueue(
            originalQueue: List<Track>,
            anchorTrack: Track?,
            shuffle: Boolean,
            smartShuffle: Boolean,
            habitsByRatingKey: Map<String, TrackListeningHabitEntity> = emptyMap(),
            random: kotlin.random.Random = kotlin.random.Random.Default
        ): Pair<List<Track>, String> {
            if (originalQueue.isEmpty()) return emptyList<Track>() to ""
            if (!shuffle) {
                return originalQueue.map { it.copy(smartShuffleReason = "") } to ""
            }
            if (smartShuffle && habitsByRatingKey.isNotEmpty()) {
                val smartResult = SmartShuffleEngine.buildSmartShuffleQueue(
                    tracks = originalQueue,
                    anchorTrack = anchorTrack,
                    habitsByRatingKey = habitsByRatingKey
                )
                return smartResult.orderedQueue to smartResult.summary
            }

            val cleanTracks = originalQueue.map { it.copy(smartShuffleReason = "") }
            val anchor = anchorTrack?.let { target ->
                cleanTracks.firstOrNull { isSameTrack(it, target) } ?: target.copy(smartShuffleReason = "")
            }
            val remaining = if (anchor != null) {
                var removedAnchor = false
                cleanTracks.filter { item ->
                    if (!removedAnchor && isSameTrack(item, anchor)) {
                        removedAnchor = true
                        false
                    } else {
                        true
                    }
                }
            } else {
                cleanTracks
            }

            var shuffledRemaining = remaining.shuffled(random)
            if (remaining.size >= 2 && shuffledRemaining == remaining) {
                shuffledRemaining = remaining.drop(1) + remaining.first()
            }
            val ordered = if (anchor != null) {
                listOf(anchor) + shuffledRemaining
            } else {
                shuffledRemaining
            }
            return ordered to ""
        }

        /**
         * Resolves the next queue index when advancing manually ([isNaturalCompletion] = false)
         * or automatically at track end ([isNaturalCompletion] = true).
         * Returns null when playback should stop at the end of the queue (RepeatMode.OFF).
         */
        fun resolveNextTrackIndex(
            queueSize: Int,
            currentIndex: Int,
            repeatMode: RepeatMode,
            isNaturalCompletion: Boolean = false
        ): Int? {
            if (queueSize <= 0) return null
            val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)
            if (isNaturalCompletion && repeatMode == RepeatMode.ONE) {
                return safeCurrent
            }
            val nextIndex = safeCurrent + 1
            return when {
                nextIndex < queueSize -> nextIndex
                repeatMode == RepeatMode.ALL || repeatMode == RepeatMode.ONE -> 0
                else -> null
            }
        }

        /**
         * Resolves the target queue index when pressing Previous:
         * - If positionMs > 3000ms, returns [currentIndex] (restarts current track).
         * - If currentIndex > 0, steps back to currentIndex - 1.
         * - If at index 0 and repeatMode == RepeatMode.ALL, wraps around to queueSize - 1.
         * - Otherwise returns 0.
         */
        fun resolvePreviousTrackIndex(
            queueSize: Int,
            currentIndex: Int,
            positionMs: Long,
            repeatMode: RepeatMode
        ): Int {
            if (queueSize <= 0) return -1
            val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)
            if (positionMs > 3000L) return safeCurrent
            if (safeCurrent > 0) return safeCurrent - 1
            return if (repeatMode == RepeatMode.ALL && queueSize > 1) {
                queueSize - 1
            } else {
                0
            }
        }
    }

    @Volatile
    private var isAudioFocusDucked: Boolean = false

    private fun applyDuckVolumeState(ducked: Boolean) {
        isAudioFocusDucked = ducked
        runOnPlayerMainThread {
            val player = exoPlayer ?: return@runOnPlayerMainThread
            if (_playbackState.value.isPlaying) {
                if (isEffectiveBitPerfectActive()) {
                    try { player.volume = 1.0f } catch (_: Exception) {}
                } else if (ducked) {
                    try { player.volume = 0.2f } catch (_: Exception) {}
                } else {
                    try { player.volume = 1.0f } catch (_: Exception) {}
                }
            }
        }
    }

    private fun requestMediaAudioFocus() {
        (mediaSessionController as SystemMediaSessionController?)?.requestAudioFocus()
    }

    private fun abandonMediaAudioFocus() {
        isAudioFocusDucked = false
        (mediaSessionController as SystemMediaSessionController?)?.abandonAudioFocus()
    }

    val usbDacRouter = UsbDacAudioRouter(
        context = context,
        onUsbDacHotPlugChanged = { _, wasUsbDacUnplugged ->
            runOnPlayerMainThread {
                if (wasUsbDacUnplugged && currentSettings.usbDacUnplugAutoPause && _playbackState.value.isPlaying) {
                    togglePlayPause()
                } else {
                    syncUsbDacAndBitPerfectState()
                }
            }
        }
    )

    val usbDacSnapshot: StateFlow<UsbDacSignalSnapshot> = usbDacRouter.signalSnapshot

    val mediaSessionController = SystemMediaSessionController(
        context = context,
        onPlayPauseToggle = { togglePlayPause() },
        onPlay = {
            if (!_playbackState.value.isPlaying) {
                togglePlayPause()
            }
        },
        onPause = {
            if (_playbackState.value.isPlaying) {
                togglePlayPause()
            }
        },
        onSkipNext = { playNext() },
        onSkipPrevious = { playPrevious() },
        onSeekTo = { pos -> seekTo(pos) },
        onToggleShuffle = { toggleShuffle() },
        onToggleRepeat = { toggleRepeat() },
        onToggleFavorite = {
            val current = _playbackState.value.currentTrack
            if (current != null) {
                if (onRemoteToggleFavorite != null) {
                    onRemoteToggleFavorite?.invoke(current)
                } else {
                    updateTrackFavoriteState(current.ratingKey.ifBlank { current.id }, !current.isFavorite)
                }
            }
        },
        onStopPlayback = { stopAndDismissSession() },
        onSkipToQueueIndex = { index -> playTrackAtQueueIndex(index) },
        onDuckVolume = { ducked -> applyDuckVolumeState(ducked) },
        onPlayAutoResolution = { resolution ->
            playTrack(resolution.startTrack, resolution.queue)
        }
    )

    fun updateAutoBrowseCatalog(snapshot: AutoBrowseSnapshot) {
        (mediaSessionController as SystemMediaSessionController?)?.updateAutoBrowseSnapshot(snapshot)
    }

    val mediaSessionSnapshot: StateFlow<SystemMediaSessionSnapshot> = mediaSessionController.sessionSnapshot

    fun isEffectiveBitPerfectActive(): Boolean {
        val router = usbDacRouter as UsbDacAudioRouter? ?: return currentSettings.bitPerfectStreamingEnabled
        return currentSettings.isEffectiveBitPerfect(router.signalSnapshot.value.isUsbDacConnected)
    }

    fun syncUsbDacAndBitPerfectState() {
        runOnPlayerMainThread {
            val router = usbDacRouter as UsbDacAudioRouter? ?: return@runOnPlayerMainThread
            val snap = router.applyRoutingToPlayer(
                exoPlayer = exoPlayer,
                settings = currentSettings,
                track = _playbackState.value.currentTrack,
                resolvedStreamUrl = currentAttemptUrl.orEmpty()
            )
            val rgEval = ReplayGainNormalizer.evaluate(
                track = _playbackState.value.currentTrack,
                mode = currentSettings.replayGainMode,
                isBitPerfectActive = snap.isEffectiveBitPerfect
            )
            parametricEqDspController.update(
                config = currentSettings.parametricEq,
                bypassedByBitPerfect = snap.isEffectiveBitPerfect,
                zuneEffectLevel = currentSettings.zuneEffectLevel,
                vinylFilter = currentSettings.vinylFilter,
                outputProfile = snap.activeOutputAcousticProfile,
                replayGainLinear = rgEval.gainLinear
            )
            if (snap.isEffectiveBitPerfect) {
                atmosphereEngine.stop()
                try {
                    exoPlayer?.volume = 1.0f
                } catch (_: Exception) {}
            }
            PlaybackDiagnosticsLog.updateEnvironment(
                audioOutputLabel = snap.activeDeviceName.ifBlank { "Device Speaker" }
            )
            _playbackState.update {
                it.copy(
                    isBitPerfectActive = snap.isEffectiveBitPerfect,
                    isUsbDacConnected = snap.isUsbDacConnected,
                    activeOutputDeviceName = snap.activeDeviceName,
                    audioSignalPathLabel = snap.signalPathSummary,
                    replayGainLabel = rgEval.summaryLabel
                )
            }
        }
    }

    private fun applyReplayGainForTrack(track: Track?) {
        val dacSnap = usbDacRouter.signalSnapshot.value
        val bitPerfectActive = currentSettings.isEffectiveBitPerfect(dacSnap.isUsbDacConnected)
        val rgEval = ReplayGainNormalizer.evaluate(
            track = track,
            mode = currentSettings.replayGainMode,
            isBitPerfectActive = bitPerfectActive
        )
        parametricEqDspController.update(
            config = currentSettings.parametricEq,
            bypassedByBitPerfect = bitPerfectActive,
            zuneEffectLevel = currentSettings.zuneEffectLevel,
            vinylFilter = currentSettings.vinylFilter,
            outputProfile = dacSnap.activeOutputAcousticProfile,
            replayGainLinear = rgEval.gainLinear
        )
        _playbackState.update { it.copy(replayGainLabel = rgEval.summaryLabel) }
    }

    fun rescanUsbDacOutputs(): UsbDacSignalSnapshot {
        usbDacRouter.rescanOutputs()
        syncUsbDacAndBitPerfectState()
        return usbDacRouter.signalSnapshot.value
    }

    fun selectPreferredOutputDevice(deviceId: Int?) {
        usbDacRouter.selectPreferredOutputDevice(deviceId)
        syncUsbDacAndBitPerfectState()
    }

    fun syncSystemMediaSession(resyncUsbDac: Boolean = false) {
        if (resyncUsbDac) {
            syncUsbDacAndBitPerfectState()
        }
        (mediaSessionController as SystemMediaSessionController?)?.syncState(_playbackState.value, currentSettings)
    }

    fun updateTrackFavoriteState(
        ratingKey: String,
        isFavorite: Boolean,
        trackId: String = "",
        title: String = "",
        artist: String = ""
    ) {
        val cleanKey = ratingKey.trim()
        val cleanId = trackId.trim().ifBlank { cleanKey }
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()

        fun matchesTarget(trk: Track): Boolean {
            val tKey = trk.ratingKey.trim()
            val tId = trk.id.trim()
            if (cleanKey.isNotEmpty() && (tKey == cleanKey || tId == cleanKey)) return true
            if (cleanId.isNotEmpty() && (tKey == cleanId || tId == cleanId)) return true
            if (cleanTitle.isNotEmpty() &&
                trk.title.trim().equals(cleanTitle, ignoreCase = true) &&
                (cleanArtist.isEmpty() || trk.artist.trim().equals(cleanArtist, ignoreCase = true))
            ) {
                return true
            }
            return false
        }

        _playbackState.update { state ->
            val current = state.currentTrack
            val matchesCurrent = current != null && matchesTarget(current)
            val updatedCurrent = if (matchesCurrent) current?.copy(isFavorite = isFavorite) else current
            val updatedQueue = state.queue.map { trk ->
                if (matchesTarget(trk)) trk.copy(isFavorite = isFavorite) else trk
            }
            originalQueue = originalQueue.map { trk ->
                if (matchesTarget(trk)) trk.copy(isFavorite = isFavorite) else trk
            }
            state.copy(
                currentTrack = updatedCurrent,
                queue = updatedQueue
            )
        }
        if (libraryCatalog.isNotEmpty()) {
            libraryCatalog = libraryCatalog.map { trk ->
                if (matchesTarget(trk)) trk.copy(isFavorite = isFavorite) else trk
            }
            val mutableIndex = libraryIndexByKey.toMutableMap()
            for ((k, v) in mutableIndex) {
                if (matchesTarget(v)) {
                    mutableIndex[k] = v.copy(isFavorite = isFavorite)
                }
            }
            libraryIndexByKey = mutableIndex
        }
        val targetCacheKey = cleanKey.ifBlank { cleanId }
        if (targetCacheKey.isNotBlank()) {
            playerScope.launch(Dispatchers.IO) {
                libraryCacheManager.getTrackMetadata(targetCacheKey)?.let { cached ->
                    libraryCacheManager.putTrackMetadata(cached.copy(isFavorite = isFavorite))
                }
            }
        }
        syncSystemMediaSession()
    }

    fun updateTrackUserRating(
        ratingKey: String,
        userRating: Float,
        trackId: String = "",
        title: String = "",
        artist: String = ""
    ) {
        val cleanKey = ratingKey.trim()
        val cleanId = trackId.trim().ifBlank { cleanKey }
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        val normalized = com.example.model.PlexRating.normalizePlexRating(userRating)

        fun matchesTarget(trk: Track): Boolean {
            val tKey = trk.ratingKey.trim()
            val tId = trk.id.trim()
            if (cleanKey.isNotEmpty() && (tKey == cleanKey || tId == cleanKey)) return true
            if (cleanId.isNotEmpty() && (tKey == cleanId || tId == cleanId)) return true
            if (cleanTitle.isNotEmpty() &&
                trk.title.trim().equals(cleanTitle, ignoreCase = true) &&
                (cleanArtist.isEmpty() || trk.artist.trim().equals(cleanArtist, ignoreCase = true))
            ) {
                return true
            }
            return false
        }

        _playbackState.update { state ->
            val current = state.currentTrack
            val matchesCurrent = current != null && matchesTarget(current)
            val updatedCurrent = if (matchesCurrent) current?.copy(userRating = normalized) else current
            val updatedQueue = state.queue.map { trk ->
                if (matchesTarget(trk)) trk.copy(userRating = normalized) else trk
            }
            originalQueue = originalQueue.map { trk ->
                if (matchesTarget(trk)) trk.copy(userRating = normalized) else trk
            }
            state.copy(
                currentTrack = updatedCurrent,
                queue = updatedQueue
            )
        }
        if (libraryCatalog.isNotEmpty()) {
            libraryCatalog = libraryCatalog.map { trk ->
                if (matchesTarget(trk)) trk.copy(userRating = normalized) else trk
            }
            val mutableIndex = libraryIndexByKey.toMutableMap()
            for ((k, v) in mutableIndex) {
                if (matchesTarget(v)) {
                    mutableIndex[k] = v.copy(userRating = normalized)
                }
            }
            libraryIndexByKey = mutableIndex
        }
        val targetCacheKey = cleanKey.ifBlank { cleanId }
        if (targetCacheKey.isNotBlank()) {
            playerScope.launch(Dispatchers.IO) {
                libraryCacheManager.getTrackMetadata(targetCacheKey)?.let { cached ->
                    libraryCacheManager.putTrackMetadata(cached.copy(userRating = normalized))
                }
            }
        }
    }

    fun stopAndDismissSession() {
        isTransitioningMediaItem = false
        intendedPlayWhenReady = false
        pendingResumeOnNetworkRestore = false
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
        prefetchPlanJob?.cancel()
        prefetchPlanJob = null
        fallbackRecoveryJob?.cancel()
        fallbackRecoveryJob = null
        preBufferJob?.cancel()
        preBufferJob = null
        stopProgressTracker()
        streamLoadJob?.cancel()
        audioCacheManager.stopPlexTranscodeSessionAsync(currentAttemptUrl)
        audioCacheManager.cancelLiveStreamsForOtherTracks("")
        atmosphereEngine.stop()
        abandonMediaAudioFocus()
        runOnPlayerMainThread {
            try {
                exoPlayer?.pause()
            } catch (_: Exception) {}
        }
        _playbackState.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L
            )
        }
        mediaSessionController.syncState(
            _playbackState.value.copy(currentTrack = null, isPlaying = false),
            currentSettings
        )
    }

    /**
     * Stops playback, cancels all active background/prefetch jobs, clears ExoPlayer media items,
     * and resets the active track and queue state (used when the active server is disconnected).
     */
    fun clearSessionAndQueue() {
        stopAndDismissSession()
        djQueueJob?.cancel()
        djQueueJob = null
        autoRefillJob?.cancel()
        autoRefillJob = null
        playTrackPrepareJob?.cancel()
        playTrackPrepareJob = null
        queueBufferStatesJob?.cancel()
        queueBufferStatesJob = null
        catalogCacheWriteJob?.cancel()
        catalogCacheWriteJob = null
        audioCacheManager.cancelAllPrefetchesExcept("")
        originalQueue = emptyList()
        activeMixSession = null
        djFreezeOriginTrack = null
        djSessionUsedKeys.clear()
        currentAttemptUrl = null
        activeLoadedMediaId = ""
        completedTrackMediaId = ""
        runOnPlayerMainThread {
            try {
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
            } catch (_: Exception) {}
        }
        _playbackState.update {
            it.copy(
                currentTrack = null,
                queue = emptyList(),
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = 0L,
                bufferedAheadMs = 0L,
                playbackErrorBanner = "",
                smartShuffleSummary = "",
                queueBufferStates = emptyMap()
            )
        }
        mediaSessionController.syncState(
            _playbackState.value,
            currentSettings
        )
    }

    /**
     * Removes tracks belonging exclusively to a disconnected server from the live queue.
     * If the currently playing track belongs to that server, clears the playback session entirely;
     * otherwise preserves uninterrupted playback of the surviving server's track.
     */
    fun pruneTracksForRemovedServer(
        removedTrackKeys: Set<String>,
        removedOrigins: Set<String>,
        remainingOrigins: Set<String>
    ) {
        val normRemovedOrigins = removedOrigins.map { it.trim().trimEnd('/').lowercase() }.filter { it.isNotBlank() }.toSet()
        val normRemainingOrigins = remainingOrigins.map { it.trim().trimEnd('/').lowercase() }.filter { it.isNotBlank() }.toSet()
        if (removedTrackKeys.isEmpty() && normRemovedOrigins.isEmpty()) return

        fun belongsToRemoved(track: Track): Boolean {
            val key = track.ratingKey.ifBlank { track.id }
            val streamLower = track.streamUrl.lowercase()
            val thumbLower = track.thumbUrl.lowercase()
            val hasRemainingOrigin = normRemainingOrigins.isNotEmpty() && normRemainingOrigins.any {
                (streamLower.isNotBlank() && streamLower.contains(it)) || (thumbLower.isNotBlank() && thumbLower.contains(it))
            }
            if (hasRemainingOrigin) return false
            if (key.isNotBlank() && key in removedTrackKeys) return true
            if (normRemovedOrigins.isNotEmpty() && normRemovedOrigins.any {
                    (streamLower.isNotBlank() && streamLower.contains(it)) || (thumbLower.isNotBlank() && thumbLower.contains(it))
                }
            ) {
                return true
            }
            return false
        }

        val currentTrack = _playbackState.value.currentTrack
        if (currentTrack != null && belongsToRemoved(currentTrack)) {
            clearSessionAndQueue()
            return
        }

        val filteredOriginal = originalQueue.filterNot(::belongsToRemoved)
        val filteredQueue = _playbackState.value.queue.filterNot(::belongsToRemoved)
        if (filteredOriginal.size != originalQueue.size || filteredQueue.size != _playbackState.value.queue.size) {
            originalQueue = filteredOriginal
            _playbackState.update { state ->
                val removedIds = state.queue.filter(::belongsToRemoved).map { it.ratingKey.ifBlank { it.id } }.toSet()
                state.copy(
                    queue = filteredQueue,
                    queueBufferStates = state.queueBufferStates - removedIds
                )
            }
        }
    }

    suspend fun cancelPendingCatalogCacheWrites() {
        catalogCacheWriteJob?.cancelAndJoin()
        catalogCacheWriteJob = null
    }

    fun updateLibraryCatalog(catalog: List<Track>, forceReplace: Boolean = false) {
        if (catalog.isEmpty() && !forceReplace) return
        // Never allow a smaller filtered subset to silently shrink an already-loaded full library catalog
        if (!forceReplace && libraryCatalog.size > catalog.size && catalog.size < 200) {
            return
        }
        catalogCacheWriteJob?.cancel()
        catalogCacheWriteJob = null
        libraryCatalog = catalog
        cachedCatalogIndex = null
        val map = HashMap<String, Track>(catalog.size * 2)
        for (trk in catalog) {
            val rk = trk.ratingKey.trim()
            val id = trk.id.trim()
            if (rk.isNotEmpty()) map[rk] = trk
            if (id.isNotEmpty() && !map.containsKey(id)) map[id] = trk
        }
        libraryIndexByKey = map

        if (catalog.isNotEmpty()) {
            catalogCacheWriteJob = playerScope.launch(Dispatchers.IO) {
                libraryCacheManager.putTrackMetadataBatch(catalog)
            }
        }

        // Enrich currentTrack if it was missing durationMs or streamUrl
        val current = _playbackState.value.currentTrack
        if (current != null) {
            val enrichedCurrent = enrichTrackFromLibraryIndex(current)
            if (enrichedCurrent != current) {
                _playbackState.update { state ->
                    state.copy(
                        currentTrack = enrichedCurrent,
                        durationMs = if (state.durationMs > 0L) state.durationMs else enrichedCurrent.durationMs
                    )
                }
            }
        }
    }

    /**
     * Enriches [track] with full metadata (direct `/library/parts/` streamUrl, durationMs, genre,
     * year, parentRatingKey, artwork, favorite status) from the local whole-library index or
     * [libraryCacheManager] LRU disk/memory cache in 0ms without hitting the Plex server over the network.
     */
    fun enrichTrackFromLibraryIndex(track: Track, allowDiskLookup: Boolean = false): Track {
        val key = track.ratingKey.trim().ifBlank { track.id.trim() }
        val lruCached = if (key.isNotEmpty()) libraryCacheManager.peekTrackMetadataFast(key) else null
        val indexed = lruCached
            ?: (if (key.isNotEmpty()) libraryIndexByKey[key] else null)
            ?: (if (track.id.isNotBlank()) libraryIndexByKey[track.id.trim()] else null)
            ?: (if (allowDiskLookup && key.isNotEmpty()) libraryCacheManager.getTrackMetadata(key) else null)
            ?: return track

        val resolvedStreamUrl = when {
            track.streamUrl.contains("/library/parts/") -> track.streamUrl
            indexed.streamUrl.contains("/library/parts/") -> indexed.streamUrl
            track.streamUrl.isNotBlank() -> track.streamUrl
            else -> indexed.streamUrl
        }
        return track.copy(
            ratingKey = track.ratingKey.ifBlank { indexed.ratingKey },
            parentRatingKey = track.parentRatingKey.ifBlank { indexed.parentRatingKey },
            streamUrl = resolvedStreamUrl,
            durationMs = if (track.durationMs > 0L) track.durationMs else indexed.durationMs,
            thumbUrl = track.thumbUrl.ifBlank { indexed.thumbUrl },
            artistThumbUrl = track.artistThumbUrl.ifBlank { indexed.artistThumbUrl },
            genre = track.genre.ifBlank { indexed.genre },
            year = if (track.year > 0) track.year else indexed.year,
            format = track.format.ifBlank { indexed.format },
            bitrate = track.bitrate.ifBlank { indexed.bitrate },
            lyrics = track.lyrics.ifBlank { indexed.lyrics },
            isFavorite = track.isFavorite || indexed.isFavorite
        )
    }

    fun updateListeningHabits(habits: Map<String, TrackListeningHabitEntity>) {
        listeningHabitsMap = habits
        _playbackState.update { state ->
            val current = state.currentTrack?.let { trk ->
                val key = trk.ratingKey.ifBlank { trk.id }
                SmartShuffleEngine.enrichTrackWithHabit(trk, habits[key])
            }
            val updatedQueue = state.queue.map { trk ->
                val key = trk.ratingKey.ifBlank { trk.id }
                val habit = habits[key]
                val reason = if (state.shuffle && state.smartShuffle) {
                    SmartShuffleEngine.computeReasonTag(trk, habit)
                } else {
                    trk.smartShuffleReason
                }
                SmartShuffleEngine.enrichTrackWithHabit(trk, habit, reasonOverride = reason)
            }
            originalQueue = originalQueue.map { trk ->
                val key = trk.ratingKey.ifBlank { trk.id }
                SmartShuffleEngine.enrichTrackWithHabit(trk, habits[key])
            }
            state.copy(
                currentTrack = current,
                queue = updatedQueue
            )
        }
    }

    private fun checkAndNotifySkipIfEarly(nextTrackKey: String?) {
        if (isNaturalCompletion) return
        val state = _playbackState.value
        val previousTrack = state.currentTrack ?: return
        val prevKey = previousTrack.ratingKey.ifBlank { previousTrack.id }
        if (nextTrackKey != null && prevKey == nextTrackKey) return

        val dur = state.durationMs.takeIf { it > 0L } ?: previousTrack.durationMs
        val pos = state.positionMs.coerceAtLeast(0L)
        val completionRatio = if (dur > 0L) pos.toDouble() / dur.toDouble() else 0.0
        if (dur <= 0L || completionRatio < 0.65) {
            onTrackSkipped?.invoke(previousTrack, pos)
        }
    }

    fun setLyricsLoading(isLoading: Boolean) {
        _playbackState.update { it.copy(isLoadingLyrics = isLoading) }
    }

    fun updateTrackLyrics(ratingKey: String, lyrics: String, source: String) {
        _playbackState.update { state ->
            val current = state.currentTrack
            val matchesCurrent = current != null && (current.ratingKey == ratingKey || current.id == ratingKey)
            val updatedCurrent = if (matchesCurrent) current?.copy(lyrics = lyrics) else current
            val updatedQueue = state.queue.map { trk ->
                if (trk.ratingKey == ratingKey || trk.id == ratingKey) trk.copy(lyrics = lyrics) else trk
            }
            originalQueue = originalQueue.map { trk ->
                if (trk.ratingKey == ratingKey || trk.id == ratingKey) trk.copy(lyrics = lyrics) else trk
            }
            state.copy(
                currentTrack = updatedCurrent,
                queue = updatedQueue,
                isLoadingLyrics = if (matchesCurrent) false else state.isLoadingLyrics,
                lyricsSource = if (matchesCurrent) source else state.lyricsSource
            )
        }
    }

    fun updateTrackArtwork(
        ratingKey: String = "",
        albumTitle: String = "",
        artistName: String = "",
        coverUrl: String,
        artistUrl: String = ""
    ) {
        if (coverUrl.isBlank() && artistUrl.isBlank()) return
        var currentUpdated = false
        _playbackState.update { state ->
            fun enrich(trk: Track): Track {
                val matchesKey = ratingKey.isNotBlank() && (trk.ratingKey == ratingKey || trk.id == ratingKey)
                val matchesAlbum = albumTitle.isNotBlank() && trk.album.equals(albumTitle, ignoreCase = true) &&
                    (artistName.isBlank() || trk.artist.equals(artistName, ignoreCase = true))
                val matchesArtist = artistName.isNotBlank() && trk.artist.equals(artistName, ignoreCase = true)

                if (!matchesKey && !matchesAlbum && !matchesArtist) return trk

                val nextCover = when {
                    (matchesKey || matchesAlbum) && coverUrl.isNotBlank() -> coverUrl
                    matchesArtist && trk.thumbUrl.isBlank() && coverUrl.isNotBlank() -> coverUrl
                    else -> trk.thumbUrl
                }
                val nextArtistUrl = when {
                    artistUrl.isNotBlank() -> artistUrl
                    matchesArtist && coverUrl.isNotBlank() && trk.artistThumbUrl.isBlank() -> coverUrl
                    nextCover.isNotBlank() && trk.artistThumbUrl.isBlank() -> nextCover
                    else -> trk.artistThumbUrl
                }
                return if (nextCover != trk.thumbUrl || nextArtistUrl != trk.artistThumbUrl) {
                    trk.copy(thumbUrl = nextCover, artistThumbUrl = nextArtistUrl)
                } else {
                    trk
                }
            }

            val current = state.currentTrack
            val updatedCurrent = current?.let { enrich(it) }
            if (updatedCurrent != current) currentUpdated = true
            val updatedQueue = state.queue.map { enrich(it) }
            originalQueue = originalQueue.map { enrich(it) }
            state.copy(
                currentTrack = updatedCurrent,
                queue = updatedQueue
            )
        }
        if (currentUpdated) {
            syncSystemMediaSession()
        }
    }

    /**
     * Returns true ONLY when [track] is permanently downloaded for offline playback (always full quality).
     */
    fun isPermanentlyDownloadedOffline(track: Track?): Boolean {
        if (track == null) return false
        if (track.isLocalDevice) return true
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return false
        return storageManager.isDownloaded(key)
    }

    /**
     * Returns true when [track] is already available locally at full/Original quality (either in
     * permanent offline downloads, on-device storage, or a full Original smart cache entry), requiring zero mobile data.
     * Note: Compact survival-tier caches (`64–96 kbps`) intentionally return false here so the ABR
     * engine still upgrades them seamlessly when strong network returns.
     */
    fun isTrackAvailableOffline(track: Track?): Boolean {
        if (track == null) return false
        if (track.isLocalDevice) return true
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return false
        if (storageManager.isDownloaded(key)) return true
        val cachedTier = audioCacheManager.getCachedTierForTrack(key, track.durationMs)
        return cachedTier == AudioQualityTier.ORIGINAL
    }

    /**
     * Resolves the target streaming [AudioQualityTier] for starting [track] under the current
     * network stability snapshot and user settings:
     * - Permanent offline download -> [AudioQualityTier.ORIGINAL]
     * - Wi-Fi -> optimistic [AudioQualityTier.ORIGINAL] first, stepping down only if Wi-Fi proved congested
     * - Cellular -> conservative sustainable rung honoring mobile transcoding cap, climbing gradually
     */
    fun resolveTargetTierForTrack(track: Track?): AudioQualityTier {
        val isOffline = isPermanentlyDownloadedOffline(track) || isTrackAvailableOffline(track)
        if (isOffline) return AudioQualityTier.ORIGINAL
        val isLossless = track != null && isLosslessTrack(track)
        val sourceKbps = abrController.parseEstimatedTrackBitrateKbps(track, isLossless)
        val snapshot = networkMonitor.computeStabilitySnapshot()
        return abrController.resolveInitialTierForNewTrack(
            snapshot = snapshot,
            sourceBitrateKbps = sourceKbps,
            isLosslessSource = isLossless,
            alwaysTranscodeOnMobileData = currentSettings.alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = currentSettings.mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = currentSettings.adaptiveAudioStreamingEnabled,
            bitPerfectActive = isEffectiveBitPerfectActive(),
            isAvailableOffline = false
        )
    }

    /**
     * Resolves the target streaming bitrate (in kbps, where `0` = 1:1 Original Direct Play / Local Offline)
     * for [track] under the current settings and network state.
     */
    fun resolveTargetBitrateForTrack(track: Track?): Int {
        val isOffline = isTrackAvailableOffline(track)
        if (isOffline) return 0
        return resolveTargetTierForTrack(track).bitrateKbps
    }

    private fun resolveQualityLabelForTrack(track: Track?, recommendedBitrate: Int): String {
        if (track?.isLocalDevice == true) {
            val isBitPerfect = isEffectiveBitPerfectActive()
            val fmt = track.format.trim().uppercase().ifBlank { "AUDIO" }
            return if (isBitPerfect) "Bit-Perfect Device · $fmt" else "On Device · $fmt"
        }
        val isPermanentOffline = isPermanentlyDownloadedOffline(track)
        if (isPermanentOffline) {
            return networkMonitor.getAdaptiveQualityLabel(
                recommendedBitrate = 0,
                isOggTranscode = false,
                isAvailableOffline = true
            )
        }
        val isBitPerfect = isEffectiveBitPerfectActive()
        if (isBitPerfect && recommendedBitrate == 0) {
            return "Bit-Perfect Lossless"
        }
        return networkMonitor.getAdaptiveQualityLabel(
            recommendedBitrate = recommendedBitrate,
            isOggTranscode = recommendedBitrate > 0,
            isAvailableOffline = false
        )
    }

    fun updatePlaybackSettings(settings: PlaybackSettings) {
        val prevSmartShuffle = currentSettings.smartShuffleEnabled
        val prevShuffle = _playbackState.value.shuffle
        val prevDjMode = currentSettings.djMode
        val prevBitPerfect = isEffectiveBitPerfectActive()
        val prevAdaptive = currentSettings.adaptiveAudioStreamingEnabled
        val prevAlwaysMobileTranscode = currentSettings.alwaysTranscodeOnMobileData
        val prevMobileBitrate = currentSettings.mobileDataMaxBitrateKbps
        val prevAtmosphere = currentSettings.selectedAtmosphere
        val prevAtmosphereVolume = currentSettings.atmosphereVolume
        val prevCrossfadeEnabled = currentSettings.crossfadeEnabled
        val prevCrossfadeDuration = currentSettings.crossfadeDurationSeconds
        val effectiveSettings = if (settings.djMode != DjMode.OFF && !sonicCapabilityState.isGuestDjEnabled) {
            settings.copy(djMode = DjMode.OFF)
        } else {
            settings
        }
        currentSettings = effectiveSettings
        val dacSnap = usbDacRouter.signalSnapshot.value
        val bitPerfectActive = effectiveSettings.isEffectiveBitPerfect(dacSnap.isUsbDacConnected)
        val activeTrack = _playbackState.value.currentTrack
        val rgEval = ReplayGainNormalizer.evaluate(
            track = activeTrack,
            mode = effectiveSettings.replayGainMode,
            isBitPerfectActive = bitPerfectActive
        )
        parametricEqDspController.update(
            config = effectiveSettings.parametricEq,
            bypassedByBitPerfect = bitPerfectActive,
            zuneEffectLevel = effectiveSettings.zuneEffectLevel,
            vinylFilter = effectiveSettings.vinylFilter,
            outputProfile = dacSnap.activeOutputAcousticProfile,
            replayGainLinear = rgEval.gainLinear
        )
        val recBitrate = resolveTargetBitrateForTrack(activeTrack)
        val qualityLabel = resolveQualityLabelForTrack(activeTrack, recBitrate)
        _playbackState.update {
            it.copy(
                shuffle = effectiveSettings.shuffleEnabled,
                repeatMode = effectiveSettings.repeatMode,
                transitionAtmosphere = effectiveSettings.selectedAtmosphere,
                smartShuffle = effectiveSettings.smartShuffleEnabled,
                djMode = effectiveSettings.djMode,
                isBitPerfectActive = bitPerfectActive && recBitrate == 0,
                adaptiveAudioQualityLabel = qualityLabel,
                effectiveAudioBitrateKbps = recBitrate,
                replayGainLabel = rgEval.summaryLabel
            )
        }
        val explicitStreamingPolicyChanged = prevAdaptive != effectiveSettings.adaptiveAudioStreamingEnabled ||
            prevAlwaysMobileTranscode != effectiveSettings.alwaysTranscodeOnMobileData ||
            prevMobileBitrate != effectiveSettings.mobileDataMaxBitrateKbps
        val upgradedToBitPerfect = !prevBitPerfect && bitPerfectActive
        val downgradedFromBitPerfectOnMobileTranscode = prevBitPerfect && !bitPerfectActive &&
            networkMonitor.isOnMobileData() &&
            effectiveSettings.alwaysTranscodeOnMobileData
        // Avoid tearing down and reloading a live Direct Play stream mid-song when the user simply
        // switches from Bit-Perfect to Zune Effect / Vinyl Effect / PEQ over Wi-Fi.
        val shouldReloadActiveStream = explicitStreamingPolicyChanged ||
            upgradedToBitPerfect ||
            downgradedFromBitPerfectOnMobileTranscode
        if (shouldReloadActiveStream &&
            activeTrack != null &&
            !isTrackAvailableOffline(activeTrack) &&
            (_playbackState.value.isPlaying || _playbackState.value.isBuffering)
        ) {
            runOnPlayerMainThread {
                val resumePos = try {
                    exoPlayer?.currentPosition?.coerceAtLeast(0L)
                } catch (_: Exception) {
                    null
                } ?: _playbackState.value.positionMs
                val updatedUrl = getPlayableUrl(activeTrack)
                if (updatedUrl.isNotBlank() && updatedUrl != currentAttemptUrl) {
                    loadAndStart(
                        url = updatedUrl,
                        isFallback = true,
                        startPositionMs = resumePos
                    )
                }
            }
        }
        if ((prevShuffle != effectiveSettings.shuffleEnabled ||
                (prevSmartShuffle != effectiveSettings.smartShuffleEnabled && effectiveSettings.shuffleEnabled) ||
                prevDjMode != effectiveSettings.djMode) &&
            (_playbackState.value.queue.isNotEmpty() || originalQueue.isNotEmpty() || _playbackState.value.currentTrack != null)
        ) {
            reapplyActiveShuffleQueueAsync()
        }
        if (prevCrossfadeEnabled != effectiveSettings.crossfadeEnabled ||
            prevCrossfadeDuration != effectiveSettings.crossfadeDurationSeconds
        ) {
            atmosphereEngine.syncCrossfadeConfiguration(
                enabled = effectiveSettings.crossfadeEnabled,
                durationSeconds = effectiveSettings.crossfadeDurationSeconds
            )
        }
        val atmosphereChanged = prevBitPerfect != bitPerfectActive ||
            prevAtmosphere != effectiveSettings.selectedAtmosphere ||
            kotlin.math.abs(prevAtmosphereVolume - effectiveSettings.atmosphereVolume) >= 0.002f
        if (atmosphereChanged) {
            if (bitPerfectActive) {
                atmosphereEngine.stop()
                runOnPlayerMainThread {
                    try {
                        exoPlayer?.volume = 1.0f
                    } catch (_: Exception) {}
                }
            } else if (effectiveSettings.selectedAtmosphere != AtmosphereType.NONE) {
                atmosphereEngine.setAtmosphere(
                    effectiveSettings.selectedAtmosphere,
                    effectiveSettings.atmosphereVolume
                )
            } else {
                atmosphereEngine.stop()
            }
        }
        syncSystemMediaSession()
    }

    fun collectAtmosphereSoundPacks(forceRefresh: Boolean = true) {
        atmosphereEngine.collectStudioSoundPacks(forceRefresh = forceRefresh)
    }

    fun triggerTransitionPreview(useSecondaryVariant: Boolean = false) {
        val atm = currentSettings.selectedAtmosphere
        atmosphereEngine.syncCrossfadeConfiguration(
            enabled = currentSettings.crossfadeEnabled,
            durationSeconds = currentSettings.crossfadeDurationSeconds
        )
        val chosenVariant = if (atm != AtmosphereType.NONE) {
            atmosphereEngine.setAtmosphere(atm, currentSettings.atmosphereVolume)
            atmosphereEngine.triggerTransitionEffect(atm, useSecondaryVariant = useSecondaryVariant)
        } else {
            AtmosphereTransitionVariant.NONE
        }
        playerScope.launch {
            _playbackState.update {
                it.copy(
                    isTransitioning = true,
                    crossfadeProgress = 0.25f,
                    transitionAtmosphere = atm,
                    transitionVariant = chosenVariant,
                    transitionVariationNonce = it.transitionVariationNonce + 1
                )
            }
            val totalPreviewMs = if (currentSettings.crossfadeEnabled) {
                (currentSettings.crossfadeDurationSeconds.coerceIn(2, 12) * 320L).coerceIn(1600L, 3200L)
            } else {
                1600L
            }
            val steps = 8
            val stepMs = totalPreviewMs / steps
            for (step in 1..steps) {
                val prog = step.toFloat() / steps.toFloat()
                atmosphereEngine.updateCrossfadeMixEnvelope(
                    isTransitioning = true,
                    crossfadeProgress = prog,
                    isIncomingFadeIn = prog > 0.55f
                )
                _playbackState.update {
                    it.copy(
                        isTransitioning = true,
                        crossfadeProgress = prog,
                        transitionAtmosphere = atm,
                        transitionVariant = chosenVariant
                    )
                }
                delay(stepMs)
            }
            atmosphereEngine.updateCrossfadeMixEnvelope(
                isTransitioning = false,
                crossfadeProgress = 0f,
                isIncomingFadeIn = false
            )
            _playbackState.update {
                it.copy(
                    isTransitioning = false,
                    crossfadeProgress = 0f
                )
            }
        }
    }

    /**
     * Lazily creates or retrieves the configured Media3 ExoPlayer instance.
     * Integrates aggressive LoadControl buffer thresholds and registers playback listeners.
     */
    private fun getOrCreateExoPlayer(): ExoPlayer {
        exoPlayer?.let { return it }

        val audioAttributes = androidx.media3.common.AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val newPlayer = ExoPlayer.Builder(context, parametricEqDspController.createRenderersFactory(context))
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(adaptiveLoadControl)
            .setSeekParameters(SeekParameters.EXACT)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
            .build()

        exoPlayer = newPlayer
        attachPrimaryPlayerListener(newPlayer)
        usbDacRouter.applyRoutingToPlayer(
            exoPlayer = newPlayer,
            settings = currentSettings,
            track = _playbackState.value.currentTrack,
            resolvedStreamUrl = currentAttemptUrl.orEmpty()
        )
        return newPlayer
    }

    /**
     * Attaches the authoritative [Player.Listener] bound to [boundPlayer].
     * Every callback verifies `exoPlayer === boundPlayer` so an outgoing deck during a seamless
     * YouTube-style dual-deck ABR handoff can never emit stale state or completion events.
     */
    private fun attachPrimaryPlayerListener(boundPlayer: ExoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (exoPlayer !== boundPlayer) return
                when (state) {
                    Player.STATE_BUFFERING -> {
                        val elapsedSinceLoad = (android.os.SystemClock.elapsedRealtime() - lastTrackLoadRealtimeMs).coerceAtLeast(0L)
                        val wasPlayingMidTrack = hasTrackStartedPlayback &&
                            _playbackState.value.isPlaying &&
                            _playbackState.value.positionMs > 8_000L &&
                            elapsedSinceLoad >= 8_000L
                        val recentlySought = lastManualSeekPositionMs >= 0L ||
                            (android.os.SystemClock.elapsedRealtime() - lastManualSeekRealtimeMs) < 5_000L
                        val isUnmeteredWifi = !networkMonitor.isOnMobileData() &&
                            networkMonitor.connectivityState.value.let {
                                (it.type == NetworkType.WIFI || it.type == NetworkType.ETHERNET) && !it.isMetered
                            }
                        _playbackState.update {
                            it.copy(
                                isBuffering = true,
                                isPlaying = if (boundPlayer.playWhenReady) true else it.isPlaying
                            )
                        }
                        syncSystemMediaSession()
                        if (boundPlayer.playWhenReady) {
                            startBufferingStallWatchdog(boundPlayer)
                        }
                        if (wasPlayingMidTrack &&
                            !recentlySought &&
                            !isEffectiveBitPerfectActive() &&
                            currentSettings.adaptiveAudioStreamingEnabled &&
                            (!isUnmeteredWifi || elapsedSinceLoad >= 15_000L)
                        ) {
                            networkMonitor.recordSlowResponseOrStall(isRebufferStall = true)
                        }
                    }
                    Player.STATE_READY -> {
                        isTransitioningMediaItem = false
                        if (boundPlayer.playWhenReady) {
                            hasTrackStartedPlayback = true
                        }
                        bufferingWatchdogJob?.cancel()
                        bufferingWatchdogJob = null
                        consecutiveTrackFailureCount = 0
                        codecReclaimRetryCount = 0
                        pendingResumeOnNetworkRestore = false
                        val currentTrack = _playbackState.value.currentTrack
                        val currentKey = currentTrack?.ratingKey?.ifBlank { currentTrack.id }.orEmpty()
                        val loadedId = try { boundPlayer.currentMediaItem?.mediaId.orEmpty() } catch (_: Exception) { "" }
                        if (currentKey.isNotBlank() && loadedId.isNotBlank() && loadedId != currentKey) {
                            return
                        }
                        val playerDur = boundPlayer.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
                        val trackDur = currentTrack?.durationMs ?: 0L
                        val reconciledTargetMs = reconcileIgnoredTranscodeOffsetIfNeeded(
                            player = boundPlayer,
                            playerDurMs = playerDur,
                            trackDurMs = trackDur
                        )
                        val duration = resolveEffectiveTrackDurationMs(
                            playerDurationMs = playerDur,
                            trackDurationMs = trackDur,
                            transcodeSeekOffsetMs = transcodeSeekOffsetMs
                        )
                        val syncedPos = reconciledTargetMs
                            ?: ((try { boundPlayer.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }) + transcodeSeekOffsetMs)
                        val bufferedAheadMs = try { boundPlayer.totalBufferedDuration.coerceAtLeast(0L) } catch (_: Exception) { 0L }
                        _playbackState.update {
                            it.copy(
                                isBuffering = false,
                                durationMs = duration,
                                positionMs = if (reconciledTargetMs != null) {
                                    reconciledTargetMs
                                } else if (lastManualSeekPositionMs >= 0L && abs(syncedPos - lastManualSeekPositionMs) <= 2_500L) {
                                    lastManualSeekPositionMs = -1L
                                    syncedPos
                                } else if (!boundPlayer.playWhenReady) {
                                    syncedPos
                                } else {
                                    it.positionMs
                                },
                                bufferedAheadMs = bufferedAheadMs
                            )
                        }
                        syncSystemMediaSession()
                        if (!prefetchedNextForCurrentTrack) {
                            prefetchedNextForCurrentTrack = true
                            prefetchNextTrackInQueue()
                        }
                        if (boundPlayer.playWhenReady && boundPlayer.isPlaying) {
                            startProgressTracker()
                        }
                    }
                    Player.STATE_ENDED -> {
                        bufferingWatchdogJob?.cancel()
                        bufferingWatchdogJob = null
                        val currentTrack = _playbackState.value.currentTrack
                        val currentKey = currentTrack?.ratingKey?.ifBlank { currentTrack.id }.orEmpty()
                        val loadedId = try { boundPlayer.currentMediaItem?.mediaId.orEmpty() } catch (_: Exception) { "" }
                        if (currentTrack == null ||
                            (currentKey.isNotBlank() && loadedId.isNotBlank() && loadedId != currentKey) ||
                            (currentKey.isNotBlank() && activeLoadedMediaId.isNotBlank() && activeLoadedMediaId != currentKey) ||
                            (currentKey.isNotBlank() && completedTrackMediaId == currentKey)
                        ) {
                            Log.w(
                                "MusicPlayerManager",
                                "Ignoring stale STATE_ENDED (loadedId=$loadedId, activeLoadedMediaId=$activeLoadedMediaId, currentKey=$currentKey)"
                            )
                            return
                        }

                        val playerPos = try { boundPlayer.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L } + transcodeSeekOffsetMs
                        val actualPos = maxOf(playerPos, _playbackState.value.positionMs)
                        val expectedDur = maxOf(_playbackState.value.durationMs, currentTrack.durationMs)
                        val elapsedWallMs = (android.os.SystemClock.elapsedRealtime() - lastTrackLoadRealtimeMs).coerceAtLeast(0L)
                        val prematureThresholdMs = (expectedDur * 0.45f).toLong().coerceIn(4_000L, 15_000L)
                        val isEarlyPrematureEnd = expectedDur >= 20_000L &&
                            actualPos < prematureThresholdMs &&
                            elapsedWallMs < 15_000L &&
                            fallbackAttemptCount < 3
                        val isMidSongTruncation = expectedDur >= 30_000L &&
                            actualPos >= 2_000L &&
                            actualPos < (expectedDur - 12_000L) &&
                            actualPos < (expectedDur * 0.88f).toLong() &&
                            fallbackAttemptCount < 2

                        if (isEarlyPrematureEnd || isMidSongTruncation) {
                            Log.w(
                                "MusicPlayerManager",
                                "Unexpected premature STATE_ENDED for '${currentTrack.title}' " +
                                    "(pos=${actualPos}ms, expected=${expectedDur}ms, wall=${elapsedWallMs}ms). Resuming seamlessly via fallback..."
                            )
                            stopProgressTracker()
                            val resumeTarget = if (isMidSongTruncation) actualPos else 0L
                            if (attemptFallbackRecovery(currentTrack, resumePositionMs = resumeTarget)) {
                                return
                            }
                        }

                        stopProgressTracker()
                        handleTrackCompletion()
                    }
                    Player.STATE_IDLE -> {
                        // Idle
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (exoPlayer !== boundPlayer) return
                if (isPlaying) {
                    isTransitioningMediaItem = false
                    bufferingWatchdogJob?.cancel()
                    bufferingWatchdogJob = null
                    consecutiveTrackFailureCount = 0
                    codecReclaimRetryCount = 0
                    pendingResumeOnNetworkRestore = false
                    PlaybackDiagnosticsLog.clearLastError()
                    _playbackState.update {
                        it.copy(
                            isPlaying = true,
                            isBuffering = false,
                            playbackErrorBanner = ""
                        )
                    }
                    startProgressTracker()
                } else {
                    val stillActivelyBuffering = try {
                        boundPlayer.playWhenReady &&
                            (boundPlayer.playbackState == Player.STATE_BUFFERING || _playbackState.value.isBuffering)
                    } catch (_: Exception) {
                        false
                    }
                    val isAdvancingEndedTrack = try {
                        boundPlayer.playbackState == Player.STATE_ENDED &&
                            boundPlayer.playWhenReady &&
                            (_playbackState.value.repeatMode != RepeatMode.OFF ||
                                _playbackState.value.queueIndex < _playbackState.value.queue.size - 1)
                    } catch (_: Exception) {
                        false
                    }
                    val isMidTransition = isTransitioningMediaItem && (
                        intendedPlayWhenReady || try {
                            boundPlayer.playWhenReady
                        } catch (_: Exception) {
                            false
                        }
                    )
                    val keepForegroundAlive = stillActivelyBuffering || isAdvancingEndedTrack || isMidTransition
                    _playbackState.update {
                        it.copy(
                            isPlaying = if (keepForegroundAlive) true else false,
                            isBuffering = if (keepForegroundAlive) true else it.isBuffering
                        )
                    }
                    stopProgressTracker()
                }
                syncSystemMediaSession()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (exoPlayer !== boundPlayer) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    val absolutePosMs = newPosition.positionMs.coerceAtLeast(0L) + transcodeSeekOffsetMs
                    val bufferedAheadMs = try { boundPlayer.totalBufferedDuration.coerceAtLeast(0L) } catch (_: Exception) { 0L }
                    _playbackState.update {
                        it.copy(
                            positionMs = absolutePosMs,
                            bufferedAheadMs = bufferedAheadMs
                        )
                    }
                    syncSystemMediaSession()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (exoPlayer !== boundPlayer) return
                isTransitioningMediaItem = false
                bufferingWatchdogJob?.cancel()
                bufferingWatchdogJob = null
                Log.e("MusicPlayerManager", "ExoPlayer error: ${error.errorCodeName} (${error.errorCode})", error)
                val causeBrief = error.cause?.let { "${it.javaClass.simpleName}: ${it.message?.take(60).orEmpty()}" }.orEmpty()
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.PLAYER,
                    "ExoPlayer ${error.errorCodeName} (${error.errorCode})${if (causeBrief.isNotBlank()) " — $causeBrief" else ""}",
                    isError = true
                )
                // If on cellular and stream errored (or server route looks local/unreachable), request plex.tv remote discovery
                if (networkMonitor.isOnMobileData() || isLocalLanAddress(activeServerUrl)) {
                    requestServerRouteDiscoveryIfNeeded("exoplayer_error_${error.errorCodeName}")
                }
                val playerPos = try { boundPlayer.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L } + transcodeSeekOffsetMs
                val recentManualSeek = lastManualSeekPositionMs.takeIf {
                    it >= 0L && (android.os.SystemClock.elapsedRealtime() - lastManualSeekRealtimeMs) < 6_000L
                }
                val resumePos = recentManualSeek ?: maxOf(playerPos, _playbackState.value.positionMs)
                stopProgressTracker()

                // Classify MediaCodec resource reclamation ("Released by resource manager"),
                // decoder failures, and AudioTrack failures so broken native handles are released
                // immediately before recovery builds a fresh ExoPlayer deck.
                val recoveryAction = MediaCodecRecoveryPolicy.classify(error)
                if (recoveryAction != MediaCodecRecoveryPolicy.RecoveryAction.STANDARD_STREAM_FALLBACK) {
                    Log.w(
                        "MusicPlayerManager",
                        "Decoder/AudioSink failure (${error.errorCodeName}, action=$recoveryAction); " +
                            "releasing standby & primary ExoPlayer decks cleanly"
                    )
                    seamlessAbrCoordinator.recordCodecPressureCooldown()
                    seamlessAbrCoordinator.cancel {
                        _playbackState.update {
                            it.copy(abrTransitionState = AbrTransitionState(AbrTransitionPhase.IDLE, null))
                        }
                    }
                    try {
                        primaryPlayerListener?.let { boundPlayer.removeListener(it) }
                    } catch (_: Exception) {}
                    primaryPlayerListener = null
                    exoPlayer = null
                    try {
                        boundPlayer.stop()
                        boundPlayer.release()
                    } catch (_: Exception) {}
                }

                val track = _playbackState.value.currentTrack
                if (track != null &&
                    recoveryAction == MediaCodecRecoveryPolicy.RecoveryAction.REBUILD_AFTER_CODEC_RECLAIM &&
                    codecReclaimRetryCount < 2
                ) {
                    codecReclaimRetryCount += 1
                    val trackKey = track.ratingKey.ifBlank { track.id }
                    val urlToResume = currentAttemptUrl?.takeIf { it.isNotBlank() } ?: getPlayableUrl(track)
                    val retryNum = codecReclaimRetryCount
                    Log.i(
                        "MusicPlayerManager",
                        "MediaCodec reclaimed by resource manager; rebuilding ExoPlayer (retry $retryNum/2) at ${resumePos}ms"
                    )
                    fallbackRecoveryJob?.cancel()
                    fallbackRecoveryJob = playerScope.launch {
                        delay(if (retryNum == 1) 350L else 850L)
                        if (!isActive) return@launch
                        val activeKeyNow = _playbackState.value.currentTrack?.let { it.ratingKey.ifBlank { it.id } }.orEmpty()
                        if (trackKey.isNotBlank() && activeKeyNow.isNotBlank() && activeKeyNow != trackKey) {
                            return@launch
                        }
                        loadAndStart(urlToResume, isFallback = true, startPositionMs = resumePos)
                    }
                    return
                }

                if (track != null && attemptFallbackRecovery(track, resumePositionMs = resumePos)) {
                    return
                }

                handleUnrecoverableTrackFailure()
            }
        }
        primaryPlayerListener = listener
        boundPlayer.addListener(listener)
    }

    /**
     * Guards against hung Plex streams or silent socket stalls where ExoPlayer stays stuck in
     * `STATE_BUFFERING` / `STATE_IDLE` without delivering audio frames or firing `onPlayerError`.
     */
    private fun startBufferingStallWatchdog(boundPlayer: ExoPlayer) {
        bufferingWatchdogJob?.cancel()
        val expectedMediaId = activeLoadedMediaId
        val startPosMs = try { boundPlayer.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
        bufferingWatchdogJob = playerScope.launch {
            delay(16_000L)
            if (!isActive || exoPlayer !== boundPlayer) return@launch
            val currentTrack = _playbackState.value.currentTrack ?: return@launch
            val currentKey = currentTrack.ratingKey.ifBlank { currentTrack.id }
            if (expectedMediaId.isNotBlank() && currentKey != expectedMediaId) return@launch
            val state = try { boundPlayer.playbackState } catch (_: Exception) { Player.STATE_IDLE }
            val playWhenReady = try { boundPlayer.playWhenReady } catch (_: Exception) { false }
            val nowPosMs = try { boundPlayer.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
            val stillStuck = playWhenReady &&
                !boundPlayer.isPlaying &&
                (state == Player.STATE_BUFFERING || state == Player.STATE_IDLE) &&
                abs(nowPosMs - startPosMs) < 500L
            if (stillStuck) {
                Log.w(
                    "MusicPlayerManager",
                    "Buffering stall watchdog triggered after 16s for '${currentTrack.title}' (state=$state, pos=${nowPosMs + transcodeSeekOffsetMs}ms); recovering with fresh Plex session..."
                )
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.PLAYER,
                    "16s buffering stall on '${currentTrack.title}' (${networkMonitor.connectivityState.value.type.label} / ${PlaybackDiagnosticsLog.classifyServerRouteType(activeServerUrl)})",
                    isError = true
                )
                if (networkMonitor.isOnMobileData() || isLocalLanAddress(activeServerUrl)) {
                    requestServerRouteDiscoveryIfNeeded("buffering_stall_16s")
                }
                audioCacheManager.cancelLiveStreamsForTrack(currentKey)
                audioCacheManager.stopPlexTranscodeSessionAsync(currentAttemptUrl)
                try { boundPlayer.stop() } catch (_: Exception) {}
                val resumePos = nowPosMs + transcodeSeekOffsetMs
                if (!attemptFallbackRecovery(currentTrack, resumePositionMs = resumePos)) {
                    handleUnrecoverableTrackFailure()
                }
            }
        }
    }

    /**
     * Handles a track whose fallback retries are exhausted:
     * - If offline, marks [pendingResumeOnNetworkRestore] so playback resumes automatically when signal returns.
     * - If online with remaining tracks in the queue (and fewer than 3 consecutive failures), skips to the next
     *   track so one unplayable file never halts the entire playlist.
     */
    private fun handleUnrecoverableTrackFailure() {
        isTransitioningMediaItem = false
        val state = _playbackState.value
        val netState = networkMonitor.connectivityState.value
        val isOnline = netState.isConnected
        if (state.currentTrack?.isLocalDevice == true) {
            val bannerMessage = "Could not open on-device audio file. Re-grant folder access in Settings."
            PlaybackDiagnosticsLog.record(
                DiagnosticCategory.PLAYER,
                "Local device track failed: ${state.currentTrack.title}",
                isError = true
            )
            _playbackState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    playbackErrorBanner = bannerMessage
                )
            }
            syncSystemMediaSession()
            return
        }
        if (!isOnline) {
            pendingResumeOnNetworkRestore = true
            PlaybackDiagnosticsLog.record(
                DiagnosticCategory.NETWORK,
                "Playback paused: device offline (will auto-resume when signal returns)",
                isError = true
            )
            _playbackState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    playbackErrorBanner = "No network connection — waiting to resume"
                )
            }
            syncSystemMediaSession()
            return
        }
        val canAutoAdvance = state.queue.size > 1 &&
            consecutiveTrackFailureCount < 3 &&
            (state.repeatMode != RepeatMode.OFF || state.queueIndex < state.queue.size - 1)
        if (canAutoAdvance) {
            consecutiveTrackFailureCount += 1
            Log.w(
                "MusicPlayerManager",
                "Track '${state.currentTrack?.title}' unplayable after retries ($consecutiveTrackFailureCount/3); advancing to next track in playlist"
            )
            PlaybackDiagnosticsLog.record(
                DiagnosticCategory.PLAYER,
                "Track '${state.currentTrack?.title}' failed after retries ($consecutiveTrackFailureCount/3); skipping",
                isError = true
            )
            isNaturalCompletion = true
            try {
                playNext()
            } finally {
                isNaturalCompletion = false
            }
        } else {
            val isLanOnCell = netState.type == NetworkType.CELLULAR && isLocalLanAddress(activeServerUrl)
            val bannerMessage = when {
                isLanOnCell -> "Server is still on a Local LAN address over Mobile Data. Tap Heal Route."
                netState.type == NetworkType.CELLULAR -> "Unable to reach Plex server over Mobile Data. Tap Heal Route or check Diagnostics."
                else -> "Playback failed: server unreachable (${PlaybackDiagnosticsLog.extractSafeHost(activeServerUrl).ifBlank { "no route" }}). Tap Heal Route."
            }
            PlaybackDiagnosticsLog.record(
                DiagnosticCategory.PLAYER,
                "Playback halted: $bannerMessage",
                isError = true
            )
            requestServerRouteDiscoveryIfNeeded("unrecoverable_track_failure", force = true)
            pendingResumeOnNetworkRestore = true
            _playbackState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    playbackErrorBanner = bannerMessage
                )
            }
            syncSystemMediaSession()
        }
    }

    private fun attemptFallbackRecovery(track: Track, resumePositionMs: Long = 0L): Boolean {
        if (track.isLocalDevice || track.isJellyfin) return false
        if (fallbackAttemptCount >= 3) return false
        val stage = fallbackAttemptCount
        fallbackAttemptCount += 1
        val trackKey = track.ratingKey.ifBlank { track.id }
        if (trackKey.isNotBlank()) {
            audioCacheManager.evictSmartCacheFile(trackKey)
            audioCacheManager.cancelLiveStreamsForTrack(trackKey)
        }
        audioCacheManager.stopPlexTranscodeSessionAsync(currentAttemptUrl)
        val isUnmeteredWifi = !networkMonitor.isOnMobileData() &&
            networkMonitor.connectivityState.value.let {
                (it.type == NetworkType.WIFI || it.type == NetworkType.ETHERNET) && !it.isMetered
            }
        val shouldServerTranscodeOnMobile = currentSettings.alwaysTranscodeOnMobileData && networkMonitor.isOnMobileData()
        val preferDirectOriginalRecovery = isEffectiveBitPerfectActive() ||
            (!shouldServerTranscodeOnMobile && (!currentSettings.adaptiveAudioStreamingEnabled || isUnmeteredWifi))

        if (!isEffectiveBitPerfectActive() && currentSettings.adaptiveAudioStreamingEnabled && !isUnmeteredWifi) {
            networkMonitor.recordSlowResponseOrStall(ttfbMs = 2500L, isRebufferStall = true)
        }
        val expectedDur = maxOf(_playbackState.value.durationMs, track.durationMs)
        val safeResumeMs = if (resumePositionMs >= 2_000L && (expectedDur <= 0L || resumePositionMs < expectedDur - 3_000L)) {
            resumePositionMs
        } else {
            0L
        }
        val resumeOffsetSec = if (safeResumeMs >= 2_000L) safeResumeMs / 1000L else 0L

        fallbackRecoveryJob?.cancel()
        fallbackRecoveryJob = playerScope.launch {
            val backoffMs = when (stage) {
                0 -> 250L
                1 -> 850L
                else -> 1_500L
            }
            delay(backoffMs)
            if (!isActive) return@launch
            val activeKeyNow = _playbackState.value.currentTrack?.let { it.ratingKey.ifBlank { it.id } }.orEmpty()
            if (trackKey.isNotBlank() && activeKeyNow.isNotBlank() && activeKeyNow != trackKey) {
                return@launch
            }

            val isOggAttempt = currentAttemptUrl?.contains("start.ogg") == true ||
                currentAttemptUrl?.contains("container=ogg") == true
            val isMp3TranscodeAttempt = currentAttemptUrl?.contains("start.mp3") == true
            val isDirectPartAttempt = currentAttemptUrl?.contains("/library/parts/") == true

            val rawFallbackUrl = when {
                // On Wi-Fi / direct-first mode, ALWAYS retry Original direct stream first (Stage 0)
                // instead of immediately downgrading to a reduced-bitrate server transcode.
                stage == 0 && preferDirectOriginalRecovery -> {
                    val freshDirect = withContext(Dispatchers.IO) {
                        resolveDirectPartUrlFromMetadata(track)?.also { resolved ->
                            if (trackKey.isNotBlank()) {
                                onStreamUrlResolved?.invoke(trackKey, resolved)
                            }
                        }
                    }
                    freshDirect
                        ?: buildBitPerfectDirectUrl(track, offsetSeconds = 0L, sessionScope = "rec")
                        ?: buildUniversalTranscodeUrl(
                            track = track,
                            maxBitrate = 320,
                            directStream = 1,
                            offsetSeconds = 0L,
                            sessionScope = "rec"
                        )
                }
                stage == 1 && preferDirectOriginalRecovery -> {
                    buildBitPerfectDirectUrl(track, offsetSeconds = 0L, sessionScope = "rec")
                        ?: buildUniversalTranscodeUrl(
                            track = track,
                            maxBitrate = 320,
                            directStream = 1,
                            offsetSeconds = 0L,
                            sessionScope = "rec"
                        )
                }
                stage == 0 && !isEffectiveBitPerfectActive() && !isOggAttempt -> {
                    val fallbackRate = if (shouldServerTranscodeOnMobile) {
                        currentSettings.mobileDataMaxBitrateKbps.coerceIn(64, 320)
                    } else {
                        networkMonitor.resolveRecommendedAudioBitrateKbps(
                            isLosslessSource = true,
                            bitPerfectActive = false
                        ).coerceIn(96, 256)
                    }
                    buildPlexOggTranscodeUrl(
                        track = track,
                        maxBitrate = fallbackRate,
                        audioCodec = "opus",
                        offsetSeconds = resumeOffsetSec,
                        sessionScope = "rec"
                    ) ?: buildUniversalTranscodeUrl(
                        track = track,
                        maxBitrate = fallbackRate,
                        offsetSeconds = resumeOffsetSec,
                        sessionScope = "rec"
                    )
                }
                stage <= 1 && !isEffectiveBitPerfectActive() && !isMp3TranscodeAttempt -> {
                    val serverBitrate = if (shouldServerTranscodeOnMobile) {
                        currentSettings.mobileDataMaxBitrateKbps.coerceIn(64, 320)
                    } else {
                        320
                    }
                    buildUniversalTranscodeUrl(
                        track = track,
                        maxBitrate = serverBitrate,
                        offsetSeconds = resumeOffsetSec,
                        sessionScope = "rec"
                    ) ?: buildUniversalTranscodeUrl(
                        track = track,
                        maxBitrate = 320,
                        directStream = 1,
                        offsetSeconds = resumeOffsetSec,
                        sessionScope = "rec"
                    )
                }
                !isDirectPartAttempt -> {
                    val rewrittenRaw = rewriteWithActiveServer(track.streamUrl.trim())
                    if (rewrittenRaw.contains("/library/parts/")) {
                        sanitizeStreamUrl(rewrittenRaw)
                    } else {
                        withContext(Dispatchers.IO) {
                            resolveDirectPartUrlFromMetadata(track)?.also { resolved ->
                                if (trackKey.isNotBlank()) {
                                    onStreamUrlResolved?.invoke(trackKey, resolved)
                                }
                            }
                        } ?: buildUniversalTranscodeUrl(
                            track = track,
                            maxBitrate = 320,
                            directStream = 1,
                            offsetSeconds = resumeOffsetSec,
                            sessionScope = "rec"
                        )
                    }
                }
                else -> {
                    withContext(Dispatchers.IO) {
                        resolveDirectPartUrlFromMetadata(track)?.also { resolved ->
                            if (trackKey.isNotBlank()) {
                                onStreamUrlResolved?.invoke(trackKey, resolved)
                            }
                        }
                    } ?: buildUniversalTranscodeUrl(
                        track = track,
                        maxBitrate = 320,
                        offsetSeconds = resumeOffsetSec,
                        sessionScope = "rec"
                    )
                }
            }
            val fallbackUrl = rawFallbackUrl?.let { withFreshTranscodeSession(it, "rec") }

            if (!fallbackUrl.isNullOrBlank()) {
                val isTranscodeWithOffset = fallbackUrl.contains("/music/:/transcode/") && fallbackUrl.contains("offset=")
                transcodeSeekOffsetMs = if (isTranscodeWithOffset) resumeOffsetSec * 1000L else 0L
                Log.i(
                    "MusicPlayerManager",
                    "Attempting fallback stage ${stage + 1} at ${safeResumeMs}ms for ExoPlayer: $fallbackUrl"
                )
                loadAndStart(fallbackUrl, isFallback = true, startPositionMs = safeResumeMs)
            } else {
                handleUnrecoverableTrackFailure()
            }
        }
        return true
    }

    @Volatile
    private var isIncomingCrossfadeTransition: Boolean = false
    private var volumeFadeInJob: Job? = null

    private fun applyVolumeForPlayback(player: ExoPlayer, startFadeIn: Boolean = false) {
        volumeFadeInJob?.cancel()
        val bitPerfectActive = isEffectiveBitPerfectActive()
        if (bitPerfectActive) {
            player.volume = 1.0f
            atmosphereEngine.stop()
        } else if (isAudioFocusDucked) {
            player.volume = 0.2f
        } else if (startFadeIn && currentSettings.crossfadeEnabled) {
            player.volume = 0.38f
            startSmoothFadeInIfNeeded(player)
        } else {
            player.volume = 1.0f
        }
    }

    private fun startSmoothFadeInIfNeeded(player: ExoPlayer) {
        volumeFadeInJob?.cancel()
        if (isEffectiveBitPerfectActive() || isAudioFocusDucked || !currentSettings.crossfadeEnabled) {
            runOnPlayerMainThread {
                try {
                    player.volume = if (isAudioFocusDucked) 0.2f else 1.0f
                } catch (_: Exception) {}
            }
            return
        }
        val fadeInDurationMs = ((currentSettings.crossfadeDurationSeconds * 280L)).coerceIn(600L, 1400L)
        val steps = (fadeInDurationMs / 40L).toInt().coerceAtLeast(10)
        volumeFadeInJob = playerScope.launch {
            for (step in 1..steps) {
                if (!isActive || isAudioFocusDucked || isEffectiveBitPerfectActive()) break
                val progress = step.toFloat() / steps.toFloat()
                val targetVol = (0.38f + (0.62f * progress)).coerceIn(0.38f, 1.0f)
                runOnPlayerMainThread {
                    try {
                        if (!isAudioFocusDucked) {
                            player.volume = targetVol
                        }
                    } catch (_: Exception) {}
                }
                delay(40L)
            }
            isIncomingCrossfadeTransition = false
            runOnPlayerMainThread {
                try {
                    if (!isAudioFocusDucked) {
                        player.volume = 1.0f
                    }
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Proactively pre-buffers metadata and initial audio chunks as soon as the user focuses the app.
     * Mirroring Spotify and Plexamp, this warms up the connection and buffers audio into memory
     * with playWhenReady = false, allowing playback to start instantaneously (0ms) when Play is tapped.
     */
    fun preBufferOnAppFocus() {
        val state = _playbackState.value
        if (state.isPlaying || state.isBuffering || intendedPlayWhenReady || streamLoadJob?.isActive == true) return

        val trackToPreBuffer = state.currentTrack
            ?: state.queue.getOrNull(state.queueIndex)
            ?: state.queue.firstOrNull()
            ?: originalQueue.firstOrNull()
            ?: return

        val trackKey = trackToPreBuffer.ratingKey.ifBlank { trackToPreBuffer.id }
        if (trackKey.isBlank()) return

        val seqAtStart = playRequestSeq.get()
        preBufferJob?.cancel()
        preBufferJob = playerScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                val playableUrl = getPlayableUrl(trackToPreBuffer)
                if (playableUrl.isBlank()) return@withContext null

                if (trackToPreBuffer.isLocalDevice ||
                    playableUrl.startsWith("content://", ignoreCase = true) ||
                    playableUrl.startsWith("file://", ignoreCase = true)
                ) {
                    return@withContext Uri.parse(playableUrl)
                }

                val sanitized = sanitizeStreamUrl(playableUrl)
                val adaptiveCandidates = buildAdaptiveCandidateUrls(trackToPreBuffer, sanitized)

                // Only background-prefetch direct /library/parts/ streams on app focus so we don't spawn a competing transcode
                if (sanitized.contains("/library/parts/") && !audioCacheManager.isCached(trackKey, trackToPreBuffer.durationMs)) {
                    audioCacheManager.prefetchTrack(
                        ratingKey = trackKey,
                        directUrl = sanitized,
                        candidateUrls = adaptiveCandidates,
                        expectedDurationMs = trackToPreBuffer.durationMs
                    )
                }

                val cachedFile = audioCacheManager.getCachedFile(trackKey, trackToPreBuffer.durationMs)
                if (cachedFile != null) {
                    Uri.fromFile(cachedFile)
                } else {
                    val proxyUrl = audioCacheManager.getProxyStreamUrl(
                        ratingKey = trackKey,
                        directUrl = sanitized,
                        candidateUrls = adaptiveCandidates,
                        expectedDurationMs = trackToPreBuffer.durationMs
                    )
                    Uri.parse(proxyUrl)
                }
            } ?: return@launch

            if (!isActive ||
                playRequestSeq.get() != seqAtStart ||
                intendedPlayWhenReady ||
                _playbackState.value.isPlaying ||
                _playbackState.value.isBuffering ||
                streamLoadJob?.isActive == true
            ) {
                return@launch
            }

            val player = getOrCreateExoPlayer()
            val currentItem = player.currentMediaItem
            if (currentItem?.mediaId == trackKey && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)) {
                Log.d("MusicPlayerManager", "preBufferOnAppFocus: track '$trackKey' already prepared in ExoPlayer")
                return@launch
            }

            val mediaItem = MediaItem.Builder()
                .setMediaId(trackKey)
                .setUri(prepared)
                .build()

            player.playWhenReady = false
            player.setMediaItem(mediaItem)
            player.prepare()
            Log.i("MusicPlayerManager", "preBufferOnAppFocus: aggressively pre-buffering initial segments for '${trackToPreBuffer.title}'")
        }
    }

    /**
     * Resolves the stream URL for the given track:
     * - If the track is available offline on device ([isTrackAvailableOffline] == true), or when
     *   `recommendedBitrate == 0` (Bit-Perfect active or Wi-Fi / fast internet), serves 1:1 original
     *   source URLs (`/library/parts/...` or `directPlay=1&directStream=1&audioCodec=flac`).
     * - When on Mobile Data with [PlaybackSettings.alwaysTranscodeOnMobileData] enabled (and the track
     *   is NOT available offline), or when network speed is slow/congested (`recommendedBitrate > 0`),
     *   leverages Plex's Universal Transcoder in Ogg format (`start.ogg`) at the target bitrate.
     */
    @Volatile
    private var jellyfinStreamUrlResolver: ((Track, Int) -> String)? = null

    fun setJellyfinStreamUrlResolver(resolver: (Track, Int) -> String) {
        jellyfinStreamUrlResolver = resolver
    }

    fun getPlayableUrl(track: Track): String {
        val enrichedTrack = enrichTrackFromLibraryIndex(track)
        val rawUrl = enrichedTrack.streamUrl.trim()
        if (enrichedTrack.isLocalDevice ||
            rawUrl.startsWith("content://", ignoreCase = true) ||
            rawUrl.startsWith("file://", ignoreCase = true)
        ) {
            val localLabel = resolveQualityLabelForTrack(enrichedTrack, recommendedBitrate = 0)
            if (_playbackState.value.effectiveAudioBitrateKbps != 0 ||
                _playbackState.value.adaptiveAudioQualityLabel != localLabel
            ) {
                _playbackState.update {
                    it.copy(
                        effectiveAudioBitrateKbps = 0,
                        adaptiveAudioQualityLabel = localLabel
                    )
                }
            }
            return rawUrl
        }
        if (enrichedTrack.isJellyfin) {
            val recommendedBitrate = resolveTargetBitrateForTrack(enrichedTrack)
            val qualityLabel = resolveQualityLabelForTrack(enrichedTrack, recommendedBitrate)
            if (_playbackState.value.effectiveAudioBitrateKbps != recommendedBitrate ||
                _playbackState.value.adaptiveAudioQualityLabel != qualityLabel
            ) {
                _playbackState.update {
                    it.copy(
                        effectiveAudioBitrateKbps = recommendedBitrate,
                        adaptiveAudioQualityLabel = qualityLabel
                    )
                }
            }
            val resolved = jellyfinStreamUrlResolver?.invoke(enrichedTrack, recommendedBitrate)
                ?.takeIf { it.isNotBlank() }
                ?: rawUrl
            return resolved
        }
        ensureServerCredentialsLoaded()
        val isBitPerfect = isEffectiveBitPerfectActive()
        val recommendedBitrate = resolveTargetBitrateForTrack(enrichedTrack)
        val qualityLabel = resolveQualityLabelForTrack(enrichedTrack, recommendedBitrate)

        if (_playbackState.value.effectiveAudioBitrateKbps != recommendedBitrate ||
            _playbackState.value.adaptiveAudioQualityLabel != qualityLabel
        ) {
            _playbackState.update {
                it.copy(
                    effectiveAudioBitrateKbps = recommendedBitrate,
                    adaptiveAudioQualityLabel = qualityLabel
                )
            }
        }

        if (rawUrl.isBlank()) {
            val key = enrichedTrack.ratingKey.ifEmpty { enrichedTrack.id }
            if (key.isNotBlank()) {
                val resolved = if (recommendedBitrate == 0) {
                    buildBitPerfectDirectUrl(enrichedTrack) ?: buildUniversalTranscodeUrl(enrichedTrack, maxBitrate = 320, directStream = 1)
                } else {
                    buildPlexOggTranscodeUrl(enrichedTrack, maxBitrate = recommendedBitrate, audioCodec = "opus")
                        ?: buildUniversalTranscodeUrl(enrichedTrack, maxBitrate = recommendedBitrate)
                }
                if (!resolved.isNullOrBlank()) return sanitizeStreamUrl(resolved)
            }
            return ""
        }

        val rewritten = rewriteWithActiveServer(rawUrl)

        // 1. Track is available offline OR recommendedBitrate == 0 (Bit-Perfect on Wi-Fi / fast internet):
        //    Stream 1:1 original source (including FLAC / ALAC / WAV / Hi-Res) directly without Ogg transcoding.
        if (recommendedBitrate == 0 || (isBitPerfect && !networkMonitor.isOnMobileData()) || (isBitPerfect && !currentSettings.alwaysTranscodeOnMobileData)) {
            if (rewritten.contains("/library/parts/")) {
                return sanitizeStreamUrl(rewritten)
            }
            return sanitizeStreamUrl(
                buildBitPerfectDirectUrl(enrichedTrack.copy(streamUrl = rewritten))
                    ?: fixTranscodeUrl(rewritten)
            )
        }

        // 2. Slow / congested network where adaptive streaming recommends stepping down (recommendedBitrate > 0):
        //    Leverage Plex's universal transcoder in Ogg format (Opus/Vorbis) at the recommended target bitrate.
        val targetBitrate = recommendedBitrate.coerceIn(64, 320)
        val oggTranscode = buildPlexOggTranscodeUrl(
            track = enrichedTrack.copy(streamUrl = rewritten),
            maxBitrate = targetBitrate,
            audioCodec = "opus"
        )
        if (!oggTranscode.isNullOrBlank()) {
            return sanitizeStreamUrl(oggTranscode)
        }
        val fallbackTranscode = buildUniversalTranscodeUrl(
            track = enrichedTrack.copy(streamUrl = rewritten),
            maxBitrate = targetBitrate
        )
        if (!fallbackTranscode.isNullOrBlank()) {
            return sanitizeStreamUrl(fallbackTranscode)
        }

        if (rewritten.contains("/library/parts/")) {
            return sanitizeStreamUrl(rewritten)
        }
        return sanitizeStreamUrl(fixTranscodeUrl(rewritten))
    }

    private fun rewriteWithActiveServer(rawUrl: String): String {
        val normalizedActive = resolveEffectiveServerUrl()
        if (normalizedActive.isBlank()) return rawUrl
        return try {
            val fullInput = if (rawUrl.startsWith("/")) "$normalizedActive$rawUrl" else rawUrl
            val uri = Uri.parse(fullInput)
            val path = uri.path ?: ""
            if (path.contains("/library/parts/") || path.contains("/music/:/transcode/") || path.contains("/library/metadata/")) {
                val token = if (activeToken.isNotBlank()) {
                    activeToken
                } else {
                    uri.getQueryParameter("X-Plex-Token")
                        ?: uri.getQueryParameter("token")
                        ?: ""
                }
                val queryParams = mutableListOf<String>()
                for (name in uri.queryParameterNames) {
                    if (!name.equals("X-Plex-Token", ignoreCase = true) && !name.equals("token", ignoreCase = true)) {
                        val value = uri.getQueryParameter(name)
                        if (value != null) queryParams.add("$name=${Uri.encode(value)}")
                    }
                }
                if (token.isNotEmpty()) {
                    queryParams.add("X-Plex-Token=$token")
                }
                val queryString = if (queryParams.isNotEmpty()) "?" + queryParams.joinToString("&") else ""
                val decodedPath = Uri.decode(path)
                val safePath = Uri.encode(decodedPath, "/:@-_.~")
                "$normalizedActive$safePath$queryString"
            } else {
                fullInput
            }
        } catch (_: Exception) {
            rawUrl
        }
    }

    val storageManager: com.example.data.storage.ZuneStorageManager
        get() = audioCacheManager.storageManager

    /**
     * Builds the stream URL targeting an exact [AudioQualityTier] and optional [offsetSeconds]
     * (used by both the multi-pass Queue Prefetch Planner and the YouTube-style Dual-Deck ABR handoff).
     */
    internal suspend fun buildStreamUrlForTier(
        track: Track,
        tier: AudioQualityTier,
        offsetSeconds: Long = 0L,
        sessionScope: String? = null
    ): String? {
        ensureServerCredentialsLoaded()
        val enriched = enrichTrackFromLibraryIndex(track)
        val rawUrl = enriched.streamUrl.trim()
        val rewritten = if (rawUrl.isNotBlank()) rewriteWithActiveServer(rawUrl) else ""

        if (tier.isOriginal) {
            if (rewritten.contains("/library/parts/")) {
                return sanitizeStreamUrl(rewritten)
            }
            val resolvedDirect = withContext(Dispatchers.IO) {
                resolveDirectPartUrlFromMetadata(enriched)?.also { resolved ->
                    val key = enriched.ratingKey.ifBlank { enriched.id }
                    if (key.isNotBlank()) {
                        onStreamUrlResolved?.invoke(key, resolved)
                    }
                }
            }
            if (!resolvedDirect.isNullOrBlank()) {
                return sanitizeStreamUrl(resolvedDirect)
            }
            return buildBitPerfectDirectUrl(enriched, offsetSeconds = offsetSeconds, sessionScope = sessionScope)?.let { sanitizeStreamUrl(it) }
        }

        val targetTrack = if (rewritten.isNotBlank()) enriched.copy(streamUrl = rewritten) else enriched
        val oggUrl = buildPlexOggTranscodeUrl(
            track = targetTrack,
            maxBitrate = tier.bitrateKbps,
            audioCodec = "opus",
            offsetSeconds = offsetSeconds,
            sessionScope = sessionScope
        )
        if (!oggUrl.isNullOrBlank()) return sanitizeStreamUrl(oggUrl)
        return buildUniversalTranscodeUrl(
            track = targetTrack,
            maxBitrate = tier.bitrateKbps,
            offsetSeconds = offsetSeconds,
            sessionScope = sessionScope
        )?.let { sanitizeStreamUrl(it) }
    }

    /**
     * Refreshes the reactive per-track buffer visual dot map in [PlaybackState.queueBufferStates]
     * so the Play Queue drawer displays live survival / high-tier / original buffer readiness.
     */
    internal fun refreshQueueBufferStates() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return
        queueBufferStatesJob?.cancel()
        queueBufferStatesJob = playerScope.launch(Dispatchers.IO) {
            val currentState = _playbackState.value
            val queueSnapshot = currentState.queue
            if (queueSnapshot.isEmpty()) return@launch
            val center = currentState.queueIndex.coerceIn(0, queueSnapshot.lastIndex)
            val startIdx = (center - 15).coerceAtLeast(0)
            val endIdx = (center + 45).coerceAtMost(queueSnapshot.lastIndex)
            val map = LinkedHashMap<String, TrackBufferVisualState>((endIdx - startIdx + 1).coerceAtLeast(1))
            for (idx in startIdx..endIdx) {
                if (!isActive) return@launch
                val trk = queueSnapshot[idx]
                val key = trk.ratingKey.ifBlank { trk.id }
                if (key.isBlank()) continue
                val isOffline = trk.isLocalDevice || storageManager.isDownloaded(key)
                map[key] = audioCacheManager.getBufferVisualState(
                    ratingKey = key,
                    isOfflineDownloaded = isOffline,
                    expectedDurationMs = trk.durationMs
                )
            }
            if (!isActive) return@launch
            _playbackState.update { cur ->
                if (cur.queueBufferStates == map) cur else cur.copy(queueBufferStates = map)
            }
        }
    }

    /**
     * Multi-Pass Adaptive Queue Prefetch Planner:
     * - Weak/unstable network: buffers compact 64–96 kbps Ogg Opus survival copies for 3 to 5 upcoming tracks.
     * - Strong/recovering network: pre-buffers immediate next track deeply at Original/high tier AND
     *   opportunistically promotes any survival-cached upcoming tracks (+1..+3) to higher quality.
     */
    internal fun prefetchNextTrackInQueue(maxLookahead: Int = 5) {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return

        if (isOfflineModeForced) {
            refreshQueueBufferStates()
            return
        }

        val stabilitySnapshot = networkMonitor.computeStabilitySnapshot()
        if (!stabilitySnapshot.isConnected) {
            refreshQueueBufferStates()
            return
        }

        val configuredLookahead = currentSettings.predictiveQueueLookaheadTracks.coerceIn(3, 10)
        val effectiveLookahead = maxOf(
            maxLookahead,
            configuredLookahead,
            stabilitySnapshot.recommendedLookaheadTracks
        )
            .coerceIn(1, 10)
            .coerceAtMost(state.queue.size)

        val upcomingPairs = mutableListOf<Pair<Int, Track>>()
        var cursorIndex = state.queueIndex
        val seenIndices = HashSet<Int>()
        for (step in 0 until effectiveLookahead) {
            val candidateIdx = resolveNextTrackIndex(
                queueSize = state.queue.size,
                currentIndex = cursorIndex,
                repeatMode = state.repeatMode,
                isNaturalCompletion = false
            ) ?: break
            if (candidateIdx !in state.queue.indices || candidateIdx == state.queueIndex || !seenIndices.add(candidateIdx)) {
                break
            }
            val rawNext = state.queue[candidateIdx]
            val enriched = enrichTrackFromLibraryIndex(rawNext)
            if (enriched != rawNext) {
                _playbackState.update { curState ->
                    if (candidateIdx in curState.queue.indices && isSameTrack(curState.queue[candidateIdx], rawNext)) {
                        val mutableQ = curState.queue.toMutableList()
                        mutableQ[candidateIdx] = enriched
                        curState.copy(queue = mutableQ)
                    } else curState
                }
            }
            upcomingPairs.add(candidateIdx to enriched)
            cursorIndex = candidateIdx
        }

        if (upcomingPairs.isEmpty()) {
            refreshQueueBufferStates()
            return
        }

        prefetchPlanJob?.cancel()
        prefetchPlanJob = playerScope.launch(Dispatchers.IO) {
            val upcomingTracks = upcomingPairs.map { it.second }
            val existingTierByKey = HashMap<String, AudioQualityTier?>()
            val hasDirectPrefixByKey = HashMap<String, Boolean>()
            val offlineKeys = HashSet<String>()

            for (trk in upcomingTracks) {
                if (!isActive) return@launch
                val key = trk.ratingKey.ifBlank { trk.id }
                if (key.isBlank()) continue
                if (trk.isLocalDevice || storageManager.isDownloaded(key)) {
                    offlineKeys.add(key)
                    existingTierByKey[key] = AudioQualityTier.ORIGINAL
                } else {
                    existingTierByKey[key] = audioCacheManager.getCachedTierForTrack(key, trk.durationMs)
                    hasDirectPrefixByKey[key] = audioCacheManager.getValidPartialPrefixFile(key) != null
                }
            }

            val plan = abrController.buildQueuePrefetchPlan(
                upcomingTracks = upcomingTracks,
                existingCachedTierByKey = existingTierByKey,
                hasDirectPrefixByKey = hasDirectPrefixByKey,
                offlineKeys = offlineKeys,
                snapshot = stabilitySnapshot,
                alwaysTranscodeOnMobileData = currentSettings.alwaysTranscodeOnMobileData,
                mobileDataMaxBitrateKbps = currentSettings.mobileDataMaxBitrateKbps,
                adaptiveStreamingEnabled = currentSettings.adaptiveAudioStreamingEnabled,
                bitPerfectActive = isEffectiveBitPerfectActive(),
                desiredLookaheadTracks = configuredLookahead
            )

            for (directive in plan) {
                if (!isActive) return@launch
                val url = buildStreamUrlForTier(
                    track = directive.track,
                    tier = directive.targetTier,
                    sessionScope = "pf"
                ) ?: continue
                val candidates = buildAdaptiveCandidateUrls(directive.track, url)
                Log.i(
                    "MusicPlayerManager",
                    "Queue prefetch (+${directive.queueOffset}, tier=${directive.targetTier}, survival=${directive.isSurvivalPass}, promote=${directive.isQualityPromotion}): '${directive.track.title}'"
                )
                audioCacheManager.prefetchTrack(
                    ratingKey = directive.ratingKey,
                    directUrl = url,
                    candidateUrls = candidates,
                    maxPrefetchBytes = directive.maxPrefetchBytes,
                    targetTier = directive.targetTier,
                    expectedDurationMs = directive.track.durationMs
                )
            }
            if (isActive) {
                refreshQueueBufferStates()
            }
        }
    }

    /**
     * Returns `true` when the device is on Wi-Fi / unmetered ethernet (safe for background
     * predictive Radio Station & Smart Playlist warming).
     */
    fun isOnWifiOrUnmetered(): Boolean {
        val snap = networkMonitor.computeStabilitySnapshot()
        return snap.isConnected && !snap.isCellularOrMetered
    }

    /**
     * Returns `true` when [track] can start playback immediately with zero network wait
     * (either on-device local file, permanently downloaded, or smart-cached / head-buffered).
     */
    fun isTrackInstantReady(track: Track): Boolean {
        if (track.isLocalDevice) return true
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return false
        if (storageManager.isDownloaded(key)) return true
        val state = audioCacheManager.getBufferVisualState(
            ratingKey = key,
            isOfflineDownloaded = false,
            expectedDurationMs = track.durationMs
        )
        return state == TrackBufferVisualState.ORIGINAL_OR_OFFLINE ||
            state == TrackBufferVisualState.HIGH_READY ||
            state == TrackBufferVisualState.SURVIVAL_READY
    }

    val audioCacheVersion: StateFlow<Long>
        get() = audioCacheManager.cacheVersion

    fun ensureAudioProxyHealthy(): Boolean = audioCacheManager.ensureProxyServerRunning()

    /**
     * Returns `true` only when [track] can play 100% offline right now (on-device local audio,
     * permanent offline download, or complete smart-cached audio file — never a partial prefix chunk).
     */
    fun isTrackPlayableOffline(track: Track): Boolean {
        if (track.isLocalDevice) return true
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return false
        return audioCacheManager.isTrackPlayableOffline(
            ratingKey = key,
            isOfflineDownloaded = storageManager.isDownloaded(key),
            expectedDurationMs = track.durationMs
        )
    }

    /**
     * Returns all Plex/Jellyfin track ratingKeys that currently have a complete, offline-playable
     * audio file stored in permanent downloads or smart cache.
     */
    fun listOfflineReadyTrackKeys(): Set<String> {
        val result = LinkedHashSet<String>()
        result.addAll(storageManager.downloadedTracks.value.keys)
        result.addAll(audioCacheManager.listFullyCachedTrackKeys())
        return result
    }

    /**
     * Resolves the current disk/buffer visual state for [track].
     */
    fun getTrackBufferState(track: Track): TrackBufferVisualState {
        if (track.isLocalDevice) return TrackBufferVisualState.ORIGINAL_OR_OFFLINE
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return TrackBufferVisualState.NONE
        return audioCacheManager.getBufferVisualState(
            ratingKey = key,
            isOfflineDownloaded = storageManager.isDownloaded(key),
            expectedDurationMs = track.durationMs
        )
    }

    /**
     * Triggers an isolated, playback-yielding predictive prefetch for a Radio Station, Smart
     * Playlist, or Resume Flow track across Plex or Jellyfin, saving a **complete, offline-playable**
     * audio file into smart cache so warmed songs play cleanly even with zero network signal.
     */
    suspend fun triggerPredictiveTrackWarm(track: Track, isLeadTrack: Boolean = true): Boolean {
        if (track.isLocalDevice) return true
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return false
        if (isTrackPlayableOffline(track)) return true

        val snapshot = networkMonitor.computeStabilitySnapshot()
        if (!snapshot.isConnected) return false

        val enriched = enrichTrackFromLibraryIndex(track)
        val isLossless = isLosslessTrack(enriched)
        val targetTier = abrController.resolveInitialTierForNewTrack(
            snapshot = snapshot,
            sourceBitrateKbps = abrController.parseEstimatedTrackBitrateKbps(enriched, isLossless),
            isLosslessSource = isLossless,
            alwaysTranscodeOnMobileData = currentSettings.alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = currentSettings.mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = currentSettings.adaptiveAudioStreamingEnabled,
            bitPerfectActive = isEffectiveBitPerfectActive(),
            isAvailableOffline = false
        )
        val url = buildStreamUrlForTier(
            track = enriched,
            tier = targetTier,
            sessionScope = "pred"
        ) ?: return false
        val candidates = buildAdaptiveCandidateUrls(enriched, url)
        // Always cache the COMPLETE track (maxPrefetchBytes = 0L) into smart_cache so warmed quick-play
        // songs are genuinely playable offline rather than unplayable 640KB partial head chunks.
        audioCacheManager.prefetchTrack(
            ratingKey = key,
            directUrl = url,
            candidateUrls = candidates,
            maxPrefetchBytes = 0L,
            targetTier = targetTier,
            expectedDurationMs = enriched.durationMs
        )
        return true
    }

    /**
     * Triggers a YouTube-style seamless mid-song quality upgrade or protective step-down on the
     * currently playing track using [SeamlessAbrHandoffCoordinator].
     */
    private fun initiateSeamlessQualitySwitch(
        track: Track,
        targetTier: AudioQualityTier,
        isUpgrade: Boolean,
        reason: String
    ) {
        val ratingKey = track.ratingKey.ifBlank { track.id }
        if (ratingKey.isBlank() || seamlessAbrCoordinator.isHandoffInProgress) return
        if (isEffectiveBitPerfectActive() || isPermanentlyDownloadedOffline(track)) return

        Log.i(
            "MusicPlayerManager",
            "Initiating YouTube-style seamless ABR ${if (isUpgrade) "UPGRADE" else "STEP-DOWN"}: $activePlayingTier -> $targetTier ($reason)"
        )

        seamlessAbrCoordinator.startHandoff(
            ratingKey = ratingKey,
            targetTier = targetTier,
            isUpgrade = isUpgrade,
            resolveTargetStreamUrl = { targetPosMs ->
                val offsetSec = if (targetTier.isOriginal) 0L else (targetPosMs / 1000L).coerceAtLeast(1L)
                val resolvedUrl = buildStreamUrlForTier(
                    track = track,
                    tier = targetTier,
                    offsetSeconds = offsetSec,
                    sessionScope = "abr"
                ) ?: return@startHandoff null
                val candidates = buildAdaptiveCandidateUrls(track, resolvedUrl)
                val isOffsetTranscode = !targetTier.isOriginal && offsetSec > 0L
                val streamUri = if (isOffsetTranscode) {
                    // Route offset transcodes through the loopback proxy in noCache pass-through mode so
                    // byte-0 disk caches are untouched WHILE continuous real-world throughput telemetry keeps running!
                    Uri.parse(
                        audioCacheManager.getProxyStreamUrl(
                            ratingKey = ratingKey,
                            directUrl = resolvedUrl,
                            candidateUrls = candidates,
                            bypassLocalCache = true,
                            noCache = true,
                            expectedDurationMs = track.durationMs
                        )
                    )
                } else {
                    // Direct Play Original uses loopback proxy with bypassLocalCache=true so an old survival file isn't returned
                    Uri.parse(
                        audioCacheManager.getProxyStreamUrl(
                            ratingKey = ratingKey,
                            directUrl = resolvedUrl,
                            candidateUrls = candidates,
                            bypassLocalCache = true,
                            expectedDurationMs = track.durationMs
                        )
                    )
                }
                Triple(streamUri, if (isOffsetTranscode) offsetSec * 1000L else 0L, resolvedUrl)
            },
            getPrimaryPlayer = { exoPlayer },
            getPrimaryPositionMs = {
                val p = exoPlayer
                if (p != null) {
                    (try { p.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }) + transcodeSeekOffsetMs
                } else {
                    _playbackState.value.positionMs
                }
            },
            isStillValidForHandoff = {
                val st = _playbackState.value
                val curKey = st.currentTrack?.ratingKey?.ifBlank { st.currentTrack.id }.orEmpty()
                val p = exoPlayer
                curKey == ratingKey &&
                    st.isPlaying &&
                    p != null &&
                    p.isPlaying &&
                    !isEffectiveBitPerfectActive() &&
                    lastManualSeekPositionMs < 0L
            },
            getTargetVolume = {
                if (isAudioFocusDucked) 0.2f else 1.0f
            },
            onTransitionStateChanged = { abrState ->
                _playbackState.update { it.copy(abrTransitionState = abrState) }
            },
            onPromoteStandbyPlayer = { newPlayer, oldPlayer, newTier, newOffsetMs, newResolvedUrl ->
                runOnPlayerMainThread {
                    val previousAttemptUrl = currentAttemptUrl
                    val oldListener = primaryPlayerListener
                    if (oldListener != null) {
                        try { oldPlayer.removeListener(oldListener) } catch (_: Exception) {}
                    }
                    exoPlayer = newPlayer
                    transcodeSeekOffsetMs = newOffsetMs
                    currentAttemptUrl = newResolvedUrl
                    activePlayingTier = newTier
                    isPlayingFromLocalCacheFile = false
                    attachPrimaryPlayerListener(newPlayer)
                    usbDacRouter.applyRoutingToPlayer(
                        exoPlayer = newPlayer,
                        settings = currentSettings,
                        track = track,
                        resolvedStreamUrl = newResolvedUrl
                    )
                    try {
                        oldPlayer.stop()
                        oldPlayer.release()
                    } catch (_: Exception) {}
                    if (!previousAttemptUrl.isNullOrBlank() && previousAttemptUrl != newResolvedUrl) {
                        audioCacheManager.stopPlexTranscodeSessionAsync(previousAttemptUrl)
                    }

                    val snap = networkMonitor.computeStabilitySnapshot()
                    abrController.onSwitchCommitted(newTier, snap)
                    val newLabel = resolveQualityLabelForTrack(track, newTier.bitrateKbps)
                    _playbackState.update {
                        it.copy(
                            activeQualityTier = newTier,
                            effectiveAudioBitrateKbps = newTier.bitrateKbps,
                            adaptiveAudioQualityLabel = newLabel,
                            abrTransitionState = AbrTransitionState(AbrTransitionPhase.IDLE, null),
                            isBuffering = false
                        )
                    }
                    syncSystemMediaSession()
                    // Re-evaluate upcoming queue promotion now that network supported a higher tier
                    if (isUpgrade) {
                        prefetchNextTrackInQueue()
                    }
                }
            },
            onHandoffAborted = {
                abrController.onSwitchAborted()
            }
        )
    }

    fun downloadTrack(track: Track) {
        val url = getPlayableUrl(track)
        val candidates = buildAdaptiveCandidateUrls(track, url)
        val isWifi = networkMonitor.connectivityState.value.type == NetworkType.WIFI
        storageManager.downloadTrack(track, url, candidates, isWifiConnected = isWifi)
    }

    fun downloadAlbum(album: Album, tracks: List<Track>) {
        val isWifi = networkMonitor.connectivityState.value.type == NetworkType.WIFI
        storageManager.downloadAlbum(
            album = album,
            tracks = tracks,
            resolveStreamUrl = { getPlayableUrl(it) },
            isWifiConnected = isWifi
        )
    }

    fun removeDownload(ratingKey: String) {
        storageManager.removeDownload(ratingKey)
    }

    fun buildBitPerfectDirectUrl(
        track: Track,
        offsetSeconds: Long = 0L,
        sessionScope: String? = null
    ): String? {
        ensureServerCredentialsLoaded()
        val enriched = enrichTrackFromLibraryIndex(track)
        val rawUrl = enriched.streamUrl.trim()
        if (rawUrl.isNotBlank() && rawUrl.contains("/library/parts/")) {
            return sanitizeStreamUrl(rewriteWithActiveServer(rawUrl))
        }

        val uri = if (rawUrl.isNotBlank()) {
            try { Uri.parse(rawUrl) } catch (_: Throwable) { null }
        } else null
        val token = activeToken.trim().ifBlank {
            safeQueryParam(uri, "X-Plex-Token")
                ?: safeQueryParam(uri, "token")
                ?: ""
        }
        val effectiveActive = resolveEffectiveServerUrl()
        val baseUrl = com.example.data.remote.PlexApiClient.normalizeServerUrl(
            effectiveActive.ifBlank { if (rawUrl.isNotBlank()) extractBaseUrl(rawUrl, uri) else "" }
        )
        val key = enriched.ratingKey.trim().ifEmpty { enriched.id.trim() }
        if (baseUrl.isBlank() || key.isBlank()) return null

        val safeKey = Uri.encode(key)
        val safeToken = if (token.isNotBlank()) Uri.encode(token) else ""
        val clientId = persistentClientIdentifier.trim()
            .ifBlank { com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID }
        val encodedDeviceName = Uri.encode(
            com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context)
        )
        val sessionId = allocateScopedPlexSessionId(sessionScope)
        val offsetParam = if (offsetSeconds > 0L) "&offset=$offsetSeconds" else ""
        return "$baseUrl/music/:/transcode/universal/start?path=%2Flibrary%2Fmetadata%2F$safeKey&mediaIndex=0&partIndex=0&protocol=http&fastSeek=1&directPlay=1&directStream=1&maxAudioBitrate=99999&audioCodec=flac$offsetParam&session=$sessionId&X-Plex-Session-Identifier=$sessionId&X-Plex-Platform=Generic&X-Plex-Product=Plexamp&X-Plex-Version=4.0&X-Plex-Device=Android&X-Plex-Device-Name=$encodedDeviceName&X-Plex-Token=$safeToken&X-Plex-Client-Identifier=$clientId"
    }

    /**
     * Builds a Plex Universal Transcoder URL targeting the Ogg container (`start.ogg`) with
     * Opus or Vorbis encoding and `directPlay=0&directStream=0` so Plex actively transcodes
     * high-bitrate / lossless files into a compact, network-friendly Ogg stream.
     *
     * Uses a single persistent device [persistentClientIdentifier] and a [persistentMediaSessionId]-prefixed
     * session ID (isolated per scope when [sessionScope] is provided) so background prefetches, ABR decks,
     * and live playback never collide on Plex's transcoder.
     */
    fun buildPlexOggTranscodeUrl(
        track: Track,
        maxBitrate: Int = 192,
        audioCodec: String = "opus",
        offsetSeconds: Long = 0L,
        sessionScope: String? = null
    ): String? {
        ensureServerCredentialsLoaded()
        val enriched = enrichTrackFromLibraryIndex(track)
        val rawUrl = enriched.streamUrl.trim()
        val uri = if (rawUrl.isNotBlank()) {
            try { Uri.parse(rawUrl) } catch (_: Throwable) { null }
        } else null
        val token = activeToken.trim().ifBlank {
            safeQueryParam(uri, "X-Plex-Token")
                ?: safeQueryParam(uri, "token")
                ?: ""
        }

        val effectiveActive = resolveEffectiveServerUrl()
        val baseUrl = com.example.data.remote.PlexApiClient.normalizeServerUrl(
            effectiveActive.ifBlank { if (rawUrl.isNotBlank()) extractBaseUrl(rawUrl, uri) else "" }
        )
        val key = enriched.ratingKey.trim().ifEmpty { enriched.id.trim() }
        if (baseUrl.isBlank() || key.isBlank()) return null

        val safeKey = Uri.encode(key)
        val safeToken = if (token.isNotBlank()) Uri.encode(token) else ""
        val safeBitrate = maxBitrate.coerceIn(64, 320)
        val safeCodec = if (audioCodec.equals("vorbis", ignoreCase = true)) "vorbis" else "opus"
        val clientId = persistentClientIdentifier.trim()
            .ifBlank { com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID }
        val encodedDeviceName = Uri.encode(
            com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context)
        )
        val sessionId = allocateScopedPlexSessionId(sessionScope)
        val offsetParam = if (offsetSeconds > 0L) "&offset=$offsetSeconds" else ""
        val profileExtra = Uri.encode(
            "add-transcode-target(type=musicProfile&context=streaming&protocol=http&container=ogg&audioCodec=$safeCodec&replace=true)" +
                "+add-limitation(scope=musicTranscodeTarget&scopeName=$safeCodec&type=upperBound&name=audio.bitrate&value=$safeBitrate&replace=true)"
        )
        return "$baseUrl/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F$safeKey&mediaIndex=0&partIndex=0&protocol=http&fastSeek=1&directPlay=0&directStream=0&container=ogg&maxAudioBitrate=$safeBitrate&musicBitrate=$safeBitrate&audioCodec=$safeCodec$offsetParam&X-Plex-Client-Profile-Extra=$profileExtra&session=$sessionId&X-Plex-Session-Identifier=$sessionId&X-Plex-Platform=Generic&X-Plex-Product=Plexamp&X-Plex-Version=4.0&X-Plex-Device=Android&X-Plex-Device-Name=$encodedDeviceName&X-Plex-Token=$safeToken&X-Plex-Client-Identifier=$clientId"
    }

    fun buildUniversalTranscodeUrl(
        track: Track,
        platformProfile: String = "Chrome",
        maxBitrate: Int = 320,
        directStream: Int = 0,
        offsetSeconds: Long = 0L,
        sessionScope: String? = null
    ): String? {
        ensureServerCredentialsLoaded()
        val enriched = enrichTrackFromLibraryIndex(track)
        val rawUrl = enriched.streamUrl.trim()
        if (rawUrl.isBlank() && activeServerUrl.isBlank()) return null

        val uri = if (rawUrl.isNotBlank()) {
            try { Uri.parse(rawUrl) } catch (_: Throwable) { null }
        } else null
        val token = activeToken.trim().ifBlank {
            safeQueryParam(uri, "X-Plex-Token")
                ?: safeQueryParam(uri, "token")
                ?: ""
        }

        val effectiveActive = resolveEffectiveServerUrl()
        val baseUrl = com.example.data.remote.PlexApiClient.normalizeServerUrl(
            effectiveActive.ifBlank { if (rawUrl.isNotBlank()) extractBaseUrl(rawUrl, uri) else "" }
        )
        val key = enriched.ratingKey.trim().ifEmpty { enriched.id.trim() }
        if (baseUrl.isBlank() || key.isBlank()) return null

        val safeKey = Uri.encode(key)
        val safeToken = if (token.isNotBlank()) Uri.encode(token) else ""
        val safeBitrate = maxBitrate.coerceIn(64, 320)
        val clientId = persistentClientIdentifier.trim()
            .ifBlank { com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID }
        val encodedDeviceName = Uri.encode(
            com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context)
        )
        val sessionId = allocateScopedPlexSessionId(sessionScope)
        val offsetParam = if (offsetSeconds > 0L) "&offset=$offsetSeconds" else ""
        val product = if (platformProfile == "Android") "Plexamp" else "Plex%20Web"
        val profileExtra = Uri.encode(
            "add-transcode-target(type=musicProfile&context=streaming&protocol=http&container=mp3&audioCodec=mp3&replace=true)" +
                "+add-limitation(scope=musicTranscodeTarget&scopeName=mp3&type=upperBound&name=audio.bitrate&value=$safeBitrate&replace=true)"
        )
        return "$baseUrl/music/:/transcode/universal/start.mp3?path=%2Flibrary%2Fmetadata%2F$safeKey&mediaIndex=0&partIndex=0&protocol=http&fastSeek=1&directPlay=0&directStream=$directStream&container=mp3&maxAudioBitrate=$safeBitrate&musicBitrate=$safeBitrate&audioCodec=mp3$offsetParam&X-Plex-Client-Profile-Extra=$profileExtra&session=$sessionId&X-Plex-Session-Identifier=$sessionId&X-Plex-Platform=$platformProfile&X-Plex-Product=$product&X-Plex-Version=4.0&X-Plex-Device=Android&X-Plex-Device-Name=$encodedDeviceName&X-Plex-Token=$safeToken&X-Plex-Client-Identifier=$clientId"
    }

    /**
     * Synthesizes candidate fallback URLs ordered by adaptive Ogg bitrate (Opus -> Vorbis -> MP3 -> Direct `/library/parts/`)
     * followed by alternate server host routes so proxy playback automatically steps down or falls back to direct stream
     * when a server's transcoder or route is unavailable.
     */
    fun buildAdaptiveCandidateUrls(track: Track, primaryUrl: String): List<String> {
        resolveEffectiveServerUrl()
        val sameHostCandidates = mutableListOf<String>()
        val altHostCandidates = mutableListOf<String>()
        val parsedPrimaryUri = try { Uri.parse(primaryUrl) } catch (_: Exception) { null }
        val primaryOffsetSec = if (primaryUrl.contains("/music/:/transcode/", ignoreCase = true)) {
            (safeQueryParam(parsedPrimaryUri, "offset")?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        } else {
            0L
        }

        fun addIfUnique(target: MutableList<String>, rawCandidate: String?) {
            if (rawCandidate.isNullOrBlank()) return
            val sanitized = sanitizeStreamUrl(rawCandidate)
            if (sanitized.isNotBlank() && sanitized != primaryUrl && !sameHostCandidates.contains(sanitized) && !altHostCandidates.contains(sanitized)) {
                target.add(sanitized)
            }
        }

        val isBitPerfect = isEffectiveBitPerfectActive()
        val isOnCellular = networkMonitor.isOnMobileData()
        val rewrittenRaw = rewriteWithActiveServer(track.streamUrl.trim())
        val directPartsUrl = if (rewrittenRaw.contains("/library/parts/")) sanitizeStreamUrl(rewrittenRaw) else null
        val isPrimaryServerTranscode = primaryUrl.contains("/music/:/transcode/", ignoreCase = true) &&
            !primaryUrl.contains("directPlay=1", ignoreCase = true) &&
            !primaryUrl.contains("directStream=1", ignoreCase = true)

        val recBitrate = resolveTargetBitrateForTrack(track)
        if (primaryOffsetSec > 0L) {
            // When resuming mid-song via a Plex offset transcode, EVERY failover candidate must
            // preserve offset= and force server-side transcoding (directPlay=0&directStream=0).
            // Never fail over to 0:00 direct /library/parts/ or directStream=1 URLs while
            // transcodeSeekOffsetMs > 0, or playback restarts from 0:00 with inflated duration!
            val stepDownBitrates = when {
                recBitrate == 0 || recBitrate >= 320 -> listOf(256, 192, 128, 96, 64)
                recBitrate >= 256 -> listOf(192, 128, 96, 64)
                recBitrate >= 192 -> listOf(128, 96, 64)
                recBitrate >= 128 -> listOf(96, 64)
                else -> listOf(64)
            }
            for (fallbackRate in stepDownBitrates) {
                addIfUnique(
                    sameHostCandidates,
                    buildPlexOggTranscodeUrl(
                        track = track,
                        maxBitrate = fallbackRate,
                        audioCodec = "opus",
                        offsetSeconds = primaryOffsetSec,
                        sessionScope = "cand"
                    )
                )
            }
            val vorbisFallbackRate = stepDownBitrates.firstOrNull() ?: 128
            addIfUnique(
                sameHostCandidates,
                buildPlexOggTranscodeUrl(
                    track = track,
                    maxBitrate = vorbisFallbackRate,
                    audioCodec = "vorbis",
                    offsetSeconds = primaryOffsetSec,
                    sessionScope = "cand"
                )
            )
            addIfUnique(
                sameHostCandidates,
                buildUniversalTranscodeUrl(
                    track = track,
                    maxBitrate = vorbisFallbackRate.coerceAtLeast(128),
                    directStream = 0,
                    offsetSeconds = primaryOffsetSec,
                    sessionScope = "cand"
                )
            )
        } else if (isPrimaryServerTranscode || (!isBitPerfect && recBitrate > 0)) {
            // Explicit server-side transcode stream (e.g., Mobile Data Server-Side Transcoding):
            // include clean server-side transcode codec failovers (Opus -> Vorbis -> MP3).
            val targetBitrate = if (recBitrate > 0) {
                recBitrate
            } else {
                safeQueryParam(parsedPrimaryUri, "maxAudioBitrate")?.toIntOrNull()?.coerceIn(64, 320) ?: 192
            }
            val stepDownBitrates = if (currentSettings.adaptiveAudioStreamingEnabled || isPrimaryServerTranscode) {
                when {
                    targetBitrate >= 320 -> listOf(256, 192, 128, 96, 64)
                    targetBitrate >= 256 -> listOf(192, 128, 96, 64)
                    targetBitrate >= 192 -> listOf(128, 96, 64)
                    targetBitrate >= 128 -> listOf(96, 64)
                    else -> listOf(64)
                }
            } else {
                listOf(targetBitrate)
            }
            for (fallbackRate in stepDownBitrates) {
                addIfUnique(sameHostCandidates, buildPlexOggTranscodeUrl(track, maxBitrate = fallbackRate, audioCodec = "opus", sessionScope = "cand"))
            }
            val vorbisFallbackRate = stepDownBitrates.firstOrNull() ?: targetBitrate
            addIfUnique(sameHostCandidates, buildPlexOggTranscodeUrl(track, maxBitrate = vorbisFallbackRate, audioCodec = "vorbis", sessionScope = "cand"))
            addIfUnique(sameHostCandidates, buildUniversalTranscodeUrl(track, maxBitrate = vorbisFallbackRate.coerceAtLeast(128), directStream = 0, sessionScope = "cand"))
            addIfUnique(sameHostCandidates, buildUniversalTranscodeUrl(track, maxBitrate = 320, directStream = 1, sessionScope = "cand"))
            addIfUnique(sameHostCandidates, directPartsUrl)
        } else {
            // Direct Original stream (Wi-Fi / unmetered, or Bit-Perfect, or Adaptive OFF):
            // NEVER inject cascading reduced-bitrate transcodes!
            // Keep Original direct playback & alternate host routes identical to Bit-Perfect.
            addIfUnique(sameHostCandidates, directPartsUrl)
            addIfUnique(sameHostCandidates, buildBitPerfectDirectUrl(track, sessionScope = "cand"))
        }

        // Prioritize alternate server host routes (Remote WAN -> Plex Relay -> LAN on Wi-Fi).
        // On Mobile Data, skip local LAN hosts when external routes exist so dead LAN IPs never stall playback.
        val externalHosts = candidateUrls
            .filter { it.isNotBlank() && !isLocalLanAddress(it) }
            .sortedBy { if (PlaybackDiagnosticsLog.isPlexRelayUrl(it)) 1 else 0 }
        val orderedHostCandidates = if (isOnCellular && externalHosts.isNotEmpty()) {
            externalHosts
        } else {
            externalHosts + candidateUrls.filter { it.isNotBlank() && isLocalLanAddress(it) }
        }
        val referenceForHost = if (primaryOffsetSec > 0L) primaryUrl else (directPartsUrl ?: primaryUrl)
        for (hostCandidate in orderedHostCandidates) {
            val expandedPrimary = withFreshTranscodeSession(
                PlexAudioCacheManager.expandCandidateUrl(hostCandidate, primaryUrl),
                "cand"
            )
            addIfUnique(altHostCandidates, expandedPrimary)
            if (primaryOffsetSec == 0L) {
                if (directPartsUrl != null && directPartsUrl != primaryUrl) {
                    val expandedDirect = PlexAudioCacheManager.expandCandidateUrl(hostCandidate, directPartsUrl)
                    addIfUnique(altHostCandidates, expandedDirect)
                } else if (referenceForHost.isNotBlank()) {
                    val expandedRef = withFreshTranscodeSession(
                        PlexAudioCacheManager.expandCandidateUrl(hostCandidate, referenceForHost),
                        "cand"
                    )
                    addIfUnique(altHostCandidates, expandedRef)
                }
            }
        }

        val merged = ArrayList<String>(sameHostCandidates.size + altHostCandidates.size)
        if (isOnCellular && isLocalLanAddress(primaryUrl) && altHostCandidates.isNotEmpty()) {
            merged.addAll(altHostCandidates)
            merged.addAll(sameHostCandidates)
        } else {
            val earlySame = minOf(1, sameHostCandidates.size)
            for (i in 0 until earlySame) merged.add(sameHostCandidates[i])
            merged.addAll(altHostCandidates)
            for (i in earlySame until sameHostCandidates.size) merged.add(sameHostCandidates[i])
        }
        return merged
    }

    private fun isLocalLanAddress(rawUrl: String): Boolean {
        return PlaybackDiagnosticsLog.isPrivateOrLanUrl(rawUrl)
    }

    private fun extractBaseUrl(rawUrl: String, uri: Uri? = try { Uri.parse(rawUrl) } catch (_: Exception) { null }): String {
        val rawOrigin = when {
            rawUrl.contains("/library/") -> rawUrl.substringBefore("/library/")
            rawUrl.contains("/music/") -> rawUrl.substringBefore("/music/")
            uri?.host != null -> "${uri.scheme}://${uri.authority}"
            else -> ""
        }
        return com.example.data.remote.PlexApiClient.normalizeServerUrl(rawOrigin)
    }

    internal fun fixTranscodeUrl(url: String): String {
        var fixed = url.trim()
        if (fixed.isBlank()) return fixed
        val clientId = persistentClientIdentifier.trim()
            .ifBlank { com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID }
        val baseSession = persistentMediaSessionId.trim()
            .ifBlank { com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID }
        val existingSession = Regex("session=([^&]+)").find(fixed)?.groupValues?.getOrNull(1).orEmpty()
        val sessionId = if (existingSession.isNotBlank() && existingSession.startsWith(baseSession)) {
            existingSession
        } else {
            allocateScopedPlexSessionId("play")
        }
        if (!fixed.contains("session=")) {
            fixed = if (fixed.contains("?")) "$fixed&session=$sessionId" else "$fixed?session=$sessionId"
        } else {
            fixed = fixed.replace(Regex("session=[^&]+"), "session=$sessionId")
        }
        if (!fixed.contains("X-Plex-Session-Identifier=")) {
            fixed += "&X-Plex-Session-Identifier=$sessionId"
        } else {
            fixed = fixed.replace(Regex("X-Plex-Session-Identifier=[^&]+"), "X-Plex-Session-Identifier=$sessionId")
        }
        if (!fixed.contains("X-Plex-Platform=")) {
            fixed += "&X-Plex-Platform=Chrome&X-Plex-Product=Plex%20Web&X-Plex-Version=4.0&X-Plex-Device=Android&audioCodec=mp3"
        }
        if (!fixed.contains("X-Plex-Client-Identifier=")) {
            fixed += "&X-Plex-Client-Identifier=$clientId"
        } else {
            fixed = fixed.replace(Regex("X-Plex-Client-Identifier=[^&]+"), "X-Plex-Client-Identifier=$clientId")
        }
        val encodedDeviceName = Uri.encode(
            com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context)
        )
        if (!fixed.contains("X-Plex-Device-Name=")) {
            fixed += "&X-Plex-Device-Name=$encodedDeviceName"
        }
        return fixed
    }

    /**
     * Queries Plex `/library/metadata/{ratingKey}` to resolve the direct `Part.key` stream URL
     * when a cached track has a blank, expired, or transcode-only URL stored in Room SQLite.
     * Checks the local whole-library index first so no network call is made if already indexed.
     */
    private fun resolveDirectPartUrlFromMetadata(track: Track): String? {
        val enriched = enrichTrackFromLibraryIndex(track)
        if (enriched.streamUrl.contains("/library/parts/")) {
            return sanitizeStreamUrl(rewriteWithActiveServer(enriched.streamUrl.trim()))
        }
        val key = enriched.ratingKey.ifEmpty { enriched.id }
        return resolveDirectPartUrlByRatingKey(key, enriched.streamUrl)
    }

    /**
     * Resolves a fresh `/library/parts/...` stream URL from the local library index or
     * Plex `/library/metadata/{ratingKey}` using active server credentials.
     */
    fun resolveDirectPartUrlByRatingKey(ratingKey: String, rawStreamUrl: String = ""): String? {
        ensureServerCredentialsLoaded()
        val key = ratingKey.trim()
        if (key.isBlank()) return null

        val indexedTrack = libraryIndexByKey[key]
        if (indexedTrack != null && indexedTrack.streamUrl.contains("/library/parts/")) {
            return sanitizeStreamUrl(rewriteWithActiveServer(indexedTrack.streamUrl.trim()))
        }

        val uri = if (rawStreamUrl.isNotBlank()) {
            try { Uri.parse(rawStreamUrl) } catch (_: Throwable) { null }
        } else null
        val token = activeToken.trim().ifBlank {
            safeQueryParam(uri, "X-Plex-Token")
                ?: safeQueryParam(uri, "token")
                ?: ""
        }
        if (token.isBlank()) return null

        val baseOrigins = LinkedHashSet<String>()
        val normalizedActive = com.example.data.remote.PlexApiClient.normalizeServerUrl(activeServerUrl)
        if (normalizedActive.isNotBlank()) baseOrigins.add(normalizedActive)
        if (rawStreamUrl.isNotBlank()) {
            val extracted = extractBaseUrl(rawStreamUrl, uri)
            if (extracted.isNotBlank()) baseOrigins.add(extracted)
        }
        for (cand in candidateUrls) {
            val norm = com.example.data.remote.PlexApiClient.normalizeServerUrl(cand)
            if (norm.isNotBlank()) baseOrigins.add(norm)
        }
        if (baseOrigins.isEmpty()) return null

        val safeClientId = safeHeaderValue(
            persistentClientIdentifier,
            com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID
        )
        val safeSessionId = safeHeaderValue(
            persistentMediaSessionId,
            com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID
        )
        val safeTokenHeader = safeHeaderValue(token)
        val encodedKey = Uri.encode(key)
        val encodedToken = Uri.encode(token)

        for (baseUrl in baseOrigins) {
            try {
                val metaUrl = "$baseUrl/library/metadata/$encodedKey?X-Plex-Token=$encodedToken"
                val safeDeviceName = safeHeaderValue(
                    com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context),
                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_DEVICE_NAME
                )
                val requestBuilder = Request.Builder()
                    .url(metaUrl)
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", safeClientId)
                    .header("X-Plex-Device-Name", safeDeviceName)
                    .header("X-Plex-Product", com.example.data.local.PlexServerStorage.PLEX_PRODUCT_NAME)
                    .header("X-Plex-Version", com.example.data.local.PlexServerStorage.PLEX_APP_VERSION)
                    .header("X-Plex-Platform", "Android")
                    .header("X-Plex-Session-Identifier", safeSessionId)
                if (safeTokenHeader.isNotEmpty()) {
                    requestBuilder.header("X-Plex-Token", safeTokenHeader)
                }
                val request = requestBuilder.build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val bodyStr = response.body?.string() ?: return@use
                    val root = JSONObject(bodyStr)
                    val container = root.optJSONObject("MediaContainer") ?: return@use
                    val metadataArr = container.optJSONArray("Metadata") ?: return@use
                    if (metadataArr.length() == 0) return@use
                    val metaObj = metadataArr.getJSONObject(0)
                    val mediaArr = metaObj.optJSONArray("Media") ?: return@use
                    if (mediaArr.length() == 0) return@use
                    val partArr = mediaArr.getJSONObject(0).optJSONArray("Part") ?: return@use
                    if (partArr.length() == 0) return@use
                    val partKey = partArr.getJSONObject(0).optString("key", "")
                    if (partKey.isNotEmpty()) {
                        val decodedPart = Uri.decode(partKey)
                        val safePart = Uri.encode(decodedPart, "/:@-_.~")
                        return "$baseUrl$safePart?X-Plex-Token=$encodedToken"
                    }
                }
            } catch (e: Throwable) {
                Log.w("MusicPlayerManager", "Could not resolve direct part key for ratingKey=$key from $baseUrl", e)
            }
        }
        return null
    }

    /**
     * Reconstructs stream URL by decoding existing percent-encoding first to prevent double-encoding
     * (%2520), then encoding path segments and parameters cleanly.
     */
    fun sanitizeStreamUrl(rawUrl: String): String {
        if (rawUrl.isBlank()) return rawUrl
        return try {
            val trimmed = rawUrl.trim()
            val uri = Uri.parse(trimmed)
            val scheme = uri.scheme ?: "http"
            val authority = uri.authority ?: return trimmed

            val pathSegments = uri.pathSegments
            val encodedPath = if (pathSegments.isEmpty()) {
                val rawPath = uri.path.orEmpty()
                if (rawPath.isNotEmpty()) {
                    val decoded = Uri.decode(rawPath)
                    Uri.encode(decoded, "/:@-_.~")
                } else ""
            } else {
                "/" + pathSegments.joinToString("/") { segment ->
                    val decoded = Uri.decode(segment)
                    Uri.encode(decoded, "-_.~@:")
                }
            }

            val rawQuery = uri.encodedQuery
            val sanitizedQuery = rawQuery?.replace(" ", "%20")

            val base = "$scheme://$authority$encodedPath"
            if (!sanitizedQuery.isNullOrEmpty()) "$base?$sanitizedQuery" else base
        } catch (e: Exception) {
            Log.w("MusicPlayerManager", "Failed to sanitize stream URL: ${com.example.data.remote.LogUrlRedactor.redact(rawUrl)}", e)
            rawUrl.replace(" ", "%20")
        }
    }

    /**
     * Returns a cached [LibraryCatalogIndex] spanning the ENTIRE library catalog (merged with
     * any active queue tracks not yet in the index), avoiding redundant rebuilds across DJ switches
     * and rolling auto-refills.
     */
    private fun getOrBuildWholeLibraryIndex(extraTracks: List<Track> = emptyList()): LibraryCatalogIndex {
        val baseCatalog = libraryCatalog
        val habits = listeningHabitsMap
        if (baseCatalog.isNotEmpty()) {
            val rev = LibraryCatalogIndex.computeCatalogRevision(baseCatalog, habits.size)
            val cached = cachedCatalogIndex
            val allExtraPresent = extraTracks.isEmpty() || (cached != null && extraTracks.all {
                cached.byKey.containsKey(LibraryCatalogIndex.trackKey(it))
            })
            if (cached != null && cached.revisionHash == rev && allExtraPresent) {
                return cached
            }
        }
        val combined = if (baseCatalog.isEmpty()) {
            extraTracks
        } else if (extraTracks.isEmpty()) {
            baseCatalog
        } else {
            val seen = HashSet<String>(baseCatalog.size + extraTracks.size)
            val merged = ArrayList<Track>(baseCatalog.size + extraTracks.size)
            for (t in baseCatalog) {
                if (seen.add(LibraryCatalogIndex.trackKey(t))) merged.add(t)
            }
            for (t in extraTracks) {
                if (seen.add(LibraryCatalogIndex.trackKey(t))) merged.add(t)
            }
            merged
        }
        val built = LibraryCatalogIndex.build(
            rawCatalog = combined,
            habitsByRatingKey = habits,
            deduplicateAlbumVariants = true
        )
        if (baseCatalog.isNotEmpty()) {
            cachedCatalogIndex = built
        }
        return built
    }

    /**
     * Automatically refills the active Whole-Library Shuffle or Plexamp Guest DJ queue
     * off the UI thread whenever playback nears the end of the queue.
     */
    private fun maybeTriggerAutoRefill() {
        val state = _playbackState.value
        if (!state.mixAutoRefillActive) return
        val remainingAhead = (state.queue.size - 1 - state.queueIndex).coerceAtLeast(0)
        if (remainingAhead > MixSessionState.DEFAULT_REFILL_THRESHOLD_REMAINING) return
        if (autoRefillJob?.isActive == true) return

        val activeDjMode = currentSettings.djMode
        if (activeDjMode != DjMode.OFF && sonicCapabilityState.isGuestDjEnabled) {
            val dataSource = resolveActiveSonicDataSource() ?: return
            val tailTrack = state.queue.lastOrNull() ?: state.currentTrack ?: return
            val freezeOrigin = djFreezeOriginTrack ?: state.currentTrack
            val usedSnapshot = HashSet(djSessionUsedKeys).apply {
                state.queue.forEach { add(LibraryCatalogIndex.trackKey(it)) }
            }
            autoRefillJob = playerScope.launch(Dispatchers.IO) {
                val refill = PlexampGuestDjEngine.refillQueue(
                    mode = activeDjMode,
                    tailAnchorTrack = tailTrack,
                    freezeOriginTrack = freezeOrigin,
                    dataSource = dataSource,
                    sonicAnalysisEnabled = sonicCapabilityState.isGuestDjEnabled,
                    alreadyUsedKeys = usedSnapshot,
                    batchSize = 18
                ) ?: return@launch
                if (refill.tracks.isEmpty() || !isActive) return@launch
                val enrichedNewTracks = refill.tracks.map { enrichTrackFromLibraryIndex(it) }
                withContext(Dispatchers.Main.immediate) {
                    if (currentSettings.djMode != activeDjMode) return@withContext
                    enrichedNewTracks.forEach { djSessionUsedKeys.add(LibraryCatalogIndex.trackKey(it)) }
                    _playbackState.update { cur ->
                        val existingKeys = cur.queue.mapTo(HashSet()) { LibraryCatalogIndex.trackKey(it) }
                        val appended = enrichedNewTracks.filter { LibraryCatalogIndex.trackKey(it) !in existingKeys }
                        if (appended.isEmpty()) cur else cur.copy(
                            queue = cur.queue + appended,
                            smartShuffleSummary = refill.summary,
                            mixAutoRefillActive = refill.canAutoRefill
                        )
                    }
                    syncSystemMediaSession()
                }
            }
            return
        }

        val session = activeMixSession ?: return
        val expectedSeed = session.sessionSeed
        autoRefillJob = playerScope.launch(Dispatchers.Default) {
            val index = getOrBuildWholeLibraryIndex(state.queue)
            if (index.size <= 1) return@launch
            val refillBatch = SmartShuffleEngine.refillSessionBatch(
                index = index,
                session = session,
                batchSize = MixSessionState.DEFAULT_REFILL_BATCH_SIZE
            )
            if (refillBatch.tracks.isEmpty() || !isActive) return@launch
            val enrichedNewTracks = refillBatch.tracks.map { enrichTrackFromLibraryIndex(it) }
            withContext(Dispatchers.Main.immediate) {
                if (activeMixSession?.sessionSeed != expectedSeed) return@withContext
                _playbackState.update { cur ->
                    val existingTailKeys = cur.queue.takeLast(12).mapTo(HashSet()) {
                        LibraryCatalogIndex.trackKey(it)
                    }
                    val appended = enrichedNewTracks.filter {
                        LibraryCatalogIndex.trackKey(it) !in existingTailKeys
                    }
                    if (appended.isEmpty()) cur else cur.copy(
                        queue = cur.queue + appended,
                        smartShuffleSummary = refillBatch.summary,
                        mixSampledCatalogSize = refillBatch.sampledCatalogSize
                    )
                }
                syncSystemMediaSession()
            }
        }
    }

    fun playTrack(track: Track, newQueue: List<Track> = listOf(track)) {
        val requestId = playRequestSeq.incrementAndGet()
        preBufferJob?.cancel()
        preBufferJob = null
        playTrackPrepareJob?.cancel()
        autoRefillJob?.cancel()
        restoreAtmosphereAfterVideoIfNeeded()

        val enrichedTrack = enrichTrackFromLibraryIndex(track)
        val nextKey = enrichedTrack.ratingKey.ifBlank { enrichedTrack.id }
        checkAndNotifySkipIfEarly(nextKey)

        val isShuffle = _playbackState.value.shuffle
        val isSmart = currentSettings.smartShuffleEnabled
        val activeDjMode = if (sonicCapabilityState.isGuestDjEnabled) currentSettings.djMode else DjMode.OFF
        val rawQueueSnapshot = if (newQueue.isEmpty()) listOf(enrichedTrack) else newQueue
        val needsBackgroundQueueBuild = rawQueueSnapshot.size > 80 || activeDjMode != DjMode.OFF

        if (!needsBackgroundQueueBuild) {
            val cleanBaseQueue = rawQueueSnapshot.map { enrichTrackFromLibraryIndex(it) }
            originalQueue = cleanBaseQueue

            val (activeQueue, summaryText) = if (isShuffle && isSmart) {
                val smartResult = SmartShuffleEngine.buildSmartShuffleQueue(
                    tracks = cleanBaseQueue,
                    anchorTrack = enrichedTrack,
                    habitsByRatingKey = listeningHabitsMap
                )
                smartResult.orderedQueue to smartResult.summary
            } else {
                buildOrderedQueue(
                    originalQueue = cleanBaseQueue,
                    anchorTrack = enrichedTrack,
                    shuffle = isShuffle,
                    smartShuffle = false,
                    habitsByRatingKey = listeningHabitsMap
                )
            }

            activeMixSession = null
            val targetIndex = activeQueue.indexOfFirst { isSameTrack(it, enrichedTrack) }.coerceAtLeast(0)
            val activeTrack = enrichTrackFromLibraryIndex(activeQueue.getOrNull(targetIndex) ?: enrichedTrack)

            _playbackState.update {
                it.copy(
                    currentTrack = activeTrack,
                    queue = activeQueue,
                    queueIndex = targetIndex,
                    smartShuffle = isSmart,
                    djMode = activeDjMode,
                    smartShuffleSummary = summaryText,
                    mixSampledCatalogSize = 0,
                    mixAutoRefillActive = false,
                    positionMs = 0L,
                    durationMs = activeTrack.durationMs,
                    isBuffering = true,
                    isPlaying = true,
                    isLoadingLyrics = false,
                    lyricsSource = if (activeTrack.lyrics.isNotBlank()) "Local Cache" else ""
                )
            }

            syncSystemMediaSession()
            onTrackStarted?.invoke(activeTrack)
            loadAndStart(url = "")
            return
        }

        // Large library queue or Plexamp Guest DJ session:
        // 1. Immediately publish the selected track and begin streaming on Dispatchers.IO (< 1ms on Main Thread)
        activeMixSession = null
        _playbackState.update {
            it.copy(
                currentTrack = enrichedTrack,
                queue = listOf(enrichedTrack),
                queueIndex = 0,
                smartShuffle = isSmart,
                djMode = activeDjMode,
                smartShuffleSummary = "",
                mixSampledCatalogSize = 0,
                mixAutoRefillActive = false,
                positionMs = 0L,
                durationMs = enrichedTrack.durationMs,
                isBuffering = true,
                isPlaying = true,
                isLoadingLyrics = false,
                lyricsSource = if (enrichedTrack.lyrics.isNotBlank()) "Local Cache" else ""
            )
        }

        syncSystemMediaSession()
        onTrackStarted?.invoke(enrichedTrack)
        loadAndStart(url = "")

        // 2. Build the full enriched / shuffled / Plexamp Guest DJ queue off the main thread, then atomically attach it.
        val habitsSnapshot = listeningHabitsMap
        playTrackPrepareJob = playerScope.launch(Dispatchers.IO) {
            val cleanBaseQueue = rawQueueSnapshot.map { enrichTrackFromLibraryIndex(it) }
            if (!isActive || playRequestSeq.get() != requestId) return@launch

            var newSession: MixSessionState? = null
            var sampledSize = 0
            var autoRefill = false

            val (activeQueue, summaryText) = if (activeDjMode != DjMode.OFF && sonicCapabilityState.isGuestDjEnabled) {
                val dataSource = resolveActiveSonicDataSource()
                val anchorIdx = cleanBaseQueue.indexOfFirst { isSameTrack(it, enrichedTrack) }
                val upcoming = if (anchorIdx >= 0 && anchorIdx + 1 < cleanBaseQueue.size) {
                    cleanBaseQueue.subList(anchorIdx + 1, cleanBaseQueue.size)
                } else {
                    cleanBaseQueue.filterNot { isSameTrack(it, enrichedTrack) }
                }
                val djResult = if (dataSource != null) {
                    PlexampGuestDjEngine.buildQueue(
                        mode = activeDjMode,
                        anchorTrack = enrichedTrack,
                        upcomingTracks = upcoming,
                        dataSource = dataSource,
                        sonicAnalysisEnabled = sonicCapabilityState.isGuestDjEnabled
                    )
                } else null

                if (djResult != null && djResult.tracks.isNotEmpty()) {
                    djFreezeOriginTrack = enrichedTrack
                    djSessionUsedKeys.clear()
                    djResult.tracks.forEach { djSessionUsedKeys.add(LibraryCatalogIndex.trackKey(it)) }
                    sampledSize = djResult.tracks.size
                    autoRefill = djResult.canAutoRefill
                    djResult.tracks.map { enrichTrackFromLibraryIndex(it) } to djResult.summary
                } else {
                    cleanBaseQueue to ""
                }
            } else if (isShuffle && cleanBaseQueue.size > 80) {
                val index = LibraryCatalogIndex.build(cleanBaseQueue, habitsSnapshot, deduplicateAlbumVariants = true)
                val shuffleBatch = SmartShuffleEngine.startWholeLibraryShuffleSession(
                    index = index,
                    smartShuffle = isSmart,
                    anchorTrack = enrichedTrack,
                    habitsByRatingKey = habitsSnapshot,
                    initialBatchSize = MixSessionState.DEFAULT_INITIAL_BATCH_SIZE
                )
                if (shuffleBatch != null) {
                    newSession = shuffleBatch.sessionState
                    sampledSize = shuffleBatch.sampledCatalogSize
                    autoRefill = shuffleBatch.sampledCatalogSize > shuffleBatch.tracks.size
                    shuffleBatch.tracks.map { enrichTrackFromLibraryIndex(it) } to shuffleBatch.summary
                } else {
                    cleanBaseQueue to ""
                }
            } else if (isShuffle && isSmart) {
                val smartResult = SmartShuffleEngine.buildSmartShuffleQueue(
                    tracks = cleanBaseQueue,
                    anchorTrack = enrichedTrack,
                    habitsByRatingKey = habitsSnapshot
                )
                smartResult.orderedQueue to smartResult.summary
            } else {
                buildOrderedQueue(
                    originalQueue = cleanBaseQueue,
                    anchorTrack = enrichedTrack,
                    shuffle = isShuffle,
                    smartShuffle = false,
                    habitsByRatingKey = habitsSnapshot
                )
            }

            if (!isActive || playRequestSeq.get() != requestId) return@launch
            val targetIndex = activeQueue.indexOfFirst { isSameTrack(it, enrichedTrack) }.coerceAtLeast(0)

            withContext(Dispatchers.Main.immediate) {
                if (!isActive || playRequestSeq.get() != requestId) return@withContext
                originalQueue = cleanBaseQueue
                activeMixSession = newSession
                _playbackState.update { cur ->
                    cur.copy(
                        queue = activeQueue,
                        queueIndex = targetIndex,
                        smartShuffleSummary = summaryText,
                        mixSampledCatalogSize = sampledSize,
                        mixAutoRefillActive = autoRefill
                    )
                }
                if (activeDjMode != DjMode.OFF && activeQueue.isNotEmpty()) {
                    onDjQueuePopulated?.invoke(activeDjMode, activeQueue, summaryText)
                }
                syncSystemMediaSession()
                refreshQueueBufferStates()
            }
        }
    }

    /**
     * Launches a Whole-Library Smart Shuffle session across the ENTIRE indexed catalog
     * (never truncated to a loaded UI page), applies any active Guest DJ mode anchored to
     * the starting track, enables Shuffle + Smart Shuffle + Auto-Refill, and starts playback.
     */
    fun playSmartShuffleQueue(
        tracks: List<Track>,
        anchorTrack: Track? = null,
        useWholeLibrary: Boolean = true
    ) {
        val rawPool = if (useWholeLibrary && libraryCatalog.size > tracks.size) {
            libraryCatalog
        } else {
            tracks.ifEmpty { libraryCatalog }
        }
        if (rawPool.isEmpty()) return
        autoRefillJob?.cancel()
        playTrackPrepareJob?.cancel()
        val requestId = playRequestSeq.incrementAndGet()

        val enrichedAnchor = anchorTrack?.let { enrichTrackFromLibraryIndex(it) }
        val activeDjMode = if (sonicCapabilityState.isGuestDjEnabled) currentSettings.djMode else DjMode.OFF
        val habitsSnapshot = listeningHabitsMap
        val shouldUseWholeLibrary = useWholeLibrary && libraryCatalog.size >= tracks.size

        // If an anchor track was explicitly chosen, give instant visual feedback before background mix completes.
        if (enrichedAnchor != null) {
            _playbackState.update {
                it.copy(
                    shuffle = true,
                    smartShuffle = true,
                    djMode = activeDjMode,
                    currentTrack = enrichedAnchor,
                    positionMs = 0L,
                    durationMs = enrichedAnchor.durationMs,
                    isBuffering = true,
                    isPlaying = true,
                    isLoadingLyrics = false
                )
            }
        }

        playTrackPrepareJob = playerScope.launch {
            val prepared = withContext(Dispatchers.Default) {
                val index = if (shouldUseWholeLibrary) {
                    getOrBuildWholeLibraryIndex(listOfNotNull(enrichedAnchor))
                } else {
                    LibraryCatalogIndex.build(
                        rawCatalog = rawPool.map { enrichTrackFromLibraryIndex(it) },
                        habitsByRatingKey = habitsSnapshot,
                        deduplicateAlbumVariants = true
                    )
                }

                val batchSize = if (index.size <= 80) index.size else MixSessionState.DEFAULT_INITIAL_BATCH_SIZE
                val batch = SmartShuffleEngine.startWholeLibraryShuffleSession(
                    index = index,
                    smartShuffle = true,
                    anchorTrack = enrichedAnchor,
                    habitsByRatingKey = habitsSnapshot,
                    initialBatchSize = batchSize
                ) ?: return@withContext null

                val ordered = batch.tracks.map { enrichTrackFromLibraryIndex(it) }
                Triple(index.allTracks, batch, ordered)
            } ?: return@launch

            if (playRequestSeq.get() != requestId) return@launch

            val (allTracks, batch, baseOrdered) = prepared
            val firstTrack = baseOrdered.firstOrNull() ?: return@launch
            var finalOrdered = baseOrdered
            var finalSummary = batch.summary
            var finalAutoRefill = batch.sampledCatalogSize > baseOrdered.size
            var finalSession: MixSessionState? = batch.sessionState

            if (activeDjMode != DjMode.OFF && sonicCapabilityState.isGuestDjEnabled) {
                val dataSource = resolveActiveSonicDataSource()
                val djResult = if (dataSource != null) {
                    withContext(Dispatchers.IO) {
                        PlexampGuestDjEngine.buildQueue(
                            mode = activeDjMode,
                            anchorTrack = firstTrack,
                            upcomingTracks = baseOrdered.drop(1),
                            dataSource = dataSource,
                            sonicAnalysisEnabled = sonicCapabilityState.isGuestDjEnabled
                        )
                    }
                } else null
                if (djResult != null && djResult.tracks.isNotEmpty()) {
                    djFreezeOriginTrack = firstTrack
                    djSessionUsedKeys.clear()
                    djResult.tracks.forEach { djSessionUsedKeys.add(LibraryCatalogIndex.trackKey(it)) }
                    finalOrdered = djResult.tracks.map { enrichTrackFromLibraryIndex(it) }
                    finalSummary = djResult.summary
                    finalAutoRefill = djResult.canAutoRefill
                    finalSession = null
                }
            }

            if (playRequestSeq.get() != requestId) return@launch

            originalQueue = allTracks
            activeMixSession = finalSession

            checkAndNotifySkipIfEarly(firstTrack.ratingKey.ifBlank { firstTrack.id })
            currentSettings = currentSettings.copy(shuffleEnabled = true, smartShuffleEnabled = true)

            _playbackState.update {
                it.copy(
                    shuffle = true,
                    smartShuffle = true,
                    djMode = activeDjMode,
                    smartShuffleSummary = finalSummary,
                    mixSampledCatalogSize = batch.sampledCatalogSize,
                    mixAutoRefillActive = finalAutoRefill,
                    currentTrack = firstTrack,
                    queue = finalOrdered,
                    queueIndex = 0,
                    positionMs = 0L,
                    durationMs = firstTrack.durationMs,
                    isBuffering = true,
                    isPlaying = true,
                    isLoadingLyrics = false,
                    lyricsSource = if (firstTrack.lyrics.isNotBlank()) "Local Cache" else ""
                )
            }

            onPlaybackModesChanged?.invoke(true, _playbackState.value.repeatMode)
            if (activeDjMode != DjMode.OFF && finalOrdered.isNotEmpty()) {
                onDjQueuePopulated?.invoke(activeDjMode, finalOrdered, finalSummary)
            }
            syncSystemMediaSession()
            onTrackStarted?.invoke(firstTrack)
            loadAndStart("")
        }
    }

    /**
     * Starts a fresh Plexamp Guest DJ session from scratch (when the queue is currently empty),
     * strictly requiring Plex Sonic Analysis to be enabled on the connected server.
     */
    fun startWholeLibraryDjSession(mode: DjMode) {
        if (mode == DjMode.OFF || !sonicCapabilityState.isGuestDjEnabled || libraryCatalog.isEmpty()) return
        val dataSource = resolveActiveSonicDataSource() ?: return
        val anchor = libraryCatalog.random().let { enrichTrackFromLibraryIndex(it) }
        currentSettings = currentSettings.copy(djMode = mode)
        autoRefillJob?.cancel()
        djQueueJob?.cancel()
        activeMixSession = null

        _playbackState.update {
            it.copy(
                djMode = mode,
                smartShuffleSummary = "Loading ${mode.title} from Plex Sonic Analysis…",
                mixSampledCatalogSize = libraryCatalog.size,
                mixAutoRefillActive = false,
                currentTrack = anchor,
                queue = listOf(anchor),
                queueIndex = 0,
                positionMs = 0L,
                durationMs = anchor.durationMs,
                isBuffering = true,
                isPlaying = true,
                isLoadingLyrics = false,
                lyricsSource = if (anchor.lyrics.isNotBlank()) "Local Cache" else ""
            )
        }
        syncSystemMediaSession()
        onTrackStarted?.invoke(anchor)
        loadAndStart(getPlayableUrl(anchor))

        djQueueJob = playerScope.launch(Dispatchers.IO) {
            val djResult = PlexampGuestDjEngine.buildQueue(
                mode = mode,
                anchorTrack = anchor,
                upcomingTracks = emptyList(),
                dataSource = dataSource,
                sonicAnalysisEnabled = sonicCapabilityState.isGuestDjEnabled
            ) ?: return@launch
            val ordered = djResult.tracks.map { enrichTrackFromLibraryIndex(it) }
            if (!isActive || ordered.isEmpty()) return@launch
            withContext(Dispatchers.Main.immediate) {
                if (currentSettings.djMode != mode) return@withContext
                originalQueue = listOf(anchor)
                djFreezeOriginTrack = anchor
                djSessionUsedKeys.clear()
                ordered.forEach { djSessionUsedKeys.add(LibraryCatalogIndex.trackKey(it)) }
                val idx = ordered.indexOfFirst { isSameTrack(it, anchor) }.coerceAtLeast(0)
                _playbackState.update { cur ->
                    cur.copy(
                        djMode = mode,
                        smartShuffleSummary = djResult.summary,
                        mixSampledCatalogSize = ordered.size,
                        mixAutoRefillActive = djResult.canAutoRefill,
                        queue = ordered,
                        queueIndex = idx
                    )
                }
                onDjQueuePopulated?.invoke(mode, ordered, djResult.summary)
                prefetchNextTrackInQueue()
                syncSystemMediaSession()
            }
        }
    }

    /**
     * Re-rolls a brand-new whole-library sequence with a fresh random seed anchored to the
     * currently playing song without interrupting live audio playback.
     */
    fun refreshActiveDjOrShuffleMix() {
        autoRefillJob?.cancel()
        reapplyActiveShuffleQueueAsync()
    }

    fun playTrackAtQueueIndex(index: Int) {
        val q = _playbackState.value.queue
        if (index in q.indices) {
            val track = enrichTrackFromLibraryIndex(q[index])
            checkAndNotifySkipIfEarly(track.ratingKey.ifBlank { track.id })
            _playbackState.update {
                it.copy(
                    queueIndex = index,
                    currentTrack = track,
                    positionMs = 0L,
                    durationMs = track.durationMs,
                    isBuffering = true,
                    isPlaying = true,
                    isLoadingLyrics = false,
                    lyricsSource = if (track.lyrics.isNotBlank()) "Local Cache" else ""
                )
            }
            syncSystemMediaSession()
            onTrackStarted?.invoke(track)
            loadAndStart(getPlayableUrl(track))
            maybeTriggerAutoRefill()
        }
    }

    /**
     * Inserts [track] immediately after the currently playing track (or starts playing it
     * immediately if nothing is currently queued).
     */
    fun enqueuePlayNext(track: Track): Boolean {
        val enriched = enrichTrackFromLibraryIndex(track)
        val state = _playbackState.value
        if (state.currentTrack == null || state.queue.isEmpty()) {
            playTrack(enriched, listOf(enriched))
            return true
        }
        val result = QueueMutationHelper.insertPlayNext(state.queue, state.queueIndex, enriched)
        if (!result.didChange) return false
        _playbackState.update {
            it.copy(
                queue = result.queue,
                queueIndex = result.queueIndex
            )
        }
        syncSystemMediaSession()
        return true
    }

    /**
     * Appends [track] to the end of the active Play Queue (or starts playback if empty).
     */
    fun addToQueue(track: Track): Boolean = addAllToQueue(listOf(track))

    /**
     * Appends [tracks] to the end of the active Play Queue (or starts playback if empty).
     */
    fun addAllToQueue(tracks: List<Track>): Boolean {
        if (tracks.isEmpty()) return false
        val enrichedTracks = tracks.map { enrichTrackFromLibraryIndex(it) }
        val state = _playbackState.value
        if (state.currentTrack == null || state.queue.isEmpty()) {
            playTrack(enrichedTracks.first(), enrichedTracks)
            return true
        }
        val result = QueueMutationHelper.appendToQueue(state.queue, state.queueIndex, enrichedTracks)
        if (!result.didChange) return false
        _playbackState.update {
            it.copy(
                queue = result.queue,
                queueIndex = result.queueIndex
            )
        }
        syncSystemMediaSession()
        return true
    }

    /**
     * Reorders an item in the active Play Queue (e.g., via drag-to-reorder) while preserving
     * the currently playing track index.
     */
    fun moveQueueItem(fromIndex: Int, toIndex: Int): Boolean {
        val state = _playbackState.value
        val result = QueueMutationHelper.moveItem(state.queue, state.queueIndex, fromIndex, toIndex)
        if (!result.didChange) return false
        _playbackState.update {
            it.copy(
                queue = result.queue,
                queueIndex = result.queueIndex
            )
        }
        syncSystemMediaSession()
        return true
    }

    /**
     * Removes a non-active track from the Play Queue at [index].
     */
    fun removeQueueItem(index: Int): Boolean {
        val state = _playbackState.value
        val result = QueueMutationHelper.removeItem(state.queue, state.queueIndex, index)
        if (!result.didChange) return false
        _playbackState.update {
            it.copy(
                queue = result.queue,
                queueIndex = result.queueIndex
            )
        }
        syncSystemMediaSession()
        return true
    }

    private fun loadAndStart(
        url: String,
        isFallback: Boolean = false,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true
    ) {
        val rawTrack = _playbackState.value.currentTrack
        val track = rawTrack?.let { enrichTrackFromLibraryIndex(it) }
        val ratingKey = track?.ratingKey?.ifBlank { track.id }.orEmpty()
        val expectedDurationMs = track?.durationMs ?: 0L

        applyReplayGainForTrack(track)

        if (track != null && ratingKey.isNotBlank()) {
            playerScope.launch(Dispatchers.IO) {
                libraryCacheManager.putTrackMetadata(track)
            }
        }

        // Cancel any in-flight seamless ABR handoff, prefetch plan, or stale recovery when loading a track
        seamlessAbrCoordinator.cancel {
            _playbackState.update { it.copy(abrTransitionState = AbrTransitionState(AbrTransitionPhase.IDLE, null)) }
        }
        prefetchPlanJob?.cancel()
        prefetchPlanJob = null
        if (!isFallback) {
            fallbackRecoveryJob?.cancel()
            fallbackRecoveryJob = null
        }
        abrController.onTrackChanged(ratingKey)
        lastAbrEvaluationRealtimeMs = 0L

        // Release any previous Plex transcoder session & cancel stale upstream calls off the UI thread
        val previousAttemptUrl = currentAttemptUrl
        playerScope.launch(Dispatchers.IO) {
            if (!previousAttemptUrl.isNullOrBlank() && previousAttemptUrl != url) {
                audioCacheManager.stopPlexTranscodeSessionAsync(previousAttemptUrl)
            }
            audioCacheManager.cancelLiveStreamsForOtherTracks(ratingKey)
            audioCacheManager.cancelAllPrefetchesExcept(ratingKey)
        }
        lastTrackLoadRealtimeMs = android.os.SystemClock.elapsedRealtime()
        activeLoadedMediaId = ratingKey
        isTransitioningMediaItem = autoPlay
        intendedPlayWhenReady = autoPlay
        preBufferJob?.cancel()
        preBufferJob = null
        if (autoPlay) {
            restoreAtmosphereAfterVideoIfNeeded()
        }

        val shouldCrossfadeIn = isIncomingCrossfadeTransition && !isFallback && startPositionMs == 0L
        isIncomingCrossfadeTransition = false

        if (!isFallback && startPositionMs == 0L) {
            transcodeSeekOffsetMs = 0L
            fallbackAttemptCount = 0
            codecReclaimRetryCount = 0
            prefetchedNextForCurrentTrack = false
            lastPrefetchedTargetTier = null
            completedTrackMediaId = ""
            lastManualSeekPositionMs = -1L
            val wasCrossfadeAlreadyTriggered = crossfadeTriggeredForCurrentTrack
            crossfadeTriggeredForCurrentTrack = false

            val atm = currentSettings.selectedAtmosphere
            if (!wasCrossfadeAlreadyTriggered &&
                atm != AtmosphereType.NONE &&
                currentSettings.dynamicEffectsEnabled &&
                !isEffectiveBitPerfectActive()
            ) {
                atmosphereEngine.syncCrossfadeConfiguration(
                    enabled = currentSettings.crossfadeEnabled,
                    durationSeconds = currentSettings.crossfadeDurationSeconds
                )
                val chosenVariant = atmosphereEngine.triggerTransitionEffect(atm)
                _playbackState.update {
                    it.copy(
                        isTransitioning = true,
                        crossfadeProgress = 0.35f,
                        transitionAtmosphere = atm,
                        transitionVariant = chosenVariant,
                        transitionVariationNonce = it.transitionVariationNonce + 1
                    )
                }
            }
        }
        currentAttemptUrl = url

        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
        stopProgressTracker()
        streamLoadJob?.cancel()

        // Keep isBuffering = true during media-item handoff so onIsPlayingChanged(false) never drops
        // the foreground service between tracks (even for 0ms local cache hits).
        _playbackState.update { it.copy(isBuffering = true, isPlaying = autoPlay) }
        syncSystemMediaSession()

        streamLoadJob = playerScope.launch {
            // Execute all disk cache lookups, offline storage probes, and URL resolution on Dispatchers.IO
            // so the Android main thread is never blocked even on cold unplayed tracks.
            val ioPrep = withContext(Dispatchers.IO) {
                val resolvedTrack = track?.let { enrichTrackFromLibraryIndex(it, allowDiskLookup = true) }
                val baseUrl = if (url.isNotBlank()) {
                    url
                } else if (resolvedTrack != null) {
                    getPlayableUrl(resolvedTrack)
                } else {
                    ""
                }
                val isPermanentlyOffline = isPermanentlyDownloadedOffline(resolvedTrack)
                val cachedEntry = if (!isFallback && ratingKey.isNotBlank()) {
                    audioCacheManager.getBestCachedFileWithTier(ratingKey, expectedDurationMs)
                        ?: if (isPermanentlyOffline) {
                            storageManager.getOfflineDownloadFile(ratingKey)
                                .takeIf { it.exists() && it.length() >= 16L * 1024L }
                                ?.let { it to AudioQualityTier.ORIGINAL }
                        } else {
                            null
                        }
                } else {
                    null
                }
                val desiredStartTier = resolveTargetTierForTrack(resolvedTrack)
                arrayOf<Any?>(resolvedTrack, baseUrl, isPermanentlyOffline, cachedEntry, desiredStartTier)
            }
            if (!isActive) return@launch

            val ioTrack = (ioPrep[0] as? Track) ?: track
            val resolvedBaseUrl = (ioPrep[1] as? String).orEmpty()
            val isPermanentlyOffline = (ioPrep[2] as? Boolean) == true
            @Suppress("UNCHECKED_CAST")
            val cachedEntry = ioPrep[3] as? Pair<java.io.File, AudioQualityTier>
            val desiredStartTier = (ioPrep[4] as? AudioQualityTier) ?: AudioQualityTier.ORIGINAL

            currentAttemptUrl = resolvedBaseUrl
            val isOfflineNow = isOfflineModeForced || !networkMonitor.connectivityState.value.isConnected
            val cachedFile = cachedEntry?.first
            val cachedTier = cachedEntry?.second
            val canUseFastPathCache = cachedFile != null && cachedTier != null && (
                isPermanentlyOffline || isOfflineNow || cachedTier.rank >= desiredStartTier.rank
            )
            if (cachedFile != null && cachedTier != null && !canUseFastPathCache) {
                Log.i(
                    "MusicPlayerManager",
                    "Bypassing low-quality cache ($cachedTier) for '${ioTrack?.title}' to stream $desiredStartTier and upgrade cache"
                )
            }
            val isDirectLocalDeviceUri = ioTrack?.isLocalDevice == true ||
                resolvedBaseUrl.startsWith("content://", ignoreCase = true) ||
                resolvedBaseUrl.startsWith("file://", ignoreCase = true)
            if (isDirectLocalDeviceUri && resolvedBaseUrl.isNotBlank()) {
                try {
                    Log.i("MusicPlayerManager", "Playing on-device track '${ioTrack?.title}' directly via Media3 (0ms local path)")
                    transcodeSeekOffsetMs = 0L
                    activePlayingTier = AudioQualityTier.ORIGINAL
                    isPlayingFromLocalCacheFile = true
                    val label = resolveQualityLabelForTrack(ioTrack, recommendedBitrate = 0)
                    _playbackState.update {
                        it.copy(
                            isBuffering = true,
                            isPlaying = autoPlay,
                            activeQualityTier = AudioQualityTier.ORIGINAL,
                            effectiveAudioBitrateKbps = 0,
                            adaptiveAudioQualityLabel = label
                        )
                    }
                    val player = getOrCreateExoPlayer()
                    if (autoPlay) {
                        requestMediaAudioFocus()
                    }
                    usbDacRouter.applyRoutingToPlayer(
                        exoPlayer = player,
                        settings = currentSettings,
                        track = ioTrack,
                        resolvedStreamUrl = resolvedBaseUrl
                    )
                    applyVolumeForPlayback(player, startFadeIn = shouldCrossfadeIn && autoPlay)

                    val mediaItem = MediaItem.Builder()
                        .setMediaId(ratingKey)
                        .setUri(Uri.parse(resolvedBaseUrl))
                        .build()

                    player.playWhenReady = autoPlay
                    if (startPositionMs > 0L) {
                        player.setMediaItem(mediaItem, startPositionMs)
                    } else {
                        player.setMediaItem(mediaItem)
                    }
                    player.prepare()
                    if (autoPlay) {
                        player.play()
                        startBufferingStallWatchdog(player)
                    }
                    syncSystemMediaSession()
                    refreshQueueBufferStates()
                    if (ioTrack != null) {
                        playerScope.launch(Dispatchers.IO) {
                            runCatching {
                                LocalSonicAnalysisWorker.analyzeTrackOnDemandIfMissing(
                                    context = context,
                                    track = ioTrack
                                )
                            }
                        }
                    }
                    return@launch
                } catch (e: Exception) {
                    Log.e("MusicPlayerManager", "Failed to open local device track '${ioTrack?.title}'", e)
                    handleUnrecoverableTrackFailure()
                    return@launch
                }
            }

            if (canUseFastPathCache && cachedFile != null && cachedTier != null) {
                try {
                    Log.i("MusicPlayerManager", "Playing '${ioTrack?.title}' directly from local cache ($cachedTier, 0ms latency): ${cachedFile.absolutePath}")
                    transcodeSeekOffsetMs = 0L
                    activePlayingTier = cachedTier
                    isPlayingFromLocalCacheFile = true
                    val label = resolveQualityLabelForTrack(ioTrack, cachedTier.bitrateKbps)
                    _playbackState.update {
                        it.copy(
                            isBuffering = true,
                            isPlaying = autoPlay,
                            activeQualityTier = cachedTier,
                            effectiveAudioBitrateKbps = cachedTier.bitrateKbps,
                            adaptiveAudioQualityLabel = label
                        )
                    }
                    val player = getOrCreateExoPlayer()
                    if (autoPlay) {
                        requestMediaAudioFocus()
                    }
                    usbDacRouter.applyRoutingToPlayer(
                        exoPlayer = player,
                        settings = currentSettings,
                        track = ioTrack,
                        resolvedStreamUrl = cachedFile.absolutePath
                    )
                    applyVolumeForPlayback(player, startFadeIn = shouldCrossfadeIn && autoPlay)

                    val mediaItem = MediaItem.Builder()
                        .setMediaId(ratingKey)
                        .setUri(Uri.fromFile(cachedFile))
                        .build()

                    player.playWhenReady = autoPlay
                    if (startPositionMs > 0L) {
                        player.setMediaItem(mediaItem, startPositionMs)
                    } else {
                        player.setMediaItem(mediaItem)
                    }
                    player.prepare()
                    if (autoPlay) {
                        player.play()
                        startBufferingStallWatchdog(player)
                    }
                    syncSystemMediaSession()
                    refreshQueueBufferStates()
                    if (ioTrack != null && !autoPlay && sonicCapabilityState.engineMode == SonicEngineMode.LOCAL_FALLBACK) {
                        playerScope.launch(Dispatchers.IO) {
                            // Never contend with active ExoPlayer MediaCodec playback for hardware decoders or large FFT arrays
                            if (exoPlayer?.isPlaying == true || exoPlayer?.playWhenReady == true) return@launch
                            runCatching {
                                LocalSonicAnalysisWorker.analyzeTrackOnDemandIfMissing(
                                    context = context,
                                    track = ioTrack,
                                    cachedAudioFile = cachedFile
                                )
                            }
                        }
                    }
                    return@launch
                } catch (e: Exception) {
                    Log.w("MusicPlayerManager", "Failed to load from local cache, evicting and falling back to streaming proxy", e)
                    if (ratingKey.isNotBlank()) {
                        withContext(Dispatchers.IO) {
                            audioCacheManager.evictSmartCacheFile(ratingKey)
                        }
                    }
                    isPlayingFromLocalCacheFile = false
                }
            }

            isPlayingFromLocalCacheFile = false

            // In explicit Offline Mode, never attempt remote streaming for tracks that aren't saved offline
            if (isOfflineModeForced) {
                isTransitioningMediaItem = false
                pendingResumeOnNetworkRestore = false
                Log.i("MusicPlayerManager", "Offline Mode active — skipping remote stream for uncached track '${ioTrack?.title}'")
                _playbackState.update { it.copy(isBuffering = false, isPlaying = false) }
                syncSystemMediaSession()
                onOfflinePlaybackBlocked?.invoke(ioTrack)
                return@launch
            }

            // Refresh live connectivity state off main thread before assuming offline, and never block local LAN Plex servers.
            val isLocalLanTarget = isLocalLanAddress(resolvedBaseUrl) || isLocalLanAddress(activeServerUrl)
            if (!isLocalLanTarget && !networkMonitor.connectivityState.value.isConnected) {
                withContext(Dispatchers.IO) { networkMonitor.refreshConnectivityNow() }
            }
            if (!isLocalLanTarget && !networkMonitor.connectivityState.value.isConnected) {
                if (autoPlay) {
                    pendingResumeOnNetworkRestore = true
                }
                var waitedMs = 0L
                while (isActive && !networkMonitor.connectivityState.value.isConnected && waitedMs < 6_000L) {
                    delay(400L)
                    waitedMs += 400L
                    if (waitedMs % 1_200L == 0L) {
                        withContext(Dispatchers.IO) { networkMonitor.refreshConnectivityNow() }
                    }
                }
                if (!isActive) return@launch
                if (!networkMonitor.connectivityState.value.isConnected) {
                    isTransitioningMediaItem = false
                    Log.w("MusicPlayerManager", "Cannot stream '${ioTrack?.title}' while offline; will auto-resume when network returns")
                    _playbackState.update { it.copy(isBuffering = false, isPlaying = false) }
                    syncSystemMediaSession()
                    return@launch
                }
            }
            pendingResumeOnNetworkRestore = false
            hasTrackStartedPlayback = false
            val player = getOrCreateExoPlayer()
            val bitPerfectActive = isEffectiveBitPerfectActive()
            val isAlreadyFullOffline = isPermanentlyOffline || (cachedTier == AudioQualityTier.ORIGINAL)
            val shouldTranscodeOnMobileData = currentSettings.alwaysTranscodeOnMobileData &&
                networkMonitor.isOnMobileData() &&
                !isAlreadyFullOffline
            val isExplicitFallbackTranscode = isFallback && resolvedBaseUrl.contains("/music/:/transcode/", ignoreCase = true)
            val resolvedTargetTier = if (ioTrack != null) resolveTargetTierForTrack(ioTrack) else AudioQualityTier.ORIGINAL
            val wantsDirectOriginalStream = !isExplicitFallbackTranscode &&
                !shouldTranscodeOnMobileData &&
                (bitPerfectActive || resolvedTargetTier.isOriginal)
            // Check local library index first so we avoid network roundtrips if /library/parts/ is already known
            val localDirectUrl = if (ioTrack != null && ioTrack.streamUrl.contains("/library/parts/")) {
                sanitizeStreamUrl(rewriteWithActiveServer(ioTrack.streamUrl.trim()))
            } else {
                null
            }
            val initialResolvedUrl = if (wantsDirectOriginalStream && !localDirectUrl.isNullOrBlank()) {
                localDirectUrl
            } else {
                resolvedBaseUrl
            }
            val needsAsyncMetadataResolution = (!isExplicitFallbackTranscode && ioTrack != null && wantsDirectOriginalStream && (initialResolvedUrl.isBlank() || initialResolvedUrl.contains("/music/:/transcode/"))) ||
                (ioTrack != null && initialResolvedUrl.isBlank())

            // Stop previous playback immediately if we have to suspend for network metadata lookup
            // so the outgoing track cannot fire a stale STATE_ENDED while suspended.
            if (needsAsyncMetadataResolution) {
                try {
                    player.stop()
                } catch (_: Exception) {}
            }

            val effectiveUrl = if (needsAsyncMetadataResolution) {
                withContext(Dispatchers.IO) {
                    if (ioTrack != null && wantsDirectOriginalStream && (initialResolvedUrl.isBlank() || initialResolvedUrl.contains("/music/:/transcode/"))) {
                        val directUrl = resolveDirectPartUrlFromMetadata(ioTrack)
                        if (!directUrl.isNullOrBlank()) {
                            if (ratingKey.isNotBlank()) {
                                onStreamUrlResolved?.invoke(ratingKey, directUrl)
                            }
                            directUrl
                        } else {
                            initialResolvedUrl.ifBlank { getPlayableUrl(ioTrack) }
                        }
                    } else if (ioTrack != null && initialResolvedUrl.isBlank()) {
                        val playable = getPlayableUrl(ioTrack)
                        if (playable.isNotBlank()) {
                            playable
                        } else {
                            resolveDirectPartUrlFromMetadata(ioTrack)?.also { resolved ->
                                if (ratingKey.isNotBlank()) {
                                    onStreamUrlResolved?.invoke(ratingKey, resolved)
                                }
                            }.orEmpty()
                        }
                    } else {
                        initialResolvedUrl
                    }
                }
            } else {
                initialResolvedUrl
            }

            if (!isActive) return@launch

            if (effectiveUrl.isBlank()) {
                Log.e("MusicPlayerManager", "Cannot play track with blank stream URL")
                handleUnrecoverableTrackFailure()
                return@launch
            }

            val localFile = cachedFile
            val localTier = cachedTier
            val isStillOfflineNow = !networkMonitor.connectivityState.value.isConnected
            val baseStreamTier = PlexAudioCacheManager.inferTierFromStreamUrl(effectiveUrl)
            val canUseCachedFile = localFile != null &&
                localTier != null &&
                (isPermanentlyOffline || isStillOfflineNow || localTier.rank >= baseStreamTier.rank)

            // Stamp a fresh scoped session ID on every live Plex transcode so neither an outgoing
            // track's teardown nor a background prefetch can ever collide with this track's stream.
            // Only stamp offset= on true server-side transcodes (directPlay=0 & directStream=0) when
            // no usable local cached file exists; Plex ignores offset= when directPlay=1/directStream=1
            // and serves the full file from 0:00, which ExoPlayer should seek natively instead.
            val isDirectPlayOrDirectStreamTranscode =
                effectiveUrl.contains("directPlay=1", ignoreCase = true) ||
                    effectiveUrl.contains("directStream=1", ignoreCase = true)
            val offsetAwareEffectiveUrl = when {
                canUseCachedFile -> effectiveUrl
                effectiveUrl.contains("/music/:/transcode/", ignoreCase = true) && isDirectPlayOrDirectStreamTranscode -> {
                    // Strip any offset= param on directPlay/directStream URLs so ExoPlayer seeks cleanly from 0:00
                    effectiveUrl
                        .replace(Regex("([?&])offset=\\d+&?", RegexOption.IGNORE_CASE), "$1")
                        .trimEnd('&', '?')
                }
                startPositionMs >= 1_000L &&
                    effectiveUrl.contains("/music/:/transcode/", ignoreCase = true) &&
                    !effectiveUrl.contains("offset=", ignoreCase = true) -> {
                    val offsetSec = (startPositionMs / 1000L).coerceAtLeast(1L)
                    val sep = if (effectiveUrl.contains("?")) "&" else "?"
                    "$effectiveUrl${sep}offset=$offsetSec"
                }
                else -> effectiveUrl
            }
            val scopedEffectiveUrl = withFreshTranscodeSession(
                url = offsetAwareEffectiveUrl,
                scopeTag = if (isFallback) "rec" else "play"
            )
            currentAttemptUrl = scopedEffectiveUrl

            try {
                val sanitizedUrl = sanitizeStreamUrl(scopedEffectiveUrl)
                val activeTrack = ioTrack ?: _playbackState.value.currentTrack
                val adaptiveCandidates = if (activeTrack != null) {
                    buildAdaptiveCandidateUrls(activeTrack, sanitizedUrl)
                } else {
                    emptyList()
                }
                val desiredStreamTier = PlexAudioCacheManager.inferTierFromStreamUrl(sanitizedUrl)
                val parsedSanitizedUri = try { Uri.parse(sanitizedUrl) } catch (_: Exception) { null }
                val parsedUrlOffsetSec = safeQueryParam(parsedSanitizedUri, "offset")?.toLongOrNull() ?: 0L
                val isPlexTranscodeUrl = sanitizedUrl.contains("/music/:/transcode/", ignoreCase = true)
                val isTranscodeWithOffset = isPlexTranscodeUrl && parsedUrlOffsetSec > 0L && !isDirectPlayOrDirectStreamTranscode
                val upgradingLowTierCache = localFile != null && localTier != null && localTier.rank < desiredStreamTier.rank
                val streamUri = if (canUseCachedFile && localFile != null && localTier != null) {
                    Log.i("MusicPlayerManager", "Playing track '${ioTrack?.title}' directly from local storage ($localTier)")
                    transcodeSeekOffsetMs = 0L
                    activePlayingTier = localTier
                    isPlayingFromLocalCacheFile = true
                    Uri.fromFile(localFile)
                } else if (isTranscodeWithOffset) {
                    transcodeSeekOffsetMs = parsedUrlOffsetSec * 1000L
                    activePlayingTier = desiredStreamTier
                    isPlayingFromLocalCacheFile = false
                    val passThroughProxy = if (ratingKey.isNotBlank()) {
                        audioCacheManager.getProxyStreamUrl(
                            ratingKey = ratingKey,
                            directUrl = sanitizedUrl,
                            candidateUrls = adaptiveCandidates,
                            bypassLocalCache = true,
                            noCache = true,
                            expectedDurationMs = expectedDurationMs
                        )
                    } else {
                        sanitizedUrl
                    }
                    Uri.parse(passThroughProxy)
                } else {
                    transcodeSeekOffsetMs = 0L
                    activePlayingTier = desiredStreamTier
                    isPlayingFromLocalCacheFile = false
                    val proxyUrl = if (ratingKey.isNotBlank()) {
                        audioCacheManager.getProxyStreamUrl(
                            ratingKey = ratingKey,
                            directUrl = sanitizedUrl,
                            candidateUrls = adaptiveCandidates,
                            bypassLocalCache = isFallback || upgradingLowTierCache,
                            expectedDurationMs = expectedDurationMs
                        )
                    } else {
                        sanitizedUrl
                    }
                    Uri.parse(proxyUrl)
                }

                val liveLabel = resolveQualityLabelForTrack(activeTrack, activePlayingTier.bitrateKbps)
                _playbackState.update {
                    it.copy(
                        activeQualityTier = activePlayingTier,
                        effectiveAudioBitrateKbps = activePlayingTier.bitrateKbps,
                        adaptiveAudioQualityLabel = liveLabel
                    )
                }

                if (autoPlay) {
                    requestMediaAudioFocus()
                }
                usbDacRouter.applyRoutingToPlayer(
                    exoPlayer = player,
                    settings = currentSettings,
                    track = ioTrack,
                    resolvedStreamUrl = effectiveUrl
                )
                applyVolumeForPlayback(player, startFadeIn = shouldCrossfadeIn && autoPlay)

                val mediaItem = MediaItem.Builder()
                    .setMediaId(ratingKey)
                    .setUri(streamUri)
                    .build()

                player.playWhenReady = autoPlay
                if (startPositionMs > 0L && transcodeSeekOffsetMs == 0L) {
                    player.setMediaItem(mediaItem, startPositionMs)
                } else {
                    player.setMediaItem(mediaItem)
                }
                player.prepare()
                if (autoPlay) {
                    player.play()
                    startBufferingStallWatchdog(player)
                }
                syncSystemMediaSession()
                refreshQueueBufferStates()
            } catch (e: Exception) {
                Log.e("MusicPlayerManager", "Failed loadAndStart for url: ${com.example.data.remote.LogUrlRedactor.redact(scopedEffectiveUrl)}", e)
                handleUnrecoverableTrackFailure()
            }
        }
    }

    /**
     * Detects when Plex (or a fallback candidate) delivered the full file starting at 0:00 despite
     * an `&offset=` query parameter (meaning `playerDurationMs` already matches the full track
     * duration rather than the shortened tail `trackDurationMs - transcodeSeekOffsetMs`).
     *
     * When detected, immediately clears [transcodeSeekOffsetMs] (so total duration stays at the
     * real track length instead of `trackLength + offset`) and seeks ExoPlayer directly inside the
     * full stream to the intended resume position so playback never restarts from 0:00.
     *
     * @return the reconciled target position in ms if a direct seek was issued, or null otherwise.
     */
    private fun reconcileIgnoredTranscodeOffsetIfNeeded(
        player: ExoPlayer,
        playerDurMs: Long,
        trackDurMs: Long
    ): Long? {
        val pendingOffsetMs = transcodeSeekOffsetMs
        if (!isFullStreamServedDespiteTranscodeOffset(playerDurMs, trackDurMs, pendingOffsetMs)) {
            return null
        }
        val localPosMs = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
        transcodeSeekOffsetMs = 0L
        val maxSeekTarget = (playerDurMs - 1_000L).coerceAtLeast(0L)
        val targetSeekMs = pendingOffsetMs.coerceIn(0L, maxSeekTarget)
        val isSeekable = try { player.isCurrentMediaItemSeekable } catch (_: Exception) { false }
        return if (isSeekable && targetSeekMs > 1_000L && localPosMs < 5_000L) {
            Log.w(
                "MusicPlayerManager",
                "Server delivered full stream despite offset=${pendingOffsetMs}ms (playerDur=${playerDurMs}ms, trackDur=${trackDurMs}ms); clearing transcode offset and seeking directly to ${targetSeekMs}ms"
            )
            lastManualSeekPositionMs = targetSeekMs
            lastManualSeekRealtimeMs = android.os.SystemClock.elapsedRealtime()
            try {
                player.seekTo(targetSeekMs)
            } catch (_: Exception) {}
            targetSeekMs
        } else {
            Log.w(
                "MusicPlayerManager",
                "Full track duration detected despite offset=${pendingOffsetMs}ms (playerDur=${playerDurMs}ms, trackDur=${trackDurMs}ms); clearing transcodeSeekOffsetMs to prevent duration inflation"
            )
            null
        }
    }

    @Volatile
    private var codecsSuspendedForVideo: Boolean = false

    val isCodecsSuspendedForVideo: Boolean
        get() = codecsSuspendedForVideo

    /**
     * Pauses Plex audio playback AND releases active hardware MediaCodec decoders (ExoPlayer
     * decoder pipeline, standby ABR deck, and Atmosphere audio loops) before YouTube WebView
     * video playback begins, preventing `E/MediaCodec: Released by resource manager` while
     * preserving the exact track, queue, and playback timestamp for seamless resume.
     */
    fun pauseAndReleaseCodecsForVideo() {
        runOnPlayerMainThread {
            isTransitioningMediaItem = false
            intendedPlayWhenReady = false
            pendingResumeOnNetworkRestore = false
            preBufferJob?.cancel()
            preBufferJob = null
            bufferingWatchdogJob?.cancel()
            bufferingWatchdogJob = null
            fallbackRecoveryJob?.cancel()
            fallbackRecoveryJob = null
            volumeFadeInJob?.cancel()
            seamlessAbrCoordinator.cancel {
                _playbackState.update { it.copy(abrTransitionState = AbrTransitionState(AbrTransitionPhase.IDLE, null)) }
            }

            val player = exoPlayer
            val capturedPosMs = if (player != null) {
                val localPos = try {
                    if (player.playbackState != Player.STATE_IDLE) {
                        player.currentPosition.coerceAtLeast(0L)
                    } else {
                        -1L
                    }
                } catch (_: Exception) {
                    -1L
                }
                if (localPos >= 0L) maxOf(localPos + transcodeSeekOffsetMs, _playbackState.value.positionMs) else _playbackState.value.positionMs
            } else {
                _playbackState.value.positionMs
            }

            transcodeSeekOffsetMs = 0L
            try {
                player?.pause()
                player?.stop()
                player?.clearMediaItems()
            } catch (e: Exception) {
                Log.w("MusicPlayerManager", "Error releasing ExoPlayer codecs for video", e)
            }

            try {
                atmosphereEngine.stop()
            } catch (_: Exception) {}

            abandonMediaAudioFocus()
            codecsSuspendedForVideo = true
            _playbackState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = capturedPosMs.coerceAtLeast(0L)
                )
            }
            stopProgressTracker()
            syncSystemMediaSession()
        }
    }

    /**
     * Keeps [PlaybackState.positionMs] continuously synchronized with external immersive video
     * playback so orientation changes, collapsing, or switching back to audio NEVER reset progress.
     */
    fun syncExternalVideoPosition(positionMs: Long) {
        val track = _playbackState.value.currentTrack ?: return
        val knownDur = track.durationMs.takeIf { it > 0L } ?: _playbackState.value.durationMs
        val clamped = if (knownDur > 0L) {
            positionMs.coerceIn(0L, knownDur)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        if (kotlin.math.abs(_playbackState.value.positionMs - clamped) >= 250L) {
            _playbackState.update { it.copy(positionMs = clamped) }
        }
    }

    /**
     * Restores Atmosphere audio (if configured) and seamlessly resumes Plex audio playback
     * from the exact preserved timestamp after exiting YouTube video playback.
     */
    fun resumeFromVideoAfterCodecRelease(
        resumePositionMs: Long? = null,
        autoPlay: Boolean = true
    ) {
        runOnPlayerMainThread {
            restoreAtmosphereAfterVideoIfNeeded()
            val track = _playbackState.value.currentTrack ?: return@runOnPlayerMainThread
            val knownDur = track.durationMs.takeIf { it > 0L } ?: _playbackState.value.durationMs
            val rawTarget = resumePositionMs ?: _playbackState.value.positionMs
            val targetPosMs = if (knownDur > 0L) {
                rawTarget.coerceIn(0L, knownDur)
            } else {
                rawTarget.coerceAtLeast(0L)
            }
            _playbackState.update {
                it.copy(
                    positionMs = targetPosMs,
                    durationMs = if (knownDur > 0L) knownDur else it.durationMs
                )
            }

            if (autoPlay && !_playbackState.value.isPlaying) {
                loadAndStart(
                    url = getPlayableUrl(track),
                    startPositionMs = targetPosMs,
                    autoPlay = true
                )
            } else {
                syncSystemMediaSession()
            }
        }
    }

    private fun restoreAtmosphereAfterVideoIfNeeded() {
        if (!codecsSuspendedForVideo) return
        codecsSuspendedForVideo = false
        if (!isEffectiveBitPerfectActive() && currentSettings.selectedAtmosphere != AtmosphereType.NONE) {
            try {
                atmosphereEngine.setAtmosphere(
                    currentSettings.selectedAtmosphere,
                    currentSettings.atmosphereVolume
                )
            } catch (_: Exception) {}
        }
    }

    /**
     * Safely toggles play/pause with instant response.
     * If the player is already buffered in STATE_READY or STATE_BUFFERING, resumes immediately in 0ms.
     */
    fun togglePlayPause() {
        runOnPlayerMainThread {
            val track = _playbackState.value.currentTrack ?: return@runOnPlayerMainThread
            preBufferJob?.cancel()
            preBufferJob = null
            val player = getOrCreateExoPlayer()

            if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) {
                isTransitioningMediaItem = false
                intendedPlayWhenReady = false
                pendingResumeOnNetworkRestore = false
                bufferingWatchdogJob?.cancel()
                bufferingWatchdogJob = null
                fallbackRecoveryJob?.cancel()
                fallbackRecoveryJob = null
                volumeFadeInJob?.cancel()
                seamlessAbrCoordinator.cancel {
                    _playbackState.update { it.copy(abrTransitionState = AbrTransitionState(AbrTransitionPhase.IDLE, null)) }
                }
                player.pause()
                _playbackState.update { it.copy(isPlaying = false, isBuffering = false) }
                stopProgressTracker()
                syncSystemMediaSession()
            } else {
                pendingResumeOnNetworkRestore = false
                intendedPlayWhenReady = true
                restoreAtmosphereAfterVideoIfNeeded()
                if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
                    requestMediaAudioFocus()
                    usbDacRouter.applyRoutingToPlayer(
                        exoPlayer = player,
                        settings = currentSettings,
                        track = track,
                        resolvedStreamUrl = currentAttemptUrl.orEmpty()
                    )
                    applyVolumeForPlayback(player, startFadeIn = false)
                    player.playWhenReady = true
                    player.play()
                    _playbackState.update { it.copy(isPlaying = true) }
                    syncSystemMediaSession()
                    startProgressTracker()
                } else {
                    loadAndStart(getPlayableUrl(track), startPositionMs = _playbackState.value.positionMs)
                }
            }
        }
    }

    @Volatile
    private var lastManualSeekPositionMs: Long = -1L

    @Volatile
    private var lastManualSeekRealtimeMs: Long = 0L

    fun seekTo(positionMs: Long) {
        seamlessAbrCoordinator.cancel {
            _playbackState.update { it.copy(abrTransitionState = AbrTransitionState(AbrTransitionPhase.IDLE, null)) }
        }
        val currentTrack = _playbackState.value.currentTrack?.let { enrichTrackFromLibraryIndex(it) }
        val knownDur = maxOf(_playbackState.value.durationMs, currentTrack?.durationMs ?: 0L)
        val safePos = if (knownDur > 0L) {
            positionMs.coerceIn(0L, knownDur)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        lastManualSeekPositionMs = safePos
        lastManualSeekRealtimeMs = android.os.SystemClock.elapsedRealtime()
        _playbackState.update {
            it.copy(
                positionMs = safePos,
                durationMs = if (it.durationMs > 0L) it.durationMs else knownDur
            )
        }
        runOnPlayerMainThread {
            val player = exoPlayer
            if (player != null) {
                try {
                    val activeUrl = currentAttemptUrl.orEmpty()
                    val playerDur = try { player.duration } catch (_: Exception) { C.TIME_UNSET }
                    val playerSeekable = try { player.isCurrentMediaItemSeekable } catch (_: Exception) { true }
                    val currentLocalPosMs = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
                    val bufferedLocalPosMs = try { player.bufferedPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
                    val backBufferMs = adaptiveLoadControl.currentBackBufferDurationMs()
                    val wasPlaying = try {
                        player.playWhenReady || player.isPlaying || _playbackState.value.isPlaying
                    } catch (_: Exception) {
                        _playbackState.value.isPlaying
                    }

                    when (val action = resolveSeekAction(
                        targetPositionMs = safePos,
                        activeUrl = activeUrl,
                        isPlayingLocalFile = isPlayingFromLocalCacheFile,
                        transcodeSeekOffsetMs = transcodeSeekOffsetMs,
                        currentLocalPositionMs = currentLocalPosMs,
                        bufferedLocalPositionMs = bufferedLocalPosMs,
                        backBufferDurationMs = backBufferMs,
                        playerDurationMs = playerDur,
                        playerSeekable = playerSeekable
                    )) {
                        is SeekAction.InMemorySeek -> {
                            player.seekTo(action.playerTargetMs)
                            if (player.playbackState == Player.STATE_IDLE && currentTrack != null) {
                                player.prepare()
                            }
                        }

                        is SeekAction.ReloadDirectAtPosition -> {
                            if (currentTrack != null && activeUrl.isNotBlank()) {
                                streamLoadJob?.cancel()
                                try { player.stop() } catch (_: Exception) {}
                                transcodeSeekOffsetMs = 0L
                                loadAndStart(
                                    url = activeUrl,
                                    isFallback = true,
                                    startPositionMs = action.targetPositionMs,
                                    autoPlay = wasPlaying
                                )
                            } else {
                                player.seekTo(action.targetPositionMs)
                            }
                        }

                        is SeekAction.ReloadTranscodeWithOffset -> {
                            if (currentTrack != null) {
                                streamLoadJob?.cancel()
                                try { player.stop() } catch (_: Exception) {}

                                // Prefer raw Direct Play /library/parts/ when targeting Original quality
                                val directFromIndex = if (activePlayingTier.isOriginal && currentTrack.streamUrl.contains("/library/parts/")) {
                                    sanitizeStreamUrl(rewriteWithActiveServer(currentTrack.streamUrl.trim()))
                                } else null

                                if (!directFromIndex.isNullOrBlank()) {
                                    transcodeSeekOffsetMs = 0L
                                    loadAndStart(
                                        url = directFromIndex,
                                        isFallback = true,
                                        startPositionMs = action.targetPositionMs,
                                        autoPlay = wasPlaying
                                    )
                                } else {
                                    val offsetSec = action.offsetSeconds
                                    transcodeSeekOffsetMs = offsetSec * 1000L
                                    val targetBitrate = activePlayingTier.bitrateKbps.takeIf { it > 0 }
                                        ?: _playbackState.value.effectiveAudioBitrateKbps.takeIf { it > 0 }
                                        ?: 192
                                    val seekTranscodeUrl = when {
                                        activeUrl.contains("directPlay=1", ignoreCase = true) -> {
                                            buildBitPerfectDirectUrl(currentTrack, offsetSeconds = offsetSec)
                                        }
                                        activeUrl.contains("start.ogg", ignoreCase = true) ||
                                            !activeUrl.contains("start.mp3", ignoreCase = true) -> {
                                            buildPlexOggTranscodeUrl(
                                                currentTrack,
                                                maxBitrate = targetBitrate,
                                                offsetSeconds = offsetSec
                                            )
                                        }
                                        else -> {
                                            buildUniversalTranscodeUrl(
                                                currentTrack,
                                                maxBitrate = targetBitrate,
                                                offsetSeconds = offsetSec
                                            )
                                        }
                                    }
                                    if (!seekTranscodeUrl.isNullOrBlank()) {
                                        loadAndStart(
                                            url = sanitizeStreamUrl(seekTranscodeUrl),
                                            isFallback = true,
                                            startPositionMs = action.targetPositionMs,
                                            autoPlay = wasPlaying
                                        )
                                    } else {
                                        player.seekTo((safePos - transcodeSeekOffsetMs).coerceAtLeast(0L))
                                    }
                                }
                            } else {
                                player.seekTo((safePos - transcodeSeekOffsetMs).coerceAtLeast(0L))
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w("MusicPlayerManager", "seekTo failed", e)
                }
            }
            syncSystemMediaSession()
        }
    }

    fun playNext() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return

        val resolvedNextIndex = resolveNextTrackIndex(
            queueSize = state.queue.size,
            currentIndex = state.queueIndex,
            repeatMode = state.repeatMode,
            isNaturalCompletion = isNaturalCompletion
        )

        if (resolvedNextIndex != null && resolvedNextIndex in state.queue.indices) {
            val nextTrack = enrichTrackFromLibraryIndex(state.queue[resolvedNextIndex])
            checkAndNotifySkipIfEarly(nextTrack.ratingKey.ifBlank { nextTrack.id })
            isIncomingCrossfadeTransition = currentSettings.crossfadeEnabled && isNaturalCompletion
            _playbackState.update {
                it.copy(
                    queueIndex = resolvedNextIndex,
                    currentTrack = nextTrack,
                    positionMs = 0L,
                    durationMs = nextTrack.durationMs,
                    isBuffering = true,
                    isPlaying = true,
                    isLoadingLyrics = false,
                    lyricsSource = if (nextTrack.lyrics.isNotBlank()) "Local Cache" else ""
                )
            }
            syncSystemMediaSession()
            onTrackStarted?.invoke(nextTrack)
            loadAndStart(getPlayableUrl(nextTrack))
            maybeTriggerAutoRefill()
        } else {
            checkAndNotifySkipIfEarly(null)
            try {
                exoPlayer?.pause()
            } catch (_: Exception) {}
            _playbackState.update { it.copy(isPlaying = false, isBuffering = false, positionMs = 0L) }
            stopProgressTracker()
            syncSystemMediaSession()
        }
    }

    fun playPrevious() {
        val state = _playbackState.value
        if (state.queue.isEmpty()) return

        if (state.positionMs > 3000L) {
            seekTo(0)
            return
        }

        val targetIndex = resolvePreviousTrackIndex(
            queueSize = state.queue.size,
            currentIndex = state.queueIndex,
            positionMs = state.positionMs,
            repeatMode = state.repeatMode
        )

        if (targetIndex in state.queue.indices && targetIndex != state.queueIndex) {
            val prevTrack = enrichTrackFromLibraryIndex(state.queue[targetIndex])
            checkAndNotifySkipIfEarly(prevTrack.ratingKey.ifBlank { prevTrack.id })
            _playbackState.update {
                it.copy(
                    queueIndex = targetIndex,
                    currentTrack = prevTrack,
                    positionMs = 0L,
                    durationMs = prevTrack.durationMs,
                    isBuffering = true,
                    isPlaying = true,
                    isLoadingLyrics = false,
                    lyricsSource = if (prevTrack.lyrics.isNotBlank()) "Local Cache" else ""
                )
            }
            syncSystemMediaSession()
            onTrackStarted?.invoke(prevTrack)
            loadAndStart(getPlayableUrl(prevTrack))
        } else {
            seekTo(0)
        }
    }

    fun toggleShuffle() {
        val newShuffle = !_playbackState.value.shuffle
        setShuffleEnabled(newShuffle)
    }

    private data class ResequencedQueueSnapshot(
        val queue: List<Track>,
        val index: Int,
        val summary: String,
        val session: MixSessionState?,
        val sampledCatalogSize: Int,
        val autoRefillActive: Boolean
    )

    fun setShuffleEnabled(newShuffle: Boolean) {
        val current = _playbackState.value.currentTrack?.let { enrichTrackFromLibraryIndex(it) }
        val isSmart = currentSettings.smartShuffleEnabled
        val baseQueue = originalQueue.ifEmpty { _playbackState.value.queue }.ifEmpty {
            listOfNotNull(current)
        }
        if (originalQueue.isEmpty() && baseQueue.isNotEmpty()) {
            originalQueue = baseQueue
        }
        autoRefillJob?.cancel()

        val activeDjMode = if (sonicCapabilityState.isGuestDjEnabled) currentSettings.djMode else DjMode.OFF
        var newSession: MixSessionState? = null
        var sampledSize = 0
        var autoRefill = false

        val (newQueue, summary) = if (baseQueue.isEmpty()) {
            emptyList<Track>() to ""
        } else if (newShuffle && (baseQueue.size > 80 || (baseQueue.size == 1 && libraryCatalog.size > 1))) {
            val index = if (baseQueue.size == 1 && libraryCatalog.size > 1) {
                getOrBuildWholeLibraryIndex(baseQueue)
            } else {
                LibraryCatalogIndex.build(baseQueue, listeningHabitsMap, deduplicateAlbumVariants = true)
            }
            val shuffleBatch = SmartShuffleEngine.startWholeLibraryShuffleSession(
                index = index,
                smartShuffle = isSmart,
                anchorTrack = current,
                habitsByRatingKey = listeningHabitsMap,
                initialBatchSize = MixSessionState.DEFAULT_INITIAL_BATCH_SIZE
            )
            if (shuffleBatch != null) {
                newSession = shuffleBatch.sessionState
                sampledSize = shuffleBatch.sampledCatalogSize
                autoRefill = shuffleBatch.sampledCatalogSize > shuffleBatch.tracks.size
                shuffleBatch.tracks.map { enrichTrackFromLibraryIndex(it) } to shuffleBatch.summary
            } else {
                baseQueue to ""
            }
        } else if (newShuffle && isSmart) {
            val smartResult = SmartShuffleEngine.buildSmartShuffleQueue(
                tracks = baseQueue,
                anchorTrack = current,
                habitsByRatingKey = listeningHabitsMap
            )
            smartResult.orderedQueue to smartResult.summary
        } else {
            buildOrderedQueue(
                originalQueue = baseQueue,
                anchorTrack = current,
                shuffle = newShuffle,
                smartShuffle = false,
                habitsByRatingKey = listeningHabitsMap
            )
        }

        activeMixSession = newSession
        val newIndex = current?.let { trk ->
            newQueue.indexOfFirst { isSameTrack(it, trk) }.takeIf { it >= 0 }
        } ?: 0
        val updatedCurrent = newQueue.getOrNull(newIndex) ?: current
        currentSettings = currentSettings.copy(shuffleEnabled = newShuffle)

        _playbackState.update {
            it.copy(
                shuffle = newShuffle,
                smartShuffle = isSmart,
                djMode = activeDjMode,
                smartShuffleSummary = summary,
                mixSampledCatalogSize = sampledSize,
                mixAutoRefillActive = autoRefill,
                currentTrack = updatedCurrent,
                queue = newQueue,
                queueIndex = newIndex.coerceAtLeast(0)
            )
        }
        prefetchedNextForCurrentTrack = true
        prefetchNextTrackInQueue()
        onPlaybackModesChanged?.invoke(newShuffle, _playbackState.value.repeatMode)
        syncSystemMediaSession()
    }

    /**
     * Computes a fresh whole-library re-ordered queue for the current Shuffle and Guest DJ mode,
     * anchored to the currently playing track with ZERO subset truncation.
     */
    private fun computeResequencedQueueSnapshot(): ResequencedQueueSnapshot? {
        val state = _playbackState.value
        val activeDjMode = currentSettings.djMode
        val rawBaseQueue = originalQueue.ifEmpty { state.queue }.ifEmpty {
            listOfNotNull(state.currentTrack)
        }
        if (rawBaseQueue.isEmpty() && libraryCatalog.isEmpty()) return null
        if (originalQueue.isEmpty() && rawBaseQueue.isNotEmpty()) {
            originalQueue = rawBaseQueue
        }

        val current = (state.currentTrack ?: rawBaseQueue.getOrNull(state.queueIndex) ?: rawBaseQueue.firstOrNull())?.let {
            enrichTrackFromLibraryIndex(it)
        }
        val isShuffle = state.shuffle
        val isSmart = currentSettings.smartShuffleEnabled

        if (isShuffle && (rawBaseQueue.size > 80 || (rawBaseQueue.size <= 1 && libraryCatalog.size > 1))) {
            val index = if (rawBaseQueue.size <= 1 && libraryCatalog.size > 1) {
                getOrBuildWholeLibraryIndex(rawBaseQueue)
            } else {
                LibraryCatalogIndex.build(rawBaseQueue, listeningHabitsMap, deduplicateAlbumVariants = true)
            }
            val shuffleBatch = SmartShuffleEngine.startWholeLibraryShuffleSession(
                index = index,
                smartShuffle = isSmart,
                anchorTrack = current,
                habitsByRatingKey = listeningHabitsMap,
                initialBatchSize = MixSessionState.DEFAULT_INITIAL_BATCH_SIZE
            ) ?: return null
            val enrichedQueue = shuffleBatch.tracks.map { enrichTrackFromLibraryIndex(it) }
            val resolvedIndex = current?.let { cur ->
                enrichedQueue.indexOfFirst { isSameTrack(it, cur) }.coerceAtLeast(0)
            } ?: 0
            return ResequencedQueueSnapshot(
                queue = enrichedQueue,
                index = resolvedIndex,
                summary = shuffleBatch.summary,
                session = shuffleBatch.sessionState,
                sampledCatalogSize = shuffleBatch.sampledCatalogSize,
                autoRefillActive = shuffleBatch.sampledCatalogSize > enrichedQueue.size
            )
        }

        if (rawBaseQueue.isEmpty()) return null
        val (baseOrdered, baseSummary) = if (isShuffle && isSmart) {
            val smartResult = SmartShuffleEngine.buildSmartShuffleQueue(
                tracks = rawBaseQueue,
                anchorTrack = current,
                habitsByRatingKey = listeningHabitsMap
            )
            smartResult.orderedQueue to smartResult.summary
        } else {
            buildOrderedQueue(
                originalQueue = rawBaseQueue,
                anchorTrack = current,
                shuffle = isShuffle,
                smartShuffle = false,
                habitsByRatingKey = listeningHabitsMap
            )
        }
        val enrichedQueue = baseOrdered.map { enrichTrackFromLibraryIndex(it) }
        val resolvedIndex = current?.let { cur ->
            enrichedQueue.indexOfFirst { isSameTrack(it, cur) }.coerceAtLeast(0)
        } ?: 0
        return ResequencedQueueSnapshot(
            queue = enrichedQueue,
            index = resolvedIndex,
            summary = baseSummary,
            session = null,
            sampledCatalogSize = enrichedQueue.size,
            autoRefillActive = false
        )
    }

    /**
     * Re-applies the active shuffle mode (Smart Shuffle vs Standard Shuffle vs Unshuffled)
     * and active Guest DJ mode to the current queue.
     */
    fun reapplyActiveShuffleQueue() {
        djQueueJob?.cancel()
        autoRefillJob?.cancel()
        val snapshot = computeResequencedQueueSnapshot() ?: return
        activeMixSession = snapshot.session
        val isSmart = currentSettings.smartShuffleEnabled
        val activeDjMode = currentSettings.djMode
        val current = _playbackState.value.currentTrack
        val updatedCurrent = (snapshot.queue.getOrNull(snapshot.index) ?: current)?.let { live ->
            if (current != null && isSameTrack(live, current)) {
                live.copy(isFavorite = current.isFavorite)
            } else live
        }

        _playbackState.update {
            it.copy(
                smartShuffle = isSmart,
                djMode = activeDjMode,
                smartShuffleSummary = snapshot.summary,
                mixSampledCatalogSize = snapshot.sampledCatalogSize,
                mixAutoRefillActive = snapshot.autoRefillActive,
                currentTrack = updatedCurrent,
                queue = snapshot.queue,
                queueIndex = snapshot.index
            )
        }
        prefetchedNextForCurrentTrack = true
        prefetchNextTrackInQueue()
        if (activeDjMode != DjMode.OFF && snapshot.queue.isNotEmpty()) {
            onDjQueuePopulated?.invoke(activeDjMode, snapshot.queue, snapshot.summary)
        }
        syncSystemMediaSession()
    }

    /**
     * Re-applies active Shuffle or Plexamp Guest DJ mode off the main thread.
     * When a Guest DJ is active (and Plex Sonic Analysis is enabled), queries Plex Media Server's
     * Sonic Analysis endpoints via [PlexampGuestDjEngine] instead of local heuristics.
     */
    fun reapplyActiveShuffleQueueAsync() {
        djQueueJob?.cancel()
        autoRefillJob?.cancel()
        val targetDjMode = if (sonicCapabilityState.isGuestDjEnabled) currentSettings.djMode else DjMode.OFF
        if (targetDjMode != DjMode.OFF) {
            applyPlexampGuestDjQueueAsync(targetDjMode)
            return
        }
        val totalPoolSize = originalQueue.size + libraryCatalog.size
        if (totalPoolSize <= 250) {
            reapplyActiveShuffleQueue()
            return
        }
        val isSmart = currentSettings.smartShuffleEnabled
        djQueueJob = playerScope.launch(Dispatchers.Default) {
            val snapshot = computeResequencedQueueSnapshot() ?: return@launch
            if (!isActive) return@launch
            withContext(Dispatchers.Main.immediate) {
                if (currentSettings.djMode != targetDjMode) return@withContext
                activeMixSession = snapshot.session
                val current = _playbackState.value.currentTrack
                val updatedCurrent = (snapshot.queue.getOrNull(snapshot.index) ?: current)?.let { live ->
                    if (current != null && isSameTrack(live, current)) {
                        live.copy(isFavorite = current.isFavorite)
                    } else live
                }
                _playbackState.update {
                    it.copy(
                        smartShuffle = isSmart,
                        djMode = targetDjMode,
                        smartShuffleSummary = snapshot.summary,
                        mixSampledCatalogSize = snapshot.sampledCatalogSize,
                        mixAutoRefillActive = snapshot.autoRefillActive,
                        currentTrack = updatedCurrent,
                        queue = snapshot.queue,
                        queueIndex = snapshot.index
                    )
                }
                prefetchedNextForCurrentTrack = true
                prefetchNextTrackInQueue()
                syncSystemMediaSession()
            }
        }
    }

    private fun applyPlexampGuestDjQueueAsync(targetDjMode: DjMode) {
        if (targetDjMode == DjMode.OFF || !sonicCapabilityState.isGuestDjEnabled) return
        val dataSource = resolveActiveSonicDataSource() ?: return
        val state = _playbackState.value
        val rawBaseQueue = originalQueue.ifEmpty { state.queue }.ifEmpty {
            listOfNotNull(state.currentTrack)
        }
        val anchor = (state.currentTrack ?: rawBaseQueue.getOrNull(state.queueIndex) ?: rawBaseQueue.firstOrNull())
            ?.let { enrichTrackFromLibraryIndex(it) }
            ?: return
        if (originalQueue.isEmpty() && rawBaseQueue.isNotEmpty()) {
            originalQueue = rawBaseQueue
        }
        val anchorIdx = rawBaseQueue.indexOfFirst { isSameTrack(it, anchor) }
        val upcoming = if (anchorIdx >= 0 && anchorIdx + 1 < rawBaseQueue.size) {
            rawBaseQueue.subList(anchorIdx + 1, rawBaseQueue.size)
        } else {
            rawBaseQueue.filterNot { isSameTrack(it, anchor) }
        }

        _playbackState.update { cur ->
            cur.copy(
                djMode = targetDjMode,
                smartShuffleSummary = "Curating ${targetDjMode.title} via Plex Sonic Analysis…"
            )
        }

        djQueueJob = playerScope.launch(Dispatchers.IO) {
            val djResult = PlexampGuestDjEngine.buildQueue(
                mode = targetDjMode,
                anchorTrack = anchor,
                upcomingTracks = upcoming,
                dataSource = dataSource,
                sonicAnalysisEnabled = sonicCapabilityState.isGuestDjEnabled
            ) ?: return@launch
            if (!isActive || djResult.tracks.isEmpty()) return@launch
            val enrichedQueue = djResult.tracks.map { enrichTrackFromLibraryIndex(it) }
            withContext(Dispatchers.Main.immediate) {
                if (currentSettings.djMode != targetDjMode || !sonicCapabilityState.isGuestDjEnabled) {
                    return@withContext
                }
                activeMixSession = null
                djFreezeOriginTrack = anchor
                djSessionUsedKeys.clear()
                enrichedQueue.forEach { djSessionUsedKeys.add(LibraryCatalogIndex.trackKey(it)) }
                val current = _playbackState.value.currentTrack
                val resolvedIndex = (current ?: anchor).let { cur ->
                    enrichedQueue.indexOfFirst { isSameTrack(it, cur) }.coerceAtLeast(0)
                }
                val updatedCurrent = (enrichedQueue.getOrNull(resolvedIndex) ?: current)?.let { live ->
                    if (current != null && isSameTrack(live, current)) {
                        live.copy(isFavorite = current.isFavorite)
                    } else live
                }
                _playbackState.update { cur ->
                    cur.copy(
                        djMode = targetDjMode,
                        smartShuffleSummary = djResult.summary,
                        mixSampledCatalogSize = enrichedQueue.size,
                        mixAutoRefillActive = djResult.canAutoRefill,
                        currentTrack = updatedCurrent,
                        queue = enrichedQueue,
                        queueIndex = resolvedIndex
                    )
                }
                prefetchedNextForCurrentTrack = true
                prefetchNextTrackInQueue()
                onDjQueuePopulated?.invoke(targetDjMode, enrichedQueue, djResult.summary)
                syncSystemMediaSession()
            }
        }
    }

    fun setDjMode(mode: DjMode) {
        val effectiveMode = if (mode != DjMode.OFF && !sonicCapabilityState.isGuestDjEnabled) {
            DjMode.OFF
        } else {
            mode
        }
        currentSettings = currentSettings.copy(djMode = effectiveMode)
        if (effectiveMode == DjMode.OFF) {
            djFreezeOriginTrack = null
            djSessionUsedKeys.clear()
        }
        _playbackState.update { it.copy(djMode = effectiveMode) }
        reapplyActiveShuffleQueueAsync()
    }

    fun cycleDjMode(): DjMode {
        if (!sonicCapabilityState.isGuestDjEnabled) {
            if (_playbackState.value.djMode != DjMode.OFF) {
                setDjMode(DjMode.OFF)
            }
            return DjMode.OFF
        }
        val modes = DjMode.entries
        val next = modes[(modes.indexOf(_playbackState.value.djMode) + 1) % modes.size]
        setDjMode(next)
        return next
    }

    fun toggleRepeat() {
        val nextRepeat = cycleRepeatMode(_playbackState.value.repeatMode)
        setRepeatMode(nextRepeat)
    }

    fun setRepeatMode(mode: RepeatMode) {
        currentSettings = currentSettings.copy(repeatMode = mode)
        _playbackState.update { it.copy(repeatMode = mode) }
        onPlaybackModesChanged?.invoke(_playbackState.value.shuffle, mode)
        syncSystemMediaSession()
    }

    fun cycleVisualizerMode() {
        val modes = VisualizerMode.entries
        val nextIndex = (modes.indexOf(_playbackState.value.visualizerMode) + 1) % modes.size
        _playbackState.update { it.copy(visualizerMode = modes[nextIndex]) }
    }

    private fun handleTrackCompletion() {
        val completedTrack = _playbackState.value.currentTrack
        val completedKey = completedTrack?.ratingKey?.ifBlank { completedTrack.id }.orEmpty()
        if (_playbackState.value.repeatMode != RepeatMode.ONE &&
            completedKey.isNotBlank() &&
            completedTrackMediaId == completedKey
        ) {
            return
        }
        completedTrackMediaId = completedKey

        val completedDur = _playbackState.value.durationMs.takeIf { it > 0L } ?: (completedTrack?.durationMs ?: 0L)
        if (completedTrack != null) {
            onTrackCompleted?.invoke(completedTrack, completedDur)
        }

        isNaturalCompletion = true
        try {
            when (_playbackState.value.repeatMode) {
                RepeatMode.ONE -> {
                    completedTrackMediaId = ""
                    seekTo(0)
                    try {
                        val player = getOrCreateExoPlayer()
                        player.play()
                        _playbackState.update { it.copy(isPlaying = true) }
                        startProgressTracker()
                    } catch (e: Exception) {
                        Log.e("MusicPlayerManager", "Failed to restart track on RepeatMode.ONE", e)
                        val track = _playbackState.value.currentTrack
                        if (track != null) {
                            loadAndStart(getPlayableUrl(track))
                        }
                    }
                }
                RepeatMode.ALL -> {
                    playNext()
                }
                RepeatMode.OFF -> {
                    if (_playbackState.value.queueIndex < _playbackState.value.queue.size - 1) {
                        playNext()
                    } else {
                        _playbackState.update { it.copy(isPlaying = false, isBuffering = false, positionMs = 0L) }
                        stopProgressTracker()
                    }
                }
            }
        } finally {
            isNaturalCompletion = false
        }
    }

    private fun startProgressTracker() {
        stopProgressTracker()
        progressJob = playerScope.launch {
            while (isActive) {
                val player = exoPlayer
                if (player != null && player.isPlaying) {
                    val currentTrack = _playbackState.value.currentTrack
                    val currentKey = currentTrack?.ratingKey?.ifBlank { currentTrack.id }.orEmpty()
                    val loadedId = try { player.currentMediaItem?.mediaId.orEmpty() } catch (_: Exception) { "" }
                    if (currentKey.isNotBlank() && loadedId.isNotBlank() && loadedId != currentKey) {
                        delay(200L)
                        continue
                    }

                    val playerDur = try { player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L } catch (_: Exception) { 0L }
                    val trackMetaDur = currentTrack?.durationMs?.takeIf { it > 0L } ?: 0L
                    val reconciledTargetMs = reconcileIgnoredTranscodeOffsetIfNeeded(
                        player = player,
                        playerDurMs = playerDur,
                        trackDurMs = trackMetaDur
                    )
                    val metadataDur = if (trackMetaDur > 0L) trackMetaDur else _playbackState.value.durationMs
                    val effectiveDur = resolveEffectiveTrackDurationMs(
                        playerDurationMs = playerDur,
                        trackDurationMs = metadataDur,
                        transcodeSeekOffsetMs = transcodeSeekOffsetMs
                    )

                    val elapsedSinceTrackLoad = (android.os.SystemClock.elapsedRealtime() - lastTrackLoadRealtimeMs).coerceAtLeast(0L)
                    var rawPos = reconciledTargetMs
                        ?: ((try { player.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }) + transcodeSeekOffsetMs)
                    if (elapsedSinceTrackLoad < 2500L && effectiveDur > 15_000L && rawPos > effectiveDur - 5_000L && lastManualSeekPositionMs < 0L) {
                        // Guard against stale outgoing track position briefly reported during transition
                        rawPos = transcodeSeekOffsetMs
                    }

                    val seekTarget = lastManualSeekPositionMs
                    val elapsedSinceSeek = android.os.SystemClock.elapsedRealtime() - lastManualSeekRealtimeMs
                    val pos = if (seekTarget >= 0L && elapsedSinceSeek in 0..3500L) {
                        if (abs(rawPos - seekTarget) <= 1500L) {
                            lastManualSeekPositionMs = -1L
                            rawPos
                        } else {
                            (seekTarget + elapsedSinceSeek).coerceIn(0L, effectiveDur.coerceAtLeast(seekTarget))
                        }
                    } else {
                        if (seekTarget >= 0L) lastManualSeekPositionMs = -1L
                        rawPos
                    }

                    if (!prefetchedNextForCurrentTrack && pos >= 1_200L) {
                        prefetchedNextForCurrentTrack = true
                        prefetchNextTrackInQueue()
                    }

                    // Live ExoPlayer buffer headroom & periodic YouTube-style ABR evaluation (~every 2s)
                    val bufferedAheadMs = try {
                        player.totalBufferedDuration.coerceAtLeast(0L)
                    } catch (_: Exception) {
                        0L
                    }
                    val stabilitySnap = networkMonitor.computeStabilitySnapshot()
                    val nowRealtime = android.os.SystemClock.elapsedRealtime()
                    val recentlySought = lastManualSeekPositionMs >= 0L || (nowRealtime - lastManualSeekRealtimeMs) < 5_000L
                    if (currentTrack != null &&
                        currentSettings.adaptiveAudioStreamingEnabled &&
                        hasTrackStartedPlayback &&
                        !isTransitioningMediaItem &&
                        elapsedSinceTrackLoad >= AdaptiveAbrLadderController.MIN_POSITION_MS_FOR_DOWNGRADE &&
                        pos >= AdaptiveAbrLadderController.MIN_POSITION_MS_FOR_DOWNGRADE &&
                        !recentlySought &&
                        !seamlessAbrCoordinator.isHandoffInProgress &&
                        (nowRealtime - lastAbrEvaluationRealtimeMs) >= 2_000L
                    ) {
                        lastAbrEvaluationRealtimeMs = nowRealtime
                        val isLossless = isLosslessTrack(currentTrack)
                        val sourceKbps = abrController.parseEstimatedTrackBitrateKbps(currentTrack, isLossless)
                        val isPlayerBuffering = player.playbackState == Player.STATE_BUFFERING
                        val decision = abrController.evaluateMidSongTransition(
                            activeTier = activePlayingTier,
                            isPlayingFromLocalCache = isPlayingFromLocalCacheFile,
                            isOfflineDownloaded = isPermanentlyDownloadedOffline(currentTrack),
                            positionMs = pos,
                            durationMs = effectiveDur,
                            bufferedAheadMs = bufferedAheadMs,
                            snapshot = stabilitySnap,
                            sourceBitrateKbps = sourceKbps,
                            isLosslessSource = isLossless,
                            alwaysTranscodeOnMobileData = currentSettings.alwaysTranscodeOnMobileData,
                            mobileDataMaxBitrateKbps = currentSettings.mobileDataMaxBitrateKbps,
                            adaptiveStreamingEnabled = currentSettings.adaptiveAudioStreamingEnabled,
                            bitPerfectActive = isEffectiveBitPerfectActive(),
                            isCurrentlyBuffering = isPlayerBuffering
                        )
                        when (decision) {
                            is AbrSwitchDecision.Downgrade -> {
                                // Emergency mid-song protective step-down only when actively stalling / draining
                                initiateSeamlessQualitySwitch(
                                    track = currentTrack,
                                    targetTier = decision.targetTier,
                                    isUpgrade = false,
                                    reason = decision.reason
                                )
                            }
                            is AbrSwitchDecision.Upgrade,
                            AbrSwitchDecision.Hold -> {
                                // Zero mid-song upgrade glitches: apply quality improvements cleanly at
                                // the next track boundary by re-planning background prefetch when network improves.
                                val currentOptimalTier = resolveTargetTierForTrack(currentTrack)
                                val prevPrefetched = lastPrefetchedTargetTier
                                if (prefetchedNextForCurrentTrack &&
                                    (prevPrefetched == null || currentOptimalTier.isHigherThan(prevPrefetched))
                                ) {
                                    lastPrefetchedTargetTier = currentOptimalTier
                                    prefetchNextTrackInQueue()
                                }
                            }
                        }
                    }

                    // Smooth Crossfade & Dynamic Atmosphere Transition Logic (Bypassed in Bit-Perfect Mode or ABR micro-crossfade)
                    val bitPerfectActive = isEffectiveBitPerfectActive()
                    val fadeMs = (currentSettings.crossfadeDurationSeconds * 1000L).coerceAtLeast(2000L)
                    val fadeInWindowMs = (fadeMs / 2L).coerceAtLeast(1000L)
                    var isTrans = false
                    var fadeProg = 0f
                    var activeVariant = _playbackState.value.transitionVariant
                    var nextNonce = _playbackState.value.transitionVariationNonce

                    if (seamlessAbrCoordinator.isCrossfadingNow) {
                        // Do not touch player volume while the 160ms equal-power ABR cosine crossfade is active
                    } else if (bitPerfectActive) {
                        // Strictly enforce 0.0 dB unity gain (1.0f) with zero software attenuation
                        if (player.volume != 1.0f) {
                            try { player.volume = 1.0f } catch (_: Exception) {}
                        }
                        atmosphereEngine.updateCrossfadeMixEnvelope(false, 0f, false)
                    } else if (isAudioFocusDucked) {
                        // Respect transient audio focus ducking (e.g., navigation prompt / notification)
                        if (player.volume != 0.2f) {
                            try { player.volume = 0.2f } catch (_: Exception) {}
                        }
                    } else if (currentSettings.crossfadeEnabled && effectiveDur > fadeMs * 2) {
                        val remainingMs = effectiveDur - pos
                        if (pos in 0..fadeInWindowMs) {
                            // Do not fight startSmoothFadeInIfNeeded or drop volume on manual start!
                            if (volumeFadeInJob?.isActive != true && player.volume < 0.99f) {
                                try { player.volume = 1.0f } catch (_: Exception) {}
                            }
                            isTrans = pos < (fadeInWindowMs.coerceAtMost(2000L)) && volumeFadeInJob?.isActive == true
                            fadeProg = if (isTrans) (pos.toFloat() / fadeInWindowMs).coerceIn(0f, 1f) else 0f
                            atmosphereEngine.updateCrossfadeMixEnvelope(
                                isTransitioning = isTrans,
                                crossfadeProgress = fadeProg,
                                isIncomingFadeIn = true
                            )
                        } else if (remainingMs in 1..fadeMs && pos >= 5_000L && elapsedSinceTrackLoad >= 4_000L) {
                            isTrans = true
                            fadeProg = (1f - (remainingMs.toFloat() / fadeMs)).coerceIn(0f, 1f)
                            val outVol = (remainingMs.toFloat() / fadeMs).coerceIn(0.12f, 1.0f)
                            try { player.volume = outVol } catch (_: Exception) {}

                            if (!crossfadeTriggeredForCurrentTrack) {
                                crossfadeTriggeredForCurrentTrack = true
                                if (currentSettings.selectedAtmosphere != AtmosphereType.NONE && currentSettings.dynamicEffectsEnabled) {
                                    activeVariant = atmosphereEngine.triggerTransitionEffect(currentSettings.selectedAtmosphere)
                                    nextNonce += 1
                                }
                            }
                            atmosphereEngine.updateCrossfadeMixEnvelope(
                                isTransitioning = true,
                                crossfadeProgress = fadeProg,
                                isIncomingFadeIn = false
                            )

                            if (remainingMs <= 220L) {
                                playerScope.launch { handleTrackCompletion() }
                                break
                            }
                        } else {
                            if (volumeFadeInJob?.isActive != true && player.volume != 1.0f) {
                                try { player.volume = 1.0f } catch (_: Exception) {}
                            }
                            atmosphereEngine.updateCrossfadeMixEnvelope(
                                isTransitioning = false,
                                crossfadeProgress = 0f,
                                isIncomingFadeIn = false
                            )
                        }
                    } else {
                        if (volumeFadeInJob?.isActive != true && player.volume != 1.0f) {
                            try { player.volume = 1.0f } catch (_: Exception) {}
                        }
                        isTrans = pos in 0..1600L && currentSettings.selectedAtmosphere != AtmosphereType.NONE
                        fadeProg = if (isTrans) (pos.toFloat() / 1600f).coerceIn(0f, 1f) else 0f
                        atmosphereEngine.updateCrossfadeMixEnvelope(
                            isTransitioning = isTrans,
                            crossfadeProgress = fadeProg,
                            isIncomingFadeIn = true
                        )
                    }

                    val current = _playbackState.value
                    if (abs(pos - current.positionMs) >= 650L ||
                        effectiveDur != current.durationMs ||
                        isTrans != current.isTransitioning ||
                        abs(fadeProg - current.crossfadeProgress) >= 0.02f ||
                        activeVariant != current.transitionVariant ||
                        nextNonce != current.transitionVariationNonce ||
                        bitPerfectActive != current.isBitPerfectActive ||
                        abs(bufferedAheadMs - current.bufferedAheadMs) >= 1_500L ||
                        abs(stabilitySnap.stabilityScore - current.networkStabilityScore) >= 0.04f ||
                        activePlayingTier != current.activeQualityTier
                    ) {
                        _playbackState.update {
                            it.copy(
                                positionMs = pos,
                                durationMs = effectiveDur,
                                isTransitioning = isTrans,
                                crossfadeProgress = fadeProg,
                                transitionAtmosphere = currentSettings.selectedAtmosphere,
                                transitionVariant = activeVariant,
                                transitionVariationNonce = nextNonce,
                                isBitPerfectActive = bitPerfectActive,
                                bufferedAheadMs = bufferedAheadMs,
                                networkStabilityScore = stabilitySnap.stabilityScore,
                                isSurvivalBufferingActive = stabilitySnap.isSurvivalModeActive,
                                activeQualityTier = activePlayingTier
                            )
                        }
                    }
                    delay(if (isTrans) 180L else 750L)
                } else {
                    delay(750L)
                }
            }
        }
    }

    private fun stopProgressTracker() {
        progressJob?.cancel()
        progressJob = null
    }

    /**
     * Responds to ConnectivityManager network switch events (e.g. Wi-Fi to cellular during transit).
     * Pre-emptively evicts stale socket pools, adjusts ExoPlayer buffer thresholds (15s Wi-Fi vs 35s-120s transit),
     * and trims/re-attaches stalled audio streams before playback stalls can occur.
     */
    private fun handleNetworkSwitch(
        oldState: NetworkConnectivityState,
        newState: NetworkConnectivityState
    ) {
        val isCellularOrMetered = newState.type == NetworkType.CELLULAR || newState.isMetered
        Log.i(
            "MusicPlayerManager",
            "Network switched from ${oldState.type} to ${newState.type} (metered=${newState.isMetered}). Pre-emptively adjusting ExoPlayer buffer..."
        )
        PlaybackDiagnosticsLog.updateEnvironment(networkLabel = newState.type.label)

        val networkTypeChanged = oldState.type != newState.type
        val reconnectedFromOffline = !oldState.isConnected && newState.isConnected
        val isGenuineTransportSwitch = networkTypeChanged || reconnectedFromOffline

        if (isGenuineTransportSwitch) {
            PlaybackDiagnosticsLog.record(
                DiagnosticCategory.NETWORK,
                "Transport changed: ${oldState.type.label} -> ${newState.type.label} (connected=${newState.isConnected}, metered=${newState.isMetered})"
            )
            // 1. Pre-emptively evict dead sockets ONLY on a genuine network transport switch / reconnect
            // (avoid severing healthy OkHttp proxy streams during harmless cellular signal-bar updates)
            httpClient.connectionPool.evictAll()
        }

        // 1b. CRITICAL: Promote remote WAN/Relay route BEFORE any prefetch or resume fires on Cellular!
        // Covers BOTH Wi-Fi -> Cellular transitions AND cold-start / resume already on Cellular.
        if (newState.type == NetworkType.CELLULAR && newState.isConnected) {
            val beforeHost = activeServerUrl
            val resolved = resolveEffectiveServerUrl()
            if (isLocalLanAddress(resolved)) {
                requestServerRouteDiscoveryIfNeeded("cellular_active_lan_route")
            } else if (resolved != beforeHost) {
                Log.i("MusicPlayerManager", "Promoted remote server route for Cellular: ${PlaybackDiagnosticsLog.extractSafeHost(resolved)}")
            }
        }

        val snap = networkMonitor.computeStabilitySnapshot(newState)
        adaptiveLoadControl.updateFromStability(snap, newState.shouldBufferAggressively)

        val activeTrack = _playbackState.value.currentTrack
        val targetTier = resolveTargetTierForTrack(activeTrack)
        val qualityLabel = resolveQualityLabelForTrack(activeTrack, activePlayingTier.bitrateKbps)
        _playbackState.update {
            it.copy(
                networkType = newState.type.label,
                isTransitBufferingActive = isCellularOrMetered || newState.shouldBufferAggressively || snap.isSurvivalModeActive,
                networkStabilityScore = snap.stabilityScore,
                isSurvivalBufferingActive = snap.isSurvivalModeActive,
                adaptiveAudioQualityLabel = qualityLabel
            )
        }
        // Re-plan upcoming queue: weak signal builds 3-5 track survival cushion; Wi-Fi recovery promotes survival buffers!
        if (newState.isConnected) {
            prefetchNextTrackInQueue(maxLookahead = snap.recommendedLookaheadTracks.coerceAtLeast(3))
            if (pendingResumeOnNetworkRestore && activeTrack != null && !_playbackState.value.isPlaying) {
                pendingResumeOnNetworkRestore = false
                Log.i("MusicPlayerManager", "Network restored (${newState.type}); auto-resuming queued track '${activeTrack.title}'")
                runOnPlayerMainThread {
                    val current = _playbackState.value.currentTrack ?: return@runOnPlayerMainThread
                    loadAndStart(
                        url = getPlayableUrl(current),
                        isFallback = true,
                        startPositionMs = _playbackState.value.positionMs
                    )
                }
            }
        }

        // 3. Pre-emptively flush stale allocator allocations only on transport switch
        if (isGenuineTransportSwitch) {
            adaptiveLoadControl.flushStaleBuffer()
        }

        // 4. Pre-emptively inspect current ExoPlayer buffer and trigger seamless dual-deck quality transition
        if (!isGenuineTransportSwitch) return
        runOnPlayerMainThread {
            val player = exoPlayer ?: return@runOnPlayerMainThread
            try {
                if (player.isPlaying || player.playbackState == Player.STATE_BUFFERING) {
                    val bufferedMs = player.totalBufferedDuration.coerceAtLeast(0L)
                    val curPosMs = (player.currentPosition.coerceAtLeast(0L) + transcodeSeekOffsetMs)
                    val totalDurMs = maxOf(_playbackState.value.durationMs, activeTrack?.durationMs ?: 0L)
                    val remainingMs = if (totalDurMs > 0L) totalDurMs - curPosMs else Long.MAX_VALUE

                    val shouldHoldOriginalOnHealthyCellular = activePlayingTier.isOriginal &&
                        newState.type == NetworkType.CELLULAR &&
                        !currentSettings.alwaysTranscodeOnMobileData &&
                        !snap.isSurvivalModeActive &&
                        snap.signalLevel >= 3 &&
                        bufferedMs >= 8_000L

                    if (networkTypeChanged &&
                        activeTrack != null &&
                        !isPermanentlyDownloadedOffline(activeTrack) &&
                        !isEffectiveBitPerfectActive() &&
                        targetTier != activePlayingTier &&
                        !shouldHoldOriginalOnHealthyCellular
                    ) {
                        val isUpgrade = targetTier.isHigherThan(activePlayingTier)
                        val isStallingOrLowBuffer = bufferedMs < AdaptiveAbrLadderController.EMERGENCY_BUFFER_FLOOR_MS ||
                            player.playbackState == Player.STATE_BUFFERING
                        if (isUpgrade) {
                            // Zero-glitch policy: NEVER interrupt the active track mid-song for an upward upgrade
                            // (e.g. Cellular -> Wi-Fi). Upcoming tracks are already promoted to Original via prefetch.
                            Log.i(
                                "MusicPlayerManager",
                                "Network upgraded (${oldState.type} -> ${newState.type}); holding current track at $activePlayingTier to avoid mid-song glitch; next track will start at $targetTier"
                            )
                        } else if (isStallingOrLowBuffer) {
                            // Only intervene mid-song on a downgrade if buffer is critically low / stalling
                            if (bufferedMs >= 2_500L && remainingMs >= AdaptiveAbrLadderController.MIN_REMAINING_TRACK_MS_FOR_SWITCH && player.isPlaying) {
                                initiateSeamlessQualitySwitch(
                                    track = activeTrack,
                                    targetTier = targetTier,
                                    isUpgrade = false,
                                    reason = "Emergency network switch ${oldState.type} -> ${newState.type} (buf=${bufferedMs}ms)"
                                )
                                return@runOnPlayerMainThread
                            } else if (currentSettings.alwaysTranscodeOnMobileData && newState.type == NetworkType.CELLULAR) {
                                val baseUpdatedUrl = getPlayableUrl(activeTrack)
                                if (baseUpdatedUrl.isNotBlank() && baseUpdatedUrl != currentAttemptUrl) {
                                    val offsetSec = if (curPosMs >= 2_000L) curPosMs / 1000L else 0L
                                    val effectiveUpdatedUrl = if (offsetSec > 0L && baseUpdatedUrl.contains("/music/:/transcode/") && !baseUpdatedUrl.contains("offset=")) {
                                        "$baseUpdatedUrl&offset=$offsetSec"
                                    } else {
                                        baseUpdatedUrl
                                    }
                                    transcodeSeekOffsetMs = if (effectiveUpdatedUrl.contains("/music/:/transcode/") && offsetSec > 0L) {
                                        offsetSec * 1000L
                                    } else {
                                        0L
                                    }
                                    loadAndStart(effectiveUpdatedUrl, isFallback = true, startPositionMs = curPosMs)
                                    return@runOnPlayerMainThread
                                }
                            }
                        } else {
                            Log.i(
                                "MusicPlayerManager",
                                "Network switched (${oldState.type} -> ${newState.type}) with healthy buffer (${bufferedMs}ms); letting current track finish cleanly before stepping to $targetTier"
                            )
                        }
                    }

                    val isNearStarvation = bufferedMs < 3500L || player.playbackState == Player.STATE_BUFFERING
                    if (isNearStarvation) {
                        Log.w(
                            "MusicPlayerManager",
                            "Playback buffer near starvation ($bufferedMs ms) during network switch. Pre-emptively re-seeking to avoid stall on severed socket..."
                        )
                        val currentPos = player.currentPosition.coerceAtLeast(0L)
                        player.seekTo(currentPos)
                    } else {
                        Log.i(
                            "MusicPlayerManager",
                            "Playback protected by $bufferedMs ms buffer during network switch. Next segments will buffer via ${newState.type}."
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w("MusicPlayerManager", "Error inspecting ExoPlayer buffer on network switch", e)
            }
        }

        // 5. If switching onto Cellular and active server is still a local LAN address,
        // proactively trigger plex.tv remote route discovery so Remote WAN / Relay routes are fetched.
        if (newState.type == NetworkType.CELLULAR && isLocalLanAddress(activeServerUrl)) {
            requestServerRouteDiscoveryIfNeeded("network_switch_to_cellular")
        }
    }

    fun release() {
        isTransitioningMediaItem = false
        stopProgressTracker()
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
        prefetchPlanJob?.cancel()
        prefetchPlanJob = null
        fallbackRecoveryJob?.cancel()
        fallbackRecoveryJob = null
        pendingResumeOnNetworkRestore = false
        playTrackPrepareJob?.cancel()
        playTrackPrepareJob = null
        queueBufferStatesJob?.cancel()
        queueBufferStatesJob = null
        streamLoadJob?.cancel()
        seamlessAbrCoordinator.cancel()
        audioCacheManager.stopPlexTranscodeSessionAsync(currentAttemptUrl)
        audioCacheManager.cancelLiveStreamsForOtherTracks("")
        onTrackStarted = null
        onTrackSkipped = null
        onTrackCompleted = null
        onRemoteToggleFavorite = null
        onPlaybackModesChanged = null
        onStreamUrlResolved = null
        onActiveServerHealed = null
        onRequestServerRouteDiscovery = null
        networkMonitor.onNetworkSwitched = null
        networkMonitor.onAdaptiveBitrateChanged = null
        networkMonitor.onStabilitySnapshotUpdated = null
        audioCacheManager.onCandidateRouteRecovered = null
        audioCacheManager.onResolveFreshStreamUrl = null
        audioCacheManager.onTransferBandwidthSample = null
        audioCacheManager.onSlowStreamDetected = null
        audioCacheManager.shouldYieldBackgroundPrefetch = null
        audioCacheManager.onCacheStateChanged = null
        networkMonitor.release()
        audioCacheManager.release()
        atmosphereEngine.release()
        abandonMediaAudioFocus()
        usbDacRouter.release()
        mediaSessionController.release()
        val oldPlayer = exoPlayer
        exoPlayer = null
        val releasePlayerBlock = {
            try {
                oldPlayer?.stop()
                oldPlayer?.release()
            } catch (_: Exception) {}
            if (oldPlayer != null) {
                com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
                    oldPlayer,
                    "MusicPlayerManager ExoPlayer released"
                )
            }
        }
        val mainLooper = try { Looper.getMainLooper() } catch (_: Exception) { null }
        if (mainLooper == null || Looper.myLooper() == mainLooper) {
            releasePlayerBlock()
        } else {
            android.os.Handler(mainLooper).post(releasePlayerBlock)
        }
        playerScope.coroutineContext[Job]?.cancel()
        com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
            this,
            "MusicPlayerManager released"
        )
    }
}
