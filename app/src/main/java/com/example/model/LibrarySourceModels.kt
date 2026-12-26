package com.example.model

import androidx.compose.runtime.Immutable

/**
 * Reserved identifiers and prefixes isolating on-device SAF music libraries from remote
 * server providers (Plex, future Jellyfin) inside the unified Room catalog.
 */
object LibrarySourceConstants {
    const val LOCAL_DEVICE_SOURCE_ID = "local_device"
    const val LOCAL_TRACK_KEY_PREFIX = "local_trk_"
    const val LOCAL_ALBUM_KEY_PREFIX = "local_alb_"
    const val LOCAL_ARTIST_KEY_PREFIX = "local_art_"
    const val JELLYFIN_SOURCE_PREFIX = "jellyfin_"
    const val JELLYFIN_TRACK_KEY_PREFIX = "jf_trk_"
    const val JELLYFIN_ALBUM_KEY_PREFIX = "jf_alb_"
    const val JELLYFIN_ARTIST_KEY_PREFIX = "jf_art_"
    const val JELLYFIN_PLAYLIST_KEY_PREFIX = "jf_pl_"

    fun stripJellyfinPrefix(key: String): String = when {
        key.startsWith(JELLYFIN_TRACK_KEY_PREFIX) -> key.removePrefix(JELLYFIN_TRACK_KEY_PREFIX)
        key.startsWith(JELLYFIN_ALBUM_KEY_PREFIX) -> key.removePrefix(JELLYFIN_ALBUM_KEY_PREFIX)
        key.startsWith(JELLYFIN_ARTIST_KEY_PREFIX) -> key.removePrefix(JELLYFIN_ARTIST_KEY_PREFIX)
        key.startsWith(JELLYFIN_PLAYLIST_KEY_PREFIX) -> key.removePrefix(JELLYFIN_PLAYLIST_KEY_PREFIX)
        else -> key
    }
}

/**
 * Authoritative provenance of a [Track], [Album], or [Artist].
 *
 * Strictly enforces source-isolated execution:
 * - [LOCAL_DEVICE]: Built-in app playback (`content://`), local tag/art cache, local ratings,
 *   and on-device acoustic Sonic Engine.
 * - [PLEX]: Plex server streaming/transcode, offline Room index, Plex rating/playlist sync,
 *   and native Plex Sonic Analysis (falling back to local sonic index when unavailable).
 * - [JELLYFIN]: Jellyfin REST API streaming, offline Room index, Jellyfin favorite sync,
 *   and local acoustic Sonic fallback.
 */
enum class TrackSourceType(
    val id: String,
    val badgeLabel: String,
    val displayName: String
) {
    LOCAL_DEVICE("local_device", "DEVICE", "On Device"),
    PLEX("plex", "PLEX", "Plex"),
    JELLYFIN("jellyfin", "JELLYFIN", "Jellyfin");

    val isRemoteProvider: Boolean
        get() = this != LOCAL_DEVICE

    companion object {
        fun fromSourceId(sourceId: String, streamUrl: String = "", ratingKey: String = ""): TrackSourceType {
            val cleanId = sourceId.trim()
            if (cleanId == LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID) return LOCAL_DEVICE
            if (ratingKey.startsWith(LibrarySourceConstants.LOCAL_TRACK_KEY_PREFIX) ||
                ratingKey.startsWith(LibrarySourceConstants.LOCAL_ALBUM_KEY_PREFIX) ||
                ratingKey.startsWith(LibrarySourceConstants.LOCAL_ARTIST_KEY_PREFIX)
            ) {
                return LOCAL_DEVICE
            }
            if (streamUrl.startsWith("content://", ignoreCase = true) ||
                streamUrl.startsWith("file://", ignoreCase = true)
            ) {
                return LOCAL_DEVICE
            }
            if (cleanId.startsWith(LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX, ignoreCase = true) ||
                ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_TRACK_KEY_PREFIX) ||
                ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_ALBUM_KEY_PREFIX) ||
                ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_ARTIST_KEY_PREFIX) ||
                ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_PLAYLIST_KEY_PREFIX)
            ) {
                return JELLYFIN
            }
            return PLEX
        }
    }
}

