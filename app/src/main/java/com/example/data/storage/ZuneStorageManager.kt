package com.example.data.storage

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.Album
import com.example.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class StorageVolumeOption(
    val id: String,
    val name: String,
    val isRemovable: Boolean,
    val rootDir: File,
    val totalBytes: Long,
    val freeBytes: Long,
    val isSecondaryOrExternal: Boolean = isRemovable
)

data class DownloadedTrackInfo(
    val ratingKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val thumbUrl: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val format: String,
    val downloadedAt: Long = System.currentTimeMillis(),
    val filePath: String
)

data class StorageMetricsSnapshot(
    val selectedVolumeId: String = "internal",
    val selectedVolumeName: String = "Internal Storage",
    val smartCacheBytes: Long = 0L,
    val offlineDownloadsBytes: Long = 0L,
    val volumeFreeBytes: Long = 0L,
    val volumeTotalBytes: Long = 0L,
    val smartCacheLimitMb: Int = 2048, // 2 GB default
    val offlineDownloadLimitMb: Int = 5120, // 5 GB default
    val aggressiveSmartCacheEnabled: Boolean = true,
    val downloadOverWifiOnly: Boolean = false,
    val availableVolumes: List<StorageVolumeOption> = emptyList(),
    val downloadedTrackCount: Int = 0
) {
    /**
     * True only when the device has at least one mounted external (removable SD/USB)
     * or secondary storage volume available in addition to primary internal storage.
     */
    val hasExternalOrSecondaryStorage: Boolean
        get() = availableVolumes.any { it.id != "internal" || it.isRemovable || it.isSecondaryOrExternal }
}

