package com.example.data.remote

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.local.AppDatabase
import com.example.data.local.ArtworkDiskLruCache
import com.example.data.local.ArtworkResolutionStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ResolvedArtwork(
    val coverUrl: String,
    val artistUrl: String = ""
)

/**
 * Fetches missing or unreachable Album, Artist, and Song cover artwork from free,
 * zero-API-key Internet databases (Deezer Public API, Apple iTunes Search API,
 * TheAudioDB, and MusicBrainz / Cover Art Archive), caches results in memory +
 * SharedPreferences + Room SQLite, and configures a custom Coil ImageLoader that
 * seamlessly handles Plex self-signed SSL certificates, token regeneration, and
 * photo transcode fallbacks.
 */
object OnlineArtworkClient {
    private const val TAG = "OnlineArtworkClient"
    private const val PREFS_NAME = "zune_online_artwork_cache_v1"
    private const val NEGATIVE_SENTINEL = "__NONE__"
    private const val NEGATIVE_TTL_MS = 6 * 60 * 60 * 1000L // 6 hours

    private val memoryCache = ConcurrentHashMap<String, String>()
    private val negativeCacheTimestamps = ConcurrentHashMap<String, Long>()
    private val inFlightRequests = ConcurrentHashMap<String, Boolean>()
    private val failedServerUrls = ConcurrentHashMap.newKeySet<String>()
    private val networkSemaphore = Semaphore(4)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var diskLruCache: ArtworkDiskLruCache? = null

    @Volatile
    private var activePlexServerUrl: String = ""

    @Volatile
    private var activePlexToken: String = ""

    @Volatile
    private var imageLoaderInitialized = false

    // Reactive map of cacheKey -> resolved URL so any Composable can immediately re-render
    // as soon as an Internet artwork lookup finishes, even before a list refresh.
    private val _resolvedUrlsFlow = MutableStateFlow<Map<String, String>>(emptyMap())
    val resolvedUrlsFlow: StateFlow<Map<String, String>> = _resolvedUrlsFlow.asStateFlow()

    // Increments whenever new low-res or full-res image bytes are persisted to ArtworkDiskLruCache
    private val _diskCacheGenerationFlow = MutableStateFlow(0L)
    val diskCacheGenerationFlow: StateFlow<Long> = _diskCacheGenerationFlow.asStateFlow()

    // Callback invoked whenever new artwork is resolved so ZuneViewModel can update in-memory lists & backup
    @Volatile
    var onArtworkPersistedListener: ((type: String, key: String, coverUrl: String, artistUrl: String) -> Unit)? = null

    private val httpClient: OkHttpClient by lazy {
        ZuneHttpClientProvider.publicHttpsClientBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        ensureCoilImageLoader(appCtx)
        scope.launch(Dispatchers.IO) {
            if (diskLruCache == null) {
                diskLruCache = ArtworkDiskLruCache.getInstance(appCtx)
            }
            if (prefs == null) {
                synchronized(this@OnlineArtworkClient) {
                    if (prefs == null) {
                        val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        prefs = sp
                        val initialMap = HashMap<String, String>()
                        for ((k, v) in sp.all) {
                            val str = v as? String ?: continue
                            if (str.isNotBlank() && str != NEGATIVE_SENTINEL && isValidHttpUrl(str)) {
                                memoryCache[k] = str
                                initialMap[k] = str
                            }
                        }
                        if (initialMap.isNotEmpty()) {
                            _resolvedUrlsFlow.update { current -> initialMap + current }
                        }
                    }
                }
            }
        }
    }

    fun getDiskLruCache(): ArtworkDiskLruCache? = diskLruCache

    fun getDiskCachedFile(logicalKey: String, stage: ArtworkResolutionStage): File? {
        if (logicalKey.isBlank()) return null
        return diskLruCache?.peekFileFast(logicalKey, stage)
    }

    fun getDiskCachedFileByUrl(url: String, stage: ArtworkResolutionStage): File? {
        if (url.isBlank()) return null
        val urlKey = normalizeUrlCacheKey(url)
        return diskLruCache?.peekFileFast(urlKey, stage)
    }

    fun updateActivePlexCredentials(serverUrl: String, token: String) {
        val cleanUrl = serverUrl.trim().trimEnd('/')
        val cleanToken = token.trim()
        if (cleanUrl.isEmpty() && cleanToken.isEmpty()) {
            activePlexServerUrl = ""
            activePlexToken = ""
            return
        }
        if (cleanUrl.isNotEmpty()) activePlexServerUrl = cleanUrl
        if (cleanToken.isNotEmpty()) activePlexToken = cleanToken
    }

    fun clearActivePlexCredentials() {
        activePlexServerUrl = ""
        activePlexToken = ""
    }

