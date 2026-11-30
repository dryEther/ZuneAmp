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
    val smartShuffleReason: String = ""
)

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
    val lastViewedAt: Long = 0L
)

@Immutable
data class Artist(
    val id: String,
    val ratingKey: String = id,
    val name: String,
    val thumbUrl: String = "",
    val bio: String = "",
    val albumCount: Int = 0,
    val trackCount: Int = 0,
    val isPinned: Boolean = false
)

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
    val updatedAtMs: Long = 0L
)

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
    val lastSyncedAt: Long = 0L
)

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

enum class PivotSection(val title: String, val subtitle: String) {
    MUSIC("music", "quickplay & mixes"),
    RECENTLY_ADDED("recently added", "latest albums"),
    ARTISTS("artists", "by name"),
    ALBUMS("albums", "by release"),
    SONGS("songs", "all tracks"),
    PLAYLISTS("playlists", "collections"),
    SETTINGS("settings", "plex & preferences");

    companion object {
        val PLEX_SERVER: PivotSection get() = SETTINGS
    }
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
    val effectiveAudioBitrateKbps: Int = 0
)
