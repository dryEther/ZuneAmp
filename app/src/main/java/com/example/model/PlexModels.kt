package com.example.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class Track(
    val id: String,
    val ratingKey: String = id,
    val parentRatingKey: String = "",
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val streamUrl: String,
    val thumbUrl: String = "",
    val artistThumbUrl: String = "",
    val year: Int = 0,
    val genre: String = "",
    val bitrate: String = "",
    val format: String = "Direct Play",
    val trackIndex: Int = 1,
    val isFavorite: Boolean = false,
    val lyrics: String = "",
    val addedAt: Long = 0L,
    val lastViewedAt: Long = 0L,
    val viewCount: Int = 0,
    val skipCount: Int = 0,
    val lastSkippedAt: Long = 0L,
    val smartShuffleReason: String = "",
    val fileSizeBytes: Long = 0L,
    val filePath: String = "",
    val languageCode: String = "",
    val gainDb: Float? = null,
    val albumGainDb: Float? = null,
    val loudnessLufs: Float? = null,
    val peakAmplitude: Float? = null,
    val userRating: Float = 0f,
    val sourceType: TrackSourceType = TrackSourceType.PLEX,
    val sourceId: String = ""
) {
    val isLocalDevice: Boolean
        get() = sourceType == TrackSourceType.LOCAL_DEVICE ||
            sourceId == LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID ||
            ratingKey.startsWith(LibrarySourceConstants.LOCAL_TRACK_KEY_PREFIX) ||
            streamUrl.startsWith("content://", ignoreCase = true)

    val isJellyfin: Boolean
        get() = sourceType == TrackSourceType.JELLYFIN ||
            sourceId.startsWith(LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX, ignoreCase = true) ||
            ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_TRACK_KEY_PREFIX)
}

@Immutable
data class Album(
    val id: String,
    val ratingKey: String = id,
    val title: String,
    val artist: String,
    val year: Int,
    val thumbUrl: String = "",
    val trackCount: Int = 0,
    val genre: String = "",
    val isPinned: Boolean = false,
    val isFavorite: Boolean = false,
    val addedAt: Long = 0L,
    val lastViewedAt: Long = 0L,
    val userRating: Float = 0f,
    val sourceType: TrackSourceType = TrackSourceType.PLEX,
    val sourceId: String = ""
) {
    val isLocalDevice: Boolean
        get() = sourceType == TrackSourceType.LOCAL_DEVICE ||
            sourceId == LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID ||
            ratingKey.startsWith(LibrarySourceConstants.LOCAL_ALBUM_KEY_PREFIX)

    val isJellyfin: Boolean
        get() = sourceType == TrackSourceType.JELLYFIN ||
            sourceId.startsWith(LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX, ignoreCase = true) ||
            ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_ALBUM_KEY_PREFIX)
}

@Immutable
data class Artist(
    val id: String,
    val ratingKey: String = id,
    val name: String,
    val thumbUrl: String = "",
    val bio: String = "",
    val albumCount: Int = 0,
    val trackCount: Int = 0,
    val isPinned: Boolean = false,
    val userRating: Float = 0f,
    val sourceType: TrackSourceType = TrackSourceType.PLEX,
    val sourceId: String = ""
) {
    val isLocalDevice: Boolean
        get() = sourceType == TrackSourceType.LOCAL_DEVICE ||
            sourceId == LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID ||
            ratingKey.startsWith(LibrarySourceConstants.LOCAL_ARTIST_KEY_PREFIX)

    val isJellyfin: Boolean
        get() = sourceType == TrackSourceType.JELLYFIN ||
            sourceId.startsWith(LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX, ignoreCase = true) ||
            ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_ARTIST_KEY_PREFIX)
}

@Immutable
data class Playlist(
    val id: String,
    val title: String,
    val description: String = "",
    val trackCount: Int = 0,
    val durationTotalMs: Long = 0L,
    val thumbUrl: String = "",
    val tracks: List<Track> = emptyList(),
    val isAiGenerated: Boolean = false,
    val isSystemPlaylist: Boolean = false,
    val aiPrompt: String = "",
    val aiProviderLabel: String = "",
    val updatedAtMs: Long = 0L,
    val plexRatingKey: String = "",
    val serverId: String = "",
    val isSmartPlexPlaylist: Boolean = false,
    val syncState: String = SYNC_STATE_LOCAL,
    val lastSyncedAtMs: Long = 0L,
    val syncErrorMessage: String = ""
) {
    companion object {
        const val SYNC_STATE_LOCAL = "LOCAL"
        const val SYNC_STATE_SYNCED = "SYNCED"
        const val SYNC_STATE_PENDING_UPLOAD = "PENDING_UPLOAD"
        const val SYNC_STATE_PENDING_UPDATE = "PENDING_UPDATE"
        const val SYNC_STATE_ERROR = "SYNC_ERROR"
    }
}

