package com.example

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.CachedPlaylistEntity
import com.example.data.local.CachedPlaylistTrackEntity
import com.example.data.local.KeystoreSecretVault
import com.example.data.local.OfflineCacheBackupManager
import com.example.data.local.PendingPlaylistMutationEntity
import com.example.data.local.PlaybackSettingsStorage
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.player.MediaArtworkProxyProvider
import com.example.data.player.MediaBrowserCallerValidator
import com.example.data.player.ZuneMediaSessionService
import com.example.data.remote.PlexApiClient
import com.example.data.remote.PlexRemotePlaylist
import com.example.data.repository.MusicLibraryRepository
import com.example.data.repository.OfflineMetadataCacheRepository
import com.example.data.repository.PlaylistSyncRepository
import com.example.model.OpenAiProviderConfig
import com.example.model.PlaybackSettings
import com.example.model.Playlist
import com.example.model.Track
import com.example.ui.screens.PlaylistsScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreProductionHardeningTest {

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
    fun credentialEncryption_encryptsAtRestAndMigratesLegacyPlaintext() {
        val encrypted = KeystoreSecretVault.encrypt("plex_secret_token_999")
        assertTrue(KeystoreSecretVault.isEncrypted(encrypted))
        assertFalse(encrypted.contains("plex_secret_token_999"))
        assertEquals("plex_secret_token_999", KeystoreSecretVault.decrypt(encrypted).value)

        // 1. Seed legacy plaintext Plex server JSON directly in SharedPreferences
        val serverPrefs = app.getSharedPreferences("plex_server_connections_v1", Context.MODE_PRIVATE)
        serverPrefs.edit()
            .putString(
                "saved_servers_json",
                """[{"id":"srv_mig","name":"Home Plex","serverUrl":"http://192.168.1.50:32400","token":"legacy_plain_plex_tok","selectedSectionIds":"1","availableSectionsJson":"1::Music","isActive":true,"backgroundSyncEnabled":true,"lastSyncedAt":0,"createdAt":1000}]"""
            )
            .commit()

        val serverStorage = PlexServerStorage(app)
        val loadedServers = serverStorage.getAllServers()
        assertEquals(1, loadedServers.size)
        assertEquals("legacy_plain_plex_tok", loadedServers.first().token)

        val rewrittenServerJson = serverPrefs.getString("saved_servers_json", "").orEmpty()
        assertFalse(
            "Plaintext Plex token must be migrated to encrypted form on read",
            rewrittenServerJson.contains("legacy_plain_plex_tok")
        )
        assertTrue(rewrittenServerJson.contains("enc:v1"))

        // 2. Seed legacy plaintext OpenAI API key in playback settings prefs
        val playbackPrefs = app.getSharedPreferences("zune_playback_settings_v1", Context.MODE_PRIVATE)
        playbackPrefs.edit()
            .putString("openai_provider_api_key", "sk-legacy-plaintext-key-12345")
            .commit()

        val settingsStorage = PlaybackSettingsStorage(app)
        val loadedSettings = settingsStorage.getSettings()
        assertEquals("sk-legacy-plaintext-key-12345", loadedSettings.openAiProvider.apiKey)
        val storedKeyAfterMigration = playbackPrefs.getString("openai_provider_api_key", "").orEmpty()
        assertFalse(
            "Plaintext OpenAI API key must be migrated to encrypted form on read",
            storedKeyAfterMigration.contains("sk-legacy-plaintext-key-12345")
        )
        assertTrue(KeystoreSecretVault.isEncrypted(storedKeyAfterMigration))

        // Saving new settings also stores encrypted key
        settingsStorage.saveSettings(
            PlaybackSettings(openAiProvider = OpenAiProviderConfig(apiKey = "sk-brand-new-secret-key"))
        )
        val rawNew = playbackPrefs.getString("openai_provider_api_key", "").orEmpty()
        assertFalse(rawNew.contains("sk-brand-new-secret-key"))
        assertEquals("sk-brand-new-secret-key", settingsStorage.getSettings().openAiProvider.apiKey)
    }

    @Test
    fun offlineBackupSnapshot_stripsTokensAndPreservesRoomPlaylists() = runBlocking {
        val dao = db.plexDao()
        val server = PlexServerEntity(
            id = "srv_bak",
            name = "Backup Server",
            serverUrl = "https://plex.example.com:32400",
            token = "TOP_SECRET_PLEX_TOKEN",
            selectedSectionIds = "1",
            availableSectionsJson = "1::Music",
            isActive = true
        )
        dao.upsertServer(server)
        PlexServerStorage(app).saveServer(server)

        dao.upsertPlaylistWithTracks(
            CachedPlaylistEntity(
                id = "plex_pl_bak",
                serverId = "srv_bak",
                plexRatingKey = "500",
                title = "Night Drive",
                description = "Synthwave classics",
                thumbUrl = "https://plex.example.com:32400/library/metadata/500/thumb?X-Plex-Token=TOP_SECRET_PLEX_TOKEN",
                trackCount = 1,
                durationTotalMs = 210_000L,
                syncState = Playlist.SYNC_STATE_SYNCED
            ),
            listOf(
                CachedPlaylistTrackEntity(
                    playlistId = "plex_pl_bak",
                    position = 0,
                    serverId = "srv_bak",
                    trackRatingKey = "901",
                    plexPlaylistItemId = "10",
                    title = "Sunset",
                    artist = "The Midnight",
                    album = "Endless Summer",
                    durationMs = 210_000L,
                    streamUrl = "https://plex.example.com:32400/library/parts/901/file.flac?X-Plex-Token=TOP_SECRET_PLEX_TOKEN",
                    thumbUrl = "https://plex.example.com:32400/library/metadata/901/thumb?X-Plex-Token=TOP_SECRET_PLEX_TOKEN"
                )
            )
        )

        val backupManager = OfflineCacheBackupManager(app)
        backupManager.saveSnapshot(dao)

        val backupFile = File(app.filesDir, "zune_offline_cache_backup_v1.json")
        assertTrue(backupFile.exists())
        val rawSnapshot = backupFile.readText()
        assertFalse(
            "Backup snapshot JSON must never contain raw Plex tokens",
            rawSnapshot.contains("TOP_SECRET_PLEX_TOKEN")
        )
        assertFalse(
            "Backup snapshot JSON must strip X-Plex-Token query params",
            rawSnapshot.contains("X-Plex-Token")
        )

        // Restore into a brand-new empty in-memory DB and verify playlists + token restoration
        val freshDb = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restored = backupManager.restoreIfNeeded(freshDb.plexDao(), "srv_bak")
            assertTrue(restored)
            val restoredServer = freshDb.plexDao().getServerById("srv_bak")
            assertNotNull(restoredServer)
            assertEquals("TOP_SECRET_PLEX_TOKEN", restoredServer?.token)
            val restoredPlaylists = freshDb.plexDao().getAllCachedPlaylists()
            assertEquals(1, restoredPlaylists.size)
            assertEquals("Night Drive", restoredPlaylists.first().title)
            val restoredTracks = freshDb.plexDao().getPlaylistTracks("plex_pl_bak")
            assertEquals(1, restoredTracks.size)
            assertEquals("Sunset", restoredTracks.first().title)
        } finally {
            freshDb.close()
            backupFile.delete()
        }
    }

    @Test
    fun mediaBrowserSecurity_rejectsUntrustedCallersAndProxiesArtworkWithoutTokens() {
        // Untrusted third-party caller must be denied
        assertFalse(
            MediaBrowserCallerValidator.isTrustedCaller(
                context = app,
                clientPackageName = "com.malicious.scraper",
                clientUid = 10999
            )
        )
        // Own app package/UID and System UID must be allowed
        assertTrue(
            MediaBrowserCallerValidator.isTrustedCaller(
                context = app,
                clientPackageName = app.packageName,
                clientUid = Process.myUid()
            )
        )
        assertTrue(
            MediaBrowserCallerValidator.isTrustedCaller(
                context = app,
                clientPackageName = "com.google.android.projection.gearhead",
                clientUid = Process.SYSTEM_UID
            )
        )

        // Service onGetRoot returns null for untrusted caller and BrowserRoot for trusted caller
        val serviceController = Robolectric.buildService(ZuneMediaSessionService::class.java)
            .create()
        val service = serviceController.get()
        assertNull(service.onGetRoot("com.untrusted.listener", 10999, null))
        assertNotNull(service.onGetRoot(app.packageName, Process.myUid(), null))

        // Artwork proxy must strip Plex tokens and emit opaque content:// URI
        val rawTokenizedUrl = "https://192.168.1.50:32400/library/metadata/42/thumb?X-Plex-Token=SECRET_ABC_123"
        val proxyUri = MediaArtworkProxyProvider.registerAndBuildProxyUri(app, rawTokenizedUrl)
        assertNotNull(proxyUri)
        val uriString = proxyUri.toString()
        assertTrue(uriString.startsWith("content://${app.packageName}.mediaartwork/art/"))
        assertFalse(uriString.contains("SECRET_ABC_123"))
        assertFalse(uriString.contains("X-Plex-Token"))
        assertFalse(uriString.contains("192.168.1.50"))
        assertEquals(
            rawTokenizedUrl,
            MediaArtworkProxyProvider.resolveRegisteredUrlForTests(proxyUri!!.lastPathSegment.orEmpty())
        )

        // ZuneMediaSessionService.buildMediaItem uses proxied URI with no token leakage
        val mediaItem = ZuneMediaSessionService.buildMediaItem(
            mediaId = "42",
            title = "Days of Thunder",
            artist = "The Midnight",
            album = "Days of Thunder",
            thumbUrl = rawTokenizedUrl,
            durationMs = 260_000L,
            queueIndex = 0,
            isFavorite = false,
            context = app
        )
        val iconUriStr = mediaItem.description.iconUri?.toString().orEmpty()
        assertTrue(iconUriStr.startsWith("content://${app.packageName}.mediaartwork/art/"))
        assertFalse(iconUriStr.contains("SECRET_ABC_123"))
        assertFalse(iconUriStr.contains("X-Plex-Token"))
    }

    @Test
    fun playlistSyncRepository_capsRetriesAt5_fastFails4xx_andRecoversViaRetryOrDiscard() = runBlocking {
        val dao = db.plexDao()
        val offlineRepo = OfflineMetadataCacheRepository(dao)

        var renameHttpStatus = 404
        var renameCalls = 0
        var addCalls = 0
        val fakeClient = object : PlexApiClient() {
            private var lastStatus = 0
            override fun consumeLastPlaylistHttpStatusCode(): Int {
                val code = lastStatus
                lastStatus = 0
                return code
            }

            override suspend fun getServerMachineIdentifier(serverUrl: String, token: String): String = "machine-id-1"

            override suspend fun updatePlaylistMetadata(
                serverUrl: String,
                token: String,
                playlistRatingKey: String,
                title: String,
                summary: String
            ): Boolean {
                renameCalls++
                lastStatus = renameHttpStatus
                return renameHttpStatus in 200..299
            }

            override suspend fun addTracksToPlaylist(
                serverUrl: String,
                token: String,
                machineIdentifier: String,
                playlistRatingKey: String,
                trackRatingKeys: List<String>
            ): Boolean {
                addCalls++
                lastStatus = 200
                return true
            }

            override suspend fun getAudioPlaylists(serverUrl: String, token: String): List<PlexRemotePlaylist> = listOf(
                PlexRemotePlaylist(ratingKey = "801", title = "Broken Playlist"),
                PlexRemotePlaylist(ratingKey = "802", title = "Healthy Playlist")
            )

            override suspend fun getPlaylistItems(
                serverUrl: String,
                token: String,
                playlistRatingKey: String
            ): List<com.example.data.remote.PlexRemotePlaylistItem> = emptyList()
        }

        val repo = PlaylistSyncRepository(
            dao = dao,
            plexClient = fakeClient,
            offlineMetadataRepository = offlineRepo
        )

        // Seed two playlists: pl_404 (will fail permanently with 404) and pl_ok (must still flush without deadlock)
        dao.upsertCachedPlaylist(
            CachedPlaylistEntity(
                id = "pl_404",
                serverId = "srv1",
                plexRatingKey = "801",
                title = "Broken Playlist",
                syncState = Playlist.SYNC_STATE_PENDING_UPDATE
            )
        )
        dao.upsertCachedPlaylist(
            CachedPlaylistEntity(
                id = "pl_ok",
                serverId = "srv1",
                plexRatingKey = "802",
                title = "Healthy Playlist",
                syncState = Playlist.SYNC_STATE_PENDING_UPDATE
            )
        )
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = "srv1",
                playlistId = "pl_404",
                plexRatingKey = "801",
                operation = PendingPlaylistMutationEntity.OP_UPDATE_META,
                payloadJson = JSONObject().put("title", "Renamed Broken").put("description", "").toString()
            )
        )
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = "srv1",
                playlistId = "pl_ok",
                plexRatingKey = "802",
                operation = PendingPlaylistMutationEntity.OP_ADD_TRACK,
                payloadJson = JSONObject().put("trackRatingKey", "101").toString()
            )
        )

        // Sync #1: pl_404 fast-fails immediately on 404, while pl_ok succeeds (no head-of-line deadlock)
        val summary = repo.syncPlaylistsWithPlex("srv1", "https://plex.example.com:32400", "tok")
        assertEquals(1, renameCalls)
        assertEquals(1, addCalls)
        assertEquals(1, summary.flushedMutations)
        assertEquals(Playlist.SYNC_STATE_ERROR, dao.getCachedPlaylistById("pl_404")?.syncState)
        assertTrue(dao.getCachedPlaylistById("pl_404")?.syncErrorMessage?.contains("404") == true)
        assertEquals(0, dao.getPendingPlaylistMutationCount())

        // Retry after server heals (HTTP 200) -> succeeds and clears SYNC_ERROR
        renameHttpStatus = 200
        val retrySummary = repo.retryFailedPlaylistSync("pl_404", "srv1", "https://plex.example.com:32400", "tok")
        assertTrue(retrySummary.success)
        assertEquals(Playlist.SYNC_STATE_SYNCED, dao.getCachedPlaylistById("pl_404")?.syncState)

        // Now verify transient 503 failure caps at MAX_RETRY_ATTEMPTS (5)
        renameHttpStatus = 503
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = "srv1",
                playlistId = "pl_404",
                plexRatingKey = "801",
                operation = PendingPlaylistMutationEntity.OP_UPDATE_META,
                payloadJson = JSONObject().put("title", "Transient Fail").put("description", "").toString()
            )
        )
        repeat(4) {
            repo.syncPlaylistsWithPlex("srv1", "https://plex.example.com:32400", "tok")
            assertEquals("Should remain active pending before 5th attempt", 1, dao.getPendingPlaylistMutationCount())
        }
        // 5th attempt marks it permanently failed -> SYNC_ERROR
        repo.syncPlaylistsWithPlex("srv1", "https://plex.example.com:32400", "tok")
        assertEquals(0, dao.getPendingPlaylistMutationCount())
        assertEquals(Playlist.SYNC_STATE_ERROR, dao.getCachedPlaylistById("pl_404")?.syncState)

        // Discard clears failed mutations and exits SYNC_ERROR
        repo.discardFailedPlaylistChanges("pl_404", "srv1", "https://plex.example.com:32400", "tok", isNetworkAvailable = false)
        assertEquals(Playlist.SYNC_STATE_SYNCED, dao.getCachedPlaylistById("pl_404")?.syncState)
        assertTrue(dao.getPlaylistMutationsForPlaylist("pl_404").isEmpty())
    }

    @Test
    fun playlistsScreen_rendersRetryAndDiscardRecoveryButtonsWith48dpTargets() {
        var retriedId: String? = null
        var discardedId: String? = null
        val failedPlaylist = Playlist(
            id = "pl_err_ui",
            title = "Roadtrip Mix",
            description = "Failed offline edit",
            trackCount = 1,
            durationTotalMs = 180_000L,
            tracks = listOf(
                Track(
                    id = "1",
                    ratingKey = "1",
                    title = "Nightcall",
                    artist = "Kavinsky",
                    album = "OutRun",
                    durationMs = 180_000L,
                    streamUrl = "https://plex/1",
                    thumbUrl = ""
                )
            ),
            syncState = Playlist.SYNC_STATE_ERROR,
            syncErrorMessage = "Server rejected change (HTTP 404)"
        )

        composeRule.setContent {
            MyApplicationTheme {
                PlaylistsScreen(
                    playlists = listOf(failedPlaylist),
                    favoriteTracks = emptyList(),
                    allTracks = emptyList(),
                    onPlayTrack = { _, _ -> },
                    failedPlaylistSyncCount = 1,
                    onRetryPlaylistSync = { retriedId = it },
                    onDiscardPlaylistSyncError = { discardedId = it }
                )
            }
        }

        composeRule.onNodeWithTag("playlists_failed_sync_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("playlist_sync_error_strip_pl_err_ui").assertIsDisplayed()

        val retryNode = composeRule.onNodeWithTag("retry_playlist_sync_pl_err_ui")
        retryNode.assertIsDisplayed()
        val retryBounds = retryNode.getUnclippedBoundsInRoot()
        assertTrue("Retry button height must be >= 48dp", (retryBounds.bottom - retryBounds.top) >= 48.dp)
        retryNode.performClick()
        assertEquals("pl_err_ui", retriedId)

        val discardNode = composeRule.onNodeWithTag("discard_playlist_sync_pl_err_ui")
        discardNode.assertIsDisplayed()
        val discardBounds = discardNode.getUnclippedBoundsInRoot()
        assertTrue("Discard button height must be >= 48dp", (discardBounds.bottom - discardBounds.top) >= 48.dp)
        discardNode.performClick()
        assertEquals("pl_err_ui", discardedId)
    }

    @Test
    fun deleteServer_cascadesPlaylistTables_andHealUpdatesPlaylistUrls() = runBlocking {
        val dao = db.plexDao()
        val offlineRepo = OfflineMetadataCacheRepository(dao)
        val playlistRepo = PlaylistSyncRepository(
            dao = dao,
            plexClient = PlexApiClient(),
            offlineMetadataRepository = offlineRepo
        )
        val libraryRepo = MusicLibraryRepository(dao)

        dao.upsertServer(
            PlexServerEntity(
                id = "srv_a",
                name = "A",
                serverUrl = "http://old.local:32400",
                token = "oldTok",
                selectedSectionIds = "1",
                availableSectionsJson = "1::Music",
                isActive = true
            )
        )
        dao.upsertServer(
            PlexServerEntity(
                id = "srv_b",
                name = "B",
                serverUrl = "http://b.local:32400",
                token = "bTok",
                selectedSectionIds = "1",
                availableSectionsJson = "1::Music",
                isActive = false
            )
        )

        dao.upsertPlaylistWithTracks(
            CachedPlaylistEntity(
                id = "pl_a",
                serverId = "srv_a",
                plexRatingKey = "10",
                title = "Server A Mix",
                thumbUrl = "http://old.local:32400/library/metadata/10/thumb?X-Plex-Token=oldTok",
                trackCount = 1
            ),
            listOf(
                CachedPlaylistTrackEntity(
                    playlistId = "pl_a",
                    position = 0,
                    serverId = "srv_a",
                    trackRatingKey = "100",
                    title = "Plex Track",
                    artist = "Artist",
                    album = "Album",
                    durationMs = 200_000L,
                    streamUrl = "http://old.local:32400/library/parts/100/file.flac?X-Plex-Token=oldTok",
                    thumbUrl = "http://old.local:32400/library/metadata/100/thumb?X-Plex-Token=oldTok",
                    artistThumbUrl = "https://is1-ssl.mzstatic.com/image/public/artist.jpg"
                )
            )
        )
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = "srv_a",
                playlistId = "pl_a",
                operation = PendingPlaylistMutationEntity.OP_UPDATE_META,
                payloadJson = JSONObject().put("title", "Renamed").toString()
            )
        )
        dao.upsertCachedPlaylist(
            CachedPlaylistEntity(
                id = "pl_b",
                serverId = "srv_b",
                plexRatingKey = "20",
                title = "Server B Mix"
            )
        )

        // 1. Heal cached playlist URLs for srv_a
        val healedCount = playlistRepo.healCachedPlaylistUrls("srv_a", "https://new-relay.plex.direct:32400", "newTok")
        assertTrue(healedCount >= 2)
        val healedPlaylist = dao.getCachedPlaylistById("pl_a")!!
        assertEquals("https://new-relay.plex.direct:32400/library/metadata/10/thumb?X-Plex-Token=newTok", healedPlaylist.thumbUrl)
        val healedTrack = dao.getPlaylistTracks("pl_a").first()
        assertEquals("https://new-relay.plex.direct:32400/library/parts/100/file.flac?X-Plex-Token=newTok", healedTrack.streamUrl)
        assertEquals("https://new-relay.plex.direct:32400/library/metadata/100/thumb?X-Plex-Token=newTok", healedTrack.thumbUrl)
        // Public non-Plex artwork URL must remain untouched
        assertEquals("https://is1-ssl.mzstatic.com/image/public/artist.jpg", healedTrack.artistThumbUrl)

        // 2. Delete srv_a -> cascades playlist tables for srv_a without touching srv_b
        libraryRepo.deleteServer("srv_a")
        assertNull(dao.getCachedPlaylistById("pl_a"))
        assertTrue(dao.getPlaylistTracks("pl_a").isEmpty())
        assertTrue(dao.getAllPlaylistMutationsForServer("srv_a").isEmpty())
        assertNotNull(dao.getCachedPlaylistById("pl_b"))
    }

    @Test
    fun migration11To12_preservesExistingPlaylistsAndMutations() = runBlocking {
        val dbName = "test_v11_to_v12_migration.db"
        app.deleteDatabase(dbName)
        val dbFile = app.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            raw.version = 11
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
            raw.execSQL("CREATE TABLE IF NOT EXISTS `cached_playlists` (`id` TEXT NOT NULL, `serverId` TEXT NOT NULL, `plexRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `trackCount` INTEGER NOT NULL, `durationTotalMs` INTEGER NOT NULL, `thumbUrl` TEXT NOT NULL, `isAiGenerated` INTEGER NOT NULL, `isSystemPlaylist` INTEGER NOT NULL, `isSmartPlexPlaylist` INTEGER NOT NULL, `aiPrompt` TEXT NOT NULL, `aiProviderLabel` TEXT NOT NULL, `syncState` TEXT NOT NULL, `isDeletedLocally` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, `lastSyncedAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlists_serverId` ON `cached_playlists` (`serverId`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlists_plexRatingKey` ON `cached_playlists` (`plexRatingKey`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlists_updatedAtMs` ON `cached_playlists` (`updatedAtMs`)")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `cached_playlist_tracks` (`playlistId` TEXT NOT NULL, `position` INTEGER NOT NULL, `serverId` TEXT NOT NULL, `trackRatingKey` TEXT NOT NULL, `plexPlaylistItemId` TEXT NOT NULL, `parentRatingKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `streamUrl` TEXT NOT NULL, `thumbUrl` TEXT NOT NULL, `artistThumbUrl` TEXT NOT NULL, `year` INTEGER NOT NULL, `genre` TEXT NOT NULL, `bitrate` TEXT NOT NULL, `format` TEXT NOT NULL, `trackIndex` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `lyrics` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastViewedAt` INTEGER NOT NULL, `viewCount` INTEGER NOT NULL, `userRating` REAL NOT NULL, `cachedAtMs` INTEGER NOT NULL, PRIMARY KEY(`playlistId`, `position`))")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlist_tracks_playlistId` ON `cached_playlist_tracks` (`playlistId`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlist_tracks_trackRatingKey` ON `cached_playlist_tracks` (`trackRatingKey`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_playlist_tracks_serverId` ON `cached_playlist_tracks` (`serverId`)")
            raw.execSQL("CREATE TABLE IF NOT EXISTS `pending_playlist_mutations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `serverId` TEXT NOT NULL, `playlistId` TEXT NOT NULL, `plexRatingKey` TEXT NOT NULL, `operation` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `retryCount` INTEGER NOT NULL)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_playlist_mutations_serverId` ON `pending_playlist_mutations` (`serverId`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_playlist_mutations_playlistId` ON `pending_playlist_mutations` (`playlistId`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_playlist_mutations_createdAtMs` ON `pending_playlist_mutations` (`createdAtMs`)")

            raw.execSQL("INSERT INTO `cached_playlists` VALUES ('pl_v11', 'srv1', '77', 'Legacy V11 Mix', 'Preserved', 0, 0, '', 0, 0, 0, '', '', 'SYNCED', 0, 1000, 1000)")
            raw.execSQL("INSERT INTO `pending_playlist_mutations` (`serverId`, `playlistId`, `plexRatingKey`, `operation`, `payloadJson`, `createdAtMs`, `retryCount`) VALUES ('srv1', 'pl_v11', '77', 'UPDATE_META', '{\"title\":\"Legacy Renamed\"}', 2000, 1)")
        }

        val migratedDb = Room.databaseBuilder(app, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        try {
            val pl = migratedDb.plexDao().getCachedPlaylistById("pl_v11")
            assertNotNull(pl)
            assertEquals("Legacy V11 Mix", pl?.title)
            assertEquals("", pl?.syncErrorMessage)
            val mutations = migratedDb.plexDao().getPendingPlaylistMutationsForServer("srv1")
            assertEquals(1, mutations.size)
            assertEquals("UPDATE_META", mutations.first().operation)
            assertFalse(mutations.first().isFailed)
            assertEquals("", mutations.first().lastError)
        } finally {
            migratedDb.close()
            app.deleteDatabase(dbName)
        }
    }
}
