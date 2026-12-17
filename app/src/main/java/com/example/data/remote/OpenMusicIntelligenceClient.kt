package com.example.data.remote

import android.content.Context
import android.content.SharedPreferences
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * A fresh music release reported by ListenBrainz Explore Fresh Releases or MusicBrainz.
 */
data class FreshReleaseEntry(
    val releaseName: String,
    val artistName: String,
    val releaseDate: String = "",
    val releaseMbid: String = "",
    val confidence: Int = 1
)

/**
 * A similar artist recommendation returned by ListenBrainz Labs Similar Artists.
 */
data class SimilarArtistEntry(
    val name: String,
    val score: Int = 0,
    val mbid: String = ""
)

/**
 * Zero-setup, zero-API-key open music intelligence client powered by:
 * - **ListenBrainz Explore Fresh Releases** (`api.listenbrainz.org/1/explore/fresh-releases/`)
 * - **ListenBrainz Labs Similar Artists** (`labs.api.listenbrainz.org/similar-artists`)
 * - **MusicBrainz Web Service v2** (`musicbrainz.org/ws/2/artist/...`)
 *
 * Strictly obeys MusicBrainz & ListenBrainz API etiquette:
 * - Sends an identifying `User-Agent: ZuneAmp/1.0 (https://zuneamp.app)`.
 * - Serializes MusicBrainz calls behind a coroutine [Mutex] with >= 1,100 ms spacing (<= 1 req/s).
 * - Caches all responses locally in SharedPreferences for 24 hours so repeated refreshes stay instant
 *   and continue working offline.
 */
