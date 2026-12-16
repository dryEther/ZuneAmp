package com.example

import androidx.compose.foundation.layout.size
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.data.remote.YouTubeVideoResult
import com.example.data.remote.YouTubeVideoSearchState
import com.example.model.PlaybackState
import com.example.model.Track
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class NowPlayingVideoCrashRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun mainActivity_startsAndResumesWithoutCrashing() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.pause().resume().destroy()
    }

    @Test
    fun nowPlayingScreen_transitionsVideoAndImmersiveModesWithoutCrashing() {
        val track = Track(
            id = "trk_video_1",
            ratingKey = "trk_video_1",
            title = "Bohemian Rhapsody",
            artist = "Queen",
            album = "A Night at the Opera",
            durationMs = 355_000L,
            streamUrl = "",
            thumbUrl = "https://example.com/thumb.jpg"
        )
        val videos = listOf(
            YouTubeVideoResult(
                videoId = "fJ9rUzIMcZQ",
                title = "Queen – Bohemian Rhapsody (Official Video Remastered)",
                channelName = "Queen Official",
                durationLabel = "5:59",
                viewCountText = "1.8B views",
                thumbnailUrl = "https://i.ytimg.com/vi/fJ9rUzIMcZQ/hqdefault.jpg",
                relevanceScore = 120,
                isEmbeddable = true,
                viewCount = 1_800_000_000L
            ),
            YouTubeVideoResult(
                videoId = "dQw4w9WgXcQ",
                title = "Bohemian Rhapsody (Live Aid)",
                channelName = "Queen Official",
                durationLabel = "6:05",
                viewCountText = "250M views",
                thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
                relevanceScore = 95,
                isEmbeddable = true,
                viewCount = 250_000_000L
            )
        )
        val videoState = YouTubeVideoSearchState(
            trackKey = "trk_video_1",
            query = "Bohemian Rhapsody Queen official music video",
            isSearching = false,
            results = videos,
            selectedVideoId = "fJ9rUzIMcZQ"
        )

        var resumedPosMs: Long? = null
        var resumedAutoPlay: Boolean? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                NowPlayingScreen(
                    playbackState = PlaybackState(
                        currentTrack = track.copy(bitrate = "FLAC • 96kHz"),
                        queue = listOf(track, track.copy(id = "trk_video_2", ratingKey = "trk_video_2")),
                        queueIndex = 0,
                        isPlaying = true,
                        positionMs = 45_000L,
                        durationMs = track.durationMs
                    ),
                    onCollapse = {},
                    onTogglePlayPause = {},
                    onNext = {},
                    onPrevious = {},
                    onSeekTo = {},
                    onToggleShuffle = {},
                    onToggleRepeat = {},
                    onToggleFavorite = {},
                    onSelectQueueIndex = {},
                    youtubeVideoState = videoState,
                    onResumePlexAfterVideo = { posMs, shouldPlay ->
                        resumedPosMs = posMs
                        resumedAutoPlay = shouldPlay
                    }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 0. Verify Backdrop top-right track counter & compact single bottom row
        composeTestRule.onNodeWithTag("now_playing_backdrop_track_counter").assertIsDisplayed()
        composeTestRule.onNodeWithTag("now_playing_add_to_playlist_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("now_playing_plex_rating_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("now_playing_download_button").assertIsDisplayed()

        // 1. Switch from Backdrop to Video mode -> enters immersive full-screen video directly
        composeTestRule.onNodeWithTag("now_playing_mode_tab_video").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("youtube_immersive_background_layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("youtube_immersive_shorts_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithTag("immersive_shorts_action_rail").assertIsDisplayed()
        composeTestRule.onNodeWithTag("immersive_shorts_metadata").assertIsDisplayed()
        composeTestRule.onNodeWithTag("immersive_shorts_scrubber").assertIsDisplayed()

        // 2. Tap Audio button to return seamlessly to Backdrop preserving exact song progress
        composeTestRule.onNodeWithTag("youtube_resume_song_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("now_playing_interactive_backdrop_stage").assertIsDisplayed()
        org.junit.Assert.assertEquals(45_000L, resumedPosMs)
        org.junit.Assert.assertEquals(true, resumedAutoPlay)
    }

    @Test
    fun nowPlayingScreen_rotationBetweenPortraitAndLandscapeKeepsImmersiveVideoAndProgress() {
        val track = Track(
            id = "trk_rot_1",
            ratingKey = "trk_rot_1",
            title = "Starlight",
            artist = "Muse",
            album = "Black Holes and Revelations",
            durationMs = 240_000L,
            streamUrl = "",
            thumbUrl = "https://example.com/starlight.jpg"
        )
        val videoState = YouTubeVideoSearchState(
            trackKey = "trk_rot_1",
            query = "Starlight Muse official music video",
            isSearching = false,
            results = listOf(
                YouTubeVideoResult(
                    videoId = "Pgum6OT_VH8",
                    title = "Muse - Starlight [Official Music Video]",
                    channelName = "Muse",
                    durationLabel = "4:04",
                    viewCountText = "210M views",
                    thumbnailUrl = "https://i.ytimg.com/vi/Pgum6OT_VH8/hqdefault.jpg",
                    relevanceScore = 115,
                    isEmbeddable = true,
                    viewCount = 210_000_000L
                )
            ),
            selectedVideoId = "Pgum6OT_VH8"
        )

        val isLandscapeState = androidx.compose.runtime.mutableStateOf(false)
        val modeState = androidx.compose.runtime.mutableStateOf(com.example.ui.screens.ZuneNowPlayingMode.BACKDROP)
        var resumedPosMs: Long? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                val isLandscape = isLandscapeState.value
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier.size(
                        width = if (isLandscape) 800.dp else 411.dp,
                        height = if (isLandscape) 390.dp else 820.dp
                    )
                ) {
                    NowPlayingScreen(
                        playbackState = PlaybackState(
                            currentTrack = track,
                            queue = listOf(track),
                            queueIndex = 0,
                            isPlaying = true,
                            positionMs = 83_000L,
                            durationMs = track.durationMs
                        ),
                        onCollapse = {},
                        onTogglePlayPause = {},
                        onNext = {},
                        onPrevious = {},
                        onSeekTo = {},
                        onToggleShuffle = {},
                        onToggleRepeat = {},
                        onToggleFavorite = {},
                        onSelectQueueIndex = {},
                        youtubeVideoState = videoState,
                        selectedMode = modeState.value,
                        onSelectedModeChange = { modeState.value = it },
                        onResumePlexAfterVideo = { posMs, _ -> resumedPosMs = posMs }
                    )
                }
            }
        }

        // Enter immersive video mode in portrait
        composeTestRule.onNodeWithTag("now_playing_mode_tab_video").performClick()
        composeTestRule.waitForIdle()
        org.junit.Assert.assertEquals(com.example.ui.screens.ZuneNowPlayingMode.VIDEO, modeState.value)
        composeTestRule.onNodeWithTag("youtube_immersive_background_layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("youtube_immersive_shorts_overlay").assertIsDisplayed()

        // Rotate to landscape -> must remain in immersive video mode without falling back to audio
        composeTestRule.runOnUiThread { isLandscapeState.value = true }
        composeTestRule.waitForIdle()
        org.junit.Assert.assertEquals(com.example.ui.screens.ZuneNowPlayingMode.VIDEO, modeState.value)
        composeTestRule.onNodeWithTag("youtube_immersive_background_layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("youtube_immersive_shorts_overlay").assertIsDisplayed()
        org.junit.Assert.assertNull("Rotating to landscape must not trigger audio fallback", resumedPosMs)

        // Rotate back to portrait -> still in immersive video mode
        composeTestRule.runOnUiThread { isLandscapeState.value = false }
        composeTestRule.waitForIdle()
        org.junit.Assert.assertEquals(com.example.ui.screens.ZuneNowPlayingMode.VIDEO, modeState.value)
        composeTestRule.onNodeWithTag("youtube_immersive_background_layer").assertIsDisplayed()

        // Return to audio -> preserves 83_000L progress
        composeTestRule.onNodeWithTag("youtube_resume_song_button").performClick()
        composeTestRule.waitForIdle()
        org.junit.Assert.assertEquals(com.example.ui.screens.ZuneNowPlayingMode.BACKDROP, modeState.value)
        org.junit.Assert.assertEquals(83_000L, resumedPosMs)
    }

    @Test
    fun mainActivity_handlesOrientationConfigChangesInPlace() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val info = app.packageManager.getActivityInfo(
            android.content.ComponentName(app, MainActivity::class.java),
            0
        )
        val requiredFlags = android.content.pm.ActivityInfo.CONFIG_ORIENTATION or
            android.content.pm.ActivityInfo.CONFIG_SCREEN_SIZE
        org.junit.Assert.assertEquals(
            "MainActivity must declare orientation|screenSize configChanges so video survives rotation",
            requiredFlags,
            info.configChanges and requiredFlags
        )
    }

    @Test
    fun systemMediaSessionController_audioFocusServiceHandoffDoesNotPauseFirstClickPlayback() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        var pauseInvocations = 0
        val controller = com.example.data.player.SystemMediaSessionController(
            context = app,
            onPlayPauseToggle = {},
            onPlay = {},
            onPause = { pauseInvocations += 1 },
            onSkipNext = {},
            onSkipPrevious = {},
            onSeekTo = {},
            onToggleShuffle = {},
            onToggleRepeat = {},
            onToggleFavorite = {},
            onStopPlayback = {},
            onDuckVolume = {}
        )

        // 1. Simulate first song click: focus requested via fallback AudioManager BEFORE service attaches
        val initialGranted = controller.requestAudioFocus()
        org.junit.Assert.assertTrue("Initial fallback focus request should succeed", initialGranted)

        // 2. Service attaches milliseconds later and loadAndStart() requests focus again
        val serviceController = Robolectric.buildService(com.example.data.player.ZuneMediaSessionService::class.java)
        val service = serviceController.create().get()
        com.example.data.player.SystemMediaSessionController.attachMediaService(service)
        try {
            val handoffGranted = controller.requestAudioFocus()
            org.junit.Assert.assertTrue("Service focus handoff should succeed", handoffGranted)
            org.junit.Assert.assertEquals(
                "Handing off audio focus from fallback AudioManager to ZuneMediaSessionService must never pause playback",
                0,
                pauseInvocations
            )
            org.junit.Assert.assertTrue(
                "Controller snapshot must reflect granted audio focus after service handoff",
                controller.sessionSnapshot.value.hasAudioFocus
            )
        } finally {
            com.example.data.player.SystemMediaSessionController.detachMediaService(service)
            serviceController.destroy()
            controller.release()
        }
    }

    @Test
    fun musicPlayerManager_syncExternalVideoPositionAndResumePreservesTimestamp() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val manager = com.example.data.player.MusicPlayerManager(app)
        try {
            val track = Track(
                id = "trk_sync_1",
                ratingKey = "trk_sync_1",
                title = "Clocks",
                artist = "Coldplay",
                album = "A Rush of Blood to the Head",
                durationMs = 307_000L,
                streamUrl = ""
            )

            manager.playTrack(track, listOf(track))
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            manager.pauseAndReleaseCodecsForVideo()
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // Video advances to 1:52 (112_000ms)
            manager.syncExternalVideoPosition(112_000L)
            org.junit.Assert.assertEquals(112_000L, manager.playbackState.value.positionMs)

            // Returning to audio resumes from 112_000ms without resetting to 0
            manager.resumeFromVideoAfterCodecRelease(resumePositionMs = 112_000L, autoPlay = true)
            org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            org.junit.Assert.assertFalse(manager.isCodecsSuspendedForVideo)
            org.junit.Assert.assertEquals(112_000L, manager.playbackState.value.positionMs)
            org.junit.Assert.assertEquals(307_000L, manager.playbackState.value.durationMs)
        } finally {
            manager.release()
        }
    }

    @Test
    fun buildAdaptiveCandidateUrls_withOffsetPreservesOffsetAndExcludesZeroStartDirectUrls() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val manager = com.example.data.player.MusicPlayerManager(app)
        try {
            val track = Track(
                id = "trk_offset_1",
                ratingKey = "trk_offset_1",
                title = "Paranoid Android",
                artist = "Radiohead",
                album = "OK Computer",
                durationMs = 300_000L,
                streamUrl = "https://plex.example.com:32400/library/parts/777/1700000/file.flac?X-Plex-Token=tok"
            )
            val primaryWithOffset =
                "https://plex.example.com:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2Ftrk_offset_1&directPlay=0&directStream=0&maxAudioBitrate=192&offset=120&X-Plex-Token=tok"

            val candidates = manager.buildAdaptiveCandidateUrls(track, primaryWithOffset)
            org.junit.Assert.assertTrue("Should generate offset-preserving transcode failover candidates", candidates.isNotEmpty())
            for (candidate in candidates) {
                org.junit.Assert.assertFalse(
                    "Offset failover must never fall back to a 0:00 /library/parts/ direct stream: $candidate",
                    candidate.contains("/library/parts/", ignoreCase = true)
                )
                org.junit.Assert.assertFalse(
                    "Offset failover must never include directPlay=1 or directStream=1 URLs: $candidate",
                    candidate.contains("directPlay=1", ignoreCase = true) ||
                        candidate.contains("directStream=1", ignoreCase = true)
                )
                org.junit.Assert.assertTrue(
                    "Every offset failover candidate must preserve offset=120: $candidate",
                    candidate.contains("offset=120", ignoreCase = true)
                )
            }
        } finally {
            manager.release()
        }
    }

    @Test
    fun unifiedFavoritesAndRatings_fourStarsOrHigherMarksFavorite() {
        org.junit.Assert.assertFalse(com.example.model.PlexRating.isFavoriteRating(0f))
        org.junit.Assert.assertFalse(com.example.model.PlexRating.isFavoriteRating(7f)) // 3.5★
        org.junit.Assert.assertTrue(com.example.model.PlexRating.isFavoriteRating(8f))  // 4.0★
        org.junit.Assert.assertTrue(com.example.model.PlexRating.isFavoriteRating(10f)) // 5.0★

        org.junit.Assert.assertEquals(
            10f,
            com.example.model.PlexRating.toggleFavoriteRating(currentPlexRating = 0f, currentIsFavorite = false),
            0.001f
        )
        org.junit.Assert.assertEquals(
            0f,
            com.example.model.PlexRating.toggleFavoriteRating(currentPlexRating = 8f, currentIsFavorite = true),
            0.001f
        )
    }

    @Test
    fun safeTerminatedWebViewClient_alwaysAbsorbsRenderProcessGone() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val container = android.widget.FrameLayout(context)
        val webView = android.webkit.WebView(context)
        container.addView(webView)

        val handled = com.example.ui.components.SafeTerminatedWebViewClient.onRenderProcessGone(
            view = webView,
            detail = null
        )

        org.junit.Assert.assertTrue(
            "Teardown WebViewClient must return true so Chromium AwBrowserTerminator never kills the app",
            handled
        )
        org.junit.Assert.assertEquals(0, container.childCount)
    }

    @Test
    fun nowPlayingSurfaceViews_drawDirectlyWithoutNestedRenderNodeOrHardwareFboLayer() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val lightingView = com.example.ui.screens.ZuneBackdropLightingSurfaceView(app)
        val atmosphereView = com.example.ui.components.AtmosphereSurfaceView(app).apply {
            atmosphere = com.example.model.AtmosphereType.RAINING
        }

        org.junit.Assert.assertEquals(android.view.View.LAYER_TYPE_NONE, lightingView.layerType)
        org.junit.Assert.assertTrue(lightingView.usesDirectHardwareCanvas)
        org.junit.Assert.assertEquals(android.view.View.LAYER_TYPE_NONE, atmosphereView.layerType)
        org.junit.Assert.assertTrue(atmosphereView.usesDirectHardwareCanvas)

        // Verify direct canvas drawing succeeds across 0x0 and high-DPI phone viewport sizes
        val emptyBmp = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        lightingView.layout(0, 0, 0, 0)
        lightingView.draw(android.graphics.Canvas(emptyBmp))

        val phoneBmp = android.graphics.Bitmap.createBitmap(1080, 2400, android.graphics.Bitmap.Config.ARGB_8888)
        val phoneCanvas = android.graphics.Canvas(phoneBmp)
        lightingView.layout(0, 0, 1080, 2400)
        lightingView.draw(phoneCanvas)
        atmosphereView.layout(0, 0, 1080, 2400)
        atmosphereView.draw(phoneCanvas)

        emptyBmp.recycle()
        phoneBmp.recycle()
    }

    @Test
    fun musicPlayerManager_pauseAndReleaseCodecsForVideo_preservesPositionAndTrackForResume() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val manager = com.example.data.player.MusicPlayerManager(app)
        val track = Track(
            id = "trk_codec_1",
            ratingKey = "trk_codec_1",
            title = "Time",
            artist = "Pink Floyd",
            album = "The Dark Side of the Moon",
            durationMs = 413_000L,
            streamUrl = ""
        )

        manager.playTrack(track, listOf(track))
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        manager.seekTo(62_500L)
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        manager.pauseAndReleaseCodecsForVideo()
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        org.junit.Assert.assertTrue(
            "pauseAndReleaseCodecsForVideo should flag codecs as suspended for video",
            manager.isCodecsSuspendedForVideo
        )
        org.junit.Assert.assertFalse(
            "Plex audio must be paused after releasing codecs for video",
            manager.playbackState.value.isPlaying
        )
        org.junit.Assert.assertEquals(
            "Current track must stay preserved across video handoff",
            "trk_codec_1",
            manager.playbackState.value.currentTrack?.id
        )
        org.junit.Assert.assertEquals(
            "Playback timestamp must stay preserved across video handoff",
            62_500L,
            manager.playbackState.value.positionMs
        )

        manager.resumeFromVideoAfterCodecRelease()
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        org.junit.Assert.assertFalse(
            "Resuming audio after video must clear codecsSuspendedForVideo",
            manager.isCodecsSuspendedForVideo
        )

        manager.release()
    }

    @Test
    fun defensiveBackdropBitmapDecoding_handlesNullCorruptRecycledAndEmptyFilesSafely() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()

        // 1. Null, empty, and corrupt byte payloads must safely return null instead of throwing
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneThemeColorController.decodeSampledBitmap(null, targetDim = 64)
        )
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneThemeColorController.decodeSampledBitmap(ByteArray(0), targetDim = 64)
        )
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneThemeColorController.decodeSampledBitmap(
                "<html><body>502 Bad Gateway</body></html>".toByteArray(),
                targetDim = 64
            )
        )

        // 2. Missing, empty, and corrupt disk files must safely return null without OOM or IO crash
        val missingFile = java.io.File(app.cacheDir, "nonexistent_backdrop_test.jpg")
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneThemeColorController.decodeSampledBitmapFromFile(missingFile, targetDim = 64)
        )
        val emptyFile = java.io.File(app.cacheDir, "empty_backdrop_test.jpg").apply {
            writeBytes(ByteArray(0))
        }
        val corruptFile = java.io.File(app.cacheDir, "corrupt_backdrop_test.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00, 0x01, 0x02))
        }
        try {
            org.junit.Assert.assertNull(
                com.example.ui.theme.ZuneThemeColorController.decodeSampledBitmapFromFile(emptyFile, targetDim = 64)
            )
            org.junit.Assert.assertNull(
                com.example.ui.theme.ZuneThemeColorController.decodeSampledBitmapFromFile(corruptFile, targetDim = 64)
            )
        } finally {
            emptyFile.delete()
            corruptFile.delete()
        }

        // 3. Recycled bitmaps & null drawables must safely return null across all extractors
        val recycled = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        recycled.recycle()
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneArtworkColorExtractor.createBlurredBackdropImageBitmap(recycled)
        )
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneArtworkColorExtractor.extractPaletteFromBitmap(recycled, "test")
        )
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneArtworkColorExtractor.extractArtistGradientPaletteFromBitmap(recycled, "Artist")
        )
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneArtworkColorExtractor.drawableToSampledBitmap(null)
        )
        org.junit.Assert.assertNull(
            com.example.ui.theme.ZuneArtworkColorExtractor.extractArtistGradientPaletteFromDrawable(null)
        )
    }

    @Test
    fun plexSessionParameters_guardAgainstNullBlankOpaqueUrisAndControlChars() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val manager = com.example.data.player.MusicPlayerManager(app)
        try {
            // Blank/null/special scope tags produce valid ASCII session identifiers
            val baseSession = manager.allocateScopedPlexSessionId(null)
            org.junit.Assert.assertTrue(baseSession.isNotBlank())
            val sanitizedScopeSession = manager.allocateScopedPlexSessionId("play\r\n&bad=1")
            org.junit.Assert.assertFalse(sanitizedScopeSession.contains("\n"))
            org.junit.Assert.assertFalse(sanitizedScopeSession.contains("&"))

            // Opaque URIs & blank keys must never throw UnsupportedOperationException
            val opaqueTrack = Track(
                id = "",
                ratingKey = "",
                title = "Malformed",
                artist = "Unknown",
                album = "Unknown",
                durationMs = 100_000L,
                streamUrl = "opaque:not-hierarchical"
            )
            org.junit.Assert.assertNull(manager.buildPlexOggTranscodeUrl(opaqueTrack))
            org.junit.Assert.assertNull(manager.buildUniversalTranscodeUrl(opaqueTrack))
            org.junit.Assert.assertEquals("", manager.withFreshTranscodeSession("", "play"))
            org.junit.Assert.assertEquals("", manager.fixTranscodeUrl(""))

            // PlexAudioCacheManager null/literal-"null"/opaque-URI guards
            org.junit.Assert.assertNull(
                com.example.data.player.PlexAudioCacheManager.buildPlexTranscodeStopUrl(null)
            )
            org.junit.Assert.assertNull(
                com.example.data.player.PlexAudioCacheManager.buildPlexTranscodeStopUrl(
                    "https://plex.local:32400/music/:/transcode/universal/start.mp3?session=null"
                )
            )
            val opaqueUri = android.net.Uri.parse("mailto:test@example.com")
            org.junit.Assert.assertNull(
                com.example.data.player.PlexAudioCacheManager.safeUriQueryParameter(opaqueUri, "X-Plex-Token")
            )
            org.junit.Assert.assertEquals(
                "Android",
                com.example.data.player.PlexAudioCacheManager.sanitizeHeaderValue("null", "Android")
            )
        } finally {
            manager.release()
        }
    }

    @Test
    fun nowPlayingScreen_opensSafelyWithMissingMetadataOutOfBoundsQueueAndCorruptBackdropUrl() {
        val sparseTrack = Track(
            id = "trk_sparse",
            ratingKey = "",
            title = "",
            artist = "",
            album = "",
            durationMs = 0L,
            streamUrl = "opaque:bad-url",
            thumbUrl = "not-a-valid-url",
            artistThumbUrl = ""
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                NowPlayingScreen(
                    playbackState = PlaybackState(
                        currentTrack = sparseTrack,
                        queue = listOf(sparseTrack),
                        queueIndex = -5, // Out-of-bounds negative index must clamp safely
                        isPlaying = false,
                        positionMs = 0L,
                        durationMs = 0L
                    ),
                    artistBackdropUrl = null,
                    onCollapse = {},
                    onTogglePlayPause = {},
                    onNext = {},
                    onPrevious = {},
                    onSeekTo = {},
                    onToggleShuffle = {},
                    onToggleRepeat = {},
                    onToggleFavorite = {},
                    onSelectQueueIndex = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("now_playing_root_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("now_playing_backdrop_track_counter").assertIsDisplayed()
    }

    @Test
    fun backdropAndAtmosphereViews_handlePreAttachUpdatesNaNTouchAndReleaseSafely() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val lightingView = com.example.ui.screens.ZuneBackdropLightingSurfaceView(app)
        val atmosphereView = com.example.ui.components.AtmosphereSurfaceView(app)

        // Pre-attach updates and non-finite touch values must not schedule loops or throw
        lightingView.isPlaying = true
        lightingView.handleBackdropTouchDown(Float.NaN, Float.POSITIVE_INFINITY)
        lightingView.handleBackdropTouchMove(Float.NEGATIVE_INFINITY, 0.5f)
        lightingView.triggerAmbientPulse(Float.NaN, 0.4f)
        org.junit.Assert.assertFalse(lightingView.isDriftLoopScheduled)
        lightingView.releaseSurfaceResources()

        atmosphereView.atmosphere = com.example.model.AtmosphereType.RAINING
        atmosphereView.isTransitioning = true
        atmosphereView.stopRenderLoop()
    }
}

