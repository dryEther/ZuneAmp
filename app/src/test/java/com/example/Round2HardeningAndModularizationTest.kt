package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppUpdateStore
import com.example.data.local.DeviceAudioProfileStore
import com.example.data.remote.GitHubReleaseUpdateClient
import com.example.data.remote.LogUrlRedactor
import com.example.data.remote.ZuneHttpClientProvider
import com.example.data.repository.AppUpdateRepository
import com.example.data.player.UsbDacSignalSnapshot
import com.example.model.AppReleaseInfo
import com.example.model.AppUpdateStatus
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.Track
import com.example.ui.components.ZuneMiniPlayer
import com.example.ui.components.isAllowedExternalWebUri
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.AppUpdateController
import com.example.viewmodel.DeviceAudioProfileController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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
class Round2HardeningAndModularizationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("zune_device_audio_profiles_v1", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun logUrlRedactor_stripsTokensKeysAndUserInfoWhilePreservingSafeMetadata() {
        val plexStreamUrl =
            "https://192.168.1.50:32400/library/parts/123/file.flac?X-Plex-Token=SUPER_SECRET_TOKEN&download=1&api_key=abc999"
        val redacted = LogUrlRedactor.redact(plexStreamUrl)

        assertFalse("Must never leak X-Plex-Token", redacted.contains("SUPER_SECRET_TOKEN"))
        assertFalse("Must never leak api_key", redacted.contains("abc999"))
        assertTrue("Should keep host/port/path for diagnostics", redacted.contains("192.168.1.50:32400/library/parts/123/file.flac"))
        assertTrue("Should keep safe non-secret params", redacted.contains("download=1"))
        assertTrue("Should indicate redaction", redacted.contains("X-Plex-Token=REDACTED"))

        val withUserInfo = "https://alice:hunter2@plex.example.com:32400/music?token=xyz"
        val redactedUserInfo = LogUrlRedactor.redact(withUserInfo)
        assertFalse("Must never leak embedded password", redactedUserInfo.contains("hunter2"))
        assertFalse("Must never leak embedded username", redactedUserInfo.contains("alice:"))
        assertFalse("Must never leak query token", redactedUserInfo.contains("xyz"))
    }

    @Test
    fun httpClientProvider_sharesConnectionPoolAndDispatcherAcrossClients() {
        val plexClient = ZuneHttpClientProvider.plexClientBuilder().build()
        val publicClient = ZuneHttpClientProvider.publicHttpsClientBuilder().build()
        val loopbackClient1 = ZuneHttpClientProvider.loopbackClientBuilder().build()
        val loopbackClient2 = ZuneHttpClientProvider.loopbackClientBuilder().build()

        assertSame(plexClient.connectionPool, publicClient.connectionPool)
        assertSame(plexClient.dispatcher, publicClient.dispatcher)
        assertNotSame(
            "Plex client must apply ScopedPlexTlsConfig verifier while public client keeps strict platform verifier",
            plexClient.hostnameVerifier,
            publicClient.hostnameVerifier
        )

        // Loopback proxy client intentionally isolates its pool/dispatcher from upstream traffic,
        // and reuses that dedicated loopback pool across builders.
        assertSame(loopbackClient1.connectionPool, loopbackClient2.connectionPool)
        assertSame(loopbackClient1.dispatcher, loopbackClient2.dispatcher)
        assertNotSame(publicClient.dispatcher, loopbackClient1.dispatcher)
    }

    @Test
    fun youtubeExternalUriGuard_allowsOnlyHttpAndHttpsWithHost() {
        assertTrue(isAllowedExternalWebUri(Uri.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ")))
        assertTrue(isAllowedExternalWebUri(Uri.parse("http://example.com/path")))

        val blocked = listOf(
            null,
            Uri.parse("intent://scan/#Intent;scheme=zxing;end"),
            Uri.parse("tel:+15551234567"),
            Uri.parse("javascript:alert(1)"),
            Uri.parse("file:///etc/hosts"),
            Uri.parse("content://com.example.provider/data"),
            Uri.parse("data:text/html,<h1>x</h1>"),
            Uri.parse("https:///missing-host")
        )
        for (uri in blocked) {
            assertFalse("Expected external WebView URI '$uri' to be blocked", isAllowedExternalWebUri(uri))
        }
    }

    @Test
    fun securityConfigsAndDatabaseStartup_enforceRound2Hardening() {
        val manifest = resolveProjectFile("app/src/main/AndroidManifest.xml").readText()
        assertFalse(
            "Manifest must not use blanket usesCleartextTraffic=true",
            manifest.contains("android:usesCleartextTraffic=\"true\"")
        )
        assertTrue(
            "Manifest must reference @xml/network_security_config",
            manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\"")
        )

        val nsc = resolveProjectFile("app/src/main/res/xml/network_security_config.xml").readText()
        assertTrue(nsc.contains("<base-config cleartextTrafficPermitted=\"true\""))
        assertTrue(nsc.contains("<domain-config cleartextTrafficPermitted=\"false\""))
        assertTrue(nsc.contains("plex.tv"))
        assertTrue(nsc.contains("api.github.com"))
        assertTrue(nsc.contains("api.openai.com"))

        val backupRules = resolveProjectFile("app/src/main/res/xml/backup_rules.xml").readText()
        assertTrue(backupRules.contains("<include domain=\"sharedpref\" path=\"zune_device_audio_profiles_v1.xml\""))
        assertFalse(backupRules.contains("<include domain=\"database\""))
        assertFalse(backupRules.contains("<include domain=\"file\""))
        assertFalse(backupRules.contains("<include domain=\"sharedpref\" path=\"plex_server_connections_v1.xml\""))
        assertFalse(backupRules.contains("<include domain=\"sharedpref\" path=\"zune_playback_settings_v1.xml\""))

        val extractionRules = resolveProjectFile("app/src/main/res/xml/data_extraction_rules.xml").readText()
        assertTrue(extractionRules.contains("<include domain=\"sharedpref\" path=\"zune_device_audio_profiles_v1.xml\""))
        assertFalse(extractionRules.contains("<include domain=\"database\""))
        assertFalse(extractionRules.contains("<include domain=\"file\""))
        assertFalse(extractionRules.contains("<include domain=\"sharedpref\" path=\"plex_server_connections_v1.xml\""))
        assertFalse(extractionRules.contains("<include domain=\"sharedpref\" path=\"zune_playback_settings_v1.xml\""))

        val appDb = resolveProjectFile("app/src/main/java/com/example/data/local/AppDatabase.kt").readText()
        assertFalse(
            "AppDatabase must not run ensureV10Schema inside RoomDatabase.Callback.onOpen()",
            appDb.contains("override fun onOpen")
        )
    }

    @Test
    fun miniPlayerIconButtons_preserveMinimum48dpTouchTargetsAndRespondToClicks() {
        var shuffleClicks = 0
        var playPauseClicks = 0
        var nextClicks = 0
        var repeatClicks = 0

        val sampleTrack = Track(
            id = "track_1",
            ratingKey = "1001",
            title = "Midnight City",
            artist = "M83",
            album = "Hurry Up, We're Dreaming",
            durationMs = 244_000L,
            streamUrl = "https://192.168.1.50:32400/library/parts/1/file.flac"
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                ZuneMiniPlayer(
                    playbackState = PlaybackState(
                        currentTrack = sampleTrack,
                        isPlaying = true,
                        positionMs = 30_000L,
                        durationMs = 244_000L
                    ),
                    onExpandNowPlaying = {},
                    onTogglePlayPause = { playPauseClicks++ },
                    onNext = { nextClicks++ },
                    onToggleShuffle = { shuffleClicks++ },
                    onToggleRepeat = { repeatClicks++ }
                )
            }
        }

        val tags = listOf(
            "mini_player_shuffle",
            "mini_player_play_pause",
            "mini_player_next",
            "mini_player_repeat"
        )
        for (tag in tags) {
            composeTestRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertTouchWidthIsEqualTo(48.dp)
                .assertTouchHeightIsEqualTo(48.dp)
                .performClick()
        }

        assertEquals(1, shuffleClicks)
        assertEquals(1, playPauseClicks)
        assertEquals(1, nextClicks)
        assertEquals(1, repeatClicks)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun appUpdateController_updatesStateAndHandlesChangelogAndDismissal() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = object : AppUpdateStore {
            var lastChecked: Long = 0L
            var etag: String? = null
            var release: AppReleaseInfo? = null
            var dismissed: String? = null
            override fun getLastCheckedAtMs(): Long = lastChecked
            override fun setLastCheckedAtMs(timestampMs: Long) { lastChecked = timestampMs }
            override fun getCachedEtag(): String? = etag
            override fun setCachedEtag(etag: String?) { this.etag = etag }
            override fun getCachedRelease(): AppReleaseInfo? = release
            override fun saveCachedRelease(release: AppReleaseInfo?) { this.release = release }
            override fun getDismissedVersionTag(): String? = dismissed
            override fun setDismissedVersionTag(tagName: String?) { dismissed = tagName }
        }
        val fakeRelease = AppReleaseInfo(
            tagName = "v99.0",
            normalizedVersion = "99.0",
            releaseName = "ZuneAmp v99.0",
            changelogBody = "- Faster startup",
            publishedAtIso = "2026-12-16T00:00:00Z",
            releasePageUrl = "https://github.com/dryEther/ZuneAmp/releases/tag/v99.0"
        )
        val client = object : GitHubReleaseUpdateClient() {
            override suspend fun fetchLatestRelease(
                installedVersion: String,
                cachedEtag: String?
            ): ReleaseFetchResult = ReleaseFetchResult.Modified(fakeRelease, "\"etag-99\"")
        }
        val repository = AppUpdateRepository(
            installedVersion = "98.0",
            client = client,
            store = store
        )
        val controller = AppUpdateController(
            scope = this,
            repository = repository,
            ioDispatcher = dispatcher
        )

        controller.checkForUpdates(force = true)
        advanceUntilIdle()

        assertTrue(controller.state.value.status is AppUpdateStatus.UpdateAvailable)
        assertEquals("v99.0", controller.state.value.availableRelease?.tagName)

        controller.openChangelog()
        assertTrue(controller.state.value.isChangelogSheetVisible)

        controller.dismissBannerForCurrentVersion()
        assertFalse(controller.state.value.isChangelogSheetVisible)
        assertEquals("v99.0", controller.state.value.dismissedVersionTag)
        assertEquals("v99.0", store.dismissed)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun deviceAudioProfileController_persistsDeletesAndClearsProfiles() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = DeviceAudioProfileStore(context)
        val dacFlow = MutableStateFlow(
            UsbDacSignalSnapshot(
                activeDeviceKey = "bt_headphones::wh1000xm5",
                activeDeviceName = "Sony WH-1000XM5",
                activeDeviceTypeLabel = "Bluetooth"
            )
        )
        var settings = PlaybackSettings(autoEqPerDeviceEnabled = false, zuneEffectLevel = 0)
        val controller = DeviceAudioProfileController(
            scope = this,
            store = store,
            usbDacSnapshot = dacFlow,
            getCurrentPlaybackSettings = { settings },
            onApplyRestoredSettings = { settings = it },
            onFeedback = {},
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            settleDelayMs = 0L
        )

        val updated = settings.copy(autoEqPerDeviceEnabled = true, zuneEffectLevel = 2)
        controller.persistIfNeeded(oldSettings = settings, normalizedSettings = updated)
        advanceUntilIdle()

        assertEquals(1, controller.savedProfiles.value.size)
        assertEquals("bt_headphones::wh1000xm5", controller.savedProfiles.value.first().deviceKey)

        controller.deleteProfile("bt_headphones::wh1000xm5")
        advanceUntilIdle()
        assertTrue(controller.savedProfiles.value.isEmpty())
    }

    private fun resolveProjectFile(relativeFromRoot: String): File {
        val direct = File(relativeFromRoot)
        if (direct.exists()) return direct
        val fromAppDir = File("..", relativeFromRoot)
        if (fromAppDir.exists()) return fromAppDir
        error("Could not locate project file: $relativeFromRoot")
    }
}