class OpenMusicIntelligenceClient(
    context: Context? = null
) {
    private val prefs: SharedPreferences? = context?.applicationContext?.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val httpClient: OkHttpClient = ZuneHttpClientProvider.publicHttpsClientBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    private val musicBrainzRateLimiter = Mutex()
    @Volatile
    private var lastMusicBrainzRequestAtMs: Long = 0L

    /**
     * Fetches globally notable fresh releases from the last [days] days via ListenBrainz.
     * Returns cached entries immediately when within the 24-hour TTL.
     */
    suspend fun fetchFreshReleases(
        days: Int = 30,
        forceRefresh: Boolean = false
    ): List<FreshReleaseEntry> = withContext(Dispatchers.IO) {
        val clampedDays = days.coerceIn(7, 90)
        val cacheKey = "lb_fresh_releases_$clampedDays"
        if (!forceRefresh) {
            readCachedJson(cacheKey, CACHE_TTL_MS)?.let { cached ->
                val parsed = parseListenBrainzFreshReleasesJson(cached)
                if (parsed.isNotEmpty()) return@withContext parsed
            }
        }

        val url = "https://api.listenbrainz.org/1/explore/fresh-releases/?days=$clampedDays&sort=confidence&future=false"
        val body = executeGet(url)
        if (!body.isNullOrBlank()) {
            val parsed = parseListenBrainzFreshReleasesJson(body)
            if (parsed.isNotEmpty()) {
                writeCachedJson(cacheKey, body)
                return@withContext parsed
            }
        }

        // Fall back to stale cache if offline
        readCachedJson(cacheKey, Long.MAX_VALUE)?.let { stale ->
            parseListenBrainzFreshReleasesJson(stale)
        } ?: emptyList()
    }

    /**
     * Resolves a MusicBrainz Artist MBID for [artistName], using the 24-hour local cache and
     * enforcing MusicBrainz's strict 1 request/second guideline.
     */
    suspend fun resolveArtistMbid(artistName: String): String? = withContext(Dispatchers.IO) {
        val normalized = normalizeArtistForMatch(artistName)
        if (normalized.isBlank()) return@withContext null

        val cacheKey = "mb_artist_mbid_$normalized"
        readCachedJson(cacheKey, MBID_CACHE_TTL_MS)?.let { cached ->
            return@withContext cached.takeIf { it != NEGATIVE_SENTINEL && it.isNotBlank() }
        }

        val encoded = URLEncoder.encode(artistName.trim(), "UTF-8")
        val url = "https://musicbrainz.org/ws/2/artist/?query=artist:%22$encoded%22&fmt=json&limit=3"
        val body = executeMusicBrainzGet(url)
        val mbid = if (!body.isNullOrBlank()) {
            parseMusicBrainzArtistSearchJson(body, artistName)
        } else {
            null
        }
        writeCachedJson(cacheKey, mbid ?: NEGATIVE_SENTINEL)
        mbid
    }

    /**
     * Fetches similar artists for [artistName] by resolving its MusicBrainz MBID and querying
     * ListenBrainz Labs' public session-based collaborative filtering dataset.
     */
    suspend fun fetchSimilarArtists(
        artistName: String,
        limit: Int = 20,
        forceRefresh: Boolean = false
    ): List<SimilarArtistEntry> = withContext(Dispatchers.IO) {
        val normalized = normalizeArtistForMatch(artistName)
        if (normalized.isBlank()) return@withContext emptyList()

        val cacheKey = "lb_similar_artists_$normalized"
        if (!forceRefresh) {
            readCachedJson(cacheKey, CACHE_TTL_MS)?.let { cached ->
                val parsed = parseListenBrainzSimilarArtistsJson(cached)
                if (parsed.isNotEmpty() || cached == "[]") {
                    return@withContext parsed.take(limit)
                }
            }
        }

        val mbid = resolveArtistMbid(artistName) ?: return@withContext emptyList()
        val url = "https://labs.api.listenbrainz.org/similar-artists/json" +
            "?artist_mbids=$mbid" +
            "&algorithm=session_based_days_9000_session_300_contribution_5_threshold_15_limit_50_skip_30"

        val body = executeGet(url)
        if (!body.isNullOrBlank()) {
            val parsed = parseListenBrainzSimilarArtistsJson(body)
            writeCachedJson(cacheKey, body)
            if (parsed.isNotEmpty()) {
                return@withContext parsed.take(limit)
            }
        }

        readCachedJson(cacheKey, Long.MAX_VALUE)?.let { stale ->
            parseListenBrainzSimilarArtistsJson(stale).take(limit)
        } ?: emptyList()
    }

    /**
     * Fetches recent release groups for a favorite artist via MusicBrainz (strictly cached 24h).
     */
    suspend fun fetchArtistRecentReleases(
        artistName: String,
        forceRefresh: Boolean = false
    ): List<FreshReleaseEntry> = withContext(Dispatchers.IO) {
        val normalized = normalizeArtistForMatch(artistName)
        if (normalized.isBlank()) return@withContext emptyList()

        val cacheKey = "mb_artist_releases_$normalized"
        if (!forceRefresh) {
            readCachedJson(cacheKey, CACHE_TTL_MS)?.let { cached ->
                return@withContext parseMusicBrainzReleaseGroupsJson(cached, artistName)
            }
        }

        val mbid = resolveArtistMbid(artistName) ?: return@withContext emptyList()
        val url = "https://musicbrainz.org/ws/2/artist/$mbid?inc=release-groups&fmt=json"
        val body = executeMusicBrainzGet(url)
        if (!body.isNullOrBlank()) {
            writeCachedJson(cacheKey, body)
            return@withContext parseMusicBrainzReleaseGroupsJson(body, artistName)
        }

        readCachedJson(cacheKey, Long.MAX_VALUE)?.let { stale ->
            parseMusicBrainzReleaseGroupsJson(stale, artistName)
        } ?: emptyList()
    }

    private suspend fun executeMusicBrainzGet(url: String): String? {
        return musicBrainzRateLimiter.withLock {
            val elapsed = System.currentTimeMillis() - lastMusicBrainzRequestAtMs
            if (elapsed < MUSICBRAINZ_MIN_SPACING_MS) {
                delay(MUSICBRAINZ_MIN_SPACING_MS - elapsed)
            }
            lastMusicBrainzRequestAtMs = System.currentTimeMillis()
            executeGet(url)
        }
    }

    private fun executeGet(url: String): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readCachedJson(key: String, ttlMs: Long): String? {
        val store = prefs ?: return null
        val savedAt = store.getLong("${key}_ts", 0L)
        if (savedAt <= 0L) return null
        if (ttlMs != Long.MAX_VALUE && System.currentTimeMillis() - savedAt > ttlMs) {
            return null
        }
        return store.getString(key, null)
    }

    private fun writeCachedJson(key: String, payload: String) {
        val store = prefs ?: return
        try {
            store.edit()
                .putString(key, payload)
                .putLong("${key}_ts", System.currentTimeMillis())
                .apply()
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val PREFS_NAME = "zune_open_music_intel_cache_v1"
        private const val USER_AGENT = "ZuneAmp/1.0 (https://zuneamp.app)"
        private const val MUSICBRAINZ_MIN_SPACING_MS = 1_100L
        private const val CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        private const val MBID_CACHE_TTL_MS = 14L * 24L * 60L * 60L * 1000L
        private const val NEGATIVE_SENTINEL = "__NONE__"

        fun normalizeArtistForMatch(raw: String): String {
            return raw
                .trim()
                .lowercase(Locale.US)
                .replace(Regex("""\b(feat\.?|ft\.?|featuring)\b.*$"""), "")
                .replace(Regex("""^the\s+"""), "")
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        /**
         * Parses ListenBrainz `/1/explore/fresh-releases/` JSON payload into [FreshReleaseEntry] items.
         */
        fun parseListenBrainzFreshReleasesJson(rawJson: String): List<FreshReleaseEntry> {
            return try {
                val root = JSONObject(rawJson)
                val payload = root.optJSONObject("payload") ?: root
                val releases = payload.optJSONArray("releases") ?: return emptyList()
                val results = ArrayList<FreshReleaseEntry>(releases.length().coerceAtMost(250))
                for (i in 0 until releases.length()) {
                    val obj = releases.optJSONObject(i) ?: continue
                    val releaseName = obj.optString("release_name", "").trim()
                    val artistName = obj.optString("artist_credit_name", "").trim()
                    if (releaseName.isBlank() || artistName.isBlank()) continue
                    results.add(
                        FreshReleaseEntry(
                            releaseName = releaseName,
                            artistName = artistName,
                            releaseDate = obj.optString("release_date", "").trim(),
                            releaseMbid = obj.optString("release_mbid", "").trim(),
                            confidence = obj.optInt("confidence", 1)
                        )
                    )
                }
                results
            } catch (_: Throwable) {
                emptyList()
            }
        }

        /**
         * Parses ListenBrainz Labs `/similar-artists/json` JSON array into [SimilarArtistEntry] items.
         */
        fun parseListenBrainzSimilarArtistsJson(rawJson: String): List<SimilarArtistEntry> {
            return try {
                val trimmed = rawJson.trim()
                val array = when {
                    trimmed.startsWith("[") -> JSONArray(trimmed)
                    trimmed.startsWith("{") -> {
                        val obj = JSONObject(trimmed)
                        obj.optJSONArray("data")
                            ?: obj.optJSONArray("artists")
                            ?: obj.optJSONArray("payload")
                            ?: return emptyList()
                    }
                    else -> return emptyList()
                }
                val results = ArrayList<SimilarArtistEntry>(array.length())
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "")
                        .ifBlank { obj.optString("artist_name", "") }
                        .trim()
                    if (name.isBlank()) continue
                    results.add(
                        SimilarArtistEntry(
                            name = name,
                            score = obj.optInt("score", 0),
                            mbid = obj.optString("artist_mbid", "").trim()
                        )
                    )
                }
                results.sortedByDescending { it.score }
            } catch (_: Throwable) {
                emptyList()
            }
        }

        /**
         * Parses MusicBrainz `/ws/2/artist/?query=...&fmt=json` response and picks the highest-confidence
         * matching artist MBID.
         */
        fun parseMusicBrainzArtistSearchJson(rawJson: String, targetArtistName: String): String? {
            return try {
                val root = JSONObject(rawJson)
                val artists = root.optJSONArray("artists") ?: return null
                val targetNorm = normalizeArtistForMatch(targetArtistName)
                var bestMbid: String? = null
                var bestScore = -1
                for (i in 0 until artists.length()) {
                    val obj = artists.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val name = obj.optString("name", "").trim()
                    val score = obj.optInt("score", 0)
                    if (id.isBlank() || name.isBlank()) continue
                    val exactBoost = if (normalizeArtistForMatch(name) == targetNorm) 100 else 0
                    val total = score + exactBoost
                    if (total > bestScore && score >= 75) {
                        bestScore = total
                        bestMbid = id
                    }
                }
                bestMbid
            } catch (_: Throwable) {
                null
            }
        }

        /**
         * Parses MusicBrainz `/ws/2/artist/{mbid}?inc=release-groups&fmt=json` into recent [FreshReleaseEntry] items.
         */
        fun parseMusicBrainzReleaseGroupsJson(
            rawJson: String,
            artistName: String
        ): List<FreshReleaseEntry> {
            return try {
                val root = JSONObject(rawJson)
                val groups = root.optJSONArray("release-groups") ?: return emptyList()
                val results = ArrayList<FreshReleaseEntry>(groups.length())
                for (i in 0 until groups.length()) {
                    val obj = groups.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim()
                    val date = obj.optString("first-release-date", "").trim()
                    val primaryType = obj.optString("primary-type", "").trim()
                    if (title.isBlank()) continue
                    if (primaryType.isNotBlank() &&
                        !primaryType.equals("Album", ignoreCase = true) &&
                        !primaryType.equals("EP", ignoreCase = true) &&
                        !primaryType.equals("Single", ignoreCase = true)
                    ) {
                        continue
                    }
                    results.add(
                        FreshReleaseEntry(
                            releaseName = title,
                            artistName = artistName,
                            releaseDate = date,
                            releaseMbid = obj.optString("id", "").trim(),
                            confidence = 2
                        )
                    )
                }
                results.sortedByDescending { it.releaseDate }
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }
}
