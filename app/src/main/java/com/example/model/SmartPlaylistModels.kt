package com.example.model

import androidx.compose.runtime.Immutable

/**
 * Categories of auto-updating and generative playlists inside ZuneAmp.
 */
enum class SmartPlaylistKind(
    val idPrefix: String,
    val defaultArchetype: GenerativeArtArchetype
) {
    TIME_OF_DAY("smart-time-of-day", GenerativeArtArchetype.SOLAR_HORIZON),
    RELEASE_RADAR("smart-release-radar", GenerativeArtArchetype.PRISM_RIBBONS),
    SONIC_DISCOVERY("smart-sonic-discovery", GenerativeArtArchetype.ORBITAL_MESH),
    ON_REPEAT("smart-on-repeat", GenerativeArtArchetype.TOPOGRAPHIC_WAVE),
    TIME_CAPSULE("smart-time-capsule", GenerativeArtArchetype.EDITORIAL_MONOLITH),
    TOP_RATED("smart-top-rated", GenerativeArtArchetype.EDITORIAL_MONOLITH),
    SONIC_ADVENTURE("smart-sonic-adventure", GenerativeArtArchetype.ORBITAL_MESH),
    SONIC_SAGE("smart-sonic-sage", GenerativeArtArchetype.PRISM_RIBBONS)
}

/**
 * Time-of-day listening windows that drive automatic Smart Playlist refreshes.
 */
enum class TimeOfDayBucket(
    val id: String,
    val shortBadge: String,
    val mixTitle: String,
    val mixSubtitle: String,
    val primaryHex: Long,
    val secondaryHex: Long,
    val tertiaryHex: Long,
    val accentHex: Long
) {
    MORNING(
        id = "morning",
        shortBadge = "AUTO • MORNING",
        mixTitle = "morning clarity",
        mixSubtitle = "Bright acoustic grooves & crisp wake-up energy",
        primaryHex = 0xFFFF7A2F,
        secondaryHex = 0xFFFFB703,
        tertiaryHex = 0xFFFB5607,
        accentHex = 0xFFFFD166
    ),
    AFTERNOON(
        id = "afternoon",
        shortBadge = "AUTO • AFTERNOON",
        mixTitle = "afternoon focus",
        mixSubtitle = "Steady momentum & forward-driving rhythms",
        primaryHex = 0xFF00B4D8,
        secondaryHex = 0xFF3A86FF,
        tertiaryHex = 0xFF00F5D4,
        accentHex = 0xFF90E0EF
    ),
    GOLDEN_HOUR(
        id = "golden_hour",
        shortBadge = "AUTO • EVENING",
        mixTitle = "golden hour",
        mixSubtitle = "Warm sunset textures & soulful evening transitions",
        primaryHex = 0xFFEC008C,
        secondaryHex = 0xFFFF5E5B,
        tertiaryHex = 0xFFFF9F1C,
        accentHex = 0xFFFFBF69
    ),
    LATE_NIGHT(
        id = "late_night",
        shortBadge = "AUTO • LATE NIGHT",
        mixTitle = "midnight drift",
        mixSubtitle = "Atmospheric after-hours & deep nocturnal cuts",
        primaryHex = 0xFF6C2BD9,
        secondaryHex = 0xFF1D4ED8,
        tertiaryHex = 0xFFEC4899,
        accentHex = 0xFFA78BFA
    );

    companion object {
        fun fromHourOfDay(hour24: Int): TimeOfDayBucket {
            val h = ((hour24 % 24) + 24) % 24
            return when (h) {
                in 5..11 -> MORNING
                in 12..16 -> AFTERNOON
                in 17..20 -> GOLDEN_HOUR
                else -> LATE_NIGHT
            }
        }
    }
}

/**
 * Five procedural Jetpack Compose Canvas cover archetypes rendered offline at 0ms latency.
 */
enum class GenerativeArtArchetype {
    ORBITAL_MESH,
    SOLAR_HORIZON,
    TOPOGRAPHIC_WAVE,
    PRISM_RIBBONS,
    EDITORIAL_MONOLITH
}

/**
 * Deterministic specification for procedural album-palette generative playlist artwork.
 * Instant fallback colors render on frame 0, then smoothly blend with colors extracted from
 * [anchorThumbUrls] once loaded from Coil's disk/memory cache.
 */
@Immutable
data class GenerativeCoverSpec(
    val seed: Long,
    val archetype: GenerativeArtArchetype,
    val primaryHex: Long,
    val secondaryHex: Long,
    val tertiaryHex: Long,
    val accentHex: Long,
    val titleLowercase: String,
    val badgeText: String,
    val anchorThumbUrls: List<String> = emptyList()
)

/**
 * A living, auto-updating Smart Playlist or generative Sonic Adventure / Sonic Sage mix.
 */
@Immutable
data class SmartPlaylistBundle(
    val id: String,
    val kind: SmartPlaylistKind,
    val title: String,
    val subtitle: String,
    val reasonLine: String,
    val sourceBadge: String,
    val timeBucket: TimeOfDayBucket,
    val generatedAtMs: Long,
    val tracks: List<Track>,
    val coverSpec: GenerativeCoverSpec,
    val freshReleaseHighlights: List<String> = emptyList(),
    val anchorTrackIndices: Set<Int> = emptySet()
)

/**
 * Paginated track picker & Plex server search state for the Sonic Adventure anchor builder.
 */
@Immutable
data class SonicAdventurePickerState(
    val query: String = "",
    val tracks: List<Track> = emptyList(),
    val totalCount: Int = 0,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val isServerBacked: Boolean = false,
    val statusNote: String? = null
)

