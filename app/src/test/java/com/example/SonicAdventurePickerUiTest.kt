package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.model.AppSkinMode
import com.example.model.PlexSonicAnalysisStatus
import com.example.model.PlexSonicCapabilityState
import com.example.model.SonicAdventurePickerState
import com.example.model.Track
import com.example.ui.components.SonicAdventureBuilderDialog
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SonicAdventurePickerUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun buildTracks(count: Int, prefix: String = "Track"): List<Track> = (1..count).map { i ->
        Track(
            id = "${prefix}_$i",
            ratingKey = "${prefix}_$i",
            title = "$prefix Song $i",
            artist = "Artist ${(i % 15) + 1}",
            album = "Album ${(i % 8) + 1}",
            durationMs = 215_000L,
            streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac"
        )
    }

    @Test
    fun sonicAdventurePicker_returnsMoreThan40MatchesAndLoadsMoreOnScroll() {
        val page1 = buildTracks(60, prefix = "Browse")
        val page2 = (61..120).map { i ->
            Track(
                id = "Browse_$i",
                ratingKey = "Browse_$i",
                title = "Browse Song $i",
                artist = "Artist ${(i % 15) + 1}",
                album = "Album ${(i % 8) + 1}",
                durationMs = 215_000L,
                streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac"
            )
        }
        val searchMatches = buildTracks(75, prefix = "Midnight")

        var pickerState by mutableStateOf(
            SonicAdventurePickerState(
                query = "",
                tracks = page1,
                totalCount = 120,
                hasMore = true,
                isServerBacked = true
            )
        )
        var loadMoreCalls = 0
        var lastQuery = ""

        composeTestRule.setContent {
            MyApplicationTheme {
                SonicAdventureBuilderDialog(
                    allTracks = page1,
                    isBuilding = false,
                    resultBundle = null,
                    skinMode = AppSkinMode.ZUNE_CLASSIC,
                    onBuildAdventure = {},
                    onClearResult = {},
                    onPlayTrack = { _, _ -> },
                    onPlayNext = {},
                    onAddToQueue = {},
                    onSaveAsPlaylist = {},
                    onDismiss = {},
                    pickerState = pickerState,
                    onOpenPicker = {},
                    onSearchQueryChange = { q ->
                        lastQuery = q
                        pickerState = if (q.isBlank()) {
                            SonicAdventurePickerState(
                                query = "",
                                tracks = page1,
                                totalCount = 120,
                                hasMore = true,
                                isServerBacked = true
                            )
                        } else {
                            SonicAdventurePickerState(
                                query = q,
                                tracks = searchMatches,
                                totalCount = searchMatches.size,
                                hasMore = false,
                                isServerBacked = true
                            )
                        }
                    },
                    onLoadMoreCandidates = {
                        loadMoreCalls++
                        pickerState = pickerState.copy(
                            tracks = page1 + page2,
                            hasMore = false
                        )
                    },
                    sonicCapabilityState = PlexSonicCapabilityState(
                        status = PlexSonicAnalysisStatus.ENABLED
                    )
                )
            }
        }

        composeTestRule.waitForIdle()
        // Scroll near the end of page 1 (index 55 > old 40 cap) — must trigger infinite scroll loadMore
        composeTestRule.onNodeWithTag("sonic_adventure_candidates_list")
            .performScrollToIndex(55)
        composeTestRule.waitForIdle()
        assertTrue("Expected scrolling near end to trigger loadMore", loadMoreCalls >= 1)

        // Verify track from page 2 (index 105) is now reachable in the list
        composeTestRule.onNodeWithTag("sonic_adventure_candidates_list")
            .performScrollToNode(hasTestTag("sonic_adventure_candidate_Browse_105"))
        composeTestRule.onNodeWithTag("sonic_adventure_candidate_Browse_105").assertExists()

        // Search must return all 75 server matches (not capped at 40)
        composeTestRule.onNodeWithTag("sonic_adventure_search_input").performTextInput("Midnight")
        composeTestRule.waitForIdle()
        assertEquals("Midnight", lastQuery)

        composeTestRule.onNodeWithTag("sonic_adventure_candidates_list")
            .performScrollToNode(hasTestTag("sonic_adventure_candidate_Midnight_75"))
        composeTestRule.onNodeWithTag("sonic_adventure_candidate_Midnight_75").assertExists().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sonic_adventure_anchor_chip_0").assertExists()
    }

    @Test
    fun sonicAdventureBuilder_disablesBuildAndShowsBanner_whenSonicAnalysisDisabled() {
        val sample = buildTracks(6, prefix = "Anchor")
        var recheckClicks = 0

        composeTestRule.setContent {
            MyApplicationTheme {
                SonicAdventureBuilderDialog(
                    allTracks = sample,
                    initialAnchor = sample[0],
                    isBuilding = false,
                    resultBundle = null,
                    skinMode = AppSkinMode.ZUNE_CLASSIC,
                    onBuildAdventure = {},
                    onClearResult = {},
                    onPlayTrack = { _, _ -> },
                    onPlayNext = {},
                    onAddToQueue = {},
                    onSaveAsPlaylist = {},
                    onDismiss = {},
                    pickerState = SonicAdventurePickerState(
                        query = "",
                        tracks = sample,
                        totalCount = sample.size,
                        hasMore = false
                    ),
                    onOpenPicker = {},
                    onSearchQueryChange = {},
                    onLoadMoreCandidates = {},
                    sonicCapabilityState = PlexSonicCapabilityState(
                        status = PlexSonicAnalysisStatus.DISABLED,
                        detailMessage = "Sonic Analysis is disabled on this server."
                    ),
                    onRecheckSonicAnalysis = { recheckClicks++ }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sonic_adventure_sonic_disabled_banner").assertExists()
        composeTestRule.onNodeWithTag("sonic_adventure_recheck_sonic_button").assertExists().performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, recheckClicks)

        // Add second anchor, yet Start Sonic Adventure button must remain disabled while Sonic Analysis is off
        composeTestRule.onNodeWithTag("sonic_adventure_candidate_Anchor_2").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sonic_adventure_build_button").assertIsNotEnabled()
    }
}
