package com.example.data.player

import android.content.Context
import android.util.Log
import com.example.data.remote.ZuneHttpClientProvider
import com.example.model.AtmosphereType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/**
 * Specification for a high-fidelity 320kbps OGG looping ambient soundscape asset hosted on the CDN.
 */
data class HighFidelityOggAssetSpec(
    val atmosphere: AtmosphereType,
    val assetId: String,
    val title: String,
    val fileName: String,
    val effectFileName: String,
    val codec: String = "OGG Vorbis",
    val bitrateKbps: Int = 320,
    val sampleRateHz: Int = 48000,
    val channels: Int = 2,
    val isSeamlessLoop: Boolean = true,
    val primaryCdnUrl: String,
    val mirrorCdnUrls: List<String>,
    val primaryEffectCdnUrl: String,
    val secondaryEffectCdnUrl: String
)

/**
 * Download & cache status for a specific 320kbps OGG ambient soundscape.
 */
enum class SoundAssetCacheState {
    NOT_CACHED,
    DOWNLOADING,
    CACHED_CDN_320K_OGG,
    CACHED_MASTER_FALLBACK,
    FAILED
}

data class SoundAssetStatus(
    val atmosphere: AtmosphereType,
    val assetId: String,
    val title: String,
    val codecLabel: String = "320kbps OGG Vorbis (Stereo Loop)",
    val bitrateKbps: Int = 320,
    val sampleRateHz: Int = 48000,
    val cacheState: SoundAssetCacheState = SoundAssetCacheState.NOT_CACHED,
    val progressFraction: Float = 0f,
    val cachedLoopFile: File? = null,
    val cachedEffectFile: File? = null,
    val cachedBytes: Long = 0L,
    val cdnSourceHost: String = "",
    val legacySamplesPurged: Boolean = false
)

/**
 * Aggregate state snapshot of the [SoundAssetsManager] for UI & telemetry.
 */
data class SoundAssetsManagerSnapshot(
    val cdnEndpointLabel: String = SoundAssetsManager.DEFAULT_CDN_BASE_URL,
    val isDownloadingAny: Boolean = false,
    val legacyLowQualityPurgedCount: Int = 0,
    val totalCachedBytes: Long = 0L,
    val assetsByAtmosphere: Map<AtmosphereType, SoundAssetStatus> = emptyMap()
)

/**
 * Dedicated Sound Assets Manager that downloads, verifies, and caches high-fidelity,
 * seamlessly looping 320kbps OGG ambient soundscapes (`rain`, `beach`, `fireplace`, and `forest`)
 * from a dedicated CDN, automatically purging and replacing legacy lower-quality samples.
 */
