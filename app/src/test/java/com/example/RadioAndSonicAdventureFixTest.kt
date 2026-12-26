package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.IndexedTrackEntity
import com.example.data.player.RadioStationEngine
import com.example.data.remote.PlexApiClient
import com.example.model.LibrarySourceConstants
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.model.Track
import com.example.viewmodel.PlexLibraryTrackPickerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RadioAndSonicAdventureFixTest {

    private fun buildInMemoryDb(): AppDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    private fun makeTrack(
        key: String,
        title: String,
        artist: String,
        album: String = "Album $artist",
        genre: String = "Synthwave",
        year: Int = 2020,
        durationMs: Long = 225_000L,
        viewCount: Int = 2,
        skipCount: Int = 0,
        userRating: Float = 8f,
        isFavorite: Boolean = false,
        streamUrl: String = "https://example.local/stream/$key"
    ) = Track(
        id = key,
        ratingKey = key,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        streamUrl = streamUrl,
        thumbUrl = "https://example.local/thumb/$key",
        year = year,
        genre = genre,
        viewCount = viewCount,
        skipCount = skipCount,
        userRating = userRating,
        isFavorite = isFavorite
    )

    private fun makeIndexedTrack(
        serverId: String,
        key: String,
        title: String,
        artist: String,
        album: String
    ) = IndexedTrackEntity(
        serverId = serverId,
        ratingKey = key,
        sectionId = "1",
        parentRatingKey = "alb_$key",
        title = title,
        artist = artist,
        album = album,
        durationMs = 210_000L,
        streamUrl = "https://example.local/stream/$key",
        thumbUrl = "https://example.local/thumb/$key",
        artistThumbUrl = "",
        year = 2023,
        genre = "Electronic",
        bitrate = "320 kbps",
        format = "FLAC",
        trackIndex = 1
    )

    @Test
    fun radioStations_filterJunkSkippedAndDuplicateTracks(): Unit {
        val goodTracks = (1..24).map { idx ->
            makeTrack(
                key = "good_$idx",
                title = "Midnight Horizon $idx",
                artist = "Artist $idx",
                album = "Record $idx",
                genre = "Electronic",
                year = 2018 + (idx % 6),
                viewCount = if (idx <= 8) 6 else 1,
                isFavorite = idx <= 4
            )
        }
        val duplicateRemaster = makeTrack(
            key = "good_1_remaster",
            title = "Midnight Horizon 1 (2024 Remaster)",
            artist = "Artist 1",
            album = "Greatest Hits",
            genre = "Electronic",
            viewCount = 1,
            userRating = 0f,
            isFavorite = false
        )
        val junkTracks = listOf(
            makeTrack(key = "album_seed:99", title = "Unplayable Seed", artist = "Seed", streamUrl = ""),
            makeTrack(key = "skit_1", title = "Phone Message", artist = "Skit Artist", durationMs = 22_000L),
            makeTrack(key = "intro_1", title = "Intro", artist = "Intro Artist", durationMs = 120_000L),
            makeTrack(key = "podcast_1", title = "Episode 42", artist = "Podcaster", genre = "Podcast", durationMs = 600_000L),
            makeTrack(key = "low_rated_1", title = "Hated Song", artist = "Bad Artist", userRating = 2f),
            makeTrack(key = "skipped_1", title = "Always Skipped", artist = "Skip Artist", viewCount = 1, skipCount = 5)
        )

        val stations = RadioStationEngine.buildRadioStations(
            allTracks = goodTracks + duplicateRemaster + junkTracks,
            recentAdded = goodTracks.takeLast(8),
            recentPlayed = goodTracks.take(6),
            favoriteTracks = goodTracks.take(4),
            seed = 42L
        )

        assertTrue("Expected curated radio stations", stations.isNotEmpty())
        val bannedKeys = setOf("album_seed:99", "skit_1", "intro_1", "podcast_1", "low_rated_1", "skipped_1")
        for (station in stations) {
            assertTrue("Station ${station.title} should have tracks", station.tracks.isNotEmpty())
            for (track in station.tracks) {
                assertFalse(
                    "Station ${station.title} leaked junk/skipped track ${track.ratingKey}",
                    track.ratingKey in bannedKeys
                )
            }
            val duplicateTitleCopies = station.tracks.count {
                it.artist == "Artist 1" && it.title.startsWith("Midnight Horizon 1")
            }
            assertTrue(
                "Station ${station.title} should deduplicate remaster editions",
                duplicateTitleCopies <= 1
            )
        }
    }

    @Test
    fun radioStations_sampleEntireAlphabetCatalogWithoutATruncationAndSpaceArtists(): Unit {
        val letters = ('A'..'Z').toList()
        // 1,300 alphabetically sorted tracks (50 per letter A..Z)
        val largeCatalog = ArrayList<Track>(1300)
        var counter = 0
        for (ch in letters) {
            for (n in 1..50) {
                counter++
                largeCatalog.add(
                    makeTrack(
                        key = "trk_${ch}_$n",
                        title = "${ch} Song $n",
                        artist = "Band ${ch}_${n % 10}",
                        album = "Album ${ch}_${n % 10}",
                        genre = "Indie Rock",
                        year = 2015 + (n % 10),
                        viewCount = if (n % 5 == 0) 4 else 1
                    )
                )
            }
        }

        val stations = RadioStationEngine.buildRadioStations(
            allTracks = largeCatalog,
            seed = 99L
        )
        val libraryRadio = stations.first { it.id == "plex-sonic-1" }
        val deepCuts = stations.first { it.id == "plex-deep-cuts" }

        val libraryFirstLetters = libraryRadio.tracks.map { it.title.first() }.toSet()
        val deepCutsFirstLetters = deepCuts.tracks.map { it.title.first() }.toSet()

        assertTrue(
            "Library Radio should span beyond A-only slice, got $libraryFirstLetters",
            libraryFirstLetters.any { it >= 'M' }
        )
        assertTrue(
            "Deep Cuts Radio should span beyond A-only slice, got $deepCutsFirstLetters",
            deepCutsFirstLetters.any { it >= 'M' }
        )

        // Verify no consecutive identical artists in Library Radio
        for (i in 1 until libraryRadio.tracks.size) {
            assertFalse(
                "Adjacent tracks in Library Radio should not share the same artist",
                libraryRadio.tracks[i].artist == libraryRadio.tracks[i - 1].artist
            )
        }
    }

    @Test
    fun artistRadio_blendsSeedArtistSonicNeighborsAndGenrePeers(): Unit {
        val seedArtistTracks = (1..5).map { i ->
            makeTrack("daft_$i", "Daft Track $i", "Daft Punk", "Discovery", genre = "French House", year = 2001)
        }
        val sonicNeighbors = (1..4).map { i ->
            makeTrack("justice_$i", "Justice Track $i", "Justice", "Cross", genre = "French House", year = 2007)
        }
        val catalogPeers = (1..8).map { i ->
            makeTrack("peer_$i", "Air Track $i", "Peer Artist $i", "Peer Album $i", genre = "French House", year = 2002)
        }
        val unrelated = (1..8).map { i ->
            makeTrack("metal_$i", "Doom $i", "Metal Band $i", "Metal Album $i", genre = "Death Metal", year = 1984)
        }

        val queue = RadioStationEngine.buildArtistRadioQueue(
            artistName = "Daft Punk",
            artistTracks = seedArtistTracks,
            sonicNeighbors = sonicNeighbors,
            fullCatalog = seedArtistTracks + catalogPeers + unrelated,
            targetSize = 18,
            seed = 7L
        )

        assertTrue("Artist radio should produce a substantial queue", queue.size >= 10)
        assertTrue("Artist radio should open with the seed artist", queue.first().artist == "Daft Punk")
        assertTrue("Artist radio should include sonic neighbors", queue.any { it.artist == "Justice" })
        assertTrue("Artist radio should include genre/era peers", queue.any { it.artist.startsWith("Peer Artist") })
        assertFalse("Artist radio should not pull unrelated Death Metal tracks", queue.any { it.genre == "Death Metal" })
    }

    @Test
    fun sonicAdventurePicker_emitsLocalAndAllSourceMatchesImmediatelyWhenServerHangs(): Unit = runBlocking {
        val db = buildInMemoryDb()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dao = db.plexDao()
            val localSourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID
            val jfSourceId = "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}home"

            dao.upsertIndexedTracks(
                listOf(
                    makeIndexedTrack("plex_srv_1", "plex_1", "Starlight", "Muse", "Black Holes"),
                    makeIndexedTrack(localSourceId, "local_1", "Starboy", "The Weeknd", "Starboy"),
                    makeIndexedTrack(jfSourceId, "jf_1", "Stardust Chords", "Greta Van Fleet", "Battle")
                )
            )

            // Fake PlexApiClient whose server search stalls for 10 seconds
            val hangingClient = object : PlexApiClient() {
                override suspend fun fetchTracksPage(
                    serverUrl: String,
                    token: String,
                    sectionId: String,
                    start: Int,
                    pageSize: Int
                ): PlexPagedTracksResult {
                    delay(10_000L)
                    return PlexPagedTracksResult(emptyList(), 0, false)
                }

                override suspend fun searchTracksOnServer(
                    serverUrl: String,
                    token: String,
                    sectionId: String,
                    query: String,
                    start: Int,
                    pageSize: Int
                ): PlexPagedTracksResult {
                    delay(10_000L)
                    return PlexPagedTracksResult(emptyList(), 0, false)
                }
            }

            val controller = PlexLibraryTrackPickerController(
                scope = scope,
                plexClient = hangingClient,
                dao = dao,
                serverConfigProvider = {
                    PlexServerConfig(
                        serverUrl = "http://192.168.1.99:32400",
                        token = "tok_test",
                        selectedSectionIds = setOf("1")
                    )
                },
                activeAccountProvider = {
                    PlexAccount(
                        id = "plex_srv_1",
                        name = "Home Plex",
                        serverUrl = "http://192.168.1.99:32400",
                        token = "tok_test",
                        selectedSectionIds = setOf("1")
                    )
                },
                isOfflineProvider = { false },
                inMemoryFallbackProvider = { emptyList() }
            )

            // 1. Opening picker emits local tracks immediately without waiting for the 10s server hang
            controller.open()
            var elapsedMs = 0L
            while (controller.state.value.isLoading && elapsedMs < 1_000L) {
                delay(25L)
                elapsedMs += 25L
            }
            assertFalse(
                "Sonic Adventure picker should NOT remain stuck in isLoading while server hangs",
                controller.state.value.isLoading
            )
            assertTrue(
                "Sonic Adventure picker should display indexed tracks immediately",
                controller.state.value.tracks.isNotEmpty()
            )

            // 2. Searching "Star" finds Plex + Local Device + Jellyfin tracks immediately despite hanging Plex server
            controller.onSearchQueryChanged("Star")
            elapsedMs = 0L
            while ((controller.state.value.isLoading || controller.state.value.tracks.size < 3) && elapsedMs < 1_200L) {
                delay(25L)
                elapsedMs += 25L
            }
            val matchedKeys = controller.state.value.tracks.map { it.ratingKey }.toSet()
            assertFalse("Search should not stay stuck loading", controller.state.value.isLoading)
            assertTrue("Should find Plex match", "plex_1" in matchedKeys)
            assertTrue("Should find Local Device match", "local_1" in matchedKeys)
            assertTrue("Should find Jellyfin match", "jf_1" in matchedKeys)
        } finally {
            scope.cancel()
            db.close()
        }
    }
}
