package com.example

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.LibraryCacheManager
import com.example.data.local.PlayHistoryEntity
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.local.RecentlyPlayedMetadataCacheEntity
import com.example.data.remote.PlexApiClient
import com.example.data.repository.OfflineMetadataCacheRepository
import com.example.data.sync.PlexLibrarySyncWorker
import com.example.data.sync.PlexSyncScheduler
import com.example.model.Album
import com.example.model.Artist
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.model.Track
import com.example.ui.screens.PlexServerScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.ZuneViewModel
import kotlinx.coroutines.delay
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlexServerControlsAndSyncBugTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private lateinit var storage: PlexServerStorage

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val wmConfig = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, wmConfig)

        app.getSharedPreferences("plex_server_connections_v1", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        PlexServerStorage.resetCachedIdentityForTests()
        java.io.File(app.filesDir, "zune_offline_cache_backup_v1.json").delete()
        java.io.File(app.filesDir, "zune_offline_cache_backup_v1.json.tmp").delete()
        storage = PlexServerStorage(app)
        db = AppDatabase.getDatabase(app)
        runBlocking {
            db.plexDao().clearCachedRecentlyPlayed()
            db.plexDao().clearHistory()
            db.plexDao().clearAllIndexedTracks()
            db.plexDao().clearAllIndexedAlbums()
            db.plexDao().clearAllIndexedArtists()
            db.plexDao().getAllServers().forEach { db.plexDao().deleteServer(it.id) }
        }
        LibraryCacheManager.getInstance(app).trackMetadataDiskCache.clear()
    }

    @After
    fun tearDown() {
        runBlocking {
            db.plexDao().clearCachedRecentlyPlayed()
            db.plexDao().clearHistory()
            db.plexDao().clearAllIndexedTracks()
            db.plexDao().clearAllIndexedAlbums()
            db.plexDao().clearAllIndexedArtists()
            db.plexDao().getAllServers().forEach { db.plexDao().deleteServer(it.id) }
        }
        LibraryCacheManager.getInstance(app).trackMetadataDiskCache.clear()
        storage.clearAll()
        java.io.File(app.filesDir, "zune_offline_cache_backup_v1.json").delete()
        java.io.File(app.filesDir, "zune_offline_cache_backup_v1.json.tmp").delete()
        app.getSharedPreferences("plex_server_connections_v1", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun plexServerScreen_exposesDisconnectConfirmation_guardsUpdateWhileIndexing_andTogglesAutoSync() {
        var removedServerId: String? = null
        var isIndexingState by mutableStateOf(true)
        var backgroundSyncState by mutableStateOf(true)
        var deltaSyncClicks = 0

        val active = PlexAccount(
            id = "srv_ui_1",
            name = "Home NAS Plex",
            serverUrl = "http://192.168.1.50:32400",
            token = "tok_ui",
            selectedSectionIds = setOf("1"),
            availableSections = listOf("1" to "Music"),
            isActive = true,
            backgroundSyncEnabled = true,
            lastSyncedAt = 1_700_000_000_000L,
            totalIndexedTracks = 120
        )

        composeRule.setContent {
            val currentActive = active.copy(backgroundSyncEnabled = backgroundSyncState)
            MyApplicationTheme {
                PlexServerScreen(
                    accounts = listOf(currentActive),
                    activeAccount = currentActive,
                    serverConfig = PlexServerConfig(
                        serverId = currentActive.id,
                        serverUrl = currentActive.serverUrl,
                        token = currentActive.token,
                        serverName = currentActive.name,
                        selectedSectionIds = currentActive.selectedSectionIds,
                        isConnected = true,
                        backgroundSyncEnabled = backgroundSyncState,
                        lastSyncedAt = currentActive.lastSyncedAt
                    ),
                    isConnecting = false,
                    isIndexing = isIndexingState,
                    indexedCount = 120,
                    estimatedTotalTracks = 120,
                    statusMessage = null,
                    plexPinCode = null,
                    onSwitchAccount = {},
                    onRemoveAccount = { removedServerId = it },
                    onToggleLibrarySection = { _, _ -> },
                    onConnectNewServer = { _, _, _ -> },
                    onRescanLibrary = {},
                    onDeltaSyncLibrary = { deltaSyncClicks++ },
                    onToggleBackgroundSync = { backgroundSyncState = it },
                    onStartPinFlow = {},
                    onCancelPinFlow = {}
                )
            }
        }

        // Scroll to the active server card controls
        composeRule.onNodeWithTag("settings_screen_list")
            .performScrollToNode(hasTestTag("disconnect_active_server_button"))

        // 1. Update button must be disabled while indexing and enabled once idle
        composeRule.onNodeWithTag("delta_sync_now_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("rescan_library_button").assertIsNotEnabled()
        isIndexingState = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("delta_sync_now_button").assertIsEnabled()
        composeRule.onNodeWithTag("rescan_library_button").assertIsEnabled()
        composeRule.onNodeWithTag("delta_sync_now_button").performClick()
        assertEquals(1, deltaSyncClicks)

        // 2. Automatic Updates toggle turns OFF and back ON cleanly without getting stuck
        composeRule.onNodeWithTag("background_sync_switch").assertIsOn()
        composeRule.onNodeWithTag("background_sync_switch").performClick()
        composeRule.waitForIdle()
        assertFalse(backgroundSyncState)
        composeRule.onNodeWithTag("background_sync_switch").assertIsOff()
        composeRule.onNodeWithTag("background_sync_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(backgroundSyncState)
        composeRule.onNodeWithTag("background_sync_switch").assertIsOn()

        // 3. Disconnect Server button opens confirmation dialog and removes active server on confirm
        composeRule.onNodeWithTag("disconnect_active_server_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("disconnect_server_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_disconnect_server_button").performClick()
        composeRule.waitForIdle()
        assertEquals("srv_ui_1", removedServerId)
    }

    @Test
    fun viewModel_togglesAutomaticUpdatesRoundTripAndDisconnectsActiveServerCleanly() = runBlocking {
        val serverId = "srv_vm_bug_1"
        val entity = PlexServerEntity(
            id = serverId,
            name = "Studio Plex",
            serverUrl = "http://192.168.1.90:32400",
            token = "tok_vm",
            selectedSectionIds = "1",
            availableSectionsJson = """[{"id":"1","title":"Music"}]""",
            isActive = true,
            backgroundSyncEnabled = true,
            lastSyncedAt = System.currentTimeMillis()
        )
        db.plexDao().upsertServer(entity)
        storage.saveServer(entity)
        storage.setActiveServerId(serverId)
        db.plexDao().upsertIndexedTracks(
            listOf(
                IndexedTrackEntity(
                    serverId = serverId,
                    ratingKey = "trk_vm_1",
                    sectionId = "1",
                    parentRatingKey = "alb_vm_1",
                    title = "Motion",
                    artist = "Tycho",
                    album = "Dive",
                    durationMs = 240_000L,
                    streamUrl = "http://192.168.1.90:32400/library/parts/1/file.flac",
                    thumbUrl = "",
                    artistThumbUrl = "",
                    year = 2011,
                    genre = "Ambient",
                    bitrate = "FLAC",
                    format = "FLAC",
                    trackIndex = 1
                )
            )
        )

        val viewModel = ZuneViewModel(app)

        // Wait until init coroutine hydrates activeAccount
        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            if (viewModel.activeAccount.value?.id == serverId) return@repeat
            delay(50)
        }
        assertEquals(serverId, viewModel.activeAccount.value?.id)
        assertTrue(viewModel.activeAccount.value?.backgroundSyncEnabled == true)

        // 1. Turn OFF Automatic Updates without tapping Update first
        viewModel.toggleBackgroundSync(false)
        assertFalse(viewModel.activeAccount.value?.backgroundSyncEnabled == true)
        assertFalse(viewModel.serverConfig.value.backgroundSyncEnabled)

        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            val roomEnabled = db.plexDao().getServerById(serverId)?.backgroundSyncEnabled
            val storageEnabled = storage.getAllServers().firstOrNull { it.id == serverId }?.backgroundSyncEnabled
            if (roomEnabled == false && storageEnabled == false) return@repeat
            delay(50)
        }
        // Let any observeServersFlow emissions settle and verify setting did NOT revert to true
        delay(150)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("Room must keep backgroundSyncEnabled=false", db.plexDao().getServerById(serverId)?.backgroundSyncEnabled == true)
        assertFalse("Storage must keep backgroundSyncEnabled=false", storage.getAllServers().firstOrNull { it.id == serverId }?.backgroundSyncEnabled == true)
        assertFalse("activeAccount must stay false after Room flow emit", viewModel.activeAccount.value?.backgroundSyncEnabled == true)

        // Periodic WorkManager job should be cancelled
        val workAfterOff = WorkManager.getInstance(app)
            .getWorkInfosForUniqueWork(PlexSyncScheduler.UNIQUE_PERIODIC_SYNC_WORK)
            .get()
        assertTrue(workAfterOff.isEmpty() || workAfterOff.all { it.state == WorkInfo.State.CANCELLED })

        // 2. Turn ON Automatic Updates again cleanly
        viewModel.toggleBackgroundSync(true)
        assertTrue(viewModel.activeAccount.value?.backgroundSyncEnabled == true)
        assertTrue(viewModel.serverConfig.value.backgroundSyncEnabled)

        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            val roomEnabled = db.plexDao().getServerById(serverId)?.backgroundSyncEnabled
            val storageEnabled = storage.getAllServers().firstOrNull { it.id == serverId }?.backgroundSyncEnabled
            if (roomEnabled == true && storageEnabled == true) return@repeat
            delay(50)
        }
        delay(150)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(db.plexDao().getServerById(serverId)?.backgroundSyncEnabled == true)
        assertTrue(storage.getAllServers().firstOrNull { it.id == serverId }?.backgroundSyncEnabled == true)
        assertTrue(viewModel.activeAccount.value?.backgroundSyncEnabled == true)

        // 3. Disconnect active server cleanly clears active state, Room, and Storage
        viewModel.removeAccount(serverId)
        assertFalse("isIndexing must reset immediately on disconnect", viewModel.isIndexing.value)

        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            val stillInRoom = db.plexDao().getServerById(serverId)
            val stillInStorage = storage.getAllServers().any { it.id == serverId }
            if (stillInRoom == null && !stillInStorage && viewModel.activeAccount.value == null) return@repeat
            delay(50)
        }
        assertNull(db.plexDao().getServerById(serverId))
        assertTrue(storage.getAllServers().none { it.id == serverId })
        assertNull(viewModel.activeAccount.value)
        assertFalse(viewModel.serverConfig.value.isConnected)
        assertTrue(viewModel.accounts.value.isEmpty())
        assertFalse(com.example.data.local.OfflineCacheBackupManager(app).restoreIfNeeded(db.plexDao(), null))
        assertNull(db.plexDao().getServerById(serverId))
    }

    @Test
    fun performServerSync_abortsWithoutResurrectingServer_whenDisconnectedMidSync() = runBlocking {
        val serverId = "srv_mid_disconnect"
        val entity = PlexServerEntity(
            id = serverId,
            name = "Temp Plex",
            serverUrl = "http://192.168.1.99:32400",
            token = "tok_temp",
            selectedSectionIds = "1",
            availableSectionsJson = """[{"id":"1","title":"Music"}]""",
            isActive = true,
            backgroundSyncEnabled = true
        )
        db.plexDao().upsertServer(entity)
        storage.saveServer(entity)
        storage.setActiveServerId(serverId)

        val deletingClient = object : PlexApiClient() {
            override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
                // Simulate user tapping Disconnect while testConnection is in flight
                storage.removeServer(serverId)
                db.plexDao().deleteServer(serverId)
                return ConnectionResult(
                    success = true,
                    serverName = "Temp Plex",
                    musicSections = listOf("1" to "Music"),
                    resolvedUrl = "https://192-168-1-99.deadbeef.plex.direct:32400"
                )
            }
        }

        val outcome = PlexLibrarySyncWorker.performServerSync(
            dao = db.plexDao(),
            serverStorage = storage,
            plexClient = deletingClient,
            serverIdInput = serverId,
            serverUrlInput = entity.serverUrl,
            tokenInput = entity.token,
            sectionsInput = "1",
            enrichArtworkInline = false
        )

        assertTrue("Sync should report skipped after server was disconnected", outcome.skipped)
        assertNull("Disconnected server must NOT be resurrected in Room", db.plexDao().getServerById(serverId))
        assertTrue(
            "Disconnected server must NOT be resurrected in storage",
            storage.getAllServers().none { it.id == serverId }
        )
    }

    @Test
    fun performServerSync_populatesRecentlyPlayedStrictlyFromActuallyListenedTracks_andNormalizesSecondsToMillis() = runBlocking {
        val serverId = "srv_recent_strict"
        val entity = PlexServerEntity(
            id = serverId,
            name = "Audiophile NAS",
            serverUrl = "http://192.168.1.77:32400",
            token = "tok_strict",
            selectedSectionIds = "1",
            availableSectionsJson = """[{"id":"1","title":"Music"}]""",
            isActive = true,
            backgroundSyncEnabled = true
        )
        db.plexDao().upsertServer(entity)
        storage.saveServer(entity)
        storage.setActiveServerId(serverId)

        val scannedUnplayed = Track(
            id = "trk_scanned_unplayed",
            ratingKey = "trk_scanned_unplayed",
            parentRatingKey = "alb_1",
            title = "Scanned Fresh Track",
            artist = "Artist One",
            album = "Album One",
            durationMs = 200_000L,
            streamUrl = "http://192.168.1.77:32400/library/parts/1/file.flac",
            addedAt = 1_760_000_100L,
            lastViewedAt = 0L,
            viewCount = 0
        )
        val countWithoutTimestamp = Track(
            id = "trk_count_no_ts",
            ratingKey = "trk_count_no_ts",
            parentRatingKey = "alb_1",
            title = "Imported Play Count Only",
            artist = "Artist One",
            album = "Album One",
            durationMs = 210_000L,
            streamUrl = "http://192.168.1.77:32400/library/parts/2/file.flac",
            addedAt = 1_760_000_200L,
            lastViewedAt = 0L,
            viewCount = 4
        )
        val timestampWithZeroCount = Track(
            id = "trk_ts_zero_count",
            ratingKey = "trk_ts_zero_count",
            parentRatingKey = "alb_1",
            title = "Scanned Timestamp Without Play",
            artist = "Artist One",
            album = "Album One",
            durationMs = 220_000L,
            streamUrl = "http://192.168.1.77:32400/library/parts/3/file.flac",
            addedAt = 1_760_000_300L,
            lastViewedAt = 1_760_000_350L,
            viewCount = 0
        )
        val genuinelyListened = Track(
            id = "trk_actually_listened",
            ratingKey = "trk_actually_listened",
            parentRatingKey = "alb_1",
            title = "Real Recent Play",
            artist = "Artist One",
            album = "Album One",
            durationMs = 230_000L,
            streamUrl = "http://192.168.1.77:32400/library/parts/4/file.flac",
            addedAt = 1_750_000_000L,
            lastViewedAt = 1_760_000_500L,
            viewCount = 2
        )

        val allScannedTracks = listOf(
            scannedUnplayed,
            countWithoutTimestamp,
            timestampWithZeroCount,
            genuinelyListened
        )

        val fakeClient = object : PlexApiClient() {
            override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
                return ConnectionResult(
                    success = true,
                    serverName = "Audiophile NAS",
                    musicSections = listOf("1" to "Music"),
                    resolvedUrl = serverUrl
                )
            }

            override suspend fun getArtists(serverUrl: String, token: String, sectionId: String, pageSize: Int): List<Artist> =
                listOf(Artist(id = "art_1", ratingKey = "art_1", name = "Artist One"))

            override suspend fun getAlbums(
                serverUrl: String,
                token: String,
                sectionId: String,
                artistRatingKey: String?,
                pageSize: Int
            ): List<Album> =
                listOf(Album(id = "alb_1", ratingKey = "alb_1", title = "Album One", artist = "Artist One", year = 2024))

            override suspend fun getTracks(
                serverUrl: String,
                token: String,
                sectionId: String,
                albumRatingKey: String?,
                artistRatingKey: String?,
                pageSize: Int,
                onBatchLoaded: (suspend (List<Track>, Int) -> Unit)?,
                onBatchStep: (suspend (List<Track>, Int, Int) -> Unit)?
            ): List<Track> {
                onBatchStep?.invoke(allScannedTracks, allScannedTracks.size, allScannedTracks.size)
                return allScannedTracks
            }
        }

        val outcome = PlexLibrarySyncWorker.performServerSync(
            dao = db.plexDao(),
            serverStorage = storage,
            plexClient = fakeClient,
            serverIdInput = serverId,
            serverUrlInput = entity.serverUrl,
            tokenInput = entity.token,
            sectionsInput = "1",
            enrichArtworkInline = false
        )

        assertTrue(outcome.success)
        assertEquals(4, outcome.indexedCount)

        // Only the genuinely listened track may appear in cached_recently_played_metadata & indexed recently played
        val cachedRows = db.plexDao().getCachedRecentlyPlayedMetadata(50)
        assertEquals(listOf("trk_actually_listened"), cachedRows.map { it.ratingKey })
        assertEquals(1_760_000_500_000L, cachedRows.first().lastPlayedAt)

        val indexedRecent = db.plexDao().getRecentlyPlayedTracks(serverId, listOf("1"), 50)
        assertEquals(listOf("trk_actually_listened"), indexedRecent.map { it.ratingKey })
    }

    @Test
    fun offlineMetadataRepository_ignoresUnplayedLruTracks_andPrunesPreExistingPollutedCacheRows() = runBlocking {
        val dao = db.plexDao()
        val lruManager = LibraryCacheManager.getInstance(app)
        val offlineRepo = OfflineMetadataCacheRepository(dao, lruManager)

        // 1. Scanned/playlist tracks cached in LRU must NOT leak into getCachedRecentlyPlayedTracks()
        val scannedOnlyTrack = Track(
            id = "lru_scanned_only",
            ratingKey = "lru_scanned_only",
            title = "Scanned Playlist Entry",
            artist = "Various",
            album = "Compilations",
            durationMs = 190_000L,
            streamUrl = "http://192.168.1.77:32400/library/parts/9/file.flac",
            lastViewedAt = 0L,
            viewCount = 0
        )
        offlineRepo.cacheTracksMetadataForOffline(listOf(scannedOnlyTrack), serverId = "srv_lru")
        assertTrue(
            "Unplayed LRU tracks must never appear as recently played when metadata table is empty",
            offlineRepo.getCachedRecentlyPlayedTracks().isEmpty()
        )

        // 2. Pre-existing polluted cached_recently_played_metadata rows (e.g. count without lastViewedAt,
        // or lastViewedAt without count, or zero lastPlayedAt) must be pruned while preserving genuine plays
        dao.upsertIndexedTracks(
            listOf(
                IndexedTrackEntity(
                    serverId = "srv_prune",
                    ratingKey = "polluted_count_only",
                    sectionId = "1",
                    parentRatingKey = "alb_p",
                    title = "Count Without Listen Timestamp",
                    artist = "A",
                    album = "B",
                    durationMs = 180_000L,
                    streamUrl = "http://plex/1",
                    thumbUrl = "",
                    artistThumbUrl = "",
                    year = 2024,
                    genre = "Rock",
                    bitrate = "320 kbps",
                    format = "MP3",
                    trackIndex = 1,
                    addedAt = 1_750_000_000L,
                    lastViewedAt = 0L,
                    viewCount = 5
                ),
                IndexedTrackEntity(
                    serverId = "srv_prune",
                    ratingKey = "polluted_ts_only",
                    sectionId = "1",
                    parentRatingKey = "alb_p",
                    title = "Timestamp Without Play Count",
                    artist = "A",
                    album = "B",
                    durationMs = 180_000L,
                    streamUrl = "http://plex/2",
                    thumbUrl = "",
                    artistThumbUrl = "",
                    year = 2024,
                    genre = "Rock",
                    bitrate = "320 kbps",
                    format = "MP3",
                    trackIndex = 2,
                    addedAt = 1_750_000_000L,
                    lastViewedAt = 1_760_000_000L,
                    viewCount = 0
                )
            )
        )
        dao.upsertCachedRecentlyPlayedBatch(
            listOf(
                RecentlyPlayedMetadataCacheEntity(
                    ratingKey = "polluted_count_only",
                    serverId = "srv_prune",
                    sectionId = "1",
                    parentRatingKey = "alb_p",
                    title = "Count Without Listen Timestamp",
                    artist = "A",
                    album = "B",
                    durationMs = 180_000L,
                    streamUrl = "http://plex/1",
                    thumbUrl = "",
                    artistThumbUrl = "",
                    year = 2024,
                    genre = "Rock",
                    bitrate = "320 kbps",
                    format = "MP3",
                    trackIndex = 1,
                    lastPlayedAt = 1_760_000_999_000L,
                    playCount = 5
                ),
                RecentlyPlayedMetadataCacheEntity(
                    ratingKey = "polluted_ts_only",
                    serverId = "srv_prune",
                    sectionId = "1",
                    parentRatingKey = "alb_p",
                    title = "Timestamp Without Play Count",
                    artist = "A",
                    album = "B",
                    durationMs = 180_000L,
                    streamUrl = "http://plex/2",
                    thumbUrl = "",
                    artistThumbUrl = "",
                    year = 2024,
                    genre = "Rock",
                    bitrate = "320 kbps",
                    format = "MP3",
                    trackIndex = 2,
                    lastPlayedAt = 1_760_000_888_000L,
                    playCount = 1
                ),
                RecentlyPlayedMetadataCacheEntity(
                    ratingKey = "local_history_play",
                    serverId = "srv_prune",
                    sectionId = "1",
                    parentRatingKey = "alb_p",
                    title = "Played Locally",
                    artist = "A",
                    album = "B",
                    durationMs = 180_000L,
                    streamUrl = "http://plex/3",
                    thumbUrl = "",
                    artistThumbUrl = "",
                    year = 2024,
                    genre = "Rock",
                    bitrate = "320 kbps",
                    format = "MP3",
                    trackIndex = 3,
                    lastPlayedAt = 1_760_001_000_000L,
                    playCount = 1
                )
            )
        )
        dao.recordPlay(
            PlayHistoryEntity(
                ratingKey = "local_history_play",
                parentRatingKey = "alb_p",
                title = "Played Locally",
                artist = "A",
                album = "B",
                durationMs = 180_000L,
                streamUrl = "http://plex/3",
                thumbUrl = "",
                artistThumbUrl = "",
                playedAt = 1_760_001_000_000L
            )
        )

        offlineRepo.syncFromHistoryAndIndexedTracks("srv_prune")

        val surviving = dao.getCachedRecentlyPlayedMetadata(50)
        assertEquals(listOf("local_history_play"), surviving.map { it.ratingKey })
    }
}
