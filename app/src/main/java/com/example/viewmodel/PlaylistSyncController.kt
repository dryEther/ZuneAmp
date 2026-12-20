package com.example.viewmodel

import com.example.data.player.AlbumTrackDeduplicator
import com.example.data.repository.PlaylistSyncRepository
import com.example.model.PlexAccount
import com.example.model.Playlist
import com.example.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated controller for playlist CRUD, Room persistence, and bidirectional Plex synchronization.
 *
 * Uses Room SQLite ([PlaylistSyncRepository]) as the single source of truth and eliminates
 * synchronous main-thread SharedPreferences dual-writes. Legacy SharedPreferences playlists are
 * migrated asynchronously once on [Dispatchers.IO].
 */
class PlaylistSyncController(
    private val scope: CoroutineScope,
    private val repository: PlaylistSyncRepository,
    private val activeAccountProvider: () -> PlexAccount?,
    private val isNetworkAvailableProvider: () -> Boolean,
    private val catalogLookupProvider: () -> Map<String, Track>,
    private val postFeedback: (String) -> Unit,
    private val scheduleBackupSnapshot: () -> Unit = {}
) {
    internal val playlistsStateFlow = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = playlistsStateFlow.asStateFlow()

    private val _isSyncingPlaylists = MutableStateFlow(false)
    val isSyncingPlaylists: StateFlow<Boolean> = _isSyncingPlaylists.asStateFlow()

    val pendingPlaylistSyncCount: StateFlow<Int> = repository.observePendingSyncCount()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), 0)

    val failedPlaylistSyncCount: StateFlow<Int> = repository.observeFailedSyncCount()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), 0)

    private var playlistSyncJob: Job? = null

    /**
     * Runs one-time legacy SharedPreferences migration and loads Room playlists on [Dispatchers.IO]
     * without performing blocking I/O on the main thread during startup.
     */
    fun bootstrapFromRoomAsync(
        defaultServerId: String = "",
        onTracksDiscovered: (List<Track>) -> Unit = {}
    ) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                repository.migrateLegacyPlaylistsIfNeeded(defaultServerId = defaultServerId)
                val cached = repository.getCachedPlaylistsSnapshot(defaultServerId)
                if (cached.isNotEmpty()) {
                    val currentSystem = playlistsStateFlow.value.filter { it.isSystemPlaylist }
                    val merged = mergeRoomAndSystemPlaylists(
                        roomPlaylists = cached,
                        systemPlaylists = currentSystem,
                        trackLookupByKey = catalogLookupProvider()
                    )
                    playlistsStateFlow.value = merged
                    val savedTracks = merged
                        .flatMap { it.tracks }
                        .distinctBy { it.ratingKey.ifBlank { it.id } }
                    if (savedTracks.isNotEmpty()) {
                        onTracksDiscovered(savedTracks)
                    }
                }
            }
        }
    }

    /**
     * Loads Room-cached playlists for [serverId], merges them with computed [systemPlaylists],
     * enriches track metadata from [trackLookupByKey], and updates [playlists].
     */
    suspend fun refreshFromRoom(
        serverId: String,
        systemPlaylists: List<Playlist>,
        trackLookupByKey: Map<String, Track> = emptyMap(),
        onlyIfNonEmptyOrCurrentlyEmpty: Boolean = false
    ): List<Playlist> = withContext(Dispatchers.IO) {
        runCatching {
            repository.migrateLegacyPlaylistsIfNeeded(defaultServerId = serverId)
        }
        val roomPlaylists = runCatching {
            repository.getCachedPlaylistsSnapshot(serverId)
        }.getOrDefault(emptyList())

        if (onlyIfNonEmptyOrCurrentlyEmpty && playlistsStateFlow.value.isNotEmpty() && roomPlaylists.isEmpty()) {
            return@withContext playlistsStateFlow.value
        }

        val merged = mergeRoomAndSystemPlaylists(
            roomPlaylists = roomPlaylists,
            systemPlaylists = systemPlaylists,
            trackLookupByKey = trackLookupByKey
        )
        playlistsStateFlow.value = merged
        merged
    }

    /**
     * Cancels any in-flight playlist sync and immediately clears in-memory playlists.
     */
    fun clearInMemoryPlaylists() {
        playlistSyncJob?.cancel()
        playlistSyncJob = null
        _isSyncingPlaylists.value = false
        playlistsStateFlow.value = emptyList()
    }

    /**
     * Refreshes playlist state after a server account has been deleted (its playlists were cascaded
     * out of Room by [com.example.data.repository.MusicLibraryRepository.deleteServer]).
     */
    suspend fun onServerRemoved(
        removedServerId: String,
        nextActiveServerId: String = ""
    ) = withContext(Dispatchers.IO) {
        playlistSyncJob?.cancel()
        playlistSyncJob = null
        _isSyncingPlaylists.value = false

        if (nextActiveServerId.isBlank()) {
            playlistsStateFlow.value = emptyList()
            return@withContext
        }

        val remainingRoom = runCatching {
            repository.getCachedPlaylistsSnapshot(nextActiveServerId)
        }.getOrDefault(emptyList())
            .filterNot { it.serverId == removedServerId || it.isSystemPlaylist }

        playlistsStateFlow.value = mergeRoomAndSystemPlaylists(
            roomPlaylists = remainingRoom,
            systemPlaylists = emptyList(),
            trackLookupByKey = catalogLookupProvider()
        )
    }

    /**
     * Rewrites cached playlist artwork and track URLs in Room when the active Plex server's
     * connection route heals or its token refreshes, then refreshes in-memory playlist state.
     */
    suspend fun healCachedPlaylistUrls(
        serverId: String,
        newServerUrl: String,
        newToken: String
    ) = withContext(Dispatchers.IO) {
        val updatedCount = runCatching {
            repository.healCachedPlaylistUrls(serverId, newServerUrl, newToken)
        }.getOrDefault(0)
        if (updatedCount > 0) {
            val currentSystem = playlistsStateFlow.value.filter { it.isSystemPlaylist }
            refreshFromRoom(
                serverId = serverId,
                systemPlaylists = currentSystem,
                trackLookupByKey = catalogLookupProvider()
            )
        }
    }

    /**
     * Synchronizes playlists bidirectionally with the active Plex Media Server.
     */
    fun syncWithPlex(manualUserRequest: Boolean = false) {
        val active = activeAccountProvider() ?: run {
            if (manualUserRequest) postFeedback("Connect a Plex server to sync playlists")
            return
        }
        if (active.serverUrl.isBlank() || active.token.isBlank()) return
        if (!isNetworkAvailableProvider()) {
            if (manualUserRequest) postFeedback("Offline • Showing Room-cached playlists")
            return
        }
        if (playlistSyncJob?.isActive == true) return

        playlistSyncJob = scope.launch(Dispatchers.IO) {
            _isSyncingPlaylists.value = true
            try {
                val summary = repository.syncPlaylistsWithPlex(
                    serverId = active.id,
                    serverUrl = active.serverUrl,
                    token = active.token
                )
                val currentSystem = playlistsStateFlow.value.filter { it.isSystemPlaylist }
                refreshFromRoom(
                    serverId = active.id,
                    systemPlaylists = currentSystem,
                    trackLookupByKey = catalogLookupProvider()
                )
                scheduleBackupSnapshot()

                if (summary.success) {
                    if (manualUserRequest) {
                        val msg = buildString {
                            append("Synced ${summary.pulledPlaylists} Plex ")
                            append(if (summary.pulledPlaylists == 1) "playlist" else "playlists")
                            if (summary.flushedMutations > 0) {
                                append(" • Uploaded ${summary.flushedMutations} offline ")
                                append(if (summary.flushedMutations == 1) "change" else "changes")
                            }
                        }
                        withContext(Dispatchers.Main) { postFeedback(msg) }
                    } else if (summary.flushedMutations > 0) {
                        val msg = if (summary.flushedMutations == 1) {
                            "Synced 1 queued playlist change to Plex"
                        } else {
                            "Synced ${summary.flushedMutations} queued playlist changes to Plex"
                        }
                        withContext(Dispatchers.Main) { postFeedback(msg) }
                    }
                } else if (manualUserRequest) {
                    withContext(Dispatchers.Main) {
                        postFeedback(summary.errorMessage ?: "Could not reach Plex • Showing offline playlists")
                    }
                }
            } finally {
                _isSyncingPlaylists.value = false
            }
        }
    }

    /**
     * Resets failed sync mutations for [playlistId] and retries syncing against Plex.
     */
    fun retryFailedPlaylistSync(playlistId: String) {
        val active = activeAccountProvider() ?: run {
            postFeedback("Connect a Plex server to retry playlist sync")
            return
        }
        if (active.serverUrl.isBlank() || active.token.isBlank()) return
        if (!isNetworkAvailableProvider()) {
            postFeedback("Offline • Connect to retry syncing this playlist")
            return
        }
        if (playlistSyncJob?.isActive == true) return

        playlistSyncJob = scope.launch(Dispatchers.IO) {
            _isSyncingPlaylists.value = true
            try {
                val summary = repository.retryFailedPlaylistSync(
                    playlistId = playlistId,
                    serverId = active.id,
                    serverUrl = active.serverUrl,
                    token = active.token
                )
                val currentSystem = playlistsStateFlow.value.filter { it.isSystemPlaylist }
                refreshFromRoom(
                    serverId = active.id,
                    systemPlaylists = currentSystem,
                    trackLookupByKey = catalogLookupProvider()
                )
                scheduleBackupSnapshot()

                withContext(Dispatchers.Main) {
                    if (summary.success && summary.pendingMutationsRemaining == 0) {
                        postFeedback("Playlist synced with Plex")
                    } else {
                        postFeedback(summary.errorMessage ?: "Retry failed — you can retry again or discard changes")
                    }
                }
            } finally {
                _isSyncingPlaylists.value = false
            }
        }
    }

    /**
     * Discards failed offline mutations for [playlistId] and reconciles the playlist state with Plex.
     */
    fun discardFailedPlaylistChanges(playlistId: String) {
        val active = activeAccountProvider()
        scope.launch(Dispatchers.IO) {
            _isSyncingPlaylists.value = true
            try {
                repository.discardFailedPlaylistChanges(
                    playlistId = playlistId,
                    serverId = active?.id.orEmpty(),
                    serverUrl = active?.serverUrl.orEmpty(),
                    token = active?.token.orEmpty(),
                    isNetworkAvailable = isNetworkAvailableProvider()
                )
                val currentSystem = playlistsStateFlow.value.filter { it.isSystemPlaylist }
                refreshFromRoom(
                    serverId = active?.id.orEmpty(),
                    systemPlaylists = currentSystem,
                    trackLookupByKey = catalogLookupProvider()
                )
                scheduleBackupSnapshot()
                withContext(Dispatchers.Main) {
                    postFeedback("Discarded failed offline playlist changes")
                }
            } finally {
                _isSyncingPlaylists.value = false
            }
        }
    }

    suspend fun saveGeneratedAiPlaylist(playlist: Playlist): Playlist {
        val active = activeAccountProvider()
        val persisted = withContext(Dispatchers.IO) {
            repository.createPlaylist(
                playlist = playlist,
                serverId = active?.id.orEmpty(),
                serverUrl = active?.serverUrl.orEmpty(),
                token = active?.token.orEmpty(),
                isNetworkAvailable = isNetworkAvailableProvider()
            )
        }
        playlistsStateFlow.update { existing ->
            listOf(persisted) + existing.filterNot { it.id == persisted.id }
        }
        scheduleBackupSnapshot()
        return persisted
    }

    fun updatePlaylist(
        playlistId: String,
        title: String,
        description: String,
        tracks: List<Track>,
        onPlaylistUpdated: (Playlist) -> Unit = {}
    ) {
        val cleanTitle = title.trim().ifBlank { "Untitled Playlist" }
        val cleanDesc = description.trim()
        val dedupedTracks = AlbumTrackDeduplicator
            .selectDefaultBestQualityTracks(tracks)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
        val existing = playlistsStateFlow.value.firstOrNull { it.id == playlistId }
            ?: Playlist(
                id = playlistId,
                title = cleanTitle,
                description = cleanDesc,
                trackCount = dedupedTracks.size,
                durationTotalMs = dedupedTracks.sumOf { it.durationMs },
                thumbUrl = dedupedTracks.firstOrNull()?.thumbUrl.orEmpty(),
                tracks = dedupedTracks
            )
        if (existing.isSmartPlexPlaylist) {
            postFeedback("Plex Smart Playlists are managed on your Plex server")
            return
        }
        val active = activeAccountProvider()
        val updated = existing.copy(
            title = cleanTitle,
            description = cleanDesc,
            tracks = dedupedTracks,
            trackCount = dedupedTracks.size,
            durationTotalMs = dedupedTracks.sumOf { it.durationMs },
            thumbUrl = dedupedTracks.firstOrNull()?.thumbUrl?.takeIf { it.isNotBlank() } ?: existing.thumbUrl,
            updatedAtMs = System.currentTimeMillis()
        )
        playlistsStateFlow.update { current ->
            if (current.any { it.id == playlistId }) {
                current.map { if (it.id == playlistId) updated else it }
            } else {
                listOf(updated) + current
            }
        }
        onPlaylistUpdated(updated)
        scope.launch(Dispatchers.IO) {
            val persisted = repository.updatePlaylist(
                playlist = updated,
                serverId = active?.id.orEmpty(),
                serverUrl = active?.serverUrl.orEmpty(),
                token = active?.token.orEmpty(),
                isNetworkAvailable = isNetworkAvailableProvider()
            )
            playlistsStateFlow.update { current ->
                current.map { if (it.id == persisted.id) persisted else it }
            }
            scheduleBackupSnapshot()
        }
    }

    fun addTrackToPlaylist(
        playlistId: String,
        track: Track,
        catalogPool: List<Track>,
        fallbackTracks: List<Track>,
        onToggleFavorite: (Track) -> Unit,
        onPlaylistUpdated: (Playlist) -> Unit = {}
    ) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return
        val enrichedTrack = catalogPool.firstOrNull { it.ratingKey.ifBlank { it.id } == key }
            ?: fallbackTracks.firstOrNull { it.ratingKey.ifBlank { it.id } == key }
            ?: track
        val defaultBestTrack = AlbumTrackDeduplicator
            .resolveBestDefaultRepresentative(enrichedTrack, catalogPool)

        if (playlistId == "pl-favorites" && !defaultBestTrack.isFavorite) {
            onToggleFavorite(defaultBestTrack)
        }

        val existing = playlistsStateFlow.value.firstOrNull { it.id == playlistId }
            ?: if (playlistId == "pl-favorites") {
                Playlist(
                    id = "pl-favorites",
                    title = "Favorite Tracks",
                    description = "Loved songs from your Plex library",
                    trackCount = 0,
                    durationTotalMs = 0L,
                    thumbUrl = defaultBestTrack.thumbUrl,
                    tracks = emptyList(),
                    isSystemPlaylist = true
                )
            } else {
                return
            }
        if (existing.isSmartPlexPlaylist) {
            postFeedback("Cannot add tracks to a read-only Plex Smart Playlist")
            return
        }

        val active = activeAccountProvider()
        val updatedTracks = AlbumTrackDeduplicator
            .selectDefaultBestQualityTracks(existing.tracks + defaultBestTrack)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
        val updated = existing.copy(
            tracks = updatedTracks,
            trackCount = updatedTracks.size,
            durationTotalMs = updatedTracks.sumOf { it.durationMs },
            thumbUrl = existing.thumbUrl.ifBlank { updatedTracks.firstOrNull()?.thumbUrl.orEmpty() },
            updatedAtMs = System.currentTimeMillis()
        )
        playlistsStateFlow.update { current ->
            if (current.any { it.id == playlistId }) {
                current.map { if (it.id == playlistId) updated else it }
            } else {
                listOf(updated) + current
            }
        }
        onPlaylistUpdated(updated)
        scope.launch(Dispatchers.IO) {
            val persisted = repository.addTrackToPlaylist(
                playlist = updated,
                addedTrack = defaultBestTrack,
                serverId = active?.id.orEmpty(),
                serverUrl = active?.serverUrl.orEmpty(),
                token = active?.token.orEmpty(),
                isNetworkAvailable = isNetworkAvailableProvider()
            )
            playlistsStateFlow.update { current ->
                current.map { if (it.id == persisted.id) persisted else it }
            }
            scheduleBackupSnapshot()
        }
    }

    fun removeTrackFromPlaylist(
        playlistId: String,
        trackKey: String,
        onToggleFavorite: (Track) -> Unit,
        onPlaylistUpdated: (Playlist) -> Unit = {}
    ) {
        val cleanKey = trackKey.trim()
        if (cleanKey.isBlank()) return
        val existing = playlistsStateFlow.value.firstOrNull { it.id == playlistId } ?: return
        if (existing.isSmartPlexPlaylist) {
            postFeedback("Cannot remove tracks from a read-only Plex Smart Playlist")
            return
        }

        val removedTrack = existing.tracks.firstOrNull {
            it.ratingKey.ifBlank { it.id } == cleanKey || it.id == cleanKey || it.ratingKey == cleanKey
        }
        if (playlistId == "pl-favorites" && removedTrack != null && removedTrack.isFavorite) {
            onToggleFavorite(removedTrack)
        }

        val active = activeAccountProvider()
        val updatedTracks = existing.tracks.filterNot {
            it.ratingKey.ifBlank { it.id } == cleanKey || it.id == cleanKey || it.ratingKey == cleanKey
        }
        val updated = existing.copy(
            tracks = updatedTracks,
            trackCount = updatedTracks.size,
            durationTotalMs = updatedTracks.sumOf { it.durationMs },
            thumbUrl = updatedTracks.firstOrNull()?.thumbUrl?.takeIf { it.isNotBlank() } ?: existing.thumbUrl,
            updatedAtMs = System.currentTimeMillis()
        )
        playlistsStateFlow.update { current ->
            current.map { if (it.id == playlistId) updated else it }
        }
        onPlaylistUpdated(updated)
        scope.launch(Dispatchers.IO) {
            val persisted = repository.removeTrackFromPlaylist(
                updatedPlaylist = updated,
                removedTrackKey = removedTrack?.ratingKey?.ifBlank { cleanKey } ?: cleanKey,
                serverId = active?.id.orEmpty(),
                serverUrl = active?.serverUrl.orEmpty(),
                token = active?.token.orEmpty(),
                isNetworkAvailable = isNetworkAvailableProvider()
            )
            playlistsStateFlow.update { current ->
                current.map { if (it.id == persisted.id) persisted else it }
            }
            scheduleBackupSnapshot()
        }
    }

    fun deletePlaylist(
        playlistId: String,
        onPlaylistDeleted: (String) -> Unit = {}
    ) {
        val active = activeAccountProvider()
        playlistsStateFlow.update { current -> current.filterNot { it.id == playlistId } }
        onPlaylistDeleted(playlistId)
        scope.launch(Dispatchers.IO) {
            repository.deletePlaylist(
                playlistId = playlistId,
                serverId = active?.id.orEmpty(),
                serverUrl = active?.serverUrl.orEmpty(),
                token = active?.token.orEmpty(),
                isNetworkAvailable = isNetworkAvailableProvider()
            )
            scheduleBackupSnapshot()
        }
    }

    fun createCustomPlaylist(
        title: String,
        description: String,
        tracks: List<Track>,
        catalogPool: List<Track>
    ): Playlist {
        val cleanTitle = title.trim().ifBlank { "Custom Playlist" }
        val cleanDesc = description.trim()
        val resolvedDefaults = tracks.map { trk ->
            AlbumTrackDeduplicator.resolveBestDefaultRepresentative(trk, catalogPool)
        }
        val dedupedTracks = AlbumTrackDeduplicator
            .selectDefaultBestQualityTracks(resolvedDefaults)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
        val active = activeAccountProvider()
        val newPlaylist = Playlist(
            id = "pl_custom_${System.currentTimeMillis()}",
            title = cleanTitle,
            description = cleanDesc.ifBlank { "${dedupedTracks.size} hand-picked tracks" },
            trackCount = dedupedTracks.size,
            durationTotalMs = dedupedTracks.sumOf { it.durationMs },
            thumbUrl = dedupedTracks.firstOrNull()?.thumbUrl.orEmpty(),
            tracks = dedupedTracks,
            isAiGenerated = false,
            isSystemPlaylist = false,
            serverId = active?.id.orEmpty(),
            syncState = if (active != null && dedupedTracks.isNotEmpty()) {
                Playlist.SYNC_STATE_PENDING_UPLOAD
            } else {
                Playlist.SYNC_STATE_LOCAL
            },
            updatedAtMs = System.currentTimeMillis()
        )
        playlistsStateFlow.update { current -> listOf(newPlaylist) + current.filterNot { it.id == newPlaylist.id } }
        scope.launch(Dispatchers.IO) {
            val persisted = repository.createPlaylist(
                playlist = newPlaylist,
                serverId = active?.id.orEmpty(),
                serverUrl = active?.serverUrl.orEmpty(),
                token = active?.token.orEmpty(),
                isNetworkAvailable = isNetworkAvailableProvider()
            )
            playlistsStateFlow.update { current ->
                current.map { if (it.id == persisted.id) persisted else it }
            }
            scheduleBackupSnapshot()
        }
        return newPlaylist
    }

    companion object {
        /**
         * Merges Room-cached Plex/custom/AI playlists with computed system playlists while
         * enriching track metadata from the active in-memory catalog.
         */
        fun mergeRoomAndSystemPlaylists(
            roomPlaylists: List<Playlist>,
            systemPlaylists: List<Playlist>,
            trackLookupByKey: Map<String, Track> = emptyMap()
        ): List<Playlist> {
            val combined = buildList {
                // 1. User, AI, and Plex-synced playlists from Room (most recently updated first)
                addAll(roomPlaylists.filterNot { it.isSystemPlaylist })
                // 2. System playlists (Favorites, Offline Recently Played, Recently Added)
                val existingIds = map { it.id }.toMutableSet()
                for (sys in systemPlaylists) {
                    if (existingIds.add(sys.id)) {
                        add(sys)
                    }
                }
                for (roomSys in roomPlaylists.filter { it.isSystemPlaylist }) {
                    if (existingIds.add(roomSys.id)) {
                        add(roomSys)
                    }
                }
            }
            if (trackLookupByKey.isEmpty()) return combined
            return combined.map { pl ->
                val enrichedPlTracks = pl.tracks.map { t ->
                    val key = t.ratingKey.ifBlank { t.id }
                    trackLookupByKey[key] ?: t
                }
                if (enrichedPlTracks != pl.tracks) {
                    pl.copy(
                        tracks = enrichedPlTracks,
                        trackCount = enrichedPlTracks.size,
                        durationTotalMs = enrichedPlTracks.sumOf { it.durationMs }
                    )
                } else {
                    pl
                }
            }
        }
    }
}
