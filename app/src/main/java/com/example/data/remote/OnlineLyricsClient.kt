package com.example.data.remote

import android.net.Uri
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Result of resolving lyrics from local cache, Plex server, or free online sources.
 */
data class ResolvedLyrics(
    val text: String,
    val syncedLrc: String = "",
    val source: String // e.g., "Local Cache (Synced)", "Plex Server (Synced)", "LRCLIB (Synced)", "LRCLIB", "Lyrics.ovh", "ChartLyrics"
) {
    val hasSyncedLines: Boolean
        get() = syncedLrc.isNotBlank() || LrcParser.containsLrcTimestamps(text)
}

data class SyncedLyricLine(
    val timestampMs: Long,
    val text: String
)

object LrcParser {
    private val SINGLE_TAG_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_TAG_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_REGEX = Regex("""^\[(ti|ar|al|by|re|ve|length|offset):.*]$""", RegexOption.IGNORE_CASE)

    fun containsLrcTimestamps(raw: String): Boolean {
        if (raw.isBlank() || !raw.contains('[')) return false
        return raw.lineSequence().any { SINGLE_TAG_REGEX.containsMatchIn(it) }
    }

    /**
     * Parses LRC-formatted text (including multi-timestamp lines like `[00:12.00][00:45.00]Lyric`
     * and `[offset:+/-ms]` tags) into sorted [SyncedLyricLine] entries.
     */
    fun parseSyncedLines(raw: String): List<SyncedLyricLine> {
        if (raw.isBlank() || !raw.contains('[')) return emptyList()
        var offsetMs = 0L
        val lines = ArrayList<SyncedLyricLine>(64)

        for (rawLine in raw.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val offsetMatch = OFFSET_TAG_REGEX.find(trimmed)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            val matches = SINGLE_TAG_REGEX.findAll(trimmed).toList()
            if (matches.isEmpty()) continue

            val lastMatch = matches.last()
            val lyricText = trimmed.substring(lastMatch.range.last + 1).trim()
            if (lyricText.isEmpty()) continue

            for (match in matches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: 0L
                val seconds = match.groupValues[2].toLongOrNull() ?: 0L
                val fractionStr = match.groupValues[3]
                val millis = when (fractionStr.length) {
                    1 -> (fractionStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fractionStr.toLongOrNull() ?: 0L) * 10L
                    3 -> fractionStr.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val totalMs = ((minutes * 60_000L) + (seconds * 1_000L) + millis - offsetMs).coerceAtLeast(0L)
                lines.add(SyncedLyricLine(timestampMs = totalMs, text = lyricText))
            }
        }

        if (lines.size <= 1) return lines
        lines.sortBy { it.timestampMs }
        return lines
    }

    /**
     * Binary search (`O(log N)`) to find the active synced lyric line index for [positionMs].
     * Returns `-1` if [lines] is empty or playback hasn't reached the first timestamp yet.
     */
    fun findActiveLineIndex(lines: List<SyncedLyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.size - 1
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timestampMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /**
     * Computes the normalized progress (`0.0f..1.0f`) through the currently active lyric line
     * for smooth real-time karaoke/teleprompter highlighting.
     */
    fun computeLineProgress(
        lines: List<SyncedLyricLine>,
        activeIndex: Int,
        positionMs: Long,
        trackDurationMs: Long = 0L
    ): Float {
        if (activeIndex !in lines.indices) return 0f
        val startMs = lines[activeIndex].timestampMs
        val endMs = if (activeIndex + 1 < lines.size) {
            lines[activeIndex + 1].timestampMs
        } else {
            val fallbackEnd = startMs + 6_000L
            if (trackDurationMs > startMs) minOf(trackDurationMs, fallbackEnd) else fallbackEnd
        }
        val span = (endMs - startMs).coerceAtLeast(250L)
        return ((positionMs - startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Strips `[mm:ss.xx]` timestamps and metadata headers from LRC content to produce clean readable lyrics.
     */
    fun stripTimestamps(raw: String): String {
        if (raw.isBlank()) return ""
        if (!containsLrcTimestamps(raw)) return raw.trim()
        return raw.lineSequence()
            .map { line ->
                val trimmed = line.trim()
                if (METADATA_TAG_REGEX.matches(trimmed)) {
                    ""
                } else {
                    SINGLE_TAG_REGEX.replace(trimmed, "").trim()
                }
            }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
    }
}

/**
 * High-speed concurrent online lyrics resolver with in-memory caching and parallel provider racing:
 * 1. LRCLIB (`https://lrclib.net/api/get` & `https://lrclib.net/api/search`) — synced LRC & plain lyrics
 * 2. Lyrics.ovh (`https://api.lyrics.ovh/v1/{artist}/{title}`) — plain lyrics
 * 3. ChartLyrics (`http://api.chartlyrics.com/apiv1.asmx/SearchLyricDirect`) — XML lyrics fallback
 *
 * All candidate requests are raced concurrently with tight timeouts (2.2s connect / 2.8s read),
 * returning immediately the moment a synced LRC response arrives and cancelling slower requests.
 */
class OnlineLyricsClient(
    private val httpClient: OkHttpClient = buildFastLyricsHttpClient()
) {

    private val userAgent = "ZuneAmpAndroid/23.0 (https://github.com/aistudio/zuneamp)"

    fun getCachedInMemory(artist: String, title: String): ResolvedLyrics? {
        return getSharedCachedInMemory(artist, title)
    }

    fun putInMemoryCache(artist: String, title: String, resolved: ResolvedLyrics) {
        putSharedInMemoryCache(artist, title, resolved)
    }

    suspend fun fetchOnlineLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L
    ): ResolvedLyrics? = withContext(Dispatchers.IO) {
        val rawTitle = title.trim()
        val rawArtist = artist.trim()
        if (rawTitle.isBlank()) return@withContext null

        val cleanedTitle = cleanTrackTitle(rawTitle)
        val primaryArtist = cleanArtistName(rawArtist)
        val durationSeconds = (durationMs / 1000L).toInt()

        // 0. Check 0ms in-memory cache first
        getCachedInMemory(primaryArtist, cleanedTitle)?.let { cached ->
            if (cached.hasSyncedLines) return@withContext cached
        }
        getCachedInMemory(rawArtist, rawTitle)?.let { cached ->
            if (cached.hasSyncedLines) return@withContext cached
        }

        // Build concurrent tasks prioritized by synced LRC capability
        val tasks = buildList<suspend () -> ResolvedLyrics?> {
            // Task 1: LRCLIB direct exact match (fastest endpoint, ~150-250ms)
            if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)) {
                add {
                    fetchLrcLibDirectGet(
                        artist = primaryArtist,
                        title = rawTitle,
                        album = album.trim(),
                        durationSeconds = durationSeconds
                    )
                }
                if (cleanedTitle != rawTitle && cleanedTitle.isNotBlank()) {
                    add {
                        fetchLrcLibDirectGet(
                            artist = primaryArtist,
                            title = cleanedTitle,
                            album = "",
                            durationSeconds = durationSeconds
                        )
                    }
                }
            }

            // Task 2: LRCLIB structured track + artist search
            if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)) {
                val searchUrl = "https://lrclib.net/api/search?track_name=${Uri.encode(cleanedTitle.ifBlank { rawTitle })}&artist_name=${Uri.encode(primaryArtist)}"
                add {
                    executeGetJsonArray(searchUrl)?.let { selectBestLrcLibMatch(it, durationSeconds) }
                }
            }

            // Task 3: LRCLIB full-text query search
            val queryStr = if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)) {
                "$primaryArtist ${cleanedTitle.ifBlank { rawTitle }}"
            } else {
                cleanedTitle.ifBlank { rawTitle }
            }
            val queryUrl = "https://lrclib.net/api/search?q=${Uri.encode(queryStr)}"
            add {
                executeGetJsonArray(queryUrl)?.let { selectBestLrcLibMatch(it, durationSeconds) }
            }

