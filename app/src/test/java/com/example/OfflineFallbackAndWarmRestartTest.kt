package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.OfflineCacheBackupManager
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.local.SmartLibraryWarmStartCache
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import com.example.viewmodel.ZuneViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineFallbackAndWarmRestartTest {

    private fun buildInMemoryDb(): AppDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @Test
    fun smartWarmStartCache_roundTripsCatalogAndStripsTokensFromUrls(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = SmartLibraryWarmStartCache(context)
        cache.clearSnapshot()

        try {
            val server = SmartLibraryWarmStartCache.ServerMetaSnapshot(
                serverId = "srv_warm_1",
                serverName = "Living Room Plex",
                serverUrl = "http://192.168.1.40:32400",
                selectedSectionIds = "1",
                availableSectionsJson = "[{\"id\":\"1\",\"title\":\"Music\"}]",
                lastSyncedAt = 1_700_000_000_000L,
                backgroundSyncEnabled = true,
                hasMusicLibraries = true
            )
            val tracks = listOf(
                Track(
                    id = "trk_1",
                    ratingKey = "trk_1",
                    parentRatingKey = "alb_1",
                    title = "Midnight City",
                    artist = "M83",
                    album = "Hurry Up, We're Dreaming",
                    durationMs = 243_000L,
                    streamUrl = "http://192.168.1.40:32400/library/parts/1/file.flac?X-Plex-Token=SECRET123",
                    thumbUrl = "http://192.168.1.40:32400/library/metadata/1/thumb?X-Plex-Token=SECRET123",
                    year = 2011,
                    genre = "Synthpop",
                    isFavorite = true
                )
            )
            val albums = listOf(
                Album(
                    id = "alb_1",
                    ratingKey = "alb_1",
                    title = "Hurry Up, We're Dreaming",
                    artist = "M83",
                    year = 2011,
                    thumbUrl = "http://192.168.1.40:32400/library/metadata/10/thumb?X-Plex-Token=SECRET123",
                    trackCount = 22,
                    isPinned = true
                )
            )
            val artists = listOf(
                Artist(
                    id = "art_1",
                    ratingKey = "art_1",
                    name = "M83",
                    thumbUrl = "http://192.168.1.40:32400/library/metadata/20/thumb?X-Plex-Token=SECRET123",
                    albumCount = 8,
                    trackCount = 96
                )
            )

            val saved = cache.saveSnapshot(
                server = server,
                totalIndexedTracks = 4_250,
                totalIndexedAlbums = 380,
                totalIndexedArtists = 140,
                tracks = tracks,
                albums = albums,
                artists = artists,
                recentlyAddedAlbums = albums,
                recentlyAddedTracks = tracks,
                recentlyPlayedTracks = tracks
            )
            assertTrue("Warm-start snapshot should save cleanly", saved)

            val loaded = cache.readSnapshotFast()
            assertNotNull("Warm-start snapshot should read back", loaded)
            assertEquals("srv_warm_1", loaded!!.server?.serverId)
            assertEquals("Living Room Plex", loaded.server?.serverName)
            assertEquals(4_250, loaded.totalIndexedTracks)
            assertEquals(1, loaded.tracks.size)
            assertEquals(1, loaded.albums.size)
            assertEquals(1, loaded.artists.size)
            assertTrue(loaded.tracks.first().isFavorite)
            assertTrue(loaded.albums.first().isPinned)
            assertFalse(
                "Persisted streamUrl must never contain raw X-Plex-Token",
                loaded.tracks.first().streamUrl.contains("SECRET123")
            )
            assertFalse(
                "Persisted thumbUrl must never contain raw X-Plex-Token",
                loaded.albums.first().thumbUrl.contains("SECRET123")
            )
        } finally {
            cache.clearSnapshot()
        }
    }

    @Test
    fun offlineBackupManager_streamsFullLargeCatalogWithout2500Cap_andRestoresOfflineServerProfile(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db1 = buildInMemoryDb()
        val db2 = buildInMemoryDb()
        val backupManager = OfflineCacheBackupManager(context)
        backupManager.clearSnapshot()

        try {
            val dao1 = db1.plexDao()
            val serverId = "srv_large_offline_1"
            dao1.upsertServer(
                PlexServerEntity(
                    id = serverId,
                    name = "Archive Plex",
                    serverUrl = "http://192.168.1.88:32400",
                    token = "tok-will-be-stripped-in-json",
                    selectedSectionIds = "1",
                    availableSectionsJson = "[{\"id\":\"1\",\"title\":\"Music\"}]",
                    isActive = true,
                    lastSyncedAt = 1_700_000_000_000L
                )
            )
            val totalTracks = 2_800
            val trackEntities = (1..totalTracks).map { idx ->
                IndexedTrackEntity(
                    serverId = serverId,
                    ratingKey = "trk_$idx",
                    sectionId = "1",
                    parentRatingKey = "alb_${(idx % 50) + 1}",
                    title = "Track $idx",
                    artist = "Artist ${(idx % 30) + 1}",
                    album = "Album ${(idx % 50) + 1}",
                    durationMs = 195_000L,
                    streamUrl = "http://192.168.1.88:32400/stream/$idx",
                    thumbUrl = "http://192.168.1.88:32400/thumb/$idx",
                    artistThumbUrl = "",
                    year = 2022,
                    genre = "Ambient",
                    bitrate = "320 kbps",
                    format = "FLAC",
                    trackIndex = (idx % 12) + 1
                )
            }
            val albumEntities = (1..50).map { idx ->
                IndexedAlbumEntity(
                    serverId = serverId,
                    ratingKey = "alb_$idx",
                    sectionId = "1",
                    title = "Album $idx",
                    artist = "Artist ${(idx % 30) + 1}",
                    year = 2022,
                    thumbUrl = "http://192.168.1.88:32400/alb/$idx",
                    trackCount = 56,
                    genre = "Ambient"
                )
            }
            val artistEntities = (1..30).map { idx ->
                IndexedArtistEntity(
                    serverId = serverId,
                    ratingKey = "art_$idx",
                    sectionId = "1",
                    name = "Artist $idx",
                    thumbUrl = "http://192.168.1.88:32400/art/$idx",
                    bio = "",
                    albumCount = 2,
                    trackCount = 93
                )
            }
            dao1.upsertIndexedTracks(trackEntities)
            dao1.upsertIndexedAlbums(albumEntities)
            dao1.upsertIndexedArtists(artistEntities)

            backupManager.saveSnapshot(dao1)

            // Restore into a completely fresh empty Room database (simulating DB rebuild / post-suspension recovery)
            val dao2 = db2.plexDao()
            assertEquals(0, dao2.getTotalIndexedTracksCount())
            val restored = backupManager.restoreIfNeeded(dao2, activeServerId = null)

            assertTrue("Backup manager must restore data into empty Room DB", restored)
            assertEquals("All 2,800 tracks must be backed up and restored without 2,500 truncation", totalTracks, dao2.getTotalIndexedTracksCount())
            assertEquals(50, dao2.getTotalIndexedAlbumsCount())
            assertEquals(30, dao2.getTotalIndexedArtistsCount())
            val restoredServers = dao2.getAllServers()
            assertEquals("Offline server profile must be preserved even when token isn't in JSON", 1, restoredServers.size)
            assertEquals("Archive Plex", restoredServers.first().name)
        } finally {
            backupManager.clearSnapshot()
            db1.close()
            db2.close()
        }
    }

    @Test
    fun viewModelColdRestartAfterSuspension_immediatelyRestoresFullCachedStateOnFrame1WithoutReconnectPrompt(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val warmCache = SmartLibraryWarmStartCache(app)
        val serverStorage = PlexServerStorage(app)
        val serverId = "srv_suspended_restart_1"
        warmCache.clearSnapshot()
        serverStorage.removeServer(serverId)

        try {
            val cachedTracks = (1..12).map { idx ->
                Track(
                    id = "warm_trk_$idx",
                    ratingKey = "warm_trk_$idx",
                    parentRatingKey = "warm_alb_${(idx % 3) + 1}",
                    title = "Cached Song $idx",
                    artist = "Cached Artist ${(idx % 3) + 1}",
                    album = "Cached Album ${(idx % 3) + 1}",
                    durationMs = 210_000L,
                    streamUrl = "http://192.168.1.60:32400/stream/$idx",
                    thumbUrl = "http://192.168.1.60:32400/thumb/$idx",
                    year = 2024
                )
            }
            val cachedAlbums = (1..3).map { idx ->
                Album(
                    id = "warm_alb_$idx",
                    ratingKey = "warm_alb_$idx",
                    title = "Cached Album $idx",
                    artist = "Cached Artist $idx",
                    year = 2024,
                    thumbUrl = "http://192.168.1.60:32400/alb/$idx",
                    trackCount = 4
                )
            }
            val cachedArtists = (1..3).map { idx ->
                Artist(
                    id = "warm_art_$idx",
                    ratingKey = "warm_art_$idx",
                    name = "Cached Artist $idx",
                    thumbUrl = "http://192.168.1.60:32400/art/$idx",
                    albumCount = 1,
                    trackCount = 4
                )
            }

            // Simulate state checkpointed right before OS suspension (even with no live token decrypted yet)
            warmCache.saveSnapshot(
                server = SmartLibraryWarmStartCache.ServerMetaSnapshot(
                    serverId = serverId,
                    serverName = "Home Studio Plex",
                    serverUrl = "http://192.168.1.60:32400",
                    selectedSectionIds = "1",
                    availableSectionsJson = "[{\"id\":\"1\",\"title\":\"Music\"}]",
                    lastSyncedAt = 1_700_000_000_000L,
                    backgroundSyncEnabled = true,
                    hasMusicLibraries = true
                ),
                totalIndexedTracks = 1_450,
                totalIndexedAlbums = 120,
                totalIndexedArtists = 48,
                tracks = cachedTracks,
                albums = cachedAlbums,
                artists = cachedArtists,
                recentlyAddedAlbums = cachedAlbums,
                recentlyAddedTracks = cachedTracks.take(5),
                recentlyPlayedTracks = cachedTracks.take(4)
            )

            // Cold-start a brand-new ViewModel after OS killed the process
            val vm = ZuneViewModel(app)

            // Frame-1 assertions (zero delay!) — full cached UI state must already be populated
            assertTrue(
                "Saved session must be recognized on Frame 1 so Home never prompts to reconnect",
                vm.serverConfig.value.hasSavedSession
            )
            assertEquals("Home Studio Plex", vm.serverConfig.value.serverName)
            assertEquals(12, vm.tracks.value.size)
            assertEquals(3, vm.albums.value.size)
            assertEquals(3, vm.artists.value.size)
            assertEquals(3, vm.recentlyAddedAlbums.value.size)
            assertEquals(4, vm.recentlyPlayedTracks.value.size)
            assertEquals(1_450, vm.indexedCount.value)

            // Allow async bootstrap to settle and verify cached catalog is STILL preserved (never wiped to empty!)
            delay(350)
            assertTrue(
                "Async bootstrap must never wipe warm-started tracks when Room is empty/offline",
                vm.tracks.value.isNotEmpty()
            )
            assertTrue(
                "Async bootstrap must never wipe warm-started albums when Room is empty/offline",
                vm.albums.value.isNotEmpty()
            )
            assertTrue(
                "Async bootstrap must never wipe warm-started artists when Room is empty/offline",
                vm.artists.value.isNotEmpty()
            )
            assertTrue(
                "Async bootstrap must never wipe warm-started recently added albums when Room is empty/offline",
                vm.recentlyAddedAlbums.value.isNotEmpty()
            )
            assertTrue(
                "Async bootstrap must never wipe warm-started recently played tracks when Room is empty/offline",
                vm.recentlyPlayedTracks.value.isNotEmpty()
            )
            assertEquals(1_450, vm.indexedCount.value)
            assertTrue(vm.serverConfig.value.hasSavedSession)
        } finally {
            warmCache.clearSnapshot()
            serverStorage.removeServer(serverId)
        }
    }
}