@Immutable
data class PlexAccount(
    val id: String,
    val name: String,
    val serverUrl: String,
    val token: String,
    val selectedSectionIds: Set<String> = emptySet(),
    val availableSections: List<Pair<String, String>> = emptyList(), // id to title
    val isActive: Boolean = false,
    val backgroundSyncEnabled: Boolean = true,
    val lastSyncedAt: Long = 0L,
    val totalIndexedTracks: Int = 0
)

@Immutable
data class PlexServerConfig(
    val serverId: String = "",
    val serverUrl: String = "",
    val token: String = "",
    val serverName: String = "",
    val selectedSectionIds: Set<String> = emptySet(),
    val selectedSectionNames: String = "",
    val isConnected: Boolean = false,
    val backgroundSyncEnabled: Boolean = true,
    val lastSyncedAt: Long = 0L,
    val hasMusicLibraries: Boolean = true
) {
    /**
     * True whenever a Plex server profile has been saved locally — even while offline or
     * while Android Keystore is waking up after background suspension — so the UI displays
     * the cached library instead of prompting the user to reconnect.
     */
    val hasSavedSession: Boolean
        get() = isConnected || serverId.isNotBlank() || serverUrl.isNotBlank()
}

@Immutable
data class QuickMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val colorPrimary: Long,
    val colorSecondary: Long,
    val tracks: List<Track>
)

enum class RepeatMode {
    OFF, ALL, ONE
}

enum class VisualizerMode(val label: String) {
    SPECTRUM("Spectrum"),
    VU_METERS("Stereo VU"),
    OSCILLOSCOPE("Waveform")
}

enum class PivotSection(
    val title: String,
    val subtitle: String,
    val duneTitle: String,
    val duneCode: String
) {
    MUSIC("music", "quickplay & mixes", "SIETCH HUB", "SEC-01 // SIETCH"),
    RECENTLY_ADDED("recently added", "latest albums", "SPICE DROPS", "SEC-02 // HARVEST"),
    ARTISTS("artists", "by name", "FEDAYKIN", "SEC-03 // HOUSES"),
    ALBUMS("albums", "by release", "ARCHIVES", "SEC-04 // VAULT"),
    SONGS("songs", "all tracks", "SIGNALS", "SEC-05 // ACOUSTIC"),
    PLAYLISTS("playlists", "collections", "WATER CACHES", "SEC-06 // RESERVES"),
    SETTINGS("settings", "plex & preferences", "DECK RIG", "SEC-07 // AVIONICS");

    fun displayTitle(skinMode: AppSkinMode): String {
        return when (skinMode) {
            AppSkinMode.ZUNE_CLASSIC -> title
            AppSkinMode.DUNE_ARRAKIS -> duneTitle
        }
    }

    companion object {
        val PLEX_SERVER: PivotSection get() = SETTINGS
    }
}

enum class AudioQualityTier(
    val bitrateKbps: Int,
    val badgeLabel: String,
    val shortLabel: String,
    val isSurvival: Boolean,
    val isOriginal: Boolean
) {
    SURVIVAL_64(64, "SURVIVAL 64K", "64K", isSurvival = true, isOriginal = false),
    LOW_96(96, "OPUS 96K", "96K", isSurvival = true, isOriginal = false),
    BALANCED_128(128, "OPUS 128K", "128K", isSurvival = false, isOriginal = false),
    HIGH_192(192, "OPUS 192K", "192K", isSurvival = false, isOriginal = false),
    ULTRA_256(256, "OPUS 256K", "256K", isSurvival = false, isOriginal = false),
    MAX_320(320, "OPUS 320K", "320K", isSurvival = false, isOriginal = false),
    ORIGINAL(0, "ORIGINAL", "ORIG", isSurvival = false, isOriginal = true);

    val rank: Int
        get() = ordinal

    fun isHigherThan(other: AudioQualityTier): Boolean = rank > other.rank

    fun isLowerThan(other: AudioQualityTier): Boolean = rank < other.rank

    fun nextHigher(cap: AudioQualityTier = ORIGINAL): AudioQualityTier {
        val nextIdx = (ordinal + 1).coerceAtMost(cap.ordinal)
        return entries[nextIdx]
    }

    fun nextLower(): AudioQualityTier {
        val prevIdx = (ordinal - 1).coerceAtLeast(0)
        return entries[prevIdx]
    }

    fun effectiveBitrateKbps(sourceBitrateKbps: Int = 950): Int {
        return if (isOriginal) sourceBitrateKbps.coerceAtLeast(320) else bitrateKbps
    }

    companion object {
        fun fromBitrateKbps(kbps: Int): AudioQualityTier = when {
            kbps <= 0 -> ORIGINAL
            kbps <= 72 -> SURVIVAL_64
            kbps <= 112 -> LOW_96
            kbps <= 160 -> BALANCED_128
            kbps <= 224 -> HIGH_192
            kbps <= 288 -> ULTRA_256
            else -> MAX_320
        }

        fun capFromMaxBitrateKbps(maxBitrateKbps: Int): AudioQualityTier = when {
            maxBitrateKbps <= 0 -> ORIGINAL
            maxBitrateKbps <= 64 -> SURVIVAL_64
            maxBitrateKbps <= 96 -> LOW_96
            maxBitrateKbps <= 128 -> BALANCED_128
            maxBitrateKbps <= 192 -> HIGH_192
            maxBitrateKbps <= 256 -> ULTRA_256
            else -> MAX_320
        }
    }
}