    /**
     * Evicts cached artwork metadata and disk LRU entries whose key or URL belongs to any of
     * the provided server origins (e.g. `http://192.168.1.10:32400`).
     */
    fun evictCachedEntriesForServerOrigins(origins: Set<String>) {
        val normalizedOrigins = origins
            .map { it.trim().trimEnd('/').lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .toSet()
        if (normalizedOrigins.isEmpty()) return

        fun matchesOrigin(value: String): Boolean {
            if (value.isBlank()) return false
            val lower = value.lowercase(Locale.ROOT)
            return normalizedOrigins.any { origin -> lower.contains(origin) }
        }

        val keysToRemove = ArrayList<String>()
        for ((k, v) in memoryCache.entries) {
            if (matchesOrigin(k) || matchesOrigin(v)) {
                keysToRemove.add(k)
            }
        }
        for (k in keysToRemove) {
            memoryCache.remove(k)
        }
        if (keysToRemove.isNotEmpty()) {
            _resolvedUrlsFlow.update { current ->
                current - keysToRemove.toSet()
            }
            prefs?.let { sp ->
                val editor = sp.edit()
                for (k in keysToRemove) {
                    editor.remove(k)
                }
                editor.apply()
            }
        }
        failedServerUrls.removeAll { matchesOrigin(it) }
        diskLruCache?.removeEntriesMatching { logicalKey -> matchesOrigin(logicalKey) }
        _diskCacheGenerationFlow.update { it + 1L }
    }

    /**
     * Clears all in-memory, SharedPreferences, persistent LRU disk, and Coil artwork caches
     * (used when disconnecting the last remaining Plex server).
     */
    fun clearAllServerCaches() {
        clearActivePlexCredentials()
        memoryCache.clear()
        negativeCacheTimestamps.clear()
        failedServerUrls.clear()
        _resolvedUrlsFlow.value = emptyMap()
        prefs?.edit()?.clear()?.apply()
        diskLruCache?.clear()
        appContext?.let { ctx ->
            runCatching {
                val loader = Coil.imageLoader(ctx)
                loader.memoryCache?.clear()
                loader.diskCache?.clear()
            }
        }
        _diskCacheGenerationFlow.update { it + 1L }
    }

    /**
     * Configures Coil's singleton ImageLoader to:
     * 1. Trust self-signed Plex TLS certificates (.plex.direct & private LAN IPs).
     * 2. Inject X-Plex-Token and rewrite stale Plex server host/tokens automatically.
     * 3. Automatically fall back to Plex's `/photo/:/transcode` endpoint if a direct
     *    `/library/metadata/.../thumb/...` request returns an HTTP error.
     * 4. Cache images aggressively in memory and a 150MB disk cache.
     */
    private fun ensureCoilImageLoader(context: Context) {
        if (imageLoaderInitialized) return
        synchronized(this) {
            if (imageLoaderInitialized) return
            try {
                val coilOkHttp = ZuneHttpClientProvider.plexClientBuilder()
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(18, TimeUnit.SECONDS)
                    .addInterceptor(PlexAndArtworkImageInterceptor())
                    .build()

                val loader = ImageLoader.Builder(context)
                    .okHttpClient(coilOkHttp)
                    .crossfade(true)
                    .respectCacheHeaders(false)
                    .memoryCache {
                        MemoryCache.Builder(context)
                            .maxSizePercent(0.25)
                            .build()
                    }
                    .diskCache {
                        DiskCache.Builder()
                            // Store in persistent filesDir so cached metadata images survive OS cache purges & restarts
                            .directory(context.filesDir.resolve("zune_coil_persistent_disk_cache"))
                            .maxSizeBytes(150L * 1024L * 1024L)
                            .build()
                    }
                    .build()

                Coil.setImageLoader(loader)
                imageLoaderInitialized = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to configure custom Coil ImageLoader: ${e.message}")
            }
        }
    }

    private class PlexAndArtworkImageInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val originalRequest = chain.request()
            val originalUrl = originalRequest.url.toString()
            val metaKey = decodeMetaKeyFromHeader(originalRequest.header(HEADER_META_KEY))
            val stageHeader = originalRequest.header(HEADER_STAGE).orEmpty().trim()
            val stage = if (stageHeader.equals("low", ignoreCase = true) || isLowResArtworkUrl(originalUrl)) {
                ArtworkResolutionStage.LOW_RES
            } else {
                ArtworkResolutionStage.FULL_RES
            }
            val urlCacheKey = normalizeUrlCacheKey(originalUrl)
            val lru = diskLruCache

            // 1. Read-Through from persistent ArtworkDiskLruCache (survives app restarts & token changes)
            if (lru != null) {
                val cachedBytes = (if (metaKey.isNotEmpty()) lru.getBytes(metaKey, stage) else null)
                    ?: lru.getBytes(urlCacheKey, stage)
                if (cachedBytes != null && cachedBytes.isNotEmpty()) {
                    return Response.Builder()
                        .request(originalRequest)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK (Disk LRU Cache)")
                        .header("Content-Type", "image/jpeg")
                        .header("X-Zune-Cache", "DISK-LRU-HIT")
                        .body(cachedBytes.toResponseBody("image/jpeg".toMediaTypeOrNull()))
                        .build()
                }
            }

            // 2. Network Fetch with Plex URL rewrite + token injection
            val rewrittenUrl = rewritePlexArtworkUrlIfNeeded(originalUrl)
            val requestBuilder = originalRequest.newBuilder()
                .removeHeader(HEADER_META_KEY)
                .removeHeader(HEADER_STAGE)
                .header("User-Agent", "ZuneMusicPlayer/1.0 (Android)")
                .header("Accept", "image/webp,image/apng,image/*,*/*;q=0.8")
            try {
                requestBuilder.url(rewrittenUrl)
            } catch (_: IllegalArgumentException) {
                requestBuilder.url(originalRequest.url)
            }

            val token = sanitizeAsciiHeaderValue(activePlexToken)
            if (isLikelyPlexUrl(rewrittenUrl)) {
                for ((headerName, headerValue) in com.example.data.local.PlexServerStorage.buildStandardPlexHeaders(appContext)) {
                    if (headerValue.isNotBlank()) {
                        requestBuilder.header(headerName, headerValue)
                    }
                }
                if (token.isNotEmpty()) {
                    requestBuilder.header("X-Plex-Token", token)
                }
            }

            val primaryRequest = requestBuilder.build()
            var response = chain.proceed(primaryRequest)

            // If a direct Plex thumb URL returned 400/404/500, try the Plex photo transcoder endpoint
            if (!response.isSuccessful && isLikelyPlexUrl(rewrittenUrl) && !rewrittenUrl.contains("/photo/:/transcode")) {
                val targetDim = if (stage == ArtworkResolutionStage.LOW_RES) 96 else 600
                val transcodeUrl = buildPlexPhotoTranscodeUrl(rewrittenUrl, width = targetDim, height = targetDim)
                if (!transcodeUrl.isNullOrBlank()) {
                    val fallbackRequest = try {
                        originalRequest.newBuilder()
                            .removeHeader(HEADER_META_KEY)
                            .removeHeader(HEADER_STAGE)
                            .url(transcodeUrl)
                            .header("User-Agent", "ZuneMusicPlayer/1.0 (Android)")
                            .apply {
                                for ((headerName, headerValue) in com.example.data.local.PlexServerStorage.buildStandardPlexHeaders(appContext)) {
                                    if (headerValue.isNotBlank()) header(headerName, headerValue)
                                }
                                if (token.isNotEmpty()) header("X-Plex-Token", token)
                            }
                            .build()
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                    if (fallbackRequest != null) {
                        response.close()
                        response = chain.proceed(fallbackRequest)
                    }
                }
            }

            // 3. Write-Through into persistent ArtworkDiskLruCache (single pass, skip non-image/oversized payloads)
            if (response.isSuccessful && lru != null) {
                val body = response.body
                if (body != null) {
                    val contentType = body.contentType()
                    val mimeType = contentType?.type.orEmpty().lowercase(Locale.US)
                    val contentLen = body.contentLength()
                    val isLikelyImage = mimeType.isEmpty() || mimeType == "image" || mimeType == "application"
                    if (isLikelyImage && contentLen <= 20L * 1024L * 1024L) {
                        val bytes = try {
                            body.bytes()
                        } catch (_: Throwable) {
                            ByteArray(0)
                        }
                        if (bytes.isNotEmpty() && bytes.size <= 20 * 1024 * 1024) {
                            val primaryCacheKey = metaKey.ifEmpty { urlCacheKey }
                            lru.put(
                                logicalKey = primaryCacheKey,
                                stage = stage,
                                bytes = bytes,
                                generateLowResIfFull = false
                            )
                        }
                        return response.newBuilder()
                            .body(bytes.toResponseBody(contentType))
                            .build()
                    }
                }
            }

            return response
        }
    }

    const val HEADER_META_KEY = "X-Zune-Meta-Key"
    const val HEADER_STAGE = "X-Zune-Stage"

    /**
     * Encodes a logical metadata cache key (which may contain Unicode characters like 'ø',
     * accents, or CJK scripts) into a pure US-ASCII string safe for OkHttp request headers.
     */
    fun encodeMetaKeyForHeader(rawKey: String): String {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return ""
        val encoded = try {
            URLEncoder.encode(trimmed, "UTF-8")
        } catch (_: Exception) {
            trimmed
        }
        return sanitizeAsciiHeaderValue(encoded)
    }

