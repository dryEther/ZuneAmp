package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.KeystoreSecretVault
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.remote.PlexApiClient
import com.example.data.sync.PlexLibrarySyncWorker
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
class LifecycleRefreshAndWholeLibrarySearchTest {

    private fun buildInMemoryDb(): AppDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @Test
    fun keystoreVault_flagsDecryptFailed_onCorruptOrUnavailableKeystoreCiphertext(): Unit {
        val result = KeystoreSecretVault.decrypt("${KeystoreSecretVault.PREFIX_KEYSTORE_V1}AAAAinvalidPayload==")
        assertEquals("", result.value)
        assertFalse(result.needsMigration)
        assertTrue(result.decryptFailed)
    }

    @Test
    fun plexServerStorage_preservesTokenWhenIncomingEntityHasBlankToken(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = PlexServerStorage(context)
        val serverId = "srv_preserve_token_1"
        storage.removeServer(serverId)

        val original = PlexServerEntity(
            id = serverId,
            name = "Home Plex",
            serverUrl = "http://192.168.1.50:32400",
            token = "super-secret-plex-token-xyz",
            selectedSectionIds = "1",
            availableSectionsJson = "1|Music",
            isActive = true,
            lastSyncedAt = 0L
        )
        storage.saveServer(original)

        // Simulate a transient partial update that accidentally carries a blank token
        storage.saveServer(
            original.copy(
                token = "",
                name = "",
                serverUrl = "",
                lastSyncedAt = 123456L
            )
        )

        val restored = storage.getAllServers().firstOrNull { it.id == serverId }
        assertNotNull(restored)
        assertEquals("super-secret-plex-token-xyz", restored!!.token)
        assertEquals("Home Plex", restored.name)
        assertEquals("http://192.168.1.50:32400", restored.serverUrl)
        assertEquals(123456L, restored.lastSyncedAt)

        storage.removeServer(serverId)
    }