enum class TrackBufferVisualState {
    NONE,
    BUFFERING,
    SURVIVAL_READY,
    HIGH_READY,
    ORIGINAL_OR_OFFLINE
}

enum class AbrTransitionPhase {
    IDLE,
    PREPARING_UPGRADE,
    CROSSFADING_UP,
    STEPPING_DOWN
}

@Immutable
data class AbrTransitionState(
    val phase: AbrTransitionPhase = AbrTransitionPhase.IDLE,
    val targetTier: AudioQualityTier? = null
)

enum class PlexSonicAnalysisStatus {
    UNKNOWN,
    CHECKING,
    ENABLED,
    DISABLED
}

@Immutable
data class PlexSonicCapabilityState(
    val status: PlexSonicAnalysisStatus = PlexSonicAnalysisStatus.UNKNOWN,
    val detailMessage: String = "",
    val checkedServerUrl: String = "",
    val engineMode: SonicEngineMode = SonicEngineMode.UNAVAILABLE,
    val localAnalyzedTrackCount: Int = 0
) {
    val isGuestDjEnabled: Boolean
        get() = status == PlexSonicAnalysisStatus.ENABLED ||
            engineMode != SonicEngineMode.UNAVAILABLE
}

@Immutable
data class PlaybackState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val smartShuffle: Boolean = true,
    val smartShuffleSummary: String = "",
    val djMode: DjMode = DjMode.OFF,
    val sonicAnalysisStatus: PlexSonicAnalysisStatus = PlexSonicAnalysisStatus.UNKNOWN,
    val sonicAnalysisMessage: String = "",
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = 0,
    val visualizerBands: List<Float> = List(16) { 0.1f },
    val visualizerMode: VisualizerMode = VisualizerMode.SPECTRUM,
    val isBuffering: Boolean = false,
    val isTransitioning: Boolean = false,
    val crossfadeProgress: Float = 0f,
    val transitionAtmosphere: AtmosphereType = AtmosphereType.NONE,
    val transitionVariant: AtmosphereTransitionVariant = AtmosphereTransitionVariant.NONE,
    val transitionVariationNonce: Int = 0,
    val isLoadingLyrics: Boolean = false,
    val lyricsSource: String = "",
    val isBitPerfectActive: Boolean = false,
    val isUsbDacConnected: Boolean = false,
    val activeOutputDeviceName: String = "",
    val audioSignalPathLabel: String = "",
    val networkType: String = "Wi-Fi",
    val isTransitBufferingActive: Boolean = false,
    val adaptiveAudioQualityLabel: String = "Original Quality",
    val effectiveAudioBitrateKbps: Int = 0,
    val activeQualityTier: AudioQualityTier = AudioQualityTier.ORIGINAL,
    val abrTransitionState: AbrTransitionState = AbrTransitionState(),
    val bufferedAheadMs: Long = 0L,
    val networkStabilityScore: Float = 1.0f,
    val isSurvivalBufferingActive: Boolean = false,
    val queueBufferStates: Map<String, TrackBufferVisualState> = emptyMap(),
    val replayGainLabel: String = "",
    val mixSampledCatalogSize: Int = 0,
    val mixAutoRefillActive: Boolean = false,
    val playbackErrorBanner: String = ""
) {
    val isGuestDjEnabled: Boolean
        get() = sonicAnalysisStatus == PlexSonicAnalysisStatus.ENABLED
}
