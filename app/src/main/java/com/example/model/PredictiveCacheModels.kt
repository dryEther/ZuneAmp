package com.example.model

import androidx.compose.runtime.Immutable

/**
 * Snapshot of instant-start readiness for a single Radio Station, Smart Playlist,
 * or Resume Flow bundle across Plex, Jellyfin, and Local Device sources.
 */
@Immutable
data class MixCacheReadiness(
    val mixId: String,
    val mixTitle: String,
    val readyCount: Int = 0,
    val totalCount: Int = 0,
    val leadTrackReady: Boolean = false,
    val isWarming: Boolean = false,
    val allLocal: Boolean = false,
    val lyricsReadyCount: Int = 0
) {
    val readinessFraction: Float
        get() = if (totalCount <= 0) 0f else (readyCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
}

/**
 * Per-track buffer and synced-lyrics readiness for the active playback queue runway.
 */
@Immutable
data class QueueRunwayItem(
    val queueIndex: Int,
    val track: Track,
    val bufferState: TrackBufferVisualState = TrackBufferVisualState.NONE,
    val hasLyrics: Boolean = false,
    val isCurrent: Boolean = false
) {
    val isInstantReady: Boolean
        get() = track.isLocalDevice ||
            bufferState == TrackBufferVisualState.ORIGINAL_OR_OFFLINE ||
            bufferState == TrackBufferVisualState.HIGH_READY ||
            bufferState == TrackBufferVisualState.SURVIVAL_READY
}

/**
 * Live telemetry for the Predictive Radio & Queue Cache Engine surfaced on the Home hub
 * and inside the Power-User Predictive Cache & Queue Runway Sheet.
 */
@Immutable
data class PredictiveCacheUiState(
    val enabled: Boolean = true,
    val wifiOnly: Boolean = true,
    val isWarming: Boolean = false,
    val isPrefetchingQueueLyrics: Boolean = false,
    val activeMixId: String? = null,
    val activeMixTitle: String = "",
    val activeTrackTitle: String = "",
    val warmedTracksThisPass: Int = 0,
    val targetTracksThisPass: Int = 0,
    val readinessByMixId: Map<String, MixCacheReadiness> = emptyMap(),
    val queueReadyCount: Int = 0,
    val queueLookaheadCount: Int = 0,
    val queueLyricsReadyCount: Int = 0,
    val wifiBlockedOnCellular: Boolean = false,
    val statusLine: String = "",
    val lastWarmedAtMs: Long = 0L
) {
    val instantReadyStationCount: Int
        get() = readinessByMixId.values.count { it.leadTrackReady || it.allLocal }
}