    @Test
    fun syncWorker_doesNotStampLastSyncedAt_whenTrackScanIsPartial_andCompletesFullScanNextRun(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = buildInMemoryDb()
        val storage = PlexServerStorage(context)
        val serverId = "srv_partial_then_full_1"
        storage.removeServer(serverId)

        try {
            val dao = db.plexDao()
            val server = PlexServerEntity(
                id = serverId,
                name = "Big Library Plex",
                serverUrl = "http://192.168.1.77:32400",
                token = "tok-full-sync",
                selectedSectionIds = "1",
                availableSectionsJson = "1|Music",
                isActive = true,
                lastSyncedAt = 0L
            )
            dao.upsertServer(server)
            storage.saveServer(server)

            val allRemoteTracks = (1..25).map { idx ->
                Track(
                    id = "trk_$idx",
                    ratingKey = "trk_$idx",
                    title = "Song Number $idx",
                    artist = "Artist ${(idx % 5) + 1}",
                    album = "Album ${(idx % 4) + 1}",
                    durationMs = 200_000L,
                    thumbUrl = "http://192.168.1.77:32400/thumb/$idx",
                    streamUrl = "http://192.168.1.77:32400/stream/$idx",
                    parentRatingKey = "alb_${(idx % 4) + 1}"
                )
            }
            val allRemoteAlbums = (1..4).map { idx ->
                Album(
                    id = "alb_$idx",
                    ratingKey = "alb_$idx",
                    title = "Album $idx",
                    artist = "Artist $idx",
                    year = 2020 + idx,
                    thumbUrl = "http://192.168.1.77:32400/alb/$idx",
                    trackCount = 6
                )
            }
            val allRemoteArtists = (1..5).map { idx ->
                Artist(
                    id = "art_$idx",
                    ratingKey = "art_$idx",
                    name = "Artist $idx",
                    thumbUrl = "http://192.168.1.77:32400/art/$idx",
                    albumCount = 1,
                    trackCount = 5
                )
            }

            var simulatePartialDrop = true
            val fakeClient = object : PlexApiClient() {
                override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
                    return ConnectionResult(
                        success = true,
                        serverName = "Big Library Plex",
                        musicSections = listOf("1" to "Music"),
                        resolvedUrl = serverUrl
                    )
                }

                override suspend fun getArtists(
                    serverUrl: String,
                    token: String,
                    sectionId: String,
                    pageSize: Int
                ): List<Artist> = allRemoteArtists

                override suspend fun getAlbums(
                    serverUrl: String,
                    token: String,
                    sectionId: String,
                    artistRatingKey: String?,
                    pageSize: Int
                ): List<Album> = allRemoteAlbums

                override suspend fun getTracks(
                    serverUrl: String,
                    token: String,
                    sectionId: String,
                    albumRatingKey: String?,
                    artistRatingKey: String?,
                    pageSize: Int,
                    onBatchLoaded: (suspend (loadedTracks: List<Track>, totalCount: Int) -> Unit)?,
                    onBatchStep: (suspend (newBatch: List<Track>, loadedCount: Int, totalCount: Int) -> Unit)?
                ): List<Track> {
                    return if (simulatePartialDrop) {
                        val partial = allRemoteTracks.take(8)
                        lastTrackScanWasPartial = true
                        onBatchStep?.invoke(partial, partial.size, allRemoteTracks.size)
                        onBatchLoaded?.invoke(partial, allRemoteTracks.size)
                        partial
                    } else {
                        lastTrackScanWasPartial = false
                        onBatchStep?.invoke(allRemoteTracks, allRemoteTracks.size, allRemoteTracks.size)
                        onBatchLoaded?.invoke(allRemoteTracks, allRemoteTracks.size)
                        allRemoteTracks
                    }
                }
            }

            // 1. First sync drops partway through (only 8 of 25 tracks returned)
            val partialOutcome = PlexLibrarySyncWorker.performServerSync(
                dao = dao,
                serverStorage = storage,
                plexClient = fakeClient,
                serverIdInput = serverId,
                serverUrlInput = server.serverUrl,
                tokenInput = server.token,
                sectionsInput = "1",
                clearPreviousIndex = false,
                deltaOnly = false,
                enrichArtworkInline = false
            )

            assertTrue("Partial scan must be flagged as incomplete", partialOutcome.isPartialSync)
            assertFalse("Partial scan must not report full success", partialOutcome.success)
            assertEquals(8, dao.getTrackCountForServer(serverId))
            assertEquals(
                "lastSyncedAt must remain 0 so next launch/refresh finishes the full library",
                0L,
                dao.getServerById(serverId)?.lastSyncedAt ?: -1L
            )

            // 2. Second sync runs with deltaOnly = true (just like resume / pull-to-refresh).
            // Because lastSyncedAt == 0L, Phase 0 must NOT short-circuit; full scan must finish all 25 tracks!
            simulatePartialDrop = false
            val completedOutcome = PlexLibrarySyncWorker.performServerSync(
                dao = dao,
                serverStorage = storage,
                plexClient = fakeClient,
                serverIdInput = serverId,
                serverUrlInput = server.serverUrl,
                tokenInput = server.token,
                sectionsInput = "1",
                clearPreviousIndex = false,
                deltaOnly = true,
                enrichArtworkInline = false
            )

            assertTrue("Completed sync must succeed", completedOutcome.success)
            assertFalse("Completed sync must not be partial", completedOutcome.isPartialSync)
            assertEquals(25, dao.getTrackCountForServer(serverId))
            assertTrue(
                "lastSyncedAt should be stamped only after complete scan",
                (dao.getServerById(serverId)?.lastSyncedAt ?: 0L) > 0L
            )
        } finally {
            storage.removeServer(serverId)
            db.close()
        }
    }

    @Test
    fun daoWholeLibrarySearch_findsAlbumsAndArtistsAcrossFullIndexedCatalog(): Unit = runBlocking {
        val db = buildInMemoryDb()
        try {
            val dao = db.plexDao()
            val serverId = "srv_search_1"
            dao.upsertIndexedAlbums(
                listOf(
                    IndexedAlbumEntity(
                        serverId = serverId,
                        ratingKey = "alb_100",
                        sectionId = "1",
                        title = "Random Access Memories",
                        artist = "Daft Punk",
                        year = 2013,
                        thumbUrl = "",
                        trackCount = 13,
                        genre = "Electronic"
                    ),
                    IndexedAlbumEntity(
                        serverId = serverId,
                        ratingKey = "alb_101",
                        sectionId = "1",
                        title = "Discovery",
                        artist = "Daft Punk",
                        year = 2001,
                        thumbUrl = "",
                        trackCount = 14,
                        genre = "House"
                    )
                )
            )
            dao.upsertIndexedArtists(
                listOf(
                    IndexedArtistEntity(
                        serverId = serverId,
                        ratingKey = "art_100",
                        sectionId = "1",
                        name = "Daft Punk",
                        thumbUrl = "",
                        bio = "French electronic duo",
                        albumCount = 4,
                        trackCount = 52
                    ),
                    IndexedArtistEntity(
                        serverId = serverId,
                        ratingKey = "art_101",
                        sectionId = "1",
                        name = "Radiohead",
                        thumbUrl = "",
                        bio = "English rock band",
                        albumCount = 9,
                        trackCount = 100
                    )
                )
            )
            dao.upsertIndexedTracks(
                listOf(
                    IndexedTrackEntity(
                        serverId = serverId,
                        ratingKey = "trk_100",
                        sectionId = "1",
                        parentRatingKey = "alb_100",
                        title = "Instant Crush",
                        artist = "Daft Punk",
                        album = "Random Access Memories",
                        durationMs = 337_000L,
                        streamUrl = "",
                        thumbUrl = "",
                        artistThumbUrl = "",
                        year = 2013,
                        genre = "Electronic",
                        bitrate = "320 kbps",
                        format = "FLAC",
                        trackIndex = 5
                    )
                )
            )

            val albumHits = dao.searchAlbumsForServer(serverId, "memories", 50)
            assertEquals(listOf("alb_100"), albumHits.map { it.ratingKey })

            val artistHits = dao.searchArtistsForServer(serverId, "radio", 50)
            assertEquals(listOf("art_101"), artistHits.map { it.ratingKey })

            val allAlbumHits = dao.searchAllSourcesAlbums("daft", 50)
            assertEquals(2, allAlbumHits.size)

            val allArtistHits = dao.searchAllSourcesArtists("daft", 50)
            assertEquals(listOf("art_100"), allArtistHits.map { it.ratingKey })
        } finally {
            db.close()
        }
    }

    @Test
    fun viewModelColdStart_synchronouslySeedsSavedPlexServerBeforeFirstFrame(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storage = PlexServerStorage(app)
        val serverId = "srv_cold_start_seed_1"
        storage.removeServer(serverId)

        try {
            storage.saveServer(
                PlexServerEntity(
                    id = serverId,
                    name = "Studio Plex",
                    serverUrl = "http://192.168.1.99:32400",
                    token = "tok-cold-start-999",
                    selectedSectionIds = "1",
                    availableSectionsJson = "1|Music",
                    isActive = true
                )
            )

            val vm = ZuneViewModel(app)
            // Must be connected synchronously from saved credentials without flashing "Connect to Plex"
            assertTrue(
                "Cold-start ViewModel must immediately restore connected serverConfig from PlexServerStorage",
                vm.serverConfig.value.isConnected
            )
            assertEquals("Studio Plex", vm.serverConfig.value.serverName)
            assertEquals("http://192.168.1.99:32400", vm.serverConfig.value.serverUrl)

            // Album and Artist search queries should stay independent from Songs search query
            vm.setSearchQuery("song query")
            vm.setAlbumSearchQuery("album query")
            vm.setArtistSearchQuery("artist query")
            delay(50)
            assertEquals("song query", vm.searchQuery.value)
            assertEquals("album query", vm.albumSearchQuery.value)
            assertEquals("artist query", vm.artistSearchQuery.value)
        } finally {
            storage.removeServer(serverId)
        }
    }
}
