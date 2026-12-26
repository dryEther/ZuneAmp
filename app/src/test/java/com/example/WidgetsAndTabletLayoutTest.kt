package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PlaybackSettingsStorage
import com.example.model.AppSkinMode
import com.example.model.ParametricEqConfig
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.Track
import com.example.ui.components.DockDisplayWakeLockPolicy
import com.example.ui.components.SettingsWidgetsAndDisplayCard
import com.example.ui.components.TabletNowPlayingSidePane
import com.example.ui.components.ZuneAdaptiveLayoutInfo
import com.example.ui.theme.MyApplicationTheme
import com.example.widget.ZuneWidgetBackdropRenderer
import com.example.widget.ZuneWidgetRemoteViewsBuilder
import com.example.widget.ZuneWidgetSnapshot
import com.example.widget.ZuneWidgetStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetsAndTabletLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ZuneWidgetStateStore.resetCachesForTest()
        context.getSharedPreferences(ZuneWidgetStateStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun sampleTrack(
        id: String = "t1",
        title: String = "Midnight Telemetry",
        artist: String = "Metro Ensemble",
        album: String = "Obsidian Sessions",
        favorite: Boolean = false
    ) = Track(
        id = id,
        ratingKey = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = 240_000L,
        streamUrl = "https://plex.local:32400/library/parts/1/file.flac?X-Plex-Token=SECRET_TOKEN_123",
        thumbUrl = "https://plex.local:32400/library/metadata/1/thumb?X-Plex-Token=SECRET_TOKEN_123",
        isFavorite = favorite
    )

    private fun createVibrantSampleArtwork(): Bitmap {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h)
        val leftColor = Color.rgb(20, 180, 230) // Vivid cyan-teal
        val rightColor = Color.rgb(245, 50, 110) // Vivid magenta-coral
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = if (x < w / 2) leftColor else rightColor
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    @Test
    fun `playback settings storage persists widget, dock wake lock, and tablet side pane preferences`() {
        val storage = PlaybackSettingsStorage(context)
        val defaults = storage.getSettings()
        assertTrue(defaults.keepScreenOnDockMode)
        assertTrue(defaults.tabletPersistentNowPlayingPaneEnabled)
        assertTrue(defaults.widgetShowAudioModeBadge)
        assertTrue(defaults.widgetShowCarModeAction)

        val custom = defaults.copy(
            keepScreenOnDockMode = false,
            tabletPersistentNowPlayingPaneEnabled = false,
            widgetShowAudioModeBadge = false,
            widgetShowCarModeAction = false
        )
        storage.saveSettings(custom)

        val reloaded = storage.getSettings()
        assertFalse(reloaded.keepScreenOnDockMode)
        assertFalse(reloaded.tabletPersistentNowPlayingPaneEnabled)
        assertFalse(reloaded.widgetShowAudioModeBadge)
        assertFalse(reloaded.widgetShowCarModeAction)
    }

    @Test
    fun `widget audio mode badge resolves priority across bit perfect, zune effect, peq, and direct`() {
        val base = PlaybackSettings()
        assertEquals("DIRECT PLAY", ZuneWidgetStateStore.resolveAudioModeBadge(base))
        assertEquals(
            "8-BAND PEQ",
            ZuneWidgetStateStore.resolveAudioModeBadge(
                base.withParametricEq(ParametricEqConfig(enabled = true))
            )
        )
        assertEquals(
            "ZUNE FX",
            ZuneWidgetStateStore.resolveAudioModeBadge(base.withZuneEffectLevel(1))
        )
        assertEquals(
            "ZUNE FX +",
            ZuneWidgetStateStore.resolveAudioModeBadge(base.withZuneEffectLevel(2))
        )
        assertEquals(
            "BIT-PERFECT",
            ZuneWidgetStateStore.resolveAudioModeBadge(base.withBitPerfectStreaming(true))
        )
        assertEquals(
            "BIT-PERFECT",
            ZuneWidgetStateStore.resolveAudioModeBadge(
                base.copy(usbDacSupportEnabled = true, usbDacAutoBitPerfect = true),
                isUsbDacConnected = true
            )
        )
    }

    @Test
    fun `widget state store saves display metadata, quantized progress, and tile artwork without leaking plex tokens`() {
        val track = sampleTrack(favorite = true)
        val state = PlaybackState(
            currentTrack = track,
            isPlaying = true,
            positionMs = 120_000L,
            durationMs = 240_000L,
            queue = listOf(track, sampleTrack(id = "t2", title = "Velvet Panorama")),
            queueIndex = 0
        )
        val settings = PlaybackSettings(
            activeSkinMode = AppSkinMode.DUNE_ARRAKIS,
            widgetShowAudioModeBadge = true,
            widgetShowCarModeAction = true
        ).withZuneEffectLevel(2)

        val bitmap = createVibrantSampleArtwork()
        ZuneWidgetStateStore.updateFromPlayback(
            context = context,
            playbackState = state,
            settings = settings,
            artworkBitmap = bitmap
        )

        val loaded = ZuneWidgetStateStore.loadSnapshot(context)
        assertTrue(loaded.hasTrack)
        assertEquals("Midnight Telemetry", loaded.title)
        assertEquals("Metro Ensemble", loaded.artist)
        assertEquals("Obsidian Sessions", loaded.album)
        assertTrue(loaded.isPlaying)
        assertTrue(loaded.isFavorite)
        assertEquals("ZUNE FX +", loaded.audioModeBadge)
        assertEquals("1/2", loaded.queueSummary)
        assertTrue(loaded.skinIsDune)
        assertEquals(0.5f, loaded.progressFraction, 0.001f)
        assertNotNull(ZuneWidgetStateStore.loadArtworkBitmap(context))

        // Quantization smooths tiny millisecond updates to 5% increments
        assertEquals(0.0f, ZuneWidgetStateStore.quantizeProgress(0L, 200_000L), 0.001f)
        assertEquals(0.25f, ZuneWidgetStateStore.quantizeProgress(52_000L, 200_000L), 0.001f)
        assertEquals(1.0f, ZuneWidgetStateStore.quantizeProgress(250_000L, 200_000L), 0.001f)

        // Verify no Plex credentials or stream URLs are persisted in widget preferences
        val rawEntries = context.getSharedPreferences(ZuneWidgetStateStore.PREFS_NAME, Context.MODE_PRIVATE).all
        val serializedValues = rawEntries.values.joinToString("|")
        assertFalse(serializedValues.contains("SECRET_TOKEN_123"))
        assertFalse(serializedValues.contains("X-Plex-Token"))

        // Idle playback clears cached artwork file
        ZuneWidgetStateStore.updateFromPlayback(
            context = context,
            playbackState = PlaybackState(currentTrack = null),
            settings = settings,
            artworkBitmap = null
        )
        assertNull(ZuneWidgetStateStore.loadArtworkBitmap(context))
    }

    @Test
    fun `zune widget backdrop renderer extracts dynamic artwork palette and renders compact, expanded, and tile bitmaps`() {
        val defaultZune = ZuneWidgetBackdropRenderer.extractAmbientPalette(null, skinIsDune = false)
        val defaultDune = ZuneWidgetBackdropRenderer.extractAmbientPalette(null, skinIsDune = true)
        assertNotEquals(defaultZune.primaryGlow, defaultDune.primaryGlow)

        val vibrantArt = createVibrantSampleArtwork()
        val extracted = ZuneWidgetBackdropRenderer.extractAmbientPalette(vibrantArt, skinIsDune = false)
        assertNotEquals(extracted.primaryGlow, extracted.secondaryGlow)

        val activeSnapshot = ZuneWidgetSnapshot(
            hasTrack = true,
            title = "Neon Horizon",
            artist = "Seattle Sound Foundry",
            album = "Late Night Sessions",
            isPlaying = true,
            isFavorite = true,
            audioModeBadge = "ZUNE FX",
            progressFraction = 0.65f
        )

        val compactBackdrop = ZuneWidgetBackdropRenderer.renderCompactBackdrop(activeSnapshot, vibrantArt)
        assertEquals(680, compactBackdrop.width)
        assertEquals(160, compactBackdrop.height)
        assertTrue(Color.alpha(compactBackdrop.getPixel(340, 80)) > 200)

        val expandedBackdrop = ZuneWidgetBackdropRenderer.renderExpandedBackdrop(
            activeSnapshot.copy(skinIsDune = true),
            vibrantArt
        )
        assertEquals(680, expandedBackdrop.width)
        assertEquals(340, expandedBackdrop.height)
        assertTrue(Color.alpha(expandedBackdrop.getPixel(340, 170)) > 200)

        val tileArtwork = ZuneWidgetBackdropRenderer.createZuneTileArtwork(vibrantArt, targetPx = 256)
        assertEquals(256, tileArtwork.width)
        assertEquals(256, tileArtwork.height)
    }

    @Test
    fun `compact and expanded remote views apply zune metro lowercase typography, backdrop, and visibility toggles`() {
        val vibrantArt = createVibrantSampleArtwork()
        val activeSnapshot = ZuneWidgetSnapshot(
            hasTrack = true,
            title = "Neon Horizon",
            artist = "Seattle Sound Foundry",
            album = "Late Night Sessions",
            isPlaying = true,
            isFavorite = true,
            audioModeBadge = "BIT-PERFECT",
            queueSummary = "3/12",
            showAudioModeBadge = true,
            showCarModeAction = true,
            progressFraction = 0.45f
        )

        val compactViews = ZuneWidgetRemoteViewsBuilder.buildCompactViews(context, activeSnapshot, vibrantArt)
        val compactRoot = compactViews.apply(context, FrameLayout(context))
        assertNotNull(compactRoot.findViewById<ImageView>(R.id.widget_backdrop).drawable)
        assertEquals("now playing", compactRoot.findViewById<TextView>(R.id.widget_pivot_label).text.toString())
        assertEquals("Neon Horizon", compactRoot.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals("seattle sound foundry", compactRoot.findViewById<TextView>(R.id.widget_artist).text.toString())
        assertEquals(View.VISIBLE, compactRoot.findViewById<ImageButton>(R.id.widget_btn_car_mode).visibility)

        val pausedCompactViews = ZuneWidgetRemoteViewsBuilder.buildCompactViews(
            context,
            activeSnapshot.copy(isPlaying = false, showCarModeAction = false)
        )
        val pausedCompactRoot = pausedCompactViews.apply(context, FrameLayout(context))
        assertEquals("paused", pausedCompactRoot.findViewById<TextView>(R.id.widget_pivot_label).text.toString())
        assertEquals(View.GONE, pausedCompactRoot.findViewById<ImageButton>(R.id.widget_btn_car_mode).visibility)

        val expandedViews = ZuneWidgetRemoteViewsBuilder.buildExpandedViews(context, activeSnapshot, vibrantArt)
        val expandedRoot = expandedViews.apply(context, FrameLayout(context))
        assertNotNull(expandedRoot.findViewById<ImageView>(R.id.widget_backdrop).drawable)
        assertEquals("now playing", expandedRoot.findViewById<TextView>(R.id.widget_pivot_label).text.toString())
        assertEquals("Neon Horizon", expandedRoot.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals("seattle sound foundry", expandedRoot.findViewById<TextView>(R.id.widget_artist).text.toString())
        assertEquals("Late Night Sessions", expandedRoot.findViewById<TextView>(R.id.widget_album).text.toString())
        assertEquals("BIT-PERFECT", expandedRoot.findViewById<TextView>(R.id.widget_audio_badge).text.toString())
        assertEquals("3/12", expandedRoot.findViewById<TextView>(R.id.widget_queue_summary).text.toString())
        assertEquals(View.VISIBLE, expandedRoot.findViewById<TextView>(R.id.widget_audio_badge).visibility)

        val hiddenExpandedViews = ZuneWidgetRemoteViewsBuilder.buildExpandedViews(
            context,
            activeSnapshot.copy(hasTrack = false, showAudioModeBadge = false, showCarModeAction = false)
        )
        val hiddenExpandedRoot = hiddenExpandedViews.apply(context, FrameLayout(context))
        assertEquals("zuneamp", hiddenExpandedRoot.findViewById<TextView>(R.id.widget_pivot_label).text.toString())
        assertEquals(View.GONE, hiddenExpandedRoot.findViewById<TextView>(R.id.widget_audio_badge).visibility)
        assertEquals(View.GONE, hiddenExpandedRoot.findViewById<ImageButton>(R.id.widget_btn_car_mode).visibility)
    }

    @Test
    fun `widget launch intent encodes car mode and now playing deep links`() {
        val carIntent = ZuneWidgetStateStore.buildLaunchMainActivityIntent(
            context = context,
            launchMode = ZuneWidgetStateStore.LAUNCH_MODE_CAR_MODE
        )
        assertEquals(
            ZuneWidgetStateStore.LAUNCH_MODE_CAR_MODE,
            carIntent.getStringExtra(ZuneWidgetStateStore.EXTRA_WIDGET_LAUNCH_MODE)
        )
        assertFalse(carIntent.getBooleanExtra(ZuneWidgetStateStore.EXTRA_WIDGET_AUTO_PLAY, false))

        val autoPlayIntent = ZuneWidgetStateStore.buildLaunchMainActivityIntent(
            context = context,
            launchMode = ZuneWidgetStateStore.LAUNCH_MODE_NOW_PLAYING,
            autoPlay = true
        )
        assertEquals(
            ZuneWidgetStateStore.LAUNCH_MODE_NOW_PLAYING,
            autoPlayIntent.getStringExtra(ZuneWidgetStateStore.EXTRA_WIDGET_LAUNCH_MODE)
        )
        assertTrue(autoPlayIntent.getBooleanExtra(ZuneWidgetStateStore.EXTRA_WIDGET_AUTO_PLAY, false))
    }

    @Test
    fun `adaptive layout metrics enable persistent side pane only on expanded tablets when permitted`() {
        val phone = ZuneAdaptiveLayoutInfo.fromDimensionsDp(widthDp = 390f, heightDp = 844f)
        assertFalse(phone.usePersistentNowPlayingPane)
        assertFalse(
            phone.shouldShowPersistentNowPlayingPane(
                isNowPlayingExpanded = false,
                isTwoPaneListDetailVisible = false,
                settingEnabled = true
            )
        )

        val foldable = ZuneAdaptiveLayoutInfo.fromDimensionsDp(widthDp = 700f, heightDp = 800f)
        assertFalse(foldable.usePersistentNowPlayingPane)

        val tablet = ZuneAdaptiveLayoutInfo.fromDimensionsDp(widthDp = 1024f, heightDp = 768f)
        assertTrue(tablet.usePersistentNowPlayingPane)
        assertEquals(320f, tablet.persistentSidePaneWidthDp)
        assertTrue(
            tablet.shouldShowPersistentNowPlayingPane(
                isNowPlayingExpanded = false,
                isTwoPaneListDetailVisible = false,
                settingEnabled = true
            )
        )
        assertFalse(
            tablet.shouldShowPersistentNowPlayingPane(
                isNowPlayingExpanded = true,
                isTwoPaneListDetailVisible = false,
                settingEnabled = true
            )
        )
        assertFalse(
            tablet.shouldShowPersistentNowPlayingPane(
                isNowPlayingExpanded = false,
                isTwoPaneListDetailVisible = true,
                settingEnabled = true
            )
        )
        assertFalse(
            tablet.shouldShowPersistentNowPlayingPane(
                isNowPlayingExpanded = false,
                isTwoPaneListDetailVisible = false,
                settingEnabled = false
            )
        )
    }

    @Test
    fun `dock display wake lock policy respects dock mode, car mode, video mode, and user toggles`() {
        assertTrue(
            DockDisplayWakeLockPolicy.shouldKeepDisplayAwake(
                keepScreenOnNowPlaying = false,
                keepScreenOnDockMode = true,
                isCarModeActive = false,
                isDockLayout = true,
                isVideoModeActive = false
            )
        )
        assertTrue(
            DockDisplayWakeLockPolicy.shouldKeepDisplayAwake(
                keepScreenOnNowPlaying = false,
                keepScreenOnDockMode = true,
                isCarModeActive = true,
                isDockLayout = false,
                isVideoModeActive = false
            )
        )
        assertFalse(
            DockDisplayWakeLockPolicy.shouldKeepDisplayAwake(
                keepScreenOnNowPlaying = false,
                keepScreenOnDockMode = false,
                isCarModeActive = true,
                isDockLayout = true,
                isVideoModeActive = false
            )
        )
        assertTrue(
            DockDisplayWakeLockPolicy.shouldKeepDisplayAwake(
                keepScreenOnNowPlaying = false,
                keepScreenOnDockMode = false,
                isCarModeActive = false,
                isDockLayout = false,
                isVideoModeActive = true
            )
        )
        assertTrue(
            DockDisplayWakeLockPolicy.shouldKeepDisplayAwake(
                keepScreenOnNowPlaying = true,
                keepScreenOnDockMode = false,
                isCarModeActive = false,
                isDockLayout = false,
                isVideoModeActive = false
            )
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w1024dp-h768dp")
    fun `tablet persistent now playing side pane renders empty state and active playback controls`() {
        var shuffleLibraryClicks = 0
        var playPauseClicks = 0
        var carModeClicks = 0
        var expandClicks = 0
        var selectedQueueIdx = -1

        val t1 = sampleTrack(id = "t1", title = "Midnight Telemetry", artist = "Metro Ensemble")
        val t2 = sampleTrack(id = "t2", title = "Velvet Panorama", artist = "Metro Skyline")
        var state by mutableStateOf(PlaybackState(currentTrack = null))

        composeRule.setContent {
            MyApplicationTheme {
                TabletNowPlayingSidePane(
                    playbackState = state,
                    playbackSettings = PlaybackSettings().withZuneEffectLevel(1),
                    hasLibraryTracks = true,
                    onTogglePlayPause = { playPauseClicks++ },
                    onSkipPrevious = {},
                    onSkipNext = {},
                    onSeekTo = {},
                    onToggleFavorite = {},
                    onToggleShuffle = {},
                    onSkipToQueueIndex = { selectedQueueIdx = it },
                    onExpandNowPlaying = { expandClicks++ },
                    onLaunchCarMode = { carModeClicks++ },
                    onShuffleLibrary = { shuffleLibraryClicks++ }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tablet_side_pane_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("tablet_side_pane_shuffle_library_btn").performClick()
        assertEquals(1, shuffleLibraryClicks)

        // Transition to active playback with Up Next queue
        state = PlaybackState(
            currentTrack = t1,
            isPlaying = true,
            positionMs = 45_000L,
            durationMs = 240_000L,
            queue = listOf(t1, t2),
            queueIndex = 0
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tablet_side_pane_track_title").assertIsDisplayed()
        composeRule.onNodeWithText("Midnight Telemetry").assertIsDisplayed()
        composeRule.onNodeWithText("ZUNE FX").assertIsDisplayed()
        composeRule.onNodeWithTag("tablet_side_pane_play_pause_btn").performClick()
        composeRule.onNodeWithTag("tablet_side_pane_car_mode_btn").performClick()
        composeRule.onNodeWithTag("tablet_side_pane_expand_btn").performClick()
        composeRule.onNodeWithTag("tablet_side_pane_queue_item_1").performClick()

        assertEquals(1, playPauseClicks)
        assertEquals(1, carModeClicks)
        assertEquals(1, expandClicks)
        assertEquals(1, selectedQueueIdx)
    }

    @Test
    fun `settings widgets and display card renders live zune preview, toggles preferences, and invokes pin actions`() {
        var settings by mutableStateOf(PlaybackSettings())
        var compactPinned = false
        var expandedPinned = false

        composeRule.setContent {
            MyApplicationTheme {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    SettingsWidgetsAndDisplayCard(
                        playbackSettings = settings,
                        onUpdatePlaybackSettings = { settings = it },
                        onPinCompactWidget = {
                            compactPinned = true
                            true
                        },
                        onPinExpandedWidget = {
                            expandedPinned = true
                            false
                        }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_widget_live_preview").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_widget_preview_audio_badge").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_widget_preview_car_mode").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_pin_compact_widget_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(compactPinned)
        composeRule.onNodeWithTag("settings_widget_pin_feedback").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_pin_expanded_widget_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(expandedPinned)

        composeRule.onNodeWithTag("settings_widget_car_mode_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_widget_audio_badge_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_dock_wake_lock_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_tablet_side_pane_switch").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertFalse(settings.widgetShowCarModeAction)
        assertFalse(settings.widgetShowAudioModeBadge)
        assertFalse(settings.keepScreenOnDockMode)
        assertFalse(settings.tabletPersistentNowPlayingPaneEnabled)
        composeRule.onNodeWithTag("settings_widget_preview_audio_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_widget_preview_car_mode").assertDoesNotExist()
    }
}
