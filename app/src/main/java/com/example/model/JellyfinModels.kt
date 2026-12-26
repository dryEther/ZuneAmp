package com.example.model

import androidx.compose.runtime.Immutable

/**
 * Connected Jellyfin music server account.
 * [sourceId] always begins with [LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX] so Jellyfin items
 * live cleanly inside the unified offline Room catalog alongside Plex and On-Device music.
 */
@Immutable
data class JellyfinAccount(
    val id: String,
    val serverName: String,
    val baseUrl: String,
    val userId: String,
    val userName: String = "",
    val accessToken: String,
    val lastSyncedAt: Long = 0L,
    val indexedTrackCount: Int = 0
) {
    val sourceId: String
        get() = if (id.startsWith(LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX)) {
            id
        } else {
            "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}$id"
        }
}

@Immutable
data class JellyfinServerInfo(
    val id: String,
    val serverName: String,
    val version: String = "",
    val quickConnectEnabled: Boolean = true
)

@Immutable
data class JellyfinQuickConnectState(
    val serverUrl: String = "",
    val serverName: String = "",
    val secret: String = "",
    val code: String = "",
    val isPolling: Boolean = false,
    val isAuthenticating: Boolean = false,
    val errorMessage: String? = null
)

@Immutable
data class JellyfinSyncState(
    val isConnecting: Boolean = false,
    val isSyncing: Boolean = false,
    val indexedTracks: Int = 0,
    val totalTracks: Int = 0,
    val statusMessage: String = ""
)
