package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalLibraryDao {

    // ==========================================
    // Registered SAF Local Music Folders
    // ==========================================

    @Query("SELECT * FROM local_music_folders ORDER BY addedAtMs ASC")
    fun getAllFoldersFlow(): Flow<List<LocalMusicFolderEntity>>

    @Query("SELECT * FROM local_music_folders ORDER BY addedAtMs ASC")
    suspend fun getAllFolders(): List<LocalMusicFolderEntity>

    @Query("SELECT * FROM local_music_folders WHERE isEnabled = 1 ORDER BY addedAtMs ASC")
    suspend fun getEnabledFolders(): List<LocalMusicFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: LocalMusicFolderEntity)

    @Query("UPDATE local_music_folders SET trackCount = :trackCount, lastScannedAtMs = :scannedAtMs WHERE treeUri = :treeUri")
    suspend fun updateFolderScanStats(treeUri: String, trackCount: Int, scannedAtMs: Long)

    @Query("UPDATE local_music_folders SET isEnabled = :enabled WHERE treeUri = :treeUri")
    suspend fun updateFolderEnabled(treeUri: String, enabled: Boolean)

    @Query("DELETE FROM local_music_folders WHERE treeUri = :treeUri")
    suspend fun deleteFolder(treeUri: String)

    // ==========================================
    // On-Device Acoustic Sonic Profiles
    // ==========================================

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSonicProfile(profile: TrackSonicProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSonicProfilesBatch(profiles: List<TrackSonicProfileEntity>)

    @Query("SELECT * FROM track_sonic_profiles WHERE sourceId = :sourceId AND ratingKey = :ratingKey LIMIT 1")
    suspend fun getSonicProfile(sourceId: String, ratingKey: String): TrackSonicProfileEntity?

    @Query("SELECT * FROM track_sonic_profiles WHERE ratingKey = :ratingKey LIMIT 1")
    suspend fun getSonicProfileByRatingKey(ratingKey: String): TrackSonicProfileEntity?

    @Query("SELECT * FROM track_sonic_profiles WHERE sourceId = :sourceId")
    suspend fun getSonicProfilesForSource(sourceId: String): List<TrackSonicProfileEntity>

    @Query("SELECT * FROM track_sonic_profiles WHERE sourceId = :sourceId")
    fun getSonicProfilesForSourceFlow(sourceId: String): Flow<List<TrackSonicProfileEntity>>

    @Query("SELECT * FROM track_sonic_profiles")
    suspend fun getAllSonicProfiles(): List<TrackSonicProfileEntity>

    @Query("SELECT COUNT(*) FROM track_sonic_profiles WHERE sourceId = :sourceId AND analyzerVersion >= :minVersion")
    fun getAnalyzedCountForSourceFlow(sourceId: String, minVersion: Int = 1): Flow<Int>

    @Query("SELECT COUNT(*) FROM track_sonic_profiles WHERE sourceId = :sourceId AND analyzerVersion >= :minVersion")
    suspend fun getAnalyzedCountForSource(sourceId: String, minVersion: Int = 1): Int

    @Query("SELECT COUNT(*) FROM track_sonic_profiles WHERE sourceId != :localSourceId AND analyzerVersion >= :minVersion")
    fun getCachedServerProfilesCountFlow(localSourceId: String, minVersion: Int = 1): Flow<Int>

    @Query("SELECT ratingKey FROM track_sonic_profiles WHERE sourceId = :sourceId AND analyzerVersion >= :minVersion")
    suspend fun getAnalyzedRatingKeysForSource(sourceId: String, minVersion: Int = 1): List<String>

    @Query("DELETE FROM track_sonic_profiles WHERE sourceId = :sourceId AND ratingKey IN (:ratingKeys)")
    suspend fun deleteSonicProfilesByKeys(sourceId: String, ratingKeys: List<String>)

    @Query("DELETE FROM track_sonic_profiles WHERE sourceId = :sourceId")
    suspend fun clearSonicProfilesForSource(sourceId: String)

    @Query("DELETE FROM track_sonic_profiles")
    suspend fun clearAllSonicProfiles()

    // Helper queries for folder-scoped cleanup of indexed local items
    @Query("SELECT * FROM indexed_tracks WHERE serverId = :localSourceId AND sectionId = :folderTreeUri")
    suspend fun getLocalTracksInFolder(localSourceId: String, folderTreeUri: String): List<IndexedTrackEntity>

    @Query("SELECT * FROM indexed_tracks WHERE serverId = :localSourceId")
    suspend fun getAllLocalIndexedTracks(localSourceId: String): List<IndexedTrackEntity>

    @Query("DELETE FROM indexed_tracks WHERE serverId = :localSourceId AND sectionId = :folderTreeUri")
    suspend fun deleteLocalTracksInFolder(localSourceId: String, folderTreeUri: String)

    @Query("DELETE FROM indexed_albums WHERE serverId = :localSourceId")
    suspend fun clearLocalIndexedAlbums(localSourceId: String)

    @Query("DELETE FROM indexed_artists WHERE serverId = :localSourceId")
    suspend fun clearLocalIndexedArtists(localSourceId: String)

    // Jellyfin offline indexed catalog queries (namespaced by serverId LIKE 'jellyfin_%')
    @Query("SELECT * FROM indexed_tracks WHERE serverId LIKE :prefixPattern ORDER BY title COLLATE NOCASE ASC")
    fun getTracksByServerPrefixFlow(prefixPattern: String): Flow<List<IndexedTrackEntity>>

    @Query("SELECT * FROM indexed_albums WHERE serverId LIKE :prefixPattern ORDER BY title COLLATE NOCASE ASC")
    fun getAlbumsByServerPrefixFlow(prefixPattern: String): Flow<List<IndexedAlbumEntity>>

    @Query("SELECT * FROM indexed_artists WHERE serverId LIKE :prefixPattern ORDER BY name COLLATE NOCASE ASC")
    fun getArtistsByServerPrefixFlow(prefixPattern: String): Flow<List<IndexedArtistEntity>>

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId LIKE :prefixPattern")
    fun observeTrackCountByServerPrefixFlow(prefixPattern: String): Flow<Int>

    @Query("SELECT * FROM indexed_tracks WHERE serverId LIKE :prefixPattern ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getTracksByServerPrefixPaged(prefixPattern: String, limit: Int, offset: Int): List<IndexedTrackEntity>

    @Query("SELECT COUNT(*) FROM indexed_albums WHERE serverId LIKE :prefixPattern")
    fun observeAlbumCountByServerPrefixFlow(prefixPattern: String): Flow<Int>

    @Query("SELECT * FROM indexed_albums WHERE serverId LIKE :prefixPattern ORDER BY title COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getAlbumsByServerPrefixPaged(prefixPattern: String, limit: Int, offset: Int): List<IndexedAlbumEntity>

    @Query("SELECT COUNT(*) FROM indexed_artists WHERE serverId LIKE :prefixPattern")
    fun observeArtistCountByServerPrefixFlow(prefixPattern: String): Flow<Int>

    @Query("SELECT * FROM indexed_artists WHERE serverId LIKE :prefixPattern ORDER BY name COLLATE NOCASE ASC LIMIT :limit OFFSET :offset")
    suspend fun getArtistsByServerPrefixPaged(prefixPattern: String, limit: Int, offset: Int): List<IndexedArtistEntity>

    @Query("SELECT COUNT(*) FROM indexed_tracks WHERE serverId = :serverId")
    fun observeTrackCountForServerFlow(serverId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM indexed_albums WHERE serverId = :serverId")
    fun observeAlbumCountForServerFlow(serverId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM indexed_artists WHERE serverId = :serverId")
    fun observeArtistCountForServerFlow(serverId: String): Flow<Int>

    @Query("DELETE FROM indexed_tracks WHERE serverId = :serverId")
    suspend fun clearIndexedTracksForSource(serverId: String)

    @Query("DELETE FROM indexed_albums WHERE serverId = :serverId")
    suspend fun clearIndexedAlbumsForSource(serverId: String)

    @Query("DELETE FROM indexed_artists WHERE serverId = :serverId")
    suspend fun clearIndexedArtistsForSource(serverId: String)
}
