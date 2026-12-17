package com.example.data.remote

import com.example.model.AppReleaseInfo
import com.example.model.AppVersionComparator
import com.example.model.TrustedUpdateUrlGuard
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Lightweight, Play-compliant GitHub Releases API client for ZuneAmp.
 * Uses conditional ETag requests (`If-None-Match`) to minimize bandwidth and avoid rate limits.
 * Never downloads or installs APKs inside the app; only retrieves release metadata and verified links.
 */
open class GitHubReleaseUpdateClient(
    private val latestReleaseApiUrl: String = DEFAULT_LATEST_RELEASE_API_URL,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    sealed interface ReleaseFetchResult {
        data class Modified(val release: AppReleaseInfo, val etag: String?) : ReleaseFetchResult
        data object NotModified : ReleaseFetchResult
        data object NoPublishedRelease : ReleaseFetchResult
        data class Failure(val message: String) : ReleaseFetchResult
    }

    open suspend fun fetchLatestRelease(
        installedVersion: String,
        cachedEtag: String? = null
    ): ReleaseFetchResult = withContext(Dispatchers.IO) {
        try {
            val requestBuilder = Request.Builder()
                .url(latestReleaseApiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "ZuneAmp-Android/$installedVersion")

            if (!cachedEtag.isNullOrBlank()) {
                requestBuilder.header("If-None-Match", cachedEtag)
            }

            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                when (response.code) {
                    304 -> ReleaseFetchResult.NotModified
                    404 -> ReleaseFetchResult.NoPublishedRelease
                    403, 429 -> ReleaseFetchResult.Failure("Update server is busy. Please try again later.")
                    in 200..299 -> {
                        val body = response.body?.string().orEmpty()
                        val parsed = parseLatestReleaseJson(body)
                        if (parsed == null) {
                            ReleaseFetchResult.NoPublishedRelease
                        } else {
                            ReleaseFetchResult.Modified(
                                release = parsed,
                                etag = response.header("ETag")
                            )
                        }
                    }
                    else -> ReleaseFetchResult.Failure("Could not check updates (HTTP ${response.code}).")
                }
            }
        } catch (_: IOException) {
            ReleaseFetchResult.Failure("No internet connection. Unable to check for updates.")
        } catch (_: Exception) {
            ReleaseFetchResult.Failure("Unable to check for updates right now.")
        }
    }

    companion object {
        const val REPO_OWNER = "dryEther"
        const val REPO_NAME = "ZuneAmp"
        const val DEFAULT_LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
        const val FALLBACK_RELEASES_PAGE_URL =
            "https://github.com/$REPO_OWNER/$REPO_NAME/releases"

        private fun defaultHttpClient(): OkHttpClient = ZuneHttpClientProvider.publicHttpsClientBuilder()
            .connectTimeout(10L, TimeUnit.SECONDS)
            .readTimeout(15L, TimeUnit.SECONDS)
            .build()

        /**
         * Parses a GitHub `/releases/latest` JSON payload into [AppReleaseInfo].
         * Filters out drafts, pre-releases, and any untrusted non-HTTPS URLs.
         */
        fun parseLatestReleaseJson(jsonBody: String): AppReleaseInfo? {
            if (jsonBody.isBlank()) return null
            return try {
                val root = JSONObject(jsonBody)
                if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) {
                    return null
                }

                val tagName = root.optString("tag_name", "").trim()
                val normalized = AppVersionComparator.normalizeVersion(tagName)
                if (tagName.isBlank() || normalized.isBlank()) return null

                val rawHtmlUrl = root.optString("html_url", "").trim()
                val releasePageUrl = if (TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(rawHtmlUrl)) {
                    rawHtmlUrl
                } else {
                    FALLBACK_RELEASES_PAGE_URL
                }

                val releaseName = root.optString("name", "").trim().ifBlank { "ZuneAmp $tagName" }
                val changelogBody = root.optString("body", "").trim()
                val publishedAtIso = root.optString("published_at", "").trim()

                var bestApkUrl: String? = null
                var bestApkName: String? = null
                var bestApkSize = 0L

                val assets = root.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val assetName = asset.optString("name", "").trim()
                        val downloadUrl = asset.optString("browser_download_url", "").trim()
                        if (!assetName.endsWith(".apk", ignoreCase = true)) continue
                        if (!TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(downloadUrl)) continue

                        val isPreferredZuneApk = assetName.contains("zuneamp", ignoreCase = true)
                        if (bestApkUrl == null || isPreferredZuneApk) {
                            bestApkUrl = downloadUrl
                            bestApkName = assetName
                            bestApkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                            if (isPreferredZuneApk) break
                        }
                    }
                }

                AppReleaseInfo(
                    tagName = tagName,
                    normalizedVersion = normalized,
                    releaseName = releaseName,
                    changelogBody = changelogBody,
                    publishedAtIso = publishedAtIso,
                    releasePageUrl = releasePageUrl,
                    apkDownloadUrl = bestApkUrl,
                    apkFileName = bestApkName,
                    apkSizeBytes = bestApkSize
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
