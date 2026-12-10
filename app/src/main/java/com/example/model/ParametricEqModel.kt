package com.example.model

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Biquad filter topology for an individual Parametric Equalizer (PEQ) band.
 */
enum class PeqFilterType(val shortCode: String, val displayName: String) {
    LOW_SHELF("LS", "Low Shelf"),
    PEAKING("PK", "Peaking"),
    HIGH_SHELF("HS", "High Shelf"),
    HIGH_PASS("HP", "High Pass"),
    LOW_PASS("LP", "Low Pass");

    companion object {
        fun fromCode(code: String): PeqFilterType {
            return entries.find { it.shortCode.equals(code, ignoreCase = true) || it.name.equals(code, ignoreCase = true) }
                ?: PEAKING
        }
    }
}

/**
 * Single configurable band in the 8-band Graphical Parametric Equalizer.
 */
@Immutable
data class PeqBand(
    val id: Int,
    val frequencyHz: Float,
    val gainDb: Float,
    val qFactor: Float = 1.4f,
    val filterType: PeqFilterType = PeqFilterType.PEAKING,
    val enabled: Boolean = true
) {
    fun clamped(): PeqBand = copy(
        frequencyHz = frequencyHz.coerceIn(MIN_FREQ_HZ, MAX_FREQ_HZ),
        gainDb = gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB),
        qFactor = qFactor.coerceIn(MIN_Q, MAX_Q)
    )

    companion object {
        const val MIN_FREQ_HZ = 20f
        const val MAX_FREQ_HZ = 20_000f
        const val MIN_GAIN_DB = -12f
        const val MAX_GAIN_DB = 12f
        const val MIN_Q = 0.30f
        const val MAX_Q = 10.0f
    }
}

/**
 * Named audiophile Parametric EQ preset definition.
 */
@Immutable
data class PeqPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val bands: List<PeqBand>,
    val preampDb: Float = 0f
)

/**
 * Complete Parametric Equalizer (PEQ) configuration persisted in [PlaybackSettings].
 */
