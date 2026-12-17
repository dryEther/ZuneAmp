package com.example.data.remote

import androidx.compose.runtime.Immutable
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class YouTubeVideoResult(
    val videoId: String,
    val title: String,
    val channelName: String,
    val durationLabel: String,
    val viewCountText: String,
    val thumbnailUrl: String,
    val relevanceScore: Int = 0,
    val isEmbeddable: Boolean = true,
    val viewCount: Long = 0L
)

@Immutable
data class YouTubeVideoSearchState(
    val trackKey: String = "",
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<YouTubeVideoResult> = emptyList(),
    val selectedVideoId: String? = null,
    val savedDefaultVideoId: String? = null,
    val errorMessage: String? = null
)

/**
 * Lightweight, zero-API-key YouTube music video search client for the Now Playing Video stage.
 * Fetches public YouTube search results over HTTPS, parses the embedded `ytInitialData` payload,
 * verifies embeddability via YouTube's public oEmbed endpoint in parallel, and ranks playable
 * official music videos / visualizers / lyric videos first.
 */
class YouTubeVideoSearchClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val cacheLock = Any()
    private val searchCache = object : LinkedHashMap<String, List<YouTubeVideoResult>>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<YouTubeVideoResult>>?
        ): Boolean = size > MAX_CACHE_ENTRIES
    }

    private val embedProbeClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    suspend fun searchVideos(
        query: String,
        trackTitle: String = "",
        trackArtist: String = "",
        maxResults: Int = 10,
        forceRefresh: Boolean = false
    ): Result<List<YouTubeVideoResult>> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isBlank()) {
            return@withContext Result.success(emptyList())
        }

        val cacheKey = "${trimmedQuery.lowercase(Locale.US)}|${trackTitle.lowercase(Locale.US)}|${trackArtist.lowercase(Locale.US)}"
        if (!forceRefresh) {
            synchronized(cacheLock) {
                searchCache[cacheKey]?.let { cached ->
                    return@withContext Result.success(cached.take(maxResults))
                }
            }
        }

        runCatching {
            val encodedQuery = URLEncoder.encode(trimmedQuery, Charsets.UTF_8.name())
            val url = "https://www.youtube.com/results?search_query=$encodedQuery&hl=en&gl=US"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+471")
                .get()
                .build()

            val parsed = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("YouTube search failed (HTTP ${response.code})")
                }
                val html = response.body?.string().orEmpty()
                if (html.isBlank()) {
                    throw IllegalStateException("Empty response from YouTube")
                }

                val initialDataJson = extractYtInitialDataJson(html)
                    ?: throw IllegalStateException("Could not parse YouTube search results")

                parseSearchResultsFromInitialData(
                    jsonStr = initialDataJson,
                    trackTitle = trackTitle,
                    trackArtist = trackArtist,
                    maxResults = maxResults
                )
            }

            // Probe top candidates concurrently against YouTube's public oEmbed endpoint so
            // embed-allowed videos are prioritized ahead of label-restricted (Error 101/150) uploads.
            val probed = probeAndPrioritizeEmbeddable(parsed)

            if (probed.isNotEmpty()) {
                synchronized(cacheLock) {
                    searchCache[cacheKey] = probed
                }
            }
            probed
        }
    }

    private suspend fun probeAndPrioritizeEmbeddable(
        candidates: List<YouTubeVideoResult>
    ): List<YouTubeVideoResult> = coroutineScope {
        if (candidates.isEmpty()) return@coroutineScope emptyList()
        val head = candidates.take(MAX_OEMBED_PROBES)
        val tail = candidates.drop(MAX_OEMBED_PROBES)

        val checkedHead = head.map { item ->
            async(Dispatchers.IO) {
                val allowed = if (item.isEmbeddable) checkOEmbedAllowed(item.videoId) else false
                item.copy(isEmbeddable = item.isEmbeddable && allowed)
            }
        }.awaitAll()

        prioritizeEmbeddableResults(checkedHead + tail)
    }

    private fun checkOEmbedAllowed(videoId: String): Boolean {
        if (!isValidVideoId(videoId)) return false
        return runCatching {
            val url = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .get()
                .build()
            embedProbeClient.newCall(req).execute().use { resp ->
                when (resp.code) {
                    in 200..299 -> true
                    401, 403, 404 -> false
                    else -> true // Don't falsely penalize on transient rate-limit/5xx
                }
            }
        }.getOrDefault(true)
    }

    companion object {
        /**
         * Stable non-YouTube HTTPS app-identity origin used as `baseUrl` and `origin` for the
         * embedded YouTube IFrame Player API. Prevents YouTube Error 153 ("Video player
         * configuration error") caused by missing Referer headers or spoofed youtube.com origins.
         */
        const val APP_EMBED_ORIGIN = "https://com.aistudio.zuneamp.pxmp"

        private const val MAX_CACHE_ENTRIES = 60
        private const val MAX_OEMBED_PROBES = 6
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val BRACKET_NOISE_REGEX = Regex(
            """\s*[\(\[]([^)\]]*(remaster|deluxe|edition|explicit|clean|version|mono|stereo|feat\.?|ft\.?|with\s|bonus|anniversary|expanded|single|album|official|audio|video|hd|4k|original motion picture)[^)\]]*)[\)\]]""",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_FEAT_REGEX = Regex(
            """\s+(feat\.?|ft\.?)\s+.*$""",
            RegexOption.IGNORE_CASE
        )
        private val MULTI_SPACE_REGEX = Regex("\\s+")
        private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")

        private val INITIAL_DATA_MARKERS = listOf(
            "var ytInitialData =",
            "window[\"ytInitialData\"] =",
            "window['ytInitialData'] =",
            "ytInitialData ="
        )

        private fun defaultHttpClient(): OkHttpClient = ZuneHttpClientProvider.publicHttpsClientBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        private val COMPACT_VIEW_REGEX = Regex("""([0-9]+(?:[.,][0-9]+)?)\s*([KMB])""", RegexOption.IGNORE_CASE)
        private val EXACT_NUMBER_REGEX = Regex("""([0-9][0-9,]*)""")

        /**
         * Parses YouTube view count labels such as `"1.4B views"`, `"285M views"`, `"912K views"`,
         * or `"1,234,567 views"` into a numeric count for most-viewed default selection.
         */
        fun parseViewCount(viewCountText: String): Long {
            val trimmed = viewCountText.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("no ", ignoreCase = true)) return 0L

            COMPACT_VIEW_REGEX.find(trimmed)?.let { match ->
                val numberPart = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return 0L
                val multiplier = when (match.groupValues[2].uppercase(Locale.US)) {
                    "K" -> 1_000.0
                    "M" -> 1_000_000.0
                    "B" -> 1_000_000_000.0
                    else -> 1.0
                }
                return (numberPart * multiplier).toLong().coerceAtLeast(0L)
            }

            EXACT_NUMBER_REGEX.find(trimmed)?.let { match ->
                val digits = match.groupValues[1].replace(",", "")
                return digits.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            }
            return 0L
        }

        /**
         * Resolves the effective numeric view count for a result, falling back to parsing
         * [YouTubeVideoResult.viewCountText] if [YouTubeVideoResult.viewCount] wasn't pre-populated.
         */
        fun resolvedViewCount(result: YouTubeVideoResult): Long =
            if (result.viewCount > 0L) result.viewCount else parseViewCount(result.viewCountText)

        /**
         * Orders embed-allowed videos before known embed-restricted videos, selecting the
         * most-viewed playable official music video first by default (with relevance score as tiebreaker).
         */
        fun prioritizeEmbeddableResults(results: List<YouTubeVideoResult>): List<YouTubeVideoResult> =
            results.sortedWith(
                compareByDescending<YouTubeVideoResult> { it.isEmbeddable }
                    .thenByDescending { resolvedViewCount(it) }
                    .thenByDescending { it.relevanceScore }
            )

        /**
         * Builds a clean, high-precision YouTube search query from a track's title and artist.
         * Strips noisy release tags such as "(Remastered 2011)", "[Deluxe Edition]", "(feat. ...)".
         */
        fun buildSmartSearchQuery(title: String, artist: String): String {
            val cleanTitle = cleanMusicMetadata(title)
            val primaryArtist = cleanMusicMetadata(artist)
                .split(",", "&", ";", " x ", " X ")
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()

            return buildList {
                if (cleanTitle.isNotBlank()) add(cleanTitle)
                if (primaryArtist.isNotBlank() &&
                    !cleanTitle.contains(primaryArtist, ignoreCase = true)
                ) {
                    add(primaryArtist)
                }
                if (isNotEmpty()) add("official music video")
            }.joinToString(" ").trim()
        }

        /**
         * Builds a fallback query targeting lyric videos and live performances, which record labels
         * rarely block from embedded playback.
         */
        fun buildEmbedFriendlyFallbackQuery(title: String, artist: String): String {
            val cleanTitle = cleanMusicMetadata(title)
            val primaryArtist = cleanMusicMetadata(artist)
                .split(",", "&", ";", " x ", " X ")
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()

            return buildList {
                if (cleanTitle.isNotBlank()) add(cleanTitle)
                if (primaryArtist.isNotBlank() &&
                    !cleanTitle.contains(primaryArtist, ignoreCase = true)
                ) {
                    add(primaryArtist)
                }
                if (isNotEmpty()) add("lyric video live")
            }.joinToString(" ").trim()
        }

        internal fun cleanMusicMetadata(raw: String): String {
            var cleaned = raw.trim()
            if (cleaned.isEmpty()) return ""
            cleaned = BRACKET_NOISE_REGEX.replace(cleaned, " ")
            cleaned = TRAILING_FEAT_REGEX.replace(cleaned, "")
            cleaned = cleaned.replace(" - Remastered", "", ignoreCase = true)
            cleaned = cleaned.replace(" - Single", "", ignoreCase = true)
            cleaned = MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
            return cleaned
        }

        /**
         * Validates a YouTube video ID strictly to prevent HTML or JS injection when building
         * embedded IFrame player HTML.
         */
        fun isValidVideoId(videoId: String): Boolean = VIDEO_ID_REGEX.matches(videoId)

        /**
         * Extracts the balanced top-level JSON object assigned to `ytInitialData` from a
         * YouTube search HTML page.
         */
        fun extractYtInitialDataJson(html: String): String? {
            if (html.isBlank()) return null

            var startBraceIndex = -1
            for (marker in INITIAL_DATA_MARKERS) {
                val markerIndex = html.indexOf(marker)
                if (markerIndex >= 0) {
                    val braceIndex = html.indexOf('{', markerIndex + marker.length)
                    if (braceIndex >= 0) {
                        startBraceIndex = braceIndex
                        break
                    }
                }
            }
            if (startBraceIndex < 0) return null

            var depth = 0
            var inString = false
            var escaped = false

            for (i in startBraceIndex until html.length) {
                val ch = html[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                } else {
                    when (ch) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                return html.substring(startBraceIndex, i + 1)
                            }
                        }
                    }
                }
            }
            return null
        }

        /**
         * Parses `videoRenderer` entries from YouTube's `ytInitialData` JSON and ranks them
         * by relevance to the currently playing track.
         */
        fun parseSearchResultsFromInitialData(
            jsonStr: String,
            trackTitle: String = "",
            trackArtist: String = "",
            maxResults: Int = 10
        ): List<YouTubeVideoResult> {
            val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
            val rawRenderers = mutableListOf<JSONObject>()
            collectVideoRenderers(root, rawRenderers, maxCollect = maxResults * 4)

            val seenIds = LinkedHashSet<String>()
            val results = mutableListOf<YouTubeVideoResult>()

            for ((positionIndex, renderer) in rawRenderers.withIndex()) {
                val videoId = renderer.optString("videoId", "").trim()
                if (!isValidVideoId(videoId) || !seenIds.add(videoId)) continue

                val title = extractYouTubeText(renderer.optJSONObject("title")).trim()
                if (title.isBlank()) continue

                val channelName = extractYouTubeText(renderer.optJSONObject("ownerText"))
                    .ifBlank { extractYouTubeText(renderer.optJSONObject("longBylineText")) }
                    .ifBlank { extractYouTubeText(renderer.optJSONObject("shortBylineText")) }
                    .trim()

                val durationLabel = extractYouTubeText(renderer.optJSONObject("lengthText")).trim()
                val shortViewText = extractYouTubeText(renderer.optJSONObject("shortViewCountText")).trim()
                val exactViewText = extractYouTubeText(renderer.optJSONObject("viewCountText")).trim()
                val viewCountText = shortViewText.ifBlank { exactViewText }
                val parsedViews = parseViewCount(exactViewText).takeIf { it > 0L }
                    ?: parseViewCount(shortViewText)

                val thumbnailUrl = extractBestThumbnailUrl(renderer.optJSONObject("thumbnail"), videoId)
                val isSignInGated = hasSignInGateBadge(renderer)
                val score = scoreVideoRelevance(
                    videoTitle = title,
                    channelName = channelName,
                    durationLabel = durationLabel,
                    trackTitle = trackTitle,
                    trackArtist = trackArtist,
                    positionIndex = positionIndex
                )

                results.add(
                    YouTubeVideoResult(
                        videoId = videoId,
                        title = title,
                        channelName = channelName,
                        durationLabel = durationLabel,
                        viewCountText = viewCountText,
                        thumbnailUrl = thumbnailUrl,
                        relevanceScore = score,
                        isEmbeddable = !isSignInGated,
                        viewCount = parsedViews
                    )
                )
            }

            // Keep the top relevant official music video matches, then order by most views first
            return results
                .sortedByDescending { it.relevanceScore }
                .take(maxResults)
                .sortedWith(
                    compareByDescending<YouTubeVideoResult> { resolvedViewCount(it) }
                        .thenByDescending { it.relevanceScore }
                )
        }

        private fun collectVideoRenderers(
            node: Any?,
            out: MutableList<JSONObject>,
            maxCollect: Int
        ) {
            if (node == null || out.size >= maxCollect) return
            when (node) {
                is JSONObject -> {
                    val videoRenderer = node.optJSONObject("videoRenderer")
                    if (videoRenderer != null) {
                        out.add(videoRenderer)
                        if (out.size >= maxCollect) return
                    }
                    val keys = node.keys()
                    while (keys.hasNext() && out.size < maxCollect) {
                        val key = keys.next()
                        if (key == "videoRenderer") continue
                        collectVideoRenderers(node.opt(key), out, maxCollect)
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        if (out.size >= maxCollect) return
                        collectVideoRenderers(node.opt(i), out, maxCollect)
                    }
                }
            }
        }

        private fun hasSignInGateBadge(renderer: JSONObject): Boolean {
            val badges = renderer.optJSONArray("badges") ?: return false
            for (i in 0 until badges.length()) {
                val badge = badges.optJSONObject(i)
                    ?.optJSONObject("metadataBadgeRenderer")
                    ?: continue
                val label = badge.optString("label", "").lowercase(Locale.US)
                val style = badge.optString("style", "").lowercase(Locale.US)
                if (label.contains("members only") ||
                    label.contains("18+") ||
                    label.contains("age-restricted") ||
                    style.contains("members_only")
                ) {
                    return true
                }
            }
            return false
        }

        private fun extractYouTubeText(obj: JSONObject?): String {
            if (obj == null) return ""
            val simple = obj.optString("simpleText", "")
            if (simple.isNotBlank()) return simple
            val runs = obj.optJSONArray("runs") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until runs.length()) {
                val run = runs.optJSONObject(i) ?: continue
                sb.append(run.optString("text", ""))
            }
            return sb.toString()
        }

        private fun extractBestThumbnailUrl(thumbnailObj: JSONObject?, videoId: String): String {
            val thumbnails = thumbnailObj?.optJSONArray("thumbnails")
            if (thumbnails != null && thumbnails.length() > 0) {
                var bestUrl = ""
                var bestWidth = -1
                for (i in 0 until thumbnails.length()) {
                    val item = thumbnails.optJSONObject(i) ?: continue
                    val url = item.optString("url", "").trim()
                    val width = item.optInt("width", 0)
                    if (url.startsWith("https://") && width >= bestWidth) {
                        bestWidth = width
                        bestUrl = url
                    }
                }
                if (bestUrl.isNotBlank()) return bestUrl
            }
            return "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        }

        internal fun scoreVideoRelevance(
            videoTitle: String,
            channelName: String,
            durationLabel: String,
            trackTitle: String,
            trackArtist: String,
            positionIndex: Int
        ): Int {
            var score = (30 - positionIndex * 2).coerceAtLeast(0)
            val titleLower = videoTitle.lowercase(Locale.US)
            val channelLower = channelName.lowercase(Locale.US)

            // Prefer official music videos and official artist/Vevo channels
            if (titleLower.contains("official music video")) score += 45
            else if (titleLower.contains("official video")) score += 38
            else if (titleLower.contains("music video")) score += 26
            else if (titleLower.contains("official visualizer") || titleLower.contains("official lyric")) score += 18
            else if (titleLower.contains("official audio")) score += 14

            if (channelLower.contains("vevo") || channelLower.endsWith("- topic")) score += 20

            // Reward matching track title and artist tokens
            val titleTokens = tokenize(cleanMusicMetadata(trackTitle))
            val artistTokens = tokenize(cleanMusicMetadata(trackArtist))
            if (titleTokens.isNotEmpty()) {
                val matchedTitle = titleTokens.count { token -> titleLower.contains(token) }
                score += (matchedTitle * 24) / titleTokens.size
            }
            if (artistTokens.isNotEmpty()) {
                val matchedArtist = artistTokens.count { token ->
                    titleLower.contains(token) || channelLower.contains(token)
                }
                score += (matchedArtist * 22) / artistTokens.size
            }

            // Demote reaction videos, tutorials, covers, shorts/livestreams when better options exist
            if (durationLabel.isBlank()) score -= 22
            if (titleLower.contains("reaction") || titleLower.contains("tutorial") || titleLower.contains("guitar lesson")) {
                score -= 35
            }
            if (titleLower.contains("cover") && !trackTitle.contains("cover", ignoreCase = true)) {
                score -= 18
            }
            if (titleLower.contains("karaoke") || titleLower.contains("instrumental") && !trackTitle.contains("instrumental", ignoreCase = true)) {
                score -= 16
            }
            if (titleLower.contains("1 hour") || titleLower.contains("10 hours") || titleLower.contains("slowed + reverb")) {
                score -= 20
            }

            return score
        }

        private fun tokenize(text: String): List<String> =
            TOKEN_SPLIT_REGEX.split(text.lowercase(Locale.US))
                .filter { it.length >= 2 }
                .distinct()

        /**
         * Builds minimal, dark-themed HTML hosting a pre-declared YouTube embed `<iframe>` with
         * `referrerpolicy="strict-origin-when-cross-origin"` and our app identity origin
         * ([APP_EMBED_ORIGIN]) to satisfy YouTube's Referer verification (preventing Error 153),
         * then binds the official YouTube IFrame Player API onto that iframe for playback state,
         * timestamp sync, foreground lifecycle pause, and automatic failover on Error 101/150.
         */
        fun buildSafeEmbedHtml(
            videoId: String,
            startSeconds: Int = 0,
            autoplay: Boolean = true,
            useNoCookieDomain: Boolean = false,
            isImmersiveBackground: Boolean = false
        ): String {
            require(isValidVideoId(videoId)) { "Invalid YouTube video ID: $videoId" }
            val safeStart = startSeconds.coerceAtLeast(0)
            val autoplayFlag = if (autoplay) 1 else 0
            val controlsFlag = if (isImmersiveBackground) 0 else 1
            val fsFlag = if (isImmersiveBackground) 0 else 1
            val disableKbFlag = if (isImmersiveBackground) 1 else 0
            val host = if (useNoCookieDomain) "https://www.youtube-nocookie.com" else "https://www.youtube.com"
            val encodedOrigin = URLEncoder.encode(APP_EMBED_ORIGIN, Charsets.UTF_8.name())
            val iframeSrc = "$host/embed/$videoId" +
                "?enablejsapi=1" +
                "&autoplay=$autoplayFlag" +
                "&controls=$controlsFlag" +
                "&disablekb=$disableKbFlag" +
                "&playsinline=1" +
                "&rel=0" +
                "&modestbranding=1" +
                "&iv_load_policy=3" +
                "&fs=$fsFlag" +
                "&start=$safeStart" +
                "&origin=$encodedOrigin" +
                "&widget_referrer=$encodedOrigin"

            val playerCss = if (isImmersiveBackground) {
                """
                    #player-wrap {
                      position: fixed;
                      inset: 0;
                      overflow: hidden;
                      background-color: #050507;
                      pointer-events: none;
                    }
                    #player {
                      position: absolute;
                      top: 50%;
                      left: 50%;
                      transform: translate(-50%, -50%);
                      border: 0;
                      pointer-events: none;
                    }
                """.trimIndent()
            } else {
                """
                    #player-wrap {
                      position: fixed;
                      inset: 0;
                      overflow: hidden;
                      background-color: #09090B;
                    }
                    #player {
                      position: fixed;
                      inset: 0;
                      width: 100%;
                      height: 100%;
                      border: 0;
                    }
                """.trimIndent()
            }

            val immersiveFitScript = if (isImmersiveBackground) {
                """
                    function fitCover() {
                      var el = document.getElementById('player');
                      if (!el) return;
                      var vv = window.visualViewport;
                      var vw = (vv && vv.width) || window.innerWidth || document.documentElement.clientWidth || 1;
                      var vh = (vv && vv.height) || window.innerHeight || document.documentElement.clientHeight || 1;
                      var targetRatio = 16 / 9;
                      var viewRatio = vw / vh;
                      var w, h;
                      if (viewRatio < targetRatio) {
                        h = vh * 1.02;
                        w = h * targetRatio;
                      } else {
                        w = vw * 1.02;
                        h = w / targetRatio;
                      }
                      el.style.width = Math.ceil(w) + 'px';
                      el.style.height = Math.ceil(h) + 'px';
                    }
                    function scheduleFitCover() {
                      fitCover();
                      setTimeout(fitCover, 120);
                      setTimeout(fitCover, 350);
                    }
                    window.addEventListener('resize', scheduleFitCover);
                    window.addEventListener('orientationchange', scheduleFitCover);
                    if (window.visualViewport) {
                      window.visualViewport.addEventListener('resize', scheduleFitCover);
                    }
                    fitCover();
                """.trimIndent()
            } else {
                ""
            }

            return """
                <!DOCTYPE html>
                <html>
                <head>
                  <meta charset="utf-8">
                  <meta name="referrer" content="strict-origin-when-cross-origin">
                  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                  <style>
                    html, body {
                      margin: 0;
                      padding: 0;
                      width: 100%;
                      height: 100%;
                      background-color: #09090B;
                      overflow: hidden;
                    }
                    $playerCss
                  </style>
                </head>
                <body>
                  <div id="player-wrap">
                    <iframe
                      id="player"
                      src="$iframeSrc"
                      referrerpolicy="strict-origin-when-cross-origin"
                      allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share; fullscreen"
                      allowfullscreen>
                    </iframe>
                  </div>
                  <script>
                    $immersiveFitScript
                    var player = null;
                    var pendingSeekSec = null;
                    var pendingSeekShouldPlay = false;
                    var progressTimer = null;
                    var signInGateWatchdog = null;
                    var hasConfirmedPlayable = false;

                    function clearGateWatchdog() {
                      if (signInGateWatchdog !== null) {
                        clearTimeout(signInGateWatchdog);
                        signInGateWatchdog = null;
                      }
                    }

                    function armGateWatchdog() {
                      clearGateWatchdog();
                      if (hasConfirmedPlayable) return;
                      signInGateWatchdog = setTimeout(function() {
                        try {
                          if (hasConfirmedPlayable || !player) return;
                          var durSec = (typeof player.getDuration === 'function') ? Number(player.getDuration()) : 0;
                          var st = (typeof player.getPlayerState === 'function') ? Number(player.getPlayerState()) : -1;
                          if ((!isFinite(durSec) || durSec <= 0) && (st === -1 || st === 5)) {
                            if (window.AndroidYouTubeBridge && window.AndroidYouTubeBridge.onPlayerError) {
                              window.AndroidYouTubeBridge.onPlayerError(152);
                            }
                          }
                        } catch (e) {}
                      }, 8000);
                    }

                    function emitProgress(forcedState) {
                      try {
                        if (!player || !window.AndroidYouTubeBridge || !window.AndroidYouTubeBridge.onPlayerProgress) return;
                        var curSec = (typeof player.getCurrentTime === 'function') ? Number(player.getCurrentTime()) : 0;
                        var durSec = (typeof player.getDuration === 'function') ? Number(player.getDuration()) : 0;
                        var st = (typeof forcedState === 'number' && isFinite(forcedState))
                          ? forcedState
                          : ((typeof player.getPlayerState === 'function') ? Number(player.getPlayerState()) : -1);
                        if (!isFinite(curSec) || curSec < 0) curSec = 0;
                        if (!isFinite(durSec) || durSec < 0) durSec = 0;
                        if (!isFinite(st)) st = -1;
                        if (durSec > 0 || st === 1 || st === 3) {
                          hasConfirmedPlayable = true;
                          clearGateWatchdog();
                        }
                        window.AndroidYouTubeBridge.onPlayerProgress(Math.floor(curSec * 1000), Math.floor(durSec * 1000), Math.floor(st));
                      } catch (e) {}
                    }

                    function startProgressReporter() {
                      if (progressTimer !== null) return;
                      progressTimer = setInterval(function() { emitProgress(); }, 250);
                    }

                    var tag = document.createElement('script');
                    tag.src = 'https://www.youtube.com/iframe_api';
                    var firstScriptTag = document.getElementsByTagName('script')[0];
                    firstScriptTag.parentNode.insertBefore(tag, firstScriptTag);

                    function onYouTubeIframeAPIReady() {
                      player = new YT.Player('player', {
                        events: {
                          onReady: function(event) {
                            startProgressReporter();
                            if (pendingSeekSec !== null) {
                              try {
                                event.target.seekTo(pendingSeekSec, true);
                                if (pendingSeekShouldPlay) event.target.playVideo();
                              } catch (e) {}
                              pendingSeekSec = null;
                              pendingSeekShouldPlay = false;
                            } else if ($autoplayFlag === 1) {
                              try { event.target.playVideo(); } catch (e) {}
                            }
                            emitProgress();
                            armGateWatchdog();
                            if (window.AndroidYouTubeBridge) {
                              window.AndroidYouTubeBridge.onPlayerReady();
                            }
                          },
                          onStateChange: function(event) {
                            if (event.data === 1 || event.data === 3) {
                              hasConfirmedPlayable = true;
                              clearGateWatchdog();
                            }
                            emitProgress(event.data);
                            if (window.AndroidYouTubeBridge) {
                              window.AndroidYouTubeBridge.onPlayerStateChanged(event.data);
                            }
                          },
                          onError: function(event) {
                            clearGateWatchdog();
                            if (window.AndroidYouTubeBridge) {
                              window.AndroidYouTubeBridge.onPlayerError(event.data);
                            }
                          }
                        }
                      });
                    }

                    window.zunePauseVideo = function() {
                      try {
                        if (player && player.pauseVideo) player.pauseVideo();
                        emitProgress(2);
                      } catch (e) {}
                    };
                    window.zunePlayVideo = function() {
                      try {
                        if (player && player.playVideo) player.playVideo();
                        emitProgress(1);
                      } catch (e) {}
                    };
                    window.zuneSeekTo = function(sec, shouldPlay) {
                      try {
                        if (player && player.seekTo) {
                          player.seekTo(sec, true);
                          if (shouldPlay === true) {
                            player.playVideo();
                          }
                          emitProgress();
                        } else {
                          pendingSeekSec = sec;
                          pendingSeekShouldPlay = (shouldPlay === true);
                        }
                      } catch (e) {}
                    };
                  </script>
                </body>
                </html>
            """.trimIndent()
        }
    }
}
