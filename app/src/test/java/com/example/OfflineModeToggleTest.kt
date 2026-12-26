package com.example

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.player.MusicPlayerManager
import com.example.data.player.OfflineCatalogFilter
import com.example.model.Album
import com.example.model.Artist
import com.example.model.GenerativeArtArchetype
import com.example.model.GenerativeCoverSpec
import com.example.model.LibrarySourceFilter
import com.example.model.Playlist
import com.example.model.QuickMix
import com.example.model.SmartPlaylistBundle
import com.example.model.SmartPlaylistKind
import com.example.model.TimeOfDayBucket
import com.example.model.Track
import com.example.model.TrackSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineModeToggleTest {

    private fun sampleTrack(
        key: String,
        title: String,
        artist: String,
        album: String,
        parentKey: String = "",
        isLocalDevice: Boolean = false,
        streamUrl: String = "https://plex.example/library/parts/$key/file.mp3"
    ): Track = Track(
        id = key,
        ratingKey = key,
        parentRatingKey = parentKey,
        title = title,
        artist = artist,
        album = album,
        durationMs = 210_000L,
        streamUrl = streamUrl,
        sourceType = if (isLocalDevice) TrackSourceType.LOCAL_DEVICE else TrackSourceType.PLEX
    )

    @Test
    fun offlineCatalogFilter_identifiesOfflineReadyTracksAndRejectsOnlineOnly(): Unit {
        val offlineKeys = setOf("trk_cached_1", "trk_downloaded_2")
        val cachedTrack = sampleTrack("trk_cached_1", "Cached Track", "Artist A", "Album A")
        val localTrack = sampleTrack("trk_local_3", "Local Song", "Artist B", "Album B", isLocalDevice = true, streamUrl = "")
        val contentUriTrack = sampleTrack("trk_uri_4", "Uri Song", "Artist C", "Album C", streamUrl = "content://media/external/audio/media/4")
        val onlineOnlyTrack = sampleTrack("trk_online_5", "Online Only", "Artist D", "Album D")

        assertTrue(OfflineCatalogFilter.isTrackOfflineReady(cachedTrack, offlineKeys))
        assertTrue(OfflineCatalogFilter.isTrackOfflineReady(localTrack, offlineKeys))
        assertTrue(OfflineCatalogFilter.isTrackOfflineReady(contentUriTrack, offlineKeys))
        assertFalse(OfflineCatalogFilter.isTrackOfflineReady(onlineOnlyTrack, offlineKeys))
    }

    @Test
    fun offlineCatalogFilter_filtersAlbumsAndArtistsToOfflineReadyOnlyWithOrphanSynthesis(): Unit {
        val t1 = sampleTrack("101", "Intro", "Daft Punk", "Discovery", parentKey = "alb_1")
        val t2 = sampleTrack("102", "Aerodynamic", "Daft Punk", "Discovery", parentKey = "alb_1")
        val t3Orphan = sampleTrack("201", "Local Demo", "Indie Local", "Garage Tapes", parentKey = "alb_orphan", isLocalDevice = true, streamUrl = "")

        val fullAlbums = listOf(
            Album(id = "alb_1", ratingKey = "alb_1", title = "Discovery", artist = "Daft Punk", year = 2001, trackCount = 14, thumbUrl = "http://art/discovery.jpg"),
            Album(id = "alb_2", ratingKey = "alb_2", title = "Online Only LP", artist = "Cloud Artist", year = 2024, trackCount = 10)
        )
        val fullArtists = listOf(
            Artist(id = "art_1", ratingKey = "art_1", name = "Daft Punk", albumCount = 4, thumbUrl = "http://art/daft.jpg"),
            Artist(id = "art_2", ratingKey = "art_2", name = "Cloud Artist", albumCount = 2)
        )

        val offlineReadyTracks = listOf(t1, t2, t3Orphan)

        val albums = OfflineCatalogFilter.filterAlbums(fullAlbums, offlineReadyTracks)
        assertEquals(2, albums.size)
        val discovery = albums.first { it.title == "Discovery" }
        assertEquals(2, discovery.trackCount)
        assertEquals("http://art/discovery.jpg", discovery.thumbUrl)
        assertTrue(albums.any { it.title == "Garage Tapes" && it.isLocalDevice && it.trackCount == 1 })
        assertFalse(albums.any { it.title == "Online Only LP" })

        val artists = OfflineCatalogFilter.filterArtists(fullArtists, offlineReadyTracks)
        assertEquals(2, artists.size)
        val daft = artists.first { it.name == "Daft Punk" }
        assertEquals(1, daft.albumCount)
        assertEquals("http://art/daft.jpg", daft.thumbUrl)
        assertTrue(artists.any { it.name == "Indie Local" && it.isLocalDevice })
        assertFalse(artists.any { it.name == "Cloud Artist" })

        val deviceOnlyTracks = OfflineCatalogFilter.filterTracks(
            offlineReadyTracks = offlineReadyTracks,
            sourceFilter = LibrarySourceFilter.DEVICE
        )
        assertEquals(listOf(t3Orphan), deviceOnlyTracks)
    }

    @Test
    fun offlineCatalogFilter_stripsOnlineTracksFromPlaylistsMixesAndSmartPlaylists(): Unit {
        val offlineTrack = sampleTrack("off_1", "Saved Track", "Artist 1", "Album 1")
        val onlineTrack = sampleTrack("on_1", "Cloud Track", "Artist 2", "Album 2")
        val offlineKeys = setOf("off_1")

        val playlists = listOf(
            Playlist(id = "pl_mixed", title = "Mixed", trackCount = 2, tracks = listOf(offlineTrack, onlineTrack)),
            Playlist(id = "pl_online", title = "Online Only", trackCount = 1, tracks = listOf(onlineTrack))
        )
        val filteredPlaylists = OfflineCatalogFilter.filterPlaylists(playlists, offlineKeys)
        assertEquals(1, filteredPlaylists.size)
        assertEquals("pl_mixed", filteredPlaylists.first().id)
        assertEquals(listOf(offlineTrack), filteredPlaylists.first().tracks)
        assertEquals(1, filteredPlaylists.first().trackCount)

        val mixes = listOf(
            QuickMix(id = "mix_1", title = "Mixed Mix", subtitle = "", colorPrimary = 0xFFFFFFFFL, colorSecondary = 0xFF000000L, tracks = listOf(offlineTrack, onlineTrack)),
            QuickMix(id = "mix_2", title = "Cloud Mix", subtitle = "", colorPrimary = 0xFFFFFFFFL, colorSecondary = 0xFF000000L, tracks = listOf(onlineTrack))
        )
        val filteredMixes = OfflineCatalogFilter.filterQuickMixes(mixes, offlineKeys)
        assertEquals(1, filteredMixes.size)
        assertEquals(listOf(offlineTrack), filteredMixes.first().tracks)

        val dummyCover = GenerativeCoverSpec(
            seed = 1L,
            archetype = GenerativeArtArchetype.ORBITAL_MESH,
            primaryHex = 0xFFFFFFFFL,
            secondaryHex = 0xFF000000L,
            tertiaryHex = 0xFF333333L,
            accentHex = 0xFFFF9900L,
            titleLowercase = "focus",
            badgeText = "FOCUS"
        )
        val bundles = listOf(
            SmartPlaylistBundle(
                id = "sp_1",
                kind = SmartPlaylistKind.TIME_OF_DAY,
                title = "Focus",
                subtitle = "",
                reasonLine = "",
                sourceBadge = "AUTO",
                timeBucket = TimeOfDayBucket.AFTERNOON,
                generatedAtMs = 1L,
                tracks = listOf(offlineTrack, onlineTrack),
                coverSpec = dummyCover
            ),
            SmartPlaylistBundle(
                id = "sp_2",
                kind = SmartPlaylistKind.ON_REPEAT,
                title = "Cloud Only",
                subtitle = "",
                reasonLine = "",
                sourceBadge = "AUTO",
                timeBucket = TimeOfDayBucket.LATE_NIGHT,
                generatedAtMs = 1L,
                tracks = listOf(onlineTrack),
                coverSpec = dummyCover
            )
        )
        val filteredBundles = OfflineCatalogFilter.filterSmartPlaylists(bundles, offlineKeys)
        assertEquals(1, filteredBundles.size)
        assertEquals(listOf(offlineTrack), filteredBundles.first().tracks)
    }

    @Test
    fun musicPlayerManager_togglesForcedOfflineModeCleanly(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = MusicPlayerManager(context)
        try {
            assertFalse(manager.isOfflineModeForced)
            manager.setOfflineModeForced(true)
            assertTrue(manager.isOfflineModeForced)

            var blockedTrack: Track? = null
            manager.onOfflinePlaybackBlocked = { blockedTrack = it }

            val onlineOnlyTrack = sampleTrack(
                key = "uncached_remote_999",
                title = "Remote Stream",
                artist = "Cloud Band",
                album = "Remote LP"
            )
            manager.playTrack(onlineOnlyTrack, listOf(onlineOnlyTrack))

            // Pump Robolectric main looper while IO/Main coroutines evaluate the offline block
            val deadline = System.currentTimeMillis() + 3000L
            while (blockedTrack == null && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(25L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals("uncached_remote_999", blockedTrack?.ratingKey)
            assertFalse("Player must not play uncached remote tracks in Offline Mode", manager.playbackState.value.isPlaying)
            assertFalse("Player must not stay stuck buffering in Offline Mode", manager.playbackState.value.isBuffering)

            // Tapping icon again switches back to Online Mode
            manager.setOfflineModeForced(false)
            assertFalse(manager.isOfflineModeForced)
        } finally {
            manager.release()
        }
    }
}
