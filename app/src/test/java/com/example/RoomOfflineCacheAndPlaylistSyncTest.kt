package com.example

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.PlaylistStorage
import com.example.data.remote.PlexApiClient
import com.example.data.remote.PlexRemotePlaylist
import com.example.data.remote.PlexRemotePlaylistItem
import com.example.data.repository.OfflineMetadataCacheRepository
import com.example.data.repository.PlaylistSyncRepository
import com.example.model.Playlist
import com.example.model.Track
import com.example.ui.screens.PlaylistsScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomOfflineCacheAndPlaylistSyncTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun roomMigration10To11_preservesExistingTracksAndCreatesPlaylistTables() = runBlocking {
        val dbName = "migration_v10_to_v11_${System.nanoTime()}.db"
        val dbFile = app.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Seed a genuine SQLite database at Room user_version = 10 with an existing indexed_tracks row
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            raw.version = 10
            raw.execSQL("CREATE TABLE IF NOT EXISTS `plex_servers` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `serverUrl` TEXT NOT NULL, `token` TEXT NOT NULL, `selectedSectionIds` TEXT NOT NULL, `availableSectionsJson` TEXT NOT NULL, `isActive` INTEGER NOT NULL, `backgroundSyncEnabled` INTEGER NOT NULL, `lastSyncedAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `favorite_tracks` (`ratingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`ratingKey`))")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `play_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ratingKey` TEXT NOT NULL, `parentRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `playedAt` INTEGER NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `viewCount` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `skipCount` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `userRating` REAL NOT NULL)")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `pinned_items` (`itemId` TEXT NOT NULL, `itemType` TEXT NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `colorHex` INTEGER NOT NULL, `pinnedAt` INTEGER NOT NULL, PRIMARY KEY(`itemId`))")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `indexed_tracks` (`serverId` TEXT NOT NULL, `ratingKey` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `parentRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastViewedAt` INTEGER NOT NULL, `viewCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `filePath` TEXT NOT NULL, `languageCode` TEXT NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`serverId`, `ratingKey`))")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_sectionId` ON `indexed_tracks` (`serverId`, `sectionId`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_title` ON `indexed_tracks` (`serverId`, `title`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_artist` ON `indexed_tracks` (`serverId`, `artist`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_album` ON `indexed_tracks` (`serverId`, `album`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_addedAt` ON `indexed_tracks` (`serverId`, `addedAt`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_tracks_serverId_lastViewedAt` ON `indexed_tracks` (`serverId`, `lastViewedAt`)")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `indexed_albums` (`serverId` TEXT NOT NULL, `ratingKey` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `year` INTEGER NOT NULL, `thumbUrl` TEXT NOT NULL, `trackCount` INTEGER NOT NULL, `genre` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastViewedAt` INTEGER NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`serverId`, `ratingKey`))")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_sectionId` ON `indexed_albums` (`serverId`, `sectionId`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_title` ON `indexed_albums` (`serverId`, `title`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_artist` ON `indexed_albums` (`serverId`, `artist`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_albums_serverId_addedAt` ON `indexed_albums` (`serverId`, `addedAt`)")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `indexed_artists` (`serverId` TEXT NOT NULL, `ratingKey` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `bio` TEXT NOT NULL, `albumCount` INTEGER NOT NULL, `trackCount` INTEGER NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`serverId`, `ratingKey`))")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_artists_serverId_sectionId` ON `indexed_artists` (`serverId`, `sectionId`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_artists_serverId_name` ON `indexed_artists` (`serverId`, `name`)")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `cached_recently_played_metadata` (`ratingKey` TEXT NOT NULL, `serverId` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `parentRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `cachedAt` INTEGER NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `filePath` TEXT NOT NULL, `languageCode` TEXT NOT NULL, `userRating` REAL NOT NULL, PRIMARY KEY(`ratingKey`))")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_lastPlayedAt` ON `cached_recently_played_metadata` (`lastPlayedAt`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_artist` ON `cached_recently_played_metadata` (`artist`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_album` ON `cached_recently_played_metadata` (`album`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_title` ON `cached_recently_played_metadata` (`title`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_recently_played_metadata_serverId` ON `cached_recently_played_metadata` (`serverId`)")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `track_listening_habits` (`ratingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `playCount` INTEGER NOT NULL, `completionCount` INTEGER NOT NULL, `skipCount` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, `lastSkippedAt` INTEGER NOT NULL, `totalListenDurationMs` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`ratingKey`))")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_skipCount` ON `track_listening_habits` (`skipCount`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_playCount` ON `track_listening_habits` (`playCount`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_lastPlayedAt` ON `track_listening_habits` (`lastPlayedAt`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_track_listening_habits_lastSkippedAt` ON `track_listening_habits` (`lastSkippedAt`)")
            raw.execSQL("INSERT INTO `indexed_tracks` VALUES ('srv1', '1001', '1', '500', 'Preserved Song', 'Boards of Canada', 'Geogaddi', 240000, 'http://plex/1001', '', '', 2002, 'Electronic', '320 kbps', 'FLAC', 1, 1, 'saved lyrics', 1000, 2000, 4, 0, 0, 0, '', '', 8.0)")
        }

        val migratedDb = Room.databaseBuilder(app, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        try {
            val migratedDao = migratedDb.plexDao()
            val preserved = migratedDao.getIndexedTrackByKey("1001")
            assertNotNull(preserved)
            assertEquals("Preserved Song", preserved?.title)
            assertEquals("saved lyrics", preserved?.lyrics)
            assertEquals(8.0f, preserved?.userRating ?: 0f, 0.01f)
            assertEquals(0, migratedDao.getPendingPlaylistMutationCount())
            assertTrue(migratedDao.getAllCachedPlaylists().isEmpty())
        } finally {
            migratedDb.close()
            app.deleteDatabase(dbName)
        }
    }

    @Test
    fun offlineMetadataCacheRepository_cachesPlaylistTracksWithoutPollutingRecentlyPlayed() = runBlocking {
        val dao = db.plexDao()
        val offlineRepo = OfflineMetadataCacheRepository(dao)

        // Pre-populate an existing track with lyrics & rating so we verify merge preserves them
        dao.upsertIndexedTracks(
            listOf(
                IndexedTrackEntity(
                    serverId = "srv1",
                    ratingKey = "101",
                    sectionId = "1",
                    parentRatingKey = "200",
                    title = "Midnight City",
                    artist = "M83",
                    album = "Hurry Up, We're Dreaming",
                    durationMs = 243_000L,
                    streamUrl = "http://plex/101",
                    thumbUrl = "http://plex/thumb/101",
                    artistThumbUrl = "http://plex/artist/101",
                    year = 2011,
                    genre = "Synthpop",
                    bitrate = "320 kbps",
                    format = "FLAC",
                    trackIndex = 2,
                    isFavorite = true,
                    lyrics = "Waiting in a car...",
                    userRating = 10f
                )
            )
        )

        val incomingPlaylistTracks = listOf(
            sampleTrack("101", "Midnight City", "M83"),
            sampleTrack("102", "Wait", "M83")
        )
        val cachedCount = offlineRepo.cacheTracksMetadataForOffline(incomingPlaylistTracks, serverId = "srv1")
        assertEquals(2, cachedCount)

        // Must NOT falsely pollute recently played cache
        assertEquals(0, dao.getCachedRecentlyPlayedCount())

        // Unified offline lookup resolves both tracks and preserves existing lyrics + rating on 101
        val resolved101 = offlineRepo.getOfflineTrackMetadata("101")
        val resolved102 = offlineRepo.getOfflineTrackMetadata("102")
        assertNotNull(resolved101)
        assertNotNull(resolved102)
        assertEquals("Waiting in a car...", resolved101?.lyrics)
        assertEquals(10f, resolved101?.userRating ?: 0f, 0.01f)
        assertTrue(resolved101?.isFavorite == true)
        assertEquals("Wait", resolved102?.title)
    }

    @Test
    fun playlistSyncRepository_pullsRemotePlexPlaylistsAndReconcilesDeletions() = runBlocking {
        val dao = db.plexDao()
        val offlineRepo = OfflineMetadataCacheRepository(dao)
        val fakeClient = FakePlexPlaylistApiClient()
        fakeClient.seedRemotePlaylist(
            PlexRemotePlaylist(
                ratingKey = "9001",
                title = "Late Night Drive",
                summary = "Synthwave cruising",
                isSmart = false,
                leafCount = 2,
                durationMs = 420_000L
            ),
            listOf(
                PlexRemotePlaylistItem("pi-1", sampleTrack("501", "Nightcall", "Kavinsky")),
                PlexRemotePlaylistItem("pi-2", sampleTrack("502", "A Real Hero", "College"))
            )
        )
        fakeClient.seedRemotePlaylist(
            PlexRemotePlaylist(
                ratingKey = "9002",
                title = "Top Rated Smart",
                summary = "5 star tracks",
                isSmart = true,
                leafCount = 1,
                durationMs = 200_000L
            ),
            listOf(
                PlexRemotePlaylistItem("pi-3", sampleTrack("503", "Teardrop", "Massive Attack"))
            )
        )

        val repo = PlaylistSyncRepository(
            dao = dao,
            plexClient = fakeClient,
            offlineMetadataRepository = offlineRepo,
            ioDispatcher = Dispatchers.Unconfined
        )

        val summary = repo.syncPlaylistsWithPlex("srv1", "http://192.168.1.5:32400", "tok")
        assertTrue(summary.success)
        assertEquals(2, summary.pulledPlaylists)
        assertEquals(3, summary.cachedTracksCount)

        // Verify Room reactive stream exposes both synced playlists with ordered tracks
        val observed = repo.observePlaylists("srv1").first()
        assertEquals(2, observed.size)
        val standard = observed.first { it.plexRatingKey == "9001" }
        assertEquals("Late Night Drive", standard.title)
        assertEquals(Playlist.SYNC_STATE_SYNCED, standard.syncState)
        assertFalse(standard.isSmartPlexPlaylist)
        assertEquals(listOf("501", "502"), standard.tracks.map { it.ratingKey })

        val smart = observed.first { it.plexRatingKey == "9002" }
        assertTrue(smart.isSmartPlexPlaylist)

        // Verify track metadata was cached into Room indexed_tracks for offline lookup
        val offlineTrack = offlineRepo.getOfflineTrackMetadata("501")
        assertEquals("Nightcall", offlineTrack?.title)

        // Now delete playlist 9001 remotely on Plex and re-sync -> should be reconciled out of Room
        fakeClient.removeRemotePlaylistDirectly("9001")
        val secondSync = repo.syncPlaylistsWithPlex("srv1", "http://192.168.1.5:32400", "tok")
        assertTrue(secondSync.success)
        val afterReconcile = repo.observePlaylists("srv1").first()
        assertEquals(1, afterReconcile.size)
        assertEquals("9002", afterReconcile.first().plexRatingKey)
    }

    @Test
    fun playlistSyncRepository_queuesOfflineMutationsAndFlushesOnReconnect() = runBlocking {
        val dao = db.plexDao()
        val offlineRepo = OfflineMetadataCacheRepository(dao)
        val fakeClient = FakePlexPlaylistApiClient()
        val repo = PlaylistSyncRepository(
            dao = dao,
            plexClient = fakeClient,
            offlineMetadataRepository = offlineRepo,
            ioDispatcher = Dispatchers.Unconfined
        )

        val trackA = sampleTrack("701", "Starlight", "Muse")
        val trackB = sampleTrack("702", "Supermassive Black Hole", "Muse")

        // 1. Create playlist OFFLINE
        val localCreated = repo.createPlaylist(
            playlist = Playlist(
                id = "pl_local_1",
                title = "Offline Roadtrip",
                description = "Created on a flight",
                tracks = listOf(trackA)
            ),
            serverId = "srv1",
            serverUrl = "http://192.168.1.5:32400",
            token = "tok",
            isNetworkAvailable = false
        )
        assertEquals(Playlist.SYNC_STATE_PENDING_UPLOAD, localCreated.syncState)
        assertEquals(1, dao.getPendingPlaylistMutationCount())

        // 2. Add another track OFFLINE before first sync
        val withTrackB = localCreated.copy(tracks = listOf(trackA, trackB))
        repo.addTrackToPlaylist(
            playlist = withTrackB,
            addedTrack = trackB,
            serverId = "srv1",
            serverUrl = "http://192.168.1.5:32400",
            token = "tok",
            isNetworkAvailable = false
        )
        assertEquals(1, dao.getPendingPlaylistMutationCount()) // Coalesced CREATE with both tracks!

        // 3. Reconnect & sync -> uploads CREATE to Plex and pulls assigned plexRatingKey + playlistItemIDs
        val sync1 = repo.syncPlaylistsWithPlex("srv1", "http://192.168.1.5:32400", "tok")
        assertTrue(sync1.success)
        assertEquals(1, sync1.flushedMutations)
        assertEquals(0, dao.getPendingPlaylistMutationCount())

        val synced = repo.getCachedPlaylistsSnapshot("srv1").first { it.id == "pl_local_1" }
        assertEquals(Playlist.SYNC_STATE_SYNCED, synced.syncState)
        assertTrue(synced.plexRatingKey.isNotBlank())
        assertEquals(listOf("701", "702"), synced.tracks.map { it.ratingKey })

        // Verify playlistItemIDs were stored in Room so offline track removal targets exact item ID
        val storedItems = dao.getPlaylistTracks("pl_local_1")
        assertTrue(storedItems.all { it.plexPlaylistItemId.isNotBlank() })

        // 4. Remove trackA OFFLINE -> queues REMOVE_TRACK with exact playlistItemID
        val afterRemoveOffline = repo.removeTrackFromPlaylist(
            updatedPlaylist = synced.copy(tracks = listOf(trackB)),
            removedTrackKey = "701",
            serverId = "srv1",
            serverUrl = "http://192.168.1.5:32400",
            token = "tok",
            isNetworkAvailable = false
        )
        assertEquals(Playlist.SYNC_STATE_PENDING_UPDATE, afterRemoveOffline.syncState)
        assertEquals(1, dao.getPendingPlaylistMutationCount())

        // Reconnect -> flushes REMOVE_TRACK to Plex
        val sync2 = repo.syncPlaylistsWithPlex("srv1", "http://192.168.1.5:32400", "tok")
        assertTrue(sync2.success)
        assertEquals(1, sync2.flushedMutations)
        assertEquals(0, dao.getPendingPlaylistMutationCount())
        val afterSync2 = repo.getCachedPlaylistsSnapshot("srv1").first { it.id == "pl_local_1" }
        assertEquals(listOf("702"), afterSync2.tracks.map { it.ratingKey })

        // 5. Delete synced playlist OFFLINE -> hidden immediately from UI, deleted remotely on reconnect
        val deletedImmediately = repo.deletePlaylist(
            playlistId = "pl_local_1",
            serverId = "srv1",
            serverUrl = "http://192.168.1.5:32400",
            token = "tok",
            isNetworkAvailable = false
        )
        assertFalse(deletedImmediately)
        assertTrue(repo.observePlaylists("srv1").first().isEmpty())
        assertEquals(1, dao.getPendingPlaylistMutationCount())

        val sync3 = repo.syncPlaylistsWithPlex("srv1", "http://192.168.1.5:32400", "tok")
        assertTrue(sync3.success)
        assertEquals(1, sync3.flushedMutations)
        assertEquals(0, dao.getPendingPlaylistMutationCount())
        assertNull(dao.getCachedPlaylistById("pl_local_1"))
        assertTrue(fakeClient.remotePlaylists.isEmpty())
    }

    @Test
    fun playlistSyncRepository_migratesLegacySharedPreferencesPlaylistsIntoRoom() = runBlocking {
        val dao = db.plexDao()
        val offlineRepo = OfflineMetadataCacheRepository(dao)
        val storage = PlaylistStorage(app)
        val legacyTrack = sampleTrack("808", "Legacy Jam", "Daft Punk")
        storage.saveOrUpdatePlaylist(
            Playlist(
                id = "pl_legacy_test",
                title = "Legacy Mix",
                description = "From SharedPreferences",
                tracks = listOf(legacyTrack)
            )
        )

        val repo = PlaylistSyncRepository(
            dao = dao,
            plexClient = FakePlexPlaylistApiClient(),
            offlineMetadataRepository = offlineRepo,
            legacyPlaylistStorage = storage,
            ioDispatcher = Dispatchers.Unconfined
        )

        val migratedCount = repo.migrateLegacyPlaylistsIfNeeded(defaultServerId = "srv1")
        assertTrue(migratedCount >= 1)
        val inRoom = repo.getCachedPlaylistsSnapshot("srv1").firstOrNull { it.id == "pl_legacy_test" }
        assertNotNull(inRoom)
        assertEquals("Legacy Mix", inRoom?.title)
        assertEquals("Legacy Jam", offlineRepo.getOfflineTrackMetadata("808")?.title)
        storage.deletePlaylist("pl_legacy_test")
    }

    @Test
    fun playlistsScreen_showsPlexSyncButtonPendingBannerAndSyncBadgesWithAccessibleTargets() {
        var syncClicks = 0
        val track = sampleTrack("901", "Windowlicker", "Aphex Twin")
        val syncedPlaylist = Playlist(
            id = "pl_plex_1",
            title = "Plex Synced Mix",
            description = "Synced from server",
            tracks = listOf(track),
            trackCount = 1,
            durationTotalMs = track.durationMs,
            plexRatingKey = "555",
            syncState = Playlist.SYNC_STATE_SYNCED
        )
        val smartPlaylist = Playlist(
            id = "pl_plex_smart",
            title = "Plex Smart Mix",
            description = "Auto rules",
            tracks = listOf(track),
            trackCount = 1,
            durationTotalMs = track.durationMs,
            plexRatingKey = "556",
            isSmartPlexPlaylist = true,
            syncState = Playlist.SYNC_STATE_SYNCED
        )
        val pendingPlaylist = Playlist(
            id = "pl_pending_1",
            title = "Offline Flight Mix",
            description = "Queued offline",
            tracks = listOf(track),
            trackCount = 1,
            durationTotalMs = track.durationMs,
            syncState = Playlist.SYNC_STATE_PENDING_UPLOAD
        )

        composeRule.setContent {
            MyApplicationTheme {
                PlaylistsScreen(
                    playlists = listOf(syncedPlaylist, smartPlaylist, pendingPlaylist),
                    favoriteTracks = emptyList(),
                    allTracks = emptyList(),
                    onPlayTrack = { _, _ -> },
                    isSyncingPlaylists = false,
                    pendingPlaylistSyncCount = 2,
                    onSyncPlaylistsWithPlex = { syncClicks++ }
                )
            }
        }

        // Sync button meets 48dp accessibility touch target and triggers callback
        composeRule.onNodeWithTag("sync_plex_playlists_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, syncClicks)

        // Pending offline sync banner & badges render properly
        composeRule.onNodeWithTag("playlists_pending_sync_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("playlists_kinetic_list")
            .performScrollToNode(hasTestTag("playlist_card_pl_plex_1"))
        composeRule.onNodeWithTag("playlist_sync_badge_pl_plex_1").assertIsDisplayed()
        composeRule.onNodeWithTag("playlists_kinetic_list")
            .performScrollToNode(hasTestTag("playlist_card_pl_plex_smart"))
        composeRule.onNodeWithTag("playlist_sync_badge_pl_plex_smart").assertIsDisplayed()
        composeRule.onNodeWithTag("playlists_kinetic_list")
            .performScrollToNode(hasTestTag("playlist_card_pl_pending_1"))
        composeRule.onNodeWithTag("playlist_sync_badge_pl_pending_1").assertIsDisplayed()

        // Read-only Plex Smart Playlist hides edit/delete buttons while regular Plex playlist keeps them
        composeRule.onNodeWithTag("edit_playlist_pl_plex_1").assertExists()
        composeRule.onNodeWithTag("edit_playlist_pl_plex_smart").assertDoesNotExist()
        composeRule.onNodeWithTag("delete_playlist_pl_plex_smart").assertDoesNotExist()
    }

    private fun sampleTrack(ratingKey: String, title: String, artist: String): Track = Track(
        id = ratingKey,
        ratingKey = ratingKey,
        parentRatingKey = "alb_$ratingKey",
        title = title,
        artist = artist,
        album = "Test Album",
        durationMs = 210_000L,
        streamUrl = "http://192.168.1.5:32400/library/parts/$ratingKey/file.flac",
        thumbUrl = "http://192.168.1.5:32400/library/metadata/$ratingKey/thumb",
        year = 2020,
        genre = "Electronic",
        bitrate = "960 kbps",
        format = "Lossless"
    )

    private class FakePlexPlaylistApiClient : PlexApiClient() {
        val remotePlaylists = LinkedHashMap<String, PlexRemotePlaylist>()
        private val remoteItems = LinkedHashMap<String, MutableList<PlexRemotePlaylistItem>>()
        private var nextPlaylistKey = 10_000
        private var nextItemId = 1

        fun seedRemotePlaylist(playlist: PlexRemotePlaylist, items: List<PlexRemotePlaylistItem>) {
            remotePlaylists[playlist.ratingKey] = playlist
            remoteItems[playlist.ratingKey] = items.toMutableList()
        }

        fun removeRemotePlaylistDirectly(ratingKey: String) {
            remotePlaylists.remove(ratingKey)
            remoteItems.remove(ratingKey)
        }

        override suspend fun getServerMachineIdentifier(serverUrl: String, token: String): String = "machine-test-01"

        override suspend fun getAudioPlaylists(serverUrl: String, token: String): List<PlexRemotePlaylist> {
            return remotePlaylists.values.toList()
        }

        override suspend fun getPlaylistItems(
            serverUrl: String,
            token: String,
            playlistRatingKey: String
        ): List<PlexRemotePlaylistItem>? {
            return remoteItems[playlistRatingKey]?.toList()
        }

        override suspend fun createAudioPlaylist(
            serverUrl: String,
            token: String,
            machineIdentifier: String,
            title: String,
            trackRatingKeys: List<String>,
            summary: String
        ): PlexRemotePlaylist {
            val newKey = (++nextPlaylistKey).toString()
            val created = PlexRemotePlaylist(
                ratingKey = newKey,
                title = title,
                summary = summary,
                isSmart = false,
                leafCount = trackRatingKeys.size,
                durationMs = trackRatingKeys.size * 210_000L,
                updatedAtMs = System.currentTimeMillis()
            )
            remotePlaylists[newKey] = created
            remoteItems[newKey] = trackRatingKeys.map { key ->
                PlexRemotePlaylistItem(
                    playlistItemId = "srv-item-${++nextItemId}",
                    track = Track(
                        id = key,
                        ratingKey = key,
                        title = "Track $key",
                        artist = "Plex Artist",
                        album = "Plex Album",
                        durationMs = 210_000L,
                        streamUrl = "http://192.168.1.5:32400/library/parts/$key/file.flac"
                    )
                )
            }.toMutableList()
            return created
        }

        override suspend fun updatePlaylistMetadata(
            serverUrl: String,
            token: String,
            playlistRatingKey: String,
            title: String,
            summary: String
        ): Boolean {
            val current = remotePlaylists[playlistRatingKey] ?: return false
            remotePlaylists[playlistRatingKey] = current.copy(title = title, summary = summary)
            return true
        }

        override suspend fun addTracksToPlaylist(
            serverUrl: String,
            token: String,
            machineIdentifier: String,
            playlistRatingKey: String,
            trackRatingKeys: List<String>
        ): Boolean {
            val list = remoteItems[playlistRatingKey] ?: return false
            for (key in trackRatingKeys) {
                list.add(
                    PlexRemotePlaylistItem(
                        playlistItemId = "srv-item-${++nextItemId}",
                        track = Track(
                            id = key,
                            ratingKey = key,
                            title = "Track $key",
                            artist = "Plex Artist",
                            album = "Plex Album",
                            durationMs = 210_000L,
                            streamUrl = "http://192.168.1.5:32400/library/parts/$key/file.flac"
                        )
                    )
                )
            }
            return true
        }

        override suspend fun removeItemFromPlaylist(
            serverUrl: String,
            token: String,
            playlistRatingKey: String,
            playlistItemId: String
        ): Boolean {
            val list = remoteItems[playlistRatingKey] ?: return false
            return list.removeAll { it.playlistItemId == playlistItemId }
        }

        override suspend fun clearPlaylistItems(
            serverUrl: String,
            token: String,
            playlistRatingKey: String
        ): Boolean {
            val list = remoteItems[playlistRatingKey] ?: return false
            list.clear()
            return true
        }

        override suspend fun deletePlaylist(
            serverUrl: String,
            token: String,
            playlistRatingKey: String
        ): Boolean {
            remotePlaylists.remove(playlistRatingKey)
            remoteItems.remove(playlistRatingKey)
            return true
        }
    }
}
