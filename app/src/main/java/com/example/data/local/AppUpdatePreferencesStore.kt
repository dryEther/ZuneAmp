package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.model.AppReleaseInfo
import com.example.model.TrustedUpdateUrlGuard
import org.json.JSONObject

/**
 * Persistence contract for release update check metadata, ETag caching, and dismissed version tags.
 */
interface AppUpdateStore {
    fun getLastCheckedAtMs(): Long
    fun setLastCheckedAtMs(timestampMs: Long)

    fun getCachedEtag(): String?
    fun setCachedEtag(etag: String?)

    fun getCachedRelease(): AppReleaseInfo?
    fun saveCachedRelease(release: AppReleaseInfo?)

    fun getDismissedVersionTag(): String?
    fun setDismissedVersionTag(tagName: String?)
}

/**
 * SharedPreferences-backed store for ZuneAmp's daily GitHub release update check preferences.
 */
class SharedPreferencesAppUpdateStore(context: Context) : AppUpdateStore {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    override fun getLastCheckedAtMs(): Long = prefs.getLong(KEY_LAST_CHECKED_AT_MS, 0L)

    override fun setLastCheckedAtMs(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_CHECKED_AT_MS, timestampMs).apply()
    }

    override fun getCachedEtag(): String? = prefs.getString(KEY_CACHED_ETAG, null)?.takeIf { it.isNotBlank() }

    override fun setCachedEtag(etag: String?) {
        prefs.edit().apply {
            if (etag.isNullOrBlank()) remove(KEY_CACHED_ETAG) else putString(KEY_CACHED_ETAG, etag)
        }.apply()
    }

    override fun getCachedRelease(): AppReleaseInfo? {
        val raw = prefs.getString(KEY_CACHED_RELEASE_JSON, null) ?: return null
        return deserializeRelease(raw)
    }

    override fun saveCachedRelease(release: AppReleaseInfo?) {
        prefs.edit().apply {
            if (release == null) {
                remove(KEY_CACHED_RELEASE_JSON)
            } else {
                putString(KEY_CACHED_RELEASE_JSON, serializeRelease(release))
            }
        }.apply()
    }

    override fun getDismissedVersionTag(): String? =
        prefs.getString(KEY_DISMISSED_VERSION_TAG, null)?.takeIf { it.isNotBlank() }

    override fun setDismissedVersionTag(tagName: String?) {
        prefs.edit().apply {
            if (tagName.isNullOrBlank()) remove(KEY_DISMISSED_VERSION_TAG)
            else putString(KEY_DISMISSED_VERSION_TAG, tagName)
        }.apply()
    }

    companion object {
        private const val PREFS_NAME = "zune_app_update_prefs_v1"
        private const val KEY_LAST_CHECKED_AT_MS = "last_checked_at_ms"
        private const val KEY_CACHED_ETAG = "cached_etag"
        private const val KEY_CACHED_RELEASE_JSON = "cached_release_json"
        private const val KEY_DISMISSED_VERSION_TAG = "dismissed_version_tag"

        fun serializeRelease(release: AppReleaseInfo): String {
            return JSONObject().apply {
                put("tagName", release.tagName)
                put("normalizedVersion", release.normalizedVersion)
                put("releaseName", release.releaseName)
                put("changelogBody", release.changelogBody)
                put("publishedAtIso", release.publishedAtIso)
                put("releasePageUrl", release.releasePageUrl)
                put("apkDownloadUrl", release.apkDownloadUrl ?: "")
                put("apkFileName", release.apkFileName ?: "")
                put("apkSizeBytes", release.apkSizeBytes)
            }.toString()
        }

        fun deserializeRelease(rawJson: String): AppReleaseInfo? {
            if (rawJson.isBlank()) return null
            return try {
                val obj = JSONObject(rawJson)
                val tagName = obj.optString("tagName", "").trim()
                val normalized = obj.optString("normalizedVersion", "").trim()
                val pageUrl = obj.optString("releasePageUrl", "").trim()
                if (tagName.isBlank() || normalized.isBlank() || !TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(pageUrl)) {
                    return null
                }
                val apkUrl = obj.optString("apkDownloadUrl", "").trim()
                    .takeIf { TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(it) }
                val apkName = obj.optString("apkFileName", "").trim().ifBlank { null }
                AppReleaseInfo(
                    tagName = tagName,
                    normalizedVersion = normalized,
                    releaseName = obj.optString("releaseName", tagName).trim().ifBlank { tagName },
                    changelogBody = obj.optString("changelogBody", ""),
                    publishedAtIso = obj.optString("publishedAtIso", ""),
                    releasePageUrl = pageUrl,
                    apkDownloadUrl = apkUrl,
                    apkFileName = apkName,
                    apkSizeBytes = obj.optLong("apkSizeBytes", 0L).coerceAtLeast(0L)
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
