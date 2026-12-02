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
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
        customHttpClient ?: OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).build()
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

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val activePrefetchJobs = ConcurrentHashMap<String, Job>()
    private val activeDownloadingKeys = ConcurrentHashMap.newKeySet<String>()

    private val httpClient: OkHttpClient = customHttpClient ?: OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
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

    init {
        startProxyServer()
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
                while (isActive && !socket.isClosed) {
                    try {
                        val clientSocket = socket.accept()
                        launch {
                            handleClientConnection(clientSocket)
                        }
                    } catch (e: Exception) {
                        if (!socket.isClosed) {
                            Log.w(TAG, "Error accepting proxy connection", e)
                        }
                    }
                }
            }
        } catch (e: Exception) {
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
        if (isSmartCacheFile && expectedDurationMs >= 25_000L) {
            val minExpectedBytes = ((expectedDurationMs / 1000L) * 3_500L)
                .coerceAtLeast(MIN_SMART_CACHE_LONG_TRACK_BYTES)
                .coerceAtMost(512L * 1024L)
            if (file.length() < minExpectedBytes) {
                Log.w(
                    TAG,
                    "Evicting truncated smart cache file ${file.name} (${file.length()} bytes for ${expectedDurationMs}ms track)"
                )
                try {
                    file.delete()
                } catch (_: Exception) {}
                return false
            }
        }
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(32)
                val read = fis.read(header)
                val valid = isValidAudioBytes(header, read)
                if (!valid && isSmartCacheFile) {
                    Log.w(TAG, "Evicting invalid/non-audio smart cache file: ${file.name}")
                    file.delete()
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
            notifyCacheStateChanged()
        } catch (_: Exception) {}
    }

    /**
     * Cancels any active background prefetch for [ratingKey].
     */
    fun cancelPrefetch(ratingKey: String) {
        if (ratingKey.isBlank()) return
        activePrefetchJobs.remove(ratingKey)?.cancel()
        activeDownloadingKeys.remove(ratingKey)
        val tagTarget = "prefetch_$ratingKey"
        try {
            for (call in httpClient.dispatcher.queuedCalls()) {
                if (call.request().tag() == tagTarget) call.cancel()
            }
            for (call in httpClient.dispatcher.runningCalls()) {
                if (call.request().tag() == tagTarget) call.cancel()
            }
        } catch (_: Exception) {}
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
            activeDownloadingKeys.remove(key)
        }
        val preserveTag = if (cleanPreserve.isNotEmpty()) "prefetch_$cleanPreserve" else ""
        try {
            for (call in httpClient.dispatcher.queuedCalls()) {
                val tag = call.request().tag() as? String
                if (tag != null && tag.startsWith("prefetch_") && tag != preserveTag) call.cancel()
            }
            for (call in httpClient.dispatcher.runningCalls()) {
                val tag = call.request().tag() as? String
                if (tag != null && tag.startsWith("prefetch_") && tag != preserveTag) call.cancel()
            }
        } catch (_: Exception) {}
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
     * Returns the local playable File if available (checking permanent offline downloads first,
     * then primary smart cache, then survival smart cache), updating its lastModified timestamp for LRU tracking.
     */
    fun getCachedFile(ratingKey: String, expectedDurationMs: Long = 0L): File? {
        return getBestCachedFileWithTier(ratingKey, expectedDurationMs)?.first
    }

    /**
     * Constructs a localhost streaming proxy URL for ExoPlayer.
     * Set [bypassLocalCache] = true during seamless ABR mid-song quality upgrades so the proxy
     * fetches the upgraded remote tier instead of returning an existing lower-tier local cache file.
     */
    fun getProxyStreamUrl(
        ratingKey: String,
        directUrl: String,
        candidateUrls: List<String> = emptyList(),
        bypassLocalCache: Boolean = false,
        noCache: Boolean = false
    ): String {
        val port = proxyPort
        if (port <= 0 || !isProxyRunning.get()) {
            return directUrl
        }
        val safeKey = Uri.encode(ratingKey)
        val encodedUrl = Uri.encode(directUrl)
        val encodedCandidates = if (candidateUrls.isNotEmpty()) {
            "&candidates=" + Uri.encode(candidateUrls.joinToString("\n"))
        } else {
            ""
        }
        val bypassParam = if (bypassLocalCache) "&bypassCache=1" else ""
        val noCacheParam = if (noCache) "&noCache=1" else ""
        return "http://127.0.0.1:$port/stream?key=$safeKey&url=$encodedUrl$encodedCandidates$bypassParam$noCacheParam"
    }

    /**
     * Handles an incoming HTTP request from Android's MediaPlayer (NuPlayer).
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

            val requestUri = Uri.parse("http://127.0.0.1" + parts[1])
            val ratingKey = requestUri.getQueryParameter("key").orEmpty()
            val targetUrl = requestUri.getQueryParameter("url").orEmpty()
            val bypassLocalCache = requestUri.getQueryParameter("bypassCache") == "1"
            val noCache = requestUri.getQueryParameter("noCache") == "1"
            val candidatesParam = requestUri.getQueryParameter("candidates").orEmpty()
            val candidateUrls = if (candidatesParam.isNotBlank()) {
                candidatesParam.split(Regex("[\r\n]+|,(?=https?://)"))
                    .map { it.trim() }
                    .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            } else {
                emptyList()
            }

            // 1. If file is cached on disk (and caller is not requesting a higher-tier upgrade or offset stream), serve immediately
            if (!bypassLocalCache && !noCache) {
                val cachedFile = getCachedFile(ratingKey)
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
                noCache = noCache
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
        noCache: Boolean = false
    ) {
        if (ratingKey.isNotBlank() && !noCache) {
            cancelPrefetch(ratingKey)
        }
        val isByteZero = rangeHeader.isNullOrBlank() || rangeHeader == "bytes=0-"
        val isPrimaryTranscode = primaryUrl.contains("/music/:/transcode/", ignoreCase = true)
        val targetCandidates = mutableListOf<String>()
        if (primaryUrl.isNotBlank()) targetCandidates.add(primaryUrl)
        for (cand in candidateUrls) {
            val expanded = expandCandidateUrl(cand, primaryUrl)
            if (expanded.isBlank() || targetCandidates.contains(expanded)) continue
            // CRITICAL FOR DIRECT PLAY SEEKING: When ExoPlayer sends a non-zero HTTP Range request for a
            // direct file (e.g. FLAC seek), NEVER fall back to a /music/:/transcode/ URL because Plex
            // ignores Range headers on transcodes and returns byte-0 of a different codec, breaking seeking!
            if (!isByteZero && !isPrimaryTranscode && expanded.contains("/music/:/transcode/", ignoreCase = true)) {
                continue
            }
            targetCandidates.add(expanded)
        }
        if (targetCandidates.isEmpty() && ratingKey.isNotBlank()) {
            val fresh = onResolveFreshStreamUrl?.invoke(ratingKey)
            if (!fresh.isNullOrBlank()) targetCandidates.add(fresh)
        }
        if (targetCandidates.isEmpty()) return

        var activeResponse: Response? = null
        var activeBufferedStream: BufferedInputStream? = null
        var successfulUrl: String? = null
        val primaryOrigin = extractServerOrigin(primaryUrl)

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
            candidateUrl: String,
            requestRange: String?,
            requireExactRangeStart: Long? = null
        ): Boolean {
            val reqStartMs = System.currentTimeMillis()
            try {
                val parsedUri = try { Uri.parse(candidateUrl) } catch (_: Exception) { null }
                val persistentClientId = com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context)
                val persistentSessionId = com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context)
                val clientIdentifier = parsedUri?.getQueryParameter("X-Plex-Client-Identifier")
                    ?.takeIf { it.isNotBlank() }
                    ?: persistentClientId
                val sessionIdentifier = parsedUri?.getQueryParameter("X-Plex-Session-Identifier")
                    ?.takeIf { it.isNotBlank() }
                    ?: parsedUri?.getQueryParameter("session")?.takeIf { it.isNotBlank() }
                    ?: persistentSessionId

                val reqBuilder = Request.Builder()
                    .url(candidateUrl)
                    .header("User-Agent", "Zune-Plexamp/1.0 (Android)")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("X-Plex-Session-Identifier", sessionIdentifier)
                    .header("X-Plex-Playback-Session-Id", sessionIdentifier)
                    .header("X-Plex-Platform", "Android")
                    .header("X-Plex-Product", "Zune Plexamp")
                    .header("X-Plex-Device", android.os.Build.MODEL ?: "Android")
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity")

                val token = parsedUri?.getQueryParameter("X-Plex-Token")
                if (!token.isNullOrBlank()) {
                    reqBuilder.header("X-Plex-Token", token)
                }
                if (!requestRange.isNullOrBlank()) {
                    reqBuilder.header("Range", requestRange)
                }

                val call = httpClient.newCall(reqBuilder.build())
                val resp = call.execute()
                val ttfbMs = (System.currentTimeMillis() - reqStartMs).coerceAtLeast(1L)
                if (ttfbMs >= 1500L) {
                    onSlowStreamDetected?.invoke(ttfbMs)
                }
                if (resp.code == 416) {
                    // Forward HTTP 416 Range Not Satisfiable back to ExoPlayer so near-EOF seeks resolve gracefully
                    val rangeHeader416 = resp.header("Content-Range")
                    resp.close()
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
                    resp.close()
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
                    Log.w(TAG, "Rejecting non-audio response ($contentTypeHeader) from candidate: $candidateUrl")
                    resp.close()
                    return false
                }
                val rawStream = resp.body?.byteStream()
                if (rawStream == null) {
                    resp.close()
                    return false
                }
                val bis = BufferedInputStream(rawStream, BUFFER_SIZE)
                if (requestRange.isNullOrBlank() || requestRange == "bytes=0-") {
                    bis.mark(64)
                    val peekBuf = ByteArray(32)
                    val peekRead = bis.read(peekBuf)
                    if (!isValidAudioBytes(peekBuf, peekRead)) {
                        Log.w(TAG, "Rejecting invalid/non-audio payload from candidate: $candidateUrl")
                        resp.close()
                        return false
                    }
                    bis.reset()
                }

                activeResponse = resp
                activeBufferedStream = bis
                successfulUrl = candidateUrl
                val candidateOrigin = extractServerOrigin(candidateUrl)
                if (candidateOrigin.isNotBlank() && primaryOrigin.isNotBlank() && !candidateOrigin.equals(primaryOrigin, ignoreCase = true)) {
                    onCandidateRouteRecovered?.invoke(candidateOrigin)
                }
                return true
            } catch (e: SocketTimeoutException) {
                onSlowStreamDetected?.invoke(3500L)
                Log.w(TAG, "Candidate stream timed out on slow network: $candidateUrl")
                return false
            } catch (e: Exception) {
                Log.w(TAG, "Candidate stream attempt failed for: $candidateUrl (${e.message})")
                return false
            }
        }

        val out = BufferedOutputStream(clientSocket.getOutputStream())
        var servedPrefixFromDisk = false

        // Safe prefix-stitching: verify upstream HTTP 206 continuation at exact byte offset BEFORE
        // sending any HTTP headers or prefix bytes to ExoPlayer. This eliminates premature mid-song
        // EOFs and codec-boundary corruption when a server rejects Range or falls back to transcode.
        if (partialPrefixForZero != null && prefixBytesToServe >= MIN_VALID_AUDIO_BYTES) {
            val continuationRange = "bytes=$prefixBytesToServe-"
            for (candidateUrl in targetCandidates) {
                if (!doesPrefixMatchSourceUrl(ratingKey, candidateUrl)) continue
                if (tryCandidate(candidateUrl, continuationRange, requireExactRangeStart = prefixBytesToServe)) {
                    servedPrefixFromDisk = true
                    break
                }
            }
            if (!servedPrefixFromDisk) {
                Log.i(TAG, "Prefix 206 continuation unavailable for ratingKey=$ratingKey; streaming cleanly from byte 0")
            }
        }

        // Standard byte-0 / requested-range path whenever prefix stitch was not verified
        if (activeResponse == null) {
            for (candidateUrl in targetCandidates) {
                if (tryCandidate(candidateUrl, rangeHeader)) break
            }
        }

        // If all static candidates failed (e.g. stale cached Part.key in Room), dynamically query fresh Part.key from Plex metadata
        if (activeResponse == null && ratingKey.isNotBlank()) {
            val freshDirectUrl = try {
                onResolveFreshStreamUrl?.invoke(ratingKey)
            } catch (_: Exception) {
                null
            }
            if (!freshDirectUrl.isNullOrBlank() && !targetCandidates.contains(freshDirectUrl)) {
                Log.i(TAG, "Attempting dynamically resolved fresh metadata stream URL for ratingKey=$ratingKey")
                tryCandidate(freshDirectUrl, rangeHeader)
            }
        }

        val response = activeResponse ?: return
        val bodyBis = activeBufferedStream ?: return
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

        val canCache = !noCache && isByteZero && ratingKey.isNotBlank() && activeDownloadingKeys.add(ratingKey)
        val tempFile = if (canCache) File(cacheDir, "tmp_${ratingKey}_${System.currentTimeMillis()}.part") else null
        val fileOut = tempFile?.let { BufferedOutputStream(FileOutputStream(it)) }

        var totalCopied = 0L
        if (servedPrefixFromDisk && partialPrefixForZero != null && fileOut != null) {
            try {
                FileInputStream(partialPrefixForZero).use { fis ->
                    val buf = ByteArray(BUFFER_SIZE)
                    var r: Int
                    while (fis.read(buf).also { r = it } > 0) {
                        fileOut.write(buf, 0, r)
                        totalCopied += r
                    }
                }
            } catch (_: Exception) {}
        }
        var completedFully = false
        var readWindowBytes = 0L
        var readWindowDurationNs = 0L
        var consecutiveFreeWrites = 0
        var backpressureDetected = false

        try {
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
                        // Client player socket is applying backpressure (ExoPlayer buffer is full)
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

                    fileOut?.write(buffer, 0, read)
                    totalCopied += read

                    // Continuous backpressure-filtered throughput sampling across the ENTIRE stream
                    // using nanosecond accumulation so sub-millisecond 5G+/Wi-Fi reads never truncate to 0ms.
                    if (!backpressureDetected) {
                        readWindowBytes += read
                        readWindowDurationNs += readDurNs
                        if ((readWindowBytes >= 128 * 1024L && readWindowDurationNs >= 15_000_000L) ||
                            readWindowBytes >= 512 * 1024L
                        ) {
                            val winMs = (readWindowDurationNs / 1_000_000L).coerceAtLeast(1L)
                            onTransferBandwidthSample?.invoke(readWindowBytes, winMs)
                            readWindowBytes = 0L
                            readWindowDurationNs = 0L
                        }
                    }
                }
                out.flush()
                fileOut?.flush()
                completedFully = true
                if (!backpressureDetected && readWindowBytes >= 64 * 1024L && readWindowDurationNs >= 5_000_000L) {
                    val winMs = (readWindowDurationNs / 1_000_000L).coerceAtLeast(1L)
                    onTransferBandwidthSample?.invoke(readWindowBytes, winMs)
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
            try { fileOut?.close() } catch (_: Exception) {}
            try { response.close() } catch (_: Exception) {}
            if (canCache) {
                activeDownloadingKeys.remove(ratingKey)
                val totalExpectedWithPrefix = if (expectedBytes > 0L && servedPrefixFromDisk) {
                    expectedBytes + prefixBytesToServe
                } else {
                    expectedBytes
                }
                val reachedExpectedLength = totalExpectedWithPrefix <= 0L || totalCopied >= totalExpectedWithPrefix
                val meetsTranscodeFloor = !isTranscodeStream || totalExpectedWithPrefix > 0L || totalCopied >= MIN_COMPLETE_TRANSCODE_CACHE_BYTES
                if (completedFully && reachedExpectedLength && meetsTranscodeFloor && tempFile != null && isValidCachedAudioFile(tempFile)) {
                    val resolvedTier = inferTierFromStreamUrl(resolvedUrl)
                    if (commitCachedTierFile(ratingKey, tempFile, resolvedTier)) {
                        Log.i(TAG, "Cached complete audio stream ($resolvedTier): ratingKey=$ratingKey (${totalCopied / 1024} KB)")
                    }
                } else {
                    tempFile?.delete()
                }
            }
        }
    }

    private val prefetchSemaphore = kotlinx.coroutines.sync.Semaphore(1)

    /**
     * Prefetches an upcoming track at the requested [targetTier] (either partially up to
     * [maxPrefetchBytes] for Direct Play Original head-buffering or completely when [maxPrefetchBytes] <= 0L
     * or when fetching a transcoded Ogg stream).
     *
     * Supports atomic quality promotion: if a track only has a lower survival cache file on disk,
     * prefetching a higher [targetTier] downloads safely alongside it and promotes atomically upon validation.
     * Serialized via [prefetchSemaphore] and yields gracefully whenever the active playing stream needs bandwidth.
     */
    fun prefetchTrack(
        ratingKey: String,
        directUrl: String,
        candidateUrls: List<String> = emptyList(),
        maxPrefetchBytes: Long = NEXT_TRACK_PARTIAL_BUFFER_BYTES,
        targetTier: AudioQualityTier = inferTierFromStreamUrl(directUrl)
    ) {
        if (ratingKey.isBlank() || directUrl.isBlank()) return
        val isPartialPrefetch = maxPrefetchBytes > 0L && targetTier.isOriginal
        val existingTier = getCachedTierForTrack(ratingKey)
        if (existingTier != null && existingTier.rank >= targetTier.rank) return
        if (activeDownloadingKeys.contains(ratingKey)) return
        if (isPartialPrefetch && existingTier == null &&
            hasPartialOrFullBuffer(ratingKey, minBytes = maxPrefetchBytes.coerceAtMost(256L * 1024L))
        ) {
            return
        }

        val existingJob = activePrefetchJobs[ratingKey]
        if (existingJob?.isActive == true) return

        val job = scope.launch {
            prefetchSemaphore.acquire()
            val curExisting = getCachedTierForTrack(ratingKey)
            if (!isActive || (curExisting != null && curExisting.rank >= targetTier.rank) || !activeDownloadingKeys.add(ratingKey)) {
                prefetchSemaphore.release()
                return@launch
            }
            if (isPartialPrefetch && curExisting == null &&
                hasPartialOrFullBuffer(ratingKey, minBytes = maxPrefetchBytes.coerceAtMost(256L * 1024L))
            ) {
                activeDownloadingKeys.remove(ratingKey)
                prefetchSemaphore.release()
                return@launch
            }
            inFlightPrefetchKeys.add(ratingKey)
            notifyCacheStateChanged()
            val tempFile = File(cacheDir, "prefetch_${ratingKey}_${System.currentTimeMillis()}.part")
            try {
                // Yield briefly if the active foreground stream is low on buffer headroom so prefetch never causes stalls
                var yieldChecks = 0
                while (isActive && shouldYieldBackgroundPrefetch?.invoke() == true && yieldChecks < 12) {
                    delay(650L)
                    yieldChecks += 1
                }
                if (!isActive) return@launch

                val targets = mutableListOf<String>()
                targets.add(directUrl)
                for (cand in candidateUrls) {
                    val expanded = expandCandidateUrl(cand, directUrl)
                    if (expanded.isNotBlank() && !targets.contains(expanded)) {
                        targets.add(expanded)
                    }
                }

                var success = false
                var savedAsCompleteTrack = false
                var successfulPrefetchUrl = ""
                var successfulPrefetchWasTranscode = false
                for (url in targets) {
                    if (!isActive) break
                    val startMs = System.currentTimeMillis()
                    try {
                        val parsedUri = try { Uri.parse(url) } catch (_: Exception) { null }
                        val persistentClientId = com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context)
                        val persistentSessionId = com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context)
                        val clientIdentifier = parsedUri?.getQueryParameter("X-Plex-Client-Identifier")
                            ?.takeIf { it.isNotBlank() }
                            ?: persistentClientId
                        val sessionIdentifier = parsedUri?.getQueryParameter("X-Plex-Session-Identifier")
                            ?.takeIf { it.isNotBlank() }
                            ?: parsedUri?.getQueryParameter("session")?.takeIf { it.isNotBlank() }
                            ?: persistentSessionId
                        val isTranscodeUrl = url.contains("/music/:/transcode/", ignoreCase = true)

                        val reqBuilder = Request.Builder()
                            .url(url)
                            .tag("prefetch_$ratingKey")
                            .header("User-Agent", "Zune-Plexamp/1.0 (Android)")
                            .header("X-Plex-Client-Identifier", clientIdentifier)
                            .header("X-Plex-Session-Identifier", sessionIdentifier)
                            .header("X-Plex-Playback-Session-Id", sessionIdentifier)
                            .header("X-Plex-Platform", "Android")
                            .header("X-Plex-Product", "Zune Plexamp")
                            .header("X-Plex-Device", android.os.Build.MODEL ?: "Android")
                            .header("Accept", "*/*")
                        val token = parsedUri?.getQueryParameter("X-Plex-Token")
                        if (!token.isNullOrBlank()) {
                            reqBuilder.header("X-Plex-Token", token)
                        }
                        if (isPartialPrefetch && !isTranscodeUrl) {
                            reqBuilder.header("Range", "bytes=0-${maxPrefetchBytes - 1L}")
                        }

                        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            val ttfb = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            if (ttfb >= 1800L) {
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
                                val contentRangeHeader = resp.header("Content-Range").orEmpty()
                                val totalRemoteFileBytes = contentRangeHeader.substringAfter("/", "").toLongOrNull() ?: -1L
                                var copied = 0L
                                var hitPartialCap = false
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
                                        fos.flush()
                                    }
                                }
                                val dlElapsed = (System.currentTimeMillis() - dlStart).coerceAtLeast(1L)
                                if (copied >= 16 * 1024L) {
                                    onTransferBandwidthSample?.invoke(copied, dlElapsed)
                                }
                                if (enforcePartialCap) {
                                    if (isActive && copied >= MIN_VALID_AUDIO_BYTES && isValidAudioPrefixFile(tempFile)) {
                                        success = true
                                        successfulPrefetchUrl = url
                                        successfulPrefetchWasTranscode = false
                                        savedAsCompleteTrack = !hitPartialCap &&
                                            resp.code == 200 &&
                                            (expectedBytes <= 0L || copied >= expectedBytes) &&
                                            (totalRemoteFileBytes <= 0L || copied >= totalRemoteFileBytes)
                                    } else {
                                        tempFile.delete()
                                    }
                                } else {
                                    val reachedExpectedLength = !hitPartialCap && (expectedBytes <= 0L || copied >= expectedBytes)
                                    val meetsTranscodeFloor = !isTranscodeUrl || expectedBytes > 0L || copied >= MIN_COMPLETE_TRANSCODE_CACHE_BYTES
                                    if (isActive && reachedExpectedLength && meetsTranscodeFloor && isValidCachedAudioFile(tempFile)) {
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
                        if (success) break
                    } catch (_: SocketTimeoutException) {
                        onSlowStreamDetected?.invoke(3500L)
                    } catch (_: Exception) {}
                }

                if (isActive && success) {
                    if (savedAsCompleteTrack && isValidCachedAudioFile(tempFile)) {
                        val resolvedTier = if (successfulPrefetchWasTranscode) {
                            inferTierFromStreamUrl(successfulPrefetchUrl)
                        } else {
                            AudioQualityTier.ORIGINAL
                        }
                        if (commitCachedTierFile(ratingKey, tempFile, resolvedTier)) {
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
            } catch (e: Exception) {
                tempFile.delete()
            } finally {
                inFlightPrefetchKeys.remove(ratingKey)
                activeDownloadingKeys.remove(ratingKey)
                activePrefetchJobs.remove(ratingKey)
                notifyCacheStateChanged()
                prefetchSemaphore.release()
            }
        }
        activePrefetchJobs[ratingKey] = job
    }

    /**
     * Purges oldest cache entries when total audio cache size exceeds limit.
     */
    private fun trimCacheIfNeeded() {
        storageManager.trimSmartCacheIfNeeded()
    }

    /**
     * Cleans up proxy server resources on shutdown.
     */
    fun release() {
        isProxyRunning.set(false)
        cancelAllPrefetches()
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        scope.cancel()
    }
}
