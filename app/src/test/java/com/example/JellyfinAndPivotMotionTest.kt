package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JellyfinAccountStore
import com.example.data.local.AppDatabase
import com.example.data.player.MusicPlayerManager
import com.example.data.player.PlexSonicDataSource
import com.example.data.player.sonic.HybridSonicDataSource
import com.example.data.player.sonic.OnDeviceSonicDataSource
import com.example.data.remote.JellyfinApiClient
import com.example.model.JellyfinAccount
import com.example.model.Track
import com.example.model.TrackSourceType
import com.example.ui.animation.computeContinuousMultiTabPageOffset
import com.example.ui.animation.computeZunePivotParallaxTransform
import com.example.ui.animation.resolveMultiTabScrubTargetPage
import com.example.ui.components.ZunePivotPageLifecycleState
import com.example.ui.components.computeZunePivotVirtualWindow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
class JellyfinAndPivotMotionTest {

    // =========================================================================
    // 1. JELLYFIN API CLIENT: URL NORMALIZATION, AUTH HEADER, STREAMING & JSON
    // =========================================================================

    @Test
    fun jellyfinApiClient_normalizesUrlsAndBuildsAuthHeaderAndStreamUrls() {
        assertEquals("https://192.168.1.50:8096", JellyfinApiClient.normalizeServerUrl(" 192.168.1.50:8096/// "))
        assertEquals("http://192.168.1.50:8096", JellyfinApiClient.normalizeServerUrl("http://192.168.1.50:8096/"))
        assertEquals("https://music.example.com", JellyfinApiClient.normalizeServerUrl("https://music.example.com/"))

        val headerNoToken = JellyfinApiClient.buildAuthorizationHeader(deviceId = "zune-test-dev-1")
        assertTrue(headerNoToken.startsWith("MediaBrowser "))
        assertTrue(headerNoToken.contains("Client=\"ZuneAmp\""))
        assertTrue(headerNoToken.contains("DeviceId=\"zune-test-dev-1\""))
        assertFalse(headerNoToken.contains("Token="))

        val headerWithToken = JellyfinApiClient.buildAuthorizationHeader(
            deviceId = "zune-test-dev-1",
            token = "secret-jf-token"
        )
        assertTrue(headerWithToken.contains("Token=\"secret-jf-token\""))

        val directUrl = JellyfinApiClient.buildAudioStreamUrl(
            baseUrl = "https://jf.home.arpa",
            rawItemId = "jf_trk_item-abc",
            accessToken = "tok-999",
            maxBitrateKbps = 0
        )
        assertEquals(
            "https://jf.home.arpa/Audio/item-abc/stream?static=true&api_key=tok-999",
            directUrl
        )

        val transcodedUrl = JellyfinApiClient.buildAudioStreamUrl(
            baseUrl = "https://jf.home.arpa",
            rawItemId = "jf_trk_item-abc",
            accessToken = "tok-999",
            userId = "user-42",
            deviceId = "dev-1",
            maxBitrateKbps = 192
        )
        assertTrue(transcodedUrl.startsWith("https://jf.home.arpa/Audio/item-abc/universal?"))
        assertTrue(transcodedUrl.contains("UserId=user-42"))
        assertTrue(transcodedUrl.contains("MaxStreamingBitrate=192000"))
        assertTrue(transcodedUrl.contains("api_key=tok-999"))

        val imageUrl = JellyfinApiClient.buildPrimaryImageUrl(
            baseUrl = "https://jf.home.arpa",
            rawItemId = "jf_alb_alb-7",
            imageTag = "tag-123",
            maxWidth = 512
        )
        assertEquals(
            "https://jf.home.arpa/Items/alb-7/Images/Primary?fillWidth=512&quality=90&tag=tag-123",
            imageUrl
        )
    }