@Immutable
data class ParametricEqConfig(
    val enabled: Boolean = false,
    val preampDb: Float = 0.0f,
    val autoPreamp: Boolean = true,
    val activePresetId: String = "flat",
    val bands: List<PeqBand> = defaultPeqBands()
) {
    /**
     * Evaluates the maximum positive boost (in dB) of the composite EQ curve across the audible
     * 20 Hz .. 20 kHz spectrum and returns the anti-clipping preamp compensation when [autoPreamp]
     * is enabled, or [preampDb] directly otherwise.
     */
    fun computeEffectivePreampDb(sampleRateHz: Double = 48_000.0): Float {
        val basePreamp = preampDb.coerceIn(-12f, 6f)
        if (!autoPreamp) return basePreamp
        val peakBoostDb = PeqMath.estimatePeakGainDb(bands, sampleRateHz)
        val autoComp = if (peakBoostDb > 0.1f) -peakBoostDb else 0f
        return minOf(basePreamp, autoComp).coerceIn(-15f, 6f)
    }

    /**
     * Compact serialization format for SharedPreferences persistence:
     * `enabled|preamp|autoPreamp|presetId|id:freq:gain:q:type:en;...`
     */
    fun serialize(): String {
        val bandStr = bands.joinToString(";") { b ->
            val c = b.clamped()
            "${c.id}:${c.frequencyHz}:${c.gainDb}:${c.qFactor}:${c.filterType.shortCode}:${if (c.enabled) 1 else 0}"
        }
        return "${if (enabled) 1 else 0}|${preampDb.coerceIn(-12f, 6f)}|${if (autoPreamp) 1 else 0}|$activePresetId|$bandStr"
    }

    companion object {
        fun defaultPeqBands(): List<PeqBand> = listOf(
            PeqBand(0, 32f, 0f, 0.71f, PeqFilterType.LOW_SHELF, true),
            PeqBand(1, 64f, 0f, 1.20f, PeqFilterType.PEAKING, true),
            PeqBand(2, 125f, 0f, 1.40f, PeqFilterType.PEAKING, true),
            PeqBand(3, 250f, 0f, 1.40f, PeqFilterType.PEAKING, true),
            PeqBand(4, 1000f, 0f, 1.40f, PeqFilterType.PEAKING, true),
            PeqBand(5, 3200f, 0f, 1.40f, PeqFilterType.PEAKING, true),
            PeqBand(6, 8000f, 0f, 1.40f, PeqFilterType.PEAKING, true),
            PeqBand(7, 16000f, 0f, 0.71f, PeqFilterType.HIGH_SHELF, true)
        )

        val PRESETS: List<PeqPreset> = listOf(
            PeqPreset(
                id = "flat",
                name = "Flat",
                subtitle = "0.0 dB neutral reference",
                bands = defaultPeqBands()
            ),
            PeqPreset(
                id = "harman",
                name = "Harman",
                subtitle = "Warm sub-bass + crisp pinna clarity",
                bands = listOf(
                    PeqBand(0, 38f, 3.8f, 0.71f, PeqFilterType.LOW_SHELF, true),
                    PeqBand(1, 80f, 2.2f, 1.10f, PeqFilterType.PEAKING, true),
                    PeqBand(2, 200f, -1.4f, 1.20f, PeqFilterType.PEAKING, true),
                    PeqBand(3, 500f, 0.0f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(4, 1500f, 0.8f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(5, 3000f, 2.6f, 1.50f, PeqFilterType.PEAKING, true),
                    PeqBand(6, 6500f, -0.8f, 2.20f, PeqFilterType.PEAKING, true),
                    PeqBand(7, 12000f, 1.5f, 0.71f, PeqFilterType.HIGH_SHELF, true)
                )
            ),
            PeqPreset(
                id = "warm_analog",
                name = "Warm Analog",
                subtitle = "Velvet Zune low-end & smooth highs",
                bands = listOf(
                    PeqBand(0, 40f, 3.2f, 0.71f, PeqFilterType.LOW_SHELF, true),
                    PeqBand(1, 90f, 2.4f, 1.10f, PeqFilterType.PEAKING, true),
                    PeqBand(2, 220f, 1.6f, 1.30f, PeqFilterType.PEAKING, true),
                    PeqBand(3, 600f, 0.4f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(4, 1600f, -0.4f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(5, 3800f, -1.3f, 1.50f, PeqFilterType.PEAKING, true),
                    PeqBand(6, 8500f, -1.6f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(7, 14000f, -1.2f, 0.71f, PeqFilterType.HIGH_SHELF, true)
                )
            ),
            PeqPreset(
                id = "vocal_presence",
                name = "Vocal Focus",
                subtitle = "Forward vocals & acoustic detail",
                bands = listOf(
                    PeqBand(0, 35f, -1.2f, 0.71f, PeqFilterType.LOW_SHELF, true),
                    PeqBand(1, 90f, -0.6f, 1.20f, PeqFilterType.PEAKING, true),
                    PeqBand(2, 240f, -1.0f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(3, 650f, 1.2f, 1.30f, PeqFilterType.PEAKING, true),
                    PeqBand(4, 1400f, 2.8f, 1.35f, PeqFilterType.PEAKING, true),
                    PeqBand(5, 3200f, 3.2f, 1.50f, PeqFilterType.PEAKING, true),
                    PeqBand(6, 7500f, 0.8f, 1.80f, PeqFilterType.PEAKING, true),
                    PeqBand(7, 14000f, 1.2f, 0.71f, PeqFilterType.HIGH_SHELF, true)
                )
            ),
            PeqPreset(
                id = "deep_sub",
                name = "Deep Sub",
                subtitle = "Controlled tactile sub-bass impact",
                bands = listOf(
                    PeqBand(0, 42f, 6.0f, 0.71f, PeqFilterType.LOW_SHELF, true),
                    PeqBand(1, 82f, 2.6f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(2, 180f, -1.5f, 1.50f, PeqFilterType.PEAKING, true),
                    PeqBand(3, 450f, -0.4f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(4, 1200f, 0.2f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(5, 3400f, 1.2f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(6, 8500f, 1.6f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(7, 15000f, 1.8f, 0.71f, PeqFilterType.HIGH_SHELF, true)
                )
            ),
            PeqPreset(
                id = "acoustic_jazz",
                name = "Acoustic & Jazz",
                subtitle = "Natural timbre & airy room shimmer",
                bands = listOf(
                    PeqBand(0, 36f, 1.4f, 0.71f, PeqFilterType.LOW_SHELF, true),
                    PeqBand(1, 75f, 1.8f, 1.20f, PeqFilterType.PEAKING, true),
                    PeqBand(2, 180f, 0.8f, 1.30f, PeqFilterType.PEAKING, true),
                    PeqBand(3, 500f, 0.4f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(4, 1500f, 1.2f, 1.30f, PeqFilterType.PEAKING, true),
                    PeqBand(5, 3600f, 1.6f, 1.60f, PeqFilterType.PEAKING, true),
                    PeqBand(6, 9000f, 2.0f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(7, 15000f, 2.4f, 0.71f, PeqFilterType.HIGH_SHELF, true)
                )
            ),
            PeqPreset(
                id = "electronic",
                name = "Electronic",
                subtitle = "V-curve punch & sparkling treble",
                bands = listOf(
                    PeqBand(0, 38f, 4.8f, 0.71f, PeqFilterType.LOW_SHELF, true),
                    PeqBand(1, 72f, 3.2f, 1.30f, PeqFilterType.PEAKING, true),
                    PeqBand(2, 220f, -1.8f, 1.30f, PeqFilterType.PEAKING, true),
                    PeqBand(3, 600f, -1.2f, 1.20f, PeqFilterType.PEAKING, true),
                    PeqBand(4, 1600f, 0.4f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(5, 4200f, 2.2f, 1.50f, PeqFilterType.PEAKING, true),
                    PeqBand(6, 9500f, 3.4f, 1.40f, PeqFilterType.PEAKING, true),
                    PeqBand(7, 15500f, 2.8f, 0.71f, PeqFilterType.HIGH_SHELF, true)
                )
            )
        )

        fun deserialize(raw: String?): ParametricEqConfig {
            if (raw.isNullOrBlank()) return ParametricEqConfig()
            return try {
                val parts = raw.split("|")
                if (parts.size < 5) return ParametricEqConfig()
                val enabled = parts[0] == "1"
                val preampDb = parts[1].toFloatOrNull()?.coerceIn(-12f, 6f) ?: 0f
                val autoPreamp = parts[2] == "1"
                val presetId = parts[3].ifBlank { "custom" }
                val parsedBands = parts[4]
                    .split(";")
                    .mapNotNull { entry ->
                        val f = entry.split(":")
                        if (f.size < 6) return@mapNotNull null
                        val id = f[0].toIntOrNull() ?: return@mapNotNull null
                        val freq = f[1].toFloatOrNull() ?: return@mapNotNull null
                        val gain = f[2].toFloatOrNull() ?: return@mapNotNull null
                        val q = f[3].toFloatOrNull() ?: 1.4f
                        val type = PeqFilterType.fromCode(f[4])
                        val bandEnabled = f[5] == "1"
                        PeqBand(id, freq, gain, q, type, bandEnabled).clamped()
                    }
                ParametricEqConfig(
                    enabled = enabled,
                    preampDb = preampDb,
                    autoPreamp = autoPreamp,
                    activePresetId = presetId,
                    bands = if (parsedBands.size == 8) parsedBands else defaultPeqBands()
                )
            } catch (_: Exception) {
                ParametricEqConfig()
            }
        }
    }
}

/**
 * Normalized double-precision biquad coefficients for Direct Form II Transposed processing
 * and exact analytical magnitude response evaluation.
 */
@Immutable
data class BiquadCoefficients(
    val b0: Double,
    val b1: Double,
    val b2: Double,
    val a1: Double,
    val a2: Double
) {
    val isIdentity: Boolean
        get() = b0 == 1.0 && b1 == 0.0 && b2 == 0.0 && a1 == 0.0 && a2 == 0.0

    companion object {
        val IDENTITY = BiquadCoefficients(1.0, 0.0, 0.0, 0.0, 0.0)
    }
}

/**
 * Robert Bristow-Johnson (RBJ) Audio EQ Cookbook biquad coefficient generator and exact
 * frequency-response transfer function evaluator. Shared between the live ExoPlayer DSP
 * processor and the Graphical PEQ Canvas so the curve is mathematically 1:1 with the audio.
 */
object PeqMath {
    private const val LOG_MIN = 1.30103 // log10(20)
    private const val LOG_MAX = 4.30103 // log10(20000)

    fun frequencyToNormalizedX(freqHz: Float): Float {
        val clamped = freqHz.coerceIn(PeqBand.MIN_FREQ_HZ, PeqBand.MAX_FREQ_HZ).toDouble()
        return ((log10(clamped) - LOG_MIN) / (LOG_MAX - LOG_MIN)).toFloat().coerceIn(0f, 1f)
    }

    fun normalizedXToFrequency(x: Float): Float {
        val logF = LOG_MIN + x.coerceIn(0f, 1f) * (LOG_MAX - LOG_MIN)
        return 10.0.pow(logF).toFloat().coerceIn(PeqBand.MIN_FREQ_HZ, PeqBand.MAX_FREQ_HZ)
    }

    fun formatFrequency(freqHz: Float): String {
        return when {
            freqHz >= 1000f -> {
                val khz = freqHz / 1000f
                if (khz >= 10f) String.format(java.util.Locale.US, "%.1fk", khz)
                else String.format(java.util.Locale.US, "%.2fk", khz).trimEnd('0').trimEnd('.') + "k"
            }
            else -> "${freqHz.toInt()} Hz"
        }
    }

    fun formatFrequencyFull(freqHz: Float): String {
        return if (freqHz >= 1000f) {
            String.format(java.util.Locale.US, "%.2f kHz", freqHz / 1000f)
        } else {
            "${freqHz.toInt()} Hz"
        }
    }

    fun computeCoefficients(band: PeqBand, sampleRateHz: Double): BiquadCoefficients {
        if (!band.enabled) return BiquadCoefficients.IDENTITY
        val safeFs = sampleRateHz.coerceIn(8_000.0, 384_000.0)
        val nyquistLimit = safeFs * 0.485
        val fc = band.frequencyHz.toDouble().coerceIn(15.0, nyquistLimit)
        val gainDb = band.gainDb.toDouble().coerceIn(-12.0, 12.0)
        val q = band.qFactor.toDouble().coerceIn(0.30, 10.0)

        val needsGain = band.filterType == PeqFilterType.PEAKING ||
            band.filterType == PeqFilterType.LOW_SHELF ||
            band.filterType == PeqFilterType.HIGH_SHELF
        if (needsGain && kotlin.math.abs(gainDb) < 0.01) {
            return BiquadCoefficients.IDENTITY
        }

        val w0 = 2.0 * PI * fc / safeFs
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q)
        val aAmp = 10.0.pow(gainDb / 40.0)

        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double

        when (band.filterType) {
            PeqFilterType.PEAKING -> {
                b0 = 1.0 + alpha * aAmp
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * aAmp
                a0 = 1.0 + alpha / aAmp
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / aAmp
            }
            PeqFilterType.LOW_SHELF -> {
                val shelfAlpha = sinW0 / 2.0 * sqrt((aAmp + 1.0 / aAmp) * (1.0 / q.coerceIn(0.35, 2.0) - 1.0).coerceAtLeast(0.0) + 2.0)
                val twoSqrtAAlpha = 2.0 * sqrt(aAmp) * shelfAlpha
                b0 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * aAmp * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0)
                b2 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0)
                a2 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha
            }
            PeqFilterType.HIGH_SHELF -> {
                val shelfAlpha = sinW0 / 2.0 * sqrt((aAmp + 1.0 / aAmp) * (1.0 / q.coerceIn(0.35, 2.0) - 1.0).coerceAtLeast(0.0) + 2.0)
                val twoSqrtAAlpha = 2.0 * sqrt(aAmp) * shelfAlpha
                b0 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * aAmp * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0)
                b2 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0)
                a2 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha
            }
            PeqFilterType.HIGH_PASS -> {
                b0 = (1.0 + cosW0) / 2.0
                b1 = -(1.0 + cosW0)
                b2 = (1.0 + cosW0) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
            PeqFilterType.LOW_PASS -> {
                b0 = (1.0 - cosW0) / 2.0
                b1 = 1.0 - cosW0
                b2 = (1.0 - cosW0) / 2.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
        }

        if (kotlin.math.abs(a0) < 1e-12) return BiquadCoefficients.IDENTITY
        return BiquadCoefficients(
            b0 = b0 / a0,
            b1 = b1 / a0,
            b2 = b2 / a0,
            a1 = a1 / a0,
            a2 = a2 / a0
        )
    }

    /**
     * Evaluates the exact magnitude response (in dB) of a single biquad filter at [freqHz].
     */
    fun evaluateBiquadMagnitudeDb(
        coeffs: BiquadCoefficients,
        freqHz: Double,
        sampleRateHz: Double = 48_000.0
    ): Float {
        if (coeffs.isIdentity) return 0f
        val w = 2.0 * PI * freqHz / sampleRateHz
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = coeffs.b0 + coeffs.b1 * cosW + coeffs.b2 * cos2W
        val numIm = -(coeffs.b1 * sinW + coeffs.b2 * sin2W)
        val denRe = 1.0 + coeffs.a1 * cosW + coeffs.a2 * cos2W
        val denIm = -(coeffs.a1 * sinW + coeffs.a2 * sin2W)

        val numMagSq = numRe * numRe + numIm * numIm
        val denMagSq = (denRe * denRe + denIm * denIm).coerceAtLeast(1e-24)
        val mag = sqrt((numMagSq / denMagSq).coerceAtLeast(1e-12))
        return (20.0 * log10(mag)).toFloat().coerceIn(-24f, 24f)
    }

    /**
     * Evaluates the composite magnitude response (in dB) across all active [bands] at [freqHz].
     */
    fun evaluateCompositeDb(
        bands: List<PeqBand>,
        freqHz: Double,
        sampleRateHz: Double = 48_000.0
    ): Float {
        var totalDb = 0f
        for (band in bands) {
            if (!band.enabled) continue
            val c = computeCoefficients(band, sampleRateHz)
            if (!c.isIdentity) {
                totalDb += evaluateBiquadMagnitudeDb(c, freqHz, sampleRateHz)
            }
        }
        return totalDb.coerceIn(-24f, 24f)
    }

    /**
     * Estimates the maximum positive peak gain (in dB) across 64 log-spaced points from 20 Hz..20 kHz.
     */
    fun estimatePeakGainDb(bands: List<PeqBand>, sampleRateHz: Double = 48_000.0): Float {
        val activeCoeffs = bands.filter { it.enabled }.map { computeCoefficients(it, sampleRateHz) }.filter { !it.isIdentity }
        if (activeCoeffs.isEmpty()) return 0f
        var peak = 0f
        val steps = 64
        for (i in 0..steps) {
            val f = normalizedXToFrequency(i.toFloat() / steps.toFloat()).toDouble()
            var sum = 0f
            for (c in activeCoeffs) {
                sum += evaluateBiquadMagnitudeDb(c, f, sampleRateHz)
            }
            if (sum > peak) peak = sum
        }
        return peak
    }

    fun dbToLinear(db: Float): Double = 10.0.pow(db.toDouble() / 20.0)
}
