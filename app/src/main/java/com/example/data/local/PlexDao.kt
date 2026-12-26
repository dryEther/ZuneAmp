package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PlexDao {

    // Multi-Server Account Management
    @Query("SELECT * FROM plex_servers ORDER BY createdAt ASC")
    fun getAllServersFlow(): Flow<List<PlexServerEntity>>

    @Query("SELECT * FROM plex_servers ORDER BY createdAt ASC")
    suspend fun getAllServers(): List<PlexServerEntity>

    @Query("SELECT * FROM plex_servers WHERE isActive = 1 LIMIT 1")
    fun getActiveServerFlow(): Flow<PlexServerEntity?>

    @Query("SELECT * FROM plex_servers WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveServer(): PlexServerEntity?

    @Query("SELECT * FROM plex_servers WHERE id = :id LIMIT 1")
    suspend fun getServerById(id: String): PlexServerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertServer(server: PlexServerEntity)

    @Query("DELETE FROM plex_servers WHERE id = :serverId")
    suspend fun deleteServer(serverId: String)

    @Query("UPDATE plex_servers SET isActive = 0")
    suspend fun deactivateAllServers()

    @Query("UPDATE plex_servers SET isActive = 1 WHERE id = :serverId")
    suspend fun activateServer(serverId: String)

    @Transaction
    suspend fun setActiveServer(serverId: String) {
        deactivateAllServers()
        activateServer(serverId)
    }

    @Query("UPDATE plex_servers SET selectedSectionIds = :sections WHERE id = :serverId")
    suspend fun updateServerSelectedSections(serverId: String, sections: String)

    @Query("UPDATE plex_servers SET availableSectionsJson = :sectionsJson WHERE id = :serverId")
    suspend fun updateServerAvailableSections(serverId: String, sectionsJson: String)

    @Query("UPDATE plex_servers SET lastSyncedAt = :timestamp WHERE id = :serverId")
    suspend fun updateServerLastSynced(serverId: String, timestamp: Long)

    @Query("UPDATE plex_servers SET backgroundSyncEnabled = :enabled WHERE id = :serverId")
    suspend fun updateServerBackgroundSync(serverId: String, enabled: Boolean)

    // Favorites
    @Query("SELECT * FROM favorite_tracks ORDER BY addedAt DESC")
    fun getFavoriteTracksFlow(): Flow<List<FavoriteTrackEntity>>

    @Query("SELECT * FROM favorite_tracks ORDER BY addedAt DESC")
    suspend fun getFavoriteTracks(): List<FavoriteTrackEntity>

    @Query("SELECT ratingKey FROM favorite_tracks")
    suspend fun getFavoriteRatingKeys(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavorite(track: FavoriteTrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFavoritesBatch(tracks: List<FavoriteTrackEntity>)

    @Query("DELETE FROM favorite_tracks WHERE ratingKey = :ratingKey")
    suspend fun removeFavorite(ratingKey: String)

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_tracks WHERE ratingKey = :ratingKey)")
    suspend fun isFavorite(ratingKey: String): Boolean

    // Play History
    @Query("SELECT * FROM play_history ORDER BY playedAt DESC LIMIT 50")
    fun getPlayHistoryFlow(): Flow<List<PlayHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordPlay(entry: PlayHistoryEntity)

    @Query("DELETE FROM play_history")
    suspend fun clearHistory()

    // Quickplay Pinned Items & Favorite Albums
    @Query("SELECT * FROM pinned_items WHERE UPPER(itemType) != 'FAVORITE_ALBUM' ORDER BY pinnedAt DESC")
    fun getPinnedItemsFlow(): Flow<List<PinnedItemEntity>>

    @Query("SELECT * FROM pinned_items ORDER BY pinnedAt DESC")
    suspend fun getPinnedItems(): List<PinnedItemEntity>

    @Query("SELECT * FROM pinned_items WHERE UPPER(itemType) IN ('FAVORITE_ALBUM', 'ALBUM') ORDER BY pinnedAt DESC")
    fun getFavoriteAlbumPinsFlow(): Flow<List<PinnedItemEntity>>

    @Query("SELECT * FROM pinned_items WHERE UPPER(itemType) IN ('FAVORITE_ALBUM', 'ALBUM') ORDER BY pinnedAt DESC")
    suspend fun getFavoriteAlbumPins(): List<PinnedItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addPin(item: PinnedItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPinsBatch(items: List<PinnedItemEntity>)

    @Query("DELETE FROM pinned_items WHERE itemId = :itemId")
    suspend fun removePin(itemId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM pinned_items WHERE itemId = :itemId)")
    suspend fun isPinned(itemId: String): Boolean

    // --- Indexed Tracks ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIndexedTracks(tracks: List<IndexedTrackEntity>)

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId = :serverId")
    suspend fun getTrackCountForServer(serverId: String): Int

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%'")
    suspend fun getTotalIndexedTracksCount(): Int

    @Query("SELECT COUNT(*) FROM indexed_tracks")
    suspend fun getAllSourcesIndexedTracksCount(): Int

    @Query("SELECT DISTINCT sectionId FROM indexed_tracks WHERE serverId = :serverId AND TRIM(sectionId) != ''")
    suspend fun getDistinctTrackSectionIdsForServer(serverId: String): List<String>

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds)")
    fun getTrackCountForSectionsFlow(serverId: String, sectionIds: List<String>): Flow<Int>

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds)")
    suspend fun getTrackCountForSections(serverId: String, sectionIds: List<String>): Int

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId = :serverId AND sectionId = :sectionId")
    suspend fun getTrackCountForSection(serverId: String, sectionId: String): Int

    @Query("SELECT COALESCE(MAX(addedAt), 0) FROM indexed_tracks WHERE serverId = :serverId AND sectionId = :sectionId")
    suspend fun getMaxTrackAddedAtForSection(serverId: String, sectionId: String): Long

    @Query("SELECT COALESCE(MAX(addedAt), 0) FROM indexed_tracks WHERE serverId = :serverId")
    suspend fun getMaxTrackAddedAtForServer(serverId: String): Long

    @Query("SELECT ratingKey FROM indexed_tracks WHERE serverId = :serverId AND sectionId = :sectionId")
    suspend fun getTrackRatingKeysForSection(serverId: String, sectionId: String): List<String>

    @Query("SELECT ratingKey FROM indexed_tracks WHERE serverId = :serverId")
    suspend fun getTrackRatingKeysForServer(serverId: String): List<String>

    @Query("SELECT COALESCE(MAX(addedAt), 0) FROM indexed_albums WHERE serverId = :serverId AND sectionId = :sectionId")
    suspend fun getMaxAlbumAddedAtForSection(serverId: String, sectionId: String): Long

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getTracksDelta(serverId: String, sectionIds: List<String>, limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun searchTracksDelta(serverId: String, sectionIds: List<String>, query: String, limit: Int = 100): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun searchTracksDeltaForServer(serverId: String, query: String, limit: Int = 100): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun searchAllIndexedTracksDelta(query: String, limit: Int = 100): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun searchTracksPaged(serverId: String, sectionIds: List<String>, query: String, limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun searchTracksForServerPaged(serverId: String, query: String, limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun searchAllIndexedTracksPaged(query: String, limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun searchAllSourcesIndexedTracksPaged(query: String, limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%')")
    suspend fun countMatchingTracks(serverId: String, sectionIds: List<String>, query: String): Int

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId = :serverId AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%')")
    suspend fun countMatchingTracksForServer(serverId: String, query: String): Int

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%')")
    suspend fun countAllMatchingTracks(query: String): Int

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%')")
    suspend fun countAllSourcesMatchingTracks(query: String): Int

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) AND UPPER(SUBSTR(title, 1, 1)) >= UPPER(:letter) ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getTracksStartingFromDelta(serverId: String, sectionIds: List<String>, letter: String, limit: Int = 100): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND UPPER(SUBSTR(title, 1, 1)) >= UPPER(:letter) ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getTracksStartingFromDeltaForServer(serverId: String, letter: String, limit: Int = 100): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' AND UPPER(SUBSTR(title, 1, 1)) >= UPPER(:letter) ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getAllTracksStartingFromDelta(letter: String, limit: Int = 100): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY addedAt DESC LIMIT :limit")
    suspend fun getRecentlyAddedTracks(serverId: String, sectionIds: List<String>, limit: Int = 50): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' ORDER BY addedAt DESC LIMIT :limit")
    suspend fun getAllRecentlyAddedTracks(limit: Int = 50): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) AND lastViewedAt > 0 AND viewCount > 0 ORDER BY lastViewedAt DESC LIMIT :limit")
    suspend fun getRecentlyPlayedTracks(serverId: String, sectionIds: List<String>, limit: Int = 50): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE lastViewedAt > 0 AND viewCount > 0 ORDER BY lastViewedAt DESC LIMIT :limit")
    suspend fun getAllRecentlyPlayedIndexedTracks(limit: Int = 50): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND (parentRatingKey = :albumRatingKey OR album = :albumTitle) ORDER BY trackIndex ASC, title ASC")
    suspend fun getTracksForAlbum(serverId: String, albumRatingKey: String, albumTitle: String): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE parentRatingKey = :albumRatingKey OR album = :albumTitle ORDER BY trackIndex ASC, title ASC")
    suspend fun getAllTracksForAlbum(albumRatingKey: String, albumTitle: String): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND artist LIKE '%' || :artistName || '%' ORDER BY year DESC, album ASC, trackIndex ASC")
    suspend fun getTracksForArtist(serverId: String, artistName: String): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE artist LIKE '%' || :artistName || '%' ORDER BY year DESC, album ASC, trackIndex ASC")
    suspend fun getAllTracksForArtist(artistName: String): List<IndexedTrackEntity>

    @Query("UPDATE indexed_tracks SET isFavorite = :isFavorite WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedTrackFavorite(ratingKey: String, isFavorite: Boolean)

    @Query("UPDATE indexed_tracks SET userRating = :userRating WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedTrackRating(ratingKey: String, userRating: Float)

    @Query("UPDATE cached_recently_played_metadata SET userRating = :userRating WHERE ratingKey = :ratingKey")
    suspend fun updateCachedTrackRating(ratingKey: String, userRating: Float)

    @Query("UPDATE play_history SET userRating = :userRating WHERE ratingKey = :ratingKey")
    suspend fun updatePlayHistoryTrackRating(ratingKey: String, userRating: Float)

    @Query("UPDATE indexed_albums SET userRating = :userRating WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedAlbumRating(ratingKey: String, userRating: Float)

    @Query("UPDATE indexed_artists SET userRating = :userRating WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedArtistRating(ratingKey: String, userRating: Float)

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND userRating >= :minRating ORDER BY userRating DESC, title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getTopRatedTracksForServer(serverId: String, minRating: Float = 8f, limit: Int = 120): List<IndexedTrackEntity>

    @Query("UPDATE indexed_tracks SET lastViewedAt = :lastViewedAt, viewCount = viewCount + 1 WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedTrackPlayed(ratingKey: String, lastViewedAt: Long)

    @Query("UPDATE indexed_tracks SET skipCount = skipCount + 1, lastSkippedAt = :lastSkippedAt WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedTrackSkipped(ratingKey: String, lastSkippedAt: Long)

    @Query("UPDATE cached_recently_played_metadata SET skipCount = skipCount + 1, lastSkippedAt = :lastSkippedAt WHERE ratingKey = :ratingKey")
    suspend fun updateCachedRecentlyPlayedSkipped(ratingKey: String, lastSkippedAt: Long)

    @Query("UPDATE indexed_tracks SET streamUrl = :streamUrl WHERE ratingKey = :ratingKey")
    suspend fun updateTrackStreamUrl(ratingKey: String, streamUrl: String)

    @Query("UPDATE indexed_tracks SET streamUrl = '' WHERE streamUrl LIKE '%/music/:/transcode/%'")
    suspend fun clearTranscodeStreamUrls()

    @Query("DELETE FROM indexed_tracks WHERE serverId = :serverId")
    suspend fun clearTracksForServer(serverId: String)

    @Query("DELETE FROM indexed_tracks")
    suspend fun clearAllIndexedTracks()

    @Query("DELETE FROM indexed_tracks WHERE serverId = :serverId AND sectionId = :sectionId")
    suspend fun clearTracksForSection(serverId: String, sectionId: String)

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getTracksDeltaForServer(serverId: String, limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAllIndexedTracksDelta(limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAllSourcesIndexedTracksDelta(limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId ORDER BY addedAt DESC LIMIT :limit")
    suspend fun getRecentlyAddedTracksForServer(serverId: String, limit: Int = 50): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND lastViewedAt > 0 AND viewCount > 0 ORDER BY lastViewedAt DESC LIMIT :limit")
    suspend fun getRecentlyPlayedTracksForServer(serverId: String, limit: Int = 50): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    fun getTracksForServerFlow(serverId: String, limit: Int = 10000): Flow<List<IndexedTrackEntity>>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    fun getTracksForSectionsFlow(serverId: String, sectionIds: List<String>, limit: Int = 10000): Flow<List<IndexedTrackEntity>>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND (parentRatingKey = :albumRatingKey OR album = :albumTitle) ORDER BY trackIndex ASC, title ASC")
    fun getTracksForAlbumFlow(serverId: String, albumRatingKey: String, albumTitle: String): Flow<List<IndexedTrackEntity>>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND artist LIKE '%' || :artistName || '%' ORDER BY year DESC, album ASC, trackIndex ASC")
    fun getTracksForArtistFlow(serverId: String, artistName: String): Flow<List<IndexedTrackEntity>>

    // --- Indexed Albums ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIndexedAlbums(albums: List<IndexedAlbumEntity>)

    @Query("SELECT COUNT(*) FROM indexed_albums WHERE serverId = :serverId AND sectionId IN (:sectionIds)")
    suspend fun getAlbumsCount(serverId: String, sectionIds: List<String>): Int

    @Query("SELECT COUNT(*) FROM indexed_albums WHERE serverId = :serverId")
    suspend fun getAlbumsCountForServer(serverId: String): Int

    @Query("SELECT COUNT(*) FROM indexed_albums WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%'")
    suspend fun getTotalIndexedAlbumsCount(): Int

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAlbumsDelta(serverId: String, sectionIds: List<String>, limit: Int, offset: Int): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAlbumsDeltaForServer(serverId: String, limit: Int, offset: Int): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAllIndexedAlbumsDelta(limit: Int, offset: Int): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY addedAt DESC, year DESC, title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getRecentlyAddedAlbums(serverId: String, sectionIds: List<String>, limit: Int = 60): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId ORDER BY addedAt DESC, year DESC, title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getRecentlyAddedAlbumsForServer(serverId: String, limit: Int = 60): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' ORDER BY addedAt DESC, year DESC, title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getAllCachedRecentlyAddedAlbums(limit: Int = 60): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY addedAt DESC, year DESC, title COLLATE NOCASE ASC LIMIT :limit")
    fun getRecentlyAddedAlbumsFlow(serverId: String, sectionIds: List<String>, limit: Int = 60): Flow<List<IndexedAlbumEntity>>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId ORDER BY addedAt DESC, year DESC, title COLLATE NOCASE ASC LIMIT :limit")
    fun getRecentlyAddedAlbumsForServerFlow(serverId: String, limit: Int = 60): Flow<List<IndexedAlbumEntity>>

    @Query("SELECT * FROM indexed_albums WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' ORDER BY addedAt DESC, year DESC, title COLLATE NOCASE ASC LIMIT :limit")
    fun getAllCachedRecentlyAddedAlbumsFlow(limit: Int = 60): Flow<List<IndexedAlbumEntity>>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND (artist LIKE '%' || :artistName || '%') ORDER BY year DESC, title ASC")
    suspend fun getAlbumsForArtist(serverId: String, artistName: String): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE artist LIKE '%' || :artistName || '%' ORDER BY year DESC, title ASC")
    suspend fun getAllAlbumsForArtist(artistName: String): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    fun getAlbumsForServerFlow(serverId: String, limit: Int = 5000): Flow<List<IndexedAlbumEntity>>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    fun getAlbumsForSectionsFlow(serverId: String, sectionIds: List<String>, limit: Int = 5000): Flow<List<IndexedAlbumEntity>>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND (artist LIKE '%' || :artistName || '%') ORDER BY year DESC, title ASC")
    fun getAlbumsForArtistFlow(serverId: String, artistName: String): Flow<List<IndexedAlbumEntity>>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR genre LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun searchAlbumsForServer(serverId: String, query: String, limit: Int = 120): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_albums WHERE (title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR genre LIKE '%' || :query || '%') ORDER BY title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun searchAllSourcesAlbums(query: String, limit: Int = 120): List<IndexedAlbumEntity>

    @Query("DELETE FROM indexed_albums WHERE serverId = :serverId")
    suspend fun clearAlbumsForServer(serverId: String)

    @Query("DELETE FROM indexed_albums")
    suspend fun clearAllIndexedAlbums()

    // --- Indexed Artists ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIndexedArtists(artists: List<IndexedArtistEntity>)

    @Query("SELECT COUNT(*) FROM indexed_artists WHERE serverId = :serverId AND sectionId IN (:sectionIds)")
    suspend fun getArtistsCount(serverId: String, sectionIds: List<String>): Int

    @Query("SELECT COUNT(*) FROM indexed_artists WHERE serverId = :serverId")
    suspend fun getArtistsCountForServer(serverId: String): Int

    @Query("SELECT COUNT(*) FROM indexed_artists WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%'")
    suspend fun getTotalIndexedArtistsCount(): Int

    @Query("SELECT * FROM indexed_artists WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY name COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getArtistsDelta(serverId: String, sectionIds: List<String>, limit: Int, offset: Int): List<IndexedArtistEntity>

    @Query("SELECT * FROM indexed_artists WHERE serverId = :serverId ORDER BY name COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getArtistsDeltaForServer(serverId: String, limit: Int, offset: Int): List<IndexedArtistEntity>

    @Query("SELECT * FROM indexed_artists WHERE serverId != 'local_device' AND serverId NOT LIKE 'jellyfin_%' ORDER BY name COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAllIndexedArtistsDelta(limit: Int, offset: Int): List<IndexedArtistEntity>

    @Query("SELECT * FROM indexed_artists WHERE serverId = :serverId ORDER BY name COLLATE NOCASE ASC LIMIT :limit")
    fun getArtistsForServerFlow(serverId: String, limit: Int = 5000): Flow<List<IndexedArtistEntity>>

    @Query("SELECT * FROM indexed_artists WHERE serverId = :serverId AND sectionId IN (:sectionIds) ORDER BY name COLLATE NOCASE ASC LIMIT :limit")
    fun getArtistsForSectionsFlow(serverId: String, sectionIds: List<String>, limit: Int = 5000): Flow<List<IndexedArtistEntity>>

    @Query("SELECT * FROM indexed_artists WHERE serverId = :serverId AND (name LIKE '%' || :query || '%') ORDER BY name COLLATE NOCASE ASC LIMIT :limit")
    suspend fun searchArtistsForServer(serverId: String, query: String, limit: Int = 120): List<IndexedArtistEntity>

    @Query("SELECT * FROM indexed_artists WHERE (name LIKE '%' || :query || '%') ORDER BY name COLLATE NOCASE ASC LIMIT :limit")
    suspend fun searchAllSourcesArtists(query: String, limit: Int = 120): List<IndexedArtistEntity>

    @Query("DELETE FROM indexed_artists WHERE serverId = :serverId")
    suspend fun clearArtistsForServer(serverId: String)

    @Query("DELETE FROM indexed_artists")
    suspend fun clearAllIndexedArtists()

    /**
     * Synthesizes and updates [IndexedAlbumEntity] records directly from [indexed_tracks]
     * whenever albums were not returned by the server's type=9 endpoint or when delta sync
     * adds new tracks to existing or new albums.
     */
    @Query(
        """
        INSERT OR REPLACE INTO indexed_albums (
            serverId,
            ratingKey,
            sectionId,
            title,
            artist,
            year,
            thumbUrl,
            trackCount,
            genre,
            addedAt,
            lastViewedAt,
            userRating
        )
        SELECT
            t.serverId,
            t.albKey AS ratingKey,
            COALESCE(NULLIF(t.sectionId, ''), (SELECT ia.sectionId FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), '1') AS sectionId,
            t.title,
            t.artist,
            MAX(t.year, COALESCE((SELECT ia.year FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), 0)) AS year,
            COALESCE(NULLIF(t.thumbUrl, ''), (SELECT ia.thumbUrl FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), '') AS thumbUrl,
            MAX(t.trackCount, COALESCE((SELECT ia.trackCount FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), 0)) AS trackCount,
            COALESCE(NULLIF(t.genre, ''), (SELECT ia.genre FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), 'Music') AS genre,
            MAX(t.addedAt, COALESCE((SELECT ia.addedAt FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), 0)) AS addedAt,
            MAX(t.lastViewedAt, COALESCE((SELECT ia.lastViewedAt FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), 0)) AS lastViewedAt,
            COALESCE((SELECT ia.userRating FROM indexed_albums ia WHERE ia.serverId = t.serverId AND ia.ratingKey = t.albKey), 0.0) AS userRating
        FROM (
            SELECT
                serverId,
                CASE
                    WHEN TRIM(parentRatingKey) != '' THEN TRIM(parentRatingKey)
                    ELSE 'alb_' || LOWER(TRIM(CASE WHEN TRIM(album) != '' THEN album ELSE 'Unknown Album' END)) || '_' || LOWER(TRIM(CASE WHEN TRIM(artist) != '' THEN artist ELSE 'Unknown Artist' END))
                END AS albKey,
                MAX(sectionId) AS sectionId,
                CASE WHEN TRIM(album) != '' THEN TRIM(album) ELSE 'Unknown Album' END AS title,
                CASE WHEN TRIM(artist) != '' THEN TRIM(artist) ELSE 'Unknown Artist' END AS artist,
                MAX(year) AS year,
                MAX(CASE WHEN TRIM(thumbUrl) != '' THEN thumbUrl ELSE artistThumbUrl END) AS thumbUrl,
                COUNT(*) AS trackCount,
                CASE WHEN MAX(TRIM(genre)) != '' THEN MAX(TRIM(genre)) ELSE 'Music' END AS genre,
                MAX(addedAt) AS addedAt,
                MAX(lastViewedAt) AS lastViewedAt
            FROM indexed_tracks
            WHERE serverId = :serverId
            GROUP BY
                CASE
                    WHEN TRIM(parentRatingKey) != '' THEN TRIM(parentRatingKey)
                    ELSE 'alb_' || LOWER(TRIM(CASE WHEN TRIM(album) != '' THEN album ELSE 'Unknown Album' END)) || '_' || LOWER(TRIM(CASE WHEN TRIM(artist) != '' THEN artist ELSE 'Unknown Artist' END))
                END
        ) t
        """
    )
    suspend fun backfillAlbumsFromTracks(serverId: String)

    /**
     * Synthesizes new [IndexedArtistEntity] records directly from [indexed_tracks]
     * whenever artists were not returned by the server's type=8 endpoint or while tracks are indexing.
     */
    @Query(
        """
        INSERT OR IGNORE INTO indexed_artists (
            serverId,
            ratingKey,
            sectionId,
            name,
            thumbUrl,
            bio,
            albumCount,
            trackCount,
            userRating
        )
        SELECT
            serverId,
            'art_' || LOWER(TRIM(CASE WHEN TRIM(artist) != '' THEN artist ELSE 'Unknown Artist' END)) AS ratingKey,
            MAX(sectionId) AS sectionId,
            CASE WHEN TRIM(artist) != '' THEN TRIM(artist) ELSE 'Unknown Artist' END AS name,
            MAX(CASE WHEN TRIM(artistThumbUrl) != '' THEN artistThumbUrl ELSE thumbUrl END) AS thumbUrl,
            '' AS bio,
            COUNT(DISTINCT LOWER(TRIM(CASE WHEN TRIM(album) != '' THEN album ELSE ratingKey END))) AS albumCount,
            COUNT(*) AS trackCount,
            0.0 AS userRating
        FROM indexed_tracks
        WHERE serverId = :serverId
          AND NOT EXISTS (
              SELECT 1 FROM indexed_artists ia
              WHERE ia.serverId = indexed_tracks.serverId
                AND LOWER(TRIM(ia.name)) = LOWER(TRIM(CASE WHEN TRIM(indexed_tracks.artist) != '' THEN indexed_tracks.artist ELSE 'Unknown Artist' END))
          )
        GROUP BY LOWER(TRIM(CASE WHEN TRIM(artist) != '' THEN artist ELSE 'Unknown Artist' END))
        """
    )
    suspend fun insertMissingArtistsFromTracks(serverId: String)

    @Query(
        """
        UPDATE indexed_artists
        SET
            trackCount = MAX(
                trackCount,
                (
                    SELECT COUNT(*)
                    FROM indexed_tracks it
                    WHERE it.serverId = indexed_artists.serverId
                      AND LOWER(TRIM(CASE WHEN TRIM(it.artist) != '' THEN it.artist ELSE 'Unknown Artist' END)) = LOWER(TRIM(indexed_artists.name))
                )
            ),
            albumCount = MAX(
                albumCount,
                (
                    SELECT COUNT(DISTINCT LOWER(TRIM(CASE WHEN TRIM(it.album) != '' THEN it.album ELSE it.ratingKey END)))
                    FROM indexed_tracks it
                    WHERE it.serverId = indexed_artists.serverId
                      AND LOWER(TRIM(CASE WHEN TRIM(it.artist) != '' THEN it.artist ELSE 'Unknown Artist' END)) = LOWER(TRIM(indexed_artists.name))
                )
            ),
            thumbUrl = CASE
                WHEN TRIM(indexed_artists.thumbUrl) != '' THEN indexed_artists.thumbUrl
                ELSE COALESCE(
                    NULLIF(
                        (
                            SELECT MAX(CASE WHEN TRIM(it.artistThumbUrl) != '' THEN it.artistThumbUrl ELSE it.thumbUrl END)
                            FROM indexed_tracks it
                            WHERE it.serverId = indexed_artists.serverId
                              AND LOWER(TRIM(CASE WHEN TRIM(it.artist) != '' THEN it.artist ELSE 'Unknown Artist' END)) = LOWER(TRIM(indexed_artists.name))
                        ),
                        ''
                    ),
                    NULLIF(
                        (
                            SELECT MAX(ia.thumbUrl)
                            FROM indexed_albums ia
                            WHERE ia.serverId = indexed_artists.serverId
                              AND LOWER(TRIM(ia.artist)) = LOWER(TRIM(indexed_artists.name))
                              AND TRIM(ia.thumbUrl) != ''
                        ),
                        ''
                    ),
                    ''
                )
            END
        WHERE serverId = :serverId
        """
    )
    suspend fun updateArtistCountsFromTracks(serverId: String)

    @Query(
        """
        UPDATE indexed_tracks
        SET thumbUrl = COALESCE(
            NULLIF(
                (
                    SELECT ia.thumbUrl
                    FROM indexed_albums ia
                    WHERE ia.serverId = indexed_tracks.serverId
                      AND (
                          (TRIM(indexed_tracks.parentRatingKey) != '' AND ia.ratingKey = indexed_tracks.parentRatingKey)
                          OR (LOWER(TRIM(ia.title)) = LOWER(TRIM(indexed_tracks.album)) AND LOWER(TRIM(ia.artist)) = LOWER(TRIM(indexed_tracks.artist)))
                      )
                      AND TRIM(ia.thumbUrl) != ''
                    LIMIT 1
                ),
                ''
            ),
            NULLIF(
                (
                    SELECT ar.thumbUrl
                    FROM indexed_artists ar
                    WHERE ar.serverId = indexed_tracks.serverId
                      AND LOWER(TRIM(ar.name)) = LOWER(TRIM(indexed_tracks.artist))
                      AND TRIM(ar.thumbUrl) != ''
                    LIMIT 1
                ),
                ''
            ),
            thumbUrl
        )
        WHERE serverId = :serverId AND TRIM(thumbUrl) = ''
        """
    )
    suspend fun backfillTrackThumbsFromAlbumsAndArtists(serverId: String)

    @Query(
        """
        UPDATE indexed_tracks
        SET artistThumbUrl = COALESCE(
            NULLIF(
                (
                    SELECT ar.thumbUrl
                    FROM indexed_artists ar
                    WHERE ar.serverId = indexed_tracks.serverId
                      AND LOWER(TRIM(ar.name)) = LOWER(TRIM(indexed_tracks.artist))
                      AND TRIM(ar.thumbUrl) != ''
                    LIMIT 1
                ),
                ''
            ),
            NULLIF(thumbUrl, ''),
            artistThumbUrl
        )
        WHERE serverId = :serverId AND TRIM(artistThumbUrl) = ''
        """
    )
    suspend fun backfillTrackArtistThumbsFromArtists(serverId: String)

    @Query(
        """
        UPDATE indexed_albums
        SET thumbUrl = COALESCE(
            NULLIF(
                (
                    SELECT MAX(it.thumbUrl)
                    FROM indexed_tracks it
                    WHERE it.serverId = indexed_albums.serverId
                      AND (
                          it.parentRatingKey = indexed_albums.ratingKey
                          OR (LOWER(TRIM(it.album)) = LOWER(TRIM(indexed_albums.title)) AND LOWER(TRIM(it.artist)) = LOWER(TRIM(indexed_albums.artist)))
                      )
                      AND TRIM(it.thumbUrl) != ''
                ),
                ''
            ),
            NULLIF(
                (
                    SELECT ar.thumbUrl
                    FROM indexed_artists ar
                    WHERE ar.serverId = indexed_albums.serverId
                      AND LOWER(TRIM(ar.name)) = LOWER(TRIM(indexed_albums.artist))
                      AND TRIM(ar.thumbUrl) != ''
                    LIMIT 1
                ),
                ''
            ),
            thumbUrl
        )
        WHERE serverId = :serverId AND TRIM(thumbUrl) = ''
        """
    )
    suspend fun backfillAlbumThumbsFromTracksAndArtists(serverId: String)

    @Transaction
    suspend fun backfillArtistsFromTracks(serverId: String) {
        insertMissingArtistsFromTracks(serverId)
        updateArtistCountsFromTracks(serverId)
        backfillAlbumThumbsFromTracksAndArtists(serverId)
        backfillTrackThumbsFromAlbumsAndArtists(serverId)
        backfillTrackArtistThumbsFromArtists(serverId)
    }

    // --- Artwork Lookup & Cross-Table Local Cache Persistence ---
    @Query("SELECT * FROM indexed_artists WHERE TRIM(thumbUrl) = '' ORDER BY trackCount DESC, name COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getArtistsWithMissingArtwork(limit: Int = 50): List<IndexedArtistEntity>

    @Query("SELECT * FROM indexed_albums WHERE TRIM(thumbUrl) = '' ORDER BY addedAt DESC, year DESC, title COLLATE NOCASE ASC LIMIT :limit")
    suspend fun getAlbumsWithMissingArtwork(limit: Int = 60): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_tracks WHERE TRIM(thumbUrl) = '' ORDER BY lastViewedAt DESC, viewCount DESC, addedAt DESC LIMIT :limit")
    suspend fun getTracksWithMissingArtwork(limit: Int = 80): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_artists WHERE serverId = :serverId AND TRIM(thumbUrl) != ''")
    suspend fun getArtistsWithNonEmptyArtwork(serverId: String): List<IndexedArtistEntity>

    @Query("SELECT * FROM indexed_albums WHERE serverId = :serverId AND TRIM(thumbUrl) != ''")
    suspend fun getAlbumsWithNonEmptyArtwork(serverId: String): List<IndexedAlbumEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND (TRIM(thumbUrl) != '' OR TRIM(artistThumbUrl) != '')")
    suspend fun getTracksWithNonEmptyArtwork(serverId: String): List<IndexedTrackEntity>

    @Query(
        """
        UPDATE indexed_artists
        SET thumbUrl = :thumbUrl
        WHERE (:artistRatingKey != '' AND ratingKey = :artistRatingKey)
           OR (:artistName != '' AND LOWER(TRIM(name)) = LOWER(TRIM(:artistName)))
        """
    )
    suspend fun updateIndexedArtistArtwork(artistRatingKey: String, artistName: String, thumbUrl: String)

    @Query(
        """
        UPDATE indexed_tracks
        SET
            artistThumbUrl = :thumbUrl,
            thumbUrl = CASE WHEN TRIM(thumbUrl) = '' THEN :thumbUrl ELSE thumbUrl END
        WHERE :artistName != '' AND LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))
        """
    )
    suspend fun updateIndexedTracksArtistArtwork(artistName: String, thumbUrl: String)

    @Query(
        """
        UPDATE cached_recently_played_metadata
        SET
            artistThumbUrl = :thumbUrl,
            thumbUrl = CASE WHEN TRIM(thumbUrl) = '' THEN :thumbUrl ELSE thumbUrl END
        WHERE :artistName != '' AND LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))
        """
    )
    suspend fun updateCachedRecentlyPlayedArtistArtwork(artistName: String, thumbUrl: String)

    @Query(
        """
        UPDATE play_history
        SET
            artistThumbUrl = :thumbUrl,
            thumbUrl = CASE WHEN TRIM(thumbUrl) = '' THEN :thumbUrl ELSE thumbUrl END
        WHERE :artistName != '' AND LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))
        """
    )
    suspend fun updatePlayHistoryArtistArtwork(artistName: String, thumbUrl: String)

    @Query(
        """
        UPDATE favorite_tracks
        SET
            artistThumbUrl = :thumbUrl,
            thumbUrl = CASE WHEN TRIM(thumbUrl) = '' THEN :thumbUrl ELSE thumbUrl END
        WHERE :artistName != '' AND LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))
        """
    )
    suspend fun updateFavoriteTracksArtistArtwork(artistName: String, thumbUrl: String)

    @Query(
        """
        UPDATE pinned_items
        SET thumbUrl = :thumbUrl
        WHERE LOWER(itemType) = 'artist'
          AND ((:artistRatingKey != '' AND (itemId = :artistRatingKey OR itemId = 'artist:' || :artistRatingKey)) OR (:artistName != '' AND LOWER(TRIM(title)) = LOWER(TRIM(:artistName))))
        """
    )
    suspend fun updatePinnedArtistArtwork(artistRatingKey: String, artistName: String, thumbUrl: String)

    @Transaction
    suspend fun saveResolvedArtistArtworkEverywhere(
        artistRatingKey: String,
        artistName: String,
        thumbUrl: String
    ) {
        if (thumbUrl.isBlank()) return
        updateIndexedArtistArtwork(artistRatingKey, artistName, thumbUrl)
        if (artistName.isNotBlank()) {
            updateIndexedTracksArtistArtwork(artistName, thumbUrl)
            updateCachedRecentlyPlayedArtistArtwork(artistName, thumbUrl)
            updatePlayHistoryArtistArtwork(artistName, thumbUrl)
            updateFavoriteTracksArtistArtwork(artistName, thumbUrl)
        }
        updatePinnedArtistArtwork(artistRatingKey, artistName, thumbUrl)
    }

    @Query(
        """
        UPDATE indexed_albums
        SET thumbUrl = :thumbUrl
        WHERE (:albumRatingKey != '' AND ratingKey = :albumRatingKey)
           OR (:albumTitle != '' AND LOWER(TRIM(title)) = LOWER(TRIM(:albumTitle)) AND (:artistName = '' OR LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))))
        """
    )
    suspend fun updateIndexedAlbumArtwork(albumRatingKey: String, albumTitle: String, artistName: String, thumbUrl: String)

    @Query(
        """
        UPDATE indexed_tracks
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE (:albumRatingKey != '' AND parentRatingKey = :albumRatingKey)
           OR (:albumTitle != '' AND LOWER(TRIM(album)) = LOWER(TRIM(:albumTitle)) AND (:artistName = '' OR LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))))
        """
    )
    suspend fun updateIndexedTracksForAlbumArtwork(
        albumRatingKey: String,
        albumTitle: String,
        artistName: String,
        thumbUrl: String,
        artistThumbUrl: String
    )

    @Query(
        """
        UPDATE cached_recently_played_metadata
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE (:albumRatingKey != '' AND parentRatingKey = :albumRatingKey)
           OR (:albumTitle != '' AND LOWER(TRIM(album)) = LOWER(TRIM(:albumTitle)) AND (:artistName = '' OR LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))))
        """
    )
    suspend fun updateCachedRecentlyPlayedForAlbumArtwork(
        albumRatingKey: String,
        albumTitle: String,
        artistName: String,
        thumbUrl: String,
        artistThumbUrl: String
    )

    @Query(
        """
        UPDATE play_history
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE (:albumRatingKey != '' AND parentRatingKey = :albumRatingKey)
           OR (:albumTitle != '' AND LOWER(TRIM(album)) = LOWER(TRIM(:albumTitle)) AND (:artistName = '' OR LOWER(TRIM(artist)) = LOWER(TRIM(:artistName))))
        """
    )
    suspend fun updatePlayHistoryForAlbumArtwork(
        albumRatingKey: String,
        albumTitle: String,
        artistName: String,
        thumbUrl: String,
        artistThumbUrl: String
    )

    @Query(
        """
        UPDATE favorite_tracks
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE :albumTitle != ''
          AND LOWER(TRIM(album)) = LOWER(TRIM(:albumTitle))
          AND (:artistName = '' OR LOWER(TRIM(artist)) = LOWER(TRIM(:artistName)))
        """
    )
    suspend fun updateFavoriteTracksForAlbumArtwork(
        albumTitle: String,
        artistName: String,
        thumbUrl: String,
        artistThumbUrl: String
    )

    @Query(
        """
        UPDATE pinned_items
        SET thumbUrl = :thumbUrl
        WHERE LOWER(itemType) = 'album'
          AND ((:albumRatingKey != '' AND (itemId = :albumRatingKey OR itemId = 'album:' || :albumRatingKey)) OR (:albumTitle != '' AND LOWER(TRIM(title)) = LOWER(TRIM(:albumTitle))))
        """
    )
    suspend fun updatePinnedAlbumArtwork(albumRatingKey: String, albumTitle: String, thumbUrl: String)

    @Transaction
    suspend fun saveResolvedAlbumArtworkEverywhere(
        albumRatingKey: String,
        albumTitle: String,
        artistName: String,
        thumbUrl: String,
        artistThumbUrl: String = ""
    ) {
        if (thumbUrl.isBlank()) return
        updateIndexedAlbumArtwork(albumRatingKey, albumTitle, artistName, thumbUrl)
        updateIndexedTracksForAlbumArtwork(albumRatingKey, albumTitle, artistName, thumbUrl, artistThumbUrl)
        updateCachedRecentlyPlayedForAlbumArtwork(albumRatingKey, albumTitle, artistName, thumbUrl, artistThumbUrl)
        updatePlayHistoryForAlbumArtwork(albumRatingKey, albumTitle, artistName, thumbUrl, artistThumbUrl)
        updateFavoriteTracksForAlbumArtwork(albumTitle, artistName, thumbUrl, artistThumbUrl)
        updatePinnedAlbumArtwork(albumRatingKey, albumTitle, thumbUrl)
        if (artistName.isNotBlank()) {
            val effectiveArtistThumb = artistThumbUrl.ifBlank { thumbUrl }
            // Only populate artist thumb if artist currently has no thumb or we resolved a dedicated artist picture
            if (artistThumbUrl.isNotBlank()) {
                updateIndexedArtistArtwork("", artistName, artistThumbUrl)
            } else {
                fillMissingArtistArtworkByName(artistName, effectiveArtistThumb)
            }
        }
    }

    @Query(
        """
        UPDATE indexed_artists
        SET thumbUrl = :thumbUrl
        WHERE :artistName != ''
          AND LOWER(TRIM(name)) = LOWER(TRIM(:artistName))
          AND TRIM(thumbUrl) = ''
        """
    )
    suspend fun fillMissingArtistArtworkByName(artistName: String, thumbUrl: String)

    @Query(
        """
        UPDATE indexed_tracks
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE ratingKey = :trackRatingKey
        """
    )
    suspend fun updateIndexedTrackArtworkByKey(trackRatingKey: String, thumbUrl: String, artistThumbUrl: String)

    @Query(
        """
        UPDATE cached_recently_played_metadata
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE ratingKey = :trackRatingKey
        """
    )
    suspend fun updateCachedRecentlyPlayedArtworkByKey(trackRatingKey: String, thumbUrl: String, artistThumbUrl: String)

    @Query(
        """
        UPDATE play_history
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE ratingKey = :trackRatingKey
        """
    )
    suspend fun updatePlayHistoryArtworkByKey(trackRatingKey: String, thumbUrl: String, artistThumbUrl: String)

    @Query(
        """
        UPDATE favorite_tracks
        SET
            thumbUrl = :thumbUrl,
            artistThumbUrl = CASE WHEN :artistThumbUrl != '' THEN :artistThumbUrl WHEN TRIM(artistThumbUrl) = '' THEN :thumbUrl ELSE artistThumbUrl END
        WHERE ratingKey = :trackRatingKey
        """
    )
    suspend fun updateFavoriteTrackArtworkByKey(trackRatingKey: String, thumbUrl: String, artistThumbUrl: String)

    @Query(
        """
        UPDATE pinned_items
        SET thumbUrl = :thumbUrl
        WHERE LOWER(itemType) = 'song'
          AND (itemId = :trackRatingKey OR itemId = 'song:' || :trackRatingKey)
        """
    )
    suspend fun updatePinnedSongArtwork(trackRatingKey: String, thumbUrl: String)

    @Transaction
    suspend fun saveResolvedTrackArtworkEverywhere(
        trackRatingKey: String,
        albumTitle: String,
        artistName: String,
        thumbUrl: String,
        artistThumbUrl: String = ""
    ) {
        if (thumbUrl.isBlank()) return
        if (trackRatingKey.isNotBlank()) {
            updateIndexedTrackArtworkByKey(trackRatingKey, thumbUrl, artistThumbUrl)
            updateCachedRecentlyPlayedArtworkByKey(trackRatingKey, thumbUrl, artistThumbUrl)
            updatePlayHistoryArtworkByKey(trackRatingKey, thumbUrl, artistThumbUrl)
            updateFavoriteTrackArtworkByKey(trackRatingKey, thumbUrl, artistThumbUrl)
            updatePinnedSongArtwork(trackRatingKey, thumbUrl)
        }
        if (albumTitle.isNotBlank() && !albumTitle.equals("Unknown Album", ignoreCase = true)) {
            saveResolvedAlbumArtworkEverywhere(
                albumRatingKey = "",
                albumTitle = albumTitle,
                artistName = artistName,
                thumbUrl = thumbUrl,
                artistThumbUrl = artistThumbUrl
            )
        } else if (artistName.isNotBlank()) {
            fillMissingArtistArtworkByName(artistName, artistThumbUrl.ifBlank { thumbUrl })
        }
    }

    // --- Room Offline Metadata Cache for Recently Played Music ---
    @Query("SELECT * FROM cached_recently_played_metadata WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun getCachedRecentlyPlayedMetadataFlow(limit: Int = 100): Flow<List<RecentlyPlayedMetadataCacheEntity>>

    @Query("SELECT * FROM cached_recently_played_metadata WHERE (serverId = :serverId OR serverId = 'local') AND lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun getCachedRecentlyPlayedMetadataForServerFlow(serverId: String, limit: Int = 100): Flow<List<RecentlyPlayedMetadataCacheEntity>>

    @Query(
        """
        SELECT * FROM cached_recently_played_metadata
        WHERE title LIKE '%' || :query || '%'
           OR artist LIKE '%' || :query || '%'
           OR album LIKE '%' || :query || '%'
           OR genre LIKE '%' || :query || '%'
        ORDER BY lastPlayedAt DESC
        LIMIT :limit
        """
    )
    fun searchCachedRecentlyPlayedMetadataFlow(query: String, limit: Int = 100): Flow<List<RecentlyPlayedMetadataCacheEntity>>

    @Query("SELECT COUNT(*) FROM cached_recently_played_metadata")
    fun getCachedRecentlyPlayedCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM cached_recently_played_metadata")
    suspend fun getCachedRecentlyPlayedCount(): Int

    @Query("SELECT * FROM cached_recently_played_metadata WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT :limit")
    suspend fun getCachedRecentlyPlayedMetadata(limit: Int = 100): List<RecentlyPlayedMetadataCacheEntity>

    @Query("SELECT * FROM cached_recently_played_metadata ORDER BY lastPlayedAt DESC LIMIT :limit")
    suspend fun getAllCachedRecentlyPlayedMetadataForBackup(limit: Int = 500): List<RecentlyPlayedMetadataCacheEntity>

    @Query("SELECT * FROM cached_recently_played_metadata WHERE ratingKey = :ratingKey LIMIT 1")
    suspend fun getCachedRecentlyPlayedByKey(ratingKey: String): RecentlyPlayedMetadataCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedRecentlyPlayed(entry: RecentlyPlayedMetadataCacheEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedRecentlyPlayedBatch(entries: List<RecentlyPlayedMetadataCacheEntity>)

    @Query("UPDATE cached_recently_played_metadata SET isFavorite = :isFavorite WHERE ratingKey = :ratingKey")
    suspend fun updateCachedRecentlyPlayedFavorite(ratingKey: String, isFavorite: Boolean)

    @Query("UPDATE cached_recently_played_metadata SET lyrics = :lyrics WHERE ratingKey = :ratingKey")
    suspend fun updateCachedRecentlyPlayedLyrics(ratingKey: String, lyrics: String)

    @Query("UPDATE indexed_tracks SET lyrics = :lyrics WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedTrackLyrics(ratingKey: String, lyrics: String)

    @Query("UPDATE play_history SET lyrics = :lyrics WHERE ratingKey = :ratingKey")
    suspend fun updatePlayHistoryLyrics(ratingKey: String, lyrics: String)

    @Query(
        """
        SELECT COALESCE(
            NULLIF((SELECT TRIM(lyrics) FROM cached_recently_played_metadata WHERE ratingKey = :ratingKey LIMIT 1), ''),
            NULLIF((SELECT TRIM(lyrics) FROM indexed_tracks WHERE ratingKey = :ratingKey AND TRIM(lyrics) != '' LIMIT 1), ''),
            NULLIF((SELECT TRIM(lyrics) FROM play_history WHERE ratingKey = :ratingKey AND TRIM(lyrics) != '' ORDER BY playedAt DESC LIMIT 1), '')
        )
        """
    )
    suspend fun getCachedLyricsForTrack(ratingKey: String): String?

    @Query(
        """
        UPDATE indexed_tracks
        SET lyrics = :lyrics
        WHERE :title != '' AND LOWER(TRIM(title)) = LOWER(TRIM(:title))
          AND (:artist = '' OR LOWER(TRIM(artist)) = LOWER(TRIM(:artist)))
          AND (TRIM(lyrics) = '' OR (:overwritePlain = 1 AND lyrics NOT LIKE '%[__:%.%]%'))
        """
    )
    suspend fun updateIndexedTrackLyricsByMetadata(
        title: String,
        artist: String,
        lyrics: String,
        overwritePlain: Boolean
    )

    @Query(
        """
        UPDATE cached_recently_played_metadata
        SET lyrics = :lyrics
        WHERE :title != '' AND LOWER(TRIM(title)) = LOWER(TRIM(:title))
          AND (:artist = '' OR LOWER(TRIM(artist)) = LOWER(TRIM(:artist)))
          AND (TRIM(lyrics) = '' OR (:overwritePlain = 1 AND lyrics NOT LIKE '%[__:%.%]%'))
        """
    )
    suspend fun updateCachedRecentlyPlayedLyricsByMetadata(
        title: String,
        artist: String,
        lyrics: String,
        overwritePlain: Boolean
    )

    @Transaction
    suspend fun saveTrackLyricsEverywhere(
        ratingKey: String,
        lyrics: String,
        title: String = "",
        artist: String = "",
        isSynced: Boolean = false
    ) {
        if (ratingKey.isNotBlank()) {
            updateCachedRecentlyPlayedLyrics(ratingKey, lyrics)
            updateIndexedTrackLyrics(ratingKey, lyrics)
            updatePlayHistoryLyrics(ratingKey, lyrics)
        }
        if (title.isNotBlank()) {
            updateIndexedTrackLyricsByMetadata(title, artist, lyrics, isSynced)
            updateCachedRecentlyPlayedLyricsByMetadata(title, artist, lyrics, isSynced)
        }
    }

    @Query("UPDATE indexed_tracks SET languageCode = :languageCode WHERE ratingKey = :ratingKey")
    suspend fun updateIndexedTrackLanguageCode(ratingKey: String, languageCode: String)

    @Query("UPDATE cached_recently_played_metadata SET languageCode = :languageCode WHERE ratingKey = :ratingKey")
    suspend fun updateCachedRecentlyPlayedLanguageCode(ratingKey: String, languageCode: String)

    @Query(
        """
        UPDATE indexed_tracks
        SET languageCode = :languageCode
        WHERE TRIM(languageCode) = ''
          AND :artist != ''
          AND LOWER(TRIM(artist)) = LOWER(TRIM(:artist))
        """
    )
    suspend fun updateArtistTracksLanguageIfBlank(artist: String, languageCode: String)

    @Transaction
    suspend fun saveTrackLanguageEverywhere(
        ratingKey: String,
        languageCode: String,
        artist: String = ""
    ) {
        val cleanLang = languageCode.trim()
        if (cleanLang.isBlank()) return
        if (ratingKey.isNotBlank()) {
            updateIndexedTrackLanguageCode(ratingKey, cleanLang)
            updateCachedRecentlyPlayedLanguageCode(ratingKey, cleanLang)
        }
        if (artist.isNotBlank() && cleanLang != "instrumental") {
            updateArtistTracksLanguageIfBlank(artist, cleanLang)
        }
    }

    /**
     * Propagates each artist's dominant detected language onto unlabeled tracks by that same
     * artist in `indexed_tracks` so newly synced catalogs get broad language coverage offline.
     */
    @Query(
        """
        UPDATE indexed_tracks
        SET languageCode = (
            SELECT t2.languageCode
            FROM indexed_tracks t2
            WHERE t2.serverId = indexed_tracks.serverId
              AND LOWER(TRIM(t2.artist)) = LOWER(TRIM(indexed_tracks.artist))
              AND TRIM(t2.languageCode) != ''
              AND t2.languageCode != 'instrumental'
            GROUP BY t2.languageCode
            ORDER BY COUNT(*) DESC
            LIMIT 1
        )
        WHERE serverId = :serverId
          AND TRIM(languageCode) = ''
          AND LOWER(TRIM(artist)) NOT IN ('', 'unknown artist', 'various artists')
          AND EXISTS (
              SELECT 1 FROM indexed_tracks t3
              WHERE t3.serverId = indexed_tracks.serverId
                AND LOWER(TRIM(t3.artist)) = LOWER(TRIM(indexed_tracks.artist))
                AND TRIM(t3.languageCode) != ''
                AND t3.languageCode != 'instrumental'
          )
        """
    )
    suspend fun propagateArtistLanguagesForServer(serverId: String)

    /**
     * Queries all indexed tracks belonging to the user's favorite albums:
     * 1. Explicitly favorited albums (`pinned_items` with `itemType = 'FAVORITE_ALBUM'`)
     * 2. Quickplay-pinned albums (`pinned_items` with `itemType = 'ALBUM'`)
     * 3. Albums containing one or more favorited tracks (`favorite_tracks` or `indexed_tracks.isFavorite = 1`)
     *
     * Prioritizes tracks missing lyrics or missing synced LRC timestamps first.
     */
    @Query(
        """
        SELECT * FROM indexed_tracks
        WHERE isFavorite = 1
           OR EXISTS (
               SELECT 1 FROM pinned_items p
               WHERE UPPER(p.itemType) IN ('FAVORITE_ALBUM', 'ALBUM')
                 AND (
                     (TRIM(indexed_tracks.parentRatingKey) != '' AND (
                         p.itemId = indexed_tracks.parentRatingKey
                         OR p.itemId = 'album:' || indexed_tracks.parentRatingKey
                         OR p.itemId = 'fav_album:' || indexed_tracks.parentRatingKey
                     ))
                     OR (TRIM(indexed_tracks.album) != '' AND LOWER(TRIM(p.title)) = LOWER(TRIM(indexed_tracks.album))
                         AND (TRIM(p.subtitle) = '' OR LOWER(TRIM(p.subtitle)) = LOWER(TRIM(indexed_tracks.artist))))
                 )
           )
           OR EXISTS (
               SELECT 1 FROM favorite_tracks ft
               WHERE ft.ratingKey = indexed_tracks.ratingKey
                  OR (TRIM(ft.album) != '' AND LOWER(TRIM(ft.album)) = LOWER(TRIM(indexed_tracks.album))
                      AND (TRIM(ft.artist) = '' OR LOWER(TRIM(ft.artist)) = LOWER(TRIM(indexed_tracks.artist))))
           )
           OR EXISTS (
               SELECT 1 FROM indexed_tracks it2
               WHERE it2.isFavorite = 1
                 AND (
                     (TRIM(it2.parentRatingKey) != '' AND it2.parentRatingKey = indexed_tracks.parentRatingKey)
                     OR (TRIM(it2.album) != '' AND LOWER(TRIM(it2.album)) = LOWER(TRIM(indexed_tracks.album))
                         AND LOWER(TRIM(it2.artist)) = LOWER(TRIM(indexed_tracks.artist)))
                 )
           )
        ORDER BY
            CASE
                WHEN TRIM(lyrics) = '' THEN 0
                WHEN lyrics NOT LIKE '%[__:%.%]%' THEN 1
                ELSE 2
            END ASC,
            isFavorite DESC,
            album COLLATE NOCASE ASC,
            trackIndex ASC
        LIMIT :limit
        """
    )
    suspend fun getTracksForFavoriteAlbums(limit: Int = 250): List<IndexedTrackEntity>

    /**
     * Queries recently played cached tracks belonging to the user's favorite albums.
     */
    @Query(
        """
        SELECT * FROM cached_recently_played_metadata
        WHERE isFavorite = 1
           OR EXISTS (
               SELECT 1 FROM pinned_items p
               WHERE UPPER(p.itemType) IN ('FAVORITE_ALBUM', 'ALBUM')
                 AND (
                     (TRIM(cached_recently_played_metadata.parentRatingKey) != '' AND (
                         p.itemId = cached_recently_played_metadata.parentRatingKey
                         OR p.itemId = 'album:' || cached_recently_played_metadata.parentRatingKey
                         OR p.itemId = 'fav_album:' || cached_recently_played_metadata.parentRatingKey
                     ))
                     OR (TRIM(cached_recently_played_metadata.album) != '' AND LOWER(TRIM(p.title)) = LOWER(TRIM(cached_recently_played_metadata.album))
                         AND (TRIM(p.subtitle) = '' OR LOWER(TRIM(p.subtitle)) = LOWER(TRIM(cached_recently_played_metadata.artist))))
                 )
           )
           OR EXISTS (
               SELECT 1 FROM favorite_tracks ft
               WHERE ft.ratingKey = cached_recently_played_metadata.ratingKey
                  OR (TRIM(ft.album) != '' AND LOWER(TRIM(ft.album)) = LOWER(TRIM(cached_recently_played_metadata.album))
                      AND (TRIM(ft.artist) = '' OR LOWER(TRIM(ft.artist)) = LOWER(TRIM(cached_recently_played_metadata.artist))))
           )
        ORDER BY
            CASE
                WHEN TRIM(lyrics) = '' THEN 0
                WHEN lyrics NOT LIKE '%[__:%.%]%' THEN 1
                ELSE 2
            END ASC,
            lastPlayedAt DESC
        LIMIT :limit
        """
    )
    suspend fun getCachedTracksForFavoriteAlbums(limit: Int = 150): List<RecentlyPlayedMetadataCacheEntity>

    @Query("SELECT * FROM indexed_tracks WHERE ratingKey = :ratingKey LIMIT 1")
    suspend fun getIndexedTrackByKey(ratingKey: String): IndexedTrackEntity?

    @Query("UPDATE cached_recently_played_metadata SET cachedAt = MAX(cachedAt, :accessedAt) WHERE ratingKey = :ratingKey")
    suspend fun touchCachedRecentlyPlayedAccess(ratingKey: String, accessedAt: Long = System.currentTimeMillis())

    /**
     * Evicts the least-recently-used rows from `cached_recently_played_metadata` when the cache
     * exceeds [maxEntries], preserving user favorites (`isFavorite = 1`) and the most recently
     * played or accessed tracks (`MAX(lastPlayedAt, cachedAt) DESC`).
     */
    @Query(
        """
        DELETE FROM cached_recently_played_metadata
        WHERE isFavorite = 0
          AND ratingKey NOT IN (
              SELECT ratingKey FROM cached_recently_played_metadata
              ORDER BY MAX(lastPlayedAt, cachedAt) DESC
              LIMIT :maxEntries
          )
        """
    )
    suspend fun trimCachedRecentlyPlayedToLruLimit(maxEntries: Int = 1500)

    @Query("DELETE FROM cached_recently_played_metadata WHERE ratingKey = :ratingKey")
    suspend fun deleteCachedRecentlyPlayed(ratingKey: String)

    @Query("DELETE FROM cached_recently_played_metadata")
    suspend fun clearCachedRecentlyPlayed()

    /**
     * Synchronizes any tracks with `lastViewedAt > 0` in `indexed_tracks` into
     * `cached_recently_played_metadata` so that tracks played across Plexamp devices
     * are automatically cached for offline metadata browsing.
     */
    @Query(
        """
        INSERT OR REPLACE INTO cached_recently_played_metadata (
            ratingKey,
            serverId,
            sectionId,
            parentRatingKey,
            title,
            artist,
            album,
            durationMs,
            streamUrl,
            thumbUrl,
            artistThumbUrl,
            year,
            genre,
            bitrate,
            format,
            trackIndex,
            isFavorite,
            lyrics,
            addedAt,
            lastPlayedAt,
            playCount,
            skipCount,
            lastSkippedAt,
            cachedAt,
            fileSizeBytes,
            filePath,
            languageCode,
            userRating
        )
        SELECT
            it.ratingKey,
            it.serverId,
            it.sectionId,
            it.parentRatingKey,
            it.title,
            it.artist,
            it.album,
            it.durationMs,
            it.streamUrl,
            it.thumbUrl,
            it.artistThumbUrl,
            it.year,
            it.genre,
            it.bitrate,
            it.format,
            it.trackIndex,
            it.isFavorite,
            COALESCE(NULLIF(it.lyrics, ''), COALESCE((SELECT c.lyrics FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), '')),
            it.addedAt,
            MAX(
                CASE WHEN it.lastViewedAt >= 946684800 AND it.lastViewedAt < 100000000000 THEN it.lastViewedAt * 1000 ELSE it.lastViewedAt END,
                COALESCE((SELECT c.lastPlayedAt FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), 0)
            ),
            MAX(
                it.viewCount,
                COALESCE((SELECT c.playCount FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), 1)
            ),
            MAX(
                it.skipCount,
                COALESCE((SELECT c.skipCount FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), 0),
                COALESCE((SELECT h.skipCount FROM track_listening_habits h WHERE h.ratingKey = it.ratingKey), 0)
            ),
            MAX(
                it.lastSkippedAt,
                COALESCE((SELECT c.lastSkippedAt FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), 0),
                COALESCE((SELECT h.lastSkippedAt FROM track_listening_habits h WHERE h.ratingKey = it.ratingKey), 0)
            ),
            :nowMs,
            MAX(
                it.fileSizeBytes,
                COALESCE((SELECT c.fileSizeBytes FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), 0)
            ),
            COALESCE(NULLIF(it.filePath, ''), COALESCE((SELECT c.filePath FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), '')),
            COALESCE(NULLIF(it.languageCode, ''), COALESCE((SELECT c.languageCode FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), '')),
            CASE WHEN it.userRating > 0.0 THEN it.userRating ELSE COALESCE((SELECT c.userRating FROM cached_recently_played_metadata c WHERE c.ratingKey = it.ratingKey), 0.0) END
        FROM indexed_tracks it
        WHERE it.serverId = :serverId
          AND it.lastViewedAt > 0
          AND it.viewCount > 0
        ORDER BY it.lastViewedAt DESC
        LIMIT 150
        """
    )
    suspend fun syncRecentlyPlayedMetadataCacheFromIndexedTracks(
        serverId: String,
        nowMs: Long = System.currentTimeMillis()
    )

    /**
     * Legacy helper retained for offline backup preservation tests; preserves actual `lastViewedAt`
     * timestamps (normalized from Unix seconds to milliseconds) instead of fabricating timestamps
     * from `addedAt` or `nowMs`.
     */
    @Query(
        """
        INSERT OR IGNORE INTO cached_recently_played_metadata (
            ratingKey,
            serverId,
            sectionId,
            parentRatingKey,
            title,
            artist,
            album,
            durationMs,
            streamUrl,
            thumbUrl,
            artistThumbUrl,
            year,
            genre,
            bitrate,
            format,
            trackIndex,
            isFavorite,
            lyrics,
            addedAt,
            lastPlayedAt,
            playCount,
            skipCount,
            lastSkippedAt,
            cachedAt,
            fileSizeBytes,
            filePath,
            languageCode,
            userRating
        )
        SELECT
            it.ratingKey,
            it.serverId,
            it.sectionId,
            it.parentRatingKey,
            it.title,
            it.artist,
            it.album,
            it.durationMs,
            it.streamUrl,
            it.thumbUrl,
            it.artistThumbUrl,
            it.year,
            it.genre,
            it.bitrate,
            it.format,
            it.trackIndex,
            it.isFavorite,
            it.lyrics,
            it.addedAt,
            CASE WHEN it.lastViewedAt >= 946684800 AND it.lastViewedAt < 100000000000 THEN it.lastViewedAt * 1000 WHEN it.lastViewedAt > 0 THEN it.lastViewedAt ELSE 0 END,
            CASE WHEN it.viewCount > 0 THEN it.viewCount ELSE 1 END,
            it.skipCount,
            it.lastSkippedAt,
            :nowMs,
            it.fileSizeBytes,
            it.filePath,
            it.languageCode,
            it.userRating
        FROM indexed_tracks it
        WHERE it.serverId = :serverId
          AND (it.lastViewedAt > 0 OR it.viewCount > 0)
        ORDER BY it.lastViewedAt DESC, it.viewCount DESC, it.addedAt DESC
        LIMIT 120
        """
    )
    suspend fun syncTopIndexedTracksIntoMetadataCache(
        serverId: String,
        nowMs: Long = System.currentTimeMillis()
    )

    /**
     * Removes any entries in `cached_recently_played_metadata` that correspond to tracks which
     * have never actually been played (`lastPlayedAt <= 0`, or zero play count / zero play timestamp
     * in `indexed_tracks` and absent from local `play_history`), cleaning up entries previously
     * polluted by scans or merely opening/visiting an album.
     */
    @Query(
        """
        DELETE FROM cached_recently_played_metadata
        WHERE (
            lastPlayedAt <= 0
            OR EXISTS (
                SELECT 1 FROM indexed_tracks it
                WHERE it.ratingKey = cached_recently_played_metadata.ratingKey
                  AND (it.lastViewedAt <= 0 OR it.viewCount <= 0)
            )
        )
          AND NOT EXISTS (
              SELECT 1 FROM play_history ph
              WHERE ph.ratingKey = cached_recently_played_metadata.ratingKey
          )
        """
    )
    suspend fun pruneUnplayedVisitedTracksFromMetadataCache()

    @Query(
        """
        UPDATE OR IGNORE indexed_tracks
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
          AND NOT EXISTS (SELECT 1 FROM plex_servers ps WHERE ps.id = indexed_tracks.serverId)
        """
    )
    suspend fun rebindOrphanedTracksToServer(activeServerId: String)

    @Query(
        """
        UPDATE OR IGNORE indexed_albums
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
          AND NOT EXISTS (SELECT 1 FROM plex_servers ps WHERE ps.id = indexed_albums.serverId)
        """
    )
    suspend fun rebindOrphanedAlbumsToServer(activeServerId: String)

    @Query(
        """
        UPDATE OR IGNORE indexed_artists
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
          AND NOT EXISTS (SELECT 1 FROM plex_servers ps WHERE ps.id = indexed_artists.serverId)
        """
    )
    suspend fun rebindOrphanedArtistsToServer(activeServerId: String)

    @Query(
        """
        UPDATE cached_recently_played_metadata
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local'
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
          AND NOT EXISTS (SELECT 1 FROM plex_servers ps WHERE ps.id = cached_recently_played_metadata.serverId)
        """
    )
    suspend fun rebindOrphanedMetadataCacheToServer(activeServerId: String)

    @Transaction
    suspend fun consolidateOrphanedLibraryToServer(activeServerId: String) {
        if (activeServerId.isBlank()) return
        rebindOrphanedTracksToServer(activeServerId)
        rebindOrphanedAlbumsToServer(activeServerId)
        rebindOrphanedArtistsToServer(activeServerId)
        rebindOrphanedMetadataCacheToServer(activeServerId)
    }

    @Query(
        """
        UPDATE OR IGNORE indexed_tracks
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
        """
    )
    suspend fun rebindAllTracksToServer(activeServerId: String)

    @Query(
        """
        UPDATE OR IGNORE indexed_albums
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
        """
    )
    suspend fun rebindAllAlbumsToServer(activeServerId: String)

    @Query(
        """
        UPDATE OR IGNORE indexed_artists
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
        """
    )
    suspend fun rebindAllArtistsToServer(activeServerId: String)

    @Query(
        """
        UPDATE cached_recently_played_metadata
        SET serverId = :activeServerId
        WHERE serverId != :activeServerId
          AND serverId != 'local_device'
          AND serverId NOT LIKE 'jellyfin_%'
          AND ratingKey NOT LIKE 'local_%'
          AND ratingKey NOT LIKE 'jf_%'
        """
    )
    suspend fun rebindAllMetadataCacheToServer(activeServerId: String)

    @Transaction
    suspend fun adoptAllIndexedLibraryToServer(activeServerId: String) {
        if (activeServerId.isBlank()) return
        rebindAllTracksToServer(activeServerId)
        rebindAllAlbumsToServer(activeServerId)
        rebindAllArtistsToServer(activeServerId)
        rebindAllMetadataCacheToServer(activeServerId)
    }

    // Self-healing repair queries restoring any on-device or Jellyfin rows previously misbound to a Plex serverId
    @Query("UPDATE OR IGNORE indexed_tracks SET serverId = 'local_device' WHERE serverId != 'local_device' AND ratingKey LIKE 'local_%'")
    suspend fun repairMisboundLocalTracks()

    @Query("UPDATE OR IGNORE indexed_albums SET serverId = 'local_device' WHERE serverId != 'local_device' AND ratingKey LIKE 'local_%'")
    suspend fun repairMisboundLocalAlbums()

    @Query("UPDATE OR IGNORE indexed_artists SET serverId = 'local_device' WHERE serverId != 'local_device' AND ratingKey LIKE 'local_%'")
    suspend fun repairMisboundLocalArtists()

    @Transaction
    suspend fun repairMisboundLocalLibrary() {
        repairMisboundLocalTracks()
        repairMisboundLocalAlbums()
        repairMisboundLocalArtists()
    }

    @Query("UPDATE OR IGNORE indexed_tracks SET serverId = :jellyfinSourceId WHERE serverId NOT LIKE 'jellyfin_%' AND ratingKey LIKE 'jf_%'")
    suspend fun repairMisboundJellyfinTracks(jellyfinSourceId: String)

    @Query("UPDATE OR IGNORE indexed_albums SET serverId = :jellyfinSourceId WHERE serverId NOT LIKE 'jellyfin_%' AND ratingKey LIKE 'jf_%'")
    suspend fun repairMisboundJellyfinAlbums(jellyfinSourceId: String)

    @Query("UPDATE OR IGNORE indexed_artists SET serverId = :jellyfinSourceId WHERE serverId NOT LIKE 'jellyfin_%' AND ratingKey LIKE 'jf_%'")
    suspend fun repairMisboundJellyfinArtists(jellyfinSourceId: String)

    @Transaction
    suspend fun repairMisboundJellyfinLibrary(jellyfinSourceId: String) {
        if (!jellyfinSourceId.startsWith("jellyfin_")) return
        repairMisboundJellyfinTracks(jellyfinSourceId)
        repairMisboundJellyfinAlbums(jellyfinSourceId)
        repairMisboundJellyfinArtists(jellyfinSourceId)
    }

    /**
     * Backfills `cached_recently_played_metadata` from `play_history` so existing local plays
     * are immediately available for offline browsing.
     */
    @Query(
        """
        INSERT OR IGNORE INTO cached_recently_played_metadata (
            ratingKey,
            serverId,
            sectionId,
            parentRatingKey,
            title,
            artist,
            album,
            durationMs,
            streamUrl,
            thumbUrl,
            artistThumbUrl,
            year,
            genre,
            bitrate,
            format,
            trackIndex,
            isFavorite,
            lyrics,
            addedAt,
            lastPlayedAt,
            playCount,
            skipCount,
            lastSkippedAt,
            cachedAt,
            fileSizeBytes,
            filePath,
            languageCode,
            userRating
        )
        SELECT
            ph.ratingKey,
            'local',
            '1',
            ph.parentRatingKey,
            ph.title,
            ph.artist,
            ph.album,
            ph.durationMs,
            ph.streamUrl,
            ph.thumbUrl,
            ph.artistThumbUrl,
            ph.year,
            ph.genre,
            ph.bitrate,
            ph.format,
            ph.trackIndex,
            ph.isFavorite,
            ph.lyrics,
            ph.playedAt,
            MAX(ph.playedAt),
            MAX(COUNT(*), MAX(ph.viewCount)),
            MAX(ph.skipCount),
            MAX(ph.lastSkippedAt),
            :nowMs,
            0,
            '',
            '',
            MAX(ph.userRating)
        FROM play_history ph
        WHERE TRIM(ph.ratingKey) != ''
        GROUP BY ph.ratingKey
        """
    )
    suspend fun backfillMetadataCacheFromPlayHistory(nowMs: Long = System.currentTimeMillis())

    // --- Smart Shuffle Listening Habits (Room SQLite) ---
    @Query("SELECT * FROM track_listening_habits ORDER BY updatedAt DESC")
    fun getAllListeningHabitsFlow(): Flow<List<TrackListeningHabitEntity>>

    @Query("SELECT * FROM track_listening_habits ORDER BY updatedAt DESC")
    suspend fun getAllListeningHabits(): List<TrackListeningHabitEntity>

    @Query("SELECT * FROM track_listening_habits WHERE ratingKey = :ratingKey LIMIT 1")
    suspend fun getListeningHabitByKey(ratingKey: String): TrackListeningHabitEntity?

    @Query("SELECT * FROM track_listening_habits WHERE ratingKey IN (:ratingKeys)")
    suspend fun getListeningHabitsForKeys(ratingKeys: List<String>): List<TrackListeningHabitEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertListeningHabit(habit: TrackListeningHabitEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertListeningHabitsBatch(habits: List<TrackListeningHabitEntity>)

    @Query("DELETE FROM track_listening_habits")
    suspend fun clearListeningHabits()

    /**
     * Synchronizes any play/skip telemetry from `cached_recently_played_metadata` and
     * `indexed_tracks` into `track_listening_habits` so Smart Shuffle immediately benefits
     * from both historical local plays and Plex server play counts.
     */
    @Query(
        """
        INSERT OR REPLACE INTO track_listening_habits (
            ratingKey,
            title,
            artist,
            album,
            playCount,
            completionCount,
            skipCount,
            lastPlayedAt,
            lastSkippedAt,
            totalListenDurationMs,
            updatedAt
        )
        SELECT
            c.ratingKey,
            c.title,
            c.artist,
            c.album,
            MAX(c.playCount, COALESCE((SELECT h.playCount FROM track_listening_habits h WHERE h.ratingKey = c.ratingKey), 0)),
            COALESCE((SELECT h.completionCount FROM track_listening_habits h WHERE h.ratingKey = c.ratingKey), CASE WHEN c.playCount > c.skipCount THEN c.playCount - c.skipCount ELSE 0 END),
            MAX(c.skipCount, COALESCE((SELECT h.skipCount FROM track_listening_habits h WHERE h.ratingKey = c.ratingKey), 0)),
            MAX(c.lastPlayedAt, COALESCE((SELECT h.lastPlayedAt FROM track_listening_habits h WHERE h.ratingKey = c.ratingKey), 0)),
            MAX(c.lastSkippedAt, COALESCE((SELECT h.lastSkippedAt FROM track_listening_habits h WHERE h.ratingKey = c.ratingKey), 0)),
            COALESCE((SELECT h.totalListenDurationMs FROM track_listening_habits h WHERE h.ratingKey = c.ratingKey), c.durationMs * c.playCount),
            :nowMs
        FROM cached_recently_played_metadata c
        WHERE TRIM(c.ratingKey) != ''
        """
    )
    suspend fun syncListeningHabitsFromRecentlyPlayedCache(nowMs: Long = System.currentTimeMillis())

    // --- Offline Playlist Caching & Bidirectional Plex Sync (Room v11) ---
    @Query("SELECT * FROM cached_playlists WHERE isDeletedLocally = 0 ORDER BY updatedAtMs DESC")
    fun getVisiblePlaylistsFlow(): Flow<List<CachedPlaylistEntity>>

    @Query("SELECT * FROM cached_playlists WHERE isDeletedLocally = 0 AND (serverId = :serverId OR serverId = '') ORDER BY updatedAtMs DESC")
    fun getVisiblePlaylistsForServerFlow(serverId: String): Flow<List<CachedPlaylistEntity>>

    @Query("SELECT * FROM cached_playlists WHERE isDeletedLocally = 0 AND (serverId = :serverId OR serverId = '') ORDER BY updatedAtMs DESC")
    suspend fun getVisiblePlaylistsForServer(serverId: String): List<CachedPlaylistEntity>

    @Query("SELECT * FROM cached_playlists ORDER BY updatedAtMs DESC")
    suspend fun getAllCachedPlaylists(): List<CachedPlaylistEntity>

    @Query("SELECT * FROM cached_playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getCachedPlaylistById(playlistId: String): CachedPlaylistEntity?

    @Query("SELECT * FROM cached_playlists WHERE serverId = :serverId AND plexRatingKey = :plexRatingKey LIMIT 1")
    suspend fun getCachedPlaylistByPlexKey(serverId: String, plexRatingKey: String): CachedPlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedPlaylist(playlist: CachedPlaylistEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedPlaylists(playlists: List<CachedPlaylistEntity>)

    @Query("UPDATE cached_playlists SET isDeletedLocally = 1, updatedAtMs = :updatedAtMs WHERE id = :playlistId")
    suspend fun markCachedPlaylistDeletedLocally(playlistId: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM cached_playlists WHERE id = :playlistId")
    suspend fun deleteCachedPlaylistById(playlistId: String)

    @Query("SELECT * FROM cached_playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC")
    fun getPlaylistTracksFlow(playlistId: String): Flow<List<CachedPlaylistTrackEntity>>

    @Query("SELECT * FROM cached_playlist_tracks ORDER BY playlistId ASC, position ASC")
    fun getAllPlaylistTracksFlow(): Flow<List<CachedPlaylistTrackEntity>>

    @Query("SELECT * FROM cached_playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getPlaylistTracks(playlistId: String): List<CachedPlaylistTrackEntity>

    @Query("SELECT * FROM cached_playlist_tracks WHERE trackRatingKey = :ratingKey ORDER BY cachedAtMs DESC LIMIT 1")
    suspend fun getPlaylistTrackMetadataByRatingKey(ratingKey: String): CachedPlaylistTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTracks(tracks: List<CachedPlaylistTrackEntity>)

    @Query("DELETE FROM cached_playlist_tracks WHERE playlistId = :playlistId")
    suspend fun deletePlaylistTracks(playlistId: String)

    @Query("UPDATE cached_playlist_tracks SET userRating = :userRating, isFavorite = :isFavorite WHERE trackRatingKey = :ratingKey")
    suspend fun updateCachedPlaylistTrackRating(ratingKey: String, userRating: Float, isFavorite: Boolean)

    @Transaction
    suspend fun upsertPlaylistWithTracks(
        playlist: CachedPlaylistEntity,
        tracks: List<CachedPlaylistTrackEntity>
    ) {
        upsertCachedPlaylist(playlist)
        deletePlaylistTracks(playlist.id)
        if (tracks.isNotEmpty()) {
            insertPlaylistTracks(tracks)
        }
    }

    @Transaction
    suspend fun deletePlaylistAndTracks(playlistId: String) {
        deletePlaylistTracks(playlistId)
        deleteCachedPlaylistById(playlistId)
    }

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :serverId AND ratingKey IN (:ratingKeys)")
    suspend fun getIndexedTracksByKeys(serverId: String, ratingKeys: List<String>): List<IndexedTrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueuePlaylistMutation(mutation: PendingPlaylistMutationEntity): Long

    @Query("SELECT * FROM pending_playlist_mutations WHERE serverId = :serverId AND isFailed = 0 ORDER BY createdAtMs ASC, id ASC")
    suspend fun getPendingPlaylistMutationsForServer(serverId: String): List<PendingPlaylistMutationEntity>

    @Query("SELECT * FROM pending_playlist_mutations WHERE serverId = :serverId ORDER BY createdAtMs ASC, id ASC")
    suspend fun getAllPlaylistMutationsForServer(serverId: String): List<PendingPlaylistMutationEntity>

    @Query("SELECT * FROM pending_playlist_mutations WHERE playlistId = :playlistId ORDER BY createdAtMs ASC, id ASC")
    suspend fun getPlaylistMutationsForPlaylist(playlistId: String): List<PendingPlaylistMutationEntity>

    @Query("SELECT * FROM pending_playlist_mutations ORDER BY createdAtMs ASC, id ASC")
    suspend fun getAllPendingPlaylistMutations(): List<PendingPlaylistMutationEntity>

    @Query("SELECT COUNT(*) FROM pending_playlist_mutations WHERE isFailed = 0")
    fun getPendingPlaylistMutationCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_playlist_mutations WHERE isFailed = 0")
    suspend fun getPendingPlaylistMutationCount(): Int

    @Query("SELECT COUNT(*) FROM pending_playlist_mutations WHERE isFailed = 1")
    fun getFailedPlaylistMutationCountFlow(): Flow<Int>

    @Query("DELETE FROM pending_playlist_mutations WHERE id = :id")
    suspend fun deletePendingPlaylistMutation(id: Long)

    @Query("DELETE FROM pending_playlist_mutations WHERE playlistId = :playlistId")
    suspend fun deletePendingPlaylistMutationsForPlaylist(playlistId: String)

    @Query("UPDATE pending_playlist_mutations SET plexRatingKey = :plexRatingKey WHERE playlistId = :playlistId")
    suspend fun updatePendingPlaylistMutationPlexKey(playlistId: String, plexRatingKey: String)

    @Query("UPDATE pending_playlist_mutations SET retryCount = retryCount + 1 WHERE id = :id")
    suspend fun incrementPendingPlaylistMutationRetry(id: Long)

    @Query(
        """
        UPDATE pending_playlist_mutations
        SET retryCount = :retryCount, lastError = :lastError, isFailed = :isFailed
        WHERE id = :id
        """
    )
    suspend fun recordPendingPlaylistMutationFailure(
        id: Long,
        retryCount: Int,
        lastError: String,
        isFailed: Boolean
    )

    @Query(
        """
        UPDATE pending_playlist_mutations
        SET retryCount = 0, lastError = '', isFailed = 0
        WHERE playlistId = :playlistId
        """
    )
    suspend fun resetFailedMutationsForPlaylist(playlistId: String)

    @Query(
        """
        UPDATE cached_playlists
        SET syncState = :syncState, syncErrorMessage = :syncErrorMessage, updatedAtMs = :updatedAtMs
        WHERE id = :playlistId
        """
    )
    suspend fun updateCachedPlaylistSyncStatus(
        playlistId: String,
        syncState: String,
        syncErrorMessage: String,
        updatedAtMs: Long = System.currentTimeMillis()
    )

    @Query("SELECT * FROM cached_playlists WHERE serverId = :serverId")
    suspend fun getCachedPlaylistsForServer(serverId: String): List<CachedPlaylistEntity>

    @Query("SELECT * FROM cached_playlist_tracks WHERE serverId = :serverId")
    suspend fun getCachedPlaylistTracksForServer(serverId: String): List<CachedPlaylistTrackEntity>

    @Query("UPDATE cached_playlists SET thumbUrl = :thumbUrl WHERE id = :playlistId")
    suspend fun updateCachedPlaylistThumbUrl(playlistId: String, thumbUrl: String)

    @Query(
        """
        UPDATE cached_playlist_tracks
        SET streamUrl = :streamUrl, thumbUrl = :thumbUrl, artistThumbUrl = :artistThumbUrl
        WHERE playlistId = :playlistId AND position = :position
        """
    )
    suspend fun updateCachedPlaylistTrackUrls(
        playlistId: String,
        position: Int,
        streamUrl: String,
        thumbUrl: String,
        artistThumbUrl: String
    )

    @Query("DELETE FROM cached_playlist_tracks WHERE serverId = :serverId")
    suspend fun clearCachedPlaylistTracksForServer(serverId: String)

    @Query("DELETE FROM cached_playlists WHERE serverId = :serverId")
    suspend fun clearCachedPlaylistsForServer(serverId: String)

    @Query("DELETE FROM pending_playlist_mutations WHERE serverId = :serverId")
    suspend fun clearPendingPlaylistMutationsForServer(serverId: String)

    @Transaction
    suspend fun clearPlaylistsForServer(serverId: String) {
        if (serverId.isBlank()) return
        clearPendingPlaylistMutationsForServer(serverId)
        clearCachedPlaylistTracksForServer(serverId)
        clearCachedPlaylistsForServer(serverId)
    }

    // --- Server-Scoped Key Lookups & Cascading Cache Purge ---
    @Query("SELECT ratingKey FROM indexed_albums WHERE serverId = :serverId")
    suspend fun getAlbumRatingKeysForServer(serverId: String): List<String>

    @Query("SELECT ratingKey FROM indexed_artists WHERE serverId = :serverId")
    suspend fun getArtistRatingKeysForServer(serverId: String): List<String>

    @Query("SELECT ratingKey FROM cached_recently_played_metadata WHERE serverId = :serverId")
    suspend fun getCachedRecentlyPlayedRatingKeysForServer(serverId: String): List<String>

    @Query("SELECT DISTINCT trackRatingKey FROM cached_playlist_tracks WHERE serverId = :serverId")
    suspend fun getCachedPlaylistTrackRatingKeysForServer(serverId: String): List<String>

    @Query("SELECT DISTINCT ratingKey FROM indexed_tracks WHERE serverId != :excludedServerId AND TRIM(serverId) != ''")
    suspend fun getTrackRatingKeysExcludingServer(excludedServerId: String): List<String>

    @Query("SELECT DISTINCT ratingKey FROM indexed_albums WHERE serverId != :excludedServerId AND TRIM(serverId) != ''")
    suspend fun getAlbumRatingKeysExcludingServer(excludedServerId: String): List<String>

    @Query("SELECT DISTINCT ratingKey FROM indexed_artists WHERE serverId != :excludedServerId AND TRIM(serverId) != ''")
    suspend fun getArtistRatingKeysExcludingServer(excludedServerId: String): List<String>

    @Query("SELECT DISTINCT ratingKey FROM cached_recently_played_metadata WHERE serverId != :excludedServerId AND serverId != 'local' AND TRIM(serverId) != ''")
    suspend fun getCachedRecentlyPlayedRatingKeysExcludingServer(excludedServerId: String): List<String>

    @Query("SELECT DISTINCT trackRatingKey FROM cached_playlist_tracks WHERE serverId != :excludedServerId AND TRIM(serverId) != ''")
    suspend fun getCachedPlaylistTrackRatingKeysExcludingServer(excludedServerId: String): List<String>

    @Query("DELETE FROM cached_recently_played_metadata WHERE serverId = :serverId")
    suspend fun clearCachedRecentlyPlayedForServer(serverId: String)

    @Query("DELETE FROM cached_recently_played_metadata WHERE ratingKey IN (:ratingKeys)")
    suspend fun deleteCachedRecentlyPlayedByKeys(ratingKeys: List<String>)

    @Query("SELECT * FROM cached_recently_played_metadata WHERE serverId = 'local'")
    suspend fun getLocalCachedRecentlyPlayedMetadata(): List<RecentlyPlayedMetadataCacheEntity>

    @Query("SELECT * FROM play_history ORDER BY playedAt DESC")
    suspend fun getAllPlayHistory(): List<PlayHistoryEntity>

    @Query("DELETE FROM play_history WHERE ratingKey IN (:ratingKeys)")
    suspend fun deletePlayHistoryByRatingKeys(ratingKeys: List<String>)

    @Query("DELETE FROM play_history WHERE id IN (:ids)")
    suspend fun deletePlayHistoryByIds(ids: List<Long>)

    @Query("DELETE FROM favorite_tracks WHERE ratingKey IN (:ratingKeys)")
    suspend fun deleteFavoritesByRatingKeys(ratingKeys: List<String>)

    @Query("DELETE FROM favorite_tracks")
    suspend fun clearAllFavorites()

    @Query("DELETE FROM pinned_items WHERE itemId IN (:itemIds)")
    suspend fun deletePinnedItemsByIds(itemIds: List<String>)

    @Query("DELETE FROM pinned_items")
    suspend fun clearAllPinnedItems()

    @Query("DELETE FROM track_listening_habits WHERE ratingKey IN (:ratingKeys)")
    suspend fun deleteListeningHabitsByKeys(ratingKeys: List<String>)

    @Query("DELETE FROM cached_playlist_tracks WHERE serverId = '' AND trackRatingKey IN (:ratingKeys)")
    suspend fun deleteUnscopedPlaylistTracksByKeys(ratingKeys: List<String>)

    @Query("SELECT * FROM cached_playlist_tracks WHERE serverId = ''")
    suspend fun getUnscopedPlaylistTracks(): List<CachedPlaylistTrackEntity>

    @Query("DELETE FROM cached_playlist_tracks WHERE playlistId = :playlistId AND position IN (:positions)")
    suspend fun deletePlaylistTracksAtPositions(playlistId: String, positions: List<Int>)

    @Query("DELETE FROM cached_playlist_tracks WHERE playlistId IN (SELECT id FROM cached_playlists WHERE isSystemPlaylist = 1 OR id = 'pl_guest_dj_session')")
    suspend fun clearSystemAndSessionPlaylistTracks()

    @Query("DELETE FROM cached_playlists WHERE isSystemPlaylist = 1 OR id = 'pl_guest_dj_session'")
    suspend fun clearSystemAndSessionPlaylists()

    @Query("DELETE FROM cached_playlist_tracks")
    suspend fun clearAllCachedPlaylistTracks()

    @Query("DELETE FROM cached_playlists")
    suspend fun clearAllCachedPlaylists()

    @Query("DELETE FROM pending_playlist_mutations")
    suspend fun clearAllPendingPlaylistMutations()

    @Query("SELECT * FROM cached_recently_played_metadata WHERE (serverId = :serverId OR serverId = 'local') AND lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT :limit")
    suspend fun getCachedRecentlyPlayedMetadataForServer(serverId: String, limit: Int = 150): List<RecentlyPlayedMetadataCacheEntity>

    @Query("SELECT COUNT(*) FROM cached_recently_played_metadata WHERE (serverId = :serverId OR serverId = 'local') AND lastPlayedAt > 0")
    fun getCachedRecentlyPlayedCountForServerFlow(serverId: String): Flow<Int>
}
