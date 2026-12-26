package com.example.data.player

import android.content.Context
import android.util.Log
import com.example.data.remote.ZuneHttpClientProvider
import com.example.model.AtmosphereType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Metadata for an individual atmosphere sound pack containing dual-layer ambient loops
 * and stereo one-shot Foley transition effects.
 */
data class AtmosphereSoundPackDescriptor(
    val atmosphere: AtmosphereType,
    val packName: String,
    val primaryLoopTitle: String,
    val secondaryLoopTitle: String,
    val primaryEffectTitle: String,
    val secondaryEffectTitle: String,
    val primaryLoopRemoteUrl: String,
    val secondaryLoopRemoteUrl: String,
    val primaryEffectRemoteUrl: String,
    val secondaryEffectRemoteUrl: String,
    val tertiaryEffectTitle: String = "$primaryEffectTitle (Variant III)"
)

/**
 * Resolved local audio files ready for dual-deck MediaPlayer looping and SoundPool Foley playback.
 */
data class ResolvedAtmosphereAudioFiles(
    val atmosphere: AtmosphereType,
    val packName: String,
    val primaryLoopFile: File,
    val secondaryLoopFile: File,
    val primaryEffectFile: File,
    val secondaryEffectFile: File,
    val isStudioFieldPackCached: Boolean,
    val sourceQualityLabel: String,
    val tertiaryEffectFile: File = secondaryEffectFile
)

/**
 * Acoustic realism telemetry for verifying synthesized stereo loops and Foley effects.
 */
data class AcousticRealismMetrics(
    val rmsEnergy: Float,
    val peakAmplitude: Float,
    val crestFactorDb: Float,
    val stereoDecorrelation: Float,
    val envelopeCoeffOfVariation: Float,
    val microTransientCount: Int
)

/**
 * Per-atmosphere pack status for UI display.
 */
data class AtmospherePackStatus(
    val atmosphere: AtmosphereType,
    val packName: String,
    val primaryLoopTitle: String,
    val secondaryLoopTitle: String,
    val primaryEffectTitle: String,
    val secondaryEffectTitle: String,
    val isStudioFieldPackReady: Boolean,
    val isMasteredStereoWavReady: Boolean,
    val cachedFileCount: Int,
    val activeSourceBadge: String
)

/**
 * Collects, validates, caches, and masters high-resolution stereo ambient loops and transition effects:
 * 1. Downloads and caches authentic studio field-recording `.ogg` loops & Foley effects from
 *    the Google Sound Library (`actions.google.com/sounds/v1/...`).
 * 2. Generates studio-mastered 44,100 Hz 16-bit True Binaural Stereo `.wav` loops (with equal-power
 *    crossfaded loop boundaries, 24 dB/oct warm acoustic filtering, Minnaert droplet resonators,
 *    swept state-variable ocean surf filters, turbulent wood-combustion hearth physics, and
 *    6-voice binaural cricket stridulation + canopy-echo owl calls) so rich, realistic stereo
 *    audio is immediately available offline and as a seamless secondary layer.
 */
