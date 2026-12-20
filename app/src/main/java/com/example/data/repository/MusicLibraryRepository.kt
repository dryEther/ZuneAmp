package com.example.data.repository

import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.PlexDao
import com.example.data.local.PlexServerEntity
import com.example.data.local.toIndexedEntity
import com.example.data.player.PlexAudioCacheManager
import com.example.model.Album
import com.example.model.Artist
import com.example.model.PlexAccount
import com.example.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Summary of exclusive keys and server origins purged when a Plex server is disconnected,
 * so callers can delete matching audio, download, artwork, and UI caches without disturbing
 * any other connected servers.
 */
data class ServerCachePurgeResult(
    val removedServerId: String,
    val exclusiveRemovedTrackKeys: Set<String>,
    val exclusiveRemovedAlbumKeys: Set<String>,
    val exclusiveRemovedArtistKeys: Set<String>,
    val exclusiveRemovedOrigins: Set<String>,
    val remainingOrigins: Set<String>,
    val noServersRemaining: Boolean
)

/**
 * Clean Architecture Repository providing isolated Room Database persistence
 * for music library metadata (tracks, albums, artists, servers).
 *
 * Guarantees Multi-Server Cache Preservation:
 * - Each indexed track, album, and artist is keyed by `(serverId, ratingKey)`.
 * - Switching between servers (`switchActiveServer`) retains all previously indexed
 *   media across servers in SQLite without wiping or overwriting.
 * - Library data for a server is only deleted when explicitly requested via `deleteServer`.
 */
