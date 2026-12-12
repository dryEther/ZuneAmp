package com.example.data.repository

import com.example.data.local.AppUpdateStore
import com.example.data.remote.GitHubReleaseUpdateClient
import com.example.model.AppReleaseInfo
import com.example.model.AppUpdateStatus
import com.example.model.AppUpdateUiState
import com.example.model.AppVersionComparator

/**
 * Coordinates ZuneAmp's Play-compliant GitHub Release update checks:
 * - Throttles automatic launch checks to once every 24 hours.
 * - Uses conditional ETag requests so unchanged checks avoid rate-limit hits.
 * - Persists per-version banner dismissal without suppressing Settings visibility.
 */
class AppUpdateRepository(
    private val installedVersion: String,
    private val client: GitHubReleaseUpdateClient,
    private val store: AppUpdateStore,
    private val checkIntervalMs: Long = DEFAULT_CHECK_INTERVAL_MS
) {

    fun loadInitialState(): AppUpdateUiState {
        val lastChecked = store.getLastCheckedAtMs()
        val dismissedTag = store.getDismissedVersionTag()
        val cached = store.getCachedRelease()

        val validNewerRelease = cached?.takeIf {
            AppVersionComparator.isNewerVersion(it.tagName, installedVersion)
        }

        // If the user has already upgraded to or past the previously cached release, clear stale dismissal/cache.
        if (cached != null && validNewerRelease == null) {
            store.saveCachedRelease(null)
            if (dismissedTag != null && !AppVersionComparator.isNewerVersion(dismissedTag, installedVersion)) {
                store.setDismissedVersionTag(null)
            }
        }

        val status = when {
            validNewerRelease != null -> AppUpdateStatus.UpdateAvailable(validNewerRelease)
            lastChecked > 0L -> AppUpdateStatus.UpToDate
            else -> AppUpdateStatus.Idle
        }

        return AppUpdateUiState(
            installedVersion = installedVersion,
            status = status,
            lastCheckedAtMs = lastChecked,
            dismissedVersionTag = store.getDismissedVersionTag(),
            isChangelogSheetVisible = false
        )
    }

    fun shouldRunAutomaticCheck(nowMs: Long = System.currentTimeMillis()): Boolean {
        val lastChecked = store.getLastCheckedAtMs()
        if (lastChecked <= 0L) return true
        return (nowMs - lastChecked) >= checkIntervalMs
    }

    suspend fun checkForUpdates(
        force: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): AppUpdateUiState {
        val existingState = loadInitialState()
        if (!force && !shouldRunAutomaticCheck(nowMs)) {
            return existingState
        }

        val cachedRelease = existingState.availableRelease
        val result = client.fetchLatestRelease(
            installedVersion = installedVersion,
            cachedEtag = store.getCachedEtag()
        )

        return when (result) {
            is GitHubReleaseUpdateClient.ReleaseFetchResult.NotModified -> {
                store.setLastCheckedAtMs(nowMs)
                val cached = store.getCachedRelease()
                val newer = cached?.takeIf { AppVersionComparator.isNewerVersion(it.tagName, installedVersion) }
                AppUpdateUiState(
                    installedVersion = installedVersion,
                    status = if (newer != null) AppUpdateStatus.UpdateAvailable(newer) else AppUpdateStatus.UpToDate,
                    lastCheckedAtMs = nowMs,
                    dismissedVersionTag = store.getDismissedVersionTag()
                )
            }

            is GitHubReleaseUpdateClient.ReleaseFetchResult.Modified -> {
                store.setLastCheckedAtMs(nowMs)
                store.setCachedEtag(result.etag)
                val release = result.release
                val isNewer = AppVersionComparator.isNewerVersion(release.tagName, installedVersion)
                if (isNewer) {
                    store.saveCachedRelease(release)
                } else {
                    store.saveCachedRelease(null)
                }
                AppUpdateUiState(
                    installedVersion = installedVersion,
                    status = if (isNewer) AppUpdateStatus.UpdateAvailable(release) else AppUpdateStatus.UpToDate,
                    lastCheckedAtMs = nowMs,
                    dismissedVersionTag = store.getDismissedVersionTag()
                )
            }

            is GitHubReleaseUpdateClient.ReleaseFetchResult.NoPublishedRelease -> {
                store.setLastCheckedAtMs(nowMs)
                store.saveCachedRelease(null)
                AppUpdateUiState(
                    installedVersion = installedVersion,
                    status = AppUpdateStatus.UpToDate,
                    lastCheckedAtMs = nowMs,
                    dismissedVersionTag = store.getDismissedVersionTag()
                )
            }

            is GitHubReleaseUpdateClient.ReleaseFetchResult.Failure -> {
                if (force) {
                    AppUpdateUiState(
                        installedVersion = installedVersion,
                        status = AppUpdateStatus.Error(
                            message = result.message,
                            cachedRelease = cachedRelease
                        ),
                        lastCheckedAtMs = store.getLastCheckedAtMs(),
                        dismissedVersionTag = store.getDismissedVersionTag()
                    )
                } else {
                    // Silent fallback on background daily checks so offline launches stay clean.
                    existingState
                }
            }
        }
    }

    fun dismissBannerForVersion(tagName: String): String {
        store.setDismissedVersionTag(tagName)
        return tagName
    }

    companion object {
        const val DEFAULT_CHECK_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L
    }
}
