package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.remote.PlexApiClient
import com.example.data.sync.PlexLibrarySyncWorker
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlexMusicLibraryDetectionAndSyncTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var serverStorage: PlexServerStorage

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        serverStorage = PlexServerStorage(context)
        serverStorage.clearAll()
    }

    @After
    fun tearDown() {
        db.close()
        serverStorage.clearAll()
    }

    @Test
    fun parseSectionsJson_rejectsFilmsAndSeriesTv_whenNoMusicLibraryExists() {
        val client = PlexApiClient()
        val json = """
            {
              "MediaContainer": {
                "title1": "Plex Library",
                "Directory": [
                  {"key": "1", "type": "movie", "title": "Films", "scanner": "Plex Movie", "agent": "tv.plex.agents.movie"},
                  {"key": "2", "type": "show", "title": "Series TV", "scanner": "Plex TV Series", "agent": "tv.plex.agents.series"},
                  {"key": "4", "type": "movie", "title": "Music Documentaries", "scanner": "Plex Movie", "agent": "tv.plex.agents.movie"}
                ]
              }
            }
        """.trimIndent()

        val result = client.parseSectionsJson(json, "http://192.168.1.50:32400")

        assertTrue(result.success)
        assertFalse(result.hasMusicLibraries)
        assertTrue("Movie/TV sections must never appear as music sections", result.musicSections.isEmpty())
        assertEquals(
            listOf("1" to "Films", "2" to "Series TV", "4" to "Music Documentaries"),
            result.nonMusicSections
        )
    }

    @Test
    fun parseSectionsJsonAndXml_detectsLocalizedMusicLibraryOnly() {
        val client = PlexApiClient()
        val json = """
            {
              "MediaContainer": {
                "friendlyName": "Maison NAS",
                "Directory": [
                  {"key": "1", "type": "movie", "title": "Films", "scanner": "Plex Movie"},
                  {"key": "2", "type": "show", "title": "Series TV", "scanner": "Plex TV Series"},
                  {"key": "3", "type": "artist", "title": "Musique", "scanner": "Plex Music", "agent": "tv.plex.agents.music"}
                ]
              }
            }
        """.trimIndent()

        val jsonResult = client.parseSectionsJson(json, "http://192.168.1.50:32400")
        assertTrue(jsonResult.success)
        assertTrue(jsonResult.hasMusicLibraries)
        assertEquals(listOf("3" to "Musique"), jsonResult.musicSections)
        assertEquals(listOf("1" to "Films", "2" to "Series TV"), jsonResult.nonMusicSections)

        val xml = """
            <MediaContainer friendlyName="Maison NAS">
              <Directory key="1" type="movie" title="Films" scanner="Plex Movie" />
              <Directory key="2" type="show" title="Series TV" scanner="Plex TV Series" />
              <Directory key="3" type="artist" title="Musique" scanner="Plex Music" />
            </MediaContainer>
        """.trimIndent()
        val xmlResult = client.parseSectionsXml(xml, "http://192.168.1.50:32400")
        assertTrue(xmlResult.success)
        assertTrue(xmlResult.hasMusicLibraries)
        assertEquals(listOf("3" to "Musique"), xmlResult.musicSections)
        assertEquals(listOf("1" to "Films", "2" to "Series TV"), xmlResult.nonMusicSections)
    }

    @Test
    fun performServerSync_stopsCleanlyAndHealsStaleMovieSections_whenServerHasNoMusicLibrary() = runBlocking {
        val serverId = "srv_movies_only"
        val staleEntity = PlexServerEntity(
            id = serverId,
            name = "Home Server",
            serverUrl = "http://192.168.1.50:32400",
            token = "tok123",
            selectedSectionIds = "1",
            availableSectionsJson = """[{"id":"1","title":"Films"},{"id":"2","title":"Series TV"}]""",
            isActive = true,
            lastSyncedAt = 0L
        )
        db.plexDao().upsertServer(staleEntity)
        serverStorage.saveServer(staleEntity)

        var artistFetchCalls = 0
        var albumFetchCalls = 0
        var trackFetchCalls = 0

        val fakeClient = object : PlexApiClient() {
            override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
                return ConnectionResult(
                    success = true,
                    serverName = "Plex Library",
                    musicSections = emptyList(),
                    nonMusicSections = listOf("1" to "Films", "2" to "Series TV"),
                    resolvedUrl = serverUrl
                )
            }

            override suspend fun getArtists(serverUrl: String, token: String, sectionId: String, pageSize: Int): List<Artist> {
                artistFetchCalls++
                return emptyList()
            }

            override suspend fun getAlbums(
                serverUrl: String,
                token: String,
                sectionId: String,
                artistRatingKey: String?,
                pageSize: Int
            ): List<Album> {
                albumFetchCalls++
                return emptyList()
            }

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
                trackFetchCalls++
                return emptyList()
            }
        }

        val outcome = PlexLibrarySyncWorker.performServerSync(
            dao = db.plexDao(),
            serverStorage = serverStorage,
            plexClient = fakeClient,
            serverIdInput = serverId,
            serverUrlInput = staleEntity.serverUrl,
            tokenInput = staleEntity.token,
            sectionsInput = staleEntity.selectedSectionIds
        )

        assertTrue(outcome.success)
        assertFalse(outcome.hasMusicLibraries)
        assertEquals(0, outcome.indexedCount)
        assertTrue(
            "Expected clear no-music-library status, got: ${outcome.statusMessage}",
            outcome.statusMessage.contains("No Music library found", ignoreCase = true)
        )
        assertTrue(outcome.statusMessage.contains("Films"))
        assertTrue(outcome.statusMessage.contains("Series TV"))
        assertEquals("Should never scan movie sections for artists", 0, artistFetchCalls)
        assertEquals("Should never scan movie sections for albums", 0, albumFetchCalls)
        assertEquals("Should never scan movie sections for tracks", 0, trackFetchCalls)

        val healedRoom = db.plexDao().getServerById(serverId)!!
        assertEquals("[]", healedRoom.availableSectionsJson)
        assertEquals("", healedRoom.selectedSectionIds)
        assertTrue(healedRoom.lastSyncedAt > 0L)
        assertFalse(healedRoom.toConfig().hasMusicLibraries)
        assertEquals("No Music Library", healedRoom.toConfig().selectedSectionNames)

        val healedStorage = serverStorage.getActiveServer()!!
        assertEquals("[]", healedStorage.availableSectionsJson)
        assertEquals("", healedStorage.selectedSectionIds)
    }

    @Test
    fun performServerSync_reportsEmptyMusicLibraryCleanly_whenMusicSectionHasZeroSongs() = runBlocking {
        val serverId = "srv_empty_music"
        val entity = PlexServerEntity(
            id = serverId,
            name = "Studio Plex",
            serverUrl = "http://192.168.1.60:32400",
            token = "tok456",
            selectedSectionIds = "3",
            availableSectionsJson = """[{"id":"3","title":"Musique"}]""",
            isActive = true,
            lastSyncedAt = 0L
        )
        db.plexDao().upsertServer(entity)
        serverStorage.saveServer(entity)

        val fakeClient = object : PlexApiClient() {
            override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
                return ConnectionResult(
                    success = true,
                    serverName = "Studio Plex",
                    musicSections = listOf("3" to "Musique"),
                    nonMusicSections = listOf("1" to "Films"),
                    resolvedUrl = serverUrl
                )
            }

            override suspend fun getRecentlyAddedTracks(serverUrl: String, token: String, sectionId: String, limit: Int): List<Track> = emptyList()
            override suspend fun getRecentlyPlayedTracks(serverUrl: String, token: String, sectionId: String, limit: Int): List<Track> = emptyList()
            override suspend fun getArtists(serverUrl: String, token: String, sectionId: String, pageSize: Int): List<Artist> = emptyList()
            override suspend fun getAlbums(serverUrl: String, token: String, sectionId: String, artistRatingKey: String?, pageSize: Int): List<Album> = emptyList()
            override suspend fun getTracks(
                serverUrl: String,
                token: String,
                sectionId: String,
                albumRatingKey: String?,
                artistRatingKey: String?,
                pageSize: Int,
                onBatchLoaded: (suspend (List<Track>, Int) -> Unit)?,
                onBatchStep: (suspend (List<Track>, Int, Int) -> Unit)?
            ): List<Track> = emptyList()
        }

        val outcome = PlexLibrarySyncWorker.performServerSync(
            dao = db.plexDao(),
            serverStorage = serverStorage,
            plexClient = fakeClient,
            serverIdInput = serverId,
            serverUrlInput = entity.serverUrl,
            tokenInput = entity.token,
            sectionsInput = entity.selectedSectionIds
        )

        assertTrue(outcome.success)
        assertTrue(outcome.hasMusicLibraries)
        assertEquals(0, outcome.indexedCount)
        assertTrue(
            "Expected empty music library message, got: ${outcome.statusMessage}",
            outcome.statusMessage.contains("No music found", ignoreCase = true)
        )
        val refreshed = db.plexDao().getServerById(serverId)!!
        assertTrue(refreshed.lastSyncedAt > 0L)
        assertTrue(refreshed.toConfig().hasMusicLibraries)
    }

    @Test
    fun performServerSync_loadsMusicSectionAndIgnoresFilms_whenMusicExists() = runBlocking {
        val serverId = "srv_with_music"
        val entity = PlexServerEntity(
            id = serverId,
            name = "Maison NAS",
            serverUrl = "http://192.168.1.70:32400",
            token = "tok789",
            selectedSectionIds = "1", // Stale selection pointing to Films
            availableSectionsJson = """[{"id":"1","title":"Films"}]""",
            isActive = true,
            lastSyncedAt = 0L
        )
        db.plexDao().upsertServer(entity)
        serverStorage.saveServer(entity)

        val scannedSections = mutableListOf<String>()
        val sampleTrack = Track(
            id = "t1",
            ratingKey = "t1",
            parentRatingKey = "a1",
            title = "Around the World",
            artist = "Daft Punk",
            album = "Homework",
            durationMs = 429000L,
            streamUrl = "http://192.168.1.70:32400/library/parts/1/file.flac?X-Plex-Token=tok789"
        )

        val fakeClient = object : PlexApiClient() {
            override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
                return ConnectionResult(
                    success = true,
                    serverName = "Maison NAS",
                    musicSections = listOf("3" to "Musique"),
                    nonMusicSections = listOf("1" to "Films", "2" to "Series TV"),
                    resolvedUrl = serverUrl
                )
            }

            override suspend fun getRecentlyAddedTracks(serverUrl: String, token: String, sectionId: String, limit: Int): List<Track> = emptyList()
            override suspend fun getRecentlyPlayedTracks(serverUrl: String, token: String, sectionId: String, limit: Int): List<Track> = emptyList()

            override suspend fun getArtists(serverUrl: String, token: String, sectionId: String, pageSize: Int): List<Artist> {
                scannedSections.add(sectionId)
                return listOf(Artist(id = "art1", ratingKey = "art1", name = "Daft Punk"))
            }

            override suspend fun getAlbums(serverUrl: String, token: String, sectionId: String, artistRatingKey: String?, pageSize: Int): List<Album> {
                return listOf(Album(id = "a1", ratingKey = "a1", title = "Homework", artist = "Daft Punk", year = 1997))
            }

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
                onBatchStep?.invoke(listOf(sampleTrack), 1, 1)
                return listOf(sampleTrack)
            }
        }

        val outcome = PlexLibrarySyncWorker.performServerSync(
            dao = db.plexDao(),
            serverStorage = serverStorage,
            plexClient = fakeClient,
            serverIdInput = serverId,
            serverUrlInput = entity.serverUrl,
            tokenInput = entity.token,
            sectionsInput = entity.selectedSectionIds
        )

        assertTrue(outcome.success)
        assertTrue(outcome.hasMusicLibraries)
        assertEquals(1, outcome.indexedCount)
        assertEquals(listOf("3"), scannedSections)

        val healed = db.plexDao().getServerById(serverId)!!
        assertEquals("3", healed.selectedSectionIds)
        assertEquals("Musique", healed.toConfig().selectedSectionNames)
        assertTrue(healed.toConfig().hasMusicLibraries)
    }
}