class MusicLibraryRepository(
    private val plexDao: PlexDao,
    private val libraryCacheManager: com.example.data.local.LibraryCacheManager? = null
) {

    // ==========================================
    // Reactive Library Streams (Flow)
    // ==========================================

    /**
     * Observes the track list for the specified server, optionally filtered by library sections.
     * Preserves alphabetical sort order.
     */
    fun getTracksForServer(
        serverId: String,
        sectionIds: List<String> = emptyList(),
        limit: Int = 10000
    ): Flow<List<Track>> {
        val flow = if (sectionIds.isEmpty()) {
            plexDao.getTracksForServerFlow(serverId, limit)
        } else {
            plexDao.getTracksForSectionsFlow(serverId, sectionIds, limit)
        }
        return flow
            .map { list -> list.map { it.toModel() } }
            .flowOn(Dispatchers.IO)
    }

    /**
     * Observes the album collection for the specified server, optionally filtered by library sections.
     */
    fun getAlbumsForServer(
        serverId: String,
        sectionIds: List<String> = emptyList(),
        limit: Int = 5000
    ): Flow<List<Album>> {
        val flow = if (sectionIds.isEmpty()) {
            plexDao.getAlbumsForServerFlow(serverId, limit)
        } else {
            plexDao.getAlbumsForSectionsFlow(serverId, sectionIds, limit)
        }
        return flow
            .map { list -> list.map { it.toModel() } }
            .flowOn(Dispatchers.IO)
    }

    /**
     * Observes the artist roster for the specified server, optionally filtered by library sections.
     */
    fun getArtistsForServer(
        serverId: String,
        sectionIds: List<String> = emptyList(),
        limit: Int = 5000
    ): Flow<List<Artist>> {
        val flow = if (sectionIds.isEmpty()) {
            plexDao.getArtistsForServerFlow(serverId, limit)
        } else {
            plexDao.getArtistsForSectionsFlow(serverId, sectionIds, limit)
        }
        return flow
            .map { list -> list.map { it.toModel() } }
            .flowOn(Dispatchers.IO)
    }

    /**
     * Observes tracks belonging to a specific album on a given server.
     */
    fun getTracksForAlbum(
        serverId: String,
        albumRatingKey: String,
        albumTitle: String
    ): Flow<List<Track>> {
        return plexDao.getTracksForAlbumFlow(serverId, albumRatingKey, albumTitle)
            .map { list -> list.map { it.toModel() } }
            .flowOn(Dispatchers.IO)
    }

    /**
     * Observes all tracks credited to a specific artist on a given server.
     */
    fun getTracksForArtist(
        serverId: String,
        artistName: String
    ): Flow<List<Track>> {
        return plexDao.getTracksForArtistFlow(serverId, artistName)
            .map { list -> list.map { it.toModel() } }
            .flowOn(Dispatchers.IO)
    }

    /**
     * Observes all albums by an artist on a given server.
     */
    fun getAlbumsForArtist(
        serverId: String,
        artistName: String
    ): Flow<List<Album>> {
        return plexDao.getAlbumsForArtistFlow(serverId, artistName)
            .map { list -> list.map { it.toModel() } }
            .flowOn(Dispatchers.IO)
    }

    /**
     * Observes recently added albums for a server, ordered by date added descending.
     */
    fun getRecentlyAddedAlbums(
        serverId: String,
        sectionIds: List<String> = emptyList(),
        limit: Int = 60
    ): Flow<List<Album>> {
        val flow = if (sectionIds.isEmpty()) {
            plexDao.getRecentlyAddedAlbumsForServerFlow(serverId, limit)
        } else {
            plexDao.getRecentlyAddedAlbumsFlow(serverId, sectionIds, limit)
        }
        return flow
            .map { list -> list.map { it.toModel() } }
            .flowOn(Dispatchers.IO)
    }

    // ==========================================
    // Multi-Server Management Streams
    // ==========================================

    /**
     * Observes all registered Plex servers with their respective cached track counts.
     */
    fun getAllServers(): Flow<List<PlexAccount>> {
        return plexDao.getAllServersFlow()
            .map { entities ->
                entities.map { entity ->
                    val count = plexDao.getTrackCountForServer(entity.id)
                    entity.toAccount(count)
                }
            }
            .flowOn(Dispatchers.IO)
    }

    /**
     * Observes the currently active server.
     */
    fun getActiveServer(): Flow<PlexAccount?> {
        return plexDao.getActiveServerFlow()
            .map { entity ->
                entity?.let {
                    val count = plexDao.getTrackCountForServer(it.id)
                    it.toAccount(count)
                }
            }
            .flowOn(Dispatchers.IO)
    }

    // ==========================================
    // Caching & Persistence Mutations (Suspend)
    // ==========================================

    /**
     * Persists a batch of tracks into the Room database under the specified [serverId].
     * Never overwrites or purges tracks from other servers.
     */
    suspend fun cacheTracks(
        serverId: String,
        tracks: List<Track>,
        sectionId: String = "1"
    ) = withContext(Dispatchers.IO) {
        if (serverId.isBlank() || tracks.isEmpty()) return@withContext
        val entities = tracks.map { it.toIndexedEntity(serverId = serverId, sectionId = sectionId) }
        plexDao.upsertIndexedTracks(entities)
        libraryCacheManager?.putTrackMetadataBatch(tracks)
    }

    /**
     * Resolves a single track's metadata with O(1) LRU disk/memory caching via [LibraryCacheManager],
     * falling back to Room SQLite (`indexed_tracks`) and promoting the entry on hit.
     */
    suspend fun getTrackMetadataLru(ratingKey: String): Track? = withContext(Dispatchers.IO) {
        val key = ratingKey.trim()
        if (key.isBlank()) return@withContext null
        libraryCacheManager?.getTrackMetadata(key)?.let { return@withContext it }
        val entity = plexDao.getIndexedTrackByKey(key) ?: return@withContext null
        val model = entity.toModel()
        libraryCacheManager?.putTrackMetadata(model)
        model
    }

    /**
     * Persists a batch of albums into the Room database under the specified [serverId].
     * Never overwrites or purges albums from other servers.
     */
    suspend fun cacheAlbums(
        serverId: String,
        albums: List<Album>,
        sectionId: String = "1"
    ) = withContext(Dispatchers.IO) {
        if (serverId.isBlank() || albums.isEmpty()) return@withContext
        val entities = albums.map { it.toIndexedEntity(serverId = serverId, sectionId = sectionId) }
        plexDao.upsertIndexedAlbums(entities)
    }

    /**
     * Persists a batch of artists into the Room database under the specified [serverId].
     * Never overwrites or purges artists from other servers.
     */
    suspend fun cacheArtists(
        serverId: String,
        artists: List<Artist>,
        sectionId: String = "1"
    ) = withContext(Dispatchers.IO) {
        if (serverId.isBlank() || artists.isEmpty()) return@withContext
        val entities = artists.map { it.toIndexedEntity(serverId = serverId, sectionId = sectionId) }
        plexDao.upsertIndexedArtists(entities)
    }

    /**
     * Automatically derives and inserts missing album records directly from indexed tracks.
     */
    suspend fun synthesizeMissingAlbumsFromTracks(serverId: String) = withContext(Dispatchers.IO) {
        if (serverId.isBlank()) return@withContext
        plexDao.backfillAlbumsFromTracks(serverId)
    }

    /**
     * Automatically derives and inserts missing artist records directly from indexed tracks.
     */
    suspend fun synthesizeMissingArtistsFromTracks(serverId: String) = withContext(Dispatchers.IO) {
        if (serverId.isBlank()) return@withContext
        plexDao.backfillArtistsFromTracks(serverId)
    }

    /**
     * Fetches snapshot of indexed track count for a given server.
     */
    suspend fun getTrackCountForServer(serverId: String): Int = withContext(Dispatchers.IO) {
        plexDao.getTrackCountForServer(serverId)
    }

    /**
     * Fetches snapshot of indexed album count for a given server.
     */
    suspend fun getAlbumCountForServer(serverId: String): Int = withContext(Dispatchers.IO) {
        plexDao.getAlbumsCountForServer(serverId)
    }

    /**
     * Fetches snapshot of indexed artist count for a given server.
     */
    suspend fun getArtistCountForServer(serverId: String): Int = withContext(Dispatchers.IO) {
        plexDao.getArtistsCountForServer(serverId)
    }

    /**
     * Loads a page of tracks for the given server (useful for delta synchronization).
     */
    suspend fun getTracksPage(
        serverId: String,
        limit: Int,
        offset: Int,
        sectionIds: List<String> = emptyList()
    ): List<Track> = withContext(Dispatchers.IO) {
        val entities = if (sectionIds.isEmpty()) {
            plexDao.getTracksDeltaForServer(serverId, limit, offset)
        } else {
            plexDao.getTracksDelta(serverId, sectionIds, limit, offset)
        }
        entities.map { it.toModel() }
    }

    /**
     * Loads a page of albums for the given server.
     */
    suspend fun getAlbumsPage(
        serverId: String,
        limit: Int,
        offset: Int,
        sectionIds: List<String> = emptyList()
    ): List<Album> = withContext(Dispatchers.IO) {
        val entities = if (sectionIds.isEmpty()) {
            plexDao.getAlbumsDeltaForServer(serverId, limit, offset)
        } else {
            plexDao.getAlbumsDelta(serverId, sectionIds, limit, offset)
        }
        entities.map { it.toModel() }
    }

    /**
     * Loads a page of artists for the given server.
     */
    suspend fun getArtistsPage(
        serverId: String,
        limit: Int,
        offset: Int,
        sectionIds: List<String> = emptyList()
    ): List<Artist> = withContext(Dispatchers.IO) {
        val entities = if (sectionIds.isEmpty()) {
            plexDao.getArtistsDeltaForServer(serverId, limit, offset)
        } else {
            plexDao.getArtistsDelta(serverId, sectionIds, limit, offset)
        }
        entities.map { it.toModel() }
    }

    // ==========================================
    // Multi-Server Cache Switching & Isolation
    // ==========================================

    /**
     * Switches the active server to [serverId].
     * CRITICAL: Preserves all metadata cached for all other servers.
     */
    suspend fun switchActiveServer(serverId: String) = withContext(Dispatchers.IO) {
        plexDao.setActiveServer(serverId)
    }

    /**
     * Saves or updates a Plex server definition in the database.
     */
    suspend fun saveServer(server: PlexServerEntity) = withContext(Dispatchers.IO) {
        plexDao.upsertServer(server)
    }

    /**
     * Clears cached library data ONLY for a specific server (e.g., when forced refresh is requested).
     * Does NOT touch any other server's cache.
     */
    suspend fun clearCacheForServer(serverId: String) = withContext(Dispatchers.IO) {
        if (serverId.isBlank()) return@withContext
        plexDao.clearTracksForServer(serverId)
        plexDao.clearAlbumsForServer(serverId)
        plexDao.clearArtistsForServer(serverId)
    }

    /**
     * Completely removes a server and its cached music library from Room SQLite and the disk LRU
     * metadata cache. When other servers remain connected, only data exclusive to [serverId] is
     * deleted so remaining servers and their caches continue working normally.
     */
    suspend fun deleteServer(serverId: String) {
        deleteServerAndPurgeCache(serverId)
    }

    /**
     * Removes [serverId] and surgically purges all Room tables and disk LRU metadata entries
     * belonging to it, returning a [ServerCachePurgeResult] describing exclusive keys/origins
     * so audio/download/artwork/UI layers can complete cleanup without affecting remaining servers.
     */
    suspend fun deleteServerAndPurgeCache(
        serverId: String,
        removedServerUrls: List<String> = emptyList(),
        remainingServerUrls: List<String> = emptyList()
    ): ServerCachePurgeResult = withContext(Dispatchers.IO) {
        if (serverId.isBlank()) {
            return@withContext ServerCachePurgeResult(
                removedServerId = serverId,
                exclusiveRemovedTrackKeys = emptySet(),
                exclusiveRemovedAlbumKeys = emptySet(),
                exclusiveRemovedArtistKeys = emptySet(),
                exclusiveRemovedOrigins = emptySet(),
                remainingOrigins = emptySet(),
                noServersRemaining = false
            )
        }

        val serverEntity = plexDao.getServerById(serverId)
        val otherServers = plexDao.getAllServers().filter { it.id != serverId }

        fun normalizeOrigin(rawUrl: String): String =
            PlexAudioCacheManager.extractServerOrigin(rawUrl).trim().trimEnd('/').lowercase()

        val removedOrigins = (listOfNotNull(serverEntity?.serverUrl) + removedServerUrls)
            .map(::normalizeOrigin)
            .filter { it.isNotBlank() }
            .toSet()
        val remainingOrigins = (otherServers.map { it.serverUrl } + remainingServerUrls)
            .map(::normalizeOrigin)
            .filter { it.isNotBlank() }
            .toSet()
        val exclusiveRemovedOrigins = removedOrigins - remainingOrigins

        // Snapshot keys BEFORE deleting server-scoped tables
        val removedTrackKeys = (
            plexDao.getTrackRatingKeysForServer(serverId) +
                plexDao.getCachedRecentlyPlayedRatingKeysForServer(serverId) +
                plexDao.getCachedPlaylistTrackRatingKeysForServer(serverId)
            ).filter { it.isNotBlank() }.toSet()
        val removedAlbumKeys = plexDao.getAlbumRatingKeysForServer(serverId)
            .filter { it.isNotBlank() }
            .toSet()
        val removedArtistKeys = plexDao.getArtistRatingKeysForServer(serverId)
            .filter { it.isNotBlank() }
            .toSet()

        val remainingTrackKeys = (
            plexDao.getTrackRatingKeysExcludingServer(serverId) +
                plexDao.getCachedRecentlyPlayedRatingKeysExcludingServer(serverId) +
                plexDao.getCachedPlaylistTrackRatingKeysExcludingServer(serverId)
            ).filter { it.isNotBlank() }.toSet()
        val remainingAlbumKeys = plexDao.getAlbumRatingKeysExcludingServer(serverId)
            .filter { it.isNotBlank() }
            .toSet()
        val remainingArtistKeys = plexDao.getArtistRatingKeysExcludingServer(serverId)
            .filter { it.isNotBlank() }
            .toSet()

        val noServersRemaining = otherServers.isEmpty() &&
            remainingTrackKeys.isEmpty() &&
            remainingAlbumKeys.isEmpty() &&
            remainingArtistKeys.isEmpty()

        val exclusiveRemovedTrackKeys = if (noServersRemaining) {
            removedTrackKeys
        } else {
            removedTrackKeys - remainingTrackKeys
        }
        val exclusiveRemovedAlbumKeys = if (noServersRemaining) {
            removedAlbumKeys
        } else {
            removedAlbumKeys - remainingAlbumKeys
        }
        val exclusiveRemovedArtistKeys = if (noServersRemaining) {
            removedArtistKeys
        } else {
            removedArtistKeys - remainingArtistKeys
        }

        // Always delete server-scoped tables
        clearCacheForServer(serverId)
        plexDao.clearPlaylistsForServer(serverId)
        plexDao.clearCachedRecentlyPlayedForServer(serverId)

        if (noServersRemaining) {
            plexDao.clearCachedRecentlyPlayed()
            plexDao.clearHistory()
            plexDao.clearAllFavorites()
            plexDao.clearAllPinnedItems()
            plexDao.clearListeningHabits()
            plexDao.clearSystemAndSessionPlaylistTracks()
            plexDao.clearSystemAndSessionPlaylists()
            plexDao.clearAllPendingPlaylistMutations()
            libraryCacheManager?.clearAll()
        } else {
            fun matchesRemainingOrigin(vararg urls: String): Boolean {
                if (remainingOrigins.isEmpty()) return false
                return urls.any { raw ->
                    val lower = raw.lowercase()
                    lower.isNotBlank() && remainingOrigins.any { origin -> lower.contains(origin) }
                }
            }

            fun matchesRemovedOrigin(vararg urls: String): Boolean {
                if (exclusiveRemovedOrigins.isEmpty()) return false
                val hasRemoved = urls.any { raw ->
                    val lower = raw.lowercase()
                    lower.isNotBlank() && exclusiveRemovedOrigins.any { origin -> lower.contains(origin) }
                }
                return hasRemoved && !matchesRemainingOrigin(*urls)
            }

            // 1. cached_recently_played_metadata rows with serverId = 'local'
            val localRecentKeysToDelete = plexDao.getLocalCachedRecentlyPlayedMetadata()
                .filter { entry ->
                    (entry.ratingKey in exclusiveRemovedTrackKeys && !matchesRemainingOrigin(entry.streamUrl, entry.thumbUrl)) ||
                        matchesRemovedOrigin(entry.streamUrl, entry.thumbUrl)
                }
                .map { it.ratingKey }
            localRecentKeysToDelete.chunked(500).forEach { chunk ->
                plexDao.deleteCachedRecentlyPlayedByKeys(chunk)
            }

            // 2. play_history rows belonging exclusively to removed server
            val historyIdsToDelete = plexDao.getAllPlayHistory()
                .filter { entry ->
                    (entry.ratingKey in exclusiveRemovedTrackKeys && !matchesRemainingOrigin(entry.streamUrl, entry.thumbUrl)) ||
                        matchesRemovedOrigin(entry.streamUrl, entry.thumbUrl)
                }
                .map { it.id }
            historyIdsToDelete.chunked(500).forEach { chunk ->
                plexDao.deletePlayHistoryByIds(chunk)
            }

            // 3. favorite_tracks belonging exclusively to removed server
            val favoriteKeysToDelete = plexDao.getFavoriteTracks()
                .filter { entry ->
                    (entry.ratingKey in exclusiveRemovedTrackKeys && !matchesRemainingOrigin(entry.streamUrl, entry.thumbUrl)) ||
                        matchesRemovedOrigin(entry.streamUrl, entry.thumbUrl)
                }
                .map { it.ratingKey }
            favoriteKeysToDelete.chunked(500).forEach { chunk ->
                plexDao.deleteFavoritesByRatingKeys(chunk)
            }

            // 4. pinned_items belonging exclusively to removed server
            val pinIdsToDelete = plexDao.getPinnedItems()
                .filter { pin ->
                    val bareId = pin.itemId
                        .removePrefix("album:")
                        .removePrefix("fav_album:")
                        .removePrefix("artist:")
                        .removePrefix("song:")
                        .trim()
                    val keyMatched = bareId.isNotEmpty() && (
                        bareId in exclusiveRemovedTrackKeys ||
                            bareId in exclusiveRemovedAlbumKeys ||
                            bareId in exclusiveRemovedArtistKeys
                        )
                    (keyMatched && !matchesRemainingOrigin(pin.thumbUrl)) ||
                        matchesRemovedOrigin(pin.thumbUrl)
                }
                .map { it.itemId }
            pinIdsToDelete.chunked(500).forEach { chunk ->
                plexDao.deletePinnedItemsByIds(chunk)
            }

            // 5. track_listening_habits exclusive to removed server
            exclusiveRemovedTrackKeys.toList().chunked(500).forEach { chunk ->
                plexDao.deleteListeningHabitsByKeys(chunk)
            }

            // 6. Unscoped system/session playlist tracks (serverId == '')
            val unscopedTracksByPlaylist = plexDao.getUnscopedPlaylistTracks().groupBy { it.playlistId }
            for ((playlistId, entries) in unscopedTracksByPlaylist) {
                val positionsToRemove = entries
                    .filter { entry ->
                        (entry.trackRatingKey in exclusiveRemovedTrackKeys && !matchesRemainingOrigin(entry.streamUrl, entry.thumbUrl)) ||
                            matchesRemovedOrigin(entry.streamUrl, entry.thumbUrl)
                    }
                    .map { it.position }
                if (positionsToRemove.isNotEmpty()) {
                    positionsToRemove.chunked(500).forEach { chunk ->
                        plexDao.deletePlaylistTracksAtPositions(playlistId, chunk)
                    }
                    val remainingEntries = plexDao.getPlaylistTracks(playlistId)
                    if (remainingEntries.isEmpty() && playlistId == "pl_guest_dj_session") {
                        plexDao.deletePlaylistAndTracks(playlistId)
                    } else if (playlistId == "pl-favorites") {
                        val existingFavPl = plexDao.getCachedPlaylistById(playlistId)
                        if (existingFavPl != null) {
                            plexDao.upsertCachedPlaylist(
                                existingFavPl.copy(
                                    trackCount = remainingEntries.size,
                                    durationTotalMs = remainingEntries.sumOf { it.durationMs },
                                    description = "${remainingEntries.size} loved songs from your Plex library",
                                    thumbUrl = remainingEntries.firstOrNull()?.thumbUrl.orEmpty()
                                )
                            )
                        }
                    }
                }
            }

            // 7. Disk & hot-memory LRU metadata entries exclusive to removed server
            libraryCacheManager?.removeTrackMetadataBatch(
                ratingKeys = exclusiveRemovedTrackKeys,
                urlOriginsToPurge = exclusiveRemovedOrigins
            )
        }

        plexDao.deleteServer(serverId)

        ServerCachePurgeResult(
            removedServerId = serverId,
            exclusiveRemovedTrackKeys = exclusiveRemovedTrackKeys,
            exclusiveRemovedAlbumKeys = exclusiveRemovedAlbumKeys,
            exclusiveRemovedArtistKeys = exclusiveRemovedArtistKeys,
            exclusiveRemovedOrigins = exclusiveRemovedOrigins,
            remainingOrigins = remainingOrigins,
            noServersRemaining = noServersRemaining
        )
    }
}
