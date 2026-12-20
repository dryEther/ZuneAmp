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
import com.example.data.local.ArtworkResolutionStage
import com.example.data.local.CachedPlaylistEntity
import com.example.data.local.CachedPlaylistTrackEntity
import com.example.data.local.FavoriteTrackEntity
import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.LibraryCacheManager
import com.example.data.local.OfflineCacheBackupManager
import com.example.data.local.PendingPlaylistMutationEntity
import com.example.data.local.PendingRatingSync
import com.example.data.local.PinnedItemEntity
import com.example.data.local.PlayHistoryEntity
import com.example.data.local.PlexRatedItemType
import com.example.data.local.PlexRatingSyncQueue
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.local.RecentlyPlayedMetadataCacheEntity
import com.example.data.local.TrackListeningHabitEntity
import com.example.data.remote.OnlineArtworkClient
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
    private lateinit var viewModelStore: androidx.lifecycle.ViewModelStore

    private fun createTestViewModel(key: String = "vm_${System.nanoTime()}"): ZuneViewModel {
        val factory = androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(app)
        return androidx.lifecycle.ViewModelProvider(viewModelStore, factory)[key, ZuneViewModel::class.java]
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        viewModelStore = androidx.lifecycle.ViewModelStore()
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
            db.plexDao().clearAllFavorites()
            db.plexDao().clearAllPinnedItems()
            db.plexDao().clearListeningHabits()
            db.plexDao().clearAllCachedPlaylistTracks()
            db.plexDao().clearAllCachedPlaylists()
            db.plexDao().clearAllPendingPlaylistMutations()
            db.plexDao().clearAllIndexedTracks()
            db.plexDao().clearAllIndexedAlbums()
            db.plexDao().clearAllIndexedArtists()
            db.plexDao().getAllServers().forEach { db.plexDao().deleteServer(it.id) }
        }
        app.getSharedPreferences("zune_plex_pending_ratings_v1", Context.MODE_PRIVATE).edit().clear().commit()
        LibraryCacheManager.getInstance(app).clearAll()
    }

    @After
    fun tearDown() {
        if (::viewModelStore.isInitialized) {
            viewModelStore.clear()
        }
        shadowOf(Looper.getMainLooper()).idle()
        runBlocking {
            db.plexDao().clearCachedRecentlyPlayed()
            db.plexDao().clearHistory()
            db.plexDao().clearAllFavorites()
            db.plexDao().clearAllPinnedItems()
            db.plexDao().clearListeningHabits()
            db.plexDao().clearAllCachedPlaylistTracks()
            db.plexDao().clearAllCachedPlaylists()
            db.plexDao().clearAllPendingPlaylistMutations()
            db.plexDao().clearAllIndexedTracks()
            db.plexDao().clearAllIndexedAlbums()
            db.plexDao().clearAllIndexedArtists()
            db.plexDao().getAllServers().forEach { db.plexDao().deleteServer(it.id) }
        }
        app.getSharedPreferences("zune_plex_pending_ratings_v1", Context.MODE_PRIVATE).edit().clear().commit()
        LibraryCacheManager.getInstance(app).clearAll()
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

        val viewModel = createTestViewModel("vm_toggles")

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

    @Test
    fun removeAccount_singleServer_deletesAllCachesAndUiStateAndDoesNotResurrect() = runBlocking {
        val serverId = "srv_single_wipe"
        val origin = "http://192.168.1.41:32400"
        val dao = db.plexDao()
        val lru = LibraryCacheManager.getInstance(app)
        val ratingQueue = PlexRatingSyncQueue(app)
        val backupManager = OfflineCacheBackupManager(app)

        val server = PlexServerEntity(
            id = serverId,
            name = "Home NAS",
            serverUrl = origin,
            token = "tok_single",
            selectedSectionIds = "1",
            availableSectionsJson = """[{"id":"1","title":"Music"}]""",
            isActive = true,
            backgroundSyncEnabled = true,
            lastSyncedAt = System.currentTimeMillis()
        )
        dao.upsertServer(server)
        storage.saveServer(server)
        storage.setActiveServerId(serverId)

        val track = Track(
            id = "trk_s1",
            ratingKey = "trk_s1",
            parentRatingKey = "alb_s1",
            title = "Lone Track",
            artist = "Solo Artist",
            album = "Solo Album",
            durationMs = 200_000L,
            streamUrl = "$origin/library/parts/1/file.flac?X-Plex-Token=tok_single",
            thumbUrl = "$origin/library/metadata/1/thumb?X-Plex-Token=tok_single",
            artistThumbUrl = "$origin/library/metadata/2/thumb?X-Plex-Token=tok_single",
            year = 2023,
            genre = "Ambient",
            addedAt = 1_760_000_000L,
            lastViewedAt = 1_760_000_500_000L,
            viewCount = 3,
            isFavorite = true
        )

        dao.upsertIndexedTracks(
            listOf(
                IndexedTrackEntity(
                    serverId = serverId,
                    ratingKey = "trk_s1",
                    sectionId = "1",
                    parentRatingKey = "alb_s1",
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                    streamUrl = track.streamUrl,
                    thumbUrl = track.thumbUrl,
                    artistThumbUrl = track.artistThumbUrl,
                    year = track.year,
                    genre = track.genre,
                    bitrate = "FLAC",
                    format = "FLAC",
                    trackIndex = 1,
                    isFavorite = true,
                    addedAt = track.addedAt,
                    lastViewedAt = track.lastViewedAt,
                    viewCount = track.viewCount
                )
            )
        )
        dao.upsertIndexedAlbums(
            listOf(
                IndexedAlbumEntity(
                    serverId = serverId,
                    ratingKey = "alb_s1",
                    sectionId = "1",
                    title = track.album,
                    artist = track.artist,
                    year = 2023,
                    thumbUrl = track.thumbUrl,
                    trackCount = 1,
                    genre = "Ambient",
                    addedAt = track.addedAt,
                    lastViewedAt = track.lastViewedAt
                )
            )
        )
        dao.upsertIndexedArtists(
            listOf(
                IndexedArtistEntity(
                    serverId = serverId,
                    ratingKey = "art_s1",
                    sectionId = "1",
                    name = track.artist,
                    thumbUrl = track.artistThumbUrl,
                    bio = "",
                    albumCount = 1,
                    trackCount = 1
                )
            )
        )
        dao.upsertCachedRecentlyPlayed(
            RecentlyPlayedMetadataCacheEntity(
                ratingKey = "trk_s1",
                serverId = serverId,
                sectionId = "1",
                parentRatingKey = "alb_s1",
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                streamUrl = track.streamUrl,
                thumbUrl = track.thumbUrl,
                artistThumbUrl = track.artistThumbUrl,
                year = 2023,
                genre = "Ambient",
                bitrate = "FLAC",
                format = "FLAC",
                trackIndex = 1,
                isFavorite = true,
                lastPlayedAt = track.lastViewedAt,
                playCount = 3
            )
        )
        dao.recordPlay(
            PlayHistoryEntity(
                ratingKey = "trk_s1",
                parentRatingKey = "alb_s1",
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                streamUrl = track.streamUrl,
                thumbUrl = track.thumbUrl,
                artistThumbUrl = track.artistThumbUrl,
                playedAt = track.lastViewedAt
            )
        )
        dao.addFavorite(
            FavoriteTrackEntity(
                ratingKey = "trk_s1",
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                streamUrl = track.streamUrl,
                thumbUrl = track.thumbUrl,
                artistThumbUrl = track.artistThumbUrl
            )
        )
        dao.addPin(
            PinnedItemEntity(
                itemId = "album:alb_s1",
                itemType = "ALBUM",
                title = track.album,
                subtitle = track.artist,
                thumbUrl = track.thumbUrl
            )
        )
        dao.upsertListeningHabit(
            TrackListeningHabitEntity(
                ratingKey = "trk_s1",
                title = track.title,
                artist = track.artist,
                album = track.album,
                playCount = 3,
                lastPlayedAt = track.lastViewedAt
            )
        )
        dao.upsertPlaylistWithTracks(
            CachedPlaylistEntity(
                id = "pl_s1",
                serverId = serverId,
                plexRatingKey = "777",
                title = "Single Mix",
                trackCount = 1,
                thumbUrl = track.thumbUrl
            ),
            listOf(
                CachedPlaylistTrackEntity(
                    playlistId = "pl_s1",
                    position = 0,
                    serverId = serverId,
                    trackRatingKey = "trk_s1",
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                    streamUrl = track.streamUrl,
                    thumbUrl = track.thumbUrl
                )
            )
        )
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = serverId,
                playlistId = "pl_s1",
                operation = PendingPlaylistMutationEntity.OP_UPDATE_META,
                payloadJson = """{"title":"Updated"}"""
            )
        )

        lru.putTrackMetadata(track)
        lru.artworkDiskCache.put(track.thumbUrl, ArtworkResolutionStage.FULL_RES, ByteArray(128) { 1 }, generateLowResIfFull = false)
        ratingQueue.enqueue(PendingRatingSync(serverId, "trk_s1", PlexRatedItemType.TRACK, 8f))
        backupManager.saveSnapshot(dao)

        val viewModel = createTestViewModel("vm_single")
        val smartCacheFile = viewModel.playerManager.storageManager.getSmartCacheFile("trk_s1")
        smartCacheFile.parentFile?.mkdirs()
        smartCacheFile.writeBytes(ByteArray(40 * 1024) { 2 })
        val downloadFile = viewModel.playerManager.storageManager.getOfflineDownloadFile("trk_s1")
        downloadFile.parentFile?.mkdirs()
        downloadFile.writeBytes(ByteArray(40 * 1024) { 3 })

        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            if (viewModel.activeAccount.value?.id == serverId &&
                viewModel.tracks.value.isNotEmpty() &&
                viewModel.albums.value.isNotEmpty() &&
                viewModel.playlists.value.isNotEmpty()
            ) return@repeat
            delay(50)
        }
        assertTrue(viewModel.tracks.value.isNotEmpty())
        assertTrue(viewModel.albums.value.isNotEmpty())
        assertTrue(viewModel.artists.value.isNotEmpty())
        assertTrue(viewModel.playlists.value.isNotEmpty())

        // Disconnect the sole server
        viewModel.removeAccount(serverId)

        repeat(60) {
            shadowOf(Looper.getMainLooper()).idle()
            if (dao.getServerById(serverId) == null &&
                dao.getTotalIndexedTracksCount() == 0 &&
                dao.getCachedRecentlyPlayedCount() == 0 &&
                viewModel.tracks.value.isEmpty() &&
                viewModel.recentlyAddedAlbums.value.isEmpty() &&
                viewModel.playlists.value.isEmpty()
            ) return@repeat
            delay(50)
        }
        delay(150)
        shadowOf(Looper.getMainLooper()).idle()

        // All Room tables must be empty
        assertNull(dao.getServerById(serverId))
        assertEquals(0, dao.getTotalIndexedTracksCount())
        assertEquals(0, dao.getTotalIndexedAlbumsCount())
        assertEquals(0, dao.getTotalIndexedArtistsCount())
        assertEquals(0, dao.getCachedRecentlyPlayedCount())
        assertTrue(dao.getAllPlayHistory().isEmpty())
        assertTrue(dao.getFavoriteTracks().isEmpty())
        assertTrue(dao.getPinnedItems().isEmpty())
        assertTrue(dao.getAllListeningHabits().isEmpty())
        assertTrue(dao.getAllCachedPlaylists().isEmpty())
        assertTrue(dao.getAllPendingPlaylistMutations().isEmpty())

        // Disk / audio / download / rating / backup caches must be cleared
        assertFalse(lru.containsTrackMetadata("trk_s1"))
        assertEquals(0, lru.artworkDiskCache.entryCount())
        assertFalse(smartCacheFile.exists())
        assertFalse(downloadFile.exists())
        assertEquals(0, ratingQueue.count())
        assertFalse(java.io.File(app.filesDir, "zune_offline_cache_backup_v1.json").exists())

        // All UI StateFlows must be cleared
        assertNull(viewModel.activeAccount.value)
        assertTrue(viewModel.accounts.value.isEmpty())
        assertTrue(viewModel.tracks.value.isEmpty())
        assertTrue(viewModel.wholeLibraryIndex.value.isEmpty())
        assertTrue(viewModel.albums.value.isEmpty())
        assertTrue(viewModel.artists.value.isEmpty())
        assertTrue(viewModel.recentlyAddedAlbums.value.isEmpty())
        assertTrue(viewModel.recentlyAddedTracks.value.isEmpty())
        assertTrue(viewModel.recentlyPlayedTracks.value.isEmpty())
        assertTrue(viewModel.quickMixes.value.isEmpty())
        assertTrue(viewModel.smartPlaylists.value.isEmpty())
        assertTrue(viewModel.playlists.value.isEmpty())
        assertNull(viewModel.selectedAlbum.value)
        assertNull(viewModel.selectedArtist.value)

        // Fresh ViewModel restart must NOT resurrect anything
        val restartedVm = createTestViewModel("vm_single_restart")
        delay(250)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(restartedVm.activeAccount.value)
        assertTrue(restartedVm.tracks.value.isEmpty())
        assertTrue(restartedVm.albums.value.isEmpty())
        assertTrue(restartedVm.playlists.value.isEmpty())
    }

    @Test
    fun removeAccount_multiServer_disconnectingActiveServerDeletesOnlyItsCacheAndSwitchesToRemainingServer() = runBlocking {
        val serverA = "srv_multi_a"
        val serverB = "srv_multi_b"
        val originA = "http://192.168.1.10:32400"
        val originB = "http://192.168.1.20:32400"
        val dao = db.plexDao()
        val lru = LibraryCacheManager.getInstance(app)
        val ratingQueue = PlexRatingSyncQueue(app)

        seedServerWithFullCache(
            dao = dao,
            serverId = serverA,
            serverName = "Server Alpha",
            origin = originA,
            token = "tok_a",
            isActive = true,
            uniqueTrackKey = "trk_a_only",
            sharedTrackKey = "rk_shared_1",
            albumKey = "alb_a",
            artistKey = "art_a",
            playlistId = "pl_a",
            label = "Alpha"
        )
        seedServerWithFullCache(
            dao = dao,
            serverId = serverB,
            serverName = "Server Beta",
            origin = originB,
            token = "tok_b",
            isActive = false,
            uniqueTrackKey = "trk_b_only",
            sharedTrackKey = "rk_shared_1",
            albumKey = "alb_b",
            artistKey = "art_b",
            playlistId = "pl_b",
            label = "Beta"
        )
        ratingQueue.enqueue(PendingRatingSync(serverA, "trk_a_only", PlexRatedItemType.TRACK, 8f))
        ratingQueue.enqueue(PendingRatingSync(serverB, "trk_b_only", PlexRatedItemType.TRACK, 10f))

        val viewModel = createTestViewModel("vm_multi_active")
        val smartA = viewModel.playerManager.storageManager.getSmartCacheFile("trk_a_only").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(40 * 1024) { 1 })
        }
        val smartB = viewModel.playerManager.storageManager.getSmartCacheFile("trk_b_only").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(40 * 1024) { 2 })
        }
        lru.putTrackMetadata(
            Track(
                id = "trk_a_only",
                ratingKey = "trk_a_only",
                title = "Alpha Exclusive",
                artist = "Alpha Artist",
                album = "Alpha Album",
                durationMs = 200_000L,
                streamUrl = "$originA/library/parts/1/file.flac"
            )
        )
        lru.putTrackMetadata(
            Track(
                id = "trk_b_only",
                ratingKey = "trk_b_only",
                title = "Beta Exclusive",
                artist = "Beta Artist",
                album = "Beta Album",
                durationMs = 200_000L,
                streamUrl = "$originB/library/parts/2/file.flac"
            )
        )

        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            if (viewModel.activeAccount.value?.id == serverA && viewModel.tracks.value.isNotEmpty()) return@repeat
            delay(50)
        }
        assertEquals(serverA, viewModel.activeAccount.value?.id)

        // Disconnect ACTIVE Server A
        viewModel.removeAccount(serverA)

        repeat(60) {
            shadowOf(Looper.getMainLooper()).idle()
            if (dao.getServerById(serverA) == null &&
                viewModel.activeAccount.value?.id == serverB &&
                viewModel.tracks.value.any { it.ratingKey == "trk_b_only" }
            ) return@repeat
            delay(50)
        }
        delay(150)
        shadowOf(Looper.getMainLooper()).idle()

        // Server A deleted completely
        assertNull(dao.getServerById(serverA))
        assertEquals(0, dao.getTrackCountForServer(serverA))
        assertEquals(0, dao.getAlbumsCountForServer(serverA))
        assertEquals(0, dao.getArtistsCountForServer(serverA))
        assertNull(dao.getCachedPlaylistById("pl_a"))
        assertTrue(dao.getAllPlaylistMutationsForServer(serverA).isEmpty())
        assertTrue(dao.getAllPlayHistory().none { it.ratingKey == "trk_a_only" })
        assertTrue(dao.getFavoriteTracks().none { it.ratingKey == "trk_a_only" })
        assertTrue(dao.getPinnedItems().none { it.itemId == "album:alb_a" })
        assertFalse(lru.containsTrackMetadata("trk_a_only"))
        assertFalse(smartA.exists())
        assertTrue(ratingQueue.getPendingForServer(serverA).isEmpty())

        // Server B remains completely intact and active
        assertNotNull(dao.getServerById(serverB))
        assertEquals(2, dao.getTrackCountForServer(serverB))
        assertEquals(1, dao.getAlbumsCountForServer(serverB))
        assertEquals(1, dao.getArtistsCountForServer(serverB))
        assertNotNull(dao.getCachedPlaylistById("pl_b"))
        assertTrue(dao.getAllPlayHistory().any { it.ratingKey == "trk_b_only" })
        assertTrue(dao.getFavoriteTracks().any { it.ratingKey == "trk_b_only" })
        assertTrue(dao.getPinnedItems().any { it.itemId == "album:alb_b" })
        assertTrue(lru.containsTrackMetadata("trk_b_only"))
        assertTrue(smartB.exists())
        assertEquals(1, ratingQueue.getPendingForServer(serverB).size)

        // UI state shows ONLY Server B's data
        assertEquals(serverB, viewModel.activeAccount.value?.id)
        assertTrue(viewModel.tracks.value.any { it.ratingKey == "trk_b_only" })
        assertTrue(viewModel.tracks.value.none { it.ratingKey == "trk_a_only" })
        assertTrue(viewModel.albums.value.any { it.ratingKey == "alb_b" })
        assertTrue(viewModel.albums.value.none { it.ratingKey == "alb_a" })
        assertTrue(viewModel.artists.value.any { it.ratingKey == "art_b" })
        assertTrue(viewModel.artists.value.none { it.ratingKey == "art_a" })
        assertTrue(viewModel.playlists.value.any { it.id == "pl_b" })
        assertTrue(viewModel.playlists.value.none { it.id == "pl_a" })
    }

    @Test
    fun removeAccount_multiServer_disconnectingInactiveServerDeletesOnlyItsCacheAndKeepsActiveUntouched() = runBlocking {
        val serverA = "srv_inact_a"
        val serverB = "srv_inact_b"
        val originA = "http://192.168.1.30:32400"
        val originB = "http://192.168.1.40:32400"
        val dao = db.plexDao()
        val ratingQueue = PlexRatingSyncQueue(app)

        seedServerWithFullCache(
            dao = dao,
            serverId = serverA,
            serverName = "Primary Server",
            origin = originA,
            token = "tok_a2",
            isActive = true,
            uniqueTrackKey = "trk_prim_only",
            sharedTrackKey = "rk_shared_2",
            albumKey = "alb_prim",
            artistKey = "art_prim",
            playlistId = "pl_prim",
            label = "Primary"
        )
        seedServerWithFullCache(
            dao = dao,
            serverId = serverB,
            serverName = "Secondary Server",
            origin = originB,
            token = "tok_b2",
            isActive = false,
            uniqueTrackKey = "trk_sec_only",
            sharedTrackKey = "rk_shared_2",
            albumKey = "alb_sec",
            artistKey = "art_sec",
            playlistId = "pl_sec",
            label = "Secondary"
        )
        ratingQueue.enqueue(PendingRatingSync(serverA, "trk_prim_only", PlexRatedItemType.TRACK, 9f))
        ratingQueue.enqueue(PendingRatingSync(serverB, "trk_sec_only", PlexRatedItemType.TRACK, 7f))

        val viewModel = createTestViewModel("vm_multi_inactive")
        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            if (viewModel.activeAccount.value?.id == serverA && viewModel.tracks.value.any { it.ratingKey == "trk_prim_only" }) return@repeat
            delay(50)
        }
        assertEquals(serverA, viewModel.activeAccount.value?.id)

        // Disconnect INACTIVE Server B
        viewModel.removeAccount(serverB)

        repeat(60) {
            shadowOf(Looper.getMainLooper()).idle()
            if (dao.getServerById(serverB) == null &&
                viewModel.accounts.value.size == 1 &&
                ratingQueue.getPendingForServer(serverB).isEmpty()
            ) return@repeat
            delay(50)
        }
        delay(150)
        shadowOf(Looper.getMainLooper()).idle()

        // Server B deleted
        assertNull(dao.getServerById(serverB))
        assertEquals(0, dao.getTrackCountForServer(serverB))
        assertNull(dao.getCachedPlaylistById("pl_sec"))
        assertTrue(ratingQueue.getPendingForServer(serverB).isEmpty())

        // Server A remains active & completely untouched
        assertEquals(serverA, viewModel.activeAccount.value?.id)
        assertEquals(2, dao.getTrackCountForServer(serverA))
        assertNotNull(dao.getCachedPlaylistById("pl_prim"))
        assertEquals(1, ratingQueue.getPendingForServer(serverA).size)
        assertTrue(viewModel.tracks.value.any { it.ratingKey == "trk_prim_only" })
        assertTrue(viewModel.tracks.value.none { it.ratingKey == "trk_sec_only" })
        assertTrue(viewModel.albums.value.any { it.ratingKey == "alb_prim" })
        assertTrue(viewModel.playlists.value.any { it.id == "pl_prim" })
        assertTrue(viewModel.playlists.value.none { it.id == "pl_sec" })
    }

    private suspend fun seedServerWithFullCache(
        dao: com.example.data.local.PlexDao,
        serverId: String,
        serverName: String,
        origin: String,
        token: String,
        isActive: Boolean,
        uniqueTrackKey: String,
        sharedTrackKey: String,
        albumKey: String,
        artistKey: String,
        playlistId: String,
        label: String
    ) {
        val now = System.currentTimeMillis()
        val entity = PlexServerEntity(
            id = serverId,
            name = serverName,
            serverUrl = origin,
            token = token,
            selectedSectionIds = "1",
            availableSectionsJson = """[{"id":"1","title":"Music"}]""",
            isActive = isActive,
            backgroundSyncEnabled = true,
            lastSyncedAt = now
        )
        dao.upsertServer(entity)
        storage.saveServer(entity)
        if (isActive) storage.setActiveServerId(serverId)

        val uniqueStream = "$origin/library/parts/1/file.flac?X-Plex-Token=$token"
        val uniqueThumb = "$origin/library/metadata/1/thumb?X-Plex-Token=$token"
        val sharedStream = "$origin/library/parts/2/file.flac?X-Plex-Token=$token"

        dao.upsertIndexedTracks(
            listOf(
                IndexedTrackEntity(
                    serverId = serverId,
                    ratingKey = uniqueTrackKey,
                    sectionId = "1",
                    parentRatingKey = albumKey,
                    title = "$label Unique Song",
                    artist = "$label Artist",
                    album = "$label Album",
                    durationMs = 200_000L,
                    streamUrl = uniqueStream,
                    thumbUrl = uniqueThumb,
                    artistThumbUrl = uniqueThumb,
                    year = 2024,
                    genre = "Rock",
                    bitrate = "FLAC",
                    format = "FLAC",
                    trackIndex = 1,
                    isFavorite = true,
                    addedAt = now,
                    lastViewedAt = now,
                    viewCount = 2
                ),
                IndexedTrackEntity(
                    serverId = serverId,
                    ratingKey = sharedTrackKey,
                    sectionId = "1",
                    parentRatingKey = albumKey,
                    title = "$label Shared Key Song",
                    artist = "$label Artist",
                    album = "$label Album",
                    durationMs = 190_000L,
                    streamUrl = sharedStream,
                    thumbUrl = uniqueThumb,
                    artistThumbUrl = uniqueThumb,
                    year = 2024,
                    genre = "Rock",
                    bitrate = "FLAC",
                    format = "FLAC",
                    trackIndex = 2,
                    addedAt = now
                )
            )
        )
        dao.upsertIndexedAlbums(
            listOf(
                IndexedAlbumEntity(
                    serverId = serverId,
                    ratingKey = albumKey,
                    sectionId = "1",
                    title = "$label Album",
                    artist = "$label Artist",
                    year = 2024,
                    thumbUrl = uniqueThumb,
                    trackCount = 2,
                    genre = "Rock",
                    addedAt = now,
                    lastViewedAt = now
                )
            )
        )
        dao.upsertIndexedArtists(
            listOf(
                IndexedArtistEntity(
                    serverId = serverId,
                    ratingKey = artistKey,
                    sectionId = "1",
                    name = "$label Artist",
                    thumbUrl = uniqueThumb,
                    bio = "",
                    albumCount = 1,
                    trackCount = 2
                )
            )
        )
        dao.upsertCachedRecentlyPlayed(
            RecentlyPlayedMetadataCacheEntity(
                ratingKey = uniqueTrackKey,
                serverId = serverId,
                sectionId = "1",
                parentRatingKey = albumKey,
                title = "$label Unique Song",
                artist = "$label Artist",
                album = "$label Album",
                durationMs = 200_000L,
                streamUrl = uniqueStream,
                thumbUrl = uniqueThumb,
                artistThumbUrl = uniqueThumb,
                year = 2024,
                genre = "Rock",
                bitrate = "FLAC",
                format = "FLAC",
                trackIndex = 1,
                isFavorite = true,
                lastPlayedAt = now,
                playCount = 2
            )
        )
        dao.recordPlay(
            PlayHistoryEntity(
                ratingKey = uniqueTrackKey,
                parentRatingKey = albumKey,
                title = "$label Unique Song",
                artist = "$label Artist",
                album = "$label Album",
                durationMs = 200_000L,
                streamUrl = uniqueStream,
                thumbUrl = uniqueThumb,
                artistThumbUrl = uniqueThumb,
                playedAt = now
            )
        )
        dao.addFavorite(
            FavoriteTrackEntity(
                ratingKey = uniqueTrackKey,
                title = "$label Unique Song",
                artist = "$label Artist",
                album = "$label Album",
                durationMs = 200_000L,
                streamUrl = uniqueStream,
                thumbUrl = uniqueThumb,
                artistThumbUrl = uniqueThumb
            )
        )
        dao.addPin(
            PinnedItemEntity(
                itemId = "album:$albumKey",
                itemType = "ALBUM",
                title = "$label Album",
                subtitle = "$label Artist",
                thumbUrl = uniqueThumb
            )
        )
        dao.upsertPlaylistWithTracks(
            CachedPlaylistEntity(
                id = playlistId,
                serverId = serverId,
                plexRatingKey = "${serverId}_pl",
                title = "$label Playlist",
                trackCount = 1,
                thumbUrl = uniqueThumb
            ),
            listOf(
                CachedPlaylistTrackEntity(
                    playlistId = playlistId,
                    position = 0,
                    serverId = serverId,
                    trackRatingKey = uniqueTrackKey,
                    title = "$label Unique Song",
                    artist = "$label Artist",
                    album = "$label Album",
                    durationMs = 200_000L,
                    streamUrl = uniqueStream,
                    thumbUrl = uniqueThumb
                )
            )
        )
        dao.enqueuePlaylistMutation(
            PendingPlaylistMutationEntity(
                serverId = serverId,
                playlistId = playlistId,
                operation = PendingPlaylistMutationEntity.OP_UPDATE_META,
                payloadJson = """{"title":"$label Renamed"}"""
            )
        )
    }
}
