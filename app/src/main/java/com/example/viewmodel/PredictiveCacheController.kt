package com.example.viewmodel

import android.util.Log
import com.example.data.player.MusicPlayerManager
import com.example.data.player.PredictiveRadioCacheEngine
import com.example.data.player.PredictiveWarmItem
import com.example.data.remote.LrcParser
import com.example.data.remote.OnlineLyricsClient
import com.example.data.remote.ResolvedLyrics
import com.example.data.repository.OfflineMetadataCacheRepository
import com.example.model.PlaybackSettings
import com.example.model.PredictiveCacheUiState
import com.example.model.QueueRunwayItem
import com.example.model.QuickMix
import com.example.model.SmartPlaylistBundle
import com.example.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates ZuneAmp's Predictive Radio & Queue Cache Engine ("Zero-Wait Quickplay").
 *
 * Keeps Home Radio Stations, "Made for Now" Smart Playlists, Resume Flow, and the active
 * Queue Runway pre-warmed (audio + synced lyrics) off the main thread while exposing
 * lightweight, instant-ready telemetry to the UI.
 */
class PredictiveCacheController(
    private val scope: CoroutineScope,
    private val playerManager: MusicPlayerManager,
    private val onlineLyricsClient: OnlineLyricsClient,
    private val offlineMetadataRepository: OfflineMetadataCacheRepository,
    private val playbackSettingsFlow: StateFlow<PlaybackSettings>,
    private val quickMixesFlow: StateFlow<List<QuickMix>>,
    private val smartPlaylistsFlow: StateFlow<List<SmartPlaylistBundle>>,
    private val recentlyPlayedFlow: StateFlow<List<Track>>,
    private val isNetworkAvailableFlow: StateFlow<Boolean>,
    private val onLyricsResolved: (ratingKey: String, lyricsText: String) -> Unit
) {
    private val _state = MutableStateFlow(PredictiveCacheUiState())
    val state: StateFlow<PredictiveCacheUiState> = _state.asStateFlow()

    private val _queueRunway = MutableStateFlow<List<QueueRunwayItem>>(emptyList())
    val queueRunway: StateFlow<List<QueueRunwayItem>> = _queueRunway.asStateFlow()

    private var warmingJob: Job? = null
    private var autoWarmDebounceJob: Job? = null
    private var queueLyricsJob: Job? = null
    private var lastAutoWarmFingerprint: String = ""

    init {
        // Reactively refresh Queue Runway & per-mix readiness whenever playback queue, buffer dots,
        // mixes, or settings change — strictly on Dispatchers.IO.
        scope.launch(Dispatchers.IO) {
            combine(
                playerManager.playbackState
                    .map { Triple(it.queueIndex, it.queue, it.queueBufferStates) }
                    .distinctUntilChanged(),
                playerManager.audioCacheVersion,
                quickMixesFlow,
                smartPlaylistsFlow,
                playbackSettingsFlow
                    .map { Triple(it.predictiveRadioCacheEnabled, it.predictiveCacheWifiOnly, it.predictiveQueueLookaheadTracks) }
                    .distinctUntilChanged()
            ) { _, _, _, _, _ -> Unit }
                .collectLatest {
                    delay(120L)
                    refreshReadinessSnapshot()
                }
        }

        // Schedule gentle automatic predictive warming once Home mixes or network become available.
        scope.launch(Dispatchers.IO) {
            combine(
                quickMixesFlow.map { it.take(5).map { m -> m.id to m.tracks.firstOrNull()?.ratingKey.orEmpty() } }.distinctUntilChanged(),
                smartPlaylistsFlow.map { it.take(3).map { b -> b.id to b.tracks.firstOrNull()?.ratingKey.orEmpty() } }.distinctUntilChanged(),
                isNetworkAvailableFlow,
                playbackSettingsFlow.map { it.predictiveRadioCacheEnabled to it.predictiveCacheWifiOnly }.distinctUntilChanged()
            ) { mixesSig, smartSig, netUp, policy ->
                val fp = "$mixesSig|$smartSig|$netUp|${policy.first}|${policy.second}"
                Triple(fp, netUp, policy)
            }.distinctUntilChanged()
                .collectLatest { (fp, netUp, policy) ->
                    val (enabled, _) = policy
                    if (!enabled || !netUp) {
                        refreshReadinessSnapshot()
                        return@collectLatest
                    }
                    if (fp == lastAutoWarmFingerprint) return@collectLatest
                    if (quickMixesFlow.value.isEmpty() && smartPlaylistsFlow.value.isEmpty()) return@collectLatest
                    autoWarmDebounceJob?.cancel()
                    autoWarmDebounceJob = scope.launch(Dispatchers.IO) {
                        delay(2_600L)
                        if (warmingJob?.isActive == true) return@launch
                        lastAutoWarmFingerprint = fp
                        runAutoWarmPass(forceOnCellular = false)
                    }
                }
        }
    }

    fun onSettingsUpdated(oldSettings: PlaybackSettings, newSettings: PlaybackSettings) {
        val lookaheadChanged = oldSettings.predictiveQueueLookaheadTracks != newSettings.predictiveQueueLookaheadTracks
        val radioPolicyChanged =
            oldSettings.predictiveRadioCacheEnabled != newSettings.predictiveRadioCacheEnabled ||
                oldSettings.predictiveCacheWifiOnly != newSettings.predictiveCacheWifiOnly

        if (lookaheadChanged) {
            playerManager.prefetchNextTrackInQueue(maxLookahead = newSettings.predictiveQueueLookaheadTracks)
        }
        if (radioPolicyChanged) {
            if (!newSettings.predictiveRadioCacheEnabled) {
                cancelWarming()
            } else {
                lastAutoWarmFingerprint = ""
                scope.launch(Dispatchers.IO) {
                    runAutoWarmPass(forceOnCellular = false)
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            refreshReadinessSnapshot()
        }
    }

    fun warmMixNow(mixId: String, mixTitle: String, tracks: List<Track>, maxTracks: Int = PredictiveRadioCacheEngine.DEFAULT_ON_DEMAND_MIX_BUDGET) {
        if (tracks.isEmpty()) return
        warmingJob?.cancel()
        warmingJob = scope.launch(Dispatchers.IO) {
            val readyKeys = collectReadyKeysForTracks(tracks.take(maxTracks))
            val plan = PredictiveRadioCacheEngine.buildOnDemandMixPlan(
                mixId = mixId,
                mixTitle = mixTitle,
                tracks = tracks,
                alreadyReadyKeys = readyKeys,
                maxTracks = maxTracks
            )
            if (plan.isEmpty()) {
                _state.update {
                    it.copy(
                        isWarming = false,
                        activeMixId = null,
                        activeMixTitle = "",
                        activeTrackTitle = "",
                        statusLine = "$mixTitle is already instant-ready"
                    )
                }
                refreshReadinessSnapshot()
                return@launch
            }
            executeWarmItems(plan, prefetchLyrics = playbackSettingsFlow.value.predictiveLyricsPrefetchEnabled)
        }
    }

    fun warmAllTopMixesNow(forceOnCellular: Boolean = true) {
        warmingJob?.cancel()
        warmingJob = scope.launch(Dispatchers.IO) {
            runAutoWarmPass(forceOnCellular = forceOnCellular)
        }
    }

    fun cancelWarming() {
        autoWarmDebounceJob?.cancel()
        warmingJob?.cancel()
        warmingJob = null
        _state.update {
            it.copy(
                isWarming = false,
                activeMixId = null,
                activeMixTitle = "",
                activeTrackTitle = "",
                statusLine = "Predictive warming paused"
            )
        }
        scope.launch(Dispatchers.IO) {
            refreshReadinessSnapshot()
        }
    }

    /**
     * Proactively prefetches synced lyrics for the active queue's next [maxTracks] songs
     * so track transitions and the Queue Runway sheet have 0ms lyrics ready.
     */
    fun prefetchQueueLyricsNow(maxTracks: Int = playbackSettingsFlow.value.predictiveQueueLookaheadTracks.coerceIn(3, 10)) {
        if (!isNetworkAvailableFlow.value) return
        val pb = playerManager.playbackState.value
        val queue = pb.queue
        if (queue.isEmpty()) return

        val startIdx = pb.queueIndex.coerceAtLeast(0)
        val targets = queue.drop(startIdx).take(maxTracks.coerceIn(1, 12))
        if (targets.isEmpty()) return

        queueLyricsJob?.cancel()
        queueLyricsJob = scope.launch(Dispatchers.IO) {
            _state.update { it.copy(isPrefetchingQueueLyrics = true) }
            try {
                for (track in targets) {
                    if (!isActive) break
                    prefetchLyricsForSingleTrack(track)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("PredictiveCache", "Queue lyrics prefetch error", t)
            } finally {
                _state.update { it.copy(isPrefetchingQueueLyrics = false) }
                refreshReadinessSnapshot()
            }
        }
    }

    private suspend fun runAutoWarmPass(forceOnCellular: Boolean) {
        val settings = playbackSettingsFlow.value
        if (!settings.predictiveRadioCacheEnabled && !forceOnCellular) {
            refreshReadinessSnapshot()
            return
        }
        if (!isNetworkAvailableFlow.value) {
            refreshReadinessSnapshot()
            return
        }

        val mixes = quickMixesFlow.value
        val smart = smartPlaylistsFlow.value
        val recent = recentlyPlayedFlow.value
        val allCandidates = buildList {
            mixes.take(5).forEach { addAll(it.tracks.take(4)) }
            smart.take(3).forEach { addAll(it.tracks.take(3)) }
            addAll(recent.take(4))
        }
        val readyKeys = collectReadyKeysForTracks(allCandidates)
        val plan = PredictiveRadioCacheEngine.buildAutoWarmPlan(
            radioMixes = mixes,
            smartPlaylists = smart,
            resumeFlowTracks = recent,
            alreadyReadyKeys = readyKeys,
            isOnWifi = playerManager.isOnWifiOrUnmetered(),
            wifiOnly = settings.predictiveCacheWifiOnly,
            forceOnCellular = forceOnCellular
        )

        if (plan.wifiBlockedOnCellular) {
            _state.update {
                it.copy(
                    enabled = settings.predictiveRadioCacheEnabled,
                    wifiOnly = settings.predictiveCacheWifiOnly,
                    isWarming = false,
                    wifiBlockedOnCellular = true,
                    statusLine = "Waiting for Wi-Fi to warm Home stations"
                )
            }
            refreshReadinessSnapshot()
            return
        }

        if (plan.items.isEmpty()) {
            _state.update {
                it.copy(
                    enabled = settings.predictiveRadioCacheEnabled,
                    wifiOnly = settings.predictiveCacheWifiOnly,
                    isWarming = false,
                    wifiBlockedOnCellular = false,
                    statusLine = "Top stations are instant-ready"
                )
            }
            refreshReadinessSnapshot()
            return
        }

        executeWarmItems(plan.items, prefetchLyrics = settings.predictiveLyricsPrefetchEnabled)
    }

    private suspend fun executeWarmItems(items: List<PredictiveWarmItem>, prefetchLyrics: Boolean) {
        val settings = playbackSettingsFlow.value
        var warmedCount = 0
        _state.update {
            it.copy(
                enabled = settings.predictiveRadioCacheEnabled,
                wifiOnly = settings.predictiveCacheWifiOnly,
                isWarming = true,
                wifiBlockedOnCellular = false,
                warmedTracksThisPass = 0,
                targetTracksThisPass = items.size,
                activeMixId = items.firstOrNull()?.mixId,
                activeMixTitle = items.firstOrNull()?.mixTitle.orEmpty(),
                activeTrackTitle = items.firstOrNull()?.track?.title.orEmpty(),
                statusLine = "Warming ${items.firstOrNull()?.mixTitle.orEmpty()}"
            )
        }
        refreshReadinessSnapshot(activeWarmingMixId = items.firstOrNull()?.mixId)

        try {
            for (item in items) {
                if (!scope.isActive) break
                if (!isNetworkAvailableFlow.value) break

                _state.update {
                    it.copy(
                        activeMixId = item.mixId,
                        activeMixTitle = item.mixTitle,
                        activeTrackTitle = item.track.title,
                        statusLine = "Warming ${item.mixTitle} • ${item.track.title}"
                    )
                }

                val triggered = playerManager.triggerPredictiveTrackWarm(
                    track = item.track,
                    isLeadTrack = item.isLeadTrack
                )
                if (triggered) {
                    warmedCount++
                }
                if (prefetchLyrics && item.isLeadTrack) {
                    prefetchLyricsForSingleTrack(item.track)
                }

                _state.update {
                    it.copy(
                        warmedTracksThisPass = warmedCount,
                        lastWarmedAtMs = System.currentTimeMillis()
                    )
                }
                refreshReadinessSnapshot(activeWarmingMixId = item.mixId)
                delay(650L)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w("PredictiveCache", "Predictive warm pass interrupted", t)
        } finally {
            _state.update {
                it.copy(
                    isWarming = false,
                    activeMixId = null,
                    activeMixTitle = "",
                    activeTrackTitle = "",
                    statusLine = if (warmedCount > 0) "Warmed $warmedCount tracks for 0ms start" else it.statusLine
                )
            }
            refreshReadinessSnapshot(activeWarmingMixId = null)
        }
    }

    private suspend fun prefetchLyricsForSingleTrack(track: Track) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return
        val mem = onlineLyricsClient.getCachedInMemory(track.artist, track.title)
        if (mem != null && mem.text.isNotBlank()) return

        val existingDb = track.lyrics.takeIf { it.isNotBlank() }
            ?: offlineMetadataRepository.getCachedLyrics(key)
        if (!existingDb.isNullOrBlank()) {
            val isSynced = LrcParser.containsLrcTimestamps(existingDb)
            onlineLyricsClient.putInMemoryCache(
                track.artist,
                track.title,
                ResolvedLyrics(
                    text = existingDb,
                    syncedLrc = if (isSynced) existingDb else "",
                    source = if (isSynced) "Local Cache (Synced)" else "Local Cache"
                )
            )
            return
        }

        val resolved = runCatching {
            onlineLyricsClient.fetchOnlineLyrics(
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs
            )
        }.getOrNull() ?: return

        if (resolved.text.isNotBlank()) {
            offlineMetadataRepository.saveTrackLyrics(
                ratingKey = key,
                lyrics = resolved.text,
                title = track.title,
                artist = track.artist
            )
            onLyricsResolved(key, resolved.text)
        }
    }

    private fun hasCachedLyricsFast(track: Track): Boolean {
        if (track.lyrics.isNotBlank()) return true
        val mem = onlineLyricsClient.getCachedInMemory(track.artist, track.title)
        return mem != null && mem.text.isNotBlank()
    }

    private fun collectReadyKeysForTracks(tracks: List<Track>): Set<String> {
        val ready = HashSet<String>()
        for (trk in tracks) {
            val key = trk.ratingKey.ifBlank { trk.id }
            if (key.isBlank()) continue
            if (playerManager.isTrackPlayableOffline(trk)) {
                ready.add(key)
            }
        }
        return ready
    }

    fun refreshReadinessSnapshot(activeWarmingMixId: String? = _state.value.activeMixId) {
        val settings = playbackSettingsFlow.value
        val mixes = quickMixesFlow.value
        val smart = smartPlaylistsFlow.value
        val pb = playerManager.playbackState.value

        // 1. Compute Queue Runway (current + upcoming configured lookahead window, max 12 visible)
        val lookaheadTarget = settings.predictiveQueueLookaheadTracks.coerceIn(3, 10)
        val runway = mutableListOf<QueueRunwayItem>()
        var queueReadyUpcoming = 0
        var queueUpcomingTotal = 0
        var queueLyricsReady = 0

        if (pb.queue.isNotEmpty()) {
            val startIdx = pb.queueIndex.coerceIn(0, pb.queue.lastIndex)
            val endIdx = minOf(pb.queue.lastIndex, startIdx + lookaheadTarget)
            for (idx in startIdx..endIdx) {
                val track = pb.queue[idx]
                val key = track.ratingKey.ifBlank { track.id }
                val bufferState = pb.queueBufferStates[key] ?: playerManager.getTrackBufferState(track)
                val hasLyrics = hasCachedLyricsFast(track)
                val item = QueueRunwayItem(
                    queueIndex = idx,
                    track = track,
                    bufferState = bufferState,
                    hasLyrics = hasLyrics,
                    isCurrent = idx == startIdx
                )
                runway.add(item)
                if (hasLyrics) queueLyricsReady++
                if (idx > startIdx) {
                    queueUpcomingTotal++
                    if (item.isInstantReady) queueReadyUpcoming++
                }
            }
        }
        _queueRunway.value = runway

        // 2. Compute per-mix readiness across Home Radio Stations & Smart Playlists
        val tracksToCheck = buildList {
            mixes.forEach { addAll(it.tracks.take(PredictiveRadioCacheEngine.DEFAULT_ON_DEMAND_MIX_BUDGET)) }
            smart.forEach { addAll(it.tracks.take(PredictiveRadioCacheEngine.DEFAULT_ON_DEMAND_MIX_BUDGET)) }
        }
        val readyKeys = collectReadyKeysForTracks(tracksToCheck)
        val lyricsKeys = HashSet<String>()
        for (trk in tracksToCheck) {
            val key = trk.ratingKey.ifBlank { trk.id }
            if (key.isNotBlank() && hasCachedLyricsFast(trk)) {
                lyricsKeys.add(key)
            }
        }
        val readinessMap = PredictiveRadioCacheEngine.computeAllMixReadiness(
            radioMixes = mixes,
            smartPlaylists = smart,
            readyKeys = readyKeys,
            lyricsReadyKeys = lyricsKeys,
            activeWarmingMixId = activeWarmingMixId
        )

        val wifiBlocked = settings.predictiveRadioCacheEnabled &&
            settings.predictiveCacheWifiOnly &&
            isNetworkAvailableFlow.value &&
            !playerManager.isOnWifiOrUnmetered()

        _state.update { prev ->
            prev.copy(
                enabled = settings.predictiveRadioCacheEnabled,
                wifiOnly = settings.predictiveCacheWifiOnly,
                readinessByMixId = readinessMap,
                queueReadyCount = queueReadyUpcoming,
                queueLookaheadCount = queueUpcomingTotal,
                queueLyricsReadyCount = queueLyricsReady,
                wifiBlockedOnCellular = wifiBlocked
            )
        }
    }
}