/**
 * User-selected view filter for blended library browsing across Songs, Albums, Artists, and Search.
 */
enum class LibrarySourceFilter(val id: String, val label: String) {
    ALL("all", "ALL"),
    DEVICE("device", "DEVICE"),
    SERVER("server", "SERVER");

    fun matches(sourceType: TrackSourceType): Boolean = when (this) {
        ALL -> true
        DEVICE -> sourceType == TrackSourceType.LOCAL_DEVICE
        SERVER -> sourceType != TrackSourceType.LOCAL_DEVICE
    }

    companion object {
        fun fromId(id: String?): LibrarySourceFilter =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: ALL
    }
}

/**
 * Active sonic intelligence mode powering Guest DJs, DJ Shuffle, and Sonic Adventure.
 */
enum class SonicEngineMode(val label: String) {
    UNAVAILABLE("Unavailable"),
    PLEX_NATIVE("Plex Sonic Analysis"),
    ON_DEVICE("On-Device Sonic Engine"),
    HYBRID_PLEX_AND_DEVICE("Hybrid (Plex + On-Device Sonic)"),
    LOCAL_FALLBACK("Local Sonic Fallback")
}

/**
 * User-registered Android SAF (`ACTION_OPEN_DOCUMENT_TREE`) local music folder.
 */
@Immutable
data class LocalMusicFolder(
    val treeUri: String,
    val displayName: String,
    val trackCount: Int = 0,
    val lastScannedAtMs: Long = 0L,
    val isEnabled: Boolean = true
)

/**
 * Real-time status of local SAF folder scanning and background on-device acoustic analysis.
 */
@Immutable
data class LocalSonicIndexStatus(
    val totalLocalTracks: Int = 0,
    val analyzedLocalTracks: Int = 0,
    val totalCachedServerProfiles: Int = 0,
    val isScanningFolders: Boolean = false,
    val isAnalyzingSonic: Boolean = false,
    val isPaused: Boolean = false,
    val currentTrackLabel: String = "",
    val scanStatusMessage: String = "",
    val lastScanCompletedAtMs: Long = 0L,
    val activeEngineMode: SonicEngineMode = SonicEngineMode.UNAVAILABLE
) {
    val analysisProgress: Float
        get() = if (totalLocalTracks <= 0) 0f
        else (analyzedLocalTracks.toFloat() / totalLocalTracks.toFloat()).coerceIn(0f, 1f)

    val pendingLocalTracks: Int
        get() = (totalLocalTracks - analyzedLocalTracks).coerceAtLeast(0)
}

/**
 * Compact 28-dimensional on-device acoustic fingerprint for a single audio track.
 *
 * Powers cosine + harmonic chroma + BPM similarity search, Dijkstra Sonic Adventure paths,
 * and automatic ReplayGain loudness normalization completely offline.
 */
@Immutable
data class TrackSonicFeatures(
    val sourceId: String,
    val ratingKey: String,
    val bpm: Float,
    val bpmConfidence: Float,
    val loudnessLufs: Float,
    val replayGainDb: Float,
    val truePeakLinear: Float,
    val dynamicRangeDb: Float,
    val energy: Float,
    val spectralCentroidNorm: Float,
    val spectralRolloffNorm: Float,
    val spectralFlatness: Float,
    val zeroCrossingRate: Float,
    val chroma12: List<Float>,
    val melTimbre8: List<Float>,
    val origin: String = ORIGIN_LOCAL_DSP,
    val analyzerVersion: Int = CURRENT_ANALYZER_VERSION,
    val analyzedAtMs: Long = 0L
) {
    companion object {
        const val CURRENT_ANALYZER_VERSION = 1
        const val ORIGIN_LOCAL_DSP = "LOCAL_DSP"
        const val ORIGIN_CACHED_STREAM_DSP = "CACHED_STREAM_DSP"
        const val ORIGIN_PROVIDER_NATIVE = "PROVIDER_NATIVE"
    }
}
