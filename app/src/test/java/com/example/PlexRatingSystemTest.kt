package com.example

import com.example.data.local.PendingRatingQueueCoalescer
import com.example.data.local.PendingRatingSync
import com.example.data.local.PlexRatedItemType
import com.example.data.player.SmartPlaylistEngine
import com.example.data.player.SmartShuffleEngine
import com.example.model.PlexRating
import com.example.model.SmartPlaylistKind
import com.example.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexRatingSystemTest {

    private fun sampleTrack(
        id: String,
        artist: String = "Artist $id",
        userRating: Float = 0f
    ): Track = Track(
        id = id,
        ratingKey = id,
        title = "Track $id",
        artist = artist,
        album = "Album $id",
        durationMs = 210_000L,
        streamUrl = "http://192.168.1.10:32400/library/parts/$id/file.flac",
        year = 2022,
        genre = "Indie",
        userRating = userRating
    )

    @Test
    fun plexRatingNormalizationAndStarConversionsMatchOfficialScale() {
        assertEquals(0f, PlexRating.normalizePlexRating(0f), 0.001f)
        assertEquals(0f, PlexRating.normalizePlexRating(-3f), 0.001f)
        assertEquals(0f, PlexRating.normalizePlexRating(Float.NaN), 0.001f)
        assertEquals(1f, PlexRating.normalizePlexRating(1f), 0.001f)
        assertEquals(9f, PlexRating.normalizePlexRating(8.9f), 0.001f)
        assertEquals(10f, PlexRating.normalizePlexRating(12f), 0.001f)

        assertEquals(9f, PlexRating.starsToPlexRating(4.5f), 0.001f)
        assertEquals(10f, PlexRating.starsToPlexRating(5.0f), 0.001f)
        assertEquals(0f, PlexRating.starsToPlexRating(0f), 0.001f)

        assertEquals(4.5f, PlexRating.plexRatingToStars(9f), 0.001f)
        assertEquals(0.5f, PlexRating.plexRatingToStars(1f), 0.001f)
        assertEquals(0f, PlexRating.plexRatingToStars(0f), 0.001f)

        assertEquals("-1", PlexRating.toPlexApiRatingParam(0f))
        assertEquals("9", PlexRating.toPlexApiRatingParam(9f))
        assertEquals("10", PlexRating.toPlexApiRatingParam(10f))
        assertEquals("4.5 ★", PlexRating.formatStarsLabel(9f))
        assertEquals("5 ★", PlexRating.formatStarsLabel(10f))
        assertEquals("Unrated", PlexRating.formatStarsLabel(0f))
    }

    @Test
    fun buildRateEndpointUrlFormatsOfficialPlexEndpointCorrectly() {
        val rateUrl = PlexRating.buildRateEndpointUrl(
            cleanServerUrl = "http://192.168.1.50:32400/",
            ratingKey = "42918",
            plexRating = 9f
        )
        assertEquals(
            "http://192.168.1.50:32400/:/rate?key=42918&identifier=com.plexapp.plugins.library&rating=9",
            rateUrl
        )

        val clearUrl = PlexRating.buildRateEndpointUrl(
            cleanServerUrl = "https://plex.example.com",
            ratingKey = "42918",
            plexRating = 0f
        )
        assertEquals(
            "https://plex.example.com/:/rate?key=42918&identifier=com.plexapp.plugins.library&rating=-1",
            clearUrl
        )
    }

    @Test
    fun starTapCycleSupportsFullHalfAndClearPrecision() {
        // Unrated -> tap 4th star -> 4.0★ (8)
        val firstTap = PlexRating.nextRatingOnStarTap(0f, 4)
        assertEquals(8f, firstTap, 0.001f)

        // At 4.0★ -> tap 4th star again -> 3.5★ (7)
        val secondTap = PlexRating.nextRatingOnStarTap(firstTap, 4)
        assertEquals(7f, secondTap, 0.001f)

        // At 3.5★ -> tap 4th star again -> clear (0)
        val thirdTap = PlexRating.nextRatingOnStarTap(secondTap, 4)
        assertEquals(0f, thirdTap, 0.001f)

        // Verify StarFillState for 3.5★ (7)
        assertEquals(PlexRating.StarFillState.FULL, PlexRating.starFillState(7f, 1))
        assertEquals(PlexRating.StarFillState.FULL, PlexRating.starFillState(7f, 3))
        assertEquals(PlexRating.StarFillState.HALF, PlexRating.starFillState(7f, 4))
        assertEquals(PlexRating.StarFillState.EMPTY, PlexRating.starFillState(7f, 5))
    }

    @Test
    fun pendingRatingQueueCoalescesRapidUpdatesForSameItem() {
        val initial = listOf(
            PendingRatingSync("srv1", "101", PlexRatedItemType.TRACK, 6f, 1000L),
            PendingRatingSync("srv1", "202", PlexRatedItemType.ALBUM, 8f, 1100L)
        )
        val updated = PendingRatingQueueCoalescer.upsert(
            initial,
            PendingRatingSync("srv1", "101", PlexRatedItemType.TRACK, 10f, 2000L)
        )
        assertEquals(2, updated.size)
        val trackItem = updated.first { it.ratingKey == "101" }
        assertEquals(10f, trackItem.userRating, 0.001f)

        val afterRemove = PendingRatingQueueCoalescer.remove(updated, "srv1", "101")
        assertEquals(1, afterRemove.size)
        assertEquals("202", afterRemove.first().ratingKey)
    }

    @Test
    fun smartPlaylistsAndSmartShuffleHonorPlexUserRatings() {
        val fiveStar = sampleTrack("t5", artist = "Radiohead", userRating = 10f)
        val fourHalfStar = sampleTrack("t45", artist = "Bonobo", userRating = 9f)
        val fourStar = sampleTrack("t4", artist = "Four Tet", userRating = 8f)
        val oneStar = sampleTrack("t1", artist = "Skip Artist", userRating = 2f)
        val unrated = sampleTrack("t0", artist = "Neutral Band", userRating = 0f)

        val highScore = SmartShuffleEngine.computePriorityScore(fiveStar, null)
        val neutralScore = SmartShuffleEngine.computePriorityScore(unrated, null)
        val lowScore = SmartShuffleEngine.computePriorityScore(oneStar, null)
        assertTrue("5★ track should score higher than unrated", highScore > neutralScore)
        assertTrue("1★ track should score lower than unrated", lowScore < neutralScore)

        val bundles = SmartPlaylistEngine.buildSmartPlaylists(
            allTracks = listOf(fiveStar, fourHalfStar, fourStar, oneStar, unrated),
            currentHour24 = 20
        )
        val topRatedBundle = bundles.firstOrNull { it.kind == SmartPlaylistKind.TOP_RATED }
        assertNotNull("Top Rated smart playlist should be generated for >=3 tracks rated 4★+", topRatedBundle)
        assertEquals(3, topRatedBundle!!.tracks.size)
        assertTrue(topRatedBundle.tracks.all { it.userRating >= 8f })
    }
}
