package com.example

import com.example.data.local.AppUpdateStore
import com.example.data.remote.GitHubReleaseUpdateClient
import com.example.data.repository.AppUpdateRepository
import com.example.model.AppReleaseInfo
import com.example.model.AppUpdateStatus
import com.example.model.AppVersionComparator
import com.example.model.TrustedUpdateUrlGuard
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateRepositoryTest {

    private class InMemoryAppUpdateStore : AppUpdateStore {
        var lastChecked: Long = 0L
        var etag: String? = null
        var release: AppReleaseInfo? = null
        var dismissedTag: String? = null

        override fun getLastCheckedAtMs(): Long = lastChecked
        override fun setLastCheckedAtMs(timestampMs: Long) { lastChecked = timestampMs }
        override fun getCachedEtag(): String? = etag
        override fun setCachedEtag(etag: String?) { this.etag = etag }
        override fun getCachedRelease(): AppReleaseInfo? = release
        override fun saveCachedRelease(release: AppReleaseInfo?) { this.release = release }
        override fun getDismissedVersionTag(): String? = dismissedTag
        override fun setDismissedVersionTag(tagName: String?) { dismissedTag = tagName }
    }

    private class FakeReleaseClient(
        var nextResult: GitHubReleaseUpdateClient.ReleaseFetchResult
    ) : GitHubReleaseUpdateClient() {
        var fetchCount: Int = 0
        var lastEtagSent: String? = null

        override suspend fun fetchLatestRelease(
            installedVersion: String,
            cachedEtag: String?
        ): ReleaseFetchResult {
            fetchCount++
            lastEtagSent = cachedEtag
            return nextResult
        }
    }

    @Test
    fun versionComparator_handlesNumericSegmentsAndVPrefix() {
        assertTrue(AppVersionComparator.isNewerVersion("v75.0", "74.0"))
        assertTrue(AppVersionComparator.isNewerVersion("v74.1", "74.0"))
        assertTrue(AppVersionComparator.isNewerVersion("74.0.1", "74.0"))
        assertTrue(AppVersionComparator.isNewerVersion("v100.0", "74.0"))

        assertFalse(AppVersionComparator.isNewerVersion("v74.0", "74.0"))
        assertFalse(AppVersionComparator.isNewerVersion("74.0.0", "74.0"))
        assertFalse(AppVersionComparator.isNewerVersion("v9.0", "74.0"))
        assertFalse(AppVersionComparator.isNewerVersion("v73.9", "74.0"))
    }

    @Test
    fun trustedUpdateUrlGuard_allowsOnlyHttpsGitHubHosts() {
        assertTrue(
            TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(
                "https://github.com/dryEther/ZuneAmp/releases/download/v75.0/ZuneAmp-v75.0.apk"
            )
        )
        assertTrue(
            TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/123"
            )
        )
        assertFalse(
            TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(
                "http://github.com/dryEther/ZuneAmp/releases/download/v75.0/ZuneAmp-v75.0.apk"
            )
        )
        assertFalse(
            TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl("https://untrusted.example.com/ZuneAmp.apk")
        )
        assertFalse(
            TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl("file:///sdcard/ZuneAmp.apk")
        )
    }

    @Test
    fun parseLatestReleaseJson_extractsPreferredApkAndIgnoresDraftOrPrerelease() {
        val validJson = """
            {
              "tag_name": "v75.0",
              "name": "ZuneAmp v75.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-10T10:00:00Z",
              "html_url": "https://github.com/dryEther/ZuneAmp/releases/tag/v75.0",
              "body": "## What's New\n- Added release checker\n- Improved caching",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 512,
                  "browser_download_url": "https://github.com/dryEther/ZuneAmp/releases/download/v75.0/checksums.txt"
                },
                {
                  "name": "ZuneAmp-v75.0.apk",
                  "size": 19398656,
                  "browser_download_url": "https://github.com/dryEther/ZuneAmp/releases/download/v75.0/ZuneAmp-v75.0.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = GitHubReleaseUpdateClient.parseLatestReleaseJson(validJson)
        assertNotNull(parsed)
        assertEquals("v75.0", parsed?.tagName)
        assertEquals("75.0", parsed?.normalizedVersion)
        assertEquals("ZuneAmp-v75.0.apk", parsed?.apkFileName)
        assertEquals(19398656L, parsed?.apkSizeBytes)
        assertEquals(
            "https://github.com/dryEther/ZuneAmp/releases/download/v75.0/ZuneAmp-v75.0.apk",
            parsed?.preferredDownloadUrl
        )

        val draftJson = validJson.replace("\"draft\": false", "\"draft\": true")
        assertNull(GitHubReleaseUpdateClient.parseLatestReleaseJson(draftJson))

        val prereleaseJson = validJson.replace("\"prerelease\": false", "\"prerelease\": true")
        assertNull(GitHubReleaseUpdateClient.parseLatestReleaseJson(prereleaseJson))
    }

    @Test
    fun repository_throttlesDailyChecks_respectsEtag_andHandlesDismissal() = runTest {
        val release75 = AppReleaseInfo(
            tagName = "v75.0",
            normalizedVersion = "75.0",
            releaseName = "ZuneAmp v75.0",
            changelogBody = "- Fresh polish",
            publishedAtIso = "2026-12-10T10:00:00Z",
            releasePageUrl = "https://github.com/dryEther/ZuneAmp/releases/tag/v75.0",
            apkDownloadUrl = "https://github.com/dryEther/ZuneAmp/releases/download/v75.0/ZuneAmp-v75.0.apk",
            apkFileName = "ZuneAmp-v75.0.apk",
            apkSizeBytes = 18_000_000L
        )
        val store = InMemoryAppUpdateStore()
        val client = FakeReleaseClient(
            GitHubReleaseUpdateClient.ReleaseFetchResult.Modified(release75, "\"etag-75\"")
        )
        val repo = AppUpdateRepository(
            installedVersion = "74.0",
            client = client,
            store = store
        )

        val day1 = 1_700_000_000_000L
        val first = repo.checkForUpdates(force = false, nowMs = day1)
        assertEquals(1, client.fetchCount)
        assertTrue(first.status is AppUpdateStatus.UpdateAvailable)
        assertTrue(first.shouldShowHomeBanner)

        // Within 24 hours: automatic check is skipped
        val twoHoursLater = day1 + 2L * 60L * 60L * 1000L
        val throttled = repo.checkForUpdates(force = false, nowMs = twoHoursLater)
        assertEquals(1, client.fetchCount)
        assertTrue(throttled.status is AppUpdateStatus.UpdateAvailable)

        // Dismiss v75.0 banner -> banner hides, but release remains available for Settings
        repo.dismissBannerForVersion("v75.0")
        val afterDismiss = repo.loadInitialState()
        assertFalse(afterDismiss.shouldShowHomeBanner)
        assertEquals("v75.0", afterDismiss.availableRelease?.tagName)

        // Manual force check returning 304 Not Modified passes ETag and preserves cached release
        client.nextResult = GitHubReleaseUpdateClient.ReleaseFetchResult.NotModified
        val manualTime = twoHoursLater + 1000L
        val manual304 = repo.checkForUpdates(force = true, nowMs = manualTime)
        assertEquals(2, client.fetchCount)
        assertEquals("\"etag-75\"", client.lastEtagSent)
        assertTrue(manual304.status is AppUpdateStatus.UpdateAvailable)
        assertFalse(manual304.shouldShowHomeBanner)

        // Next release v76.0 arrives -> banner reappears automatically after 24h window elapses
        val release76 = release75.copy(
            tagName = "v76.0",
            normalizedVersion = "76.0",
            releaseName = "ZuneAmp v76.0"
        )
        client.nextResult = GitHubReleaseUpdateClient.ReleaseFetchResult.Modified(release76, "\"etag-76\"")
        val nextDay = manualTime + AppUpdateRepository.DEFAULT_CHECK_INTERVAL_MS + 1000L
        val after76 = repo.checkForUpdates(force = false, nowMs = nextDay)
        assertEquals(3, client.fetchCount)
        assertTrue(after76.shouldShowHomeBanner)
        assertEquals("v76.0", after76.availableRelease?.tagName)
    }

    @Test
    fun repository_silentlyIgnoresAutoErrors_butSurfacesManualErrors() = runTest {
        val store = InMemoryAppUpdateStore()
        val client = FakeReleaseClient(
            GitHubReleaseUpdateClient.ReleaseFetchResult.Failure("No internet connection.")
        )
        val repo = AppUpdateRepository(
            installedVersion = "74.0",
            client = client,
            store = store
        )

        val autoResult = repo.checkForUpdates(force = false, nowMs = 1_700_000_000_000L)
        assertTrue(autoResult.status is AppUpdateStatus.Idle)

        val manualResult = repo.checkForUpdates(force = true, nowMs = 1_700_000_005_000L)
        assertTrue(manualResult.status is AppUpdateStatus.Error)
        assertEquals("No internet connection.", (manualResult.status as AppUpdateStatus.Error).message)
    }
}
