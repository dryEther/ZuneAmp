package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.player.MusicPlayerManager
import com.example.data.player.PlexSonicDataSource
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.PlexSonicAnalysisStatus
import com.example.model.PlexSonicCapabilityState
import com.example.model.Track
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlexampGuestDjUiAndGatingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleCatalog(): List<Track> = (1..12).map { i ->
        Track(
            id = "rk_$i",
            ratingKey = "rk_$i",
            title = "Track $i",
            artist = if (i <= 3) "Daft Punk" else "Artist $i",
            album = "Album $i",
            durationMs = 210_000L,
            streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac",
            year = 2000 + (i % 4),
            genre = "Electronic"
        )
    }

    @Test
    fun musicPlayerManager_blocksGuestDjWhenSonicAnalysisDisabled_andAutoResetsWhenLost() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val catalog = sampleCatalog()
        val manager = MusicPlayerManager(context)
        try {
            manager.updateLibraryCatalog(catalog)
            manager.playTrack(catalog.first(), catalog.take(3))

            // 1. Sonic Analysis DISABLED -> setDjMode & cycleDjMode must refuse to activate any Guest DJ
            manager.updateSonicCapability(
                PlexSonicCapabilityState(
                    status = PlexSonicAnalysisStatus.DISABLED,
                    detailMessage = "Sonic Analysis is not enabled on this Plex server."
                )
            )
            manager.setDjMode(DjMode.DJ_GEMINI)
            assertEquals(DjMode.OFF, manager.playbackState.value.djMode)
            assertEquals(DjMode.OFF, manager.cycleDjMode())

            // 2. Enable Sonic Analysis + provide server Sonic data source -> DJ_GEMINI succeeds via Plex Sonic
            val fakeSonic = object : PlexSonicDataSource {
                override suspend fun fetchNearestTracks(ratingKey: String, limit: Int, maxDistance: Float?) =
                    catalog.filter { it.ratingKey != ratingKey }.reversed().take(limit)

                override suspend fun fetchSonicPath(startRatingKey: String, endRatingKey: String, maxBridgeTracks: Int) =
                    listOf(catalog[5])

                override suspend fun fetchArtistTracks(artistName: String, limit: Int) =
                    catalog.filter { it.artist.equals(artistName, ignoreCase = true) }.take(limit)

                override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int) =
                    catalog.take(limit)
            }
            manager.configureSonicGuestDj(sectionId = "1", dataSourceProvider = { fakeSonic })
            manager.updateSonicCapability(
                PlexSonicCapabilityState(
                    status = PlexSonicAnalysisStatus.ENABLED,
                    detailMessage = "Plex Sonic Analysis active on server"
                )
            )
            manager.setDjMode(DjMode.DJ_GEMINI)
            assertEquals(DjMode.DJ_GEMINI, manager.playbackState.value.djMode)
            delay(150L)

            // 3. Switching to a server with Sonic Analysis DISABLED automatically forces DJ back to OFF
            manager.updateSonicCapability(
                PlexSonicCapabilityState(
                    status = PlexSonicAnalysisStatus.DISABLED,
                    detailMessage = "Sonic Analysis disabled on server"
                )
            )
            assertEquals(DjMode.OFF, manager.playbackState.value.djMode)
        } finally {
            manager.release()
        }
    }

    @Test
    fun guestDjSheet_disablesOptionsAndShowsRecheckBanner_whenSonicAnalysisDisabled() {
        val catalog = sampleCatalog()
        var selectedMode = DjMode.OFF
        var recheckClicks = 0
        var capability by mutableStateOf(
            PlexSonicCapabilityState(
                status = PlexSonicAnalysisStatus.DISABLED,
                detailMessage = "Sonic Analysis is not enabled on this Plex server."
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                NowPlayingScreen(
                    playbackState = PlaybackState(
                        currentTrack = catalog.first(),
                        isPlaying = true,
                        queue = catalog.take(3),
                        queueIndex = 0,
                        djMode = selectedMode,
                        sonicAnalysisStatus = capability.status,
                        sonicAnalysisMessage = capability.detailMessage
                    ),
                    playbackSettings = PlaybackSettings(djMode = selectedMode),
                    sonicCapabilityState = capability,
                    onRecheckSonicAnalysis = { recheckClicks++ },
                    onUpdatePlaybackSettings = { updated -> selectedMode = updated.djMode },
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
        composeTestRule.onNodeWithTag("now_playing_guest_dj_button").assertExists().performClick()
        composeTestRule.waitForIdle()

        // Disabled banner & Recheck button must be visible
        composeTestRule.onNodeWithTag("guest_dj_modal_sheet").assertExists()
        composeTestRule.onNodeWithTag("guest_dj_sonic_disabled_banner").assertExists()
        composeTestRule.onNodeWithTag("guest_dj_recheck_sonic_button").assertExists().performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, recheckClicks)

        // All non-OFF Guest DJ options must be disabled and clicking cannot activate them
        composeTestRule.onNodeWithTag("guest_dj_options_list")
            .performScrollToNode(hasTestTag("guest_dj_sheet_option_${DjMode.DJ_STRETCH.id}"))
        composeTestRule.onNodeWithTag("guest_dj_sheet_option_${DjMode.DJ_STRETCH.id}").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("guest_dj_options_list")
            .performScrollToNode(hasTestTag("guest_dj_sheet_option_${DjMode.DJ_GEMINI.id}"))
        composeTestRule.onNodeWithTag("guest_dj_sheet_option_${DjMode.DJ_GEMINI.id}").assertIsNotEnabled()
        assertEquals(DjMode.OFF, selectedMode)

        // Once server reports Sonic Analysis ENABLED, banner disappears and DJ Gemini becomes selectable
        capability = PlexSonicCapabilityState(
            status = PlexSonicAnalysisStatus.ENABLED,
            detailMessage = "Plex Sonic Analysis active on server"
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("guest_dj_sonic_disabled_banner").assertDoesNotExist()
        composeTestRule.onNodeWithTag("guest_dj_options_list")
            .performScrollToNode(hasTestTag("guest_dj_sheet_option_${DjMode.DJ_GEMINI.id}"))
        composeTestRule.onNodeWithTag("guest_dj_sheet_option_${DjMode.DJ_GEMINI.id}").performClick()
        composeTestRule.waitForIdle()
        assertEquals(DjMode.DJ_GEMINI, selectedMode)
        assertTrue(DjMode.entries.size == 8) // OFF + 7 official Plexamp Guest DJs
    }
}
