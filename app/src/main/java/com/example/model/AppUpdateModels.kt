package com.example.model

import androidx.compose.runtime.Immutable
import java.net.URI

/**
 * Metadata for a published GitHub Release of ZuneAmp.
 */
@Immutable
data class AppReleaseInfo(
    val tagName: String,
    val normalizedVersion: String,
    val releaseName: String,
    val changelogBody: String,
    val publishedAtIso: String,
    val releasePageUrl: String,
    val apkDownloadUrl: String? = null,
    val apkFileName: String? = null,
    val apkSizeBytes: Long = 0L
) {
    /**
     * Best verified HTTPS URL to hand off to the user's browser:
     * prefers the direct GitHub APK release asset, falling back to the GitHub Release page.
     */
    val preferredDownloadUrl: String
        get() = apkDownloadUrl?.takeIf { TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(it) }
            ?: releasePageUrl
}

/**
 * Sealed status representing the lifecycle of an in-app release update check.
 */
sealed interface AppUpdateStatus {
    data object Idle : AppUpdateStatus
    data object Checking : AppUpdateStatus
    data object UpToDate : AppUpdateStatus
    data class UpdateAvailable(val release: AppReleaseInfo) : AppUpdateStatus
    data class Error(
        val message: String,
        val cachedRelease: AppReleaseInfo? = null
    ) : AppUpdateStatus
}

/**
 * Immutable UI state for ZuneAmp's Play-compliant GitHub Release update checker.
 */
@Immutable
data class AppUpdateUiState(
    val installedVersion: String,
    val status: AppUpdateStatus = AppUpdateStatus.Idle,
    val lastCheckedAtMs: Long = 0L,
    val dismissedVersionTag: String? = null,
    val isChangelogSheetVisible: Boolean = false
) {
    val availableRelease: AppReleaseInfo?
        get() = when (val s = status) {
            is AppUpdateStatus.UpdateAvailable -> s.release
            is AppUpdateStatus.Error -> s.cachedRelease
            else -> null
        }

    val isChecking: Boolean
        get() = status is AppUpdateStatus.Checking

    val shouldShowHomeBanner: Boolean
        get() {
            val release = availableRelease ?: return false
            return !release.tagName.equals(dismissedVersionTag, ignoreCase = true)
        }
}

/**
 * Pure semantic/numeric version parser and comparator for GitHub release tags
 * (e.g. "v74.0", "74.0", "v75.1.2", "v100.0-beta1").
 */
object AppVersionComparator {

    fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim()
        val withoutPrefix = if (trimmed.startsWith("v", ignoreCase = true)) {
            trimmed.substring(1).trim()
        } else {
            trimmed
        }
        return withoutPrefix.substringBefore('-').substringBefore('+').trim()
    }

    fun parseNumericSegments(raw: String): List<Int> {
        val core = normalizeVersion(raw)
        if (core.isEmpty()) return emptyList()
        return core.split('.')
            .mapNotNull { part ->
                val digits = part.takeWhile { it.isDigit() }
                digits.toIntOrNull()
            }
    }

    /**
     * Compares two version strings numerically by dot-separated segments.
     * Returns > 0 if [candidate] is newer than [installed], 0 if equal, < 0 if older.
     */
    fun compareVersions(candidate: String, installed: String): Int {
        val left = parseNumericSegments(candidate)
        val right = parseNumericSegments(installed)
        if (left.isEmpty() || right.isEmpty()) {
            return normalizeVersion(candidate).compareTo(normalizeVersion(installed), ignoreCase = true)
        }
        val maxLen = maxOf(left.size, right.size)
        for (i in 0 until maxLen) {
            val a = left.getOrElse(i) { 0 }
            val b = right.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    fun isNewerVersion(candidate: String, installed: String): Boolean {
        val candidateSegments = parseNumericSegments(candidate)
        val installedSegments = parseNumericSegments(installed)
        if (candidateSegments.isEmpty() || installedSegments.isEmpty()) return false
        return compareVersions(candidate, installed) > 0
    }
}

/**
 * Strict HTTPS host allowlist ensuring update links can only open trusted GitHub domains.
 */
object TrustedUpdateUrlGuard {

    private val ALLOWED_HOSTS = setOf(
        "github.com",
        "www.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )

    fun isTrustedGitHubHttpsUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        return try {
            val uri = URI(rawUrl.trim())
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            scheme == "https" && host in ALLOWED_HOSTS
        } catch (_: Exception) {
            false
        }
    }
}
