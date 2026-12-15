package com.example

import com.example.data.remote.YouTubeVideoResult
import com.example.data.remote.YouTubeVideoSearchClient
import com.example.ui.screens.NowPlayingEdgeSwipeAction
import com.example.ui.screens.ZuneNowPlayingMode
import com.example.ui.screens.isNowPlayingTopSwipeZone
import com.example.ui.screens.resolveNowPlayingEdgeSwipeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeVideoSearchClientTest {

    @Test
    fun buildSmartSearchQuery_stripsReleaseTagsAndKeepsPrimaryArtist() {
        val query = YouTubeVideoSearchClient.buildSmartSearchQuery(
            title = "Bohemian Rhapsody (Remastered 2011) [Deluxe Edition]",
            artist = "Queen, Royal Philharmonic Orchestra"
        )
        assertEquals("Bohemian Rhapsody Queen official music video", query)
    }

    @Test
    fun buildSmartSearchQuery_stripsFeaturedArtistSuffix() {
        val query = YouTubeVideoSearchClient.buildSmartSearchQuery(
            title = "Blinding Lights (feat. Rosalía)",
            artist = "The Weeknd"
        )
        assertEquals("Blinding Lights The Weeknd official music video", query)
    }

    @Test
    fun buildEmbedFriendlyFallbackQuery_targetsLyricAndLiveVersions() {
        val query = YouTubeVideoSearchClient.buildEmbedFriendlyFallbackQuery(
            title = "Vallah (From Cocktail 2) [Explicit]",
            artist = "Pritam, Bayanni"
        )
        assertEquals("Vallah (From Cocktail 2) Pritam lyric video live", query)
    }

    @Test
    fun prioritizeEmbeddableResults_placesEmbeddableVideosAheadOfRestricted() {
        val restrictedOfficial = YouTubeVideoResult(
            videoId = "aaaaaaaaaaa",
            title = "Official Music Video",
            channelName = "Vevo",
            durationLabel = "3:40",
            viewCountText = "100M views",
            thumbnailUrl = "https://i.ytimg.com/vi/aaaaaaaaaaa/hqdefault.jpg",
            relevanceScore = 120,
            isEmbeddable = false
        )
        val playableVisualizer = YouTubeVideoResult(
            videoId = "bbbbbbbbbbb",
            title = "Official Visualizer",
            channelName = "Artist",
            durationLabel = "3:35",
            viewCountText = "10M views",
            thumbnailUrl = "https://i.ytimg.com/vi/bbbbbbbbbbb/hqdefault.jpg",
            relevanceScore = 88,
            isEmbeddable = true
        )
        val playableLive = YouTubeVideoResult(
            videoId = "ccccccccccc",
            title = "Live Performance",
            channelName = "Artist",
            durationLabel = "3:50",
            viewCountText = "2M views",
            thumbnailUrl = "https://i.ytimg.com/vi/ccccccccccc/hqdefault.jpg",
            relevanceScore = 64,
            isEmbeddable = true
        )

        val ordered = YouTubeVideoSearchClient.prioritizeEmbeddableResults(
            listOf(restrictedOfficial, playableLive, playableVisualizer)
        )
        assertEquals(listOf("bbbbbbbbbbb", "ccccccccccc", "aaaaaaaaaaa"), ordered.map { it.videoId })
    }

    @Test
    fun isValidVideoId_acceptsValidIdsAndRejectsInjection() {
        assertTrue(YouTubeVideoSearchClient.isValidVideoId("dQw4w9WgXcQ"))
        assertTrue(YouTubeVideoSearchClient.isValidVideoId("fJ9rUzIMcZQ"))
        assertTrue(YouTubeVideoSearchClient.isValidVideoId("abc_123-XYZ"))

        assertFalse(YouTubeVideoSearchClient.isValidVideoId(""))
        assertFalse(YouTubeVideoSearchClient.isValidVideoId("short"))
        assertFalse(YouTubeVideoSearchClient.isValidVideoId("tooLongVideoId123"))
        assertFalse(YouTubeVideoSearchClient.isValidVideoId("dQw4w9WgXc'"))
        assertFalse(YouTubeVideoSearchClient.isValidVideoId("<script>al</"))
    }

    @Test
    fun extractYtInitialDataJson_extractsBalancedNestedObjectWithQuotedBraces() {
        val html = """
            <html><head><script>
            var ytInitialData = {"contents":{"label":"Hello } { \"quoted\"","nested":{"videoId":"fJ9rUzIMcZQ"}}};
            var other = 123;
            </script></head></html>
        """.trimIndent()

        val extracted = YouTubeVideoSearchClient.extractYtInitialDataJson(html)
        assertNotNull(extracted)
        assertTrue(extracted!!.startsWith("{\"contents\":"))
        assertTrue(extracted.endsWith("}}}"))
        assertTrue(extracted.contains("\"videoId\":\"fJ9rUzIMcZQ\""))
    }

    @Test
    fun extractYtInitialDataJson_returnsNullWhenMissing() {
        assertNull(YouTubeVideoSearchClient.extractYtInitialDataJson("<html><body>No data</body></html>"))
    }

    @Test
    fun scoreVideoRelevance_ranksOfficialMusicVideoAboveCoverAndReaction() {
        val officialScore = YouTubeVideoSearchClient.scoreVideoRelevance(
            videoTitle = "Queen – Bohemian Rhapsody (Official Video Remastered)",
            channelName = "Queen Official",
            durationLabel = "5:59",
            trackTitle = "Bohemian Rhapsody",
            trackArtist = "Queen",
            positionIndex = 1
        )
        val reactionScore = YouTubeVideoSearchClient.scoreVideoRelevance(
            videoTitle = "First Time Hearing Queen Bohemian Rhapsody REACTION!",
            channelName = "ReactChannel",
            durationLabel = "14:22",
            trackTitle = "Bohemian Rhapsody",
            trackArtist = "Queen",
            positionIndex = 0
        )
        val coverScore = YouTubeVideoSearchClient.scoreVideoRelevance(
            videoTitle = "Bohemian Rhapsody Acoustic Guitar Cover",
            channelName = "GuitarPlayer",
            durationLabel = "5:45",
            trackTitle = "Bohemian Rhapsody",
            trackArtist = "Queen",
            positionIndex = 0
        )

        assertTrue(officialScore > reactionScore)
        assertTrue(officialScore > coverScore)
    }

    @Test
    fun buildSafeEmbedHtml_usesStrictOriginReferrerAndAppOriginToAvoidError153() {
        val html = YouTubeVideoSearchClient.buildSafeEmbedHtml(
            videoId = "fJ9rUzIMcZQ",
            startSeconds = 75,
            autoplay = true,
            useNoCookieDomain = false
        )
        assertTrue(html.contains("https://www.youtube.com/embed/fJ9rUzIMcZQ"))
        assertTrue(html.contains("start=75"))
        assertTrue(html.contains("referrerpolicy=\"strict-origin-when-cross-origin\""))
        assertTrue(html.contains("com.aistudio.zuneamp.pxmp"))
        assertTrue(html.contains("https://www.youtube.com/iframe_api"))
        assertTrue(html.contains("window.zunePauseVideo"))
        assertTrue(html.contains("window.zuneSeekTo"))
        assertTrue(html.contains("AndroidYouTubeBridge.onPlayerStateChanged"))
        assertTrue(html.contains("AndroidYouTubeBridge.onPlayerError"))

        val noCookieHtml = YouTubeVideoSearchClient.buildSafeEmbedHtml(
            videoId = "fJ9rUzIMcZQ",
            startSeconds = 0,
            autoplay = true,
            useNoCookieDomain = true
        )
        assertTrue(noCookieHtml.contains("https://www.youtube-nocookie.com/embed/fJ9rUzIMcZQ"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildSafeEmbedHtml_rejectsMalformedVideoId() {
        YouTubeVideoSearchClient.buildSafeEmbedHtml("invalid'id!")
    }

    @Test
    fun videoModeProtectsScrollableResultsFromMidScreenDownSwipe() {
        val height = 2400f
        assertTrue(isNowPlayingTopSwipeZone(startY = 250f, heightPx = height, currentMode = ZuneNowPlayingMode.VIDEO))
        assertFalse(isNowPlayingTopSwipeZone(startY = 850f, heightPx = height, currentMode = ZuneNowPlayingMode.VIDEO))

        val midScreenSwipe = resolveNowPlayingEdgeSwipeAction(
            startX = 540f,
            startY = 850f,
            totalDx = 0f,
            totalDy = 300f,
            widthPx = 1080f,
            heightPx = height,
            minSwipeDistancePx = 120f,
            currentMode = ZuneNowPlayingMode.VIDEO
        )
        assertEquals(NowPlayingEdgeSwipeAction.NONE, midScreenSwipe)
    }

    @Test
    fun parseViewCount_parsesCompactAndExactYouTubeLabels() {
        assertEquals(1_400_000_000L, YouTubeVideoSearchClient.parseViewCount("1.4B views"))
        assertEquals(285_000_000L, YouTubeVideoSearchClient.parseViewCount("285M views"))
        assertEquals(912_000L, YouTubeVideoSearchClient.parseViewCount("912K views"))
        assertEquals(1_234_567L, YouTubeVideoSearchClient.parseViewCount("1,234,567 views"))
        assertEquals(0L, YouTubeVideoSearchClient.parseViewCount("No views"))
    }

    @Test
    fun prioritizeEmbeddableResults_selectsMostViewedPlayableVideoFirst() {
        val lesserViewed = YouTubeVideoResult(
            videoId = "11111111111",
            title = "Song Official Music Video",
            channelName = "Vevo",
            durationLabel = "3:30",
            viewCountText = "4.2M views",
            thumbnailUrl = "https://i.ytimg.com/vi/11111111111/hqdefault.jpg",
            relevanceScore = 110,
            isEmbeddable = true,
            viewCount = 4_200_000L
        )
        val mostViewed = YouTubeVideoResult(
            videoId = "22222222222",
            title = "Song Official Music Video",
            channelName = "Artist",
            durationLabel = "3:31",
            viewCountText = "1.2B views",
            thumbnailUrl = "https://i.ytimg.com/vi/22222222222/hqdefault.jpg",
            relevanceScore = 95,
            isEmbeddable = true,
            viewCount = 1_200_000_000L
        )

        val ordered = YouTubeVideoSearchClient.prioritizeEmbeddableResults(listOf(lesserViewed, mostViewed))
        assertEquals("22222222222", ordered.first().videoId)
    }

    @Test
    fun buildSafeEmbedHtml_immersiveModeHidesControlsAndIncludesCoverAndProgressSync() {
        val html = YouTubeVideoSearchClient.buildSafeEmbedHtml(
            videoId = "fJ9rUzIMcZQ",
            startSeconds = 30,
            autoplay = true,
            useNoCookieDomain = false,
            isImmersiveBackground = true
        )
        assertTrue(html.contains("controls=0"))
        assertTrue(html.contains("fitCover()"))
        assertTrue(html.contains("onPlayerProgress"))
    }
}
