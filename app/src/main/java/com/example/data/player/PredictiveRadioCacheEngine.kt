package com.example.data.player

import com.example.model.MixCacheReadiness
import com.example.model.QuickMix
import com.example.model.SmartPlaylistBundle
import com.example.model.Track

/**
 * A single prioritized track scheduled for predictive background warming.
 */
data class PredictiveWarmItem(
    val mixId: String,
    val mixTitle: String,
    val track: Track,
    val isLeadTrack: Boolean,
    val priority: Int
)

/**
 * Planned predictive cache batch for Home Radio Stations, Smart Playlists, and Resume Flow.
 */
data class PredictiveWarmPlan(
    val items: List<PredictiveWarmItem>,
    val wifiBlockedOnCellular: Boolean = false
)

/**
 * Pure, deterministic planner and readiness calculator for ZuneAmp's Predictive Radio & Queue
 * Cache Engine ("Zero-Wait Quickplay").
 *
 * Strategy:
 * 1. Always counts Local Device tracks and already-cached/downloaded tracks as 100% Instant-Ready
 *    without issuing any network requests.
 * 2. Interleaves lead tracks (depth 0, then depth 1, then depth 2) across top Radio Stations,
 *    Smart Playlists, and Resume Flow so every primary Home tile starts in 0ms before deeper
 *    tracks are warmed.
 * 3. Supports on-demand station warming (`buildOnDemandMixPlan`) to pre-cache up to 10 songs +
 *    lyrics of any chosen Radio Station or Smart Playlist before going offline.
 * 4. Strictly honors `wifiOnly` when on metered cellular unless the user explicitly taps
 *    an on-demand warm action.
 */
object PredictiveRadioCacheEngine {

    const val DEFAULT_AUTO_WARM_BUDGET = 14
    const val DEFAULT_ON_DEMAND_MIX_BUDGET = 10
    const val RESUME_FLOW_MIX_ID = "home_resume_flow"