    /**
     * Decodes an ASCII header value produced by [encodeMetaKeyForHeader] back into the
     * original logical metadata cache key.
     */
    fun decodeMetaKeyFromHeader(encodedHeader: String?): String {
        val trimmed = encodedHeader?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return try {
            java.net.URLDecoder.decode(trimmed, "UTF-8").trim()
        } catch (_: Exception) {
            trimmed
        }
    }

    internal fun sanitizeAsciiHeaderValue(value: String): String {
        if (value.isEmpty()) return ""
        val sb = StringBuilder(value.length)
        for (ch in value) {
            if (ch == '\t' || ch in '\u0020'..'\u007e') {
                sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    fun isLikelyPlexUrl(url: String): Boolean {
        if (url.isBlank()) return false
        return url.contains("X-Plex-Token=", ignoreCase = true) ||
            url.contains("/library/metadata/", ignoreCase = true) ||
            url.contains(".plex.direct", ignoreCase = true) ||
            url.contains(":32400") ||
            (activePlexServerUrl.isNotEmpty() && url.startsWith(activePlexServerUrl, ignoreCase = true))
    }

    /**
     * Rewrites a potentially stale Plex artwork URL so it uses the current active server base URL
     * and fresh X-Plex-Token when the path is a Plex `/library/...` or `/photo/...` resource.
     */
    fun rewritePlexArtworkUrlIfNeeded(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || !isLikelyPlexUrl(trimmed)) return trimmed

        val serverBase = activePlexServerUrl
        val token = activePlexToken
        if (serverBase.isEmpty() && token.isEmpty()) return trimmed

        return try {
            val uri = Uri.parse(trimmed)
            if (!uri.isHierarchical) return trimmed
            val encodedPath = uri.encodedPath ?: return trimmed
            if (!encodedPath.startsWith("/library/") && !encodedPath.startsWith("/photo/")) {
                return trimmed
            }
            val effectiveBase = if (serverBase.isNotEmpty()) {
                serverBase.trimEnd('/')
            } else {
                "${uri.scheme ?: "http"}://${uri.encodedAuthority ?: return trimmed}"
            }
            val effectiveToken = if (token.isNotEmpty()) {
                token
            } else {
                uri.getQueryParameter("X-Plex-Token").orEmpty()
            }
            if (encodedPath.startsWith("/photo/:/transcode")) {
                // Keep existing query parameters except update X-Plex-Token
                val builder = Uri.parse("$effectiveBase$encodedPath").buildUpon()
                for (name in uri.queryParameterNames) {
                    if (!name.equals("X-Plex-Token", ignoreCase = true)) {
                        uri.getQueryParameter(name)?.let { builder.appendQueryParameter(name, it) }
                    }
                }
                if (effectiveToken.isNotEmpty()) {
                    builder.appendQueryParameter("X-Plex-Token", effectiveToken)
                }
                builder.build().toString()
            } else {
                if (effectiveToken.isNotEmpty()) {
                    "$effectiveBase$encodedPath?X-Plex-Token=${URLEncoder.encode(effectiveToken, "UTF-8")}"
                } else {
                    "$effectiveBase$encodedPath"
                }
            }
        } catch (_: Throwable) {
            trimmed
        }
    }

    internal fun buildPlexPhotoTranscodeUrl(
        rawPlexUrl: String,
        width: Int = 600,
        height: Int = 600,
        quality: Int = 85
    ): String? {
        return try {
            val uri = Uri.parse(rawPlexUrl)
            val path = uri.encodedPath ?: return null
            if (!path.startsWith("/library/")) return null
            val serverBase = if (activePlexServerUrl.isNotEmpty()) {
                activePlexServerUrl.trimEnd('/')
            } else {
                "${uri.scheme ?: "http"}://${uri.encodedAuthority ?: return null}"
            }
            val token = if (activePlexToken.isNotEmpty()) {
                activePlexToken
            } else {
                uri.getQueryParameter("X-Plex-Token").orEmpty()
            }
            val encodedInternalPath = URLEncoder.encode(path, "UTF-8")
            val tokenParam = if (token.isNotEmpty()) "&X-Plex-Token=${URLEncoder.encode(token, "UTF-8")}" else ""
            "$serverBase/photo/:/transcode?width=$width&height=$height&minSize=1&upscale=1&quality=$quality&url=$encodedInternalPath$tokenParam"
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Derives a fast, compact Stage 1 low-resolution placeholder URL (~96x96–120x120) from any
     * full-resolution Plex or Internet artwork URL so a progressive preview renders immediately
     * while the full-resolution image is being fetched.
     */
    fun buildLowResArtworkUrl(fullUrl: String): String {
        val trimmed = fullUrl.trim()
        if (trimmed.isEmpty()) return ""

        // 1. Plex server artwork -> 96x96 photo transcode thumbnail
        if (isLikelyPlexUrl(trimmed)) {
            if (trimmed.contains("/photo/:/transcode")) {
                return trimmed
                    .replace(Regex("width=\\d+"), "width=96")
                    .replace(Regex("height=\\d+"), "height=96")
            }
            return buildPlexPhotoTranscodeUrl(trimmed, width = 96, height = 96, quality = 60) ?: trimmed
        }

        // 2. Apple iTunes / mzstatic CDN -> 100x100bb micro-thumbnail
        if (trimmed.contains("mzstatic.com", ignoreCase = true)) {
            return trimmed
                .replace(Regex("\\d+x\\d+bb"), "100x100bb")
                .replace(Regex("\\d+x\\d+(?=\\.(jpg|png|webp))", RegexOption.IGNORE_CASE), "100x100")
        }

        // 3. Deezer CDN -> 120x120 thumbnail
        if (trimmed.contains("dzcdn.net/images/", ignoreCase = true)) {
            return trimmed.replace(Regex("/\\d+x\\d+-"), "/120x120-")
        }

        // 4. MusicBrainz Cover Art Archive -> front-250 thumbnail
        if (trimmed.contains("coverartarchive.org/", ignoreCase = true)) {
            return when {
                trimmed.contains("/front-500") -> trimmed.replace("/front-500", "/front-250")
                trimmed.contains("/front-1200") -> trimmed.replace("/front-1200", "/front-250")
                trimmed.endsWith("/front") -> "$trimmed-250"
                else -> trimmed
            }
        }

        // 5. TheAudioDB -> /preview low-res suffix
        if (trimmed.contains("theaudiodb.com/images/", ignoreCase = true) && !trimmed.endsWith("/preview")) {
            return "$trimmed/preview"
        }

        return trimmed
    }

    internal fun isLowResArtworkUrl(url: String): Boolean {
        return url.contains("width=96") ||
            url.contains("100x100bb") ||
            url.contains("/120x120-") ||
            url.contains("/front-250") ||
            url.endsWith("/preview")
    }

    /**
     * Produces a canonical, token-independent cache key for any artwork URL so cached disk
     * entries remain valid across app restarts even if X-Plex-Token or LAN port changes.
     */
    fun normalizeUrlCacheKey(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        if (isLikelyPlexUrl(trimmed)) {
            return try {
                val uri = Uri.parse(trimmed)
                val path = uri.encodedPath.orEmpty()
                if (path.startsWith("/photo/:/transcode")) {
                    val innerUrl = uri.getQueryParameter("url").orEmpty()
                    if (innerUrl.isNotEmpty()) {
                        return "plex::$innerUrl"
                    }
                }
                if (path.isNotEmpty()) "plex::$path" else trimmed
            } catch (_: Exception) {
                trimmed.substringBefore("?X-Plex-Token=").substringBefore("&X-Plex-Token=")
            }
        }
        return trimmed
    }

    fun markServerUrlFailed(url: String) {
        if (url.isNotBlank()) {
            failedServerUrls.add(url)
        }
    }

    fun hasServerUrlFailed(url: String): Boolean {
        return url.isNotBlank() && failedServerUrls.contains(url)
    }

    fun artistCacheKey(artistName: String): String {
        return "artist::${normalizeKey(cleanArtistName(artistName))}"
    }

    fun albumCacheKey(artistName: String, albumTitle: String): String {
        val cleanArtist = normalizeKey(cleanArtistName(artistName))
        val cleanAlbum = normalizeKey(cleanAlbumTitle(albumTitle))
        return "album::$cleanArtist::$cleanAlbum"
    }

    fun trackCacheKey(artistName: String, albumTitle: String, trackTitle: String): String {
        val cleanAlbum = normalizeKey(cleanAlbumTitle(albumTitle))
        if (cleanAlbum.isNotEmpty() && cleanAlbum != "unknown album" && cleanAlbum != "unknown") {
            return albumCacheKey(artistName, albumTitle)
        }
        val cleanArtist = normalizeKey(cleanArtistName(artistName))
        val cleanTrack = normalizeKey(cleanTrackTitle(trackTitle))
        return "track::$cleanArtist::$cleanTrack"
    }

    fun getCachedArtistArtwork(artistName: String): String? {
        if (artistName.isBlank()) return null
        return getCachedUrl(artistCacheKey(artistName))
    }

    fun getCachedAlbumArtwork(artistName: String, albumTitle: String): String? {
        if (albumTitle.isBlank() && artistName.isBlank()) return null
        return getCachedUrl(albumCacheKey(artistName, albumTitle))
            ?: if (artistName.isNotBlank()) getCachedArtistArtwork(artistName) else null
    }

    fun getCachedTrackArtwork(artistName: String, albumTitle: String, trackTitle: String): String? {
        return getCachedUrl(trackCacheKey(artistName, albumTitle, trackTitle))
            ?: getCachedAlbumArtwork(artistName, albumTitle)
            ?: getCachedUrl("track::${normalizeKey(cleanArtistName(artistName))}::${normalizeKey(cleanTrackTitle(trackTitle))}")
    }

    fun getCachedUrl(cacheKey: String): String? {
        val mem = memoryCache[cacheKey]
        if (!mem.isNullOrBlank() && mem != NEGATIVE_SENTINEL) return mem
        val stored = prefs?.getString(cacheKey, null)
        if (!stored.isNullOrBlank() && stored != NEGATIVE_SENTINEL && isValidHttpUrl(stored)) {
            memoryCache[cacheKey] = stored
            return stored
        }
        return null
    }

    private fun isNegativeCached(cacheKey: String): Boolean {
        val ts = negativeCacheTimestamps[cacheKey] ?: return false
        if (System.currentTimeMillis() - ts < NEGATIVE_TTL_MS) {
            return true
        }
        negativeCacheTimestamps.remove(cacheKey)
        return false
    }

    private const val MAX_MEMORY_CACHE_ENTRIES = 600
    private const val MAX_NEGATIVE_CACHE_ENTRIES = 400
    private const val MAX_FAILED_URLS_ENTRIES = 250

    private fun putPositiveCache(cacheKey: String, url: String) {
        if (!isValidHttpUrl(url)) return
        if (memoryCache.size >= MAX_MEMORY_CACHE_ENTRIES) {
            val keysToRemove = memoryCache.keys.take(MAX_MEMORY_CACHE_ENTRIES / 4)
            keysToRemove.forEach { memoryCache.remove(it) }
        }
        memoryCache[cacheKey] = url
        negativeCacheTimestamps.remove(cacheKey)
        prefs?.edit()?.putString(cacheKey, url)?.apply()
        _resolvedUrlsFlow.update { current ->
            if (current[cacheKey] == url) current else current + (cacheKey to url)
        }
    }

    private fun putNegativeCache(cacheKey: String) {
        if (negativeCacheTimestamps.size >= MAX_NEGATIVE_CACHE_ENTRIES) {
            val now = System.currentTimeMillis()
            val expired = negativeCacheTimestamps.entries
                .filter { now - it.value >= NEGATIVE_TTL_MS }
                .map { it.key }
            expired.forEach { negativeCacheTimestamps.remove(it) }
            if (negativeCacheTimestamps.size >= MAX_NEGATIVE_CACHE_ENTRIES) {
                negativeCacheTimestamps.keys.take(MAX_NEGATIVE_CACHE_ENTRIES / 4)
                    .forEach { negativeCacheTimestamps.remove(it) }
            }
        }
        negativeCacheTimestamps[cacheKey] = System.currentTimeMillis()
    }

    /**
     * Proactively trims in-memory artwork URL caches, negative caches, and failed server URL sets
     * when Android signals memory pressure or when [com.example.data.memory.ZuneMemoryManager]
     * detects elevated heap utilization during heavy playback sessions.
     */
    fun trimMemory(level: Int) {
        val now = System.currentTimeMillis()
        val expiredNegatives = negativeCacheTimestamps.entries
            .filter { now - it.value >= NEGATIVE_TTL_MS }
            .map { it.key }
        expiredNegatives.forEach { negativeCacheTimestamps.remove(it) }

        if (failedServerUrls.size > MAX_FAILED_URLS_ENTRIES) {
            failedServerUrls.clear()
        }

        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            // Keep only a compact working set in memory; full set remains backed by SharedPreferences/Room
            if (memoryCache.size > 150) {
                val keysToDrop = memoryCache.keys.take(memoryCache.size - 150)
                keysToDrop.forEach { memoryCache.remove(it) }
            }
        }
    }

    /**
     * Requests artwork resolution asynchronously on IO dispatcher (deduplicated per cacheKey)
     * and persists any resolved URLs into Room SQLite + SharedPreferences + StateFlow.
     */
    fun enqueueArtistLookup(
        artistRatingKey: String = "",
        artistName: String
    ) {
        val cleanArtist = cleanArtistName(artistName)
        if (cleanArtist.isBlank() || isGenericPlaceholderName(cleanArtist)) return
        val key = artistCacheKey(cleanArtist)
        if (getCachedUrl(key) != null || isNegativeCached(key)) return
        if (inFlightRequests.putIfAbsent(key, true) != null) return

        scope.launch {
            try {
                val resolved = fetchArtistArtwork(artistName)
                if (!resolved.isNullOrBlank()) {
                    persistArtistArtworkToRoom(artistRatingKey, artistName, resolved)
                }
            } finally {
                inFlightRequests.remove(key)
            }
        }
    }

    fun enqueueAlbumLookup(
        albumRatingKey: String = "",
        albumTitle: String,
        artistName: String
    ) {
        val cleanAlbum = cleanAlbumTitle(albumTitle)
        val cleanArtist = cleanArtistName(artistName)
        if (cleanAlbum.isBlank() && cleanArtist.isBlank()) return
        val key = albumCacheKey(cleanArtist, cleanAlbum)
        if (getCachedUrl(key) != null || isNegativeCached(key)) return
        if (inFlightRequests.putIfAbsent(key, true) != null) return

        scope.launch {
            try {
                val resolved = fetchAlbumArtwork(albumTitle, artistName)
                if (resolved != null && resolved.coverUrl.isNotBlank()) {
                    persistAlbumArtworkToRoom(
                        albumRatingKey = albumRatingKey,
                        albumTitle = albumTitle,
                        artistName = artistName,
                        coverUrl = resolved.coverUrl,
                        artistUrl = resolved.artistUrl
                    )
                }
            } finally {
                inFlightRequests.remove(key)
            }
        }
    }

    fun enqueueTrackLookup(
        trackRatingKey: String = "",
        trackTitle: String,
        artistName: String,
        albumTitle: String
    ) {
        val key = trackCacheKey(artistName, albumTitle, trackTitle)
        val explicitTrackKey = "track::${normalizeKey(cleanArtistName(artistName))}::${normalizeKey(cleanTrackTitle(trackTitle))}"
        if (getCachedUrl(key) != null || isNegativeCached(explicitTrackKey)) return
        if (inFlightRequests.putIfAbsent(explicitTrackKey, true) != null) return

        scope.launch {
            try {
                val resolved = fetchTrackArtwork(trackTitle, artistName, albumTitle)
                if (resolved != null && resolved.coverUrl.isNotBlank()) {
                    persistTrackArtworkToRoom(
                        trackRatingKey = trackRatingKey,
                        trackTitle = trackTitle,
                        albumTitle = albumTitle,
                        artistName = artistName,
                        coverUrl = resolved.coverUrl,
                        artistUrl = resolved.artistUrl
                    )
                }
            } finally {
                inFlightRequests.remove(explicitTrackKey)
            }
        }
    }

    private suspend fun persistArtistArtworkToRoom(
        artistRatingKey: String,
        artistName: String,
        artistUrl: String
    ) {
        val ctx = appContext ?: return
        try {
            val dao = AppDatabase.getDatabase(ctx).plexDao()
            dao.saveResolvedArtistArtworkEverywhere(
                artistRatingKey = artistRatingKey,
                artistName = artistName,
                thumbUrl = artistUrl
            )
            onArtworkPersistedListener?.invoke("artist", artistRatingKey.ifBlank { artistName }, artistUrl, artistUrl)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist artist artwork to Room: ${e.message}")
        }
    }

    private suspend fun persistAlbumArtworkToRoom(
        albumRatingKey: String,
        albumTitle: String,
        artistName: String,
        coverUrl: String,
        artistUrl: String
    ) {
        val ctx = appContext ?: return
        try {
            val dao = AppDatabase.getDatabase(ctx).plexDao()
            dao.saveResolvedAlbumArtworkEverywhere(
                albumRatingKey = albumRatingKey,
                albumTitle = albumTitle,
                artistName = artistName,
                thumbUrl = coverUrl,
                artistThumbUrl = artistUrl
            )
            onArtworkPersistedListener?.invoke("album", albumRatingKey.ifBlank { "$artistName|$albumTitle" }, coverUrl, artistUrl)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist album artwork to Room: ${e.message}")
        }
    }

    private suspend fun persistTrackArtworkToRoom(
        trackRatingKey: String,
        trackTitle: String,
        albumTitle: String,
        artistName: String,
        coverUrl: String,
        artistUrl: String
    ) {
        val ctx = appContext ?: return
        try {
            val dao = AppDatabase.getDatabase(ctx).plexDao()
            dao.saveResolvedTrackArtworkEverywhere(
                trackRatingKey = trackRatingKey,
                albumTitle = albumTitle,
                artistName = artistName,
                thumbUrl = coverUrl,
                artistThumbUrl = artistUrl
            )
            onArtworkPersistedListener?.invoke("track", trackRatingKey.ifBlank { "$artistName|$albumTitle|$trackTitle" }, coverUrl, artistUrl)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist track artwork to Room: ${e.message}")
        }
    }

    /**
     * Looks up artist portrait/cover image from:
     * 1. Deezer Public Artist Search API
     * 2. TheAudioDB Public Artist Search API
     * 3. Apple iTunes Search API (top album artwork for the artist)
     */
    suspend fun fetchArtistArtwork(artistName: String): String? = withContext(Dispatchers.IO) {
        val cleanedArtist = cleanArtistName(artistName)
        if (cleanedArtist.isBlank() || isGenericPlaceholderName(cleanedArtist)) return@withContext null

        val cacheKey = artistCacheKey(cleanedArtist)
        getCachedUrl(cacheKey)?.let { return@withContext it }
        if (isNegativeCached(cacheKey)) return@withContext null

        val resolved = networkSemaphore.withPermit {
            getCachedUrl(cacheKey)?.let { return@withPermit it }
            queryDeezerArtist(cleanedArtist)
                ?: queryAudioDbArtist(cleanedArtist)
                ?: queryItunesArtistFallback(cleanedArtist)
        }

        if (!resolved.isNullOrBlank()) {
            putPositiveCache(cacheKey, resolved)
            return@withContext resolved
        } else {
            putNegativeCache(cacheKey)
            return@withContext null
        }
    }

    /**
     * Looks up album cover artwork (and artist image if available) from:
     * 1. Deezer Public Album Search API
     * 2. Apple iTunes Album Search API
     * 3. MusicBrainz Release Search + Cover Art Archive
     * 4. Artist image fallback if album is untitled/single
     */
    suspend fun fetchAlbumArtwork(albumTitle: String, artistName: String): ResolvedArtwork? = withContext(Dispatchers.IO) {
        val cleanedAlbum = cleanAlbumTitle(albumTitle)
        val cleanedArtist = cleanArtistName(artistName)
        if (cleanedAlbum.isBlank() && cleanedArtist.isBlank()) return@withContext null

        val albumKey = albumCacheKey(cleanedArtist, cleanedAlbum)
        val artistKey = artistCacheKey(cleanedArtist)
        val cachedCover = getCachedUrl(albumKey)
        val cachedArtist = getCachedUrl(artistKey).orEmpty()
        if (!cachedCover.isNullOrBlank()) {
            return@withContext ResolvedArtwork(cachedCover, cachedArtist)
        }
        if (isNegativeCached(albumKey)) return@withContext null

        val resolved = networkSemaphore.withPermit {
            getCachedUrl(albumKey)?.let {
                return@withPermit ResolvedArtwork(it, getCachedUrl(artistKey).orEmpty())
            }
            if (cleanedAlbum.isNotBlank() && !isGenericPlaceholderName(cleanedAlbum)) {
                queryDeezerAlbum(cleanedAlbum, cleanedArtist)
                    ?: queryItunesAlbum(cleanedAlbum, cleanedArtist)
                    ?: queryMusicBrainzCoverArt(cleanedAlbum, cleanedArtist)
            } else {
                null
            }
        } ?: run {
            // Fallback to artist image if album lookup returned nothing
            val fallbackArtistImg = fetchArtistArtwork(cleanedArtist)
            if (!fallbackArtistImg.isNullOrBlank()) {
                ResolvedArtwork(fallbackArtistImg, fallbackArtistImg)
            } else {
                null
            }
        }

        if (resolved != null && resolved.coverUrl.isNotBlank()) {
            putPositiveCache(albumKey, resolved.coverUrl)
            if (resolved.artistUrl.isNotBlank() && cleanedArtist.isNotBlank()) {
                putPositiveCache(artistKey, resolved.artistUrl)
            }
            return@withContext resolved
        } else {
            putNegativeCache(albumKey)
            return@withContext null
        }
    }

    /**
     * Looks up song/track artwork from:
     * 1. Cached album artwork (if the song belongs to a known album)
     * 2. Album artwork lookup (Deezer / iTunes / Cover Art Archive)
     * 3. Deezer Track Search API (using track title + artist name)
     * 4. Apple iTunes Song Search API (using track title + artist name)
     * 5. Artist image fallback
     */
    suspend fun fetchTrackArtwork(
        trackTitle: String,
        artistName: String,
        albumTitle: String
    ): ResolvedArtwork? = withContext(Dispatchers.IO) {
        val cleanedTrack = cleanTrackTitle(trackTitle)
        val cleanedArtist = cleanArtistName(artistName)
        val cleanedAlbum = cleanAlbumTitle(albumTitle)

        val albumKey = albumCacheKey(cleanedArtist, cleanedAlbum)
        val artistKey = artistCacheKey(cleanedArtist)
        val explicitTrackKey = "track::${normalizeKey(cleanedArtist)}::${normalizeKey(cleanedTrack)}"

        // 1. Check existing cache first
        val cachedCover = getCachedUrl(albumKey) ?: getCachedUrl(explicitTrackKey)
        if (!cachedCover.isNullOrBlank()) {
            return@withContext ResolvedArtwork(cachedCover, getCachedUrl(artistKey).orEmpty())
        }

        // 2. If the track has a meaningful album title, try album search first (resolves the whole album at once)
        if (cleanedAlbum.isNotBlank() && !isGenericPlaceholderName(cleanedAlbum)) {
            val albumResolved = fetchAlbumArtwork(cleanedAlbum, cleanedArtist)
            if (albumResolved != null && albumResolved.coverUrl.isNotBlank()) {
                putPositiveCache(explicitTrackKey, albumResolved.coverUrl)
                return@withContext albumResolved
            }
        }

        if (isNegativeCached(explicitTrackKey)) return@withContext null

        // 3. Query track-level endpoints by trackTitle + artistName
        val trackResolved = networkSemaphore.withPermit {
            if (cleanedTrack.isNotBlank()) {
                queryDeezerTrack(cleanedTrack, cleanedArtist)
                    ?: queryItunesTrack(cleanedTrack, cleanedArtist)
            } else {
                null
            }
        } ?: run {
            val artistFallback = fetchArtistArtwork(cleanedArtist)
            if (!artistFallback.isNullOrBlank()) {
                ResolvedArtwork(artistFallback, artistFallback)
            } else {
                null
            }
        }

        if (trackResolved != null && trackResolved.coverUrl.isNotBlank()) {
            putPositiveCache(explicitTrackKey, trackResolved.coverUrl)
            if (cleanedAlbum.isNotBlank() && !isGenericPlaceholderName(cleanedAlbum)) {
                putPositiveCache(albumKey, trackResolved.coverUrl)
            }
            if (trackResolved.artistUrl.isNotBlank() && cleanedArtist.isNotBlank()) {
                putPositiveCache(artistKey, trackResolved.artistUrl)
            }
            return@withContext trackResolved
        } else {
            putNegativeCache(explicitTrackKey)
            return@withContext null
        }
    }

    private fun queryDeezerArtist(artistName: String): String? {
        return try {
            val encoded = URLEncoder.encode(artistName, "UTF-8")
            val url = "https://api.deezer.com/search/artist?q=$encoded&limit=5"
            val body = executeGet(url) ?: return null
            val data = JSONObject(body).optJSONArray("data") ?: return null
            val targetNorm = normalizeKey(artistName)

            var firstValidPic: String? = null
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val name = item.optString("name")
                val pic = selectBestDeezerImage(item, "picture")
                if (pic.isNullOrBlank()) continue
                if (firstValidPic == null) firstValidPic = pic
                val candidateNorm = normalizeKey(cleanArtistName(name))
                if (candidateNorm == targetNorm || candidateNorm.contains(targetNorm) || targetNorm.contains(candidateNorm)) {
                    return pic
                }
            }
            firstValidPic
        } catch (e: Exception) {
            Log.d(TAG, "Deezer artist search error for '$artistName': ${e.message}")
            null
        }
    }

    private fun queryAudioDbArtist(artistName: String): String? {
        return try {
            val encoded = URLEncoder.encode(artistName, "UTF-8")
            val url = "https://www.theaudiodb.com/api/v1/json/2/search.php?s=$encoded"
            val body = executeGet(url) ?: return null
            val artists = JSONObject(body).optJSONArray("artists") ?: return null
            if (artists.length() == 0) return null
            val first = artists.optJSONObject(0) ?: return null
            val thumb = first.optString("strArtistThumb").takeIf { isValidHttpUrl(it) }
                ?: first.optString("strArtistFanart").takeIf { isValidHttpUrl(it) }
                ?: first.optString("strArtistWideThumb").takeIf { isValidHttpUrl(it) }
            thumb
        } catch (e: Exception) {
            null
        }
    }

    private fun queryItunesArtistFallback(artistName: String): String? {
        return try {
            val encoded = URLEncoder.encode(artistName, "UTF-8")
            val url = "https://itunes.apple.com/search?term=$encoded&entity=album&limit=5"
            val body = executeGet(url) ?: return null
            val results = JSONObject(body).optJSONArray("results") ?: return null
            val targetNorm = normalizeKey(artistName)
            var fallbackArt: String? = null
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val candidateArtist = normalizeKey(cleanArtistName(item.optString("artistName")))
                val art = upgradeItunesArtworkUrl(item.optString("artworkUrl100"))
                if (art.isNullOrBlank()) continue
                if (fallbackArt == null) fallbackArt = art
                if (candidateArtist == targetNorm || candidateArtist.contains(targetNorm)) {
                    return art
                }
            }
            fallbackArt
        } catch (e: Exception) {
            null
        }
    }

    private fun queryDeezerAlbum(albumTitle: String, artistName: String): ResolvedArtwork? {
        return try {
            val query = if (artistName.isNotBlank() && !isGenericPlaceholderName(artistName)) {
                "$artistName $albumTitle"
            } else {
                albumTitle
            }
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://api.deezer.com/search/album?q=$encoded&limit=6"
            val body = executeGet(url) ?: return null
            val data = JSONObject(body).optJSONArray("data") ?: return null
            if (data.length() == 0) return null

            val targetAlbumNorm = normalizeKey(albumTitle)
            val targetArtistNorm = normalizeKey(artistName)

            var bestFallback: ResolvedArtwork? = null
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val cover = selectBestDeezerImage(item, "cover") ?: continue
                val artistObj = item.optJSONObject("artist")
                val artistPic = if (artistObj != null) selectBestDeezerImage(artistObj, "picture").orEmpty() else ""
                val candidate = ResolvedArtwork(cover, artistPic)
                if (bestFallback == null) bestFallback = candidate

                val candidateAlbum = normalizeKey(cleanAlbumTitle(item.optString("title")))
                val candidateArtist = normalizeKey(cleanArtistName(artistObj?.optString("name").orEmpty()))

                val albumMatches = candidateAlbum == targetAlbumNorm ||
                    candidateAlbum.contains(targetAlbumNorm) ||
                    targetAlbumNorm.contains(candidateAlbum)
                val artistMatches = targetArtistNorm.isEmpty() ||
                    candidateArtist == targetArtistNorm ||
                    candidateArtist.contains(targetArtistNorm) ||
                    targetArtistNorm.contains(candidateArtist)

                if (albumMatches && artistMatches) {
                    return candidate
                }
            }
            bestFallback
        } catch (e: Exception) {
            Log.d(TAG, "Deezer album search error for '$artistName - $albumTitle': ${e.message}")
            null
        }
    }

