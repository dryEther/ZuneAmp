package com.example

import com.example.data.remote.PlexApiClient
import com.example.viewmodel.ZuneViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexMusicLibraryUnitTest {

    @Test
    fun isMusicLibraryDirectory_rejectsMoviesShowsPhotosEvenWithMusicInTitle() {
        val client = PlexApiClient()
        assertFalse(client.isMusicLibraryDirectory("movie", "Plex Movie", "tv.plex.agents.movie", "Films"))
        assertFalse(client.isMusicLibraryDirectory("show", "Plex TV Series", "tv.plex.agents.series", "Series TV"))
        assertFalse(client.isMusicLibraryDirectory("movie", "Plex Movie", "tv.plex.agents.movie", "Music Documentaries"))
        assertFalse(client.isMusicLibraryDirectory("photo", "Plex Photo Scanner", "", "Music Concerts"))
    }

    @Test
    fun isMusicLibraryDirectory_acceptsLocalizedMusicLibraries() {
        val client = PlexApiClient()
        assertTrue(client.isMusicLibraryDirectory("artist", "Plex Music", "tv.plex.agents.music", "Musique"))
        assertTrue(client.isMusicLibraryDirectory("artist", "Plex Music", "tv.plex.agents.music", "Vinyl Rips"))
        assertTrue(client.isMusicLibraryDirectory("music", "", "", "FLAC"))
        assertTrue(client.isMusicLibraryDirectory("audio", "", "", "Audiobooks"))
    }

    @Test
    fun parseSectionsXml_neverFallsBackToFilmsAndSeriesTv() {
        val client = PlexApiClient()
        val movieOnlyXml = """
            <MediaContainer title1="Plex Library">
              <Directory key="1" type="movie" title="Films" scanner="Plex Movie" />
              <Directory key="2" type="show" title="Series TV" scanner="Plex TV Series" />
            </MediaContainer>
        """.trimIndent()

        val result = client.parseSectionsXml(movieOnlyXml, "http://192.168.1.50:32400")
        assertTrue(result.success)
        assertFalse(result.hasMusicLibraries)
        assertTrue(result.musicSections.isEmpty())
        assertEquals(listOf("1" to "Films", "2" to "Series TV"), result.nonMusicSections)
    }

    @Test
    fun parseSectionsXml_selectsOnlyMusicWhenMixedWithMoviesAndShows() {
        val client = PlexApiClient()
        val mixedXml = """
            <MediaContainer friendlyName="Maison NAS">
              <Directory key="1" type="movie" title="Films" scanner="Plex Movie" />
              <Directory key="2" type="show" title="Series TV" scanner="Plex TV Series" />
              <Directory key="3" type="artist" title="Musique" scanner="Plex Music" />
            </MediaContainer>
        """.trimIndent()

        val result = client.parseSectionsXml(mixedXml, "http://192.168.1.50:32400")
        assertTrue(result.success)
        assertTrue(result.hasMusicLibraries)
        assertEquals(listOf("3" to "Musique"), result.musicSections)
        assertEquals(listOf("1" to "Films", "2" to "Series TV"), result.nonMusicSections)
    }

    @Test
    fun serverNameAndNoMusicMessageHelpers_reportClearHumanReadableState() {
        assertEquals("Maison NAS", ZuneViewModel.resolveBestServerName("Plex Library", "Maison NAS"))
        assertEquals("Studio Plex", ZuneViewModel.resolveBestServerName("Studio Plex", "Plex Media Server"))

        val msgWithNonMusic = ZuneViewModel.buildNoMusicLibraryMessage(
            serverName = "Maison NAS",
            nonMusicSections = listOf("1" to "Films", "2" to "Series TV")
        )
        assertTrue(msgWithNonMusic.contains("No Music library found on Maison NAS"))
        assertTrue(msgWithNonMusic.contains("Films, Series TV"))

        val msgEmpty = ZuneViewModel.buildNoMusicLibraryMessage("Maison NAS")
        assertTrue(msgEmpty.contains("No Music library found on Maison NAS"))
    }
}
