package com.example.model

import androidx.compose.runtime.Immutable

/**
 * Resolved biography and editorial metadata for the currently playing artist,
 * sourced from the active Plex Media Server metadata (`summary`, `Genre`, `Country`)
 * with an online Wikipedia REST API fallback when Plex metadata is empty.
 */
@Immutable
data class ArtistBioState(
    val artistName: String = "",
    val bio: String = "",
    val tagline: String = "",
    val genres: List<String> = emptyList(),
    val country: String = "",
    val source: String = "",
    val isLoading: Boolean = false,
    val hasAttempted: Boolean = false
) {
    val hasBio: Boolean
        get() = bio.isNotBlank()
}