enum class DownloadStatus {
    IDLE,
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

data class ActiveDownloadTask(
    val ratingKey: String,
    val title: String,
    val artist: String,
    val status: DownloadStatus = DownloadStatus.DOWNLOADING,
    val progress: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L
)

/**
 * Enterprise storage engine that manages:
 * 1. Internal Storage & External/Secondary (MicroSD / USB) storage detection and selection.
 * 2. Transient Smart Caching (LRU trimmed, aggressive background buffering for flaky network resilience).
 * 3. Permanent Offline Downloads for 100% offline playback when network is absent.
 * 4. Separate user quotas and storage budget controls.
 */
class ZuneStorageManager(
    private val context: Context,
    private val httpClient: OkHttpClient = com.example.data.remote.ZuneHttpClientProvider.plexClientBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        private const val TAG = "ZuneStorageManager"
        private const val PREFS_NAME = "zune_storage_prefs"
        private const val KEY_VOLUME_ID = "pref_selected_volume_id"
        private const val KEY_CACHE_LIMIT_MB = "pref_cache_limit_mb"
        private const val KEY_DOWNLOAD_LIMIT_MB = "pref_download_limit_mb"
        private const val KEY_AGGRESSIVE_CACHE = "pref_aggressive_cache"
        private const val KEY_WIFI_ONLY = "pref_wifi_only"
        private const val REGISTRY_FILE_NAME = "offline_downloads_registry.json"

        const val LIMIT_500_MB = 512
        const val LIMIT_1_GB = 1024
        const val LIMIT_2_GB = 2048
        const val LIMIT_5_GB = 5120
        const val LIMIT_10_GB = 10240
        const val LIMIT_20_GB = 20480
        const val LIMIT_UNLIMITED = 0
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _storageMetrics = MutableStateFlow(StorageMetricsSnapshot())
    val storageMetrics: StateFlow<StorageMetricsSnapshot> = _storageMetrics.asStateFlow()

    private val _downloadedTracks = MutableStateFlow<Map<String, DownloadedTrackInfo>>(emptyMap())
    val downloadedTracks: StateFlow<Map<String, DownloadedTrackInfo>> = _downloadedTracks.asStateFlow()

    private val _activeDownloads = MutableStateFlow<Map<String, ActiveDownloadTask>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, ActiveDownloadTask>> = _activeDownloads.asStateFlow()

    private val activeDownloadKeys = ConcurrentHashMap.newKeySet<String>()

    init {
        refreshStorageVolumes()
        loadDownloadedRegistry()
        recomputeStorageSizes()
    }

    /**
     * Enumerates internal storage and any attached external or secondary storage volumes
     * (such as removable MicroSD cards, USB OTG drives, or secondary storage partitions).
     * Primary emulated storage (`index == 0` when non-removable) is part of internal flash
     * and is excluded so external storage options only appear when real external/secondary
     * storage is available on the device.
     */
    fun refreshStorageVolumes(
        candidateExternalDirs: Array<File?>? = null
    ): List<StorageVolumeOption> {
        val volumes = mutableListOf<StorageVolumeOption>()

        // 1. App-internal storage
        val internalDir = context.filesDir
        val internalTotal = internalDir.totalSpace
        val internalFree = internalDir.freeSpace
        volumes.add(
            StorageVolumeOption(
                id = "internal",
                name = "Internal Storage",
                isRemovable = false,
                rootDir = internalDir,
                totalBytes = internalTotal,
                freeBytes = internalFree,
                isSecondaryOrExternal = false
            )
        )

        // 2. External or Secondary app-specific directories (Removable SD Cards & Secondary Volumes)
        try {
            val externalDirs = candidateExternalDirs ?: ContextCompat.getExternalFilesDirs(context, null)
            externalDirs.forEachIndexed { index, extDir ->
                if (extDir != null && (extDir.exists() || extDir.mkdirs())) {
                    val isMounted = try {
                        if (candidateExternalDirs != null) {
                            true
                        } else {
                            val state = Environment.getExternalStorageState(extDir)
                            state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_UNKNOWN
                        }
                    } catch (_: Exception) {
                        true
                    }

                    val isRemovable = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            Environment.isExternalStorageRemovable(extDir)
                        } else {
                            index > 0
                        }
                    } catch (_: Exception) {
                        index > 0
                    }

                    // Only treat as external or secondary storage if it is a secondary volume (index > 0)
                    // or physically removable media (e.g., MicroSD / USB OTG). Primary emulated storage
                    // at index == 0 shares the internal flash partition and is not a separate drive.
                    val isExternalOrSecondary = (index > 0) || isRemovable

                    if (isMounted && isExternalOrSecondary) {
                        val total = extDir.totalSpace
                        val free = extDir.freeSpace
                        val volumeId = if (isRemovable) "sdcard_$index" else "secondary_$index"
                        val volumeName = if (isRemovable) {
                            if (extDir.path.contains("/storage/")) {
                                val segment = extDir.path.substringAfter("/storage/").substringBefore("/")
                                if (segment.isNotBlank() && segment != "emulated" && segment != "self") {
                                    "MicroSD Card ($segment)"
                                } else {
                                    "External SD Card"
                                }
                            } else {
                                "External SD Card"
                            }
                        } else {
                            "Secondary Storage ($index)"
                        }

                        // Avoid duplicate paths
                        if (!volumes.any { it.rootDir.absolutePath == extDir.absolutePath }) {
                            volumes.add(
                                StorageVolumeOption(
                                    id = volumeId,
                                    name = volumeName,
                                    isRemovable = isRemovable,
                                    rootDir = extDir,
                                    totalBytes = total,
                                    freeBytes = free,
                                    isSecondaryOrExternal = true
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error enumerating external storage volumes", e)
        }

        val savedVolId = prefs.getString(KEY_VOLUME_ID, "internal") ?: "internal"
        val activeVol = volumes.firstOrNull { it.id == savedVolId } ?: volumes.firstOrNull() ?: StorageVolumeOption(
            id = "internal",
            name = "Internal Storage",
            isRemovable = false,
            rootDir = context.filesDir,
            totalBytes = 0L,
            freeBytes = 0L,
            isSecondaryOrExternal = false
        )
        if (activeVol.id != savedVolId) {
            prefs.edit().putString(KEY_VOLUME_ID, activeVol.id).apply()
        }

        val cacheLimit = prefs.getInt(KEY_CACHE_LIMIT_MB, LIMIT_2_GB)
        val downloadLimit = prefs.getInt(KEY_DOWNLOAD_LIMIT_MB, LIMIT_5_GB)
        val aggressiveCache = prefs.getBoolean(KEY_AGGRESSIVE_CACHE, true)
        val wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false)

        _storageMetrics.update {
            it.copy(
                selectedVolumeId = activeVol.id,
                selectedVolumeName = activeVol.name,
                volumeFreeBytes = activeVol.freeBytes,
                volumeTotalBytes = activeVol.totalBytes,
                smartCacheLimitMb = cacheLimit,
                offlineDownloadLimitMb = downloadLimit,
                aggressiveSmartCacheEnabled = aggressiveCache,
                downloadOverWifiOnly = wifiOnly,
                availableVolumes = volumes
            )
        }

        return volumes
    }

    /**
     * Resolves the active root directory for music data on the selected storage drive.
     */
    fun getActiveStorageRoot(): File {
        val currentVolId = _storageMetrics.value.selectedVolumeId
        val vol = _storageMetrics.value.availableVolumes.firstOrNull { it.id == currentVolId }
        val baseDir = vol?.rootDir ?: context.filesDir
        val zuneDir = File(baseDir, "zune_music")
        if (!zuneDir.exists()) zuneDir.mkdirs()
        return zuneDir
    }

    fun getSmartCacheDir(): File {
        val dir = File(getActiveStorageRoot(), "smart_cache")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getDownloadsDir(): File {
        val dir = File(getActiveStorageRoot(), "downloads")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * Selects which storage volume (Internal Storage or MicroSD Card) to use.
     */
    fun selectStorageVolume(volumeId: String) {
        val vol = _storageMetrics.value.availableVolumes.firstOrNull { it.id == volumeId } ?: return
        prefs.edit().putString(KEY_VOLUME_ID, vol.id).apply()
        _storageMetrics.update {
            it.copy(
                selectedVolumeId = vol.id,
                selectedVolumeName = vol.name,
                volumeFreeBytes = vol.freeBytes,
                volumeTotalBytes = vol.totalBytes
            )
        }
        recomputeStorageSizes()
    }

    fun setSmartCacheLimitMb(limitMb: Int) {
        prefs.edit().putInt(KEY_CACHE_LIMIT_MB, limitMb).apply()
        _storageMetrics.update { it.copy(smartCacheLimitMb = limitMb) }
        trimSmartCacheIfNeeded()
    }

    fun setOfflineDownloadLimitMb(limitMb: Int) {
        prefs.edit().putInt(KEY_DOWNLOAD_LIMIT_MB, limitMb).apply()
        _storageMetrics.update { it.copy(offlineDownloadLimitMb = limitMb) }
    }

    fun setAggressiveSmartCacheEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AGGRESSIVE_CACHE, enabled).apply()
        _storageMetrics.update { it.copy(aggressiveSmartCacheEnabled = enabled) }
    }

    fun setDownloadOverWifiOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
        _storageMetrics.update { it.copy(downloadOverWifiOnly = enabled) }
    }

    /**
     * Recomputes real-time storage sizes for smart cache and offline downloads.
     */
    fun recomputeStorageSizes() {
        scope.launch {
            try {
                val cacheDir = getSmartCacheDir()
                val downloadsDir = getDownloadsDir()

                val cacheBytes = cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                val downloadBytes = downloadsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

                val root = getActiveStorageRoot()
                val free = root.freeSpace
                val total = root.totalSpace

                _storageMetrics.update {
                    it.copy(
                        smartCacheBytes = cacheBytes,
                        offlineDownloadsBytes = downloadBytes,
                        volumeFreeBytes = free,
                        volumeTotalBytes = total,
                        downloadedTrackCount = _downloadedTracks.value.size
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error calculating storage sizes", e)
            }
        }
    }

    // =========================================================================
    // SMART CACHE (Transient LRU-trimmed audio buffering)
    // =========================================================================

    fun getSmartCacheFile(ratingKey: String): File {
        val safe = ratingKey.ifBlank { "unknown" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(getSmartCacheDir(), "trk_$safe.audio")
    }

    fun isSmartCached(ratingKey: String): Boolean {
        val file = getSmartCacheFile(ratingKey)
        return file.exists() && file.length() >= 32L * 1024L
    }

    @Volatile
    private var lastSmartCacheTrimMs: Long = 0L

    fun trimSmartCacheIfNeeded(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSmartCacheTrimMs < 30_000L) return
        lastSmartCacheTrimMs = now
        scope.launch {
            try {
                val limitMb = _storageMetrics.value.smartCacheLimitMb
                if (limitMb <= 0) return@launch // Unlimited

                val limitBytes = limitMb.toLong() * 1024L * 1024L
                val cacheFiles = getSmartCacheDir().listFiles()?.filter { it.isFile && it.name.endsWith(".audio") } ?: return@launch
                var totalBytes = cacheFiles.sumOf { it.length() }

                if (totalBytes > limitBytes) {
                    val sorted = cacheFiles.sortedBy { it.lastModified() }
                    for (file in sorted) {
                        if (totalBytes <= limitBytes * 0.85) break
                        val size = file.length()
                        if (file.delete()) {
                            totalBytes -= size
                        }
                    }
                }
                recomputeStorageSizes()
            } catch (e: Exception) {
                Log.w(TAG, "Error trimming smart cache", e)
            }
        }
    }

    fun clearSmartCache() {
        scope.launch {
            clearSmartCacheNow()
        }
    }

    /**
     * Synchronously deletes all smart cache files (including legacy `cacheDir/plex_audio_cache`)
     * on the caller's IO thread and updates storage metrics.
     */
    fun clearSmartCacheNow() {
        try {
            getSmartCacheDir().listFiles()?.forEach { if (it.isFile) it.delete() }
            val legacyDir = File(context.cacheDir, "plex_audio_cache")
            if (legacyDir.exists()) {
                legacyDir.listFiles()?.forEach { if (it.isFile) it.delete() }
            }
            recomputeStorageSizes()
        } catch (e: Exception) {
            Log.w(TAG, "Error clearing smart cache", e)
        }
    }

    // =========================================================================
    // OFFLINE DOWNLOADS (Permanent user-requested offline tracks)
    // =========================================================================

    fun getOfflineDownloadFile(ratingKey: String): File {
        val safe = ratingKey.ifBlank { "unknown" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(getDownloadsDir(), "dl_$safe.audio")
    }

    fun isDownloaded(ratingKey: String): Boolean {
        if (_downloadedTracks.value.containsKey(ratingKey)) return true
        val file = getOfflineDownloadFile(ratingKey)
        return file.exists() && file.length() >= 32L * 1024L
    }

    /**
     * Returns the playable local file if present in either permanent downloads or smart cache.
     */
    fun getCachedOrDownloadedFile(ratingKey: String): File? {
        val dlFile = getOfflineDownloadFile(ratingKey)
        if (dlFile.exists() && dlFile.length() >= 32L * 1024L) return dlFile

        val cacheFile = getSmartCacheFile(ratingKey)
        if (cacheFile.exists() && cacheFile.length() >= 32L * 1024L) return cacheFile

        // Fallback check legacy cache folder if still exists
        val legacy = File(context.cacheDir, "plex_audio_cache/trk_${ratingKey.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.audio")
        if (legacy.exists() && legacy.length() >= 32L * 1024L) return legacy

        return null
    }

    /**
     * Initiates offline download for a single track.
     */
    fun downloadTrack(
        track: Track,
        resolvedStreamUrl: String,
        candidateUrls: List<String> = emptyList(),
        isWifiConnected: Boolean = true
    ) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank() || isDownloaded(key) || !activeDownloadKeys.add(key)) return

        if (_storageMetrics.value.downloadOverWifiOnly && !isWifiConnected) {
            Log.w(TAG, "Skipping download of '${track.title}': Wi-Fi only download setting active")
            activeDownloadKeys.remove(key)
            return
        }

        val limitMb = _storageMetrics.value.offlineDownloadLimitMb
        if (limitMb > 0) {
            val limitBytes = limitMb.toLong() * 1024L * 1024L
            if (_storageMetrics.value.offlineDownloadsBytes >= limitBytes) {
                Log.w(TAG, "Cannot download '${track.title}': offline download limit reached")
                activeDownloadKeys.remove(key)
                return
            }
        }

        _activeDownloads.update { current ->
            current + (key to ActiveDownloadTask(
                ratingKey = key,
                title = track.title,
                artist = track.artist,
                status = DownloadStatus.DOWNLOADING
            ))
        }

        scope.launch {
            val targetFile = getOfflineDownloadFile(key)
            val tempFile = File(getDownloadsDir(), "tmp_dl_${key}_${System.currentTimeMillis()}.part")
            var completed = false

            try {
                // If the track is already in smart cache, promote it directly to permanent download!
                val cached = getSmartCacheFile(key)
                if (cached.exists() && cached.length() >= 32L * 1024L) {
                    cached.copyTo(targetFile, overwrite = true)
                    completed = true
                } else {
                    // Download from remote server using candidate list
                    val targets = mutableListOf<String>()
                    if (resolvedStreamUrl.isNotBlank()) targets.add(resolvedStreamUrl)
                    candidateUrls.forEach { if (it.isNotBlank() && !targets.contains(it)) targets.add(it) }

                    for (url in targets) {
                        try {
                            val reqBuilder = Request.Builder()
                                .url(url)
                                .header("User-Agent", "Zune-Plexamp/1.0 (Android)")
                            for ((headerName, headerValue) in com.example.data.local.PlexServerStorage.buildStandardPlexHeaders(context)) {
                                if (headerValue.isNotBlank()) {
                                    reqBuilder.header(headerName, headerValue)
                                }
                            }
                            val req = reqBuilder.build()

                            httpClient.newCall(req).execute().use { resp ->
                                if (resp.isSuccessful) {
                                    val body = resp.body ?: return@use
                                    val totalLength = body.contentLength()
                                    val input = body.byteStream()

                                    FileOutputStream(tempFile).use { fos ->
                                        val buf = ByteArray(32 * 1024)
                                        var bytesRead: Int
                                        var totalRead = 0L

                                        while (input.read(buf).also { bytesRead = it } != -1) {
                                            fos.write(buf, 0, bytesRead)
                                            totalRead += bytesRead
                                            val prog = if (totalLength > 0) totalRead.toFloat() / totalLength else 0f
                                            _activeDownloads.update { tasks ->
                                                val existing = tasks[key]
                                                if (existing != null) {
                                                    tasks + (key to existing.copy(
                                                        progress = prog,
                                                        bytesDownloaded = totalRead,
                                                        totalBytes = totalLength
                                                    ))
                                                } else tasks
                                            }
                                        }
                                        fos.flush()
                                    }
                                    if (tempFile.length() >= 32L * 1024L) {
                                        tempFile.renameTo(targetFile)
                                        completed = true
                                    }
                                }
                            }
                            if (completed) break
                        } catch (e: Exception) {
                            Log.w(TAG, "Download attempt failed for url: ${com.example.data.remote.LogUrlRedactor.redact(url)}", e)
                        }
                    }
                }

                if (completed && targetFile.exists()) {
                    val info = DownloadedTrackInfo(
                        ratingKey = key,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        thumbUrl = track.thumbUrl,
                        durationMs = track.durationMs,
                        fileSizeBytes = targetFile.length(),
                        format = track.format,
                        filePath = targetFile.absolutePath
                    )
                    _downloadedTracks.update { it + (key to info) }
                    saveDownloadedRegistry()
                    recomputeStorageSizes()
                    Log.i(TAG, "Successfully downloaded track for offline listening: '${track.title}' (${targetFile.length() / 1024} KB)")
                } else {
                    tempFile.delete()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error downloading track: ${track.title}", e)
                tempFile.delete()
            } finally {
                activeDownloadKeys.remove(key)
                _activeDownloads.update { it - key }
            }
        }
    }

    /**
     * Queues all tracks of an album for background offline download.
     */
    fun downloadAlbum(
        album: Album,
        tracks: List<Track>,
        resolveStreamUrl: (Track) -> String,
        isWifiConnected: Boolean = true
    ) {
        val eligibleTracks = tracks.filter { trk ->
            trk.album.equals(album.title, ignoreCase = true) || trk.parentRatingKey == album.ratingKey
        }
        eligibleTracks.forEach { track ->
            val streamUrl = resolveStreamUrl(track)
            downloadTrack(track, streamUrl, isWifiConnected = isWifiConnected)
        }
    }

    /**
     * Removes an offline download.
     */
    fun removeDownload(ratingKey: String) {
        val file = getOfflineDownloadFile(ratingKey)
        if (file.exists()) file.delete()
        _downloadedTracks.update { it - ratingKey }
        saveDownloadedRegistry()
        recomputeStorageSizes()
    }

    /**
     * Clears all downloaded offline music.
     */
    fun clearAllDownloads() {
        scope.launch {
            clearAllDownloadsNow()
        }
    }

    /**
     * Synchronously deletes all offline download files and resets the download registry
     * on the caller's IO thread.
     */
    fun clearAllDownloadsNow() {
        try {
            getDownloadsDir().listFiles()?.forEach { if (it.isFile) it.delete() }
            _downloadedTracks.value = emptyMap()
            saveDownloadedRegistry()
            recomputeStorageSizes()
        } catch (e: Exception) {
            Log.w(TAG, "Error clearing all downloads", e)
        }
    }

    /**
     * Deletes offline downloads whose `ratingKey` is in [ratingKeys] OR whose thumbnail URL
     * matches [urlOriginsToPurge] (and does not match [keepOrigins]).
     */
    fun removeDownloadsBatch(
        ratingKeys: Collection<String>,
        urlOriginsToPurge: Set<String> = emptySet(),
        keepOrigins: Set<String> = emptySet()
    ): Int {
        val cleanKeys = ratingKeys.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val purgedOrigins = urlOriginsToPurge.map { it.trim().trimEnd('/').lowercase() }.filter { it.isNotEmpty() }.toSet()
        val safeKeepOrigins = keepOrigins.map { it.trim().trimEnd('/').lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (cleanKeys.isEmpty() && purgedOrigins.isEmpty()) return 0

        val current = _downloadedTracks.value
        val toRemoveKeys = LinkedHashSet<String>()
        for (key in cleanKeys) {
            if (current.containsKey(key) || getOfflineDownloadFile(key).exists()) {
                toRemoveKeys.add(key)
            }
        }
        if (purgedOrigins.isNotEmpty()) {
            for ((key, info) in current) {
                val thumbLower = info.thumbUrl.lowercase()
                val matchesPurged = thumbLower.isNotBlank() && purgedOrigins.any { thumbLower.contains(it) }
                val matchesKeep = thumbLower.isNotBlank() && safeKeepOrigins.any { thumbLower.contains(it) }
                if (matchesPurged && !matchesKeep) {
                    toRemoveKeys.add(key)
                }
            }
        }
        if (toRemoveKeys.isEmpty()) return 0

        var removedCount = 0
        for (key in toRemoveKeys) {
            try {
                val file = current[key]?.filePath?.takeIf { it.isNotBlank() }?.let { File(it) }
                    ?: getOfflineDownloadFile(key)
                if (file.exists()) {
                    file.delete()
                }
                val defaultFile = getOfflineDownloadFile(key)
                if (defaultFile.exists()) {
                    defaultFile.delete()
                }
                removedCount++
            } catch (e: Exception) {
                Log.w(TAG, "Error deleting downloaded track file for $key", e)
            }
        }
        _downloadedTracks.update { map -> map - toRemoveKeys }
        saveDownloadedRegistry()
        recomputeStorageSizes()
        return removedCount
    }

    // =========================================================================
    // REGISTRY PERSISTENCE (Offline download registry)
    // =========================================================================

    private fun loadDownloadedRegistry() {
        try {
            val regFile = File(getActiveStorageRoot(), REGISTRY_FILE_NAME)
            val map = linkedMapOf<String, DownloadedTrackInfo>()
            if (regFile.exists()) {
                val jsonStr = regFile.readText()
                val root = JSONObject(jsonStr)
                val arr = root.optJSONArray("downloads")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val key = obj.optString("ratingKey")
                        if (key.isEmpty()) continue
                        val storedFile = obj.optString("filePath").takeIf { it.isNotBlank() }?.let { File(it) }
                        val fallbackFile = getOfflineDownloadFile(key)
                        val validFile = when {
                            storedFile != null && storedFile.exists() && storedFile.length() >= 16L * 1024L -> storedFile
                            fallbackFile.exists() && fallbackFile.length() >= 16L * 1024L -> fallbackFile
                            else -> null
                        }
                        if (validFile != null) {
                            map[key] = DownloadedTrackInfo(
                                ratingKey = key,
                                title = obj.optString("title"),
                                artist = obj.optString("artist"),
                                album = obj.optString("album"),
                                thumbUrl = obj.optString("thumbUrl"),
                                durationMs = obj.optLong("durationMs"),
                                fileSizeBytes = validFile.length(),
                                format = obj.optString("format", "MP3"),
                                downloadedAt = obj.optLong("downloadedAt", System.currentTimeMillis()),
                                filePath = validFile.absolutePath
                            )
                        }
                    }
                }
            }
            // Recover any orphaned permanent download audio files present in downloads dir
            getDownloadsDir().listFiles()?.forEach { file ->
                if (file.isFile && file.length() >= 16L * 1024L && file.name.startsWith("dl_") && file.name.endsWith(".audio")) {
                    val key = file.name.removePrefix("dl_").removeSuffix(".audio")
                    if (key.isNotBlank() && !map.containsKey(key)) {
                        map[key] = DownloadedTrackInfo(
                            ratingKey = key,
                            title = "Saved Track $key",
                            artist = "",
                            album = "",
                            thumbUrl = "",
                            durationMs = 0L,
                            fileSizeBytes = file.length(),
                            format = "AUDIO",
                            downloadedAt = file.lastModified(),
                            filePath = file.absolutePath
                        )
                    }
                }
            }
            _downloadedTracks.value = map
            _storageMetrics.update { it.copy(downloadedTrackCount = map.size) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load offline downloads registry", e)
        }
    }

    private fun saveDownloadedRegistry() {
        try {
            val regFile = File(getActiveStorageRoot(), REGISTRY_FILE_NAME)
            val root = JSONObject()
            val arr = JSONArray()

            _downloadedTracks.value.values.forEach { info ->
                val obj = JSONObject().apply {
                    put("ratingKey", info.ratingKey)
                    put("title", info.title)
                    put("artist", info.artist)
                    put("album", info.album)
                    put("thumbUrl", info.thumbUrl)
                    put("durationMs", info.durationMs)
                    put("fileSizeBytes", info.fileSizeBytes)
                    put("format", info.format)
                    put("downloadedAt", info.downloadedAt)
                    put("filePath", info.filePath)
                }
                arr.put(obj)
            }
            root.put("downloads", arr)
            regFile.writeText(root.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write offline downloads registry", e)
        }
    }
}
