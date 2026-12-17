package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PlexServerStorage
import com.example.data.remote.ScopedPlexTlsConfig
import com.example.model.SonicAdventurePickerState
import com.example.model.Track
import com.example.ui.screens.PlaylistEditorDialog
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CriticalHardeningAndUxTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("plex_server_connections_v1", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        PlexServerStorage.resetCachedIdentityForTests()
    }

    @Test
    fun scopedTls_strictlyRejectsPublicHostsAndPermitsOnlyPrivateLocalPlexHosts() {
        val publicHosts = listOf(
            null,
            "",
            "   ",
            "plex.tv",
            "clients.plex.tv",
            "api.deezer.com",
            "musicbrainz.org",
            "itunes.apple.com",
            "api.openai.com",
            "8.8.8.8",
            "203.0.113.10",
            "172.15.0.1",
            "172.32.0.1",
            "100.63.0.1",
            "100.128.0.1",
            "203-0-113-10.abcdef123456.plex.direct",
            "2001:4860:4860::8888"
        )
        for (host in publicHosts) {
            assertFalse(
                "Public host '$host' must NOT bypass platform CA/hostname verification",
                ScopedPlexTlsConfig.isPrivateOrLocalPlexHost(host)
            )
        }

        val privateLocalHosts = listOf(
            "localhost",
            "plex.localhost",
            "127.0.0.1",
            "10.0.0.5",
            "172.16.4.1",
            "172.31.255.254",
            "192.168.1.50",
            "169.254.1.10",
            "100.64.12.34",
            "100.127.255.1",
            "myserver.local",
            "plex.lan",
            "nas.home",
            "192-168-1-50.deadbeef1234.plex.direct",
            "10-0-0-12.deadbeef1234.plex.direct",
            "[::1]",
            "[fe80::1]",
            "[fd12:3456::1]"
        )
        for (host in privateLocalHosts) {
            assertTrue(
                "Private/local Plex host '$host' should be permitted by ScopedPlexTlsConfig",
                ScopedPlexTlsConfig.isPrivateOrLocalPlexHost(host)
            )
        }
    }

    @Test
    fun backupRulesManifestAndReleaseBuildHardening_areConfiguredProperly() {
        val backupRules = File("src/main/res/xml/backup_rules.xml").readText()
        val dataExtractionRules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertTrue(backupRules.contains("<include domain=\"sharedpref\""))
        assertFalse(backupRules.contains("<include domain=\"sharedpref\" path=\"plex_server_connections_v1.xml\""))
        assertFalse(backupRules.contains("<include domain=\"sharedpref\" path=\"zune_playback_settings_v1.xml\""))
        assertTrue(dataExtractionRules.contains("<include domain=\"sharedpref\""))
        assertFalse(dataExtractionRules.contains("<include domain=\"sharedpref\" path=\"plex_server_connections_v1.xml\""))
        assertFalse(dataExtractionRules.contains("<include domain=\"sharedpref\" path=\"zune_playback_settings_v1.xml\""))

        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "MediaNotificationActionReceiver must not be exported to third-party apps",
            Regex(
                """android:name="\.data\.player\.MediaNotificationActionReceiver"\s+android:exported="false""""
            ).containsMatchIn(manifest)
        )

        val gradleScript = File("build.gradle.kts").readText()
        assertTrue(gradleScript.contains("debugImplementation(libs.leakcanary.watcher.android)"))
        assertFalse(gradleScript.contains("implementation(libs.leakcanary.watcher.android)"))

        val memoryManagerSource = File("src/main/java/com/example/data/memory/ZuneMemoryManager.kt").readText()
        assertFalse(
            "ZuneMemoryManager must delegate to LeakWatcherBridge instead of importing leakcanary directly",
            memoryManagerSource.contains("import leakcanary.")
        )
    }

    @Test
    fun plexDeviceName_canBeCustomizedSanitizedAndRegenerated() {
        val initial = PlexServerStorage.getOrCreatePersistentDeviceName(context)
        assertTrue(Regex("""^Zune-[A-Za-z]+-[0-9A-F]{4}$""").matches(initial))

        val custom = PlexServerStorage.setCustomDeviceName(context, "  Living Room Zune?&#  ")
        assertEquals("Living Room Zune", custom)

        // Persists across cache reset
        PlexServerStorage.resetCachedIdentityForTests()
        assertEquals("Living Room Zune", PlexServerStorage.getOrCreatePersistentDeviceName(context))

        // Blank input preserves existing name
        assertEquals("Living Room Zune", PlexServerStorage.setCustomDeviceName(context, "   "))

        // Regenerating creates a fresh distinct Zune-<Word>-<4Hex> name
        val regenerated = PlexServerStorage.regenerateDeviceName(context)
        assertNotEquals("Living Room Zune", regenerated)
        assertTrue(Regex("""^Zune-[A-Za-z]+-[0-9A-F]{4}$""").matches(regenerated))
    }

    @Test
    fun playlistEditorDialog_supportsFullLibrarySearchAndInfiniteScrollLoadMore() {
        val page1 = (1..20).map { i ->
            Track(
                id = "trk_$i",
                ratingKey = "trk_$i",
                title = "Catalog Song $i",
                artist = "Artist $i",
                album = "Album $i",
                durationMs = 200_000L,
                streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac"
            )
        }
        val page2 = (21..40).map { i ->
            Track(
                id = "trk_$i",
                ratingKey = "trk_$i",
                title = "Catalog Song $i",
                artist = "Artist $i",
                album = "Album $i",
                durationMs = 200_000L,
                streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac"
            )
        }

        var openCalls = 0
        var lastQuery = ""
        var loadMoreCalls = 0
        var state by mutableStateOf(
            SonicAdventurePickerState(
                query = "",
                tracks = page1,
                totalCount = 450,
                isLoading = false,
                isLoadingMore = false,
                hasMore = true,
                isServerBacked = true
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                PlaylistEditorDialog(
                    initialPlaylist = null,
                    allLibraryTracks = emptyList(),
                    onDismiss = {},
                    onSave = { _, _, _ -> },
                    pickerState = state,
                    onOpenPicker = { openCalls++ },
                    onSearchQueryChange = { q -> lastQuery = q },
                    onLoadMoreCandidates = {
                        loadMoreCalls++
                        state = state.copy(
                            tracks = page1 + page2,
                            hasMore = false
                        )
                    }
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(1, openCalls)
        composeTestRule.onNodeWithTag("editor_add_track_status_text").assertIsDisplayed()

        // Search forwards directly to full-library Plex picker controller
        composeTestRule.onNodeWithTag("editor_add_track_search_input").performTextInput("Miles")
        composeTestRule.waitForIdle()
        assertEquals("Miles", lastQuery)

        // Clear button resets query
        composeTestRule.onNodeWithTag("editor_clear_track_search_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("", lastQuery)

        // Scrolling down triggers automatic infinite scroll pagination or explicit Load More
        composeTestRule.onNodeWithTag("editor_add_track_candidates_list")
            .performScrollToNode(hasTestTag("editor_add_track_trk_20"))
        composeTestRule.waitForIdle()
        assertTrue("Expected pagination loadMore to fire while scrolling", loadMoreCalls >= 1)

        // Page 2 track is now reachable
        composeTestRule.onNodeWithTag("editor_add_track_candidates_list")
            .performScrollToNode(hasTestTag("editor_add_track_trk_40"))
        composeTestRule.onNodeWithText("Catalog Song 40").assertIsDisplayed()
    }
}