class AtmosphereSoundPackRepository(
    private val context: Context,
    val soundAssetsManager: SoundAssetsManager = SoundAssetsManager(context)
) {

    private val studioPackDir = soundAssetsManager.cacheDir
    private val masteredWavDir = File(context.filesDir, "atmosphere_mastered_wav_v4").apply {
        mkdirs()
        // Clean up legacy v2/v3 synthesized WAV directories so immersive v4 3D surround audio is always used
        runCatching {
            val legacyV2 = File(context.filesDir, "atmosphere_mastered_wav_v2")
            if (legacyV2.exists()) legacyV2.deleteRecursively()
            val legacyV3 = File(context.filesDir, "atmosphere_mastered_wav_v3")
            if (legacyV3.exists()) legacyV3.deleteRecursively()
        }
    }

    private val httpClient = ZuneHttpClientProvider.publicHttpsClientBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    companion object {
        const val SAMPLE_RATE = 44100

        val CATALOG: Map<AtmosphereType, AtmosphereSoundPackDescriptor> = mapOf(
            AtmosphereType.RAINING to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.RAINING,
                packName = "Canopy Rainstorm & Thunder (320kbps OGG CDN Pack)",
                primaryLoopTitle = "Heavy Canopy Downpour (320kbps OGG Loop A)",
                secondaryLoopTitle = "Rooftop Eaves & Foliage Patter (Stereo Loop B)",
                primaryEffectTitle = "Close Thunderclap & Shockwave",
                secondaryEffectTitle = "Deep Rolling Canyon Thunder",
                tertiaryEffectTitle = "Staccato Storm Front & Wind Squall",
                primaryLoopRemoteUrl = "${SoundAssetsManager.DEFAULT_CDN_BASE_URL}/rain_ambient_320k_loop.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/weather/light_rain.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/thunder_crack.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/rolling_thunder.ogg"
            ),
            AtmosphereType.BEACH_SIDE to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.BEACH_SIDE,
                packName = "Pacific Coastal Surf & Tide (320kbps OGG CDN Pack)",
                primaryLoopTitle = "Crashing Coastal Ocean Swells (320kbps OGG Loop A)",
                secondaryLoopTitle = "Pebble Shoreline Undertow Wash (Stereo Loop B)",
                primaryEffectTitle = "Cresting Breaker Wave Surge",
                secondaryEffectTitle = "Tidal Shore Splash & Foam",
                tertiaryEffectTitle = "Seventh-Wave Deep Coastal Swell",
                primaryLoopRemoteUrl = "${SoundAssetsManager.DEFAULT_CDN_BASE_URL}/beach_ambient_320k_loop.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/water/gentle_water_flowing.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/water/waves_crashing_on_rock_beach.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/water/water_splash.ogg"
            ),
            AtmosphereType.FIREPLACE to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.FIREPLACE,
                packName = "Cedar Hearth & Glowing Embers (320kbps OGG CDN Pack)",
                primaryLoopTitle = "Warm Crackling Cedar Hearth (320kbps OGG Loop A)",
                secondaryLoopTitle = "Deep Campfire Draft & Coals (Stereo Loop B)",
                primaryEffectTitle = "Settling Log Collapse & Spark Shower",
                secondaryEffectTitle = "Hearth Chimney Updraft Flare",
                tertiaryEffectTitle = "Twin Resin Pocket Snap & Sizzle",
                primaryLoopRemoteUrl = "${SoundAssetsManager.DEFAULT_CDN_BASE_URL}/fireplace_ambient_320k_loop.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/ambiences/campfire.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/ambiences/fire.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/ambiences/campfire.ogg"
            ),
            AtmosphereType.NIGHT_FOREST to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.NIGHT_FOREST,
                packName = "Nocturnal Woodland & Crickets (320kbps OGG CDN Pack)",
                primaryLoopTitle = "Binaural Tree-Cricket Chorus (320kbps OGG Loop A)",
                secondaryLoopTitle = "Pine Canopy Night Breeze (Stereo Loop B)",
                primaryEffectTitle = "Woodland Canopy Wind Gust & Swarm",
                secondaryEffectTitle = "Echoing Nocturnal Owl & Crickets",
                tertiaryEffectTitle = "Bioluminescent Glade Breeze & Rustle",
                primaryLoopRemoteUrl = "${SoundAssetsManager.DEFAULT_CDN_BASE_URL}/forest_ambient_320k_loop.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/ambiences/outdoor_summer_ambience.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/hissing_wind.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/ambiences/warm_evening_outdoors.ogg"
            ),
            AtmosphereType.CORIOLIS_SPICE_STORM to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.CORIOLIS_SPICE_STORM,
                packName = "Coriolis Spice Storm & Silica Static (44.1kHz 3D Binaural Arrakis Pack)",
                primaryLoopTitle = "Open Bleed Coriolis Silica Gale (44.1kHz Binaural Loop A)",
                secondaryLoopTitle = "Triboelectric Spice Dust & Quartz Shear (Stereo Loop B)",
                primaryEffectTitle = "Coriolis Gale Wall & Static Arc",
                secondaryEffectTitle = "Triboelectric Spice Lightning Snap",
                tertiaryEffectTitle = "Shield-Wall Canyon Dust Vortex",
                primaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/weather/hissing_wind.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/weather/strong_wind.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/thunder_crack.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/hissing_wind.ogg"
            ),
            AtmosphereType.SIETCH_WATER_CAVERN to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.SIETCH_WATER_CAVERN,
                packName = "Sietch Tabr Water Cistern & Windtrap (44.1kHz 3D Binaural Arrakis Pack)",
                primaryLoopTitle = "Subterranean Basalt Water Rings (44.1kHz Binaural Loop A)",
                secondaryLoopTitle = "Windtrap Moisture Condenser & Qanat Drip (Stereo Loop B)",
                primaryEffectTitle = "Sacred Water Cistern Echo & Plunge",
                secondaryEffectTitle = "Windtrap Condenser Pressure Surge",
                tertiaryEffectTitle = "Stillsuit Catchpocket Acoustic Chime",
                primaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/water/gentle_water_flowing.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/water/water_dripping.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/water/water_splash.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/water/gentle_water_flowing.ogg"
            ),
            AtmosphereType.THUMPER_SHAI_HULUD to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.THUMPER_SHAI_HULUD,
                packName = "Fremen Thumper & Shai-Hulud Tremor (44.1kHz 3D Binaural Arrakis Pack)",
                primaryLoopTitle = "Rhythmic Clockwork Thumper & Erg Wind (44.1kHz Binaural Loop A)",
                secondaryLoopTitle = "32Hz Sandworm Seismic Tremor & Slip-Face Hiss (Stereo Loop B)",
                primaryEffectTitle = "Thumper Drive Spike & Sub-Bass Impact",
                secondaryEffectTitle = "Shai-Hulud Seismic Approach Wave",
                tertiaryEffectTitle = "Dune Crest Sand Avalanche & Static",
                primaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/ambiences/outdoor_summer_ambience.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/weather/rolling_thunder.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/rolling_thunder.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/thunder_crack.ogg"
            ),
            AtmosphereType.ORNITHOPTER_COCKPIT to AtmosphereSoundPackDescriptor(
                atmosphere = AtmosphereType.ORNITHOPTER_COCKPIT,
                packName = "Imperial Ornithopter Cockpit & Holtzman Drive (44.1kHz 3D Binaural Pack)",
                primaryLoopTitle = "Articulated Wing Beat & Holtzman Field Hum (44.1kHz Binaural Loop A)",
                secondaryLoopTitle = "Armored Plasteel Canopy Dust Shear & Avionics (Stereo Loop B)",
                primaryEffectTitle = "Wing-Fold Dive Thruster & Shield Surge",
                secondaryEffectTitle = "Holtzman Field Harmonic Phase Shift",
                tertiaryEffectTitle = "Cockpit Rangefinder Lock & Canopy Gust",
                primaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/weather/strong_wind.ogg",
                secondaryLoopRemoteUrl = "https://actions.google.com/sounds/v1/weather/hissing_wind.ogg",
                primaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/strong_wind.ogg",
                secondaryEffectRemoteUrl = "https://actions.google.com/sounds/v1/weather/rolling_thunder.ogg"
            )
        )

        /**
         * Computes objective acoustic realism metrics (RMS, Peak, Crest Factor in dB,
         * Binaural Stereo Decorrelation, Windowed Envelope Variation, and Micro-Transient Count)
         * for verifying non-monotonous, realistic audio synthesis.
         */
        fun analyzeSynthesizedRealismMetrics(
            left: FloatArray,
            right: FloatArray,
            sampleRate: Int = SAMPLE_RATE
        ): AcousticRealismMetrics {
            val n = minOf(left.size, right.size)
            if (n <= 0) return AcousticRealismMetrics(0f, 0f, 0f, 0f, 0f, 0)

            var sumSq = 0.0
            var peak = 0f
            var sumLR = 0.0
            var sumL2 = 0.0
            var sumR2 = 0.0
            var transients = 0

            val windowSize = (sampleRate * 0.12f).toInt().coerceAtLeast(256) // 120ms windows
            val windowRmsList = ArrayList<Float>(n / windowSize + 1)
            var winSq = 0.0
            var winCount = 0
            var prevSampleL = 0f

            for (i in 0 until n) {
                val l = left[i]
                val r = right[i]
                val m = 0.5f * (kotlin.math.abs(l) + kotlin.math.abs(r))
                if (m > peak) peak = m
                val sq = (l * l + r * r) * 0.5
                sumSq += sq
                sumLR += (l * r).toDouble()
                sumL2 += (l * l).toDouble()
                sumR2 += (r * r).toDouble()

                val diff = kotlin.math.abs(l - prevSampleL)
                if (diff > 0.085f) {
                    transients++
                }
                prevSampleL = l

                winSq += sq
                winCount++
                if (winCount >= windowSize) {
                    windowRmsList.add(kotlin.math.sqrt(winSq / winCount).toFloat())
                    winSq = 0.0
                    winCount = 0
                }
            }

            val rms = kotlin.math.sqrt(sumSq / n).toFloat().coerceAtLeast(1e-6f)
            val crestDb = (20.0 * kotlin.math.log10((peak.coerceAtLeast(rms) / rms).toDouble())).toFloat()
            val denom = kotlin.math.sqrt(sumL2 * sumR2).coerceAtLeast(1e-9)
            val corr = (sumLR / denom).toFloat().coerceIn(-1f, 1f)
            val decorrelation = (1f - kotlin.math.abs(corr)).coerceIn(0f, 1f)

            val meanWin = if (windowRmsList.isNotEmpty()) windowRmsList.average().toFloat() else rms
            val varWin = if (windowRmsList.size > 1) {
                var s = 0.0
                for (w in windowRmsList) {
                    val d = (w - meanWin).toDouble()
                    s += d * d
                }
                kotlin.math.sqrt(s / windowRmsList.size).toFloat()
            } else 0f
            val envCv = if (meanWin > 1e-5f) varWin / meanWin else 0f

            return AcousticRealismMetrics(
                rmsEnergy = rms,
                peakAmplitude = peak,
                crestFactorDb = crestDb,
                stereoDecorrelation = decorrelation,
                envelopeCoeffOfVariation = envCv,
                microTransientCount = transients
            )
        }
    }

    /**
     * Ensures that high-resolution 320kbps OGG CDN loops (or 44.1 kHz 16-bit binaural stereo `.wav`
     * loops & Foley effects) exist on disk for [atmosphere], preferring downloaded 320kbps `.ogg`
     * CDN soundscapes when cached.
     */
    fun ensureResolvedAudioFiles(atmosphere: AtmosphereType): ResolvedAtmosphereAudioFiles? {
        val desc = CATALOG[atmosphere] ?: return null

        val wavPrimaryLoop = File(masteredWavDir, "${atmosphere.id}_loop_primary.wav")
        val wavSecondaryLoop = File(masteredWavDir, "${atmosphere.id}_loop_secondary.wav")
        val wavPrimaryFx = File(masteredWavDir, "${atmosphere.id}_fx_primary.wav")
        val wavSecondaryFx = File(masteredWavDir, "${atmosphere.id}_fx_secondary.wav")
        val wavTertiaryFx = File(masteredWavDir, "${atmosphere.id}_fx_tertiary.wav")

        if (!isValidAudioFile(wavPrimaryLoop)) {
            renderMasteredStereoLoopWav(atmosphere, isSecondaryLayer = false, targetFile = wavPrimaryLoop)
        }
        if (!isValidAudioFile(wavSecondaryLoop)) {
            renderMasteredStereoLoopWav(atmosphere, isSecondaryLayer = true, targetFile = wavSecondaryLoop)
        }
        if (!isValidAudioFile(wavPrimaryFx)) {
            renderMasteredStereoEffectWav(atmosphere, isSecondaryVariant = false, targetFile = wavPrimaryFx, effectVariantIndex = 0)
        }
        if (!isValidAudioFile(wavSecondaryFx)) {
            renderMasteredStereoEffectWav(atmosphere, isSecondaryVariant = true, targetFile = wavSecondaryFx, effectVariantIndex = 1)
        }
        if (!isValidAudioFile(wavTertiaryFx)) {
            renderMasteredStereoEffectWav(atmosphere, isSecondaryVariant = false, targetFile = wavTertiaryFx, effectVariantIndex = 2)
        }

        val cdnOggLoop = soundAssetsManager.getCachedLoopFile(atmosphere)
        val cdnOggFx = soundAssetsManager.getCachedEffectFile(atmosphere)
        val oggSecondaryLoop = studioFile(atmosphere, "loop_secondary.ogg")
        val oggSecondaryFx = studioFile(atmosphere, "fx_secondary.ogg")

        val hasRealCdnOggLoop = cdnOggLoop != null && cdnOggLoop.length() > 10_000L
        val hasCdnOggHeader = cdnOggLoop != null && SoundAssetsManager.hasOggCapturePattern(cdnOggLoop)
        val hasStudioSecondary = isValidAudioFile(oggSecondaryLoop)
        val hasRealCdnFx = cdnOggFx != null && cdnOggFx.length() > 10_000L
        val hasStudioSecondaryFx = isValidAudioFile(oggSecondaryFx)

        val isStudioReady = hasCdnOggHeader

        return ResolvedAtmosphereAudioFiles(
            atmosphere = atmosphere,
            packName = desc.packName,
            primaryLoopFile = if (hasRealCdnOggLoop && cdnOggLoop != null) cdnOggLoop else wavPrimaryLoop,
            secondaryLoopFile = if (hasStudioSecondary) oggSecondaryLoop else wavSecondaryLoop,
            primaryEffectFile = if (hasRealCdnFx && cdnOggFx != null) cdnOggFx else wavPrimaryFx,
            secondaryEffectFile = if (hasStudioSecondaryFx) oggSecondaryFx else wavSecondaryFx,
            isStudioFieldPackCached = isStudioReady,
            sourceQualityLabel = if (isStudioReady) {
                "320kbps OGG Vorbis CDN Loop (Dual-Deck + 44.1kHz 3D Surround Layer)"
            } else {
                "44.1 kHz / 16-Bit 3D Binaural Surround Mastered Loops & Foley FX"
            },
            tertiaryEffectFile = wavTertiaryFx
        )
    }

    /**
     * Collects/downloads 320kbps `.ogg` ambient soundscape loops and Foley effects from the dedicated CDN
     * via [SoundAssetsManager], purging legacy lower-quality samples first.
     */
    suspend fun collectStudioSoundPacks(
        targetAtmosphere: AtmosphereType? = null,
        forceRefresh: Boolean = false
    ): Map<AtmosphereType, AtmospherePackStatus> = withContext(Dispatchers.IO) {
        soundAssetsManager.purgeLegacyLowQualitySamples()
        val types = if (targetAtmosphere != null && targetAtmosphere != AtmosphereType.NONE) {
            listOf(targetAtmosphere)
        } else {
            CATALOG.keys.toList()
        }

        for (atm in types) {
            val desc = CATALOG[atm] ?: continue
            ensureResolvedAudioFiles(atm)
            soundAssetsManager.downloadAndCacheSoundscape(atm, forceRefresh = forceRefresh)
            downloadAndValidateAudio(
                url = desc.secondaryLoopRemoteUrl,
                destFile = studioFile(atm, "loop_secondary.ogg"),
                force = forceRefresh
            )
            downloadAndValidateAudio(
                url = desc.secondaryEffectRemoteUrl,
                destFile = studioFile(atm, "fx_secondary.ogg"),
                force = forceRefresh
            )
        }

        queryAllPackStatuses()
    }

    fun queryAllPackStatuses(): Map<AtmosphereType, AtmospherePackStatus> {
        soundAssetsManager.refreshCacheInventory()
        val cdnStatuses = soundAssetsManager.snapshot.value.assetsByAtmosphere
        val result = mutableMapOf<AtmosphereType, AtmospherePackStatus>()
        for ((atm, desc) in CATALOG) {
            val cdnStatus = cdnStatuses[atm]
            val oggSecondary = studioFile(atm, "loop_secondary.ogg")
            val oggSecondaryFx = studioFile(atm, "fx_secondary.ogg")
            val wavFiles = listOf(
                File(masteredWavDir, "${atm.id}_loop_primary.wav"),
                File(masteredWavDir, "${atmosphereFileId(atm)}_loop_secondary.wav"),
                File(masteredWavDir, "${atmosphereFileId(atm)}_fx_primary.wav"),
                File(masteredWavDir, "${atmosphereFileId(atm)}_fx_secondary.wav")
            )
            val studioReady = cdnStatus?.cacheState == SoundAssetCacheState.CACHED_CDN_320K_OGG
            val wavReady = wavFiles.count { isValidAudioFile(it) } == 4
            val extraOggCount = listOf(oggSecondary, oggSecondaryFx).count { isValidAudioFile(it) }
            val cdnCount = if (studioReady) 2 else 0

            result[atm] = AtmospherePackStatus(
                atmosphere = atm,
                packName = desc.packName,
                primaryLoopTitle = desc.primaryLoopTitle,
                secondaryLoopTitle = desc.secondaryLoopTitle,
                primaryEffectTitle = desc.primaryEffectTitle,
                secondaryEffectTitle = desc.secondaryEffectTitle,
                isStudioFieldPackReady = studioReady,
                isMasteredStereoWavReady = wavReady,
                cachedFileCount = cdnCount + extraOggCount + wavFiles.count { isValidAudioFile(it) },
                activeSourceBadge = when {
                    studioReady -> "320kbps OGG VORBIS CDN LOOP"
                    wavReady -> "44.1kHz BINAURAL STEREO MASTER"
                    else -> "READY TO DOWNLOAD"
                }
            )
        }
        return result
    }

    private fun atmosphereFileId(atm: AtmosphereType): String = atm.id

    private fun studioFile(atmosphere: AtmosphereType, suffix: String): File {
        return File(studioPackDir, "${atmosphere.id}_$suffix")
    }

    private fun isValidAudioFile(file: File): Boolean {
        if (!file.exists() || file.length() < 4096L) return false
        return try {
            val header = ByteArray(4)
            file.inputStream().use { it.read(header) }
            val magic = String(header, Charsets.US_ASCII)
            magic == "OggS" || magic == "RIFF" || magic.startsWith("ID3")
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadAndValidateAudio(url: String, destFile: File, force: Boolean): Boolean {
        if (!force && isValidAudioFile(destFile)) return true
        val tempFile = File(destFile.parentFile, "${destFile.name}.tmp")
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ZuneAmp-AtmosphereCollector/2.0")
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
            if (isValidAudioFile(tempFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
                true
            } else {
                tempFile.delete()
                false
            }
        } catch (e: Exception) {
            Log.d("AtmosphereSoundPack", "Offline or skipped remote sound pack fetch for $url: ${e.message}")
            tempFile.delete()
            false
        }
    }

    // =========================================================================
    // STUDIO-MASTERED 44.1 kHz 16-BIT BINAURAL STEREO WAV LOOP & EFFECT ENGINE
    // =========================================================================

    /**
     * Renders a seamless 44.1 kHz 16-bit 3D Binaural Surround `.wav` loop with a 1.5-second equal-power
     * cosine crossfade tail so loop wrap points are completely imperceptible.
     */
    private fun renderMasteredStereoLoopWav(
        atmosphere: AtmosphereType,
        isSecondaryLayer: Boolean,
        targetFile: File
    ) {
        // Use longer prime-ratio durations between Deck A (10.7s) and Deck B (8.3s) so dual decks never phase-lock
        val durationSeconds = if (isSecondaryLayer) 8.3f else 10.7f
        val crossfadeSeconds = 1.5f
        val totalFrames = (durationSeconds * SAMPLE_RATE).toInt()
        val crossfadeFrames = (crossfadeSeconds * SAMPLE_RATE).toInt()
        val rawFrames = totalFrames + crossfadeFrames

        val leftRaw = FloatArray(rawFrames)
        val rightRaw = FloatArray(rawFrames)

        synthesizeStereoAcousticSamples(
            atmosphere = atmosphere,
            isSecondaryLayer = isSecondaryLayer,
            isOneShotEffect = false,
            leftOut = leftRaw,
            rightOut = rightRaw,
            seed = if (isSecondaryLayer) 90210L + atmosphere.ordinal else 42019L + atmosphere.ordinal,
            effectVariantIndex = if (isSecondaryLayer) 1 else 0
        )

        // Apply equal-power cosine loop crossfade: blend last [crossfadeFrames] into first [crossfadeFrames]
        val finalLeft = FloatArray(totalFrames)
        val finalRight = FloatArray(totalFrames)
        for (i in 0 until totalFrames) {
            if (i < crossfadeFrames) {
                val t = i.toFloat() / crossfadeFrames.toFloat()
                val fadeIn = sin(t * PI * 0.5).toFloat()
                val fadeOut = cos(t * PI * 0.5).toFloat()
                val tailIdx = totalFrames + i
                finalLeft[i] = leftRaw[i] * fadeIn + leftRaw[tailIdx] * fadeOut
                finalRight[i] = rightRaw[i] * fadeIn + rightRaw[tailIdx] * fadeOut
            } else {
                finalLeft[i] = leftRaw[i]
                finalRight[i] = rightRaw[i]
            }
        }

        writeStereoWavFile(targetFile, finalLeft, finalRight, SAMPLE_RATE)
    }

    /**
     * Renders a studio-mastered 44.1 kHz 16-bit Stereo one-shot transition Foley `.wav` effect
     * with natural attack and warm acoustic decay tail.
     */
    private fun renderMasteredStereoEffectWav(
        atmosphere: AtmosphereType,
        isSecondaryVariant: Boolean,
        targetFile: File,
        effectVariantIndex: Int = if (isSecondaryVariant) 1 else 0
    ) {
        val durationSeconds = when (effectVariantIndex) {
            2 -> 3.6f
            1 -> 3.8f
            else -> 3.4f
        }
        val totalFrames = (durationSeconds * SAMPLE_RATE).toInt()
        val left = FloatArray(totalFrames)
        val right = FloatArray(totalFrames)

        synthesizeStereoAcousticSamples(
            atmosphere = atmosphere,
            isSecondaryLayer = isSecondaryVariant,
            isOneShotEffect = true,
            leftOut = left,
            rightOut = right,
            seed = (33399L + effectVariantIndex * 22157L) + atmosphere.ordinal,
            effectVariantIndex = effectVariantIndex
        )

        writeStereoWavFile(targetFile, left, right, SAMPLE_RATE)
    }

    /**
     * Multi-band physical & modal 3D binaural surround synthesis at 44.1 kHz.
     * Combines Paul Kellet 6-pole pink noise generators, 24 dB/oct warm acoustic filters,
     * State-Variable Filters (SVF), HRTF-inspired Interaural Time Difference (ITD) & contralateral
     * head-shadow filtering, 4-tap environment-tuned cross-coupled acoustic reflections, and
     * bass-anchored Mid-Side surround expansion for lifelike, enveloping soundscapes.
     */
    internal fun synthesizeStereoAcousticSamples(
        atmosphere: AtmosphereType,
        isSecondaryLayer: Boolean,
        isOneShotEffect: Boolean,
        leftOut: FloatArray,
        rightOut: FloatArray,
        seed: Long,
        effectVariantIndex: Int = if (isSecondaryLayer) 1 else 0
    ) {
        val rng = Random(seed)
        val frames = leftOut.size
        val sr = SAMPLE_RATE.toFloat()

        // Paul Kellet Pink Noise state for Left and Right channels
        var lB0 = 0f; var lB1 = 0f; var lB2 = 0f; var lB3 = 0f; var lB4 = 0f; var lB5 = 0f; var lB6 = 0f
        var rB0 = 0f; var rB1 = 0f; var rB2 = 0f; var rB3 = 0f; var rB4 = 0f; var rB5 = 0f; var rB6 = 0f

        // 4-pole cascaded warm lowpass states (Left & Right)
        var lpL1 = 0f; var lpL2 = 0f; var lpL3 = 0f; var lpL4 = 0f
        var lpR1 = 0f; var lpR2 = 0f; var lpR3 = 0f; var lpR4 = 0f

        // State-Variable Filter (SVF) states for resonant sweeps (Ocean surf / Forest leaf formants / Sap sizzle / Foam)
        var svfLowL = 0f; var svfBandL = 0f
        var svfLowR = 0f; var svfBandR = 0f

        // Secondary crisp texture filter (rain eaves splatter / pebble foam backwash)
        var hiTexLpL = 0f; var hiTexLpR = 0f

        // Modal resonator states (up to 6 simultaneous pitched droplets / wood fracture cavities / twigs)
        val resFreq = FloatArray(6)
        val resChirp = FloatArray(6)
        val resAmp = FloatArray(6)
        val resDecay = FloatArray(6)
        val resPhase = FloatArray(6)
        val resPan = FloatArray(6)
        val resBurstTicks = IntArray(6)

        // Rain independent L/R gust envelopes for enveloping moving squalls
        var rainGustWalkL = 0.90f
        var rainGustWalkR = 0.88f

        // Beach rolling surf & backwash state
        var prevSwellL = 0.5f
        var prevSwellR = 0.5f
        var foamEnvL = 0f
        var foamEnvR = 0f

        // Fireplace stochastic buoyancy turbulence, flame flutter, resin sizzle, log-thud & crackle-cluster state
        var fireTurbulenceWalkL = 0.78f
        var fireTurbulenceWalkR = 0.76f
        var fireSizzleEnvL = 0f
        var fireSizzleEnvR = 0f
        var fireSizzleTargetL = 0f
        var fireSizzleTargetR = 0f
        var fireClusterRemaining = 0
        var fireClusterCountdownSamples = 0
        var fireClusterPan = 0f
        var logThudAmp = 0f
        var logThudPhase = 0.0
        var logThudFreq = 95.0

        // Night Forest 8-voice depth-stratified binaural cricket & katydid ensemble
        val numCricketVoices = 8
        val cricketBaseFreq = floatArrayOf(2890f, 3120f, 4240f, 4480f, 3010f, 4630f, 3680f, 4050f)
        val cricketPan = floatArrayOf(-0.88f, 0.84f, -0.56f, 0.52f, -0.24f, 0.72f, -0.74f, 0.34f)
        val cricketDistanceGain = floatArrayOf(0.92f, 0.86f, 0.56f, 0.50f, 0.70f, 0.44f, 0.38f, 0.62f)
        val cricketAirBright = floatArrayOf(1.0f, 0.95f, 0.68f, 0.62f, 0.82f, 0.52f, 0.45f, 0.76f)
        val cricketPhase = DoubleArray(numCricketVoices) { rng.nextDouble() * 2.0 * PI }
        val cricketSamplesUntilNextChirp = IntArray(numCricketVoices) { v ->
            ((0.03f + v * 0.09f + rng.nextFloat() * 0.20f) * sr).toInt()
        }
        val cricketActiveSyllablesLeft = IntArray(numCricketVoices)
        val cricketSyllableSampleIndex = IntArray(numCricketVoices)
        val cricketSyllableDurationSamples = IntArray(numCricketVoices) { (0.018f * sr).toInt() }
        val cricketGapDurationSamples = IntArray(numCricketVoices) { (0.014f * sr).toInt() }
        var forestGustWalkL = 0.65f
        var forestGustWalkR = 0.65f

        // =========================================================================
        // TRUE BINAURAL ITD (INTERAURAL TIME DIFFERENCE) + HEAD-SHADOW SPATIAL BUS
        // Physical head width ~17.5cm => up to ~0.66ms (~29 samples @ 44.1kHz) delay
        // to the contralateral ear plus ~2.2kHz pinna/head acoustic shadow damping.
        // =========================================================================
        val itdMask = 63
        val itdFarL = FloatArray(64)
        val itdFarR = FloatArray(64)
        var itdIdx = 0
        var headShadowL = 0f
        var headShadowR = 0f
        val headShadowAlpha = 0.27f

        // =========================================================================
        // 4-TAP CROSS-COUPLED ACOUSTIC EARLY REFLECTIONS & SURROUND SPACE MATRIX
        // =========================================================================
        val refBufLen = (0.36f * SAMPLE_RATE).toInt().coerceAtLeast(1024)
        val refRingL = FloatArray(refBufLen)
        val refRingR = FloatArray(refBufLen)
        var refWriteIdx = 0
        var refLpL = 0f
        var refLpR = 0f

        val (refTap1Ms, refTap2Ms, refTap3Ms, refTap4Ms) = when (atmosphere) {
            AtmosphereType.RAINING -> listOf(19f, 37f, 67f, 113f)               // Canopy & patio surround
            AtmosphereType.BEACH_SIDE -> listOf(29f, 61f, 109f, 173f)           // Open coastal horizon
            AtmosphereType.MIDNIGHT_VINYL -> listOf(13f, 27f, 49f, 83f)         // Warm late-night listening lounge
            AtmosphereType.FIREPLACE -> listOf(11f, 23f, 41f, 71f)              // Cozy stone hearth alcove
            AtmosphereType.NIGHT_FOREST -> listOf(47f, 97f, 167f, 283f)         // Deep pine clearing & tree-line
            AtmosphereType.CORIOLIS_SPICE_STORM -> listOf(31f, 73f, 139f, 229f) // Shield-Wall canyon & open erg
            AtmosphereType.SIETCH_WATER_CAVERN -> listOf(53f, 113f, 197f, 317f) // Vast subterranean basalt water vault
            AtmosphereType.THUMPER_SHAI_HULUD -> listOf(37f, 83f, 151f, 251f)   // Deep desert dune basin propagation
            AtmosphereType.ORNITHOPTER_COCKPIT -> listOf(9f, 17f, 29f, 47f)     // Armored plasteel cockpit cabin
            AtmosphereType.NONE -> listOf(15f, 30f, 45f, 60f)
        }
        val refTap1 = ((refTap1Ms / 1000f) * SAMPLE_RATE).toInt().coerceIn(1, refBufLen - 1)
        val refTap2 = ((refTap2Ms / 1000f) * SAMPLE_RATE).toInt().coerceIn(1, refBufLen - 1)
        val refTap3 = ((refTap3Ms / 1000f) * SAMPLE_RATE).toInt().coerceIn(1, refBufLen - 1)
        val refTap4 = ((refTap4Ms / 1000f) * SAMPLE_RATE).toInt().coerceIn(1, refBufLen - 1)

        val refWetGain = when (atmosphere) {
            AtmosphereType.RAINING -> 0.25f
            AtmosphereType.BEACH_SIDE -> 0.23f
            AtmosphereType.MIDNIGHT_VINYL -> 0.18f
            AtmosphereType.FIREPLACE -> 0.26f
            AtmosphereType.NIGHT_FOREST -> 0.31f
            AtmosphereType.CORIOLIS_SPICE_STORM -> 0.27f
            AtmosphereType.SIETCH_WATER_CAVERN -> 0.38f
            AtmosphereType.THUMPER_SHAI_HULUD -> 0.28f
            AtmosphereType.ORNITHOPTER_COCKPIT -> 0.22f
            AtmosphereType.NONE -> 0f
        }
        val refFeedback = when (atmosphere) {
            AtmosphereType.RAINING -> 0.26f
            AtmosphereType.BEACH_SIDE -> 0.24f
            AtmosphereType.MIDNIGHT_VINYL -> 0.16f
            AtmosphereType.FIREPLACE -> 0.22f
            AtmosphereType.NIGHT_FOREST -> 0.30f
            AtmosphereType.CORIOLIS_SPICE_STORM -> 0.27f
            AtmosphereType.SIETCH_WATER_CAVERN -> 0.36f
            AtmosphereType.THUMPER_SHAI_HULUD -> 0.29f
            AtmosphereType.ORNITHOPTER_COCKPIT -> 0.20f
            AtmosphereType.NONE -> 0f
        }
        val refDampAlpha = when (atmosphere) {
            AtmosphereType.RAINING -> 0.38f
            AtmosphereType.BEACH_SIDE -> 0.30f
            AtmosphereType.MIDNIGHT_VINYL -> 0.52f
            AtmosphereType.FIREPLACE -> 0.46f
            AtmosphereType.NIGHT_FOREST -> 0.34f
            AtmosphereType.CORIOLIS_SPICE_STORM -> 0.33f
            AtmosphereType.SIETCH_WATER_CAVERN -> 0.28f
            AtmosphereType.THUMPER_SHAI_HULUD -> 0.32f
            AtmosphereType.ORNITHOPTER_COCKPIT -> 0.44f
            AtmosphereType.NONE -> 0.35f
        }

        // Bass-anchored Mid-Side surround crossover (~130 Hz)
        val bassAlpha = 0.0185f
        var bassLpL = 0f
        var bassLpR = 0f

        var subPhaseL = 0.0
        var subPhaseR = 0.35

        for (i in 0 until frames) {
            val tSec = i.toFloat() / sr
            val normProgress = i.toFloat() / frames.toFloat()

            // Generate independent Paul Kellet Pink Noise for Left & Right
            val wL = rng.nextFloat() * 2f - 1f
            lB0 = 0.99886f * lB0 + wL * 0.0555179f
            lB1 = 0.99332f * lB1 + wL * 0.0750759f
            lB2 = 0.96900f * lB2 + wL * 0.1538520f
            lB3 = 0.86650f * lB3 + wL * 0.3104856f
            lB4 = 0.55000f * lB4 + wL * 0.5329522f
            lB5 = -0.7616f * lB5 - wL * 0.0168980f
            val pinkL = (lB0 + lB1 + lB2 + lB3 + lB4 + lB5 + lB6 + wL * 0.5362f) * 0.042f
            lB6 = wL * 0.115926f

            val wR = rng.nextFloat() * 2f - 1f
            rB0 = 0.99886f * rB0 + wR * 0.0555179f
            rB1 = 0.99332f * rB1 + wR * 0.0750759f
            rB2 = 0.96900f * rB2 + wR * 0.1538520f
            rB3 = 0.86650f * rB3 + wR * 0.3104856f
            rB4 = 0.55000f * rB4 + wR * 0.5329522f
            rB5 = -0.7616f * rB5 - wR * 0.0168980f
            val pinkR = (rB0 + rB1 + rB2 + rB3 + rB4 + rB5 + rB6 + wR * 0.5362f) * 0.042f
            rB6 = wR * 0.115926f

            var outL = 0f
            var outR = 0f
            var extraReflectL = 0f
            var extraReflectR = 0f

            when (atmosphere) {
                AtmosphereType.RAINING -> {
                    if (!isOneShotEffect) {
                        // Independent L/R moving rain squall swells so rain breathes around the listener
                        rainGustWalkL = (rainGustWalkL + (rng.nextFloat() - 0.5f) * 0.0022f).coerceIn(0.68f, 1.22f)
                        rainGustWalkR = (rainGustWalkR + (rng.nextFloat() - 0.5f) * 0.0022f).coerceIn(0.68f, 1.22f)
                        val gustModL = (0.86f + 0.16f * sin(tSec * 0.58f + sin(tSec * 0.27f))) * rainGustWalkL
                        val gustModR = (0.86f + 0.16f * sin(tSec * 0.53f + 1.15f + cos(tSec * 0.23f))) * rainGustWalkR

                        val alphaL = ((if (isSecondaryLayer) 0.092f else 0.145f) * gustModL).coerceIn(0.05f, 0.24f)
                        val alphaR = ((if (isSecondaryLayer) 0.092f else 0.145f) * gustModR).coerceIn(0.05f, 0.24f)
                        lpL1 += alphaL * (pinkL - lpL1); lpL2 += alphaL * (lpL1 - lpL2)
                        lpL3 += alphaL * (lpL2 - lpL3); lpL4 += alphaL * (lpL3 - lpL4)
                        lpR1 += alphaR * (pinkR - lpR1); lpR2 += alphaR * (lpR1 - lpR2)
                        lpR3 += alphaR * (lpR2 - lpR3); lpR4 += alphaR * (lpR3 - lpR4)

                        // Dual-zone rainfall: wide misty foliage sheet + close crisp eaves patter
                        val rainBedL = (lpL2 - lpL4) * 1.62f + lpL4 * 0.34f
                        val rainBedR = (lpR2 - lpR4) * 1.62f + lpR4 * 0.34f
                        hiTexLpL += 0.32f * ((wL * 0.08f) - hiTexLpL)
                        hiTexLpR += 0.32f * ((wR * 0.08f) - hiTexLpR)
                        val closePatterL = (hiTexLpL - lpL1 * 0.5f) * (if (isSecondaryLayer) 0.42f else 0.26f) * gustModL
                        val closePatterR = (hiTexLpR - lpR1 * 0.5f) * (if (isSecondaryLayer) 0.42f else 0.26f) * gustModR

                        // Subtle distant atmospheric storm-pressure warmth (44-52 Hz)
                        subPhaseL += (2.0 * PI * (46.0 + 3.0 * sin(tSec * 0.21))) / sr
                        subPhaseR += (2.0 * PI * (49.0 + 3.0 * cos(tSec * 0.19))) / sr
                        val pressureL = sin(subPhaseL).toFloat() * 0.022f * rainGustWalkL
                        val pressureR = sin(subPhaseR).toFloat() * 0.022f * rainGustWalkR

                        outL += rainBedL + closePatterL + pressureL
                        outR += rainBedR + closePatterR + pressureR

                        // Spawn binaural ITD Minnaert water droplets (close eaves drips & surrounding leaf taps)
                        val dropProb = if (isSecondaryLayer) 0.0018f else 0.0011f
                        if (rng.nextFloat() < dropProb) {
                            val slot = rng.nextInt(6)
                            resFreq[slot] = 720f + rng.nextFloat() * 1480f
                            resChirp[slot] = 0.016f + rng.nextFloat() * 0.030f
                            resAmp[slot] = 0.068f + rng.nextFloat() * 0.088f
                            resDecay[slot] = 0.9945f + rng.nextFloat() * 0.0025f
                            resPhase[slot] = 0f
                            resPan[slot] = rng.nextFloat() * 1.92f - 0.96f
                            resBurstTicks[slot] = (0.0003f * sr).toInt().coerceAtLeast(1)
                        }

                        for (s in 0 until 6) {
                            if (resAmp[s] > 0.0005f) {
                                resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                                resFreq[s] += resChirp[s]
                                val splashClick = if (resBurstTicks[s] > 0) {
                                    resBurstTicks[s]--
                                    (wL - lpL2) * resAmp[s] * 0.65f
                                } else 0f
                                val dropSig = sin(resPhase[s]) * resAmp[s] + splashClick
                                resAmp[s] *= resDecay[s]

                                // True binaural ITD + contralateral head-shadow routing
                                val p = resPan[s].coerceIn(-0.98f, 0.98f)
                                val absP = kotlin.math.abs(p)
                                val itdDelay = (absP * 28f).toInt().coerceIn(0, 30)
                                val delaySlot = (itdIdx + itdDelay) and itdMask
                                if (p < 0f) {
                                    outL += dropSig * (0.58f + 0.42f * absP)
                                    itdFarR[delaySlot] += dropSig * ((1f - absP * 0.56f) * 0.62f)
                                } else {
                                    outR += dropSig * (0.58f + 0.42f * absP)
                                    itdFarL[delaySlot] += dropSig * ((1f - absP * 0.56f) * 0.62f)
                                }
                            }
                        }
                    } else {
                        // One-Shot Thunderclap / Rolling Canyon Thunder / Storm Squall Variants
                        val decayRate = when (effectVariantIndex) {
                            2 -> 2.6f
                            1 -> 2.0f
                            else -> 2.9f
                        }
                        val env = exp(-normProgress * decayRate)
                        val staccatoMod = if (effectVariantIndex == 2) {
                            0.75f + 0.45f * sin(tSec * 15.0f + sin(tSec * 6.2f))
                        } else {
                            1f + 0.55f * sin(tSec * 9.5f + sin(tSec * 3.7f))
                        }
                        val rumbleBurst = staccatoMod * env
                        val alpha = if (effectVariantIndex == 1) 0.018f else 0.028f
                        lpL1 += alpha * (pinkL - lpL1); lpL2 += alpha * (lpL1 - lpL2)
                        lpL3 += alpha * (lpL2 - lpL3); lpL4 += alpha * (lpL3 - lpL4)
                        lpR1 += alpha * (pinkR - lpR1); lpR2 += alpha * (lpR1 - lpR2)
                        lpR3 += alpha * (lpR2 - lpR3); lpR4 += alpha * (lpR3 - lpR4)

                        val subFreq = when (effectVariantIndex) {
                            2 -> 48.0
                            1 -> 42.0
                            else -> 52.0
                        }
                        subPhaseL += 2.0 * PI * (subFreq - 14.0 * normProgress) / sr
                        subPhaseR += 2.0 * PI * (subFreq * 1.03 - 14.0 * normProgress) / sr
                        val subL = sin(subPhaseL).toFloat() * 0.44f * env
                        val subR = sin(subPhaseR).toFloat() * 0.44f * env

                        // Thunder travels across the sky from left to right (or right to left)
                        val skySweep = sin(normProgress * PI * 0.85).toFloat() * (if (effectVariantIndex == 1) -0.35f else 0.35f)
                        outL = ((lpL3 * 2.4f * rumbleBurst) + subL) * (1f - skySweep)
                        outR = ((lpR3 * 2.4f * rumbleBurst) + subR) * (1f + skySweep)
                        extraReflectL = outL * 0.45f
                        extraReflectR = outR * 0.45f
                    }
                }

                AtmosphereType.BEACH_SIDE -> {
                    // Wide Coastal Stereo Surf with Shoreline Wave-Crest Sweep, Sub-Swell & Receding Pebble Foam
                    val cycleHz = when {
                        isOneShotEffect && effectVariantIndex == 2 -> 0.24f
                        isOneShotEffect -> 0.30f
                        isSecondaryLayer -> 0.145f
                        else -> 0.118f
                    }
                    // Asymmetric wave profile: sharper breaking crest, longer gentle undertow recession
                    val phaseL = 2.0 * PI * cycleHz * tSec + 0.32 * sin(tSec * 0.41)
                    val phaseR = 2.0 * PI * cycleHz * (tSec - 0.62f) + 0.32 * cos(tSec * 0.37)
                    val rawSwellL = (sin(phaseL).toFloat() * 0.5f + 0.5f)
                    val rawSwellR = (sin(phaseR).toFloat() * 0.5f + 0.5f)
                    val swellL = rawSwellL * (0.65f + 0.35f * rawSwellL)
                    val swellR = rawSwellR * (0.65f + 0.35f * rawSwellR)
                    val env = if (isOneShotEffect) sin(normProgress * PI).toFloat() else 1f

                    // Detect wave recession to trigger crisp receding pebble/shingle backwash fizz
                    val recedingL = if (swellL < prevSwellL && swellL > 0.22f) (prevSwellL - swellL) * 420f else 0f
                    val recedingR = if (swellR < prevSwellR && swellR > 0.22f) (prevSwellR - swellR) * 420f else 0f
                    prevSwellL = swellL
                    prevSwellR = swellR
                    foamEnvL = (foamEnvL * 0.9994f + recedingL.coerceIn(0f, 0.008f)).coerceIn(0f, 0.85f)
                    foamEnvR = (foamEnvR * 0.9994f + recedingR.coerceIn(0f, 0.008f)).coerceIn(0f, 0.85f)

                    val cutoffHzL = 90f + 560f * (swellL * swellL)
                    val cutoffHzR = 90f + 560f * (swellR * swellR)
                    val fL = (2f * sin(PI.toFloat() * cutoffHzL / sr)).coerceIn(0.008f, 0.30f)
                    val fR = (2f * sin(PI.toFloat() * cutoffHzR / sr)).coerceIn(0.008f, 0.30f)
                    val q = 0.70f

                    svfLowL += fL * svfBandL
                    val highL = pinkL - svfLowL - q * svfBandL
                    svfBandL += fL * highL

                    svfLowR += fR * svfBandR
                    val highR = pinkR - svfLowR - q * svfBandR
                    svfBandR += fR * highR

                    // Deep ocean sub-swell warmth
                    lpL1 += 0.016f * (pinkL - lpL1); lpL2 += 0.016f * (lpL1 - lpL2)
                    lpR1 += 0.016f * (pinkR - lpR1); lpR2 += 0.016f * (lpR1 - lpR2)

                    // Crisp high-frequency foam / shingle backwash shimmer
                    hiTexLpL += 0.26f * ((wL * 0.09f) - hiTexLpL)
                    hiTexLpR += 0.26f * ((wR * 0.09f) - hiTexLpR)
                    val foamFizzL = (hiTexLpL - svfLowL * 0.6f) * (foamEnvL * 0.82f + swellL * swellL * 0.28f) * env
                    val foamFizzR = (hiTexLpR - svfLowR * 0.6f) * (foamEnvR * 0.82f + swellR * swellR * 0.28f) * env

                    val waveGainL = (0.24f + 0.78f * swellL) * env
                    val waveGainR = (0.24f + 0.78f * swellR) * env
                    outL = (svfLowL * 0.76f + svfBandL * 0.40f + lpL2 * 0.55f) * waveGainL * 1.32f + foamFizzL
                    outR = (svfLowR * 0.76f + svfBandR * 0.40f + lpR2 * 0.55f) * waveGainR * 1.32f + foamFizzR

                    // Occasional binaural surf spray / shoreline pebble splashes during crest
                    if (!isOneShotEffect && rng.nextFloat() < (0.00025f + 0.00055f * (swellL + swellR) * 0.5f)) {
                        val slot = rng.nextInt(4)
                        resFreq[slot] = 950f + rng.nextFloat() * 1400f
                        resChirp[slot] = 0.012f
                        resAmp[slot] = 0.032f + rng.nextFloat() * 0.042f
                        resDecay[slot] = 0.992f
                        resPhase[slot] = 0f
                        resPan[slot] = rng.nextFloat() * 1.85f - 0.925f
                    }
                    for (s in 0 until 4) {
                        if (resAmp[s] > 0.0004f) {
                            resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                            val spray = (sin(resPhase[s]) * 0.45f + (wL * 0.14f)) * resAmp[s]
                            resAmp[s] *= resDecay[s]
                            val p = resPan[s].coerceIn(-0.98f, 0.98f)
                            val absP = kotlin.math.abs(p)
                            val delaySlot = (itdIdx + (absP * 26f).toInt().coerceIn(0, 30)) and itdMask
                            if (p < 0f) {
                                outL += spray * (0.58f + 0.42f * absP)
                                itdFarR[delaySlot] += spray * ((1f - absP * 0.55f) * 0.60f)
                            } else {
                                outR += spray * (0.58f + 0.42f * absP)
                                itdFarL[delaySlot] += spray * ((1f - absP * 0.55f) * 0.60f)
                            }
                        }
                    }
                }

                AtmosphereType.FIREPLACE -> {
                    // =========================================================================
                    // REALISTIC 3D STONE-HEARTH WOOD COMBUSTION & BINAURAL CRACKLE PHYSICS:
                    // 1. Non-periodic Brownian turbulent convection draft + flame flutter
                    // 2. Intermittent sap/resin steam sizzle pockets (1.2-4.6 kHz bandpass)
                    // 3. Binaural ITD clustered wood fiber fracture snaps + cavity body
                    // 4. Deep hardwood log-settle thuds & stone-alcove early reflections
                    // =========================================================================
                    fireTurbulenceWalkL = (fireTurbulenceWalkL + (rng.nextFloat() - 0.5f) * 0.0042f)
                        .coerceIn(0.42f, 1.24f)
                    fireTurbulenceWalkR = (fireTurbulenceWalkR + (rng.nextFloat() - 0.5f) * 0.0042f)
                        .coerceIn(0.42f, 1.24f)
                    val flameFlutterL = 0.88f + 0.18f * sin(tSec * 4.1f + sin(tSec * 1.7f))
                    val flameFlutterR = 0.88f + 0.18f * sin(tSec * 3.7f + 0.9f + cos(tSec * 1.5f))

                    val draftAlphaL = (0.015f + 0.016f * fireTurbulenceWalkL).coerceIn(0.012f, 0.038f)
                    val draftAlphaR = (0.015f + 0.016f * fireTurbulenceWalkR).coerceIn(0.012f, 0.038f)
                    lpL1 += draftAlphaL * (pinkL - lpL1); lpL2 += draftAlphaL * (lpL1 - lpL2)
                    lpL3 += draftAlphaL * (lpL2 - lpL3); lpL4 += draftAlphaL * (lpL3 - lpL4)
                    lpR1 += draftAlphaR * (pinkR - lpR1); lpR2 += draftAlphaR * (lpR1 - lpR2)
                    lpR3 += draftAlphaR * (lpR2 - lpR3); lpR4 += draftAlphaR * (lpR3 - lpR4)

                    val env = if (isOneShotEffect) {
                        when (effectVariantIndex) {
                            1 -> sin(normProgress * PI).toFloat() * 0.85f + exp(-normProgress * 1.8f) * 0.45f
                            else -> exp(-normProgress * 1.9f)
                        }
                    } else 1f

                    // Layer 1: Warm turbulent hearth draft & dancing flame flutter
                    val draftBoost = if (isOneShotEffect && effectVariantIndex == 1) 1.55f else 1.15f
                    outL += (lpL3 * 1.48f + (lpL2 - lpL4) * 0.88f) * fireTurbulenceWalkL * flameFlutterL * draftBoost * env
                    outR += (lpR3 * 1.48f + (lpR2 - lpR4) * 0.88f) * fireTurbulenceWalkR * flameFlutterR * draftBoost * env

                    // Layer 2: Escaping sap & moisture steam sizzle (band-passed 1.4-3.8 kHz pockets)
                    if (rng.nextFloat() < 0.00048f) {
                        fireSizzleTargetL = (0.18f + rng.nextFloat() * 0.35f) * env
                    } else {
                        fireSizzleTargetL *= 0.9993f
                    }
                    if (rng.nextFloat() < 0.00048f) {
                        fireSizzleTargetR = (0.18f + rng.nextFloat() * 0.35f) * env
                    } else {
                        fireSizzleTargetR *= 0.9993f
                    }
                    fireSizzleEnvL += 0.003f * (fireSizzleTargetL - fireSizzleEnvL)
                    fireSizzleEnvR += 0.003f * (fireSizzleTargetR - fireSizzleEnvR)

                    val sizzleF = 0.24f // ~1.8 kHz SVF center
                    svfLowL += sizzleF * svfBandL
                    val sizHighL = (pinkL - lpL1) - svfLowL - 0.55f * svfBandL
                    svfBandL += sizzleF * sizHighL

                    svfLowR += sizzleF * svfBandR
                    val sizHighR = (pinkR - lpR1) - svfLowR - 0.55f * svfBandR
                    svfBandR += sizzleF * sizHighR

                    outL += svfBandL * fireSizzleEnvL * 0.74f
                    outR += svfBandR * fireSizzleEnvR * 0.74f

                    // Layer 3: Hardwood log-settle thuds (on transition effects or rare secondary bed shifts)
                    val triggerLogSettle = if (isOneShotEffect && effectVariantIndex == 0) {
                        i == (0.08f * sr).toInt() || i == (0.34f * sr).toInt()
                    } else {
                        isSecondaryLayer && rng.nextFloat() < 0.000018f
                    }
                    if (triggerLogSettle) {
                        logThudAmp = (0.34f + rng.nextFloat() * 0.14f) * env
                        logThudFreq = 86.0 + rng.nextDouble() * 28.0
                        logThudPhase = 0.0
                        fireClusterRemaining = 5 + rng.nextInt(5)
                        fireClusterCountdownSamples = (0.008f * sr).toInt()
                        fireClusterPan = rng.nextFloat() * 1.3f - 0.65f
                    }
                    if (logThudAmp > 0.0004f) {
                        logThudPhase += (2.0 * PI * logThudFreq) / sr
                        logThudFreq = (logThudFreq * 0.9994).coerceAtLeast(42.0)
                        val thudSig = sin(logThudPhase).toFloat() * logThudAmp
                        logThudAmp *= 0.9968f
                        outL += thudSig * 0.84f
                        outR += thudSig * 0.80f
                    }

                    // Layer 4: Stochastic wood-fiber fracture crackle clusters with true Binaural ITD
                    val baseSnapProb = when {
                        isOneShotEffect && effectVariantIndex == 0 -> 0.0038f
                        isOneShotEffect && effectVariantIndex == 2 -> 0.0044f
                        isOneShotEffect -> 0.0028f
                        isSecondaryLayer -> 0.00080f
                        else -> 0.00130f
                    }

                    var shouldSpawnSnap = false
                    var spawnPan = 0f
                    if (fireClusterRemaining > 0) {
                        fireClusterCountdownSamples--
                        if (fireClusterCountdownSamples <= 0) {
                            shouldSpawnSnap = true
                            fireClusterRemaining--
                            fireClusterCountdownSamples = ((0.011f + rng.nextFloat() * 0.038f) * sr).toInt()
                            spawnPan = (fireClusterPan + (rng.nextFloat() * 0.42f - 0.21f)).coerceIn(-0.92f, 0.92f)
                        }
                    } else if (rng.nextFloat() < baseSnapProb) {
                        shouldSpawnSnap = true
                        spawnPan = rng.nextFloat() * 1.76f - 0.88f
                        if (rng.nextFloat() < 0.48f) {
                            fireClusterRemaining = 1 + rng.nextInt(3)
                            fireClusterCountdownSamples = ((0.009f + rng.nextFloat() * 0.032f) * sr).toInt()
                            fireClusterPan = spawnPan
                        }
                    }

                    if (shouldSpawnSnap) {
                        val slot = rng.nextInt(6)
                        resFreq[slot] = 280f + rng.nextFloat() * 920f
                        resChirp[slot] = -(0.12f + rng.nextFloat() * 0.25f)
                        resAmp[slot] = (0.16f + rng.nextFloat() * 0.25f) * env
                        resDecay[slot] = 0.976f + rng.nextFloat() * 0.011f
                        resPhase[slot] = 0f
                        resPan[slot] = spawnPan
                        resBurstTicks[slot] = (0.0005f * sr).toInt() + rng.nextInt((0.0010f * sr).toInt().coerceAtLeast(1))
                    }

                    for (s in 0 until 6) {
                        if (resAmp[s] > 0.0006f) {
                            resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                            resFreq[s] = (resFreq[s] + resChirp[s]).coerceAtLeast(140f)
                            val cavityBody = (sin(resPhase[s]) +
                                0.48f * sin(resPhase[s] * 1.58f) +
                                0.26f * sin(resPhase[s] * 2.33f)) * resAmp[s]
                            val fractureImpulse = if (resBurstTicks[s] > 0) {
                                resBurstTicks[s]--
                                val highCrack = (wL - lpL1) * 0.85f + (if (resBurstTicks[s] % 2 == 0) 0.55f else -0.45f)
                                highCrack * resAmp[s] * 1.65f
                            } else 0f

                            val totalSnap = cavityBody * 0.68f + fractureImpulse
                            resAmp[s] *= resDecay[s]

                            val p = resPan[s].coerceIn(-0.98f, 0.98f)
                            val absP = kotlin.math.abs(p)
                            val delaySlot = (itdIdx + (absP * 28f).toInt().coerceIn(0, 30)) and itdMask
                            if (p < 0f) {
                                outL += totalSnap * (0.58f + 0.42f * absP)
                                itdFarR[delaySlot] += totalSnap * ((1f - absP * 0.54f) * 0.64f)
                            } else {
                                outR += totalSnap * (0.58f + 0.42f * absP)
                                itdFarL[delaySlot] += totalSnap * ((1f - absP * 0.54f) * 0.64f)
                            }
                        }
                    }
                }

                AtmosphereType.NIGHT_FOREST -> {
                    // =========================================================================
                    // REALISTIC 3D NOCTURNAL WOODLAND & 8-VOICE BINAURAL CRICKET ENSEMBLE:
                    // 1. 3D panning pine-canopy wind swells (low woodland air + swept leaf SVF)
                    // 2. 8-Voice depth-stratified binaural cricket/katydid chorus with ITD & air damping
                    // 3. Dry twig / forest floor leaf micro-rustles with binaural ITD
                    // 4. Barred/Tawny Owl vocal tract call with 4-tap deep woodland reflections
                    // =========================================================================
                    forestGustWalkL = (forestGustWalkL + (rng.nextFloat() - 0.5f) * 0.0022f)
                        .coerceIn(0.35f, 1.18f)
                    forestGustWalkR = (forestGustWalkR + (rng.nextFloat() - 0.5f) * 0.0022f)
                        .coerceIn(0.35f, 1.18f)

                    val canopyDriftL = 0.84f + 0.24f * sin(tSec * 0.31f)
                    val canopyDriftR = 0.84f + 0.24f * sin(tSec * 0.31f + 1.85f)

                    val breezeAlpha = if (isOneShotEffect && effectVariantIndex == 0) 0.036f else 0.024f
                    lpL1 += breezeAlpha * (pinkL - lpL1); lpL2 += breezeAlpha * (lpL1 - lpL2)
                    lpL3 += breezeAlpha * (lpL2 - lpL3)
                    lpR1 += breezeAlpha * (pinkR - lpR1); lpR2 += breezeAlpha * (lpR1 - lpR2)
                    lpR3 += breezeAlpha * (lpR2 - lpR3)

                    val env = if (isOneShotEffect) sin(normProgress * PI).toFloat() else 1f

                    // Swept deciduous/pine foliage rustle formant (360 - 1,450 Hz)
                    val leafCutoffL = 360f + 800f * (forestGustWalkL * forestGustWalkL).coerceIn(0.1f, 1.4f)
                    val leafCutoffR = 360f + 800f * (forestGustWalkR * forestGustWalkR).coerceIn(0.1f, 1.4f)
                    val fLeafL = (2f * sin(PI.toFloat() * leafCutoffL / sr)).coerceIn(0.015f, 0.22f)
                    val fLeafR = (2f * sin(PI.toFloat() * leafCutoffR / sr)).coerceIn(0.015f, 0.22f)

                    svfLowL += fLeafL * svfBandL
                    val leafHighL = pinkL - svfLowL - 0.65f * svfBandL
                    svfBandL += fLeafL * leafHighL

                    svfLowR += fLeafR * svfBandR
                    val leafHighR = pinkR - svfLowR - 0.65f * svfBandR
                    svfBandR += fLeafR * leafHighR

                    val gustBoost = if (isOneShotEffect && effectVariantIndex == 0) 1.65f else 1.0f
                    outL += (lpL3 * 1.14f + svfBandL * 0.50f) * forestGustWalkL * canopyDriftL * gustBoost * env
                    outR += (lpR3 * 1.14f + svfBandR * 0.50f) * forestGustWalkR * canopyDriftR * gustBoost * env

                    // 8-Voice Depth-Stratified Binaural Cricket & Katydid Chorus (with ITD & air absorption)
                    for (v in 0 until numCricketVoices) {
                        if (cricketActiveSyllablesLeft[v] > 0) {
                            val sylIdx = cricketSyllableSampleIndex[v]
                            val sylDur = cricketSyllableDurationSamples[v]
                            val totalPeriod = sylDur + cricketGapDurationSamples[v]
                            if (sylIdx < sylDur) {
                                val sylProg = sylIdx.toFloat() / sylDur.toFloat()
                                val sylWindow = sin(sylProg * PI).toFloat()
                                val toothFm = 18f * sin(sylProg * 2f * PI.toFloat() * 7f)
                                val instFreq = cricketBaseFreq[v] - 58f * sylProg + toothFm
                                cricketPhase[v] += (2.0 * PI * instFreq) / sr
                                // Air absorption reduces upper harmonics on distant insects for realistic 3D depth
                                val bright = cricketAirBright[v]
                                val rawChirp = (sin(cricketPhase[v]).toFloat() +
                                    (0.24f * bright) * sin(cricketPhase[v] * 2.0).toFloat() +
                                    (0.07f * bright * bright) * sin(cricketPhase[v] * 3.0).toFloat())
                                val amp = rawChirp * sylWindow * cricketDistanceGain[v] * 0.030f * env
                                val p = cricketPan[v].coerceIn(-0.98f, 0.98f)
                                val absP = kotlin.math.abs(p)
                                val delaySlot = (itdIdx + (absP * 28f).toInt().coerceIn(0, 30)) and itdMask
                                if (p < 0f) {
                                    outL += amp * (0.58f + 0.42f * absP)
                                    itdFarR[delaySlot] += amp * ((1f - absP * 0.58f) * 0.62f)
                                } else {
                                    outR += amp * (0.58f + 0.42f * absP)
                                    itdFarL[delaySlot] += amp * ((1f - absP * 0.58f) * 0.62f)
                                }
                            }
                            cricketSyllableSampleIndex[v]++
                            if (cricketSyllableSampleIndex[v] >= totalPeriod) {
                                cricketSyllableSampleIndex[v] = 0
                                cricketActiveSyllablesLeft[v]--
                                if (cricketActiveSyllablesLeft[v] <= 0) {
                                    cricketSamplesUntilNextChirp[v] = ((0.18f + rng.nextFloat() * 0.48f) * sr).toInt()
                                }
                            }
                        } else {
                            cricketSamplesUntilNextChirp[v]--
                            if (cricketSamplesUntilNextChirp[v] <= 0) {
                                cricketActiveSyllablesLeft[v] = 3 + rng.nextInt(3)
                                cricketSyllableSampleIndex[v] = 0
                                cricketSyllableDurationSamples[v] = ((0.015f + rng.nextFloat() * 0.008f) * sr).toInt()
                                cricketGapDurationSamples[v] = ((0.011f + rng.nextFloat() * 0.007f) * sr).toInt()
                            }
                        }
                    }

                    // Occasional subtle dry leaf / twig rustles on the woodland floor with binaural ITD
                    if (rng.nextFloat() < (if (isOneShotEffect) 0.0012f else 0.00040f)) {
                        val slot = rng.nextInt(4)
                        resFreq[slot] = 1450f + rng.nextFloat() * 1850f
                        resChirp[slot] = -0.08f
                        resAmp[slot] = (0.040f + rng.nextFloat() * 0.048f) * env
                        resDecay[slot] = 0.986f
                        resPhase[slot] = 0f
                        resPan[slot] = rng.nextFloat() * 1.88f - 0.94f
                    }
                    for (s in 0 until 4) {
                        if (resAmp[s] > 0.0004f) {
                            resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                            val rustleGrain = (sin(resPhase[s]) * 0.5f + (wL - lpL2) * 0.5f) * resAmp[s]
                            resAmp[s] *= resDecay[s]
                            val p = resPan[s].coerceIn(-0.98f, 0.98f)
                            val absP = kotlin.math.abs(p)
                            val delaySlot = (itdIdx + (absP * 27f).toInt().coerceIn(0, 30)) and itdMask
                            if (p < 0f) {
                                outL += rustleGrain * (0.58f + 0.42f * absP)
                                itdFarR[delaySlot] += rustleGrain * ((1f - absP * 0.56f) * 0.62f)
                            } else {
                                outR += rustleGrain * (0.58f + 0.42f * absP)
                                itdFarL[delaySlot] += rustleGrain * ((1f - absP * 0.56f) * 0.62f)
                            }
                        }
                    }

                    // Authentic Barred/Tawny Owl Call with syrinx vibrato, breath chiff & spatial canopy echo
                    if (isOneShotEffect || isSecondaryLayer) {
                        val (owlWindow, phrasePitchOffset) = when {
                            tSec in 0.45f..1.15f -> {
                                val p = (tSec - 0.45f) / 0.70f
                                sin(p * PI).toFloat() to (14f * sin(p * PI).toFloat() - 8f * p)
                            }
                            tSec in 1.32f..1.72f -> {
                                val p = (tSec - 1.32f) / 0.40f
                                (sin(p * PI).toFloat() * 0.78f) to (18f * sin(p * PI).toFloat())
                            }
                            tSec in 1.88f..2.92f -> {
                                val p = (tSec - 1.88f) / 1.04f
                                (sin(p * PI).toFloat() * 0.92f) to (10f * sin(p * PI * 0.7).toFloat() - 26f * p * p)
                            }
                            else -> 0f to 0f
                        }
                        if (owlWindow > 0.001f) {
                            val vibrato = 4.2 * sin(2.0 * PI * 5.4 * tSec)
                            val baseOwlHz = if (effectVariantIndex == 2) 388.0 else 416.0
                            val owlFreq = baseOwlHz + phrasePitchOffset + vibrato
                            subPhaseL += (2.0 * PI * owlFreq) / sr
                            val breathChiff = svfBandL * 0.18f
                            val dryOwl = ((sin(subPhaseL).toFloat() +
                                0.19f * sin(subPhaseL * 2.0).toFloat()) * 0.072f + breathChiff) * owlWindow
                            val owlDelaySlot = (itdIdx + 18) and itdMask
                            outR += dryOwl * 0.86f
                            itdFarL[owlDelaySlot] += dryOwl * 0.44f
                            extraReflectL = dryOwl * 0.78f
                            extraReflectR = dryOwl * 0.56f
                        }
                    }
                }

                AtmosphereType.CORIOLIS_SPICE_STORM -> {
                    // =========================================================================
                    // DUNEAMP 3D BINAURAL: CORIOLIS SPICE STORM
                    // 1. Howling desert canyon wind shear (dual asynchronous swept SVF formants)
                    // 2. High-velocity silica grain & spice dust shimmer
                    // 3. Binaural ITD triboelectric sand-static arcs & quartz grain ticks
                    // =========================================================================
                    rainGustWalkL = (rainGustWalkL + (rng.nextFloat() - 0.5f) * 0.0032f).coerceIn(0.45f, 1.35f)
                    rainGustWalkR = (rainGustWalkR + (rng.nextFloat() - 0.5f) * 0.0032f).coerceIn(0.45f, 1.35f)
                    val galeModL = (0.78f + 0.34f * sin(tSec * 0.44f + sin(tSec * 0.19f))) * rainGustWalkL
                    val galeModR = (0.78f + 0.34f * sin(tSec * 0.39f + 1.42f + cos(tSec * 0.21f))) * rainGustWalkR
                    val env = if (isOneShotEffect) {
                        sin(normProgress * PI).toFloat() * 0.75f + exp(-normProgress * 1.9f) * 0.55f
                    } else 1f

                    // Swept canyon wind resonant formants (180 - 920 Hz)
                    val windCutL = (190f + 540f * galeModL).coerceIn(140f, 1250f)
                    val windCutR = (190f + 540f * galeModR).coerceIn(140f, 1250f)
                    val fWindL = (2f * sin(PI.toFloat() * windCutL / sr)).coerceIn(0.012f, 0.26f)
                    val fWindR = (2f * sin(PI.toFloat() * windCutR / sr)).coerceIn(0.012f, 0.26f)
                    val qWind = if (isOneShotEffect) 0.52f else 0.64f

                    svfLowL += fWindL * svfBandL
                    val highL = pinkL - svfLowL - qWind * svfBandL
                    svfBandL += fWindL * highL

                    svfLowR += fWindR * svfBandR
                    val highR = pinkR - svfLowR - qWind * svfBandR
                    svfBandR += fWindR * highR

                    // Deep desert pressure sub-rumble (52-64 Hz)
                    lpL1 += 0.022f * (pinkL - lpL1); lpL2 += 0.022f * (lpL1 - lpL2)
                    lpR1 += 0.022f * (pinkR - lpR1); lpR2 += 0.022f * (lpR1 - lpR2)

                    // Crystalline airborne spice/silica grain hiss
                    hiTexLpL += 0.34f * ((wL * 0.085f) - hiTexLpL)
                    hiTexLpR += 0.34f * ((wR * 0.085f) - hiTexLpR)
                    val silicaShearL = (hiTexLpL - svfLowL * 0.45f) * (0.28f + 0.32f * galeModL) * env
                    val silicaShearR = (hiTexLpR - svfLowR * 0.45f) * (0.28f + 0.32f * galeModR) * env

                    val galeGain = if (isOneShotEffect) 1.55f else 1.18f
                    outL += (svfBandL * 0.88f + svfLowL * 0.52f + lpL2 * 0.62f) * galeModL * galeGain * env + silicaShearL
                    outR += (svfBandR * 0.88f + svfLowR * 0.52f + lpR2 * 0.62f) * galeModR * galeGain * env + silicaShearR

                    // Triboelectric sand-static sparks & quartz grain impacts with binaural ITD
                    val staticProb = when {
                        isOneShotEffect && effectVariantIndex == 1 -> 0.0036f
                        isOneShotEffect -> 0.0024f
                        isSecondaryLayer -> 0.0014f
                        else -> 0.00085f
                    }
                    if (rng.nextFloat() < staticProb) {
                        val slot = rng.nextInt(6)
                        resFreq[slot] = 1650f + rng.nextFloat() * 2600f
                        resChirp[slot] = -(0.22f + rng.nextFloat() * 0.35f)
                        resAmp[slot] = (0.095f + rng.nextFloat() * 0.145f) * env
                        resDecay[slot] = 0.981f + rng.nextFloat() * 0.010f
                        resPhase[slot] = 0f
                        resPan[slot] = rng.nextFloat() * 1.92f - 0.96f
                        resBurstTicks[slot] = (0.0004f * sr).toInt().coerceAtLeast(1)
                    }
                    for (s in 0 until 6) {
                        if (resAmp[s] > 0.0005f) {
                            resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                            resFreq[s] = (resFreq[s] + resChirp[s]).coerceAtLeast(420f)
                            val arcSnap = if (resBurstTicks[s] > 0) {
                                resBurstTicks[s]--
                                (wL - lpL1) * resAmp[s] * 1.45f
                            } else 0f
                            val grainSig = (sin(resPhase[s]) * 0.72f + 0.28f * sin(resPhase[s] * 2.4f)) * resAmp[s] + arcSnap
                            resAmp[s] *= resDecay[s]
                            val p = resPan[s].coerceIn(-0.98f, 0.98f)
                            val absP = kotlin.math.abs(p)
                            val delaySlot = (itdIdx + (absP * 28f).toInt().coerceIn(0, 30)) and itdMask
                            if (p < 0f) {
                                outL += grainSig * (0.58f + 0.42f * absP)
                                itdFarR[delaySlot] += grainSig * ((1f - absP * 0.55f) * 0.64f)
                            } else {
                                outR += grainSig * (0.58f + 0.42f * absP)
                                itdFarL[delaySlot] += grainSig * ((1f - absP * 0.55f) * 0.64f)
                            }
                        }
                    }
                }

                AtmosphereType.SIETCH_WATER_CAVERN -> {
                    // =========================================================================
                    // DUNEAMP 3D BINAURAL: SIETCH WATER CAVERN
                    // 1. Subterranean basalt vault water resonance & gentle qanat current
                    // 2. Windtrap moisture-condenser harmonic hum (64 Hz & 128 Hz warm cavern air)
                    // 3. High-Q Binaural ITD Minnaert sacred water droplets echoing across cistern walls
                    // =========================================================================
                    val env = if (isOneShotEffect) sin(normProgress * PI).toFloat() else 1f
                    val cavernFlowL = 0.80f + 0.22f * sin(tSec * 0.29f)
                    val cavernFlowR = 0.80f + 0.22f * sin(tSec * 0.27f + 1.55f)

                    // Underground qanat water flow (warm 24dB/oct filtered stream)
                    val alpha = if (isSecondaryLayer) 0.048f else 0.036f
                    lpL1 += alpha * (pinkL - lpL1); lpL2 += alpha * (lpL1 - lpL2)
                    lpL3 += alpha * (lpL2 - lpL3); lpL4 += alpha * (lpL3 - lpL4)
                    lpR1 += alpha * (pinkR - lpR1); lpR2 += alpha * (lpR1 - lpR2)
                    lpR3 += alpha * (lpR2 - lpR3); lpR4 += alpha * (lpR3 - lpR4)

                    // Windtrap condenser fundamental & octave harmonic (64 Hz / 128 Hz)
                    subPhaseL += (2.0 * PI * (64.0 + 0.8 * sin(tSec * 0.24))) / sr
                    subPhaseR += (2.0 * PI * (64.2 + 0.8 * cos(tSec * 0.22))) / sr
                    val windtrapHumL = (sin(subPhaseL).toFloat() * 0.045f + sin(subPhaseL * 2.0).toFloat() * 0.018f) * env
                    val windtrapHumR = (sin(subPhaseR).toFloat() * 0.045f + sin(subPhaseR * 2.0).toFloat() * 0.018f) * env

                    outL += ((lpL2 - lpL4) * 1.38f + lpL4 * 0.45f) * cavernFlowL * env + windtrapHumL
                    outR += ((lpR2 - lpR4) * 1.38f + lpR4 * 0.45f) * cavernFlowR * env + windtrapHumR

                    // Binaural ITD sacred cistern water droplets with upward Minnaert bubble chirp
                    val dropProb = when {
                        isOneShotEffect -> 0.0028f
                        isSecondaryLayer -> 0.0014f
                        else -> 0.00095f
                    }
                    if (rng.nextFloat() < dropProb) {
                        val slot = rng.nextInt(6)
                        resFreq[slot] = 540f + rng.nextFloat() * 1320f
                        resChirp[slot] = 0.022f + rng.nextFloat() * 0.036f
                        resAmp[slot] = (0.092f + rng.nextFloat() * 0.115f) * env
                        resDecay[slot] = 0.9962f + rng.nextFloat() * 0.0018f
                        resPhase[slot] = 0f
                        resPan[slot] = rng.nextFloat() * 1.90f - 0.95f
                        resBurstTicks[slot] = (0.0004f * sr).toInt().coerceAtLeast(1)
                    }
                    for (s in 0 until 6) {
                        if (resAmp[s] > 0.0005f) {
                            resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                            resFreq[s] += resChirp[s]
                            val plungeTransient = if (resBurstTicks[s] > 0) {
                                resBurstTicks[s]--
                                (wL - lpL2) * resAmp[s] * 0.55f
                            } else 0f
                            val dropTone = (sin(resPhase[s]) + 0.24f * sin(resPhase[s] * 2.0f)) * resAmp[s] + plungeTransient
                            resAmp[s] *= resDecay[s]

                            val p = resPan[s].coerceIn(-0.98f, 0.98f)
                            val absP = kotlin.math.abs(p)
                            val delaySlot = (itdIdx + (absP * 28f).toInt().coerceIn(0, 30)) and itdMask
                            if (p < 0f) {
                                outL += dropTone * (0.58f + 0.42f * absP)
                                itdFarR[delaySlot] += dropTone * ((1f - absP * 0.52f) * 0.68f)
                            } else {
                                outR += dropTone * (0.58f + 0.42f * absP)
                                itdFarL[delaySlot] += dropTone * ((1f - absP * 0.52f) * 0.68f)
                            }
                            extraReflectL += dropTone * 0.42f
                            extraReflectR += dropTone * 0.42f
                        }
                    }
                }

                AtmosphereType.THUMPER_SHAI_HULUD -> {
                    // =========================================================================
                    // DUNEAMP 3D BINAURAL: THUMPER & SHAI-HULUD
                    // 1. Rhythmic Fremen clockwork thumper piston impact (~1.35s cycle: spring click + 52Hz stake thud)
                    // 2. Deep 32-38 Hz Shai-Hulud sub-bass seismic sandworm tremor
                    // 3. Cascading dune slip-face sand avalanche hiss & static sparks
                    // =========================================================================
                    val env = if (isOneShotEffect) {
                        sin(normProgress * PI).toFloat() * 0.70f + exp(-normProgress * 1.4f) * 0.55f
                    } else 1f

                    // Trigger rhythmic Fremen thumper spike every ~1.34s (or at 0.12s, 1.38s, 2.64s in one-shot)
                    val thumperPeriodSamples = (1.34f * sr).toInt().coerceAtLeast(1)
                    val cyclePos = i % thumperPeriodSamples
                    if (cyclePos == (0.08f * sr).toInt()) {
                        logThudAmp = (if (isOneShotEffect) 0.46f else 0.34f) * env
                        logThudFreq = 68.0
                        logThudPhase = 0.0
                        // Mechanical clockwork latch click immediately preceding the thud
                        val slot = 0
                        resFreq[slot] = 1180f
                        resChirp[slot] = -0.35f
                        resAmp[slot] = 0.15f * env
                        resDecay[slot] = 0.972f
                        resPhase[slot] = 0f
                        resPan[slot] = if ((i / thumperPeriodSamples) % 2 == 0) -0.22f else 0.22f
                        resBurstTicks[slot] = (0.0008f * sr).toInt().coerceAtLeast(1)
                    }
                    if (logThudAmp > 0.0004f) {
                        logThudPhase += (2.0 * PI * logThudFreq) / sr
                        logThudFreq = (logThudFreq * 0.99935).coerceAtLeast(31.0)
                        val thumperSig = (sin(logThudPhase).toFloat() + 0.32f * sin(logThudPhase * 2.0).toFloat()) * logThudAmp
                        logThudAmp *= 0.9974f
                        outL += thumperSig * 0.88f
                        outR += thumperSig * 0.86f
                        extraReflectL += thumperSig * 0.45f
                        extraReflectR += thumperSig * 0.45f
                    }

                    // 32-38 Hz Shai-Hulud seismic sandworm ground tremor & shifting sand bed
                    val wormSwell = 0.55f + 0.45f * sin(tSec * 0.48f + sin(tSec * 0.21f))
                    subPhaseL += (2.0 * PI * (33.5 + 3.5 * wormSwell)) / sr
                    subPhaseR += (2.0 * PI * (34.2 + 3.5 * wormSwell)) / sr
                    val seismicL = sin(subPhaseL).toFloat() * 0.095f * wormSwell * env
                    val seismicR = sin(subPhaseR).toFloat() * 0.095f * wormSwell * env

                    // Cascading dune slip-face sand avalanche (swept SVF 140 - 680 Hz)
                    val sandCut = 150f + 460f * wormSwell
                    val fSand = (2f * sin(PI.toFloat() * sandCut / sr)).coerceIn(0.010f, 0.22f)
                    svfLowL += fSand * svfBandL
                    svfBandL += fSand * (pinkL - svfLowL - 0.68f * svfBandL)
                    svfLowR += fSand * svfBandR
                    svfBandR += fSand * (pinkR - svfLowR - 0.68f * svfBandR)

                    outL += (svfLowL * 0.86f + svfBandL * 0.54f) * (0.65f + 0.55f * wormSwell) * env + seismicL
                    outR += (svfLowR * 0.86f + svfBandR * 0.54f) * (0.65f + 0.55f * wormSwell) * env + seismicR

                    for (s in 0 until 4) {
                        if (resAmp[s] > 0.0005f) {
                            resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                            resFreq[s] = (resFreq[s] + resChirp[s]).coerceAtLeast(220f)
                            val latchClick = if (resBurstTicks[s] > 0) {
                                resBurstTicks[s]--
                                (wL * 0.8f) * resAmp[s]
                            } else 0f
                            val sig = sin(resPhase[s]) * resAmp[s] + latchClick
                            resAmp[s] *= resDecay[s]
                            val p = resPan[s].coerceIn(-0.98f, 0.98f)
                            val absP = kotlin.math.abs(p)
                            val delaySlot = (itdIdx + (absP * 26f).toInt().coerceIn(0, 30)) and itdMask
                            if (p < 0f) {
                                outL += sig * (0.58f + 0.42f * absP)
                                itdFarR[delaySlot] += sig * 0.52f
                            } else {
                                outR += sig * (0.58f + 0.42f * absP)
                                itdFarL[delaySlot] += sig * 0.52f
                            }
                        }
                    }
                }

                AtmosphereType.ORNITHOPTER_COCKPIT -> {
                    // =========================================================================
                    // DUNEAMP 3D BINAURAL: ORNITHOPTER COCKPIT
                    // 1. Articulated dragonfly wing-beat harmonic pulse (19.5 Hz aerodynamic flutter)
                    // 2. Phase-locked Holtzman field generator drone (98 Hz fundamental + 147 Hz fifth)
                    // 3. Armored plasteel canopy wind shear & subtle rangefinder telemetry lock pings
                    // =========================================================================
                    val env = if (isOneShotEffect) {
                        sin(normProgress * PI).toFloat() * 0.80f + exp(-normProgress * 1.6f) * 0.40f
                    } else 1f

                    // Articulated ornithopter wing-beat modulation (~19.5 Hz in cruise, ~26 Hz during one-shot maneuver)
                    val wingRateHz = if (isOneShotEffect) 24.5f - 5.0f * normProgress else if (isSecondaryLayer) 20.2f else 18.8f
                    val wingPulseL = 0.56f + 0.44f * sin(2.0 * PI * wingRateHz * tSec).toFloat()
                    val wingPulseR = 0.56f + 0.44f * sin(2.0 * PI * wingRateHz * tSec + 0.42).toFloat()

                    // Canopy aerodynamic airflow filtered by wing-beat pressure pulses
                    val alphaL = (0.022f + 0.032f * wingPulseL).coerceIn(0.015f, 0.075f)
                    val alphaR = (0.022f + 0.032f * wingPulseR).coerceIn(0.015f, 0.075f)
                    lpL1 += alphaL * (pinkL - lpL1); lpL2 += alphaL * (lpL1 - lpL2); lpL3 += alphaL * (lpL2 - lpL3)
                    lpR1 += alphaR * (pinkR - lpR1); lpR2 += alphaR * (lpR1 - lpR2); lpR3 += alphaR * (lpR2 - lpR3)

                    // Holtzman suspensor field harmonic drone (98 Hz & 147 Hz warm cabin resonance)
                    subPhaseL += (2.0 * PI * (98.0 + 0.6 * sin(tSec * 0.55))) / sr
                    subPhaseR += (2.0 * PI * (98.3 + 0.6 * cos(tSec * 0.51))) / sr
                    val holtzmanL = (sin(subPhaseL).toFloat() * 0.038f + sin(subPhaseL * 1.5).toFloat() * 0.022f) * (0.75f + 0.25f * wingPulseL) * env
                    val holtzmanR = (sin(subPhaseR).toFloat() * 0.038f + sin(subPhaseR * 1.5).toFloat() * 0.022f) * (0.75f + 0.25f * wingPulseR) * env

                    outL += (lpL2 * 1.32f + (lpL1 - lpL3) * 0.78f) * wingPulseL * env + holtzmanL
                    outR += (lpR2 * 1.32f + (lpR1 - lpR3) * 0.78f) * wingPulseR * env + holtzmanR

                    // Subtle Imperial avionics rangefinder telemetry lock ping / silica canopy tick
                    val pingProb = if (isOneShotEffect) 0.0014f else 0.00032f
                    if (rng.nextFloat() < pingProb) {
                        val slot = rng.nextInt(4)
                        resFreq[slot] = if (rng.nextBoolean()) 1320f else 1760f
                        resChirp[slot] = 0f
                        resAmp[slot] = (0.042f + rng.nextFloat() * 0.038f) * env
                        resDecay[slot] = 0.9965f
                        resPhase[slot] = 0f
                        resPan[slot] = rng.nextFloat() * 1.6f - 0.8f
                    }
                    for (s in 0 until 4) {
                        if (resAmp[s] > 0.0004f) {
                            resPhase[s] += (2f * PI.toFloat() * resFreq[s]) / sr
                            val pingTone = sin(resPhase[s]) * resAmp[s]
                            resAmp[s] *= resDecay[s]
                            val p = resPan[s].coerceIn(-0.98f, 0.98f)
                            val absP = kotlin.math.abs(p)
                            val delaySlot = (itdIdx + (absP * 24f).toInt().coerceIn(0, 30)) and itdMask
                            if (p < 0f) {
                                outL += pingTone * (0.58f + 0.42f * absP)
                                itdFarR[delaySlot] += pingTone * 0.48f
                            } else {
                                outR += pingTone * (0.58f + 0.42f * absP)
                                itdFarL[delaySlot] += pingTone * 0.48f
                            }
                        }
                    }
                }

                AtmosphereType.MIDNIGHT_VINYL -> {
                    // Live generative engine handles Midnight Vinyl; gentle warm room bed fallback
                    lpL1 += 0.025f * (pinkL - lpL1)
                    lpR1 += 0.025f * (pinkR - lpR1)
                    val sway = 0.85f + 0.15f * sin(tSec * 2f * PI.toFloat() * 0.555f)
                    outL += lpL1 * 0.24f * sway
                    outR += lpR1 * 0.24f * sway
                }

                AtmosphereType.NONE -> {
                    outL = 0f
                    outR = 0f
                }
            }

            // Pull delayed contralateral ear signal & apply pinna/head-shadow low-pass filter
            val rawFarL = itdFarL[itdIdx]
            val rawFarR = itdFarR[itdIdx]
            itdFarL[itdIdx] = 0f
            itdFarR[itdIdx] = 0f
            itdIdx = (itdIdx + 1) and itdMask

            headShadowL += headShadowAlpha * (rawFarL - headShadowL)
            headShadowR += headShadowAlpha * (rawFarR - headShadowR)
            val binauralL = outL + headShadowL
            val binauralR = outR + headShadowR

            // 4-Tap cross-coupled acoustic early reflections & velvet surround tail
            val idx1 = (refWriteIdx - refTap1 + refBufLen) % refBufLen
            val idx2 = (refWriteIdx - refTap2 + refBufLen) % refBufLen
            val idx3 = (refWriteIdx - refTap3 + refBufLen) % refBufLen
            val idx4 = (refWriteIdx - refTap4 + refBufLen) % refBufLen

            val earlyL = refRingL[idx1] * 0.42f + refRingR[idx2] * 0.30f - refRingL[idx3] * 0.18f + refRingR[idx4] * 0.14f
            val earlyR = refRingR[idx1] * 0.42f + refRingL[idx2] * 0.30f - refRingR[idx3] * 0.18f + refRingL[idx4] * 0.14f
            refLpL += refDampAlpha * (earlyL - refLpL)
            refLpR += refDampAlpha * (earlyR - refLpR)

            refRingL[refWriteIdx] = (binauralL * 0.65f + extraReflectL + refLpR * refFeedback).coerceIn(-1.5f, 1.5f)
            refRingR[refWriteIdx] = (binauralR * 0.65f + extraReflectR + refLpL * refFeedback).coerceIn(-1.5f, 1.5f)
            refWriteIdx = (refWriteIdx + 1) % refBufLen

            val stageL = binauralL + refLpL * refWetGain
            val stageR = binauralR + refLpR * refWetGain

            // Bass-anchored Mid-Side (M/S) Surround Width Expansion:
            // Keeps <130 Hz warmth/thunder/surf grounded while wrapping mid/high detail 360° around the listener
            bassLpL += bassAlpha * (stageL - bassLpL)
            bassLpR += bassAlpha * (stageR - bassLpR)
            val hiL = stageL - bassLpL
            val hiR = stageR - bassLpR

            val midLow = 0.5f * (bassLpL + bassLpR)
            val sideLow = 0.5f * (bassLpL - bassLpR) * 0.72f
            val midHi = 0.5f * (hiL + hiR) * 0.88f
            val sideHi = 0.5f * (hiL - hiR) * 1.44f

            val surroundL = (midLow + sideLow) + (midHi + sideHi)
            val surroundR = (midLow - sideLow) + (midHi - sideHi)

            // Warm analog tape-style soft saturation (tanh) to guarantee zero harsh digital clipping
            leftOut[i] = tanh(surroundL * 1.32f).coerceIn(-0.98f, 0.98f)
            rightOut[i] = tanh(surroundR * 1.32f).coerceIn(-0.98f, 0.98f)
        }
    }

    private fun writeStereoWavFile(
        targetFile: File,
        leftChannel: FloatArray,
        rightChannel: FloatArray,
        sampleRate: Int
    ) {
        val numFrames = leftChannel.size
        val numChannels = 2
        val bitsPerSample = 16
        val byteRate = sampleRate * numChannels * (bitsPerSample / 8)
        val blockAlign = (numChannels * (bitsPerSample / 8)).toShort()
        val dataSize = numFrames * numChannels * (bitsPerSample / 8)
        val totalChunkSize = 36 + dataSize

        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        runCatching {
            targetFile.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(tempFile), 65536).use { bos ->
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray(Charsets.US_ASCII))
                header.putInt(totalChunkSize)
                header.put("WAVE".toByteArray(Charsets.US_ASCII))
                header.put("fmt ".toByteArray(Charsets.US_ASCII))
                header.putInt(16) // PCM chunk size
                header.putShort(1) // PCM format = 1
                header.putShort(numChannels.toShort())
                header.putInt(sampleRate)
                header.putInt(byteRate)
                header.putShort(blockAlign)
                header.putShort(bitsPerSample.toShort())
                header.put("data".toByteArray(Charsets.US_ASCII))
                header.putInt(dataSize)
                bos.write(header.array())

                val frameBuf = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until numFrames) {
                    if (frameBuf.remaining() < 4) {
                        bos.write(frameBuf.array(), 0, frameBuf.position())
                        frameBuf.clear()
                    }
                    val sL = (leftChannel[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    val sR = (rightChannel[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    frameBuf.putShort(sL)
                    frameBuf.putShort(sR)
                }
                if (frameBuf.position() > 0) {
                    bos.write(frameBuf.array(), 0, frameBuf.position())
                }
                bos.flush()
            }
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }
    }
}
