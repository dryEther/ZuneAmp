package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PlexServerEntity::class,
        FavoriteTrackEntity::class,
        PlayHistoryEntity::class,
        PinnedItemEntity::class,
        IndexedTrackEntity::class,
        IndexedAlbumEntity::class,
        IndexedArtistEntity::class,
        RecentlyPlayedMetadataCacheEntity::class,
        TrackListeningHabitEntity::class,
        CachedPlaylistEntity::class,
        CachedPlaylistTrackEntity::class,
        PendingPlaylistMutationEntity::class,
        LocalMusicFolderEntity::class,
        TrackSonicProfileEntity::class
    ],
    version = 13,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun plexDao(): PlexDao
    abstract fun localLibraryDao(): LocalLibraryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private data class ColSpec(
            val name: String,
            val sqlType: String,
            val defaultSqlLiteral: String
        )

        private fun getExistingColumns(db: SupportSQLiteDatabase, tableName: String): Set<String> {
            val cols = mutableSetOf<String>()
            try {
                db.query("PRAGMA table_info(`$tableName`)").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0) {
                            cols.add(cursor.getString(nameIdx))
                        }
                    }
                }
            } catch (_: Exception) {
            }
            return cols
        }

        private fun migrateTablePreservingData(
            db: SupportSQLiteDatabase,
            tableName: String,
            createTableSql: String,
            columns: List<ColSpec>
        ) {
            val existing = getExistingColumns(db, tableName)
            if (existing.isEmpty()) {
                db.execSQL(createTableSql)
                return
            }
            val expectedNames = columns.map { it.name }.toSet()
            if (existing == expectedNames) {
                return
            }
            val tempTable = "${tableName}_mig_v10"
            db.execSQL("DROP TABLE IF EXISTS `$tempTable`")
            val createTempSql = createTableSql.replaceFirst(
                "CREATE TABLE IF NOT EXISTS `$tableName`",
                "CREATE TABLE IF NOT EXISTS `$tempTable`"
            )
            db.execSQL(createTempSql)

            val colListSql = columns.joinToString(", ") { "`${it.name}`" }
            val selectListSql = columns.joinToString(", ") { col ->
                if (existing.contains(col.name)) {
                    "COALESCE(`${col.name}`, ${col.defaultSqlLiteral})"
                } else {
                    col.defaultSqlLiteral
                }
            }
            try {
                db.execSQL("INSERT OR IGNORE INTO `$tempTable` ($colListSql) SELECT $selectListSql FROM `$tableName`")
            } catch (_: Exception) {
            }
            db.execSQL("DROP TABLE `$tableName`")
            db.execSQL("ALTER TABLE `$tempTable` RENAME TO `$tableName`")
        }

        private fun ensureV10Schema(db: SupportSQLiteDatabase) {
            migrateTablePreservingData(
                db = db,
                tableName = "plex_servers",
                createTableSql = "CREATE TABLE IF NOT EXISTS `plex_servers` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `serverUrl` TEXT NOT NULL, `token` TEXT NOT NULL, `selectedSectionIds` TEXT NOT NULL, `availableSectionsJson` TEXT NOT NULL, `isActive` INTEGER NOT NULL, `backgroundSyncEnabled` INTEGER NOT NULL, `lastSyncedAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                columns = listOf(
                    ColSpec("id", "TEXT", "''"),
                    ColSpec("name", "TEXT", "'Plex Media Server'"),
                    ColSpec("serverUrl", "TEXT", "''"),
                    ColSpec("token", "TEXT", "''"),
                    ColSpec("selectedSectionIds", "TEXT", "'1'"),
                    ColSpec("availableSectionsJson", "TEXT", "''"),
                    ColSpec("isActive", "INTEGER", "0"),
                    ColSpec("backgroundSyncEnabled", "INTEGER", "1"),
                    ColSpec("lastSyncedAt", "INTEGER", "0"),
                    ColSpec("createdAt", "INTEGER", "0")
                )
            )

            migrateTablePreservingData(
                db = db,
                tableName = "favorite_tracks",
                createTableSql = "CREATE TABLE IF NOT EXISTS `favorite_tracks` (`ratingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`ratingKey`))",
                columns = listOf(
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("artist", "TEXT", "''"),
                    ColSpec("album", "TEXT", "''"),
                    ColSpec("durationMs", "INTEGER", "0"),
                    ColSpec("streamUrl", "TEXT", "''"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("artistThumbUrl", "TEXT", "''"),
                    ColSpec("addedAt", "INTEGER", "0")
                )
            )

            migrateTablePreservingData(
                db = db,
                tableName = "play_history",
                createTableSql = "CREATE TABLE IF NOT EXISTS `play_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ratingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `playedAt` INTEGER NOT NULL, `parentRatingKey` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `viewCount` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `skipCount` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `userRating` REAL NOT NULL)",
                columns = listOf(
                    ColSpec("id", "INTEGER", "0"),
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("artist", "TEXT", "''"),
                    ColSpec("album", "TEXT", "''"),
                    ColSpec("durationMs", "INTEGER", "0"),
                    ColSpec("streamUrl", "TEXT", "''"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("playedAt", "INTEGER", "0"),
                    ColSpec("parentRatingKey", "TEXT", "''"),
                    ColSpec("artistThumbUrl", "TEXT", "''"),
                    ColSpec("year", "INTEGER", "0"),
                    ColSpec("genre", "TEXT", "'Music'"),
                    ColSpec("bitrate", "TEXT", "''"),
                    ColSpec("format", "TEXT", "''"),
                    ColSpec("trackIndex", "INTEGER", "1"),
                    ColSpec("isFavorite", "INTEGER", "0"),
                    ColSpec("viewCount", "INTEGER", "1"),
                    ColSpec("lyrics", "TEXT", "''"),
                    ColSpec("skipCount", "INTEGER", "0"),
                    ColSpec("lastSkippedAt", "INTEGER", "0"),
                    ColSpec("userRating", "REAL", "0.0")
                )
            )

            migrateTablePreservingData(
                db = db,
                tableName = "pinned_items",
                createTableSql = "CREATE TABLE IF NOT EXISTS `pinned_items` (`itemId` TEXT NOT NULL, `itemType` TEXT NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `colorHex` INTEGER NOT NULL, `pinnedAt` INTEGER NOT NULL, PRIMARY KEY(`itemId`))",
                columns = listOf(
                    ColSpec("itemId", "TEXT", "''"),
                    ColSpec("itemType", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("subtitle", "TEXT", "''"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("colorHex", "INTEGER", "0"),
                    ColSpec("pinnedAt", "INTEGER", "0")
                )
            )

            migrateTablePreservingData(
                db = db,
                tableName = "indexed_tracks",
                createTableSql = "CREATE TABLE IF NOT EXISTS `indexed_tracks` (`serverId` TEXT NOT NULL, `ratingKey` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `parentRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastViewedAt` INTEGER NOT NULL, `viewCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `filePath` TEXT NOT NULL, `languageCode` TEXT NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`serverId`, `ratingKey`))",
                columns = listOf(
                    ColSpec("serverId", "TEXT", "''"),
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("sectionId", "TEXT", "'1'"),
                    ColSpec("parentRatingKey", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("artist", "TEXT", "''"),
                    ColSpec("album", "TEXT", "''"),
                    ColSpec("durationMs", "INTEGER", "0"),
                    ColSpec("streamUrl", "TEXT", "''"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("artistThumbUrl", "TEXT", "''"),
                    ColSpec("year", "INTEGER", "0"),
                    ColSpec("genre", "TEXT", "'Music'"),
                    ColSpec("bitrate", "TEXT", "''"),
                    ColSpec("format", "TEXT", "''"),
                    ColSpec("trackIndex", "INTEGER", "0"),
                    ColSpec("isFavorite", "INTEGER", "0"),
                    ColSpec("lyrics", "TEXT", "''"),
                    ColSpec("addedAt", "INTEGER", "0"),
                    ColSpec("lastViewedAt", "INTEGER", "0"),
                    ColSpec("viewCount", "INTEGER", "0"),
                    ColSpec("skipCount", "INTEGER", "0"),
                    ColSpec("lastSkippedAt", "INTEGER", "0"),
                    ColSpec("fileSizeBytes", "INTEGER", "0"),
                    ColSpec("filePath", "TEXT", "''"),
                    ColSpec("languageCode", "TEXT", "''"),
                    ColSpec("userRating", "REAL", "0.0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_sectionId` ON `indexed_tracks` (`serverId`, `sectionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_title` ON `indexed_tracks` (`serverId`, `title`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_artist` ON `indexed_tracks` (`serverId`, `artist`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_album` ON `indexed_tracks` (`serverId`, `album`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_addedAt` ON `indexed_tracks` (`serverId`, `addedAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_lastViewedAt` ON `indexed_tracks` (`serverId`, `lastViewedAt`)")

            migrateTablePreservingData(
                db = db,
                tableName = "indexed_albums",
                createTableSql = "CREATE TABLE IF NOT EXISTS `indexed_albums` (`serverId` TEXT NOT NULL, `ratingKey` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `year` INTEGER NOT NULL, `thumbUrl` TEXT NOT NULL, `trackCount` INTEGER NOT NULL, `genre` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastViewedAt` INTEGER NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`serverId`, `ratingKey`))",
                columns = listOf(
                    ColSpec("serverId", "TEXT", "''"),
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("sectionId", "TEXT", "'1'"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("artist", "TEXT", "''"),
                    ColSpec("year", "INTEGER", "0"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("trackCount", "INTEGER", "0"),
                    ColSpec("genre", "TEXT", "'Music'"),
                    ColSpec("addedAt", "INTEGER", "0"),
                    ColSpec("lastViewedAt", "INTEGER", "0"),
                    ColSpec("userRating", "REAL", "0.0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_sectionId` ON `indexed_albums` (`serverId`, `sectionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_title` ON `indexed_albums` (`serverId`, `title`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_artist` ON `indexed_albums` (`serverId`, `artist`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_addedAt` ON `indexed_albums` (`serverId`, `addedAt`)")

            migrateTablePreservingData(
                db = db,
                tableName = "indexed_artists",
                createTableSql = "CREATE TABLE IF NOT EXISTS `indexed_artists` (`serverId` TEXT NOT NULL, `ratingKey` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `bio` TEXT NOT NULL, `albumCount` INTEGER NOT NULL, `trackCount` INTEGER NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`serverId`, `ratingKey`))",
                columns = listOf(
                    ColSpec("serverId", "TEXT", "''"),
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("sectionId", "TEXT", "'1'"),
                    ColSpec("name", "TEXT", "''"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("bio", "TEXT", "''"),
                    ColSpec("albumCount", "INTEGER", "0"),
                    ColSpec("trackCount", "INTEGER", "0"),
                    ColSpec("userRating", "REAL", "0.0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_artists_serverId_sectionId` ON `indexed_artists` (`serverId`, `sectionId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_artists_serverId_name` ON `indexed_artists` (`serverId`, `name`)")

            migrateTablePreservingData(
                db = db,
                tableName = "cached_recently_played_metadata",
                createTableSql = "CREATE TABLE IF NOT EXISTS `cached_recently_played_metadata` (`ratingKey` TEXT NOT NULL, `serverId` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `parentRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `cachedAt` INTEGER NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `filePath` TEXT NOT NULL, `languageCode` TEXT NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`ratingKey`))",
                columns = listOf(
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("serverId", "TEXT", "'local'"),
                    ColSpec("sectionId", "TEXT", "'1'"),
                    ColSpec("parentRatingKey", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("artist", "TEXT", "''"),
                    ColSpec("album", "TEXT", "''"),
                    ColSpec("durationMs", "INTEGER", "0"),
                    ColSpec("streamUrl", "TEXT", "''"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("artistThumbUrl", "TEXT", "''"),
                    ColSpec("year", "INTEGER", "0"),
                    ColSpec("genre", "TEXT", "'Music'"),
                    ColSpec("bitrate", "TEXT", "''"),
                    ColSpec("format", "TEXT", "''"),
                    ColSpec("trackIndex", "INTEGER", "1"),
                    ColSpec("isFavorite", "INTEGER", "0"),
                    ColSpec("lyrics", "TEXT", "''"),
                    ColSpec("addedAt", "INTEGER", "0"),
                    ColSpec("lastPlayedAt", "INTEGER", "0"),
                    ColSpec("playCount", "INTEGER", "1"),
                    ColSpec("skipCount", "INTEGER", "0"),
                    ColSpec("lastSkippedAt", "INTEGER", "0"),
                    ColSpec("cachedAt", "INTEGER", "0"),
                    ColSpec("fileSizeBytes", "INTEGER", "0"),
                    ColSpec("filePath", "TEXT", "''"),
                    ColSpec("languageCode", "TEXT", "''"),
                    ColSpec("userRating", "REAL", "0.0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_lastPlayedAt` ON `cached_recently_played_metadata` (`lastPlayedAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_artist` ON `cached_recently_played_metadata` (`artist`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_album` ON `cached_recently_played_metadata` (`album`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_title` ON `cached_recently_played_metadata` (`title`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_serverId` ON `cached_recently_played_metadata` (`serverId`)")

            migrateTablePreservingData(
                db = db,
                tableName = "track_listening_habits",
                createTableSql = "CREATE TABLE IF NOT EXISTS `track_listening_habits` (`ratingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `playCount` INTEGER NOT NULL, `completionCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `totalListenDurationMs` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`ratingKey`))",
                columns = listOf(
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("artist", "TEXT", "''"),
                    ColSpec("album", "TEXT", "''"),
                    ColSpec("playCount", "INTEGER", "0"),
                    ColSpec("completionCount", "INTEGER", "0"),
                    ColSpec("skipCount", "INTEGER", "0"),
                    ColSpec("lastPlayedAt", "INTEGER", "0"),
                    ColSpec("lastSkippedAt", "INTEGER", "0"),
                    ColSpec("totalListenDurationMs", "INTEGER", "0"),
                    ColSpec("updatedAt", "INTEGER", "0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_skipCount` ON `track_listening_habits` (`skipCount`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_playCount` ON `track_listening_habits` (`playCount`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_lastPlayedAt` ON `track_listening_habits` (`lastPlayedAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_lastSkippedAt` ON `track_listening_habits` (`lastSkippedAt`)")
        }

        private fun ensureV12PlaylistTables(db: SupportSQLiteDatabase) {
            migrateTablePreservingData(
                db = db,
                tableName = "cached_playlists",
                createTableSql = "CREATE TABLE IF NOT EXISTS `cached_playlists` (`id` TEXT NOT NULL, `serverId` TEXT NOT NULL, `plexRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `trackCount` INTEGER NOT NULL, `durationTotalMs` INTEGER NOT NULL, `thumbUrl` TEXT NOT NULL, `isAiGenerated` INTEGER NOT NULL, `isSystemPlaylist` INTEGER NOT NULL, `isSmartPlexPlaylist` INTEGER NOT NULL, `aiPrompt` TEXT NOT NULL, `aiProviderLabel` TEXT NOT NULL, `syncState` TEXT NOT NULL, `syncErrorMessage` TEXT NOT NULL, `isDeletedLocally` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, `lastSyncedAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                columns = listOf(
                    ColSpec("id", "TEXT", "''"),
                    ColSpec("serverId", "TEXT", "''"),
                    ColSpec("plexRatingKey", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("description", "TEXT", "''"),
                    ColSpec("trackCount", "INTEGER", "0"),
                    ColSpec("durationTotalMs", "INTEGER", "0"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("isAiGenerated", "INTEGER", "0"),
                    ColSpec("isSystemPlaylist", "INTEGER", "0"),
                    ColSpec("isSmartPlexPlaylist", "INTEGER", "0"),
                    ColSpec("aiPrompt", "TEXT", "''"),
                    ColSpec("aiProviderLabel", "TEXT", "''"),
                    ColSpec("syncState", "TEXT", "'LOCAL'"),
                    ColSpec("syncErrorMessage", "TEXT", "''"),
                    ColSpec("isDeletedLocally", "INTEGER", "0"),
                    ColSpec("updatedAtMs", "INTEGER", "0"),
                    ColSpec("lastSyncedAtMs", "INTEGER", "0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlists_serverId` ON `cached_playlists` (`serverId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlists_plexRatingKey` ON `cached_playlists` (`plexRatingKey`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlists_updatedAtMs` ON `cached_playlists` (`updatedAtMs`)")

            migrateTablePreservingData(
                db = db,
                tableName = "cached_playlist_tracks",
                createTableSql = "CREATE TABLE IF NOT EXISTS `cached_playlist_tracks` (`playlistId` TEXT NOT NULL, `position` INTEGER NOT NULL, `serverId` TEXT NOT NULL, `trackRatingKey` TEXT NOT NULL, `plexPlaylistItemId` TEXT NOT NULL, `parentRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastViewedAt` INTEGER NOT NULL, `viewCount` INTEGER NOT NULL, `userRating` REAL NOT NULL, `cachedAtMs` INTEGER NOT NULL, PRIMARY KEY(`playlistId`, `position`))",
                columns = listOf(
                    ColSpec("playlistId", "TEXT", "''"),
                    ColSpec("position", "INTEGER", "0"),
                    ColSpec("serverId", "TEXT", "''"),
                    ColSpec("trackRatingKey", "TEXT", "''"),
                    ColSpec("plexPlaylistItemId", "TEXT", "''"),
                    ColSpec("parentRatingKey", "TEXT", "''"),
                    ColSpec("title", "TEXT", "''"),
                    ColSpec("artist", "TEXT", "''"),
                    ColSpec("album", "TEXT", "''"),
                    ColSpec("durationMs", "INTEGER", "0"),
                    ColSpec("streamUrl", "TEXT", "''"),
                    ColSpec("thumbUrl", "TEXT", "''"),
                    ColSpec("artistThumbUrl", "TEXT", "''"),
                    ColSpec("year", "INTEGER", "0"),
                    ColSpec("genre", "TEXT", "'Music'"),
                    ColSpec("bitrate", "TEXT", "''"),
                    ColSpec("format", "TEXT", "''"),
                    ColSpec("trackIndex", "INTEGER", "0"),
                    ColSpec("isFavorite", "INTEGER", "0"),
                    ColSpec("lyrics", "TEXT", "''"),
                    ColSpec("addedAt", "INTEGER", "0"),
                    ColSpec("lastViewedAt", "INTEGER", "0"),
                    ColSpec("viewCount", "INTEGER", "0"),
                    ColSpec("userRating", "REAL", "0.0"),
                    ColSpec("cachedAtMs", "INTEGER", "0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlist_tracks_playlistId` ON `cached_playlist_tracks` (`playlistId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlist_tracks_trackRatingKey` ON `cached_playlist_tracks` (`trackRatingKey`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlist_tracks_serverId` ON `cached_playlist_tracks` (`serverId`)")

            migrateTablePreservingData(
                db = db,
                tableName = "pending_playlist_mutations",
                createTableSql = "CREATE TABLE IF NOT EXISTS `pending_playlist_mutations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `serverId` TEXT NOT NULL, `playlistId` TEXT NOT NULL, `plexRatingKey` TEXT NOT NULL, `operation` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `retryCount` INTEGER NOT NULL, `lastError` TEXT NOT NULL, `isFailed` INTEGER NOT NULL)",
                columns = listOf(
                    ColSpec("id", "INTEGER", "0"),
                    ColSpec("serverId", "TEXT", "''"),
                    ColSpec("playlistId", "TEXT", "''"),
                    ColSpec("plexRatingKey", "TEXT", "''"),
                    ColSpec("operation", "TEXT", "''"),
                    ColSpec("payloadJson", "TEXT", "'{}'"),
                    ColSpec("createdAtMs", "INTEGER", "0"),
                    ColSpec("retryCount", "INTEGER", "0"),
                    ColSpec("lastError", "TEXT", "''"),
                    ColSpec("isFailed", "INTEGER", "0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_playlist_mutations_serverId` ON `pending_playlist_mutations` (`serverId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_playlist_mutations_playlistId` ON `pending_playlist_mutations` (`playlistId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_playlist_mutations_createdAtMs` ON `pending_playlist_mutations` (`createdAtMs`)")
        }

        private fun ensureV13LocalAndSonicTables(db: SupportSQLiteDatabase) {
            migrateTablePreservingData(
                db = db,
                tableName = "local_music_folders",
                createTableSql = "CREATE TABLE IF NOT EXISTS `local_music_folders` (`treeUri` TEXT NOT NULL, `displayName` TEXT NOT NULL, `trackCount` INTEGER NOT NULL, `lastScannedAtMs` INTEGER NOT NULL, `isEnabled` INTEGER NOT NULL, `addedAtMs` INTEGER NOT NULL, PRIMARY KEY(`treeUri`))",
                columns = listOf(
                    ColSpec("treeUri", "TEXT", "''"),
                    ColSpec("displayName", "TEXT", "'Music'"),
                    ColSpec("trackCount", "INTEGER", "0"),
                    ColSpec("lastScannedAtMs", "INTEGER", "0"),
                    ColSpec("isEnabled", "INTEGER", "1"),
                    ColSpec("addedAtMs", "INTEGER", "0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_music_folders_isEnabled` ON `local_music_folders` (`isEnabled`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_music_folders_lastScannedAtMs` ON `local_music_folders` (`lastScannedAtMs`)")

            migrateTablePreservingData(
                db = db,
                tableName = "track_sonic_profiles",
                createTableSql = "CREATE TABLE IF NOT EXISTS `track_sonic_profiles` (`sourceId` TEXT NOT NULL, `ratingKey` TEXT NOT NULL, `bpm` REAL NOT NULL, `bpmConfidence` REAL NOT NULL, `loudnessLufs` REAL NOT NULL, `replayGainDb` REAL NOT NULL, `truePeakLinear` REAL NOT NULL, `dynamicRangeDb` REAL NOT NULL, `energy` REAL NOT NULL, `spectralCentroidNorm` REAL NOT NULL, `spectralRolloffNorm` REAL NOT NULL, `spectralFlatness` REAL NOT NULL, `zeroCrossingRate` REAL NOT NULL, `chromaCsv` TEXT NOT NULL, `melTimbreCsv` TEXT NOT NULL, `origin` TEXT NOT NULL, `analyzerVersion` INTEGER NOT NULL, `fileSignature` TEXT NOT NULL, `analyzedAtMs` INTEGER NOT NULL, PRIMARY KEY(`sourceId`, `ratingKey`))",
                columns = listOf(
                    ColSpec("sourceId", "TEXT", "''"),
                    ColSpec("ratingKey", "TEXT", "''"),
                    ColSpec("bpm", "REAL", "0.0"),
                    ColSpec("bpmConfidence", "REAL", "0.0"),
                    ColSpec("loudnessLufs", "REAL", "-16.0"),
                    ColSpec("replayGainDb", "REAL", "0.0"),
                    ColSpec("truePeakLinear", "REAL", "0.0"),
                    ColSpec("dynamicRangeDb", "REAL", "0.0"),
                    ColSpec("energy", "REAL", "0.0"),
                    ColSpec("spectralCentroidNorm", "REAL", "0.0"),
                    ColSpec("spectralRolloffNorm", "REAL", "0.0"),
                    ColSpec("spectralFlatness", "REAL", "0.0"),
                    ColSpec("zeroCrossingRate", "REAL", "0.0"),
                    ColSpec("chromaCsv", "TEXT", "''"),
                    ColSpec("melTimbreCsv", "TEXT", "''"),
                    ColSpec("origin", "TEXT", "'LOCAL_DSP'"),
                    ColSpec("analyzerVersion", "INTEGER", "1"),
                    ColSpec("fileSignature", "TEXT", "''"),
                    ColSpec("analyzedAtMs", "INTEGER", "0")
                )
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_sonic_profiles_sourceId` ON `track_sonic_profiles` (`sourceId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_sonic_profiles_analyzerVersion` ON `track_sonic_profiles` (`analyzerVersion`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_sonic_profiles_bpm` ON `track_sonic_profiles` (`bpm`)")
        }

        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureV12PlaylistTables(db)
            }
        }

        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureV12PlaylistTables(db)
            }
        }

        val MIGRATION_10_12: Migration = object : Migration(10, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureV12PlaylistTables(db)
            }
        }

        val MIGRATION_12_13: Migration = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureV13LocalAndSonicTables(db)
            }
        }

        val MIGRATION_10_13: Migration = object : Migration(10, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureV12PlaylistTables(db)
                ensureV13LocalAndSonicTables(db)
            }
        }

        val MIGRATION_11_13: Migration = object : Migration(11, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureV12PlaylistTables(db)
                ensureV13LocalAndSonicTables(db)
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = ((1..9).map { startVer ->
            object : Migration(startVer, 13) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    ensureV10Schema(db)
                    ensureV12PlaylistTables(db)
                    ensureV13LocalAndSonicTables(db)
                }
            }
        } + listOf(
            MIGRATION_10_11,
            MIGRATION_11_12,
            MIGRATION_10_12,
            MIGRATION_12_13,
            MIGRATION_10_13,
            MIGRATION_11_13
        )).toTypedArray()

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "zuneamp_database"
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
