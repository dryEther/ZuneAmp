package com.example.data.repository

import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.PlexDao
import com.example.data.local.PlexServerEntity
import com.example.data.local.toIndexedEntity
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
     * Completely removes a server and its cached music library from Room SQLite.
     * This is only executed when the user explicitly chooses to remove or delete the server account.
     */
    suspend fun deleteServer(serverId: String) = withContext(Dispatchers.IO) {
        if (serverId.isBlank()) return@withContext
        clearCacheForServer(serverId)
        plexDao.clearPlaylistsForServer(serverId)
        plexDao.deleteServer(serverId)
    }
}