            // Task 4: Lyrics.ovh fast parallel fallback
            if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)) {
                add {
                    fetchFromLyricsOvh(primaryArtist, cleanedTitle.ifBlank { rawTitle })
                }
            }
        }

        val racedResult = raceLyricsProviders(tasks)
        if (racedResult != null) {
            putInMemoryCache(primaryArtist, cleanedTitle, racedResult)
            putInMemoryCache(rawArtist, rawTitle, racedResult)
            return@withContext racedResult
        }

        // Final fast fallback to ChartLyrics only if all primary concurrent providers returned nothing
        val chartFallback = withTimeoutOrNull(2200L) {
            fetchFromChartLyrics(primaryArtist, cleanedTitle.ifBlank { rawTitle })
        }
        if (chartFallback != null) {
            putInMemoryCache(primaryArtist, cleanedTitle, chartFallback)
            putInMemoryCache(rawArtist, rawTitle, chartFallback)
            return@withContext chartFallback
        }

        getCachedInMemory(primaryArtist, cleanedTitle) ?: getCachedInMemory(rawArtist, rawTitle)
    }

    /**
     * Searches online lyrics providers (LRCLIB, Lyrics.ovh, ChartLyrics) specifically for
     * **English-font (Latin-script / Romanized)** lyrics when a song's lyrics are not in English.
     *
     * Queries standard and Romanized/English search variants concurrently and filters every
     * candidate through [LyricsScriptDetector.isEnglishFontLyrics] so only genuine English-font
     * lyrics are returned.
     */
    suspend fun fetchEnglishFontLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L
    ): ResolvedLyrics? = withContext(Dispatchers.IO) {
        val rawTitle = title.trim()
        val rawArtist = artist.trim()
        if (rawTitle.isBlank()) return@withContext null

        val cleanedTitle = cleanTrackTitle(rawTitle)
        val primaryArtist = cleanArtistName(rawArtist)
        val durationSeconds = (durationMs / 1000L).toInt()

        // 0. Check 0ms English-font in-memory cache first
        getSharedEnglishFontCached(primaryArtist, cleanedTitle)?.let { return@withContext it }
        getSharedEnglishFontCached(rawArtist, rawTitle)?.let { return@withContext it }

        // Also check if standard cache already holds an English-font version
        getCachedInMemory(primaryArtist, cleanedTitle)?.let { cached ->
            if (LyricsScriptDetector.isEnglishFontLyrics(cached.text)) {
                val tagged = tagAsEnglishFontSource(cached)
                putSharedEnglishFontCache(primaryArtist, cleanedTitle, tagged)
                return@withContext tagged
            }
        }

        // If title or artist metadata itself is in non-English script, also generate Romanized query terms
        val romanizedTitle = if (LyricsScriptDetector.analyze(cleanedTitle).hasNonEnglishScript) {
            LyricsScriptDetector.transliterateToEnglishFont(cleanedTitle)
        } else {
            cleanedTitle
        }
        val romanizedArtist = if (LyricsScriptDetector.analyze(primaryArtist).hasNonEnglishScript) {
            LyricsScriptDetector.transliterateToEnglishFont(primaryArtist)
        } else {
            primaryArtist
        }

        val tasks = buildList<suspend () -> ResolvedLyrics?> {
            val effectiveTitle = cleanedTitle.ifBlank { rawTitle }
            val hasArtist = primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)

            // 1. LRCLIB structured search filtered strictly to English-font candidates
            if (hasArtist) {
                val searchUrl = "https://lrclib.net/api/search?track_name=${Uri.encode(effectiveTitle)}&artist_name=${Uri.encode(primaryArtist)}"
                add {
                    executeGetJsonArray(searchUrl)?.let {
                        selectBestLrcLibMatch(it, durationSeconds, requireEnglishFont = true)
                    }
                }
            }

            // 2. LRCLIB full-text search filtered strictly to English-font candidates
            val baseQuery = if (hasArtist) "$primaryArtist $effectiveTitle" else effectiveTitle
            val queryUrl = "https://lrclib.net/api/search?q=${Uri.encode(baseQuery)}"
            add {
                executeGetJsonArray(queryUrl)?.let {
                    selectBestLrcLibMatch(it, durationSeconds, requireEnglishFont = true)
                }
            }

            // 3. LRCLIB Romanized / English-font variant searches
            val romanizedQuery = if (hasArtist) "$romanizedArtist $romanizedTitle romanized" else "$romanizedTitle romanized"
            val romanizedUrl = "https://lrclib.net/api/search?q=${Uri.encode(romanizedQuery)}"
            add {
                executeGetJsonArray(romanizedUrl)?.let {
                    selectBestLrcLibMatch(it, durationSeconds, requireEnglishFont = true)
                }
            }

            if (romanizedTitle != effectiveTitle || romanizedArtist != primaryArtist) {
                val translitBaseQuery = if (romanizedArtist.isNotBlank()) "$romanizedArtist $romanizedTitle" else romanizedTitle
                val translitUrl = "https://lrclib.net/api/search?q=${Uri.encode(translitBaseQuery)}"
                add {
                    executeGetJsonArray(translitUrl)?.let {
                        selectBestLrcLibMatch(it, durationSeconds, requireEnglishFont = true)
                    }
                }
            }

            // 4. Lyrics.ovh verified for English font
            if (hasArtist) {
                add {
                    fetchFromLyricsOvh(primaryArtist, effectiveTitle)
                        ?.takeIf { LyricsScriptDetector.isEnglishFontLyrics(it.text) }
                }
                if (romanizedArtist != primaryArtist || romanizedTitle != effectiveTitle) {
                    add {
                        fetchFromLyricsOvh(romanizedArtist, romanizedTitle)
                            ?.takeIf { LyricsScriptDetector.isEnglishFontLyrics(it.text) }
                    }
                }
            }
        }

        val raced = raceLyricsProviders(tasks)
            ?.takeIf { LyricsScriptDetector.isEnglishFontLyrics(it.text) }
        if (raced != null) {
            val tagged = tagAsEnglishFontSource(raced)
            putSharedEnglishFontCache(primaryArtist, cleanedTitle, tagged)
            putSharedEnglishFontCache(rawArtist, rawTitle, tagged)
            return@withContext tagged
        }

        val chartFallback = withTimeoutOrNull(2200L) {
            fetchFromChartLyrics(primaryArtist, cleanedTitle.ifBlank { rawTitle })
                ?.takeIf { LyricsScriptDetector.isEnglishFontLyrics(it.text) }
        }
        if (chartFallback != null) {
            val tagged = tagAsEnglishFontSource(chartFallback)
            putSharedEnglishFontCache(primaryArtist, cleanedTitle, tagged)
            putSharedEnglishFontCache(rawArtist, rawTitle, tagged)
            return@withContext tagged
        }

        null
    }

    private fun tagAsEnglishFontSource(resolved: ResolvedLyrics): ResolvedLyrics {
        if (resolved.source.contains("EN Font", ignoreCase = true)) return resolved
        val newSource = if (resolved.source.endsWith("(Synced)")) {
            resolved.source.removeSuffix("(Synced)") + "(Synced • EN Font)"
        } else {
            "${resolved.source} (EN Font)"
        }
        return resolved.copy(source = newSource)
    }

    /**
     * Concurrently executes all [tasks] in parallel:
     * - Returns **immediately** as soon as any task yields a **synced LRC** (`hasSyncedLines == true`)
     *   in English font and cancels all remaining tasks.
     * - If a task yields a non-English synced LRC or plain lyrics first, records it and waits up to 380ms
     *   for any in-flight LRCLIB task to finish with an English-font synced LRC before returning.
     */
    private suspend fun raceLyricsProviders(
        tasks: List<suspend () -> ResolvedLyrics?>
    ): ResolvedLyrics? = coroutineScope {
        if (tasks.isEmpty()) return@coroutineScope null
        val channel = Channel<ResolvedLyrics?>(Channel.UNLIMITED)
        val jobs = tasks.map { task ->
            launch {
                val res = try {
                    withTimeoutOrNull(3400L) { task() }
                } catch (_: Exception) {
                    null
                }
                channel.send(res)
            }
        }

        var firstSyncedResult: ResolvedLyrics? = null
        var firstPlainResult: ResolvedLyrics? = null
        var remaining = tasks.size

        while (remaining > 0) {
            val next = if (firstSyncedResult != null || firstPlainResult != null) {
                // We already have a fallback candidate ready; give in-flight LRCLIB requests a tiny 380ms window
                // to deliver an English-font synced LRC before returning immediately.
                withTimeoutOrNull(380L) { channel.receive() } ?: break
            } else {
                channel.receive()
            }
            remaining--

            if (next != null && next.text.isNotBlank()) {
                if (next.hasSyncedLines) {
                    if (LyricsScriptDetector.isEnglishFontLyrics(next.text)) {
                        // Instant win: synced English-font LRC found! Cancel all other requests immediately.
                        jobs.forEach { it.cancel() }
                        channel.close()
                        return@coroutineScope next
                    } else if (firstSyncedResult == null) {
                        firstSyncedResult = next
                    }
                } else if (firstPlainResult == null ||
                    (!LyricsScriptDetector.isEnglishFontLyrics(firstPlainResult.text) &&
                        LyricsScriptDetector.isEnglishFontLyrics(next.text))
                ) {
                    firstPlainResult = next
                }
            }
        }

        jobs.forEach { it.cancel() }
        channel.close()
        firstSyncedResult ?: firstPlainResult
    }

    private fun fetchLrcLibDirectGet(
        artist: String,
        title: String,
        album: String,
        durationSeconds: Int
    ): ResolvedLyrics? {
        val getUrl = buildString {
            append("https://lrclib.net/api/get")
            append("?artist_name=").append(Uri.encode(artist))
            append("&track_name=").append(Uri.encode(title))
            if (album.isNotBlank() && !album.equals("Unknown Album", ignoreCase = true)) {
                append("&album_name=").append(Uri.encode(album))
            }
            if (durationSeconds > 0) {
                append("&duration=").append(durationSeconds)
            }
        }
        return executeGetJsonObject(getUrl)?.let { parseLrcLibObject(it) }
    }

    internal fun selectBestLrcLibMatch(
        array: JSONArray,
        targetDurationSec: Int,
        requireEnglishFont: Boolean = false
    ): ResolvedLyrics? {
        if (array.length() == 0) return null
        var bestEnglishSynced: JSONObject? = null
        var bestEnglishSyncedDelta = Int.MAX_VALUE
        var bestAnySynced: JSONObject? = null
        var bestAnySyncedDelta = Int.MAX_VALUE

        var bestEnglishPlain: JSONObject? = null
        var bestEnglishPlainDelta = Int.MAX_VALUE
        var bestAnyPlain: JSONObject? = null
        var bestAnyPlainDelta = Int.MAX_VALUE

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optBoolean("instrumental", false)) continue
            val synced = if (item.isNull("syncedLyrics")) "" else item.optString("syncedLyrics", "").trim()
            val plain = if (item.isNull("plainLyrics")) "" else item.optString("plainLyrics", "").trim()
            val itemDur = item.optDouble("duration", 0.0).toInt()
            val delta = if (targetDurationSec > 0 && itemDur > 0) abs(itemDur - targetDurationSec) else i

            if (synced.isNotEmpty() && synced != "null") {
                val isEn = LyricsScriptDetector.isEnglishFontLyrics(synced)
                if (isEn && delta < bestEnglishSyncedDelta) {
                    bestEnglishSynced = item
                    bestEnglishSyncedDelta = delta
                }
                if (!requireEnglishFont && delta < bestAnySyncedDelta) {
                    bestAnySynced = item
                    bestAnySyncedDelta = delta
                }
            }
            if (plain.isNotEmpty() && plain != "null") {
                val isEn = LyricsScriptDetector.isEnglishFontLyrics(plain)
                if (isEn && delta < bestEnglishPlainDelta) {
                    bestEnglishPlain = item
                    bestEnglishPlainDelta = delta
                }
                if (!requireEnglishFont && delta < bestAnyPlainDelta) {
                    bestAnyPlain = item
                    bestAnyPlainDelta = delta
                }
            }
        }

        if (requireEnglishFont) {
            bestEnglishSynced?.let { parseLrcLibObject(it)?.let { res -> return tagAsEnglishFontSource(res) } }
            bestEnglishPlain?.let { parseLrcLibObject(it)?.let { res -> return tagAsEnglishFontSource(res) } }
            return null
        }

        // Prefer English-font synced lyrics when within reasonable duration match (±6s)
        if (bestEnglishSynced != null && (bestAnySynced == null || bestEnglishSyncedDelta <= bestAnySyncedDelta + 6)) {
            parseLrcLibObject(bestEnglishSynced)?.let { return it }
        }
        bestAnySynced?.let { parseLrcLibObject(it)?.let { res -> return res } }

        if (bestEnglishPlain != null && (bestAnyPlain == null || bestEnglishPlainDelta <= bestAnyPlainDelta + 6)) {
            parseLrcLibObject(bestEnglishPlain)?.let { return it }
        }
        bestAnyPlain?.let { parseLrcLibObject(it)?.let { res -> return res } }
        return null
    }

    internal fun parseLrcLibObject(obj: JSONObject): ResolvedLyrics? {
        if (obj.optBoolean("instrumental", false)) {
            return ResolvedLyrics(
                text = "[Instrumental Track]",
                syncedLrc = "",
                source = "LRCLIB"
            )
        }
        val synced = if (obj.isNull("syncedLyrics")) "" else obj.optString("syncedLyrics", "").trim()
        val plain = if (obj.isNull("plainLyrics")) "" else obj.optString("plainLyrics", "").trim()

        if (synced.isNotEmpty() && synced != "null") {
            val cleanText = plain.ifEmpty { LrcParser.stripTimestamps(synced) }
            return ResolvedLyrics(
                text = synced,
                syncedLrc = synced,
                source = "LRCLIB (Synced)"
            ).let {
                if (cleanText.isBlank()) null else it
            }
        }
        if (plain.isNotEmpty() && plain != "null") {
            return ResolvedLyrics(
                text = plain,
                syncedLrc = "",
                source = "LRCLIB"
            )
        }
        return null
    }

    private fun fetchFromLyricsOvh(artist: String, title: String): ResolvedLyrics? {
        if (artist.isBlank() || title.isBlank() || artist.equals("Unknown Artist", ignoreCase = true)) return null
        val url = "https://api.lyrics.ovh/v1/${Uri.encode(artist)}/${Uri.encode(title)}"
        val obj = executeGetJsonObject(url) ?: return null
        val lyrics = obj.optString("lyrics", "").trim()
        if (lyrics.isNotBlank() && lyrics != "null") {
            val cleaned = lyrics
                .replace("\r\n", "\n")
                .replace(Regex("^Paroles de la chanson.*\\n+", RegexOption.IGNORE_CASE), "")
                .trim()
            if (cleaned.isNotBlank()) {
                return ResolvedLyrics(
                    text = cleaned,
                    syncedLrc = "",
                    source = "Lyrics.ovh"
                )
            }
        }
        return null
    }

    private fun fetchFromChartLyrics(artist: String, title: String): ResolvedLyrics? {
        if (artist.isBlank() || title.isBlank() || artist.equals("Unknown Artist", ignoreCase = true)) return null
        val url = "http://api.chartlyrics.com/apiv1.asmx/SearchLyricDirect?artist=${Uri.encode(artist)}&song=${Uri.encode(title)}"
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val xml = response.body?.string().orEmpty()
                val match = Regex("<Lyric>(.*?)</Lyric>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(xml)
                val extracted = match?.groupValues?.getOrNull(1)
                    ?.replace("&amp;", "&")
                    ?.replace("&quot;", "\"")
                    ?.replace("&apos;", "'")
                    ?.replace("&lt;", "<")
                    ?.replace("&gt;", ">")
                    ?.trim()
                    .orEmpty()
                if (extracted.length > 20) {
                    ResolvedLyrics(
                        text = extracted,
                        syncedLrc = "",
                        source = "ChartLyrics"
                    )
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun executeGetJsonObject(url: String): JSONObject? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) null else JSONObject(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun executeGetJsonArray(url: String): JSONArray? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) null else JSONArray(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        /**
         * Process-wide 0ms in-memory lyrics cache shared between background WorkManager
         * pre-fetching and the foreground Now Playing ViewModel.
         */
        private val sharedMemoryCache = ConcurrentHashMap<String, ResolvedLyrics>()
        private val sharedEnglishFontCache = ConcurrentHashMap<String, ResolvedLyrics>()

        fun getSharedCachedInMemory(artist: String, title: String): ResolvedLyrics? {
            val key = buildCacheKey(artist, title)
            if (key.isBlank()) return null
            return sharedMemoryCache[key]
        }

        fun putSharedInMemoryCache(artist: String, title: String, resolved: ResolvedLyrics) {
            val key = buildCacheKey(artist, title)
            if (key.isNotBlank() && resolved.text.isNotBlank()) {
                val existing = sharedMemoryCache[key]
                if (existing == null || (!existing.hasSyncedLines && resolved.hasSyncedLines)) {
                    sharedMemoryCache[key] = resolved
                }
            }
        }

        fun getSharedEnglishFontCached(artist: String, title: String): ResolvedLyrics? {
            val key = buildCacheKey(artist, title)
            if (key.isBlank()) return null
            return sharedEnglishFontCache[key]
        }

        fun putSharedEnglishFontCache(artist: String, title: String, resolved: ResolvedLyrics) {
            val key = buildCacheKey(artist, title)
            if (key.isNotBlank() && resolved.text.isNotBlank()) {
                val existing = sharedEnglishFontCache[key]
                if (existing == null || (!existing.hasSyncedLines && resolved.hasSyncedLines)) {
                    sharedEnglishFontCache[key] = resolved
                }
            }
        }

        fun clearSharedMemoryCache() {
            sharedMemoryCache.clear()
            sharedEnglishFontCache.clear()
        }

        fun buildFastLyricsHttpClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 12
            }
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
                .connectTimeout(2200, TimeUnit.MILLISECONDS)
                .readTimeout(2800, TimeUnit.MILLISECONDS)
                .callTimeout(3500, TimeUnit.MILLISECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        fun buildCacheKey(artist: String, title: String): String {
            val cleanA = cleanArtistName(artist).lowercase().trim()
            val cleanT = cleanTrackTitle(title).lowercase().trim()
            if (cleanT.isBlank()) return ""
            return "$cleanA|$cleanT"
        }

        /**
         * Strips common parenthetical/bracketed edition tags like "(Reprise)", "(Remastered 2020)",
         * "[feat. Artist]", "- Radio Edit", etc. so online lyrics search finds the base song.
         */
        fun cleanTrackTitle(rawTitle: String): String {
            return rawTitle
                .replace(Regex("""\s*\([^)]*(?:reprise|remaster|live|version|edit|mix|feat|ft\.|bonus|deluxe|acoustic|mono|stereo|from)[^)]*\)""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\[[^\]]*(?:reprise|remaster|live|version|edit|mix|feat|ft\.|bonus|deluxe|acoustic|mono|stereo|from)[^\]]*]""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*-\s*(?:remastered|reprise|live|radio edit|single version|acoustic|bonus track).*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\([^)]*\)"""), "")
                .trim()
                .ifBlank { rawTitle.trim() }
        }

        /**
         * Extracts the primary artist when multiple artists are separated by commas, slashes, or "feat.".
         */
        fun cleanArtistName(rawArtist: String): String {
            return rawArtist
                .replace(Regex("""\s*\([^)]*\)"""), "")
                .replace(Regex("""\s*\[[^\]]*]"""), "")
                .split(Regex("""\s*(?:,|;|&|\bfeat\.?|\bft\.?|\bwith\b|/)\s*""", RegexOption.IGNORE_CASE))
                .firstOrNull()
                ?.trim()
                .orEmpty()
                .ifBlank { rawArtist.trim() }
        }
    }
}