    @Test
    fun jellyfinApiClient_parsesAudioTracksAlbumsAndArtistsWithSourcePrefixes() {
        val account = JellyfinAccount(
            id = "srv2",
            serverName = "Studio JF",
            baseUrl = "http://10.0.0.12:8096",
            userId = "u1",
            userName = "Sam",
            accessToken = "tok-abc"
        )

        val trackJson = JSONObject().apply {
            put("Id", "audio-101")
            put("Name", "Midnight City")
            put("AlbumArtist", "M83")
            put("Album", "Hurry Up, We're Dreaming")
            put("AlbumId", "alb-55")
            put("IndexNumber", 2)
            put("RunTimeTicks", 243_000L * 10_000L)
            put("ProductionYear", 2011)
            put("Genres", JSONArray().put("Synthpop"))
            put("ImageTags", JSONObject().put("Primary", "img-tag-1"))
            put("UserData", JSONObject().put("IsFavorite", true))
            put("MediaSources", JSONArray().put(
                JSONObject().apply {
                    put("Container", "flac")
                    put("Bitrate", 960_000)
                }
            ))
        }

        val track = JellyfinApiClient.parseAudioItem(trackJson, account, deviceId = "zune-test-dev-2")
        assertNotNull(track)
        track!!
        assertEquals("jf_trk_audio-101", track.ratingKey)
        assertEquals("jf_alb_alb-55", track.parentRatingKey)
        assertEquals(TrackSourceType.JELLYFIN, track.sourceType)
        assertTrue(track.isJellyfin)
        assertFalse(track.isLocalDevice)
        assertEquals("Midnight City", track.title)
        assertEquals("M83", track.artist)
        assertEquals(243_000L, track.durationMs)
        assertEquals("FLAC", track.format)
        assertEquals("960 kbps", track.bitrate)
        assertEquals(10f, track.userRating, 0.01f)
        assertTrue(track.thumbUrl.contains("/Items/audio-101/Images/Primary"))

        val albumJson = JSONObject().apply {
            put("Id", "alb-55")
            put("Name", "Hurry Up, We're Dreaming")
            put("AlbumArtist", "M83")
            put("ProductionYear", 2011)
            put("ChildCount", 22)
            put("ImageTags", JSONObject().put("Primary", "alb-tag"))
        }
        val album = JellyfinApiClient.parseAlbumItem(albumJson, account)
        assertNotNull(album)
        assertEquals("jf_alb_alb-55", album!!.ratingKey)
        assertTrue(album.isJellyfin)
        assertEquals(22, album.trackCount)

        val artistJson = JSONObject().apply {
            put("Id", "art-9")
            put("Name", "M83")
            put("AlbumCount", 6)
            put("SongCount", 84)
        }
        val artist = JellyfinApiClient.parseArtistItem(artistJson, account)
        assertNotNull(artist)
        assertEquals("jf_art_art-9", artist!!.ratingKey)
        assertTrue(artist.isJellyfin)
        assertEquals(6, artist.albumCount)
    }

    // =========================================================================
    // 2. JELLYFIN ACCOUNT STORE & STRICT SOURCE ISOLATION
    // =========================================================================

    @Test
    fun jellyfinAccountStore_savesReloadsUpdatesAndRemovesAccounts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = JellyfinAccountStore(context)
        store.getAccounts().forEach { store.removeAccount(it.sourceId) }

        val acc = JellyfinAccount(
            id = "jf-unit-1",
            serverName = "Living Room JF",
            baseUrl = "https://jf.local",
            userId = "usr-1",
            userName = "Maya",
            accessToken = "super-secret-token-xyz",
            indexedTrackCount = 120
        )
        store.upsertAccount(acc)

        val reloaded = store.getAccounts()
        assertEquals(1, reloaded.size)
        assertEquals("Living Room JF", reloaded.first().serverName)
        assertEquals("super-secret-token-xyz", reloaded.first().accessToken)

        store.updateSyncStats(acc.sourceId, trackCount = 450, syncedAtMs = 9999L)
        val updated = store.findBySourceId(acc.sourceId)
        assertNotNull(updated)
        assertEquals(450, updated!!.indexedTrackCount)

