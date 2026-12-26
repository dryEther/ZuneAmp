package com.example.data.player

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.model.AudioQualityTier
import com.example.model.Track
import com.example.model.TrackBufferVisualState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

import com.example.data.storage.ZuneStorageManager

/**
 * High-performance, low-latency audio caching and streaming engine inspired by Plexamp.
 *
 * Provides:
 * 1. Zero-latency instant playback from local LRU flash storage for previously played or pre-fetched tracks.
 * 2. An embedded localhost (127.0.0.1) HTTP streaming proxy that shields Android's MediaPlayer from
 *    flaky Stagefright sockets, Wi-Fi dormancy, and DNS timeouts by delegating network operations
 *    to OkHttp with connection pooling, keep-alive, and multi-candidate failover.
 * 3. Simultaneous stream-and-cache: incoming audio streams are piped to MediaPlayer while saving
 *    to local disk cache so subsequent plays are instant.
 * 4. Background intelligent pre-caching of upcoming tracks in the playback queue.
 */
class PlexAudioCacheManager(
    private val context: Context,
    private val customHttpClient: OkHttpClient? = null,
    val storageManager: ZuneStorageManager = ZuneStorageManager(
        context,
        customHttpClient ?: com.example.data.remote.ZuneHttpClientProvider.plexClientBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .build()
    )
) {
    companion object {
        private const val TAG = "PlexAudioCache"
        private const val MIN_VALID_AUDIO_BYTES = 32L * 1024L // 32 KB minimum to consider valid audio
        private const val MIN_COMPLETE_TRANSCODE_CACHE_BYTES = 256L * 1024L // 256 KB minimum for headerless transcode streams
        private const val MIN_SMART_CACHE_LONG_TRACK_BYTES = 128L * 1024L // 128 KB minimum for smart-cached full tracks
        private const val BUFFER_SIZE = 32 * 1024 // 32 KB copy buffer
        const val NEXT_TRACK_PARTIAL_BUFFER_BYTES = 1536L * 1024L // 1.5 MB head buffer for immediate next track transition
        const val UPCOMING_SKIP_PARTIAL_BUFFER_BYTES = 640L * 1024L // 640 KB head buffer for next few tracks for smooth skips

        /**
         * Checks if a byte header looks like valid binary audio rather than an XML/HTML/JSON/M3U8 error page.
         */
        fun isValidAudioBytes(header: ByteArray, readLen: Int, contentType: String = ""): Boolean {
            if (readLen <= 0) return false
            val lowerType = contentType.lowercase()
            if (lowerType.contains("text/html") ||
                lowerType.contains("text/xml") ||
                lowerType.contains("application/xml") ||
                lowerType.contains("application/json") ||
                lowerType.contains("mpegurl")
            ) {
                return false
            }
            val prefix = String(header, 0, minOf(readLen, 32), Charsets.ISO_8859_1).trimStart().lowercase()
            if (prefix.startsWith("<?xml") ||
                prefix.startsWith("<html") ||
                prefix.startsWith("<!doc") ||
                prefix.startsWith("<mediacontainer") ||
                prefix.startsWith("{\"") ||
                prefix.startsWith("#extm3u") ||
                prefix.startsWith("404 ") ||
                prefix.startsWith("400 ") ||
                prefix.startsWith("500 ")
            ) {
                return false
            }
            return true
        }

        /**
         * Extracts `scheme://host:port` origin from a URL so `onCandidateRouteRecovered` never
         * mistakes a full track path for a base server address.
         */
        fun extractServerOrigin(url: String): String {
            val trimmed = url.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            return try {
                val jUri = java.net.URI(trimmed)
                val scheme = jUri.scheme ?: return ""
                val authority = jUri.rawAuthority ?: return ""
                "$scheme://$authority"
            } catch (_: Exception) {
                try {
                    val schemeIdx = trimmed.indexOf("://")
                    if (schemeIdx <= 0) return ""
                    val afterScheme = schemeIdx + 3
                    val slashIdx = trimmed.indexOf('/', afterScheme)
                    val queryIdx = trimmed.indexOf('?', afterScheme)
                    val endIdx = listOf(slashIdx, queryIdx).filter { it > 0 }.minOrNull() ?: trimmed.length
                    trimmed.substring(0, endIdx)
                } catch (_: Exception) {
                    ""
                }
            }
        }

        /**
         * If [candidate] is a bare server base URL (e.g. `http://192.168.1.50:32400` with no path),
         * combines it with the path and query string of [referenceUrl] so OkHttp requests the actual
         * audio track on that candidate host rather than the Plex server's XML root page.
         */
        fun expandCandidateUrl(candidate: String, referenceUrl: String): String {
            val trimmed = candidate.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            val origin = extractServerOrigin(trimmed)
            if (origin.isBlank()) return trimmed

            val afterOrigin = trimmed.removePrefix(origin)
            if (afterOrigin.isNotEmpty() && afterOrigin != "/" && !afterOrigin.startsWith("?")) {
                return trimmed
            }

            val refTrimmed = referenceUrl.trim()
            val refOrigin = extractServerOrigin(refTrimmed)
            if (refOrigin.isBlank()) return trimmed
            val refPathAndQuery = refTrimmed.removePrefix(refOrigin)
            if (refPathAndQuery.isEmpty() || refPathAndQuery == "/") {
                return trimmed
            }
            return if (refPathAndQuery.startsWith("/")) {
                "$origin$refPathAndQuery"
            } else {
                "$origin/$refPathAndQuery"
            }
        }

        /**
         * Returns `true` when [error] (or its causal chain) indicates that the target server host
         * itself is unreachable (DNS failure, refused/timed-out TCP connect, no route to host,
         * or TLS handshake failure) so the proxy can immediately skip all remaining bitrate
         * variants on that same dead origin instead of burning the entire probe budget.
         */
        fun isHostLevelNetworkFailure(error: Throwable?): Boolean {
            var cursor = error
            var depth = 0
            while (cursor != null && depth < 6) {
                when (cursor) {
                    is ConnectException,
                    is SocketTimeoutException,
                    is UnknownHostException,
                    is NoRouteToHostException,
                    is SSLHandshakeException,
                    is SSLException,
                    is SocketException -> return true
                }
                cursor = cursor.cause
                depth++
            }
            return false
        }

        /**
         * Selects up to [maxTotal] unique proxy candidates while guaranteeing that alternate server
         * origins (e.g. Remote WAN / Plex Relay failover hosts) are NEVER crowded out by multiple
         * bitrate step-downs on the primary (potentially unreachable LAN) host.
         */
        fun selectPrioritizedProxyCandidates(
            primaryUrl: String,
            rawCandidates: List<String>,
            allowTranscodeCandidates: Boolean = true,
            maxTotal: Int = 14
        ): List<String> {
            val selected = ArrayList<String>(maxTotal)
            val seen = HashSet<String>()
            val primaryTrim = primaryUrl.trim()
            if (primaryTrim.isNotBlank() && seen.add(primaryTrim)) {
                selected.add(primaryTrim)
            }
            val primaryOrigin = extractServerOrigin(primaryTrim).lowercase()

            val expandedValid = ArrayList<String>(rawCandidates.size)
            for (cand in rawCandidates) {
                val expanded = expandCandidateUrl(cand, primaryTrim)
                if (expanded.isBlank() || seen.contains(expanded)) continue
                if (!allowTranscodeCandidates && expanded.contains("/music/:/transcode/", ignoreCase = true)) {
                    continue
                }
                if (seen.add(expanded)) {
                    expandedValid.add(expanded)
                }
            }

            // Partition into primary-origin variants vs alternate-origin failover hosts
            val sameOrigin = ArrayList<String>()
            val altOriginFirstPerHost = LinkedHashMap<String, String>()
            val altOriginRemainder = ArrayList<String>()
            for (url in expandedValid) {
                val origin = extractServerOrigin(url).lowercase()
                if (origin.isNotBlank() && origin != primaryOrigin) {
                    if (!altOriginFirstPerHost.containsKey(origin)) {
                        altOriginFirstPerHost[origin] = url
                    } else {
                        altOriginRemainder.add(url)
                    }
                } else {
                    sameOrigin.add(url)
                }
            }

            // Interleave: allow up to 2 primary-origin variants first (e.g. step-down bitrate),
            // then guarantee EVERY distinct alternate server origin gets a top slot, then fill remainder.
            val earlySameCount = minOf(2, sameOrigin.size)
            for (i in 0 until earlySameCount) {
                if (selected.size >= maxTotal) break
                selected.add(sameOrigin[i])
            }
            for (altUrl in altOriginFirstPerHost.values) {
                if (selected.size >= maxTotal) break
                selected.add(altUrl)
            }
            for (altExtra in altOriginRemainder) {
                if (selected.size >= maxTotal) break
                selected.add(altExtra)
            }
            for (i in earlySameCount until sameOrigin.size) {
                if (selected.size >= maxTotal) break
                selected.add(sameOrigin[i])
            }
            return selected
        }

        /**
         * Produces a deterministic fingerprint for a direct Plex media URL (path without ephemeral
         * session/token query parameters) so a partial head buffer is ONLY stitched onto the exact
         * same underlying audio file.
         */
        fun normalizePrefixSourceFingerprint(url: String): String {
            val trimmed = url.trim()
            if (trimmed.isBlank()) return ""
            return try {
                val jUri = java.net.URI(trimmed)
                val path = jUri.rawPath.orEmpty().trim()
                if (path.isNotBlank()) path.lowercase() else trimmed.substringBefore('?').lowercase()
            } catch (_: Exception) {
                trimmed.substringBefore('?').lowercase()
            }
        }

        /**
         * Parses an HTTP `Content-Range` header (e.g. `bytes 1572864-8388607/8388608`) into
         * `(rangeStart, totalLength)` so the proxy can verify exact byte continuity and emit an
         * accurate `Content-Length` header to ExoPlayer.
         */
        fun parseContentRangeStartAndTotal(contentRange: String?): Pair<Long, Long>? {
            if (contentRange.isNullOrBlank()) return null
            val trimmed = contentRange.trim()
            val afterUnit = trimmed.substringAfter("bytes ", missingDelimiterValue = "").trim()
            if (afterUnit.isBlank()) return null
            val rangePart = afterUnit.substringBefore("/", missingDelimiterValue = "").trim()
            val totalPart = afterUnit.substringAfter("/", missingDelimiterValue = "").trim()
            val start = rangePart.substringBefore("-", missingDelimiterValue = "").toLongOrNull() ?: return null
            val total = if (totalPart == "*") -1L else (totalPart.toLongOrNull() ?: -1L)
            return start to total
        }

        /**
         * Extracts the total byte length from a `Content-Range` header including 416 responses
         * (star slash total length) as well as `bytes 0-999/1234567`.
         */
        fun parseContentRangeTotalLength(contentRange: String?): Long {
            if (contentRange.isNullOrBlank()) return -1L
            val totalPart = contentRange.substringAfter("/", missingDelimiterValue = "").trim()
            if (totalPart.isBlank() || totalPart == "*") return -1L
            return totalPart.toLongOrNull() ?: -1L
        }

        internal fun safeUriQueryParameter(uri: Uri?, key: String): String? {
            if (uri == null || !uri.isHierarchical) return null
            return try {
                uri.getQueryParameter(key)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            } catch (_: Throwable) {
                null
            }
        }

        internal fun sanitizeHeaderValue(raw: String?, fallback: String = ""): String {
            val cleaned = raw
                ?.trim()
                ?.filter { it == '\t' || it in '\u0020'..'\u007e' }
                .orEmpty()
            return if (cleaned.isNotEmpty() && !cleaned.equals("null", ignoreCase = true)) {
                cleaned
            } else {
                fallback
            }
        }

        /**
         * Builds the Plex Universal Transcoder stop URL (`/music/:/transcode/universal/stop?session=...`)
         * for a `/music/:/transcode/` stream URL so Plex immediately frees the transcoder slot when
         * playback ends, switches tracks, or cancels a prefetch.
         */
        fun buildPlexTranscodeStopUrl(transcodeUrl: String?): Pair<String, String>? {
            val raw = transcodeUrl?.trim().orEmpty()
            if (raw.isBlank() || !raw.contains("/music/:/transcode/", ignoreCase = true)) return null
            val origin = extractServerOrigin(raw)
            if (origin.isBlank()) return null
            val session = Regex("[?&]session=([^&]+)").find(raw)?.groupValues?.getOrNull(1)
                ?: Regex("[?&]X-Plex-Session-Identifier=([^&]+)").find(raw)?.groupValues?.getOrNull(1)
                ?: return null
            val cleanSession = sanitizeHeaderValue(session)
            if (cleanSession.isBlank()) return null
            val token = sanitizeHeaderValue(Regex("[?&]X-Plex-Token=([^&]+)").find(raw)?.groupValues?.getOrNull(1))
            val clientId = sanitizeHeaderValue(Regex("[?&]X-Plex-Client-Identifier=([^&]+)").find(raw)?.groupValues?.getOrNull(1))
            val tokenParam = if (token.isNotBlank()) "&X-Plex-Token=$token" else ""
            val clientParam = if (clientId.isNotBlank()) "&X-Plex-Client-Identifier=$clientId" else ""
            return cleanSession to "$origin/music/:/transcode/universal/stop?session=$cleanSession$clientParam$tokenParam"
        }

        /**
         * Infers the [AudioQualityTier] from a Plex stream URL (`start.ogg` transcode bitrate vs. Direct Play Original).
         */
        fun inferTierFromStreamUrl(url: String): AudioQualityTier {
            val trimmed = url.trim()
            if (trimmed.isBlank()) return AudioQualityTier.ORIGINAL
            val lower = trimmed.lowercase()
            val isTranscode = lower.contains("/music/:/transcode/") && !lower.contains("directplay=1")
            if (!isTranscode) return AudioQualityTier.ORIGINAL
            val bitrateMatch = Regex("(?:maxaudiobitrate|musicbitrate)=(\\d{2,4})", RegexOption.IGNORE_CASE).find(trimmed)
            val kbps = bitrateMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 192
            return AudioQualityTier.fromBitrateKbps(kbps)
        }
    }

    val cacheDir: File
        get() = storageManager.getSmartCacheDir()

    private data class ProxyStreamSpec(
        val ratingKey: String,
        val primaryUrl: String,
        val candidateUrls: List<String>,
        val bypassLocalCache: Boolean,
        val noCache: Boolean,
        val expectedDurationMs: Long
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val activePrefetchJobs = ConcurrentHashMap<String, Job>()
    private val activePrefetchCalls = ConcurrentHashMap<String, Call>()
    private val activePrefetchTranscodeUrls = ConcurrentHashMap<String, String>()
    private val activeLiveProxyCalls = ConcurrentHashMap<Long, Pair<String, Call>>()
    private val activeLiveProxyTranscodeUrls = ConcurrentHashMap<Long, Pair<String, String>>()
    private val liveProxyConnectionSeq = AtomicLong(0L)
    private val proxySpecSeq = AtomicLong(0L)
    private val proxySpecsById = ConcurrentHashMap<String, ProxyStreamSpec>()
    private val proxySpecOrder = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val stoppedSessionIds = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val stoppedSessionOrder = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val activeLiveCachingKeys = ConcurrentHashMap.newKeySet<String>()
    private val activePrefetchKeys = ConcurrentHashMap.newKeySet<String>()
    private val completedCachedKeys = ConcurrentHashMap.newKeySet<String>()
    private val completedKeysInitialized = AtomicBoolean(false)
    @Volatile
    private var lastScannedCacheDirModifiedMs: Long = -1L
    private val prefetchSessionCounter = AtomicLong(0L)
    private val candidateSessionCounter = AtomicLong(0L)

    private val httpClient: OkHttpClient = customHttpClient ?: com.example.data.remote.ZuneHttpClientProvider.plexClientBuilder()
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 32
        })
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    // Dedicated bounded client with its OWN Dispatcher for background queue prefetches so
    // background prefetches can NEVER exhaust OkHttp's per-host request limit for live playback.
    private val prefetchHttpClient: OkHttpClient = httpClient.newBuilder()
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 8
            maxRequestsPerHost = 4
        })
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    // Ultra-lightweight client for fire-and-forget Plex transcoder stop notifications
    private val sessionControlHttpClient: OkHttpClient = httpClient.newBuilder()
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 8
        })
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private var serverSocket: ServerSocket? = null
    private var proxyJob: Job? = null
    private val isProxyRunning = AtomicBoolean(false)
    val proxyPort: Int
        get() = serverSocket?.localPort ?: -1

    var onCandidateRouteRecovered: ((healedUrl: String) -> Unit)? = null
    var onTransferBandwidthSample: ((bytesTransferred: Long, durationMs: Long) -> Unit)? = null
    var onSlowStreamDetected: ((ttfbMs: Long) -> Unit)? = null
    var onResolveFreshStreamUrl: ((ratingKey: String) -> String?)? = null
    var shouldYieldBackgroundPrefetch: (() -> Boolean)? = null
    var onCacheStateChanged: (() -> Unit)? = null

    private val _cacheVersion = MutableStateFlow(0L)
    val cacheVersion: StateFlow<Long> = _cacheVersion.asStateFlow()

    private val tierCacheByKey = ConcurrentHashMap<String, AudioQualityTier>()
    private val inFlightPrefetchKeys = ConcurrentHashMap.newKeySet<String>()

    private fun notifyCacheStateChanged() {
        _cacheVersion.value = _cacheVersion.value + 1L
        onCacheStateChanged?.invoke()
    }

    private val proxyRestartLock = Any()

    init {
        startProxyServer()
    }

    /**
     * Verifies the loopback HTTP streaming proxy socket is still bound and its accept loop is alive,
     * transparently restarting it if Android Doze / long background suspension closed the socket.
     */
    fun ensureProxyServerRunning(): Boolean {
        val sock = serverSocket
        if (sock != null && !sock.isClosed && sock.localPort > 0 && isProxyRunning.get() && proxyJob?.isActive == true) {
            return true
        }
        synchronized(proxyRestartLock) {
            val recheck = serverSocket
            if (recheck != null && !recheck.isClosed && recheck.localPort > 0 && isProxyRunning.get() && proxyJob?.isActive == true) {
                return true
            }
            try { proxyJob?.cancel() } catch (_: Exception) {}
            try { recheck?.close() } catch (_: Exception) {}
            serverSocket = null
            isProxyRunning.set(false)
            startProxyServer()
            return isProxyRunning.get() && (serverSocket?.localPort ?: -1) > 0
        }
    }

    /**
     * Initializes the localhost streaming proxy server on an ephemeral loopback port.
     */
    private fun startProxyServer() {
        try {
            val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            isProxyRunning.set(true)
            Log.i(TAG, "PlexAudioCacheManager loopback proxy listening on 127.0.0.1:${socket.localPort}")

            proxyJob = scope.launch {
                try {
                    while (isActive && !socket.isClosed) {
                        try {
                            val clientSocket = socket.accept()
                            launch {
                                handleClientConnection(clientSocket)
                            }
                        } catch (e: Exception) {
                            if (!socket.isClosed) {
                                Log.w(TAG, "Error accepting proxy connection", e)
                            } else {
                                break
                            }
                        }
                    }
                } finally {
                    if (serverSocket === socket) {
                        isProxyRunning.set(false)
                    }
                }
            }
        } catch (e: Exception) {
            isProxyRunning.set(false)
            Log.e(TAG, "Failed to initialize loopback streaming proxy", e)
        }
    }

    /**
     * Returns a safe file representation for a given track ratingKey in smart cache.
     */
    fun getCacheFile(ratingKey: String): File {
        return storageManager.getSmartCacheFile(ratingKey)
    }

    /**
     * Returns the dedicated low-bitrate survival cache file (`surv_<key>.ogg`) so compact
     * weak-network survival copies remain isolated from full/high-quality smart cache entries
     * and can be upgraded seamlessly when connectivity improves.
     */
    fun getSurvivalCacheFile(ratingKey: String): File {
        val safeKey = ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(cacheDir, "surv_${safeKey}.ogg")
    }

    private fun getPrimaryTierMetaFile(ratingKey: String): File {
        val safeKey = ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(cacheDir, "tier_${safeKey}.meta")
    }

    private fun getSurvivalTierMetaFile(ratingKey: String): File {
        val safeKey = ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(cacheDir, "surv_${safeKey}.meta")
    }

    private fun writeTierMeta(metaFile: File, tier: AudioQualityTier) {
        try {
            metaFile.writeText(tier.name)
        } catch (_: Exception) {}
    }

    private fun readTierMeta(metaFile: File, defaultTier: AudioQualityTier): AudioQualityTier {
        if (!metaFile.exists()) return defaultTier
        return try {
            val raw = metaFile.readText().trim()
            AudioQualityTier.entries.firstOrNull { it.name == raw } ?: defaultTier
        } catch (_: Exception) {
            defaultTier
        }
    }

    /**
     * Returns a partial head-buffer prefix file (`prefix_<key>.part`) for an upcoming track
     * that is partially pre-buffered for 0ms transitions and smooth skips without downloading
     * the entire file into permanent offline storage.
     */
    fun getPartialPrefixFile(ratingKey: String): File {
        val safeKey = ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(cacheDir, "prefix_${safeKey}.part")
    }

    private fun getPartialPrefixMetaFile(ratingKey: String): File {
        val safeKey = ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(cacheDir, "prefix_${safeKey}.url")
    }

    internal fun writePrefixSourceFingerprint(ratingKey: String, sourceUrl: String) {
        if (ratingKey.isBlank() || sourceUrl.isBlank()) return
        try {
            val fp = normalizePrefixSourceFingerprint(sourceUrl)
            if (fp.isNotBlank()) {
                getPartialPrefixMetaFile(ratingKey).writeText(fp)
            }
        } catch (_: Exception) {}
    }

    internal fun doesPrefixMatchSourceUrl(ratingKey: String, candidateUrl: String): Boolean {
        if (ratingKey.isBlank() || candidateUrl.isBlank()) return false
        if (candidateUrl.contains("/music/:/transcode/", ignoreCase = true)) return false
        val metaFile = getPartialPrefixMetaFile(ratingKey)
        if (!metaFile.exists()) return false
        return try {
            val savedFp = metaFile.readText().trim()
            val currentFp = normalizePrefixSourceFingerprint(candidateUrl)
            savedFp.isNotBlank() && savedFp == currentFp
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns true if [ratingKey] is either fully available offline/cached OR has at least
     * [minBytes] of its initial audio segments partially pre-buffered in smart cache.
     */
    fun hasPartialOrFullBuffer(ratingKey: String, minBytes: Long = MIN_VALID_AUDIO_BYTES): Boolean {
        if (ratingKey.isBlank()) return false
        if (isCached(ratingKey)) return true
        val prefix = getPartialPrefixFile(ratingKey)
        return prefix.exists() && prefix.length() >= minBytes && isValidAudioPrefixFile(prefix)
    }

    /**
     * Returns the partially buffered prefix file for [ratingKey] if valid and non-empty.
     */
    fun getValidPartialPrefixFile(ratingKey: String): File? {
        if (ratingKey.isBlank()) return null
        val prefix = getPartialPrefixFile(ratingKey)
        if (!prefix.exists() || prefix.length() < MIN_VALID_AUDIO_BYTES) return null
        return if (isValidAudioPrefixFile(prefix)) prefix else null
    }

    private fun isValidAudioPrefixFile(file: File?): Boolean {
        if (file == null || !file.exists() || file.length() < MIN_VALID_AUDIO_BYTES) return false
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(32)
                val read = fis.read(header)
                val valid = isValidAudioBytes(header, read)
                if (!valid) {
                    try { file.delete() } catch (_: Exception) {}
                }
                valid
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Verifies that a local cached audio file is non-empty, not a truncated partial transcode,
     * and does not contain a cached XML/HTML/JSON error payload.
     */
    fun isValidCachedAudioFile(file: File?, expectedDurationMs: Long = 0L): Boolean {
        if (file == null || !file.exists() || file.length() < MIN_VALID_AUDIO_BYTES) return false
        val isSmartCacheFile = file.name.startsWith("trk_")
        val isSurvivalCacheFile = file.name.startsWith("surv_")
        if ((isSmartCacheFile || isSurvivalCacheFile) && expectedDurationMs >= 25_000L) {
            val durSec = (expectedDurationMs / 1000L).coerceAtLeast(1L)
            val minExpectedBytes = if (isSurvivalCacheFile) {
                (durSec * 3_000L)
                    .coerceAtLeast(64L * 1024L)
                    .coerceAtMost(384L * 1024L)
            } else {
                (durSec * 3_500L)
                    .coerceAtLeast(MIN_SMART_CACHE_LONG_TRACK_BYTES)
                    .coerceAtMost(512L * 1024L)
            }
            if (file.length() < minExpectedBytes) {
                Log.w(
                    TAG,
                    "Evicting truncated cache file ${file.name} (${file.length()} bytes for ${expectedDurationMs}ms track)"
                )
                try {
                    file.delete()
                } catch (_: Exception) {}
                completedKeysInitialized.set(false)
                return false
            }
        }
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(32)
                val read = fis.read(header)
                val valid = isValidAudioBytes(header, read)
                if (!valid && (isSmartCacheFile || isSurvivalCacheFile)) {
                    Log.w(TAG, "Evicting invalid/non-audio smart cache file: ${file.name}")
                    file.delete()
                    completedKeysInitialized.set(false)
                }
                valid
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Evicts smart-cache files for [ratingKey] if playback fails so the track can re-stream cleanly.
     */
    fun evictSmartCacheFile(ratingKey: String, evictSurvivalToo: Boolean = true) {
        if (ratingKey.isBlank()) return
        try {
            val cacheFile = getCacheFile(ratingKey)
            if (cacheFile.exists()) {
                cacheFile.delete()
            }
            val primaryMeta = getPrimaryTierMetaFile(ratingKey)
            if (primaryMeta.exists()) {
                primaryMeta.delete()
            }
            if (evictSurvivalToo) {
                val survFile = getSurvivalCacheFile(ratingKey)
                if (survFile.exists()) survFile.delete()
                val survMeta = getSurvivalTierMetaFile(ratingKey)
                if (survMeta.exists()) survMeta.delete()
            }
            val prefixFile = getPartialPrefixFile(ratingKey)
            if (prefixFile.exists()) {
                prefixFile.delete()
            }
            val metaFile = getPartialPrefixMetaFile(ratingKey)
            if (metaFile.exists()) {
                metaFile.delete()
            }
            tierCacheByKey.remove(ratingKey)
            if (evictSurvivalToo || !getSurvivalCacheFile(ratingKey).exists()) {
                completedCachedKeys.remove(ratingKey)
            }
            completedKeysInitialized.set(false)
            notifyCacheStateChanged()
        } catch (_: Exception) {}
    }

    /**
     * Notifies Plex Media Server (`/music/:/transcode/universal/stop?session=...`) asynchronously
     * so completed, skipped, failed, or cancelled transcode sessions release their server transcoder
     * slot immediately instead of accumulating until Plex hits its concurrent session limit.
     */
    fun stopPlexTranscodeSessionAsync(transcodeUrl: String?) {
        val parsed = buildPlexTranscodeStopUrl(transcodeUrl) ?: return
        val (sessionId, stopUrl) = parsed
        if (!stoppedSessionIds.add(sessionId)) return
        stoppedSessionOrder.add(sessionId)
        while (stoppedSessionOrder.size > 256) {
            val oldest = stoppedSessionOrder.poll() ?: break
            stoppedSessionIds.remove(oldest)
        }
        scope.launch {
            try {
                val clientId = sanitizeHeaderValue(
                    com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context),
                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID
                )
                val safeSessionId = sanitizeHeaderValue(
                    sessionId,
                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID
                )
                val deviceName = sanitizeHeaderValue(
                    com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context),
                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_DEVICE_NAME
                )
                val req = Request.Builder()
                    .url(stopUrl)
                    .header("User-Agent", "Zune-Plexamp/1.0 (Android)")
                    .header("X-Plex-Client-Identifier", clientId)
                    .header("X-Plex-Device-Name", deviceName)
                    .header("X-Plex-Product", com.example.data.local.PlexServerStorage.PLEX_PRODUCT_NAME)
                    .header("X-Plex-Version", com.example.data.local.PlexServerStorage.PLEX_APP_VERSION)
                    .header("X-Plex-Platform", "Android")
                    .header("X-Plex-Session-Identifier", safeSessionId)
                    .build()
                sessionControlHttpClient.newCall(req).execute().use { /* best-effort release */ }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Immediately cancels any lingering live proxy upstream calls for tracks other than [keepRatingKey]
     * (and stops their Plex transcode sessions) so outgoing track transitions never hold OkHttp or
     * Plex transcoder slots open into the next track.
     */
    fun cancelLiveStreamsForOtherTracks(keepRatingKey: String = "") {
        val cleanKeep = keepRatingKey.trim()
        for ((connId, entry) in activeLiveProxyCalls.entries.toList()) {
            val (trkKey, call) = entry
            if (cleanKeep.isNotEmpty() && trkKey == cleanKeep) continue
            activeLiveProxyCalls.remove(connId, entry)
            try { call.cancel() } catch (_: Exception) {}
        }
        for ((connId, entry) in activeLiveProxyTranscodeUrls.entries.toList()) {
            val (trkKey, url) = entry
            if (cleanKeep.isNotEmpty() && trkKey == cleanKeep) continue
            activeLiveProxyTranscodeUrls.remove(connId, entry)
            stopPlexTranscodeSessionAsync(url)
        }
    }

    /**
     * Immediately cancels any active live proxy upstream calls for [ratingKey] (used when the
     * buffering stall watchdog recovers a hung stream).
     */
    fun cancelLiveStreamsForTrack(ratingKey: String) {
        val cleanKey = ratingKey.trim()
        if (cleanKey.isBlank()) return
        for ((connId, entry) in activeLiveProxyCalls.entries.toList()) {
            if (entry.first == cleanKey) {
                activeLiveProxyCalls.remove(connId, entry)
                try { entry.second.cancel() } catch (_: Exception) {}
            }
        }
        for ((connId, entry) in activeLiveProxyTranscodeUrls.entries.toList()) {
            if (entry.first == cleanKey) {
                activeLiveProxyTranscodeUrls.remove(connId, entry)
                stopPlexTranscodeSessionAsync(entry.second)
            }
        }
    }

    /**
     * Cancels any active background prefetch for [ratingKey] without disturbing live stream cache locks.
     */
    fun cancelPrefetch(ratingKey: String) {
        if (ratingKey.isBlank()) return
        activePrefetchJobs.remove(ratingKey)?.cancel()
        activePrefetchCalls.remove(ratingKey)?.cancel()
        activePrefetchTranscodeUrls.remove(ratingKey)?.let { stopPlexTranscodeSessionAsync(it) }
        val tagTarget = "prefetch_$ratingKey"
        for (client in listOf(prefetchHttpClient, httpClient)) {
            try {
                for (call in client.dispatcher.queuedCalls()) {
                    if (call.request().tag() == tagTarget) call.cancel()
                }
                for (call in client.dispatcher.runningCalls()) {
                    if (call.request().tag() == tagTarget) call.cancel()
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Cancels all active background prefetches except [preserveRatingKey] so an in-flight prefetch
     * of the incoming track can finish instead of being aborted and re-requested from byte 0.
     */
    fun cancelAllPrefetchesExcept(preserveRatingKey: String = "") {
        val cleanPreserve = preserveRatingKey.trim()
        val keys = activePrefetchJobs.keys.toList()
        for (key in keys) {
            if (cleanPreserve.isNotEmpty() && key == cleanPreserve) continue
            activePrefetchJobs.remove(key)?.cancel()
            activePrefetchCalls.remove(key)?.cancel()
            activePrefetchTranscodeUrls.remove(key)?.let { stopPlexTranscodeSessionAsync(it) }
        }
        val preserveTag = if (cleanPreserve.isNotEmpty()) "prefetch_$cleanPreserve" else ""
        for (client in listOf(prefetchHttpClient, httpClient)) {
            try {
                for (call in client.dispatcher.queuedCalls()) {
                    val tag = call.request().tag() as? String
                    if (tag != null && tag.startsWith("prefetch_") && tag != preserveTag) call.cancel()
                }
                for (call in client.dispatcher.runningCalls()) {
                    val tag = call.request().tag() as? String
                    if (tag != null && tag.startsWith("prefetch_") && tag != preserveTag) call.cancel()
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Cancels all active background prefetches so foreground track loading has exclusive network & transcoder access.
     */
    fun cancelAllPrefetches() {
        cancelAllPrefetchesExcept("")
    }

    /**
     * Checks if a track is available locally on disk (permanent offline download, high/original smart cache,
     * or survival smart cache).
     */
    fun isCached(ratingKey: String, expectedDurationMs: Long = 0L): Boolean {
        if (ratingKey.isBlank()) return false
        return getBestCachedFileWithTier(ratingKey, expectedDurationMs) != null
    }

    /**
     * Returns the best available local playable file together with its verified [AudioQualityTier]:
     * 1. Permanent Offline Download -> [AudioQualityTier.ORIGINAL]
     * 2. Primary Smart Cache (`trk_<key>`) -> recorded tier (defaults to [AudioQualityTier.ORIGINAL] for legacy entries)
     * 3. Survival Smart Cache (`surv_<key>.ogg`) -> recorded survival tier ([AudioQualityTier.SURVIVAL_64] / [AudioQualityTier.LOW_96])
     */
    fun getBestCachedFileWithTier(
        ratingKey: String,
        expectedDurationMs: Long = 0L
    ): Pair<File, AudioQualityTier>? {
        if (ratingKey.isBlank()) return null

        // 1. Check permanent offline download first
        val offlineFile = storageManager.getOfflineDownloadFile(ratingKey)
        if (offlineFile.exists() && isValidCachedAudioFile(offlineFile, expectedDurationMs)) {
            offlineFile.setLastModified(System.currentTimeMillis())
            return offlineFile to AudioQualityTier.ORIGINAL
        }

        // 2. Check primary smart cache slot (`trk_<key>`)
        val primaryFile = getCacheFile(ratingKey)
        if (primaryFile.exists() && isValidCachedAudioFile(primaryFile, expectedDurationMs)) {
            primaryFile.setLastModified(System.currentTimeMillis())
            val tier = readTierMeta(getPrimaryTierMetaFile(ratingKey), AudioQualityTier.ORIGINAL)
            tierCacheByKey[ratingKey] = tier
            return primaryFile to tier
        }

        // 3. Fallback to compact low-bitrate survival cache (`surv_<key>.ogg`)
        val survivalFile = getSurvivalCacheFile(ratingKey)
        if (survivalFile.exists() && isValidCachedAudioFile(survivalFile, expectedDurationMs)) {
            survivalFile.setLastModified(System.currentTimeMillis())
            val tier = readTierMeta(getSurvivalTierMetaFile(ratingKey), AudioQualityTier.SURVIVAL_64)
            tierCacheByKey[ratingKey] = tier
            return survivalFile to tier
        }

        tierCacheByKey.remove(ratingKey)
        return null
    }

    /**
     * Returns the highest completely cached [AudioQualityTier] for [ratingKey], or null if not fully cached.
     */
    fun getCachedTierForTrack(ratingKey: String, expectedDurationMs: Long = 0L): AudioQualityTier? {
        if (ratingKey.isBlank()) return null
        return getBestCachedFileWithTier(ratingKey, expectedDurationMs)?.second
    }

    /**
     * Atomically commits a validated temporary file into the proper quality slot without ever
     * downgrading a higher cached tier. Only removes the survival fallback AFTER a higher tier succeeds.
     */
    fun commitCachedTierFile(
        ratingKey: String,
        tempFile: File,
        tier: AudioQualityTier,
        expectedDurationMs: Long = 0L
    ): Boolean {
        if (ratingKey.isBlank() || !tempFile.exists() || !isValidCachedAudioFile(tempFile, expectedDurationMs)) {
            try { tempFile.delete() } catch (_: Exception) {}
            return false
        }
        val existingBest = getBestCachedFileWithTier(ratingKey, expectedDurationMs)?.second
        if (existingBest != null && existingBest.rank > tier.rank) {
            // Never overwrite a superior cached tier with an inferior one
            try { tempFile.delete() } catch (_: Exception) {}
            return false
        }

        val committed = if (tier.isSurvival) {
            val target = getSurvivalCacheFile(ratingKey)
            try { target.delete() } catch (_: Exception) {}
            val moved = tempFile.renameTo(target)
            if (moved) {
                writeTierMeta(getSurvivalTierMetaFile(ratingKey), tier)
                tierCacheByKey[ratingKey] = tier
            } else {
                try { tempFile.delete() } catch (_: Exception) {}
            }
            moved
        } else {
            val target = getCacheFile(ratingKey)
            try { target.delete() } catch (_: Exception) {}
            val moved = tempFile.renameTo(target)
            if (moved) {
                writeTierMeta(getPrimaryTierMetaFile(ratingKey), tier)
                tierCacheByKey[ratingKey] = tier
                // Higher tier validated & promoted -> safely clean up inferior survival copy & prefix
                try { getSurvivalCacheFile(ratingKey).delete() } catch (_: Exception) {}
                try { getSurvivalTierMetaFile(ratingKey).delete() } catch (_: Exception) {}
                try { getPartialPrefixFile(ratingKey).delete() } catch (_: Exception) {}
                try { getPartialPrefixMetaFile(ratingKey).delete() } catch (_: Exception) {}
            } else {
                try { tempFile.delete() } catch (_: Exception) {}
            }
            moved
        }

        if (committed) {
            completedCachedKeys.add(ratingKey)
            lastScannedCacheDirModifiedMs = cacheDir.lastModified()
            trimCacheIfNeeded()
            notifyCacheStateChanged()
        }
        return committed
    }

    /**
     * Resolves the visual buffer status dot for a track in the Play Queue UI.
     */
    fun getBufferVisualState(
        ratingKey: String,
        isOfflineDownloaded: Boolean = false,
        expectedDurationMs: Long = 0L
    ): TrackBufferVisualState {
        if (ratingKey.isBlank()) return TrackBufferVisualState.NONE
        if (isOfflineDownloaded || storageManager.getOfflineDownloadFile(ratingKey).exists()) {
            return TrackBufferVisualState.ORIGINAL_OR_OFFLINE
        }
        if (inFlightPrefetchKeys.contains(ratingKey)) {
            return TrackBufferVisualState.BUFFERING
        }
        val bestTier = getCachedTierForTrack(ratingKey, expectedDurationMs)
        if (bestTier != null) {
            return when {
                bestTier.isOriginal -> TrackBufferVisualState.ORIGINAL_OR_OFFLINE
                bestTier.isSurvival -> TrackBufferVisualState.SURVIVAL_READY
                else -> TrackBufferVisualState.HIGH_READY
            }
        }
        val prefix = getValidPartialPrefixFile(ratingKey)
        if (prefix != null && prefix.length() >= 256L * 1024L) {
            return TrackBufferVisualState.ORIGINAL_OR_OFFLINE
        }
        return TrackBufferVisualState.NONE
    }

    /**
     * Returns `true` ONLY when [ratingKey] has a complete, offline-playable audio file on disk
     * (permanent offline download, complete primary smart-cache file, or complete survival file).
     * Partial `prefix_*.part` head buffers intentionally return `false` because they cannot play offline.
     */
    fun isTrackPlayableOffline(
        ratingKey: String,
        isOfflineDownloaded: Boolean = false,
        expectedDurationMs: Long = 0L
    ): Boolean {
        if (ratingKey.isBlank()) return false
        if (isOfflineDownloaded) {
            val dl = storageManager.getOfflineDownloadFile(ratingKey)
            if (dl.exists() && dl.length() >= 16L * 1024L) return true
        }
        return getBestCachedFileWithTier(ratingKey, expectedDurationMs) != null
    }

    /**
     * Scans the active smart cache directory for all complete, offline-playable cached track keys
     * (`trk_<key>.audio` and `surv_<key>.ogg`), excluding partial `.part` / `.tmp` buffers.
     */
    fun listFullyCachedTrackKeys(): Set<String> {
        val dir = cacheDir
        if (!dir.exists() || !dir.isDirectory) return emptySet()
        val currentDirMod = dir.lastModified()
        if (completedKeysInitialized.get() && currentDirMod == lastScannedCacheDirModifiedMs) {
            return completedCachedKeys.toSet()
        }
        val files = dir.listFiles() ?: return emptySet()
        val keys = LinkedHashSet<String>()
        for (file in files) {
            if (!file.isFile || file.length() < 16L * 1024L) continue
            val name = file.name
            when {
                name.startsWith("trk_") && name.endsWith(".audio") -> {
                    val key = name.removePrefix("trk_").removeSuffix(".audio")
                    if (key.isNotBlank()) keys.add(key)
                }
                name.startsWith("surv_") && name.endsWith(".ogg") -> {
                    val key = name.removePrefix("surv_").removeSuffix(".ogg")
                    if (key.isNotBlank()) keys.add(key)
                }
            }
        }
        completedCachedKeys.clear()
        completedCachedKeys.addAll(keys)
        lastScannedCacheDirModifiedMs = dir.lastModified()
        completedKeysInitialized.set(true)
        return keys
    }

    /**
     * Returns the local playable File if available (checking permanent offline downloads first,
     * then primary smart cache, then survival smart cache), updating its lastModified timestamp for LRU tracking.
     */
    fun getCachedFile(ratingKey: String, expectedDurationMs: Long = 0L): File? {
        return getBestCachedFileWithTier(ratingKey, expectedDurationMs)?.first
    }

    /**
     * Constructs a compact localhost streaming proxy URL for ExoPlayer backed by an in-memory
     * request specification registry so multi-candidate failover lists never bloat the HTTP GET
     * request line beyond standard URI limits.
     *
     * Set [bypassLocalCache] = true during seamless ABR mid-song quality upgrades so the proxy
     * fetches the upgraded remote tier instead of returning an existing lower-tier local cache file.
     */
    fun getProxyStreamUrl(
        ratingKey: String,
        directUrl: String,
        candidateUrls: List<String> = emptyList(),
        bypassLocalCache: Boolean = false,
        noCache: Boolean = false,
        expectedDurationMs: Long = 0L
    ): String {
        ensureProxyServerRunning()
        val port = proxyPort
        if (port <= 0 || !isProxyRunning.get()) {
            return directUrl
        }
        val rid = proxySpecSeq.incrementAndGet().toString()
        proxySpecsById[rid] = ProxyStreamSpec(
            ratingKey = ratingKey,
            primaryUrl = directUrl,
            candidateUrls = candidateUrls.toList(),
            bypassLocalCache = bypassLocalCache,
            noCache = noCache,
            expectedDurationMs = expectedDurationMs
        )
        proxySpecOrder.add(rid)
        while (proxySpecOrder.size > 96) {
            val oldest = proxySpecOrder.poll() ?: break
            proxySpecsById.remove(oldest)
        }
        val safeKey = Uri.encode(ratingKey)
        return "http://127.0.0.1:$port/stream?rid=$rid&key=$safeKey"
    }

    /**
     * Handles an incoming HTTP request from ExoPlayer.
     */
    private suspend fun handleClientConnection(clientSocket: Socket) {
        try {
            clientSocket.soTimeout = 15000
            val input = BufferedReader(InputStreamReader(clientSocket.getInputStream()))
            val firstLine = input.readLine() ?: return
            val parts = firstLine.split(" ")
            if (parts.size < 2 || parts[0] != "GET") {
                clientSocket.close()
                return
            }

            var rangeHeader: String? = null
            while (true) {
                val headerLine = input.readLine() ?: break
                if (headerLine.isBlank()) break
                if (headerLine.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = headerLine.substringAfter(":").trim()
                }
            }
            // Clear the HTTP-header read timeout so long-lived streaming sockets never drop
            // when ExoPlayer temporarily pauses reading because its buffer is full.
            clientSocket.soTimeout = 0

            val requestUri = Uri.parse("http://127.0.0.1" + parts[1])
            val rid = requestUri.getQueryParameter("rid").orEmpty()
            val registeredSpec = if (rid.isNotBlank()) proxySpecsById[rid] else null
            val ratingKey = registeredSpec?.ratingKey ?: requestUri.getQueryParameter("key").orEmpty()
            val targetUrl = registeredSpec?.primaryUrl ?: requestUri.getQueryParameter("url").orEmpty()
            val bypassLocalCache = registeredSpec?.bypassLocalCache ?: (requestUri.getQueryParameter("bypassCache") == "1")
            val noCache = registeredSpec?.noCache ?: (requestUri.getQueryParameter("noCache") == "1")
            val expectedDurationMs = registeredSpec?.expectedDurationMs ?: 0L
            val candidateUrls = registeredSpec?.candidateUrls ?: run {
                val candidatesParam = requestUri.getQueryParameter("candidates").orEmpty()
                if (candidatesParam.isNotBlank()) {
                    candidatesParam.split(Regex("[\r\n]+|,(?=https?://)"))
                        .map { it.trim() }
                        .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
                } else {
                    emptyList()
                }
            }

            // 1. If file is cached on disk (and caller is not requesting a higher-tier upgrade or offset stream), serve immediately
            if (!bypassLocalCache && !noCache) {
                val cachedFile = getCachedFile(ratingKey, expectedDurationMs)
                if (cachedFile != null) {
                    serveLocalFile(clientSocket, cachedFile, rangeHeader)
                    return
                }
            }

            // 2. Otherwise stream through OkHttp to client while measuring throughput (and optionally caching to disk)
            proxyRemoteStream(
                clientSocket = clientSocket,
                ratingKey = ratingKey,
                primaryUrl = targetUrl,
                candidateUrls = candidateUrls,
                rangeHeader = rangeHeader,
                noCache = noCache,
                expectedDurationMs = expectedDurationMs
            )
        } catch (e: SocketException) {
            // Normal: client player closed socket or sought to a new offset
        } catch (e: Exception) {
            Log.w(TAG, "Proxy client connection terminated", e)
        } finally {
            try {
                clientSocket.close()
            } catch (_: Exception) {}
        }
    }

    private fun detectLocalFileMimeType(file: File): String {
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(12)
                val read = fis.read(header)
                if (read >= 4) {
                    val sig = String(header, 0, 4, Charsets.ISO_8859_1)
                    val sig4to8 = if (read >= 8) String(header, 4, 4, Charsets.ISO_8859_1) else ""
                    when {
                        sig == "OggS" -> "audio/ogg"
                        sig == "fLaC" -> "audio/flac"
                        sig == "RIFF" -> "audio/wav"
                        sig4to8 == "ftyp" -> "audio/mp4"
                        (header[0].toInt() and 0xFF) == 0xFF && ((header[1].toInt() and 0xF6) == 0xF0) -> "audio/aac"
                        else -> "audio/mpeg"
                    }
                } else {
                    "audio/mpeg"
                }
            }
        } catch (_: Exception) {
            "audio/mpeg"
        }
    }

    private fun inferMimeTypeFromUrl(url: String, responseHeader: String?): String {
        if (!responseHeader.isNullOrBlank() &&
            responseHeader != "application/octet-stream" &&
            !responseHeader.startsWith("text/", ignoreCase = true)
        ) {
            return responseHeader
        }
        val lower = url.lowercase().substringBefore('?')
        val fullLower = url.lowercase()
        return when {
            fullLower.contains("start.ogg") || fullLower.contains("container=ogg") ||
                fullLower.contains("audiocodec=opus") || fullLower.contains("audiocodec=vorbis") ||
                lower.endsWith(".ogg") || lower.endsWith(".opus") -> "audio/ogg"
            fullLower.contains("audiocodec=flac") || lower.endsWith(".flac") -> "audio/flac"
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".m4a") || lower.endsWith(".mp4") || lower.endsWith(".aac") -> "audio/mp4"
            else -> "audio/mpeg"
        }
    }

    /**
     * Serves a completed audio file from local disk cache, honoring HTTP Range requests for seeking.
     */
    private fun serveLocalFile(clientSocket: Socket, file: File, rangeHeader: String?) {
        val fileLength = file.length()
        var startOffset = 0L
        var endOffset = fileLength - 1L

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
            val rangeSpec = rangeHeader.removePrefix("bytes=").trim()
            val rangeParts = rangeSpec.split("-")
            val parsedStart = rangeParts.getOrNull(0)?.toLongOrNull()
            val parsedEnd = rangeParts.getOrNull(1)?.toLongOrNull()
            if (parsedStart != null) startOffset = parsedStart.coerceIn(0L, fileLength - 1L)
            if (parsedEnd != null) endOffset = parsedEnd.coerceIn(startOffset, fileLength - 1L)
        }

        val contentLength = endOffset - startOffset + 1L
        val isPartial = startOffset > 0L || endOffset < fileLength - 1L
        val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n"
        val mimeType = detectLocalFileMimeType(file)

        val headers = StringBuilder()
            .append(statusLine)
            .append("Content-Type: $mimeType\r\n")
            .append("Content-Length: $contentLength\r\n")
            .append("Accept-Ranges: bytes\r\n")
        if (isPartial) {
            headers.append("Content-Range: bytes $startOffset-$endOffset/$fileLength\r\n")
        }
        headers.append("Connection: close\r\n\r\n")

        val out = BufferedOutputStream(clientSocket.getOutputStream())
        out.write(headers.toString().toByteArray(Charsets.UTF_8))
        out.flush()

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(startOffset)
            val buffer = ByteArray(BUFFER_SIZE)
            var bytesRemaining = contentLength
            while (bytesRemaining > 0) {
                val toRead = bytesRemaining.coerceAtMost(buffer.size.toLong()).toInt()
                val read = raf.read(buffer, 0, toRead)
                if (read <= 0) break
                out.write(buffer, 0, read)
                bytesRemaining -= read
            }
            out.flush()
        }
    }

    private fun ensureIsolatedCandidateTranscodeUrl(rawUrl: String, ratingKey: String): String {
        val cleanRaw = rawUrl.trim()
        if (cleanRaw.isBlank() || !cleanRaw.contains("/music/:/transcode/", ignoreCase = true)) return cleanRaw
        val persistentSessionId = sanitizeHeaderValue(
            com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context),
            com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID
        )
        val safeKey = ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(20).ifBlank { "trk" }
        val isolatedSession = "${persistentSessionId}_cand_${safeKey}_${candidateSessionCounter.incrementAndGet()}"
        var updated = if (cleanRaw.contains("session=")) {
            cleanRaw.replace(Regex("session=[^&]+"), "session=$isolatedSession")
        } else {
            val sep = if (cleanRaw.contains("?")) "&" else "?"
            "$cleanRaw${sep}session=$isolatedSession"
        }
        updated = if (updated.contains("X-Plex-Session-Identifier=")) {
            updated.replace(Regex("X-Plex-Session-Identifier=[^&]+"), "X-Plex-Session-Identifier=$isolatedSession")
        } else {
            "$updated&X-Plex-Session-Identifier=$isolatedSession"
        }
        return updated
    }

    /**
     * Streams from Plex remote server using OkHttp with multi-candidate failover,
     * simultaneously piping bytes to the client socket, recording to disk cache,
     * and measuring real-time network throughput so slow networks auto-adapt to Ogg.
     */
    private fun proxyRemoteStream(
        clientSocket: Socket,
        ratingKey: String,
        primaryUrl: String,
        candidateUrls: List<String>,
        rangeHeader: String?,
        noCache: Boolean = false,
        expectedDurationMs: Long = 0L
    ) {
        val connId = liveProxyConnectionSeq.incrementAndGet()
        if (ratingKey.isNotBlank() && !noCache) {
            cancelPrefetch(ratingKey)
        }
        val isByteZero = rangeHeader.isNullOrBlank() || rangeHeader == "bytes=0-"
        val isPrimaryTranscode = primaryUrl.contains("/music/:/transcode/", ignoreCase = true)
        val allowTranscodeCandidates = isByteZero || isPrimaryTranscode
        // CRITICAL FOR DIRECT PLAY SEEKING: When ExoPlayer sends a non-zero HTTP Range request for a
        // direct file (e.g. FLAC seek), NEVER fall back to a /music/:/transcode/ URL because Plex
        // ignores Range headers on transcodes and returns byte-0 of a different codec, breaking seeking!
        val targetCandidates = selectPrioritizedProxyCandidates(
            primaryUrl = primaryUrl,
            rawCandidates = candidateUrls,
            allowTranscodeCandidates = allowTranscodeCandidates,
            maxTotal = 14
        ).toMutableList()
        if (targetCandidates.isEmpty() && ratingKey.isNotBlank()) {
            val fresh = onResolveFreshStreamUrl?.invoke(ratingKey)
            if (!fresh.isNullOrBlank()) targetCandidates.add(fresh)
        }
        if (targetCandidates.isEmpty()) {
            PlaybackDiagnosticsLog.record(
                DiagnosticCategory.ROUTE,
                "Proxy aborted: no candidate stream URLs available for track $ratingKey",
                isError = true
            )
            try {
                val errResponse = "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                clientSocket.getOutputStream().write(errResponse.toByteArray(Charsets.UTF_8))
                clientSocket.getOutputStream().flush()
            } catch (_: Exception) {}
            return
        }

        var activeResponse: Response? = null
        var activeBufferedStream: BufferedInputStream? = null
        var successfulUrl: String? = null
        var handledWithDirectResponse = false
        var prefixWasAlreadyCompleteEof = false
        val primaryOrigin = extractServerOrigin(primaryUrl)
        val unreachableOrigins = HashSet<String>()
        val probeBudgetStartMs = System.currentTimeMillis()

        val rawPartialPrefix = if (isByteZero && !noCache && ratingKey.isNotBlank() && !isPrimaryTranscode) {
            getValidPartialPrefixFile(ratingKey)
        } else {
            null
        }
        val partialPrefixForZero = if (rawPartialPrefix != null && doesPrefixMatchSourceUrl(ratingKey, primaryUrl)) {
            rawPartialPrefix
        } else {
            if (rawPartialPrefix != null && !isPrimaryTranscode) {
                // Stale or mismatched prefix (e.g. from a different format/transcode) — evict so it never corrupts playback
                try { rawPartialPrefix.delete() } catch (_: Exception) {}
                try { getPartialPrefixMetaFile(ratingKey).delete() } catch (_: Exception) {}
            }
            null
        }
        val prefixBytesToServe = partialPrefixForZero?.length() ?: 0L

        fun tryCandidate(
            rawCandidateUrl: String,
            requestRange: String?,
            requireExactRangeStart: Long? = null,
            isolateTranscodeSession: Boolean = false
        ): Boolean {
            if (clientSocket.isClosed || clientSocket.isOutputShutdown) return false
            val candidateOriginKey = extractServerOrigin(rawCandidateUrl).lowercase()
            if (candidateOriginKey.isNotBlank() && unreachableOrigins.contains(candidateOriginKey)) {
                // Fast-fail: this host already timed out / refused connection on an earlier attempt
                return false
            }
            val candidateUrl = if (isolateTranscodeSession) {
                ensureIsolatedCandidateTranscodeUrl(rawCandidateUrl, ratingKey)
            } else {
                rawCandidateUrl
            }
            val safeHost = PlaybackDiagnosticsLog.extractSafeHost(candidateUrl)
            val reqStartMs = System.currentTimeMillis()
            var call: Call? = null
            try {
                val parsedUri = try { Uri.parse(candidateUrl) } catch (_: Throwable) { null }
                val persistentClientId = sanitizeHeaderValue(
                    com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context),
                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID
                )
                val persistentSessionId = sanitizeHeaderValue(
                    com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context),
                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID
                )
                val clientIdentifier = sanitizeHeaderValue(
                    safeUriQueryParameter(parsedUri, "X-Plex-Client-Identifier"),
                    persistentClientId
                )
                val sessionIdentifier = sanitizeHeaderValue(
                    safeUriQueryParameter(parsedUri, "X-Plex-Session-Identifier")
                        ?: safeUriQueryParameter(parsedUri, "session"),
                    persistentSessionId
                )
                val safeDeviceModel = sanitizeHeaderValue(android.os.Build.MODEL, "Android")
                val safeDeviceName = sanitizeHeaderValue(
                    com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context),
                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_DEVICE_NAME
                )

                val reqBuilder = Request.Builder()
                    .url(candidateUrl)
                    .header("User-Agent", "Zune-Plexamp/1.0 (Android)")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("X-Plex-Device-Name", safeDeviceName)
                    .header("X-Plex-Session-Identifier", sessionIdentifier)
                    .header("X-Plex-Playback-Session-Id", sessionIdentifier)
                    .header("X-Plex-Platform", "Android")
                    .header("X-Plex-Product", com.example.data.local.PlexServerStorage.PLEX_PRODUCT_NAME)
                    .header("X-Plex-Version", com.example.data.local.PlexServerStorage.PLEX_APP_VERSION)
                    .header("X-Plex-Device", safeDeviceModel)
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity")

                val token = sanitizeHeaderValue(safeUriQueryParameter(parsedUri, "X-Plex-Token"))
                if (token.isNotEmpty()) {
                    reqBuilder.header("X-Plex-Token", token)
                }
                if (!requestRange.isNullOrBlank()) {
                    reqBuilder.header("Range", requestRange)
                }

                call = httpClient.newCall(reqBuilder.build())
                activeLiveProxyCalls[connId] = ratingKey to call
                if (candidateUrl.contains("/music/:/transcode/", ignoreCase = true)) {
                    activeLiveProxyTranscodeUrls[connId] = ratingKey to candidateUrl
                }
                val resp = call.execute()
                val ttfbMs = (System.currentTimeMillis() - reqStartMs).coerceAtLeast(1L)
                if (ttfbMs >= 3500L) {
                    onSlowStreamDetected?.invoke(ttfbMs)
                }
                if (resp.code == 416) {
                    val rangeHeader416 = resp.header("Content-Range")
                    resp.close()
                    if (requireExactRangeStart != null) {
                        // Prefix-continuation probe hit EOF! If prefix already holds 100% of the remote
                        // file (common for tracks <= 4-6 MB), serve the local prefix file as 200 OK!
                        val remoteTotal = parseContentRangeTotalLength(rangeHeader416)
                        if (remoteTotal > 0L && requireExactRangeStart >= remoteTotal) {
                            prefixWasAlreadyCompleteEof = true
                        }
                        return false
                    }
                    if (isByteZero) {
                        // Never emit HTTP 416 back to ExoPlayer for a byte-0 start request
                        return false
                    }
                    // Forward HTTP 416 Range Not Satisfiable back to ExoPlayer so near-EOF seeks resolve gracefully
                    handledWithDirectResponse = true
                    try {
                        val resp416 = StringBuilder()
                            .append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                        if (!rangeHeader416.isNullOrBlank()) {
                            resp416.append("Content-Range: $rangeHeader416\r\n")
                        }
                        resp416.append("Content-Length: 0\r\n")
                            .append("Connection: close\r\n\r\n")
                        val errOut = BufferedOutputStream(clientSocket.getOutputStream())
                        errOut.write(resp416.toString().toByteArray(Charsets.UTF_8))
                        errOut.flush()
                    } catch (_: Exception) {}
                    return true
                }
                if (!resp.isSuccessful) {
                    val httpCode = resp.code
                    resp.close()
                    stopPlexTranscodeSessionAsync(candidateUrl)
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.ROUTE,
                        "Host $safeHost returned HTTP $httpCode (${ttfbMs}ms)",
                        isError = httpCode == 401 || httpCode == 403 || httpCode >= 500
                    )
                    return false
                }
                if (requireExactRangeStart != null) {
                    val parsedRange = parseContentRangeStartAndTotal(resp.header("Content-Range"))
                    if (resp.code != 206 || parsedRange == null || parsedRange.first != requireExactRangeStart) {
                        Log.w(
                            TAG,
                            "Rejecting non-206 or misaligned continuation (code=${resp.code}, range=${resp.header("Content-Range")}) for prefix stitch at $requireExactRangeStart"
                        )
                        resp.close()
                        stopPlexTranscodeSessionAsync(candidateUrl)
                        return false
                    }
                }
                val contentTypeHeader = resp.header("Content-Type")?.lowercase().orEmpty()
                if (contentTypeHeader.contains("text/html") ||
                    contentTypeHeader.contains("text/xml") ||
                    contentTypeHeader.contains("application/xml") ||
                    contentTypeHeader.contains("application/json") ||
                    contentTypeHeader.contains("mpegurl")
                ) {
                    Log.w(TAG, "Rejecting non-audio response ($contentTypeHeader) from candidate: ${com.example.data.remote.LogUrlRedactor.redact(candidateUrl)}")
                    resp.close()
                    stopPlexTranscodeSessionAsync(candidateUrl)
                    return false
                }
                val rawStream = resp.body?.byteStream()
                if (rawStream == null) {
                    resp.close()
                    stopPlexTranscodeSessionAsync(candidateUrl)
                    return false
                }
                val bis = BufferedInputStream(rawStream, BUFFER_SIZE)
                if (requestRange.isNullOrBlank() || requestRange == "bytes=0-") {
                    bis.mark(64)
                    val peekBuf = ByteArray(32)
                    val peekRead = bis.read(peekBuf)
                    if (!isValidAudioBytes(peekBuf, peekRead)) {
                        Log.w(TAG, "Rejecting invalid/non-audio payload from candidate: ${com.example.data.remote.LogUrlRedactor.redact(candidateUrl)}")
                        resp.close()
                        stopPlexTranscodeSessionAsync(candidateUrl)
                        return false
                    }
                    bis.reset()
                }

                activeResponse = resp
                activeBufferedStream = bis
                successfulUrl = candidateUrl
                val candidateOrigin = extractServerOrigin(candidateUrl)
                if (candidateOrigin.isNotBlank() && primaryOrigin.isNotBlank() && !candidateOrigin.equals(primaryOrigin, ignoreCase = true)) {
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.ROUTE,
                        "Recovered stream via alternate route $safeHost (${ttfbMs}ms)"
                    )
                    onCandidateRouteRecovered?.invoke(candidateOrigin)
                }
                return true
            } catch (e: SocketTimeoutException) {
                if (candidateOriginKey.isNotBlank()) unreachableOrigins.add(candidateOriginKey)
                onSlowStreamDetected?.invoke(3500L)
                stopPlexTranscodeSessionAsync(candidateUrl)
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.ROUTE,
                    "Host $safeHost timed out; skipping remaining variants on this host",
                    isError = true
                )
                Log.w(TAG, "Candidate stream timed out on slow network: $safeHost")
                return false
            } catch (e: Exception) {
                if (isHostLevelNetworkFailure(e) && candidateOriginKey.isNotBlank()) {
                    unreachableOrigins.add(candidateOriginKey)
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.ROUTE,
                        "Host $safeHost unreachable (${e.javaClass.simpleName}: ${e.message?.take(60).orEmpty()}); skipping host",
                        isError = true
                    )
                } else {
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.ROUTE,
                        "Stream attempt failed on $safeHost (${e.javaClass.simpleName})",
                        isError = false
                    )
                }
                stopPlexTranscodeSessionAsync(candidateUrl)
                Log.w(TAG, "Candidate stream attempt failed for: $safeHost (${e.message})")
                return false
            } finally {
                if (activeResponse == null && call != null) {
                    activeLiveProxyCalls.remove(connId, ratingKey to call)
                    activeLiveProxyTranscodeUrls.remove(connId)
                }
            }
        }

        try {
            val out = BufferedOutputStream(clientSocket.getOutputStream())
            var servedPrefixFromDisk = false

            // Safe prefix-stitching: verify upstream HTTP 206 continuation at exact byte offset BEFORE
            // sending any HTTP headers or prefix bytes to ExoPlayer. If the continuation probe returns
            // HTTP 416 with total == prefixBytesToServe, the prefix already holds 100% of the song ->
            // serve directly as 200 OK and promote to smart cache!
            if (partialPrefixForZero != null && prefixBytesToServe >= MIN_VALID_AUDIO_BYTES) {
                val continuationRange = "bytes=$prefixBytesToServe-"
                for ((idx, candidateUrl) in targetCandidates.withIndex()) {
                    if (clientSocket.isClosed || (System.currentTimeMillis() - probeBudgetStartMs) > 18_000L) break
                    if (!doesPrefixMatchSourceUrl(ratingKey, candidateUrl)) continue
                    if (tryCandidate(candidateUrl, continuationRange, requireExactRangeStart = prefixBytesToServe, isolateTranscodeSession = idx > 0)) {
                        servedPrefixFromDisk = true
                        break
                    }
                    if (prefixWasAlreadyCompleteEof) break
                }
                if (prefixWasAlreadyCompleteEof) {
                    Log.i(TAG, "Prefix file already contains 100% of track ratingKey=$ratingKey (${prefixBytesToServe / 1024} KB); serving directly & promoting")
                    val promotedFile = try {
                        val copyTemp = File(cacheDir, "promote_${ratingKey}_${System.currentTimeMillis()}.part")
                        partialPrefixForZero.copyTo(copyTemp, overwrite = true)
                        if (commitCachedTierFile(ratingKey, copyTemp, AudioQualityTier.ORIGINAL, expectedDurationMs)) {
                            getCacheFile(ratingKey).takeIf { it.exists() }
                        } else {
                            copyTemp.delete()
                            null
                        }
                    } catch (_: Exception) {
                        null
                    }
                    serveLocalFile(clientSocket, promotedFile ?: partialPrefixForZero, null)
                    return
                }
                if (!servedPrefixFromDisk) {
                    Log.i(TAG, "Prefix 206 continuation unavailable for ratingKey=$ratingKey; streaming cleanly from byte 0")
                }
            }

            // Standard byte-0 / requested-range path whenever prefix stitch was not verified
            if (activeResponse == null && !handledWithDirectResponse) {
                for ((idx, candidateUrl) in targetCandidates.withIndex()) {
                    if (clientSocket.isClosed || (System.currentTimeMillis() - probeBudgetStartMs) > 22_000L) break
                    if (tryCandidate(candidateUrl, rangeHeader, isolateTranscodeSession = idx > 0)) break
                }
            }

            // If all static candidates failed (e.g. stale cached Part.key in Room), dynamically query fresh Part.key from Plex metadata
            if (activeResponse == null && !handledWithDirectResponse && !clientSocket.isClosed && ratingKey.isNotBlank()) {
                val freshDirectUrl = try {
                    onResolveFreshStreamUrl?.invoke(ratingKey)
                } catch (_: Exception) {
                    null
                }
                if (!freshDirectUrl.isNullOrBlank() && !targetCandidates.contains(freshDirectUrl)) {
                    Log.i(TAG, "Attempting dynamically resolved fresh metadata stream URL for ratingKey=$ratingKey")
                    tryCandidate(freshDirectUrl, rangeHeader, isolateTranscodeSession = true)
                }
            }

            val response = activeResponse
            val bodyBis = activeBufferedStream
            if (response == null || bodyBis == null) {
                if (!handledWithDirectResponse && !clientSocket.isClosed) {
                    val distinctTried = targetCandidates.map { PlaybackDiagnosticsLog.extractSafeHost(it) }.distinct()
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.ROUTE,
                        "All ${targetCandidates.size} stream candidates failed across ${distinctTried.size} host(s): ${distinctTried.take(3).joinToString(", ")}",
                        isError = true
                    )
                    try {
                        out.write(
                            "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                .toByteArray(Charsets.UTF_8)
                        )
                        out.flush()
                    } catch (_: Exception) {}
                }
                return
            }
            val resolvedUrl = successfulUrl ?: primaryUrl

            val statusCode = response.code
            val statusMessage = response.message.ifBlank { if (statusCode == 200) "OK" else "Partial Content" }
            val contentType = inferMimeTypeFromUrl(resolvedUrl, response.header("Content-Type"))
            val contentLength = response.header("Content-Length")
            val contentRange = response.header("Content-Range")
            val expectedBytes = contentLength?.toLongOrNull() ?: -1L
            val isTranscodeStream = resolvedUrl.contains("/music/:/transcode/", ignoreCase = true)

            if (servedPrefixFromDisk && partialPrefixForZero != null) {
                val parsedRangeTotal = parseContentRangeStartAndTotal(contentRange)?.second ?: -1L
                val fullTotalBytes = when {
                    parsedRangeTotal > prefixBytesToServe -> parsedRangeTotal
                    expectedBytes > 0L -> prefixBytesToServe + expectedBytes
                    else -> -1L
                }
                val prefixMime = detectLocalFileMimeType(partialPrefixForZero).ifBlank { contentType }
                val stitchedHeaders = StringBuilder()
                    .append("HTTP/1.1 200 OK\r\n")
                    .append("Content-Type: $prefixMime\r\n")
                if (fullTotalBytes > 0L) {
                    stitchedHeaders.append("Content-Length: $fullTotalBytes\r\n")
                }
                stitchedHeaders
                    .append("Accept-Ranges: bytes\r\n")
                    .append("Connection: close\r\n\r\n")
                out.write(stitchedHeaders.toString().toByteArray(Charsets.UTF_8))
                FileInputStream(partialPrefixForZero).use { fis ->
                    val buf = ByteArray(BUFFER_SIZE)
                    var r: Int
                    while (fis.read(buf).also { r = it } > 0) {
                        out.write(buf, 0, r)
                    }
                }
                out.flush()
                Log.i(
                    TAG,
                    "Verified HTTP 206 continuation & flushed ${prefixBytesToServe / 1024} KB prefix for ratingKey=$ratingKey (total=${if (fullTotalBytes > 0) "${fullTotalBytes / 1024} KB" else "chunked"})"
                )
            } else {
                val responseHeaders = StringBuilder()
                    .append("HTTP/1.1 $statusCode $statusMessage\r\n")
                    .append("Content-Type: $contentType\r\n")
                if (contentLength != null) {
                    responseHeaders.append("Content-Length: $contentLength\r\n")
                }
                if (contentRange != null) {
                    responseHeaders.append("Content-Range: $contentRange\r\n")
                }
                if (!isTranscodeStream && (contentLength != null || contentRange != null)) {
                    responseHeaders.append("Accept-Ranges: bytes\r\n")
                }
                responseHeaders.append("Connection: close\r\n\r\n")

                out.write(responseHeaders.toString().toByteArray(Charsets.UTF_8))
                out.flush()
            }

            val canCache = !noCache && isByteZero && ratingKey.isNotBlank() && activeLiveCachingKeys.add(ratingKey)
            var tempFile: File? = null
            var directFileOut: FileOutputStream? = null
            val totalCopied = AtomicLong(0L)
            val completedFully = AtomicBoolean(false)
            var spoolJob: Job? = null
            var spoolDoneLatch: java.util.concurrent.CountDownLatch? = null

            try {
                if (canCache) {
                    tempFile = File(cacheDir, "tmp_${ratingKey}_${System.currentTimeMillis()}.part")
                    directFileOut = try {
                        FileOutputStream(tempFile)
                    } catch (_: Exception) {
                        null
                    }
                }

                if (canCache && tempFile != null && directFileOut != null) {
                    // Decoupled upstream spooling:
                    // Drain the remote Plex stream at full network speed into tempFile on a dedicated
                    // coroutine while the localhost socket tails tempFile at ExoPlayer's pace.
                    // Even if ExoPlayer pauses reading for 45-90s (buffer full / user paused),
                    // the upstream HTTP connection NEVER experiences backpressure, NEVER times out
                    // mid-song, and commits the complete track to smart cache cleanly.
                    var initialPrefixBytes = 0L
                    if (servedPrefixFromDisk && partialPrefixForZero != null) {
                        try {
                            FileInputStream(partialPrefixForZero).use { fis ->
                                val buf = ByteArray(BUFFER_SIZE)
                                var r: Int
                                while (fis.read(buf).also { r = it } > 0) {
                                    directFileOut.write(buf, 0, r)
                                    initialPrefixBytes += r
                                }
                            }
                        } catch (_: Exception) {}
                    }

                    val spoolLock = Object()
                    val spooledBytes = AtomicLong(initialPrefixBytes)
                    val upstreamFinished = AtomicBoolean(false)
                    totalCopied.set(initialPrefixBytes)

                    val activeTempFile = tempFile
                    val activeFileOut = directFileOut
                    val doneLatch = java.util.concurrent.CountDownLatch(1)
                    spoolDoneLatch = doneLatch
                    spoolJob = scope.launch(Dispatchers.IO) {
                        var readWindowBytes = 0L
                        var readWindowDurationNs = 0L
                        try {
                            bodyBis.use { bis ->
                                val buffer = ByteArray(BUFFER_SIZE)
                                while (isActive) {
                                    val readStartNs = System.nanoTime()
                                    val read = bis.read(buffer)
                                    val readDurNs = (System.nanoTime() - readStartNs).coerceAtLeast(1_000L)
                                    if (read == -1) break

                                    activeFileOut.write(buffer, 0, read)
                                    val updatedTotal = spooledBytes.addAndGet(read.toLong())
                                    totalCopied.set(updatedTotal)
                                    synchronized(spoolLock) {
                                        spoolLock.notifyAll()
                                    }

                                    readWindowBytes += read
                                    readWindowDurationNs += readDurNs
                                    if ((readWindowBytes >= 128 * 1024L && readWindowDurationNs >= 15_000_000L) ||
                                        readWindowBytes >= 512 * 1024L
                                    ) {
                                        val winMs = (readWindowDurationNs / 1_000_000L).coerceAtLeast(1L)
                                        val sampleKbps = ((readWindowBytes * 8L) / winMs).toInt()
                                        val transcodeUnthrottledFloor = maxOf(
                                            600,
                                            inferTierFromStreamUrl(resolvedUrl).bitrateKbps.coerceAtLeast(64) * 3
                                        )
                                        if (!isTranscodeStream || sampleKbps >= transcodeUnthrottledFloor) {
                                            onTransferBandwidthSample?.invoke(readWindowBytes, winMs)
                                        }
                                        readWindowBytes = 0L
                                        readWindowDurationNs = 0L
                                    }
                                }
                                completedFully.set(true)
                                if (readWindowBytes >= 64 * 1024L && readWindowDurationNs >= 5_000_000L) {
                                    val winMs = (readWindowDurationNs / 1_000_000L).coerceAtLeast(1L)
                                    val sampleKbps = ((readWindowBytes * 8L) / winMs).toInt()
                                    val transcodeUnthrottledFloor = maxOf(
                                        600,
                                        inferTierFromStreamUrl(resolvedUrl).bitrateKbps.coerceAtLeast(64) * 3
                                    )
                                    if (!isTranscodeStream || sampleKbps >= transcodeUnthrottledFloor) {
                                        onTransferBandwidthSample?.invoke(readWindowBytes, winMs)
                                    }
                                }
                            }
                        } catch (e: SocketTimeoutException) {
                            onSlowStreamDetected?.invoke(3500L)
                            Log.w(TAG, "Upstream spool timeout for ratingKey=$ratingKey", e)
                        } catch (e: Exception) {
                            if (isActive) {
                                Log.w(TAG, "Upstream spool interrupted for ratingKey=$ratingKey", e)
                            }
                        } finally {
                            try { activeFileOut.close() } catch (_: Exception) {}
                            upstreamFinished.set(true)
                            doneLatch.countDown()
                            synchronized(spoolLock) {
                                spoolLock.notifyAll()
                            }
                        }
                    }

                    // Tail the growing spool file onto ExoPlayer's localhost socket at ExoPlayer's pace
                    try {
                        var clientOffset = initialPrefixBytes
                        RandomAccessFile(activeTempFile, "r").use { raf ->
                            if (clientOffset > 0L) {
                                raf.seek(clientOffset)
                            }
                            val clientBuf = ByteArray(BUFFER_SIZE)
                            while (true) {
                                val available = spooledBytes.get() - clientOffset
                                if (available > 0L) {
                                    val toRead = minOf(available, clientBuf.size.toLong()).toInt()
                                    val n = raf.read(clientBuf, 0, toRead)
                                    if (n > 0) {
                                        out.write(clientBuf, 0, n)
                                        clientOffset += n
                                        continue
                                    }
                                }
                                if (upstreamFinished.get() && spooledBytes.get() <= clientOffset) {
                                    break
                                }
                                synchronized(spoolLock) {
                                    if (spooledBytes.get() <= clientOffset && !upstreamFinished.get()) {
                                        try {
                                            spoolLock.wait(250L)
                                        } catch (_: InterruptedException) {
                                            return@use
                                        }
                                    }
                                }
                            }
                        }
                        out.flush()
                    } catch (e: SocketException) {
                        // Player stopped, skipped, or sought elsewhere: cancel upstream download
                        if (!upstreamFinished.get()) {
                            activeLiveProxyCalls[connId]?.second?.cancel()
                            spoolJob.cancel()
                        }
                    } catch (e: IOException) {
                        if (!upstreamFinished.get()) {
                            activeLiveProxyCalls[connId]?.second?.cancel()
                            spoolJob.cancel()
                        }
                    }
                } else {
                    // Direct non-cached streaming path (e.g. mid-track byte Range requests or noCache=true)
                    var readWindowBytes = 0L
                    var readWindowDurationNs = 0L
                    var consecutiveFreeWrites = 0
                    var backpressureDetected = false
                    bodyBis.use { bis ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val readStartNs = System.nanoTime()
                            val read = bis.read(buffer)
                            val readDurNs = (System.nanoTime() - readStartNs).coerceAtLeast(1_000L)
                            if (read == -1) break

                            val writeStartMs = System.currentTimeMillis()
                            out.write(buffer, 0, read)
                            val writeElapsedMs = System.currentTimeMillis() - writeStartMs
                            if (writeElapsedMs >= 20L) {
                                backpressureDetected = true
                                consecutiveFreeWrites = 0
                                readWindowBytes = 0L
                                readWindowDurationNs = 0L
                            } else if (backpressureDetected) {
                                consecutiveFreeWrites += 1
                                if (consecutiveFreeWrites >= 4) {
                                    backpressureDetected = false
                                }
                            }

                            totalCopied.addAndGet(read.toLong())

                            if (!backpressureDetected) {
                                readWindowBytes += read
                                readWindowDurationNs += readDurNs
                                if ((readWindowBytes >= 128 * 1024L && readWindowDurationNs >= 15_000_000L) ||
                                    readWindowBytes >= 512 * 1024L
                                ) {
                                    val winMs = (readWindowDurationNs / 1_000_000L).coerceAtLeast(1L)
                                    val sampleKbps = ((readWindowBytes * 8L) / winMs).toInt()
                                    val transcodeUnthrottledFloor = maxOf(
                                        600,
                                        inferTierFromStreamUrl(resolvedUrl).bitrateKbps.coerceAtLeast(64) * 3
                                    )
                                    if (!isTranscodeStream || sampleKbps >= transcodeUnthrottledFloor) {
                                        onTransferBandwidthSample?.invoke(readWindowBytes, winMs)
                                    }
                                    readWindowBytes = 0L
                                    readWindowDurationNs = 0L
                                }
                            }
                        }
                        out.flush()
                        completedFully.set(true)
                        if (!backpressureDetected && readWindowBytes >= 64 * 1024L && readWindowDurationNs >= 5_000_000L) {
                            val winMs = (readWindowDurationNs / 1_000_000L).coerceAtLeast(1L)
                            val sampleKbps = ((readWindowBytes * 8L) / winMs).toInt()
                            val transcodeUnthrottledFloor = maxOf(
                                600,
                                inferTierFromStreamUrl(resolvedUrl).bitrateKbps.coerceAtLeast(64) * 3
                            )
                            if (!isTranscodeStream || sampleKbps >= transcodeUnthrottledFloor) {
                                onTransferBandwidthSample?.invoke(readWindowBytes, winMs)
                            }
                        }
                    }
                }
            } catch (e: SocketException) {
                // Player stopped or sought elsewhere
            } catch (e: SocketTimeoutException) {
                onSlowStreamDetected?.invoke(3500L)
                Log.w(TAG, "Stream read timeout on slow network for ratingKey=$ratingKey", e)
            } catch (e: Exception) {
                Log.w(TAG, "Stream piping interrupted for ratingKey=$ratingKey", e)
            } finally {
                // Ensure background spooler finishes closing tempFile before commit or deletion
                try { spoolDoneLatch?.await(3, TimeUnit.SECONDS) } catch (_: Exception) {}
                try { directFileOut?.close() } catch (_: Exception) {}
                try { response.close() } catch (_: Exception) {}
                if (isTranscodeStream) {
                    stopPlexTranscodeSessionAsync(resolvedUrl)
                }
                if (canCache) {
                    activeLiveCachingKeys.remove(ratingKey)
                    val copiedBytes = totalCopied.get()
                    val totalExpectedWithPrefix = if (expectedBytes > 0L && servedPrefixFromDisk) {
                        expectedBytes + prefixBytesToServe
                    } else {
                        expectedBytes
                    }
                    val reachedExpectedLength = totalExpectedWithPrefix <= 0L || copiedBytes >= totalExpectedWithPrefix
                    val meetsTranscodeFloor = !isTranscodeStream || totalExpectedWithPrefix > 0L || copiedBytes >= MIN_COMPLETE_TRANSCODE_CACHE_BYTES
                    if (completedFully.get() && reachedExpectedLength && meetsTranscodeFloor && tempFile != null && isValidCachedAudioFile(tempFile, expectedDurationMs)) {
                        val resolvedTier = inferTierFromStreamUrl(resolvedUrl)
                        if (commitCachedTierFile(ratingKey, tempFile, resolvedTier, expectedDurationMs)) {
                            Log.i(TAG, "Cached complete audio stream ($resolvedTier): ratingKey=$ratingKey (${copiedBytes / 1024} KB)")
                        }
                    } else {
                        tempFile?.delete()
                    }
                }
            }
        } finally {
            activeLiveProxyCalls.remove(connId)
            activeLiveProxyTranscodeUrls.remove(connId)?.let { (_, tUrl) ->
                stopPlexTranscodeSessionAsync(tUrl)
            }
        }
    }

    private val prefetchSemaphore = kotlinx.coroutines.sync.Semaphore(1)

    /**
     * Ensures background Plex Universal Transcode prefetch requests always carry an isolated
     * per-prefetch session identifier (prefixed by the persistent session ID) so background
     * prefetches NEVER collide with or terminate the active foreground playback session on Plex.
     */
    internal fun ensureIsolatedPrefetchTranscodeUrl(rawUrl: String, ratingKey: String): String {
        val cleanRaw = rawUrl.trim()
        if (cleanRaw.isBlank() || !cleanRaw.contains("/music/:/transcode/", ignoreCase = true)) return cleanRaw
        val persistentSessionId = sanitizeHeaderValue(
            com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context),
            com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID
        )
        val safeKey = ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24).ifBlank { "trk" }
        val isolatedSession = "${persistentSessionId}_pf_${safeKey}_${prefetchSessionCounter.incrementAndGet()}"
        var updated = cleanRaw
        updated = if (updated.contains("session=")) {
            updated.replace(Regex("session=[^&]+"), "session=$isolatedSession")
        } else {
            val sep = if (updated.contains("?")) "&" else "?"
            "$updated${sep}session=$isolatedSession"
        }
        updated = if (updated.contains("X-Plex-Session-Identifier=")) {
            updated.replace(Regex("X-Plex-Session-Identifier=[^&]+"), "X-Plex-Session-Identifier=$isolatedSession")
        } else {
            "$updated&X-Plex-Session-Identifier=$isolatedSession"
        }
        return updated
    }

    /**
     * Prefetches an upcoming track at the requested [targetTier] (either partially up to
     * [maxPrefetchBytes] for Direct Play Original head-buffering or completely when [maxPrefetchBytes] <= 0L
     * or when fetching a transcoded Ogg stream).
     *
     * Supports atomic quality promotion: if a track only has a lower survival cache file on disk,
     * prefetching a higher [targetTier] downloads safely alongside it and promotes atomically upon validation.
     * Serialized via [prefetchSemaphore.withPermit] so permits can never leak on cancellation, and yields
     * gracefully whenever the active playing stream needs bandwidth.
     */
    fun prefetchTrack(
        ratingKey: String,
        directUrl: String,
        candidateUrls: List<String> = emptyList(),
        maxPrefetchBytes: Long = NEXT_TRACK_PARTIAL_BUFFER_BYTES,
        targetTier: AudioQualityTier = inferTierFromStreamUrl(directUrl),
        expectedDurationMs: Long = 0L
    ) {
        if (ratingKey.isBlank() || directUrl.isBlank()) return
        val isPartialPrefetch = maxPrefetchBytes > 0L && targetTier.isOriginal
        val existingTier = getCachedTierForTrack(ratingKey, expectedDurationMs)
        if (existingTier != null && existingTier.rank >= targetTier.rank) return
        if (activePrefetchKeys.contains(ratingKey) || activeLiveCachingKeys.contains(ratingKey)) return
        if (isPartialPrefetch && existingTier == null &&
            hasPartialOrFullBuffer(ratingKey, minBytes = maxPrefetchBytes.coerceAtMost(256L * 1024L))
        ) {
            return
        }

        val existingJob = activePrefetchJobs[ratingKey]
        if (existingJob?.isActive == true) return

        lateinit var launchedJob: Job
        launchedJob = scope.launch {
            try {
                prefetchSemaphore.withPermit {
                    val curExisting = getCachedTierForTrack(ratingKey, expectedDurationMs)
                    if (!isActive ||
                        (curExisting != null && curExisting.rank >= targetTier.rank) ||
                        activeLiveCachingKeys.contains(ratingKey) ||
                        !activePrefetchKeys.add(ratingKey)
                    ) {
                        return@withPermit
                    }
                    val tempFile = File(cacheDir, "prefetch_${ratingKey}_${System.currentTimeMillis()}.part")
                    try {
                        if (isPartialPrefetch && curExisting == null &&
                            hasPartialOrFullBuffer(ratingKey, minBytes = maxPrefetchBytes.coerceAtMost(256L * 1024L))
                        ) {
                            return@withPermit
                        }
                        inFlightPrefetchKeys.add(ratingKey)
                        notifyCacheStateChanged()

                        // Yield briefly if the active foreground stream is low on buffer headroom so prefetch never causes stalls
                        var yieldChecks = 0
                        while (isActive && shouldYieldBackgroundPrefetch?.invoke() == true && yieldChecks < 8) {
                            delay(500L)
                            yieldChecks += 1
                        }
                        if (!isActive) return@withPermit

                        val targets = mutableListOf<String>()
                        targets.add(directUrl)
                        for (cand in candidateUrls) {
                            val expanded = expandCandidateUrl(cand, directUrl)
                            if (expanded.isNotBlank() && !targets.contains(expanded)) {
                                targets.add(expanded)
                            }
                            if (targets.size >= 3) break
                        }

                        var success = false
                        var savedAsCompleteTrack = false
                        var successfulPrefetchUrl = ""
                        var successfulPrefetchWasTranscode = false
                        for (rawUrl in targets) {
                            if (!isActive) break
                            val url = ensureIsolatedPrefetchTranscodeUrl(rawUrl, ratingKey)
                            val startMs = System.currentTimeMillis()
                            val isTranscodeUrl = url.contains("/music/:/transcode/", ignoreCase = true)
                            try {
                                val parsedUri = try { Uri.parse(url) } catch (_: Throwable) { null }
                                val persistentClientId = sanitizeHeaderValue(
                                    com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context),
                                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID
                                )
                                val persistentSessionId = sanitizeHeaderValue(
                                    com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context),
                                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_MEDIA_SESSION_ID
                                )
                                val clientIdentifier = sanitizeHeaderValue(
                                    safeUriQueryParameter(parsedUri, "X-Plex-Client-Identifier"),
                                    persistentClientId
                                )
                                val sessionIdentifier = sanitizeHeaderValue(
                                    safeUriQueryParameter(parsedUri, "X-Plex-Session-Identifier")
                                        ?: safeUriQueryParameter(parsedUri, "session"),
                                    persistentSessionId
                                )
                                val safeDeviceModel = sanitizeHeaderValue(android.os.Build.MODEL, "Android")
                                val safeDeviceName = sanitizeHeaderValue(
                                    com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(context),
                                    com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_DEVICE_NAME
                                )

                                val reqBuilder = Request.Builder()
                                    .url(url)
                                    .tag("prefetch_$ratingKey")
                                    .header("User-Agent", "Zune-Plexamp/1.0 (Android)")
                                    .header("X-Plex-Client-Identifier", clientIdentifier)
                                    .header("X-Plex-Device-Name", safeDeviceName)
                                    .header("X-Plex-Session-Identifier", sessionIdentifier)
                                    .header("X-Plex-Playback-Session-Id", sessionIdentifier)
                                    .header("X-Plex-Platform", "Android")
                                    .header("X-Plex-Product", com.example.data.local.PlexServerStorage.PLEX_PRODUCT_NAME)
                                    .header("X-Plex-Version", com.example.data.local.PlexServerStorage.PLEX_APP_VERSION)
                                    .header("X-Plex-Device", safeDeviceModel)
                                    .header("Accept", "*/*")
                                    .header("Accept-Encoding", "identity")
                                val token = sanitizeHeaderValue(safeUriQueryParameter(parsedUri, "X-Plex-Token"))
                                if (token.isNotEmpty()) {
                                    reqBuilder.header("X-Plex-Token", token)
                                }
                                if (isPartialPrefetch && !isTranscodeUrl) {
                                    reqBuilder.header("Range", "bytes=0-${maxPrefetchBytes - 1L}")
                                }

                                val call = prefetchHttpClient.newCall(reqBuilder.build())
                                activePrefetchCalls[ratingKey] = call
                                if (isTranscodeUrl) {
                                    activePrefetchTranscodeUrls[ratingKey] = url
                                }
                                try {
                                    call.execute().use { resp ->
                                        val ttfb = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                                        if (ttfb >= 3500L) {
                                            onSlowStreamDetected?.invoke(ttfb)
                                        }
                                        val cType = resp.header("Content-Type")?.lowercase().orEmpty()
                                        val isNonAudioText = cType.contains("text/html") ||
                                            cType.contains("text/xml") ||
                                            cType.contains("application/xml") ||
                                            cType.contains("application/json") ||
                                            cType.contains("mpegurl")
                                        if (resp.isSuccessful && !isNonAudioText) {
                                            val expectedBytes = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                                            val totalRemoteFileBytes = parseContentRangeTotalLength(resp.header("Content-Range"))
                                            var copied = 0L
                                            var hitPartialCap = false
                                            var streamReachedEof = false
                                            val dlStart = System.currentTimeMillis()
                                            val enforcePartialCap = isPartialPrefetch && !isTranscodeUrl
                                            resp.body?.byteStream()?.use { input ->
                                                FileOutputStream(tempFile).use { fos ->
                                                    val buffer = ByteArray(BUFFER_SIZE)
                                                    var read = 0
                                                    while (isActive && input.read(buffer).also { read = it } != -1) {
                                                        fos.write(buffer, 0, read)
                                                        copied += read
                                                        if (enforcePartialCap && copied >= maxPrefetchBytes) {
                                                            hitPartialCap = true
                                                            break
                                                        }
                                                        if (isTranscodeUrl && copied >= 16L * 1024L * 1024L) {
                                                            hitPartialCap = true
                                                            break
                                                        }
                                                    }
                                                    if (read == -1) {
                                                        streamReachedEof = true
                                                    }
                                                    fos.flush()
                                                }
                                            }
                                            val dlElapsed = (System.currentTimeMillis() - dlStart).coerceAtLeast(1L)
                                            if (copied >= 16 * 1024L) {
                                                val sampleKbps = ((copied * 8L) / dlElapsed).toInt()
                                                val transcodeUnthrottledFloor = maxOf(
                                                    600,
                                                    inferTierFromStreamUrl(url).bitrateKbps.coerceAtLeast(64) * 3
                                                )
                                                if (!isTranscodeUrl || sampleKbps >= transcodeUnthrottledFloor) {
                                                    onTransferBandwidthSample?.invoke(copied, dlElapsed)
                                                }
                                            }
                                            if (enforcePartialCap) {
                                                if (isActive && copied >= MIN_VALID_AUDIO_BYTES && isValidAudioPrefixFile(tempFile)) {
                                                    success = true
                                                    successfulPrefetchUrl = url
                                                    successfulPrefetchWasTranscode = false
                                                    val completeVia200 = resp.code == 200 &&
                                                        streamReachedEof &&
                                                        (expectedBytes <= 0L || copied >= expectedBytes) &&
                                                        (totalRemoteFileBytes <= 0L || copied >= totalRemoteFileBytes)
                                                    // Critical fix: for tracks smaller than maxPrefetchBytes (<= 4-6 MB),
                                                    // Plex replies HTTP 206 with Content-Range: bytes 0-(N-1)/N containing
                                                    // 100% of the track. Commit as a complete track instead of a prefix file
                                                    // so playback never hits HTTP 416 probing bytes=N-!
                                                    val completeVia206FullFile = resp.code == 206 &&
                                                        streamReachedEof &&
                                                        totalRemoteFileBytes > 0L &&
                                                        copied >= totalRemoteFileBytes
                                                    savedAsCompleteTrack = !hitPartialCap && (completeVia200 || completeVia206FullFile)
                                                } else {
                                                    tempFile.delete()
                                                }
                                            } else {
                                                val reachedExpectedLength = !hitPartialCap && streamReachedEof && (expectedBytes <= 0L || copied >= expectedBytes)
                                                val meetsTranscodeFloor = !isTranscodeUrl || expectedBytes > 0L || copied >= MIN_COMPLETE_TRANSCODE_CACHE_BYTES
                                                if (isActive && reachedExpectedLength && meetsTranscodeFloor && isValidCachedAudioFile(tempFile, expectedDurationMs)) {
                                                    success = true
                                                    savedAsCompleteTrack = true
                                                    successfulPrefetchUrl = url
                                                    successfulPrefetchWasTranscode = isTranscodeUrl
                                                } else {
                                                    tempFile.delete()
                                                }
                                            }
                                        }
                                    }
                                } finally {
                                    activePrefetchCalls.remove(ratingKey, call)
                                    activePrefetchTranscodeUrls.remove(ratingKey, url)
                                    if (isTranscodeUrl) {
                                        stopPlexTranscodeSessionAsync(url)
                                    }
                                }
                                if (success) break
                            } catch (_: SocketTimeoutException) {
                                onSlowStreamDetected?.invoke(3500L)
                                if (isTranscodeUrl) stopPlexTranscodeSessionAsync(url)
                            } catch (_: Exception) {
                                if (isTranscodeUrl) stopPlexTranscodeSessionAsync(url)
                            }
                        }

                        if (isActive && success) {
                            if (savedAsCompleteTrack && isValidCachedAudioFile(tempFile, expectedDurationMs)) {
                                val resolvedTier = if (successfulPrefetchWasTranscode) {
                                    inferTierFromStreamUrl(successfulPrefetchUrl)
                                } else {
                                    AudioQualityTier.ORIGINAL
                                }
                                if (commitCachedTierFile(ratingKey, tempFile, resolvedTier, expectedDurationMs)) {
                                    Log.i(TAG, "Successfully prefetched complete track ($resolvedTier): ratingKey=$ratingKey")
                                }
                            } else if (!successfulPrefetchWasTranscode && isValidAudioPrefixFile(tempFile)) {
                                val prefixTarget = getPartialPrefixFile(ratingKey)
                                if (!prefixTarget.exists() || tempFile.length() >= prefixTarget.length()) {
                                    try { prefixTarget.delete() } catch (_: Exception) {}
                                    if (tempFile.renameTo(prefixTarget)) {
                                        writePrefixSourceFingerprint(ratingKey, successfulPrefetchUrl)
                                    }
                                } else {
                                    tempFile.delete()
                                }
                                trimCacheIfNeeded()
                                notifyCacheStateChanged()
                                Log.i(TAG, "Partially buffered upcoming Original head (${prefixTarget.length() / 1024} KB): ratingKey=$ratingKey")
                            } else {
                                tempFile.delete()
                            }
                        } else {
                            tempFile.delete()
                        }
                    } catch (_: Exception) {
                        tempFile.delete()
                    } finally {
                        inFlightPrefetchKeys.remove(ratingKey)
                        activePrefetchKeys.remove(ratingKey)
                        notifyCacheStateChanged()
                    }
                }
            } finally {
                activePrefetchJobs.remove(ratingKey, launchedJob)
            }
        }
        activePrefetchJobs[ratingKey] = launchedJob
    }

    /**
     * Purges oldest cache entries when total audio cache size exceeds limit.
     */
    private fun trimCacheIfNeeded() {
        storageManager.trimSmartCacheIfNeeded()
        completedKeysInitialized.set(false)
    }

    /**
     * Cleans up proxy server resources on shutdown.
     */
    fun release() {
        isProxyRunning.set(false)
        cancelAllPrefetches()
        cancelLiveStreamsForOtherTracks("")
        proxySpecsById.clear()
        proxySpecOrder.clear()
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        scope.cancel()
    }
}
