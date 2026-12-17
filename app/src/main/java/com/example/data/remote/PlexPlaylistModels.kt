package com.example.data.remote

import com.example.model.Track

/**
 * Remote audio playlist header returned by Plex Media Server (`GET /playlists?playlistType=audio`).
 */
data class PlexRemotePlaylist(
    val ratingKey: String,
    val title: String,
    val summary: String = "",
    val isSmart: Boolean = false,
    val leafCount: Int = 0,
    val durationMs: Long = 0L,
    val thumbUrl: String = "",
    val updatedAtMs: Long = 0L
)

/**
 * Single ordered track entry returned by Plex Media Server (`GET /playlists/{ratingKey}/items`),
 * pairing full [Track] metadata with the server-assigned [playlistItemId] used for item removal.
 */
data class PlexRemotePlaylistItem(
    val playlistItemId: String,
    val track: Track
)

/**
 * Summary outcome returned by [com.example.data.repository.PlaylistSyncRepository.syncPlaylistsWithPlex].
 */
data class PlaylistSyncSummary(
    val success: Boolean,
    val pulledPlaylists: Int = 0,
    val cachedTracksCount: Int = 0,
    val flushedMutations: Int = 0,
    val pendingMutationsRemaining: Int = 0,
    val errorMessage: String? = null
)