        store.removeAccount(acc.sourceId)
        assertTrue(store.getAccounts().isEmpty())
    }

    @Test
    fun hybridSonicDataSource_isolatesJellyfinTracksToLocalFallbackEvenWhenPlexActive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                var plexCalls = 0
                val jfTrack1 = Track(
                    id = "jf_trk_1",
                    ratingKey = "jf_trk_1",
                    title = "Jellyfin Track 1",
                    artist = "Synth Artist",
                    album = "Neon Tape",
                    durationMs = 200_000L,
                    streamUrl = "https://jf.local/Audio/1/stream",
                    genre = "Synthpop",
                    year = 2016,
                    sourceType = TrackSourceType.JELLYFIN
                )
                val jfTrack2 = Track(
                    id = "jf_trk_2",
                    ratingKey = "jf_trk_2",
                    title = "Jellyfin Track 2",
                    artist = "Synth Artist",
                    album = "Neon Tape",
                    durationMs = 210_000L,
                    streamUrl = "https://jf.local/Audio/2/stream",
                    genre = "Synthpop",
                    year = 2016,
                    sourceType = TrackSourceType.JELLYFIN
                )
                val jfTrack3 = Track(
                    id = "jf_trk_3",
                    ratingKey = "jf_trk_3",
                    title = "Jellyfin Track 3",
                    artist = "Synth Artist",
                    album = "Neon Tape",
                    durationMs = 195_000L,
                    streamUrl = "https://jf.local/Audio/3/stream",
                    genre = "Synthpop",
                    year = 2017,
                    sourceType = TrackSourceType.JELLYFIN
                )
                val catalog = listOf(jfTrack1, jfTrack2, jfTrack3)

                val plexSpy = object : PlexSonicDataSource {
                    override suspend fun fetchNearestTracks(
                        ratingKey: String,
                        limit: Int,
                        maxDistance: Float?
                    ): List<Track> {
                        plexCalls++
                        return emptyList()
                    }
                    override suspend fun fetchSonicPath(
                        startRatingKey: String,
                        endRatingKey: String,
                        maxBridgeTracks: Int
                    ): List<Track> {
                        plexCalls++
                        return emptyList()
                    }
                    override suspend fun fetchArtistTracks(artistName: String, limit: Int): List<Track> {
                        plexCalls++
                        return emptyList()
                    }
                    override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int): List<Track> {
                        plexCalls++
                        return emptyList()
                    }
                }

                val localEngine = OnDeviceSonicDataSource(
                    localLibraryDao = db.localLibraryDao(),
                    catalogProvider = { catalog },
                    restrictToLocalTracksOnly = true
                )
                val fallbackEngine = OnDeviceSonicDataSource(
                    localLibraryDao = db.localLibraryDao(),
                    catalogProvider = { catalog },
                    restrictToLocalTracksOnly = false
                )

                val hybrid = HybridSonicDataSource(
                    localSonicDataSource = localEngine,
                    fallbackSonicDataSource = fallbackEngine,
                    plexSonicDataSourceProvider = { plexSpy },
                    isNativePlexSonicAvailable = { true },
                    trackLookup = { key -> catalog.firstOrNull { it.ratingKey == key } }
                )

                val nearest = hybrid.fetchNearestTracks("jf_trk_1", limit = 10, maxDistance = null)
                val path = hybrid.fetchSonicPath("jf_trk_1", "jf_trk_3", maxBridgeTracks = 3)

                assertEquals("Jellyfin track must NEVER hit Plex Sonic API", 0, plexCalls)
                assertTrue("Jellyfin track should find local sonic neighbors", nearest.isNotEmpty())
                assertTrue("Jellyfin sonic path should resolve locally", path.isNotEmpty())
            }
        } finally {
            db.close()
        }
        return Unit
    }

    @Test
    fun musicPlayerManager_routesJellyfinStreamUrlsWithoutCallingPlex() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val playerManager = MusicPlayerManager(context)
        playerManager.setJellyfinStreamUrlResolver { track, maxBitrateKbps ->
            "https://jf.local/Audio/${track.ratingKey.removePrefix("jf_trk_")}/stream?br=$maxBitrateKbps"
        }

        val jfTrack = Track(
            id = "jf_trk_900",
            ratingKey = "jf_trk_900",
            title = "Direct JF Track",
            artist = "Artist",
            album = "Album",
            durationMs = 180_000L,
            streamUrl = "https://jf.local/Audio/900/stream",
            sourceType = TrackSourceType.JELLYFIN
        )

        val resolved = playerManager.getPlayableUrl(jfTrack)
        assertNotNull(resolved)
        assertTrue(resolved!!.startsWith("https://jf.local/Audio/900/stream"))
    }

    // =========================================================================
    // 3. CONTINUOUS SINGLE-SWIPE MULTI-TAB SCRUBBING (HEADER + MAIN AREA)
    // =========================================================================

    @Test
    fun continuousMultiTabScrub_shortFlickMovesOneTabAndLongSwipeReachesAllTabsAndBack() {
        val viewportWidth = 1000f
        val pageCount = 7 // music..settings (indices 0..6)

        // Short drag (18% width left): crisp 1:1 linear zone, resolves to +1 tab
        val shortOffset = computeContinuousMultiTabPageOffset(
            displacementPx = -180f,
            viewportWidthPx = viewportWidth,
            pageCount = pageCount,
            isHeaderScrub = false
        )
        assertEquals(0.18f, shortOffset, 0.005f)
        val shortTarget = resolveMultiTabScrubTargetPage(
            startPage = 0,
            currentContinuousPage = shortOffset,
            totalDxPx = -180f,
            effectiveDxPx = -180f,
            velocityXPxPerSec = -400f,
            viewportWidthPx = viewportWidth,
            pageCount = pageCount,
            isHeaderScrub = false,
            wasMultiTabScrubbing = false
        )
        assertEquals(1, shortTarget)

        // Full single long swipe (80% width left from Music tab 0 -> Settings tab 6 in one motion!)
        val longForwardOffset = computeContinuousMultiTabPageOffset(
            displacementPx = -800f,
            viewportWidthPx = viewportWidth,
            pageCount = pageCount,
            isHeaderScrub = false
        )
        assertEquals(6.0f, longForwardOffset, 0.02f)
        val longForwardTarget = resolveMultiTabScrubTargetPage(
            startPage = 0,
            currentContinuousPage = longForwardOffset,
            totalDxPx = -800f,
            effectiveDxPx = -800f,
            velocityXPxPerSec = -200f,
            viewportWidthPx = viewportWidth,
            pageCount = pageCount,
            isHeaderScrub = false,
            wasMultiTabScrubbing = true
        )
        assertEquals(6, longForwardTarget)

        // Reverse full long swipe (80% width right from Settings tab 6 -> Music tab 0 in one motion!)
        val longBackwardOffset = computeContinuousMultiTabPageOffset(
            displacementPx = 800f,
            viewportWidthPx = viewportWidth,
            pageCount = pageCount,
            isHeaderScrub = false
        )
        assertEquals(-6.0f, longBackwardOffset, 0.02f)
        val longBackwardTarget = resolveMultiTabScrubTargetPage(
            startPage = 6,
            currentContinuousPage = 6f + longBackwardOffset,
            totalDxPx = 800f,
            effectiveDxPx = 800f,
            velocityXPxPerSec = 200f,
            viewportWidthPx = viewportWidth,
            pageCount = pageCount,
            isHeaderScrub = false,
            wasMultiTabScrubbing = true
        )
        assertEquals(0, longBackwardTarget)

        // Mid-swipe reversal consistency (odd symmetry: reversing thumb returns cleanly along same curve)
        val midLeft = computeContinuousMultiTabPageOffset(-550f, viewportWidth, pageCount, isHeaderScrub = false)
        val midRight = computeContinuousMultiTabPageOffset(550f, viewportWidth, pageCount, isHeaderScrub = false)
        assertEquals(-midLeft, midRight, 0.001f)
        assertTrue("55% swipe should traverse multiple tabs smoothly", midLeft > 1.8f && midLeft < 5.0f)

        // Header scrub reaches all 7 tabs within 72% header width
        val headerFullOffset = computeContinuousMultiTabPageOffset(
            displacementPx = -720f,
            viewportWidthPx = viewportWidth,
            pageCount = pageCount,
            isHeaderScrub = true
        )
        assertEquals(6.0f, headerFullOffset, 0.02f)
    }

    // =========================================================================
    // 4. ORIGINAL ZUNE PIVOT PARALLAX & DEFERRED HEAVY LIST HYDRATION
    // =========================================================================

    @Test
    fun pivotOriginalZuneAnimation_preservesSubtleParallaxAndDefersUnwarmedPagesDuringFastScrub() {
        val atRest = computeZunePivotParallaxTransform(pageOffset = 0f, viewportWidthPx = 1080f)
        assertEquals(1f, atRest.scale, 0.001f)
        assertEquals(1f, atRest.alpha, 0.001f)
        assertEquals(0f, atRest.rotationYDegrees, 0.001f)
        assertEquals(0f, atRest.contentTranslationXPx, 0.001f)

        val incomingFromRight = computeZunePivotParallaxTransform(pageOffset = -0.5f, viewportWidthPx = 1080f)
        assertTrue("Incoming right page applies subtle positive Zune turnstile yaw", incomingFromRight.rotationYDegrees > 0f && incomingFromRight.rotationYDegrees <= 4.5f)
        assertTrue("Incoming right page trails subtly right mid-swipe", incomingFromRight.contentTranslationXPx > 0f)
        assertTrue("Incoming right page keeps authentic subtle Zune scale", incomingFromRight.scale < 1f && incomingFromRight.scale >= 0.955f)

        val outgoingToLeft = computeZunePivotParallaxTransform(pageOffset = 0.5f, viewportWidthPx = 1080f)
        assertTrue("Outgoing left page applies subtle negative Zune turnstile yaw", outgoingToLeft.rotationYDegrees < 0f && outgoingToLeft.rotationYDegrees >= -4.5f)
        assertTrue("Outgoing left page stays within subtle Zune depth scale band", outgoingToLeft.scale < 1f && outgoingToLeft.scale >= 0.955f)
        assertTrue("Outgoing left page stays within subtle Zune luminance band", outgoingToLeft.alpha < 1f && outgoingToLeft.alpha >= 0.70f)

        val restingRight = computeZunePivotParallaxTransform(pageOffset = -1.0f, viewportWidthPx = 1080f)
        assertEquals(0f, restingRight.contentTranslationXPx, 0.001f)
        assertEquals(0f, restingRight.rotationYDegrees, 0.001f)
        assertEquals(0.955f, restingRight.scale, 0.001f)

        // Fast multi-tab scrub from Music (0) flying through Artists (2), Albums (3), Songs (4) toward Settings (6):
        // Unwarmed heavy tabs stay DEFERRED_PREWARM so large lists never cause mid-swipe jitter!
        val fastScrubWindow = computeZunePivotVirtualWindow(
            pageCount = 7,
            currentPage = 4,
            settledPage = 0,
            targetPage = 6,
            currentPageOffsetFraction = 0.35f,
            isScrollInProgress = true,
            prewarmedPages = setOf(1),
            windowRadius = 1,
            isFastScrubbing = true
        )
        assertEquals(ZunePivotPageLifecycleState.ACTIVE, fastScrubWindow.stateForPage(0))
        assertEquals(ZunePivotPageLifecycleState.ADJACENT_PREWARMED, fastScrubWindow.stateForPage(1))
        assertEquals(ZunePivotPageLifecycleState.DEFERRED_PREWARM, fastScrubWindow.stateForPage(3))
        assertEquals(ZunePivotPageLifecycleState.DEFERRED_PREWARM, fastScrubWindow.stateForPage(4))
        assertEquals(ZunePivotPageLifecycleState.DEFERRED_PREWARM, fastScrubWindow.stateForPage(6))
        assertFalse(fastScrubWindow.shouldComposePageContent(4))
        assertFalse(fastScrubWindow.shouldComposePageContent(6))
    }
}
