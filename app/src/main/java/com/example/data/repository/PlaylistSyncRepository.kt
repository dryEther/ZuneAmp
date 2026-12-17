package com.example.data.repository

import com.example.data.local.CachedPlaylistEntity
import com.example.data.local.CachedPlaylistTrackEntity
import com.example.data.local.PendingPlaylistMutationEntity
import com.example.data.local.PlaylistStorage
import com.example.data.local.PlexDao
import com.example.data.local.toCachedPlaylistEntity
import com.example.data.local.toCachedPlaylistTrackEntity
import com.example.data.remote.PlaylistSyncSummary
import com.example.data.remote.PlexApiClient
import com.example.model.Playlist
import com.example.model.Track
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Room-backed Repository managing offline playlist persistence, track metadata caching for
 * playlist entries, and bidirectional synchronization with Plex Media Server (pull remote
 * audio playlists + flush offline-queued create/edit/add/remove/delete mutations).
 */
class PlaylistSyncRepository(
    private val dao: PlexDao,
    private val plexClient: PlexApiClient,
    private val offlineMetadataRepository: OfflineMetadataCacheRepository,
    private val legacyPlaylistStorage: PlaylistStorage? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val syncMutex = Mutex()
    private val legacyMigrated = AtomicBoolean(false)

    /**
     * Idempotently imports any pre-existing SharedPreferences playlists from [PlaylistStorage]
     * into Room (`cached_playlists` + `cached_playlist_tracks`) so user/AI playlists survive
     * the storage upgrade without data loss.
     */
    suspend fun migrateLegacyPlaylistsIfNeeded(defaultServerId: String = ""): Int = withContext(ioDispatcher) {
        val storage = legacyPlaylistStorage ?: return@withContext 0
        if (!legacyMigrated.compareAndSet(false, true)) return@withContext 0

        val legacy = runCatching { storage.getSavedPlaylists() }.getOrDefault(emptyList())
        if (legacy.isEmpty()) return@withContext 0

        var imported = 0
        val now = System.currentTimeMillis()
        for (playlist in legacy) {
            if (playlist.id.isBlank()) continue
            val existing = dao.getCachedPlaylistById(playlist.id)
            if (existing != null) continue
            val serverId = playlist.serverId.ifBlank {
                if (playlist.isSystemPlaylist) "" else defaultServerId
            }
            val entity = playlist.toCachedPlaylistEntity(fallbackServerId = serverId)
            val trackEntities = playlist.tracks.mapIndexed { idx, track ->
                track.toCachedPlaylistTrackEntity(
                    playlistId = playlist.id,
                    position = idx,
                    serverId = serverId,
                    nowMs = now
                )
            }
            dao.upsertPlaylistWithTracks(entity, trackEntities)
            if (playlist.tracks.isNotEmpty()) {
                offlineMetadataRepository.cacheTracksMetadataForOffline(
                    tracks = playlist.tracks,
                    serverId = serverId.ifBlank { "local" }
                )
            }
            imported++
        }
        imported
    }

    /**
     * Reactive Room stream of all visible playlists for [serverId] (plus local/unscoped
     * playlists), hydrated with their ordered cached track metadata.
     */
    fun observePlaylists(serverId: String): Flow<List<Playlist>> {
        val playlistsFlow = if (serverId.isBlank()) {
            dao.getVisiblePlaylistsFlow()
        } else {
            dao.getVisiblePlaylistsForServerFlow(serverId)
        }
        return combine(playlistsFlow, dao.getAllPlaylistTracksFlow()) { playlists, allTracks ->
            val tracksByPlaylist = allTracks.groupBy { it.playlistId }
            playlists.map { entity ->
                val tracks = tracksByPlaylist[entity.id]
                    .orEmpty()
                    .sortedBy { it.position }
                    .map { it.toTrackModel() }
                entity.toModel(tracks)
            }
        }.flowOn(ioDispatcher)
    }

    /**
     * Reactive count of offline playlist mutations awaiting synchronization with Plex.
     */
    fun observePendingSyncCount(): Flow<Int> = dao.getPendingPlaylistMutationCountFlow()

    /**
     * Reactive count of permanently failed offline playlist mutations awaiting user Retry or Discard.
     */
    fun observeFailedSyncCount(): Flow<Int> = dao.getFailedPlaylistMutationCountFlow()

    /**
     * Returns a one-shot snapshot of Room-cached playlists for [serverId] (or all visible
     * playlists if [serverId] is blank).
     */
    suspend fun getCachedPlaylistsSnapshot(serverId: String = ""): List<Playlist> = withContext(ioDispatcher) {
        val playlists = if (serverId.isBlank()) {
            dao.getAllCachedPlaylists().filterNot { it.isDeletedLocally }
        } else {
            dao.getVisiblePlaylistsForServer(serverId)
        }
        playlists.map { entity ->
            val tracks = dao.getPlaylistTracks(entity.id).map { it.toTrackModel() }
            entity.toModel(tracks)
        }
    }

    /**
     * Persists a system playlist snapshot (such as `pl-favorites`) directly into Room without
     * queueing remote Plex playlist mutations.
     */
    suspend fun upsertLocalOnlyPlaylist(
        playlist: Playlist,
        serverId: String = ""
    ): Playlist = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        val effectiveServerId = if (playlist.isSystemPlaylist) "" else playlist.serverId.ifBlank { serverId }
        val normalized = playlist.copy(
            serverId = effectiveServerId,
            trackCount = playlist.tracks.size,
            durationTotalMs = playlist.tracks.sumOf { it.durationMs },
            thumbUrl = playlist.thumbUrl.ifBlank { playlist.tracks.firstOrNull()?.thumbUrl.orEmpty() },
            updatedAtMs = if (playlist.updatedAtMs > 0L) playlist.updatedAtMs else now
        )
        val trackEntities = normalized.tracks.mapIndexed { idx, track ->
            track.toCachedPlaylistTrackEntity(
                playlistId = normalized.id,
                position = idx,
                serverId = effectiveServerId,
                nowMs = now
            )
        }
        dao.upsertPlaylistWithTracks(
            playlist = normalized.toCachedPlaylistEntity(fallbackServerId = effectiveServerId),
            tracks = trackEntities
        )
        if (normalized.tracks.isNotEmpty()) {
            offlineMetadataRepository.cacheTracksMetadataForOffline(
                tracks = normalized.tracks,
                serverId = serverId.ifBlank { "local" }
            )
        }
        normalized
    }

    /**
     * Creates a new playlist in Room immediately, caches all its track metadata for offline
     * playback/browsing, and uploads it to Plex Media Server (or queues `CREATE` when offline).
     */
    suspend fun createPlaylist(
        playlist: Playlist,
        serverId: String,
        serverUrl: String,
        token: String,
        isNetworkAvailable: Boolean
    ): Playlist = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        val effectiveServerId = playlist.serverId.ifBlank { serverId }
        val plexTrackKeys = extractValidPlexTrackKeys(playlist.tracks)
        val canSyncToPlex = !playlist.isSystemPlaylist &&
            !playlist.isSmartPlexPlaylist &&
            effectiveServerId.isNotBlank() &&
            plexTrackKeys.isNotEmpty()

        val initialSyncState = if (canSyncToPlex) {
            Playlist.SYNC_STATE_PENDING_UPLOAD
        } else {
            Playlist.SYNC_STATE_LOCAL
        }

        val savedLocal = playlist.copy(
            serverId = effectiveServerId,
            trackCount = playlist.tracks.size,
            durationTotalMs = playlist.tracks.sumOf { it.durationMs },
            thumbUrl = playlist.thumbUrl.ifBlank { playlist.tracks.firstOrNull()?.thumbUrl.orEmpty() },
            syncState = initialSyncState,
            updatedAtMs = if (playlist.updatedAtMs > 0L) playlist.updatedAtMs else now
        )

        persistPlaylistAndCacheTracks(savedLocal, effectiveServerId, now = now)

        if (!canSyncToPlex) {
            return@withContext savedLocal
        }

        if (isNetworkAvailable && serverUrl.isNotBlank() && token.isNotBlank()) {
            val remote = attemptCreateOnPlex(
                localPlaylist = savedLocal,
                serverId = effectiveServerId,
                serverUrl = serverUrl,
                token = token,
                trackKeys = plexTrackKeys
            )
            if (remote != null) {
                return@withContext remote
            }
        }

        enqueueCreateMutation(savedLocal, effectiveServerId, plexTrackKeys, now)
        savedLocal
    }

    /**
     * Updates a playlist's metadata and/or tracklist in Room immediately, caches all track
     * metadata offline, and pushes changes to Plex (or queues mutations if offline).
     */
    suspend fun updatePlaylist(
        playlist: Playlist,
        serverId: String,
        serverUrl: String,
        token: String,
        isNetworkAvailable: Boolean
    ): Playlist = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        val existingRow = dao.getCachedPlaylistById(playlist.id)
        val existingTracks = dao.getPlaylistTracks(playlist.id)
        val existingItemIdsByTrackKey = existingTracks
            .filter { it.plexPlaylistItemId.isNotBlank() }
            .associate { it.trackRatingKey to it.plexPlaylistItemId }

        val effectiveServerId = existingRow?.serverId?.ifBlank { serverId } ?: playlist.serverId.ifBlank { serverId }
        val plexKey = existingRow?.plexRatingKey?.ifBlank { playlist.plexRatingKey } ?: playlist.plexRatingKey
        val isSmart = existingRow?.isSmartPlexPlaylist ?: playlist.isSmartPlexPlaylist
        val plexTrackKeys = extractValidPlexTrackKeys(playlist.tracks)

        val canSyncToPlex = !playlist.isSystemPlaylist && !isSmart && effectiveServerId.isNotBlank()
        val nextSyncState = when {
            !canSyncToPlex -> playlist.syncState
            plexKey.isBlank() && plexTrackKeys.isNotEmpty() -> Playlist.SYNC_STATE_PENDING_UPLOAD
            plexKey.isNotBlank() -> Playlist.SYNC_STATE_PENDING_UPDATE
            else -> Playlist.SYNC_STATE_LOCAL
        }

        val updated = playlist.copy(
            serverId = effectiveServerId,
            plexRatingKey = plexKey,
            isSmartPlexPlaylist = isSmart,
            trackCount = playlist.tracks.size,
            durationTotalMs = playlist.tracks.sumOf { it.durationMs },
            thumbUrl = playlist.thumbUrl.ifBlank { playlist.tracks.firstOrNull()?.thumbUrl.orEmpty() },
            syncState = nextSyncState,
            updatedAtMs = now
        )

        persistPlaylistAndCacheTracks(
            playlist = updated,
            serverId = effectiveServerId,
            existingItemIdsByTrackKey = existingItemIdsByTrackKey,
            now = now
        )

        if (!canSyncToPlex) return@withContext updated

        val previousKeys = existingTracks.map { it.trackRatingKey }
        val newKeys = updated.tracks.map { it.ratingKey.ifBlank { it.id } }
        val tracksChanged = previousKeys != newKeys

        if (plexKey.isBlank()) {
            if (plexTrackKeys.isEmpty()) return@withContext updated
            if (isNetworkAvailable && serverUrl.isNotBlank() && token.isNotBlank()) {
                val created = attemptCreateOnPlex(updated, effectiveServerId, serverUrl, token, plexTrackKeys)
                if (created != null) {
                    dao.deletePendingPlaylistMutationsForPlaylist(updated.id)
                    return@withContext created
                }
            }
            dao.deletePendingPlaylistMutationsForPlaylist(updated.id)
            enqueueCreateMutation(updated, effectiveServerId, plexTrackKeys, now)
            return@withContext updated
        }

        if (isNetworkAvailable && serverUrl.isNotBlank() && token.isNotBlank()) {
            val metaOk = plexClient.updatePlaylistMetadata(
                serverUrl = serverUrl,
                token = token,
                playlistRatingKey = plexKey,
                title = updated.title,
                summary = updated.description
            )
            var tracksOk = true
            if (tracksChanged) {
                val machineId = plexClient.getServerMachineIdentifier(serverUrl, token)
                tracksOk = if (machineId != null) {
                    val cleared = plexClient.clearPlaylistItems(serverUrl, token, plexKey)
                    if (cleared && plexTrackKeys.isNotEmpty()) {
                        plexClient.addTracksToPlaylist(serverUrl, token, machineId, plexKey, plexTrackKeys)
                    } else {
                        cleared
                    }
                } else {
                    false
                }
            }
            if (metaOk && tracksOk) {
                val synced = updated.copy(
                    syncState = Playlist.SYNC_STATE_SYNCED,
                    lastSyncedAtMs = System.currentTimeMillis()
                )
                dao.upsertCachedPlaylist(synced.toCachedPlaylistEntity(effectiveServerId))
                if (tracksChanged) {
                    refreshRemotePlaylistItemsIntoRoom(synced, effectiveServerId, serverUrl, token)
                }
                return@withContext synced
            }
        }

        // Offline or server error -> queue durable mutation(s)
        enqueueUpdateMetaMutation(updated, effectiveServerId, plexKey, now)
        if (tracksChanged) {
            enqueueReplaceTracksMutation(updated, effectiveServerId, plexKey, plexTrackKeys, now)
        }
        updated
    }

    /**
     * Appends a single [track] to a playlist in Room immediately, caches the track's offline
     * metadata, and pushes the addition to Plex (or queues `ADD_TRACK` / `CREATE` if offline).
     */
    suspend fun addTrackToPlaylist(
        playlist: Playlist,
        addedTrack: Track,
        serverId: String,
        serverUrl: String,
        token: String,
        isNetworkAvailable: Boolean
    ): Playlist = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        val existingRow = dao.getCachedPlaylistById(playlist.id)
        val existingTracks = dao.getPlaylistTracks(playlist.id)
        val existingItemIdsByTrackKey = existingTracks
            .filter { it.plexPlaylistItemId.isNotBlank() }
            .associate { it.trackRatingKey to it.plexPlaylistItemId }

        val effectiveServerId = existingRow?.serverId?.ifBlank { serverId } ?: playlist.serverId.ifBlank { serverId }
        val plexKey = existingRow?.plexRatingKey?.ifBlank { playlist.plexRatingKey } ?: playlist.plexRatingKey
        val isSmart = existingRow?.isSmartPlexPlaylist ?: playlist.isSmartPlexPlaylist
        val addedTrackKey = addedTrack.ratingKey.ifBlank { addedTrack.id }.trim()

        val canSyncToPlex = !playlist.isSystemPlaylist &&
            !isSmart &&
            effectiveServerId.isNotBlank() &&
            addedTrackKey.isNumericPlexKey()

        val nextSyncState = when {
            !canSyncToPlex -> playlist.syncState
            plexKey.isBlank() -> Playlist.SYNC_STATE_PENDING_UPLOAD
            else -> Playlist.SYNC_STATE_PENDING_UPDATE
        }

        val updated = playlist.copy(
            serverId = effectiveServerId,
            plexRatingKey = plexKey,
            isSmartPlexPlaylist = isSmart,
            trackCount = playlist.tracks.size,
            durationTotalMs = playlist.tracks.sumOf { it.durationMs },
            thumbUrl = playlist.thumbUrl.ifBlank { playlist.tracks.firstOrNull()?.thumbUrl.orEmpty() },
            syncState = nextSyncState,
            updatedAtMs = now
        )

        persistPlaylistAndCacheTracks(
            playlist = updated,
            serverId = effectiveServerId,
            existingItemIdsByTrackKey = existingItemIdsByTrackKey,
            now = now
        )

        if (!canSyncToPlex) return@withContext updated

        if (plexKey.isBlank()) {
            val allKeys = extractValidPlexTrackKeys(updated.tracks)
            if (allKeys.isEmpty()) return@withContext updated
            if (isNetworkAvailable && serverUrl.isNotBlank() && token.isNotBlank()) {
                val created = attemptCreateOnPlex(updated, effectiveServerId, serverUrl, token, allKeys)
                if (created != null) {
                    dao.deletePendingPlaylistMutationsForPlaylist(updated.id)
                    return@withContext created
                }
            }
            dao.deletePendingPlaylistMutationsForPlaylist(updated.id)
            enqueueCreateMutation(updated, effectiveServerId, allKeys, now)
            return@withContext updated
        }

        if (isNetworkAvailable && serverUrl.isNotBlank() && token.isNotBlank()) {
            val machineId = plexClient.getServerMachineIdentifier(serverUrl, token)
            if (machineId != null && plexClient.addTracksToPlaylist(
                    serverUrl = serverUrl,
                    token = token,
                    machineIdentifier = machineId,
                    playlistRatingKey = plexKey,
                    trackRatingKeys = listOf(addedTrackKey)
                )
            ) {
                val synced = updated.copy(
                    syncState = Playlist.SYNC_STATE_SYNCED,
                    lastSyncedAtMs = System.currentTimeMillis()
                )
                dao.upsertCachedPlaylist(synced.toCachedPlaylistEntity(effectiveServerId))
                refreshRemotePlaylistItemsIntoRoom(synced, effectiveServerId, serverUrl, token)
                return@withContext synced
            }
        }

        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = effectiveServerId,
                playlistId = updated.id,
                plexRatingKey = plexKey,
                operation = PendingPlaylistMutationEntity.OP_ADD_TRACK,
                payloadJson = JSONObject().put("trackRatingKey", addedTrackKey).toString(),
                createdAtMs = now
            )
        )
        updated
    }

    /**
     * Removes [removedTrackKey] from a playlist in Room immediately and deletes the item from
     * Plex Media Server using its cached `playlistItemID` (or queues `REMOVE_TRACK` / `REPLACE_TRACKS`
     * when offline).
     */
    suspend fun removeTrackFromPlaylist(
        updatedPlaylist: Playlist,
        removedTrackKey: String,
        serverId: String,
        serverUrl: String,
        token: String,
        isNetworkAvailable: Boolean
    ): Playlist = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        val existingRow = dao.getCachedPlaylistById(updatedPlaylist.id)
        val existingTracks = dao.getPlaylistTracks(updatedPlaylist.id)
        val removedRow = existingTracks.firstOrNull { it.trackRatingKey == removedTrackKey }
        val existingItemIdsByTrackKey = existingTracks
            .filter { it.plexPlaylistItemId.isNotBlank() }
            .associate { it.trackRatingKey to it.plexPlaylistItemId }

        val effectiveServerId = existingRow?.serverId?.ifBlank { serverId } ?: updatedPlaylist.serverId.ifBlank { serverId }
        val plexKey = existingRow?.plexRatingKey?.ifBlank { updatedPlaylist.plexRatingKey } ?: updatedPlaylist.plexRatingKey
        val isSmart = existingRow?.isSmartPlexPlaylist ?: updatedPlaylist.isSmartPlexPlaylist

        val canSyncToPlex = !updatedPlaylist.isSystemPlaylist &&
            !isSmart &&
            effectiveServerId.isNotBlank() &&
            plexKey.isNotBlank()

        val updated = updatedPlaylist.copy(
            serverId = effectiveServerId,
            plexRatingKey = plexKey,
            isSmartPlexPlaylist = isSmart,
            trackCount = updatedPlaylist.tracks.size,
            durationTotalMs = updatedPlaylist.tracks.sumOf { it.durationMs },
            thumbUrl = updatedPlaylist.tracks.firstOrNull()?.thumbUrl?.takeIf { it.isNotBlank() }
                ?: updatedPlaylist.thumbUrl,
            syncState = if (canSyncToPlex) Playlist.SYNC_STATE_PENDING_UPDATE else updatedPlaylist.syncState,
            updatedAtMs = now
        )

        persistPlaylistAndCacheTracks(
            playlist = updated,
            serverId = effectiveServerId,
            existingItemIdsByTrackKey = existingItemIdsByTrackKey,
            now = now
        )

        if (!canSyncToPlex) return@withContext updated

        val playlistItemId = removedRow?.plexPlaylistItemId.orEmpty()
        val remainingKeys = extractValidPlexTrackKeys(updated.tracks)

        if (isNetworkAvailable && serverUrl.isNotBlank() && token.isNotBlank()) {
            val remoteOk = if (playlistItemId.isNotBlank()) {
                plexClient.removeItemFromPlaylist(serverUrl, token, plexKey, playlistItemId)
            } else {
                val machineId = plexClient.getServerMachineIdentifier(serverUrl, token)
                if (machineId != null && plexClient.clearPlaylistItems(serverUrl, token, plexKey)) {
                    if (remainingKeys.isEmpty()) {
                        true
                    } else {
                        plexClient.addTracksToPlaylist(serverUrl, token, machineId, plexKey, remainingKeys)
                    }
                } else {
                    false
                }
            }
            if (remoteOk) {
                val synced = updated.copy(
                    syncState = Playlist.SYNC_STATE_SYNCED,
                    lastSyncedAtMs = System.currentTimeMillis()
                )
                dao.upsertCachedPlaylist(synced.toCachedPlaylistEntity(effectiveServerId))
                return@withContext synced
            }
        }

        if (playlistItemId.isNotBlank()) {
            dao.enqueuePlaylistMutation(
                PendingPlaylistMutationEntity(
                    serverId = effectiveServerId,
                    playlistId = updated.id,
                    plexRatingKey = plexKey,
                    operation = PendingPlaylistMutationEntity.OP_REMOVE_TRACK,
                    payloadJson = JSONObject()
                        .put("playlistItemId", playlistItemId)
                        .put("trackRatingKey", removedTrackKey)
                        .toString(),
                    createdAtMs = now
                )
            )
        } else {
            enqueueReplaceTracksMutation(updated, effectiveServerId, plexKey, remainingKeys, now)
        }
        updated
    }

    /**
     * Deletes a playlist locally in Room immediately and deletes it from Plex Media Server
     * (or marks it locally deleted + queues `DELETE` when offline).
     */
    suspend fun deletePlaylist(
        playlistId: String,
        serverId: String,
        serverUrl: String,
        token: String,
        isNetworkAvailable: Boolean
    ): Boolean = withContext(ioDispatcher) {
        val existingRow = dao.getCachedPlaylistById(playlistId)
        val plexKey = existingRow?.plexRatingKey.orEmpty()
        val effectiveServerId = existingRow?.serverId?.ifBlank { serverId } ?: serverId
        val isSystem = existingRow?.isSystemPlaylist == true

        // Clear any earlier unsent edits/adds for this playlist
        dao.deletePendingPlaylistMutationsForPlaylist(playlistId)

        if (plexKey.isBlank() || isSystem || effectiveServerId.isBlank()) {
            dao.deletePlaylistAndTracks(playlistId)
            return@withContext true
        }

        if (isNetworkAvailable && serverUrl.isNotBlank() && token.isNotBlank()) {
            val deletedRemote = plexClient.deletePlaylist(serverUrl, token, plexKey)
            if (deletedRemote) {
                dao.deletePlaylistAndTracks(playlistId)
                return@withContext true
            }
        }

        // Offline or server failure: hide immediately in Room and queue remote deletion
        dao.markCachedPlaylistDeletedLocally(playlistId, System.currentTimeMillis())
        dao.deletePlaylistTracks(playlistId)
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = effectiveServerId,
                playlistId = playlistId,
                plexRatingKey = plexKey,
                operation = PendingPlaylistMutationEntity.OP_DELETE,
                payloadJson = "{}",
                createdAtMs = System.currentTimeMillis()
            )
        )
        false
    }

    /**
     * Flushes any offline-queued playlist mutations for [serverId] to Plex Media Server in FIFO order.
     */
    suspend fun flushPendingMutations(
        serverId: String,
        serverUrl: String,
        token: String
    ): Int = withContext(ioDispatcher) {
        if (serverId.isBlank() || serverUrl.isBlank() || token.isBlank()) return@withContext 0
        syncMutex.withLock {
            flushPendingMutationsLocked(serverId, serverUrl, token)
        }
    }

    /**
     * Performs a full bidirectional playlist sync with Plex Media Server:
     * 1. Flushes queued offline local mutations to Plex first (so offline edits win).
     * 2. Pulls remote audio playlists and their ordered tracks from Plex.
     * 3. Caches full track metadata for every playlist track in Room (`indexed_tracks` + `cached_playlist_tracks`).
     * 4. Reconciles playlists deleted remotely on Plex while preserving local/AI/system playlists.
     */
    suspend fun syncPlaylistsWithPlex(
        serverId: String,
        serverUrl: String,
        token: String
    ): PlaylistSyncSummary = withContext(ioDispatcher) {
        if (serverId.isBlank() || serverUrl.isBlank() || token.isBlank()) {
            return@withContext PlaylistSyncSummary(
                success = false,
                pendingMutationsRemaining = dao.getPendingPlaylistMutationCount(),
                errorMessage = "No active Plex server configured"
            )
        }

        syncMutex.withLock {
            migrateLegacyPlaylistsIfNeeded(defaultServerId = serverId)

            val flushedCount = flushPendingMutationsLocked(serverId, serverUrl, token)

            val remotePlaylists = plexClient.getAudioPlaylists(serverUrl, token)
                ?: return@withLock PlaylistSyncSummary(
                    success = false,
                    flushedMutations = flushedCount,
                    pendingMutationsRemaining = dao.getPendingPlaylistMutationCount(),
                    errorMessage = "Plex server unreachable for playlist sync"
                )

            // Only protect playlists with active (non-failed) pending mutations OR playlists currently
            // displaying a SYNC_ERROR banner awaiting user Retry/Discard so healthy playlists never deadlock.
            val pendingForServer = dao.getAllPlaylistMutationsForServer(serverId)
            val protectedPlaylistIds = pendingForServer.map { it.playlistId }.toSet()
            val protectedPlexKeys = pendingForServer.mapNotNull { it.plexRatingKey.ifBlank { null } }.toSet()

            val now = System.currentTimeMillis()
            var pulledCount = 0
            var cachedTrackTotal = 0
            val remoteRatingKeys = HashSet<String>(remotePlaylists.size)

            for (remote in remotePlaylists) {
                remoteRatingKeys.add(remote.ratingKey)
                val existingRow = dao.getCachedPlaylistByPlexKey(serverId, remote.ratingKey)
                val localId = existingRow?.id ?: "plex_${serverId}_${remote.ratingKey}"

                if (localId in protectedPlaylistIds || remote.ratingKey in protectedPlexKeys || existingRow?.isDeletedLocally == true) {
                    continue
                }

                val remoteItems = plexClient.getPlaylistItems(serverUrl, token, remote.ratingKey)
                val resolvedTracks: List<Track>
                val trackEntities: List<CachedPlaylistTrackEntity>

                if (remoteItems != null) {
                    resolvedTracks = remoteItems.map { it.track }
                    if (resolvedTracks.isNotEmpty()) {
                        cachedTrackTotal += offlineMetadataRepository.cacheTracksMetadataForOffline(
                            tracks = resolvedTracks,
                            serverId = serverId
                        )
                    }
                    trackEntities = remoteItems.mapIndexed { idx, item ->
                        item.track.toCachedPlaylistTrackEntity(
                            playlistId = localId,
                            position = idx,
                            serverId = serverId,
                            plexPlaylistItemId = item.playlistItemId,
                            nowMs = now
                        )
                    }
                } else {
                    // If fetching items for one playlist failed transiently, preserve previously cached items
                    val prior = dao.getPlaylistTracks(localId)
                    resolvedTracks = prior.map { it.toTrackModel() }
                    trackEntities = prior
                }

                val entity = CachedPlaylistEntity(
                    id = localId,
                    serverId = serverId,
                    plexRatingKey = remote.ratingKey,
                    title = remote.title,
                    description = remote.summary.ifBlank {
                        existingRow?.description.orEmpty().ifBlank {
                            if (remote.isSmart) "Smart playlist synced from Plex" else "Synced from Plex Media Server"
                        }
                    },
                    trackCount = if (resolvedTracks.isNotEmpty()) resolvedTracks.size else remote.leafCount,
                    durationTotalMs = if (resolvedTracks.isNotEmpty()) {
                        resolvedTracks.sumOf { it.durationMs }
                    } else {
                        remote.durationMs
                    },
                    thumbUrl = remote.thumbUrl.ifBlank { resolvedTracks.firstOrNull()?.thumbUrl.orEmpty() },
                    isAiGenerated = existingRow?.isAiGenerated ?: false,
                    isSystemPlaylist = false,
                    isSmartPlexPlaylist = remote.isSmart,
                    aiPrompt = existingRow?.aiPrompt.orEmpty(),
                    aiProviderLabel = existingRow?.aiProviderLabel.orEmpty(),
                    syncState = Playlist.SYNC_STATE_SYNCED,
                    isDeletedLocally = false,
                    updatedAtMs = remote.updatedAtMs.takeIf { it > 0L } ?: now,
                    lastSyncedAtMs = now
                )
                dao.upsertPlaylistWithTracks(entity, trackEntities)
                pulledCount++
            }

            // Reconcile remote playlists deleted on Plex Media Server
            val allServerCached = dao.getVisiblePlaylistsForServer(serverId)
            for (cached in allServerCached) {
                if (cached.serverId == serverId &&
                    cached.plexRatingKey.isNotBlank() &&
                    !cached.isSystemPlaylist &&
                    cached.id !in protectedPlaylistIds &&
                    cached.plexRatingKey !in protectedPlexKeys &&
                    cached.plexRatingKey !in remoteRatingKeys
                ) {
                    dao.deletePlaylistAndTracks(cached.id)
                }
            }

            PlaylistSyncSummary(
                success = true,
                pulledPlaylists = pulledCount,
                cachedTracksCount = cachedTrackTotal,
                flushedMutations = flushedCount,
                pendingMutationsRemaining = dao.getPendingPlaylistMutationCount()
            )
        }
    }

    /**
     * Re-queues failed offline mutations for [playlistId] with reset retry counters and triggers
     * an immediate synchronization pass with Plex Media Server.
     */
    suspend fun retryFailedPlaylistSync(
        playlistId: String,
        serverId: String,
        serverUrl: String,
        token: String
    ): PlaylistSyncSummary = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        dao.resetFailedMutationsForPlaylist(playlistId)
        val existing = dao.getCachedPlaylistById(playlistId)
        if (existing != null) {
            val nextState = if (existing.plexRatingKey.isBlank()) {
                Playlist.SYNC_STATE_PENDING_UPLOAD
            } else {
                Playlist.SYNC_STATE_PENDING_UPDATE
            }
            dao.updateCachedPlaylistSyncStatus(
                playlistId = playlistId,
                syncState = nextState,
                syncErrorMessage = "",
                updatedAtMs = now
            )
        }
        syncPlaylistsWithPlex(serverId = serverId, serverUrl = serverUrl, token = token)
    }

    /**
     * Discards failed offline mutations for [playlistId], clears the `SYNC_ERROR` state, and
     * reconciles the playlist from Plex Media Server (if linked) or restores local-only status.
     */
    suspend fun discardFailedPlaylistChanges(
        playlistId: String,
        serverId: String,
        serverUrl: String,
        token: String,
        isNetworkAvailable: Boolean = true
    ): PlaylistSyncSummary = withContext(ioDispatcher) {
        val now = System.currentTimeMillis()
        val existing = dao.getCachedPlaylistById(playlistId)
        dao.deletePendingPlaylistMutationsForPlaylist(playlistId)
        if (existing != null) {
            when {
                existing.isDeletedLocally -> {
                    dao.deletePlaylistAndTracks(playlistId)
                }
                existing.plexRatingKey.isBlank() -> {
                    dao.updateCachedPlaylistSyncStatus(
                        playlistId = playlistId,
                        syncState = Playlist.SYNC_STATE_LOCAL,
                        syncErrorMessage = "",
                        updatedAtMs = now
                    )
                }
                else -> {
                    dao.updateCachedPlaylistSyncStatus(
                        playlistId = playlistId,
                        syncState = Playlist.SYNC_STATE_SYNCED,
                        syncErrorMessage = "",
                        updatedAtMs = now
                    )
                }
            }
        }
        if (isNetworkAvailable && serverId.isNotBlank() && serverUrl.isNotBlank() && token.isNotBlank()) {
            syncPlaylistsWithPlex(serverId = serverId, serverUrl = serverUrl, token = token)
        } else {
            PlaylistSyncSummary(
                success = true,
                pendingMutationsRemaining = dao.getPendingPlaylistMutationCount()
            )
        }
    }

    /**
     * Rewrites stale Plex server origins and tokens in cached playlists and cached playlist tracks
     * whenever the active Plex server heals its route (LAN <-> WAN/Relay) or refreshes its token.
     */
    suspend fun healCachedPlaylistUrls(
        serverId: String,
        newServerUrl: String,
        newToken: String
    ): Int = withContext(ioDispatcher) {
        val cleanBase = PlexApiClient.normalizeServerUrl(newServerUrl)
        val cleanToken = newToken.trim()
        if (serverId.isBlank() || cleanBase.isBlank()) return@withContext 0

        var updatedCount = 0
        val playlists = dao.getCachedPlaylistsForServer(serverId)
        for (pl in playlists) {
            val healedThumb = rewritePlexUrlOriginAndToken(pl.thumbUrl, cleanBase, cleanToken)
            if (healedThumb != pl.thumbUrl) {
                dao.updateCachedPlaylistThumbUrl(pl.id, healedThumb)
                updatedCount++
            }
        }

        val tracks = dao.getCachedPlaylistTracksForServer(serverId)
        for (tr in tracks) {
            val healedStream = rewritePlexUrlOriginAndToken(tr.streamUrl, cleanBase, cleanToken)
            val healedThumb = rewritePlexUrlOriginAndToken(tr.thumbUrl, cleanBase, cleanToken)
            val healedArtistThumb = rewritePlexUrlOriginAndToken(tr.artistThumbUrl, cleanBase, cleanToken)
            if (healedStream != tr.streamUrl || healedThumb != tr.thumbUrl || healedArtistThumb != tr.artistThumbUrl) {
                dao.updateCachedPlaylistTrackUrls(
                    playlistId = tr.playlistId,
                    position = tr.position,
                    streamUrl = healedStream,
                    thumbUrl = healedThumb,
                    artistThumbUrl = healedArtistThumb
                )
                updatedCount++
            }
        }
        updatedCount
    }

    private suspend fun flushPendingMutationsLocked(
        serverId: String,
        serverUrl: String,
        token: String
    ): Int {
        val pending = dao.getPendingPlaylistMutationsForServer(serverId)
        if (pending.isEmpty()) return 0

        var machineId: String? = null
        suspend fun resolveMachineId(): String? {
            if (machineId == null) {
                machineId = plexClient.getServerMachineIdentifier(serverUrl, token)
            }
            return machineId
        }

        val resolvedPlexKeyByPlaylistId = HashMap<String, String>()
        var flushed = 0

        for (mutation in pending) {
            plexClient.consumeLastPlaylistHttpStatusCode()
            val payload = runCatching { JSONObject(mutation.payloadJson) }.getOrDefault(JSONObject())
            val cachedPlaylist = dao.getCachedPlaylistById(mutation.playlistId)
            val effectivePlexKey = resolvedPlexKeyByPlaylistId[mutation.playlistId]
                ?: mutation.plexRatingKey.ifBlank { cachedPlaylist?.plexRatingKey.orEmpty() }

            val succeeded = when (mutation.operation) {
                PendingPlaylistMutationEntity.OP_CREATE -> {
                    val title = payload.optString("title", cachedPlaylist?.title.orEmpty()).trim()
                    val summary = payload.optString("summary", cachedPlaylist?.description.orEmpty()).trim()
                    val keys = payload.optStringList("trackRatingKeys")
                        .ifEmpty {
                            dao.getPlaylistTracks(mutation.playlistId)
                                .map { it.trackRatingKey }
                                .filter { it.isNumericPlexKey() }
                        }
                    if (title.isBlank() || keys.isEmpty()) {
                        true // Nothing valid to upload; drop stale mutation
                    } else {
                        val mId = resolveMachineId()
                        val created = if (mId != null) {
                            plexClient.createAudioPlaylist(
                                serverUrl = serverUrl,
                                token = token,
                                machineIdentifier = mId,
                                title = title,
                                trackRatingKeys = keys,
                                summary = summary
                            )
                        } else {
                            null
                        }
                        if (created != null) {
                            resolvedPlexKeyByPlaylistId[mutation.playlistId] = created.ratingKey
                            dao.updatePendingPlaylistMutationPlexKey(mutation.playlistId, created.ratingKey)
                            if (cachedPlaylist != null) {
                                dao.upsertCachedPlaylist(
                                    cachedPlaylist.copy(
                                        plexRatingKey = created.ratingKey,
                                        syncState = Playlist.SYNC_STATE_SYNCED,
                                        syncErrorMessage = "",
                                        lastSyncedAtMs = System.currentTimeMillis()
                                    )
                                )
                            }
                            true
                        } else {
                            false
                        }
                    }
                }

                PendingPlaylistMutationEntity.OP_UPDATE_META -> {
                    if (effectivePlexKey.isBlank()) {
                        cachedPlaylist == null
                    } else {
                        val title = payload.optString("title", cachedPlaylist?.title.orEmpty())
                        val summary = payload.optString("summary", cachedPlaylist?.description.orEmpty())
                        val ok = plexClient.updatePlaylistMetadata(serverUrl, token, effectivePlexKey, title, summary)
                        if (ok && cachedPlaylist != null) {
                            dao.upsertCachedPlaylist(
                                cachedPlaylist.copy(
                                    plexRatingKey = effectivePlexKey,
                                    syncState = Playlist.SYNC_STATE_SYNCED,
                                    syncErrorMessage = "",
                                    lastSyncedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                        ok
                    }
                }

                PendingPlaylistMutationEntity.OP_ADD_TRACK -> {
                    val trackKey = payload.optString("trackRatingKey", "").trim()
                    if (effectivePlexKey.isBlank() || !trackKey.isNumericPlexKey()) {
                        cachedPlaylist == null || !trackKey.isNumericPlexKey()
                    } else {
                        val mId = resolveMachineId()
                        val ok = if (mId != null) {
                            plexClient.addTracksToPlaylist(
                                serverUrl = serverUrl,
                                token = token,
                                machineIdentifier = mId,
                                playlistRatingKey = effectivePlexKey,
                                trackRatingKeys = listOf(trackKey)
                            )
                        } else {
                            false
                        }
                        if (ok && cachedPlaylist != null) {
                            dao.upsertCachedPlaylist(
                                cachedPlaylist.copy(
                                    plexRatingKey = effectivePlexKey,
                                    syncState = Playlist.SYNC_STATE_SYNCED,
                                    syncErrorMessage = "",
                                    lastSyncedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                        ok
                    }
                }

                PendingPlaylistMutationEntity.OP_REMOVE_TRACK -> {
                    val itemId = payload.optString("playlistItemId", "").trim()
                    if (effectivePlexKey.isBlank()) {
                        cachedPlaylist == null
                    } else if (itemId.isNotBlank()) {
                        val ok = plexClient.removeItemFromPlaylist(serverUrl, token, effectivePlexKey, itemId)
                        if (ok && cachedPlaylist != null) {
                            dao.upsertCachedPlaylist(
                                cachedPlaylist.copy(
                                    plexRatingKey = effectivePlexKey,
                                    syncState = Playlist.SYNC_STATE_SYNCED,
                                    syncErrorMessage = "",
                                    lastSyncedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                        ok
                    } else {
                        true
                    }
                }

                PendingPlaylistMutationEntity.OP_REPLACE_TRACKS -> {
                    if (effectivePlexKey.isBlank()) {
                        cachedPlaylist == null
                    } else {
                        val keys = payload.optStringList("trackRatingKeys")
                            .filter { it.isNumericPlexKey() }
                        val mId = resolveMachineId()
                        val ok = if (mId != null && plexClient.clearPlaylistItems(serverUrl, token, effectivePlexKey)) {
                            if (keys.isEmpty()) {
                                true
                            } else {
                                plexClient.addTracksToPlaylist(serverUrl, token, mId, effectivePlexKey, keys)
                            }
                        } else {
                            false
                        }
                        if (ok && cachedPlaylist != null) {
                            dao.upsertCachedPlaylist(
                                cachedPlaylist.copy(
                                    plexRatingKey = effectivePlexKey,
                                    syncState = Playlist.SYNC_STATE_SYNCED,
                                    syncErrorMessage = "",
                                    lastSyncedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                        ok
                    }
                }

                PendingPlaylistMutationEntity.OP_DELETE -> {
                    if (effectivePlexKey.isBlank()) {
                        dao.deletePlaylistAndTracks(mutation.playlistId)
                        true
                    } else {
                        val ok = plexClient.deletePlaylist(serverUrl, token, effectivePlexKey)
                        if (ok) {
                            dao.deletePlaylistAndTracks(mutation.playlistId)
                        }
                        ok
                    }
                }

                else -> true
            }

            if (succeeded) {
                dao.deletePendingPlaylistMutation(mutation.id)
                flushed++
            } else {
                val httpStatus = plexClient.consumeLastPlaylistHttpStatusCode()
                val nextRetries = mutation.retryCount + 1
                val isPermanent = isPermanentHttpRejection(httpStatus)
                val exceededCap = nextRetries >= PendingPlaylistMutationEntity.MAX_RETRY_ATTEMPTS
                val isTerminalFailure = isPermanent || exceededCap
                val errorReason = buildSyncFailureMessage(httpStatus, nextRetries, isPermanent)
                dao.recordPendingPlaylistMutationFailure(
                    id = mutation.id,
                    retryCount = nextRetries,
                    lastError = errorReason,
                    isFailed = isTerminalFailure
                )
                if (isTerminalFailure && cachedPlaylist != null) {
                    dao.updateCachedPlaylistSyncStatus(
                        playlistId = mutation.playlistId,
                        syncState = Playlist.SYNC_STATE_ERROR,
                        syncErrorMessage = errorReason,
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
            }
        }

        return flushed
    }

    companion object {
        internal fun isPermanentHttpRejection(httpStatusCode: Int): Boolean {
            return httpStatusCode in 400..499 && httpStatusCode != 408 && httpStatusCode != 429
        }

        internal fun buildSyncFailureMessage(
            httpStatusCode: Int,
            retryCount: Int,
            isPermanent: Boolean
        ): String {
            return when {
                httpStatusCode == 404 -> "Playlist or track missing on Plex (HTTP 404)"
                httpStatusCode == 401 || httpStatusCode == 403 -> "Plex rejected playlist update (HTTP $httpStatusCode)"
                isPermanent -> "Plex rejected playlist change (HTTP $httpStatusCode)"
                retryCount >= PendingPlaylistMutationEntity.MAX_RETRY_ATTEMPTS ->
                    "Sync failed after ${PendingPlaylistMutationEntity.MAX_RETRY_ATTEMPTS} attempts"
                else -> "Temporary sync error (attempt $retryCount/${PendingPlaylistMutationEntity.MAX_RETRY_ATTEMPTS})"
            }
        }

        internal fun rewritePlexUrlOriginAndToken(
            rawUrl: String,
            newCleanBaseUrl: String,
            newToken: String
        ): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty() || newCleanBaseUrl.isBlank()) return rawUrl
            if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return rawUrl
            val looksLikePlexUrl = trimmed.contains("X-Plex-Token=", ignoreCase = true) ||
                trimmed.contains("/library/", ignoreCase = true) ||
                trimmed.contains("/photo/:/transcode", ignoreCase = true) ||
                trimmed.contains("/music/:/transcode", ignoreCase = true) ||
                trimmed.contains("/playlists/", ignoreCase = true)
            if (!looksLikePlexUrl) return rawUrl

            val schemeEnd = trimmed.indexOf("://")
            if (schemeEnd < 0) return rawUrl
            val pathStart = trimmed.indexOf('/', schemeEnd + 3)
            if (pathStart < 0) return rawUrl

            val pathAndQuery = trimmed.substring(pathStart)
            val rebased = newCleanBaseUrl.trimEnd('/') + pathAndQuery
            if (newToken.isBlank()) return rebased

            return if (rebased.contains("X-Plex-Token=", ignoreCase = true)) {
                rebased.replace(
                    Regex("(?i)(X-Plex-Token=)[^&#]*"),
                    "$1$newToken"
                )
            } else {
                val sep = if (rebased.contains('?')) '&' else '?'
                "$rebased${sep}X-Plex-Token=$newToken"
            }
        }
    }

    private suspend fun attemptCreateOnPlex(
        localPlaylist: Playlist,
        serverId: String,
        serverUrl: String,
        token: String,
        trackKeys: List<String>
    ): Playlist? {
        val machineId = plexClient.getServerMachineIdentifier(serverUrl, token) ?: return null
        val created = plexClient.createAudioPlaylist(
            serverUrl = serverUrl,
            token = token,
            machineIdentifier = machineId,
            title = localPlaylist.title,
            trackRatingKeys = trackKeys,
            summary = localPlaylist.description
        ) ?: return null

        val synced = localPlaylist.copy(
            plexRatingKey = created.ratingKey,
            thumbUrl = created.thumbUrl.ifBlank { localPlaylist.thumbUrl },
            syncState = Playlist.SYNC_STATE_SYNCED,
            lastSyncedAtMs = System.currentTimeMillis()
        )
        dao.upsertCachedPlaylist(synced.toCachedPlaylistEntity(serverId))
        refreshRemotePlaylistItemsIntoRoom(synced, serverId, serverUrl, token)
        return synced
    }

    private suspend fun refreshRemotePlaylistItemsIntoRoom(
        playlist: Playlist,
        serverId: String,
        serverUrl: String,
        token: String
    ) {
        if (playlist.plexRatingKey.isBlank()) return
        val remoteItems = plexClient.getPlaylistItems(serverUrl, token, playlist.plexRatingKey) ?: return
        val now = System.currentTimeMillis()
        val entities = remoteItems.mapIndexed { idx, item ->
            item.track.toCachedPlaylistTrackEntity(
                playlistId = playlist.id,
                position = idx,
                serverId = serverId,
                plexPlaylistItemId = item.playlistItemId,
                nowMs = now
            )
        }
        dao.upsertPlaylistWithTracks(playlist.toCachedPlaylistEntity(serverId), entities)
        val tracks = remoteItems.map { it.track }
        if (tracks.isNotEmpty()) {
            offlineMetadataRepository.cacheTracksMetadataForOffline(tracks, serverId)
        }
    }

    private suspend fun persistPlaylistAndCacheTracks(
        playlist: Playlist,
        serverId: String,
        existingItemIdsByTrackKey: Map<String, String> = emptyMap(),
        now: Long
    ) {
        val trackEntities = playlist.tracks.mapIndexed { idx, track ->
            val key = track.ratingKey.ifBlank { track.id }
            track.toCachedPlaylistTrackEntity(
                playlistId = playlist.id,
                position = idx,
                serverId = serverId,
                plexPlaylistItemId = existingItemIdsByTrackKey[key].orEmpty(),
                nowMs = now
            )
        }
        dao.upsertPlaylistWithTracks(
            playlist = playlist.toCachedPlaylistEntity(fallbackServerId = serverId),
            tracks = trackEntities
        )
        if (playlist.tracks.isNotEmpty()) {
            offlineMetadataRepository.cacheTracksMetadataForOffline(
                tracks = playlist.tracks,
                serverId = serverId.ifBlank { "local" }
            )
        }
    }

    private suspend fun enqueueCreateMutation(
        playlist: Playlist,
        serverId: String,
        trackKeys: List<String>,
        now: Long
    ) {
        val payload = JSONObject()
            .put("title", playlist.title)
            .put("summary", playlist.description)
            .put("trackRatingKeys", JSONArray(trackKeys))
            .toString()
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = serverId,
                playlistId = playlist.id,
                plexRatingKey = "",
                operation = PendingPlaylistMutationEntity.OP_CREATE,
                payloadJson = payload,
                createdAtMs = now
            )
        )
    }

    private suspend fun enqueueUpdateMetaMutation(
        playlist: Playlist,
        serverId: String,
        plexKey: String,
        now: Long
    ) {
        val payload = JSONObject()
            .put("title", playlist.title)
            .put("summary", playlist.description)
            .toString()
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = serverId,
                playlistId = playlist.id,
                plexRatingKey = plexKey,
                operation = PendingPlaylistMutationEntity.OP_UPDATE_META,
                payloadJson = payload,
                createdAtMs = now
            )
        )
    }

    private suspend fun enqueueReplaceTracksMutation(
        playlist: Playlist,
        serverId: String,
        plexKey: String,
        trackKeys: List<String>,
        now: Long
    ) {
        val payload = JSONObject()
            .put("trackRatingKeys", JSONArray(trackKeys))
            .toString()
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = serverId,
                playlistId = playlist.id,
                plexRatingKey = plexKey,
                operation = PendingPlaylistMutationEntity.OP_REPLACE_TRACKS,
                payloadJson = payload,
                createdAtMs = now
            )
        )
    }

    private fun extractValidPlexTrackKeys(tracks: List<Track>): List<String> {
        return tracks
            .map { it.ratingKey.ifBlank { it.id }.trim() }
            .filter { it.isNumericPlexKey() }
            .distinct()
    }

    private fun String.isNumericPlexKey(): Boolean = isNotBlank() && all(Char::isDigit)

    private fun JSONObject.optStringList(key: String): List<String> {
        val arr = optJSONArray(key) ?: return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.optString(i, "").trim()
            if (v.isNotBlank()) out.add(v)
        }
        return out
    }
}