    private fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }.trim()

    /**
     * Builds a breadth-first predictive warming plan across Home Radio Stations,
     * Smart Playlists, and Resume Flow.
     */
    fun buildAutoWarmPlan(
        radioMixes: List<QuickMix>,
        smartPlaylists: List<SmartPlaylistBundle>,
        resumeFlowTracks: List<Track>,
        alreadyReadyKeys: Set<String>,
        isOnWifi: Boolean,
        wifiOnly: Boolean,
        forceOnCellular: Boolean = false,
        maxItems: Int = DEFAULT_AUTO_WARM_BUDGET
    ): PredictiveWarmPlan {
        if (!forceOnCellular && wifiOnly && !isOnWifi) {
            return PredictiveWarmPlan(items = emptyList(), wifiBlockedOnCellular = true)
        }
        if (maxItems <= 0) {
            return PredictiveWarmPlan(items = emptyList(), wifiBlockedOnCellular = false)
        }

        // Assemble prioritized source pools (top 5 Radio Stations, top 3 Smart Playlists, Resume Flow)
        val pools = mutableListOf<Triple<String, String, List<Track>>>()
        radioMixes.take(5).forEach { mix ->
            if (mix.tracks.isNotEmpty()) {
                pools.add(Triple(mix.id, mix.title, mix.tracks))
            }
        }
        smartPlaylists.take(3).forEach { bundle ->
            if (bundle.tracks.isNotEmpty()) {
                pools.add(Triple(bundle.id, bundle.title, bundle.tracks))
            }
        }
        if (resumeFlowTracks.isNotEmpty()) {
            pools.add(Triple(RESUME_FLOW_MIX_ID, "Resume Flow", resumeFlowTracks.take(4)))
        }

        if (pools.isEmpty()) {
            return PredictiveWarmPlan(items = emptyList(), wifiBlockedOnCellular = false)
        }

        val planned = ArrayList<PredictiveWarmItem>(maxItems)
        val seenKeys = HashSet<String>(alreadyReadyKeys)

        // Breadth-first by track depth (depth 0 = opener of EVERY station first, then depth 1, then depth 2)
        val maxDepth = 3
        for (depth in 0 until maxDepth) {
            if (planned.size >= maxItems) break
            for ((poolIdx, pool) in pools.withIndex()) {
                if (planned.size >= maxItems) break
                val (mixId, mixTitle, tracks) = pool
                val candidate = tracks.getOrNull(depth) ?: continue
                if (candidate.isLocalDevice) continue
                val key = trackKey(candidate)
                if (key.isBlank() || !seenKeys.add(key)) continue
                planned.add(
                    PredictiveWarmItem(
                        mixId = mixId,
                        mixTitle = mixTitle,
                        track = candidate,
                        isLeadTrack = depth == 0,
                        priority = depth * 100 + poolIdx
                    )
                )
            }
        }

        return PredictiveWarmPlan(items = planned, wifiBlockedOnCellular = false)
    }

    /**
     * Builds an on-demand warming plan for a specific Radio Station or Smart Playlist so the
     * user can pre-cache its upcoming tracks (up to [maxTracks]) in one tap.
     */
    fun buildOnDemandMixPlan(
        mixId: String,
        mixTitle: String,
        tracks: List<Track>,
        alreadyReadyKeys: Set<String>,
        maxTracks: Int = DEFAULT_ON_DEMAND_MIX_BUDGET
    ): List<PredictiveWarmItem> {
        if (tracks.isEmpty() || maxTracks <= 0) return emptyList()
        val seenKeys = HashSet<String>(alreadyReadyKeys)
        val result = ArrayList<PredictiveWarmItem>(minOf(tracks.size, maxTracks))
        for ((index, track) in tracks.withIndex()) {
            if (result.size >= maxTracks) break
            if (track.isLocalDevice) continue
            val key = trackKey(track)
            if (key.isBlank() || !seenKeys.add(key)) continue
            result.add(
                PredictiveWarmItem(
                    mixId = mixId,
                    mixTitle = mixTitle,
                    track = track,
                    isLeadTrack = index <= 1,
                    priority = index
                )
            )
        }
        return result
    }

    /**
     * Evaluates instant-start readiness for a single Radio Station or Smart Playlist.
     */
    fun computeMixReadiness(
        mixId: String,
        mixTitle: String,
        tracks: List<Track>,
        readyKeys: Set<String>,
        lyricsReadyKeys: Set<String> = emptySet(),
        activeWarmingMixId: String? = null
    ): MixCacheReadiness {
        if (tracks.isEmpty()) {
            return MixCacheReadiness(mixId = mixId, mixTitle = mixTitle)
        }
        val window = tracks.take(DEFAULT_ON_DEMAND_MIX_BUDGET)
        var readyCount = 0
        var localCount = 0
        var lyricsCount = 0
        var leadReady = false

        for ((idx, track) in window.withIndex()) {
            val key = trackKey(track)
            val isReady = track.isLocalDevice || (key.isNotBlank() && key in readyKeys)
            if (track.isLocalDevice) localCount++
            if (isReady) {
                readyCount++
                if (idx == 0) leadReady = true
            }
            if (track.lyrics.isNotBlank() || (key.isNotBlank() && key in lyricsReadyKeys)) {
                lyricsCount++
            }
        }

        return MixCacheReadiness(
            mixId = mixId,
            mixTitle = mixTitle,
            readyCount = readyCount,
            totalCount = window.size,
            leadTrackReady = leadReady,
            isWarming = activeWarmingMixId == mixId,
            allLocal = localCount == window.size,
            lyricsReadyCount = lyricsCount
        )
    }

    /**
     * Computes a full readiness map for all visible Home Radio Stations and Smart Playlists.
     */
    fun computeAllMixReadiness(
        radioMixes: List<QuickMix>,
        smartPlaylists: List<SmartPlaylistBundle>,
        readyKeys: Set<String>,
        lyricsReadyKeys: Set<String> = emptySet(),
        activeWarmingMixId: String? = null
    ): Map<String, MixCacheReadiness> {
        val map = LinkedHashMap<String, MixCacheReadiness>(radioMixes.size + smartPlaylists.size)
        for (mix in radioMixes) {
            map[mix.id] = computeMixReadiness(
                mixId = mix.id,
                mixTitle = mix.title,
                tracks = mix.tracks,
                readyKeys = readyKeys,
                lyricsReadyKeys = lyricsReadyKeys,
                activeWarmingMixId = activeWarmingMixId
            )
        }
        for (bundle in smartPlaylists) {
            map[bundle.id] = computeMixReadiness(
                mixId = bundle.id,
                mixTitle = bundle.title,
                tracks = bundle.tracks,
                readyKeys = readyKeys,
                lyricsReadyKeys = lyricsReadyKeys,
                activeWarmingMixId = activeWarmingMixId
            )
        }
        return map
    }
}