    private fun queryItunesAlbum(albumTitle: String, artistName: String): ResolvedArtwork? {
        return try {
            val query = if (artistName.isNotBlank() && !isGenericPlaceholderName(artistName)) {
                "$artistName $albumTitle"
            } else {
                albumTitle
            }
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://itunes.apple.com/search?term=$encoded&entity=album&limit=6"
            val body = executeGet(url) ?: return null
            val results = JSONObject(body).optJSONArray("results") ?: return null
            if (results.length() == 0) return null

            val targetAlbumNorm = normalizeKey(albumTitle)
            val targetArtistNorm = normalizeKey(artistName)

            var bestFallback: ResolvedArtwork? = null
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val art = upgradeItunesArtworkUrl(item.optString("artworkUrl100")) ?: continue
                val candidate = ResolvedArtwork(art, "")
                if (bestFallback == null) bestFallback = candidate

                val candidateAlbum = normalizeKey(cleanAlbumTitle(item.optString("collectionName")))
                val candidateArtist = normalizeKey(cleanArtistName(item.optString("artistName")))

                val albumMatches = candidateAlbum == targetAlbumNorm ||
                    candidateAlbum.contains(targetAlbumNorm) ||
                    targetAlbumNorm.contains(candidateAlbum)
                val artistMatches = targetArtistNorm.isEmpty() ||
                    candidateArtist == targetArtistNorm ||
                    candidateArtist.contains(targetArtistNorm) ||
                    targetArtistNorm.contains(candidateArtist)

                if (albumMatches && artistMatches) {
                    return candidate
                }
            }
            bestFallback
        } catch (e: Exception) {
            null
        }
    }

    private fun queryMusicBrainzCoverArt(albumTitle: String, artistName: String): ResolvedArtwork? {
        return try {
            val rawQuery = if (artistName.isNotBlank() && !isGenericPlaceholderName(artistName)) {
                "release:\"$albumTitle\" AND artist:\"$artistName\""
            } else {
                "release:\"$albumTitle\""
            }
            val encoded = URLEncoder.encode(rawQuery, "UTF-8")
            val url = "https://musicbrainz.org/ws/2/release/?query=$encoded&limit=3&fmt=json"
            val body = executeGet(url) ?: return null
            val releases = JSONObject(body).optJSONArray("releases") ?: return null
            for (i in 0 until releases.length()) {
                val rel = releases.optJSONObject(i) ?: continue
                val mbid = rel.optString("id")
                if (mbid.isNotBlank()) {
                    val coverUrl = "https://coverartarchive.org/release/$mbid/front-500"
                    if (checkUrlExists(coverUrl)) {
                        return ResolvedArtwork(coverUrl, "")
                    }
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun queryDeezerTrack(trackTitle: String, artistName: String): ResolvedArtwork? {
        return try {
            val query = if (artistName.isNotBlank() && !isGenericPlaceholderName(artistName)) {
                "$artistName $trackTitle"
            } else {
                trackTitle
            }
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://api.deezer.com/search/track?q=$encoded&limit=5"
            val body = executeGet(url) ?: return null
            val data = JSONObject(body).optJSONArray("data") ?: return null
            if (data.length() == 0) return null

            val targetTrackNorm = normalizeKey(trackTitle)
            val targetArtistNorm = normalizeKey(artistName)

            var bestFallback: ResolvedArtwork? = null
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val albumObj = item.optJSONObject("album")
                val artistObj = item.optJSONObject("artist")
                val cover = if (albumObj != null) selectBestDeezerImage(albumObj, "cover") else null
                val artistPic = if (artistObj != null) selectBestDeezerImage(artistObj, "picture").orEmpty() else ""
                val effectiveCover = cover ?: artistPic.takeIf { it.isNotBlank() } ?: continue

                val candidate = ResolvedArtwork(effectiveCover, artistPic)
                if (bestFallback == null) bestFallback = candidate

                val candidateTrack = normalizeKey(cleanTrackTitle(item.optString("title")))
                val candidateArtist = normalizeKey(cleanArtistName(artistObj?.optString("name").orEmpty()))

                val trackMatches = candidateTrack == targetTrackNorm ||
                    candidateTrack.contains(targetTrackNorm) ||
                    targetTrackNorm.contains(candidateTrack)
                val artistMatches = targetArtistNorm.isEmpty() ||
                    candidateArtist == targetArtistNorm ||
                    candidateArtist.contains(targetArtistNorm) ||
                    targetArtistNorm.contains(candidateArtist)

                if (trackMatches && artistMatches) {
                    return candidate
                }
            }
            bestFallback
        } catch (e: Exception) {
            null
        }
    }

    private fun queryItunesTrack(trackTitle: String, artistName: String): ResolvedArtwork? {
        return try {
            val query = if (artistName.isNotBlank() && !isGenericPlaceholderName(artistName)) {
                "$artistName $trackTitle"
            } else {
                trackTitle
            }
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://itunes.apple.com/search?term=$encoded&entity=song&limit=5"
            val body = executeGet(url) ?: return null
            val results = JSONObject(body).optJSONArray("results") ?: return null
            if (results.length() == 0) return null

            val targetTrackNorm = normalizeKey(trackTitle)
            val targetArtistNorm = normalizeKey(artistName)

            var bestFallback: ResolvedArtwork? = null
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val art = upgradeItunesArtworkUrl(item.optString("artworkUrl100")) ?: continue
                val candidate = ResolvedArtwork(art, "")
                if (bestFallback == null) bestFallback = candidate

                val candidateTrack = normalizeKey(cleanTrackTitle(item.optString("trackName")))
                val candidateArtist = normalizeKey(cleanArtistName(item.optString("artistName")))

                val trackMatches = candidateTrack == targetTrackNorm ||
                    candidateTrack.contains(targetTrackNorm) ||
                    targetTrackNorm.contains(candidateTrack)
                val artistMatches = targetArtistNorm.isEmpty() ||
                    candidateArtist == targetArtistNorm ||
                    candidateArtist.contains(targetArtistNorm) ||
                    targetArtistNorm.contains(candidateArtist)

                if (trackMatches && artistMatches) {
                    return candidate
                }
            }
            bestFallback
        } catch (e: Exception) {
            null
        }
    }

    private fun executeGet(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "ZuneMusicPlayer/1.0 (https://example.com)")
            .header("Accept", "application/json")
            .build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            response.body?.string()
        }
    }

    private fun checkUrlExists(url: String): Boolean {
        return try {
            val request = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "ZuneMusicPlayer/1.0 (https://example.com)")
                .build()
            httpClient.newCall(request).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    internal fun selectBestDeezerImage(json: JSONObject, prefix: String): String? {
        val candidates = listOf(
            json.optString("${prefix}_big"),
            json.optString("${prefix}_xl"),
            json.optString("${prefix}_medium"),
            json.optString(prefix)
        )
        for (url in candidates) {
            if (isValidHttpUrl(url) &&
                !url.contains("/images/artist//") &&
                !url.contains("/images/cover//") &&
                !url.endsWith("/images/artist/") &&
                !url.endsWith("/images/cover/")
            ) {
                return url
            }
        }
        return null
    }

    internal fun upgradeItunesArtworkUrl(rawUrl: String): String? {
        if (!isValidHttpUrl(rawUrl)) return null
        return rawUrl
            .replace("100x100bb", "600x600bb")
            .replace("100x100", "600x600")
    }

    internal fun cleanAlbumTitle(raw: String): String {
        return raw
            .replace(Regex("\\s*\\((?:Deluxe|Expanded|Remaster(?:ed)?|Special|Collector'?s|Anniversary|Bonus|Explicit|Clean|Edition|Version|Disc \\d+|CD\\s*\\d+)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[(?:Deluxe|Expanded|Remaster(?:ed)?|Special|Edition|Version|Disc \\d+|CD\\s*\\d+|Explicit|Clean)[^]]*\\]", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    internal fun cleanTrackTitle(raw: String): String {
        return raw
            .replace(Regex("\\s*\\((?:feat(?:uring)?\\.?|ft\\.?|(?:with|Remaster(?:ed)?|Radio Edit|Official|Audio|Video|Live|Explicit|Clean|Edit|Mix|Version)\\b)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[(?:feat(?:uring)?\\.?|ft\\.?|(?:with|Remaster(?:ed)?|Radio Edit|Official|Audio|Video|Live|Explicit|Clean|Edit|Mix|Version)\\b)[^]]*\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+\\b(?:feat(?:uring)?\\.?|ft\\.?)\\s+.*$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    internal fun cleanArtistName(raw: String): String {
        return raw
            .replace(Regex("\\s+\\b(?:feat(?:uring)?\\.?|ft\\.?)\\s+.*$", RegexOption.IGNORE_CASE), "")
            .split(";", "/", ",")
            .firstOrNull()
            ?.trim()
            .orEmpty()
    }

    internal fun normalizeKey(raw: String): String {
        return raw
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\p{L}\\p{N}]+"), " ")
            .trim()
    }

    internal fun isGenericPlaceholderName(name: String): Boolean {
        val norm = normalizeKey(name)
        return norm.isEmpty() ||
            norm == "unknown" ||
            norm == "unknown artist" ||
            norm == "unknown album" ||
            norm == "various artists" ||
            norm == "various" ||
            norm == "va" ||
            norm == "track"
    }

    private fun isValidHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    }

    /**
     * Downloads and permanently caches album or artist artwork to the local ArtworkDiskLruCache
     * for offline availability.
     * When successful, saves both full-res and low-res thumbnails and updates disk cache generation.
     */
    suspend fun cacheArtworkToDiskLocally(
        url: String,
        metaKey: String = "",
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES
    ): File? = withContext(Dispatchers.IO) {
        if (!isValidHttpUrl(url)) return@withContext null
        val lru = diskLruCache ?: return@withContext null

        val urlKey = normalizeUrlCacheKey(url)
        val existing = (if (metaKey.isNotEmpty()) lru.getFile(metaKey, stage) else null)
            ?: lru.getFile(urlKey, stage)
        if (existing != null && existing.exists() && existing.length() > 0) {
            return@withContext existing
        }

        try {
            val rewrittenUrl = rewritePlexArtworkUrlIfNeeded(url)
            val requestBuilder = Request.Builder()
                .url(rewrittenUrl)
                .header("User-Agent", "ZuneMusicPlayer/1.0 (Android)")
                .header("Accept", "image/webp,image/jpeg,image/*")

            val token = sanitizeAsciiHeaderValue(activePlexToken)
            if (isLikelyPlexUrl(rewrittenUrl)) {
                for ((headerName, headerValue) in com.example.data.local.PlexServerStorage.buildStandardPlexHeaders(appContext)) {
                    if (headerValue.isNotBlank()) {
                        requestBuilder.header(headerName, headerValue)
                    }
                }
                if (token.isNotEmpty()) {
                    requestBuilder.header("X-Plex-Token", token)
                }
            }

            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val bytes = response.body?.bytes() ?: return@withContext null
                if (bytes.isNotEmpty()) {
                    val saved = lru.put(
                        logicalKey = urlKey,
                        stage = stage,
                        bytes = bytes,
                        generateLowResIfFull = (stage == ArtworkResolutionStage.FULL_RES)
                    )
                    if (metaKey.isNotEmpty()) {
                        lru.put(
                            logicalKey = metaKey,
                            stage = stage,
                            bytes = bytes,
                            generateLowResIfFull = (stage == ArtworkResolutionStage.FULL_RES)
                        )
                    }
                    _diskCacheGenerationFlow.update { it + 1L }
                    saved
                } else null
            }
        } catch (e: Exception) {
            Log.d(TAG, "cacheArtworkToDiskLocally exception for ${LogUrlRedactor.redact(url)}: ${e.message}")
            null
        }
    }

    /**
     * Proactively caches artwork for a track (cover + artist) into local disk storage and Room
     * so that the album art remains fully viewable even when offline or during poor network conditions.
     */
    fun preloadArtworkForTrack(track: com.example.model.Track) {
        scope.launch {
            val albumMetaKey = albumCacheKey(track.artist, track.album)
            val artistMetaKey = artistCacheKey(track.artist)
            if (track.thumbUrl.isNotBlank()) {
                cacheArtworkToDiskLocally(track.thumbUrl, metaKey = albumMetaKey)
            }
            if (track.artistThumbUrl.isNotBlank()) {
                cacheArtworkToDiskLocally(track.artistThumbUrl, metaKey = artistMetaKey)
            }
        }
    }
}