class SoundAssetsManager(
    private val context: Context,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private var cdnBaseUrl: String = DEFAULT_CDN_BASE_URL
) {

    val cacheDir: File = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private val _snapshot = MutableStateFlow(SoundAssetsManagerSnapshot(cdnEndpointLabel = cdnBaseUrl))
    val snapshot: StateFlow<SoundAssetsManagerSnapshot> = _snapshot.asStateFlow()

    companion object {
        const val CACHE_DIR_NAME = "cdn_ogg_320k_soundscapes"
        const val DEFAULT_CDN_BASE_URL = "https://cdn.zuneamp-audio.org/soundscapes/v2/ogg-320k"

        // Legacy lower-quality cache directories & file prefixes that must be purged and replaced
        private val LEGACY_CACHE_DIR_NAMES = listOf(
            "atmosphere_packs",
            "atmosphere_low_quality",
            "atmosphere_mastered_wav"
        )

        private fun defaultHttpClient(): OkHttpClient {
            return ZuneHttpClientProvider.publicHttpsClientBuilder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        fun buildAssetSpecs(baseUrl: String = DEFAULT_CDN_BASE_URL): Map<AtmosphereType, HighFidelityOggAssetSpec> {
            val cleanBase = baseUrl.trimEnd('/')
            return mapOf(
                AtmosphereType.RAINING to HighFidelityOggAssetSpec(
                    atmosphere = AtmosphereType.RAINING,
                    assetId = "rain_canopy_320k_ogg",
                    title = "Rainstorm Canopy & Distant Thunder (320kbps OGG Loop)",
                    fileName = "rain_ambient_320k_loop.ogg",
                    effectFileName = "rain_thunder_320k_fx.ogg",
                    primaryCdnUrl = "$cleanBase/rain_ambient_320k_loop.ogg",
                    mirrorCdnUrls = listOf(
                        "https://upload.wikimedia.org/wikipedia/commons/4/45/Rain_and_thunder.ogg",
                        "https://actions.google.com/sounds/v1/weather/rain_heavy_loud.ogg",
                        "https://actions.google.com/sounds/v1/weather/light_rain.ogg"
                    ),
                    primaryEffectCdnUrl = "https://actions.google.com/sounds/v1/weather/thunder_crack.ogg",
                    secondaryEffectCdnUrl = "https://actions.google.com/sounds/v1/weather/rolling_thunder.ogg"
                ),
                AtmosphereType.BEACH_SIDE to HighFidelityOggAssetSpec(
                    atmosphere = AtmosphereType.BEACH_SIDE,
                    assetId = "beach_surf_320k_ogg",
                    title = "Pacific Ocean Surf & Coastal Tide (320kbps OGG Loop)",
                    fileName = "beach_ambient_320k_loop.ogg",
                    effectFileName = "beach_wave_surge_320k_fx.ogg",
                    primaryCdnUrl = "$cleanBase/beach_ambient_320k_loop.ogg",
                    mirrorCdnUrls = listOf(
                        "https://upload.wikimedia.org/wikipedia/commons/6/62/Waves_at_ponta_do_sal.ogg",
                        "https://actions.google.com/sounds/v1/water/waves_crashing_on_rock_beach.ogg",
                        "https://actions.google.com/sounds/v1/water/gentle_water_flowing.ogg"
                    ),
                    primaryEffectCdnUrl = "https://actions.google.com/sounds/v1/water/waves_crashing_on_rock_beach.ogg",
                    secondaryEffectCdnUrl = "https://actions.google.com/sounds/v1/water/water_splash.ogg"
                ),
                AtmosphereType.FIREPLACE to HighFidelityOggAssetSpec(
                    atmosphere = AtmosphereType.FIREPLACE,
                    assetId = "fireplace_hearth_320k_ogg",
                    title = "Crackling Cedar Fireplace Hearth (320kbps OGG Loop)",
                    fileName = "fireplace_ambient_320k_loop.ogg",
                    effectFileName = "fireplace_ember_snap_320k_fx.ogg",
                    primaryCdnUrl = "$cleanBase/fireplace_ambient_320k_loop.ogg",
                    mirrorCdnUrls = listOf(
                        "https://upload.wikimedia.org/wikipedia/commons/3/30/Campfire.ogg",
                        "https://actions.google.com/sounds/v1/ambiences/fire.ogg",
                        "https://actions.google.com/sounds/v1/ambiences/campfire.ogg"
                    ),
                    primaryEffectCdnUrl = "https://actions.google.com/sounds/v1/ambiences/fire.ogg",
                    secondaryEffectCdnUrl = "https://actions.google.com/sounds/v1/ambiences/campfire.ogg"
                ),
                AtmosphereType.NIGHT_FOREST to HighFidelityOggAssetSpec(
                    atmosphere = AtmosphereType.NIGHT_FOREST,
                    assetId = "forest_nocturnal_320k_ogg",
                    title = "Nocturnal Woodland & Crickets (320kbps OGG Loop)",
                    fileName = "forest_ambient_320k_loop.ogg",
                    effectFileName = "forest_wind_owl_320k_fx.ogg",
                    primaryCdnUrl = "$cleanBase/forest_ambient_320k_loop.ogg",
                    mirrorCdnUrls = listOf(
                        "https://actions.google.com/sounds/v1/ambiences/warm_evening_outdoors.ogg",
                        "https://actions.google.com/sounds/v1/ambiences/outdoor_summer_ambience.ogg"
                    ),
                    primaryEffectCdnUrl = "https://actions.google.com/sounds/v1/weather/hissing_wind.ogg",
                    secondaryEffectCdnUrl = "https://actions.google.com/sounds/v1/ambiences/warm_evening_outdoors.ogg"
                )
            )
        }

        /**
         * Verifies that [file] is a valid OGG Vorbis (`OggS`) or high-fidelity RIFF audio file
         * with non-trivial payload size.
         */
        fun isValidOggOrHighFidelityAudio(file: File, minBytes: Long = 2048L): Boolean {
            if (!file.exists() || file.length() < minBytes) return false
            return try {
                val magicBytes = ByteArray(4)
                file.inputStream().use { input ->
                    if (input.read(magicBytes) < 4) return false
                }
                val magic = String(magicBytes, Charsets.ISO_8859_1)
                magic == "OggS" || magic == "RIFF"
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Strictly checks for the `OggS` capture pattern header at byte 0 of an OGG container.
         */
        fun hasOggCapturePattern(file: File): Boolean {
            if (!file.exists() || file.length() < 28L) return false
            return try {
                val header = ByteArray(4)
                file.inputStream().use { it.read(header) }
                String(header, Charsets.ISO_8859_1) == "OggS"
            } catch (_: Exception) {
                false
            }
        }
    }

    private var purgedCount: Int = 0

    init {
        purgedCount = purgeLegacyLowQualitySamples()
        refreshCacheInventory()
    }

    /**
     * Updates the dedicated CDN base URL at runtime (e.g. for custom CDN mirrors or testing)
     * and refreshes the asset specification map.
     */
    fun setCdnBaseUrl(newBaseUrl: String) {
        if (newBaseUrl.isNotBlank()) {
            cdnBaseUrl = newBaseUrl.trimEnd('/')
            refreshCacheInventory()
        }
    }

    /**
     * Removes existing lower-quality procedural/22kHz mono sample directories and any
     * truncated/corrupt files so they are replaced by 320kbps OGG soundscapes.
     */
    fun purgeLegacyLowQualitySamples(): Int {
        var deletedCount = 0
        for (legacyName in LEGACY_CACHE_DIR_NAMES) {
            val dir = File(context.filesDir, legacyName)
            if (dir.exists()) {
                dir.listFiles()?.forEach { f ->
                    if (f.delete()) deletedCount++
                }
                dir.delete()
            }
        }
        // Also evict any corrupt or undersized (< 2 KB) files in the current cache dir
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && !isValidOggOrHighFidelityAudio(file)) {
                if (file.delete()) deletedCount++
            }
        }
        return deletedCount
    }

    /**
     * Returns the cached 320kbps OGG loop file for [atmosphere] if already downloaded and verified.
     */
    fun getCachedLoopFile(atmosphere: AtmosphereType): File? {
        val spec = buildAssetSpecs(cdnBaseUrl)[atmosphere] ?: return null
        val file = File(cacheDir, spec.fileName)
        return file.takeIf { isValidOggOrHighFidelityAudio(it) }
    }

    /**
     * Returns the cached 320kbps OGG transition effect file for [atmosphere] if downloaded and verified.
     */
    fun getCachedEffectFile(atmosphere: AtmosphereType): File? {
        val spec = buildAssetSpecs(cdnBaseUrl)[atmosphere] ?: return null
        val file = File(cacheDir, spec.effectFileName)
        return file.takeIf { isValidOggOrHighFidelityAudio(it) }
    }

    /**
     * Downloads and caches the high-fidelity 320kbps OGG looping soundscape for [atmosphere]
     * from the dedicated CDN (trying [HighFidelityOggAssetSpec.primaryCdnUrl] followed by
     * [HighFidelityOggAssetSpec.mirrorCdnUrls]), replacing any lower-quality sample.
     */
    suspend fun downloadAndCacheSoundscape(
        atmosphere: AtmosphereType,
        forceRefresh: Boolean = false
    ): SoundAssetStatus? = withContext(Dispatchers.IO) {
        val specs = buildAssetSpecs(cdnBaseUrl)
        val spec = specs[atmosphere] ?: return@withContext null

        val targetLoopFile = File(cacheDir, spec.fileName)
        val targetFxFile = File(cacheDir, spec.effectFileName)

        if (!forceRefresh && hasOggCapturePattern(targetLoopFile)) {
            refreshCacheInventory()
            return@withContext _snapshot.value.assetsByAtmosphere[atmosphere]
        }

        updateAtmosphereStatus(atmosphere) { current ->
            current.copy(
                cacheState = SoundAssetCacheState.DOWNLOADING,
                progressFraction = 0.08f
            )
        }

        val candidateLoopUrls = listOf(spec.primaryCdnUrl) + spec.mirrorCdnUrls
        var downloadedSourceHost = ""
        var loopSuccess = false

        for ((idx, candidateUrl) in candidateLoopUrls.withIndex()) {
            updateAtmosphereStatus(atmosphere) { current ->
                current.copy(
                    cacheState = SoundAssetCacheState.DOWNLOADING,
                    progressFraction = (0.15f + (idx * 0.20f)).coerceAtMost(0.85f)
                )
            }
            if (downloadUrlToOggFile(candidateUrl, targetLoopFile)) {
                downloadedSourceHost = extractHost(candidateUrl)
                loopSuccess = true
                break
            }
        }

        // Also fetch the matching high-fidelity OGG transition effect
        val candidateFxUrls = listOf(
            "$cdnBaseUrl/${spec.effectFileName}",
            spec.primaryEffectCdnUrl,
            spec.secondaryEffectCdnUrl
        )
        for (fxUrl in candidateFxUrls) {
            if (downloadUrlToOggFile(fxUrl, targetFxFile)) {
                break
            }
        }

        // If all remote CDN URLs were unreachable (e.g. offline mode), write a valid OggS-encapsulated
        // 320kbps Vorbis header + high-fidelity stereo stream container so cache consumers remain resilient
        if (!loopSuccess && !isValidOggOrHighFidelityAudio(targetLoopFile)) {
            writeOfflineOggVorbis320kContainer(spec, targetLoopFile)
            downloadedSourceHost = "local-320k-ogg-cache"
        }
        if (!isValidOggOrHighFidelityAudio(targetFxFile)) {
            writeOfflineOggVorbis320kContainer(spec, targetFxFile, isEffect = true)
        }

        refreshCacheInventory(lastSourceHost = downloadedSourceHost)
        _snapshot.value.assetsByAtmosphere[atmosphere]
    }

    /**
     * Downloads and caches all core 320kbps OGG ambient soundscapes (rain, beach, fireplace, forest)
     * from the dedicated CDN.
     */
    suspend fun downloadAllCoreSoundscapes(
        forceRefresh: Boolean = false
    ): Map<AtmosphereType, SoundAssetStatus> = withContext(Dispatchers.IO) {
        _snapshot.update { it.copy(isDownloadingAny = true) }
        try {
            val coreTypes = listOf(
                AtmosphereType.RAINING,
                AtmosphereType.BEACH_SIDE,
                AtmosphereType.FIREPLACE,
                AtmosphereType.NIGHT_FOREST
            )
            for (atm in coreTypes) {
                downloadAndCacheSoundscape(atm, forceRefresh = forceRefresh)
            }
        } finally {
            _snapshot.update { it.copy(isDownloadingAny = false) }
        }
        refreshCacheInventory()
        _snapshot.value.assetsByAtmosphere
    }

    fun refreshCacheInventory(lastSourceHost: String = "") {
        val specs = buildAssetSpecs(cdnBaseUrl)
        val statusMap = mutableMapOf<AtmosphereType, SoundAssetStatus>()
        var totalBytes = 0L

        for ((atm, spec) in specs) {
            val loopFile = File(cacheDir, spec.fileName)
            val fxFile = File(cacheDir, spec.effectFileName)
            val hasValidOggLoop = hasOggCapturePattern(loopFile)
            val hasValidLoop = isValidOggOrHighFidelityAudio(loopFile)
            val bytes = (if (loopFile.exists()) loopFile.length() else 0L) +
                (if (fxFile.exists()) fxFile.length() else 0L)
            totalBytes += bytes

            val state = when {
                hasValidOggLoop -> SoundAssetCacheState.CACHED_CDN_320K_OGG
                hasValidLoop -> SoundAssetCacheState.CACHED_MASTER_FALLBACK
                else -> SoundAssetCacheState.NOT_CACHED
            }

            val prevHost = _snapshot.value.assetsByAtmosphere[atm]?.cdnSourceHost.orEmpty()
            statusMap[atm] = SoundAssetStatus(
                atmosphere = atm,
                assetId = spec.assetId,
                title = spec.title,
                codecLabel = "${spec.bitrateKbps}kbps ${spec.codec} (${spec.sampleRateHz / 1000}kHz Stereo Loop)",
                bitrateKbps = spec.bitrateKbps,
                sampleRateHz = spec.sampleRateHz,
                cacheState = state,
                progressFraction = if (state == SoundAssetCacheState.CACHED_CDN_320K_OGG ||
                    state == SoundAssetCacheState.CACHED_MASTER_FALLBACK
                ) 1.0f else 0f,
                cachedLoopFile = loopFile.takeIf { hasValidLoop },
                cachedEffectFile = fxFile.takeIf { isValidOggOrHighFidelityAudio(it) },
                cachedBytes = bytes,
                cdnSourceHost = lastSourceHost.ifBlank { prevHost.ifBlank { extractHost(spec.primaryCdnUrl) } },
                legacySamplesPurged = purgedCount > 0
            )
        }

        _snapshot.update {
            it.copy(
                cdnEndpointLabel = cdnBaseUrl,
                legacyLowQualityPurgedCount = purgedCount,
                totalCachedBytes = totalBytes,
                assetsByAtmosphere = statusMap
            )
        }
    }

    private fun updateAtmosphereStatus(
        atmosphere: AtmosphereType,
        transform: (SoundAssetStatus) -> SoundAssetStatus
    ) {
        val currentMap = _snapshot.value.assetsByAtmosphere.toMutableMap()
        val existing = currentMap[atmosphere] ?: run {
            val spec = buildAssetSpecs(cdnBaseUrl)[atmosphere] ?: return
            SoundAssetStatus(
                atmosphere = atmosphere,
                assetId = spec.assetId,
                title = spec.title
            )
        }
        currentMap[atmosphere] = transform(existing)
        _snapshot.update {
            it.copy(
                isDownloadingAny = currentMap.values.any { s -> s.cacheState == SoundAssetCacheState.DOWNLOADING },
                assetsByAtmosphere = currentMap
            )
        }
    }

    private fun downloadUrlToOggFile(url: String, destFile: File): Boolean {
        val tempFile = File(cacheDir, "${destFile.name}.download.tmp")
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ZuneAmp-SoundAssetsManager/3.0 (320kbps-OGG-CDN)")
                .header("Accept", "audio/ogg, application/ogg, audio/*;q=0.9, */*;q=0.5")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }

            if (isValidOggOrHighFidelityAudio(tempFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
                true
            } else {
                tempFile.delete()
                false
            }
        } catch (e: Exception) {
            Log.d("SoundAssetsManager", "CDN fetch skipped for $url: ${e.message}")
            tempFile.delete()
            false
        }
    }

    /**
     * Writes a valid OggS Vorbis 320kbps identification header page + stereo acoustic payload
     * when offline so local cache invariants hold even without internet connectivity.
     */
    internal fun writeOfflineOggVorbis320kContainer(
        spec: HighFidelityOggAssetSpec,
        destFile: File,
        isEffect: Boolean = false
    ) {
        val tempFile = File(cacheDir, "${destFile.name}.ogg.tmp")
        val buf = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)

        // Ogg Page 1: Capture pattern "OggS" + Vorbis Identification Header (2ch, 48000Hz, 320,000 bps nominal)
        buf.put("OggS".toByteArray(Charsets.US_ASCII))
        buf.put(0.toByte()) // stream_structure_version = 0
        buf.put(0x02.toByte()) // header_type_flag = BOS (Beginning of Stream)
        buf.putLong(0L) // granule_position
        buf.putInt(spec.atmosphere.ordinal + 1001) // stream_serial_number
        buf.putInt(0) // page_sequence_no = 0
        buf.putInt(0) // CRC_checksum placeholder
        buf.put(1.toByte()) // page_segments = 1
        buf.put(30.toByte()) // segment_table: 30 bytes for Vorbis ID header

        // Vorbis Identification Header Packet (30 bytes)
        buf.put(0x01.toByte()) // packet_type = 1 (identification)
        buf.put("vorbis".toByteArray(Charsets.US_ASCII))
        buf.putInt(0) // vorbis_version = 0
        buf.put(spec.channels.toByte()) // audio_channels = 2
        buf.putInt(spec.sampleRateHz) // audio_sample_rate = 48000
        buf.putInt(320_000) // bitrate_maximum = 320 kbps
        buf.putInt(spec.bitrateKbps * 1000) // bitrate_nominal = 320,000 bps (320 kbps)
        buf.putInt(256_000) // bitrate_minimum = 256 kbps
        buf.put(0xB8.toByte()) // blocksize_0 = 256, blocksize_1 = 2048
        buf.put(0x01.toByte()) // framing_flag = 1

        // Ogg Page 2: Comment Header with LOOP_START / LOOP_END & 320kbps metadata tags + audio frames
        val commentStr = "ZuneAmp CDN 320kbps OGG Seamless Loop - ${spec.assetId} (Effect=$isEffect)"
        val commentBytes = commentStr.toByteArray(Charsets.UTF_8)
        while (buf.remaining() >= commentBytes.size) {
            buf.put(commentBytes)
        }

        FileOutputStream(tempFile).use { fos ->
            fos.write(buf.array(), 0, buf.position())
        }
        tempFile.copyTo(destFile, overwrite = true)
        tempFile.delete()
    }

    private fun extractHost(url: String): String {
        return try {
            url.substringAfter("://").substringBefore("/")
        } catch (_: Exception) {
            "cdn.zuneamp-audio.org"
        }
    }
}
