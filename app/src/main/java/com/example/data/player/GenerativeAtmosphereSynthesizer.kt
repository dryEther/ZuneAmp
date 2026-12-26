package com.example.data.player

import com.example.model.AtmosphereType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Live telemetry emitted periodically by the real-time generative atmosphere synthesizer
 * so the UI and [com.example.ui.components.AtmosphereVisualOverlay] stay in sync with the
 * evolving weather (rain intensity, lightning flashes, ocean wave crests).
 */
data class GenerativeWeatherTelemetry(
    val phaseLabel: String,
    val normalizedIntensity: Float,
    val lightningFlashNonce: Int = 0,
    val lightningFlashStrength: Float = 0f,
    val waveCrestEnergy: Float = 0f,
    val lastEventLabel: String = ""
)

/**
 * Common interface for real-time non-repeating procedural stereo PCM synthesizers.
 */
interface LiveAtmosphereSynthesizer {
    val atmosphere: AtmosphereType

    /**
     * Renders [frameCount] stereo frames into [leftOut] and [rightOut] in normalized `[-1, 1]` range.
     * Allocation-free on the hot audio loop for rock-solid real-time streaming.
     */
    fun renderBlock(
        leftOut: FloatArray,
        rightOut: FloatArray,
        frameCount: Int
    ): GenerativeWeatherTelemetry

    /**
     * Triggers an immediate organic weather highlight (e.g. a lightning bolt & rolling thunder
     * for Rain, or a dramatic seventh-wave coastal breaker set for Beach) during track changes
     * or user preview taps.
     */
    fun triggerOrganicHighlight(strong: Boolean = true): String

    fun snapshotTelemetry(): GenerativeWeatherTelemetry
}

/**
 * Factory creating a dedicated real-time generative synthesizer for supported atmospheres.
 */
object GenerativeAtmosphereFactory {
    const val SAMPLE_RATE = 44100

    fun create(
        atmosphere: AtmosphereType,
        sampleRate: Int = SAMPLE_RATE,
        seed: Long = System.nanoTime()
    ): LiveAtmosphereSynthesizer? = when (atmosphere) {
        AtmosphereType.RAINING -> GenerativeRainSynthesizer(sampleRate = sampleRate, seed = seed)
        AtmosphereType.BEACH_SIDE -> GenerativeBeachSynthesizer(sampleRate = sampleRate, seed = seed)
        AtmosphereType.MIDNIGHT_VINYL -> GenerativeMidnightVinylSynthesizer(sampleRate = sampleRate, seed = seed)
        else -> null
    }
}

// =============================================================================
// HIGH-FIDELITY REAL-TIME DSP BUILDING BLOCKS (ZERO ALLOCATION HOT PATH)
// =============================================================================

/**
 * Fast, deterministic Xoshiro-inspired 64-bit PRNG producing decorrelated audio noise
 * with zero boxing or object allocations.
 */
internal class FastAudioRng(seed: Long) {
    private var state: Long = if (seed == 0L) -0x61C8864680B583EBL else seed

    fun nextLong(): Long {
        var z = state + -0x61C8864680B583EBL
        state = z
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** Uniform float in `[0f, 1f)`. */
    fun nextFloat(): Float = ((nextLong() ushr 40).toInt()) * (1.0f / 16777216.0f)

    /** Uniform float in `[-1f, 1f]`. */
    fun nextBipolar(): Float = nextFloat() * 2.0f - 1.0f

    fun nextRange(min: Float, max: Float): Float = min + nextFloat() * (max - min)

    fun nextInt(bound: Int): Int {
        if (bound <= 1) return 0
        return ((nextLong() ushr 33).toInt() and 0x7FFFFFFF) % bound
    }
}

/**
 * Paul Kellet 7-term Pink Noise filter (-3 dB/octave) — warm, natural acoustic texture
 * free of harsh white-noise static.
 */
internal class PinkNoiseGenerator(seed: Long) {
    private val rng = FastAudioRng(seed)
    private var b0 = 0f
    private var b1 = 0f
    private var b2 = 0f
    private var b3 = 0f
    private var b4 = 0f
    private var b5 = 0f
    private var b6 = 0f

    fun nextWhite(): Float = rng.nextBipolar()

    fun nextPink(): Float {
        val white = rng.nextBipolar()
        b0 = 0.99886f * b0 + white * 0.0555179f
        b1 = 0.99332f * b1 + white * 0.0750759f
        b2 = 0.96900f * b2 + white * 0.1538520f
        b3 = 0.86650f * b3 + white * 0.3104856f
        b4 = 0.55000f * b4 + white * 0.5329522f
        b5 = -0.7616f * b5 - white * 0.0168980f
        val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362f) * 0.11f
        b6 = white * 0.115926f
        return pink
    }
}

/**
 * 2nd-order Audio EQ Cookbook Biquad Filter (Direct Form II Transposed) with safe frequency clamping.
 * Provides silky 12 dB/oct filtering without metallic ringing or harsh static leakage.
 */
internal class BiquadFilter(private val sampleRate: Int) {
    private var b0 = 1.0f
    private var b1 = 0.0f
    private var b2 = 0.0f
    private var a1 = 0.0f
    private var a2 = 0.0f
    private var z1 = 0.0f
    private var z2 = 0.0f

    fun setLowPass(cutoffHz: Float, q: Float = 0.707f) {
        val fc = cutoffHz.coerceIn(25f, sampleRate * 0.44f)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.25f, 8.0f))
        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW0) * 0.5 / a0).toFloat()
        b1 = ((1.0 - cosW0) / a0).toFloat()
        b2 = b0
        a1 = ((-2.0 * cosW0) / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    fun setHighPass(cutoffHz: Float, q: Float = 0.707f) {
        val fc = cutoffHz.coerceIn(20f, sampleRate * 0.44f)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.25f, 8.0f))
        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosW0) * 0.5 / a0).toFloat()
        b1 = (-(1.0 + cosW0) / a0).toFloat()
        b2 = b0
        a1 = ((-2.0 * cosW0) / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    fun setBandPass(centerHz: Float, q: Float = 0.9f) {
        val fc = centerHz.coerceIn(40f, sampleRate * 0.44f)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.25f, 10.0f))
        val a0 = 1.0 + alpha
        b0 = (alpha / a0).toFloat()
        b1 = 0.0f
        b2 = (-alpha / a0).toFloat()
        a1 = ((-2.0 * cosW0) / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    fun setHighShelf(cutoffHz: Float, gainDb: Float) {
        val fc = cutoffHz.coerceIn(500f, sampleRate * 0.44f)
        val a = 10.0.pow(gainDb.toDouble() / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val sqrtA = sqrt(a)
        val alpha = sinW0 * 0.5 * sqrt(2.0) // S = 1.0 shelf slope
        val a0 = (a + 1.0) - (a - 1.0) * cosW0 + 2.0 * sqrtA * alpha
        b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + 2.0 * sqrtA * alpha) / a0).toFloat()
        b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0) / a0).toFloat()
        b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - 2.0 * sqrtA * alpha) / a0).toFloat()
        a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0) / a0).toFloat()
        a2 = (((a + 1.0) - (a - 1.0) * cosW0 - 2.0 * sqrtA * alpha) / a0).toFloat()
    }

    fun process(input: Float): Float {
        val out = b0 * input + z1
        z1 = b1 * input - a1 * out + z2
        z2 = b2 * input - a2 * out
        // Denormal protection
        if (abs(z1) < 1e-20f) z1 = 0f
        if (abs(z2) < 1e-20f) z2 = 0f
        return out
    }
}

// =============================================================================
// 1. LIVING GENERATIVE RAINSTORM & LIGHTNING ENGINE
// =============================================================================

/**
 * Infinite, non-repeating procedural rainstorm synthesizer engineered to blend effortlessly
 * beneath any genre of music:
 * - Organic macro weather state machine: smoothly transitions between Light Drizzle,
 *   Steady Rainfall, Heavy Downpour, Passing Wind Squalls, and Clearing Lulls (14–34s arcs).
 * - Dual-zone silky pink-noise rainfall sculpted by dynamic 2nd-order Biquad filters +
 *   music-friendly high-shelf silk filter (zero harsh static hiss!).
 * - 16-voice stochastic raindrop physics bank (close drips with subtle Minnaert bubble chirp +
 *   delicate leaf/window patters with binaural ITD spatial placement).
 * - Storm-charge driven random Lightning + realistic speed-of-sound delayed multi-stage
 *   rolling Thunder (unique every strike!) synchronized to the visual lightning overlay.
 */
class GenerativeRainSynthesizer(
    private val sampleRate: Int = GenerativeAtmosphereFactory.SAMPLE_RATE,
    seed: Long = 0x52A1_4E77L
) : LiveAtmosphereSynthesizer {

    override val atmosphere: AtmosphereType = AtmosphereType.RAINING

    private enum class RainWeatherPhase(
        val label: String,
        val minIntensity: Float,
        val maxIntensity: Float,
        val minDurationSec: Float,
        val maxDurationSec: Float,
        val lightningChargeRate: Float
    ) {
        LIGHT_DRIZZLE("Light Drizzle & Soft Drips", 0.24f, 0.38f, 14f, 24f, 0.08f),
        STEADY_RAIN("Steady Canopy Rainfall", 0.50f, 0.68f, 16f, 30f, 0.42f),
        HEAVY_DOWNPOUR("Heavy Downpour Surge", 0.80f, 0.96f, 14f, 26f, 1.05f),
        PASSING_SQUALL("Wind-Swept Rain Squall", 0.88f, 1.00f, 10f, 19f, 1.35f),
        CLEARING_LULL("Passing Lull & Gentle Patter", 0.30f, 0.46f, 12f, 22f, 0.16f)
    }

    private class RaindropVoice {
        var active = false
        var amp = 0f
        var decay = 0.994f
        var phase = 0f
        var freq = 1000f
        var chirpPerSample = 0.015f
        var splashTicks = 0
        var splashGain = 0f
        var leftGain = 0.5f
        var rightGain = 0.5f
        var isBubbleDrop = true
    }

    private class ThunderVoice {
        var active = false
        var elapsedSec = 0f
        var delayRemainingSec = 0f
        var totalDurationSec = 5.0f
        var distanceFactor = 0.5f // 0 = close sharp strike, 1 = distant rolling rumble
        var panStart = 0f
        var panEnd = 0f
        var peakCount = 4
        val peakTimes = FloatArray(6)
        val peakWidths = FloatArray(6)
        val peakWeights = FloatArray(6)
        var crackAmp = 0f
        var masterGain = 0.7f
        var subPhaseL = 0.0
        var subPhaseR = 0.4
    }

    private val rng = FastAudioRng(seed)
    private val pinkL = PinkNoiseGenerator(seed xor 0x1A2B3C4D5E6F7788L)
    private val pinkR = PinkNoiseGenerator(seed xor -0x554433221100AAFFL)

    // Warm distant rain curtain filters (cascaded 2-stage lowpass + clean highpass)
    private val curtainLpL1 = BiquadFilter(sampleRate)
    private val curtainLpL2 = BiquadFilter(sampleRate)
    private val curtainLpR1 = BiquadFilter(sampleRate)
    private val curtainLpR2 = BiquadFilter(sampleRate)
    private val curtainHpL = BiquadFilter(sampleRate)
    private val curtainHpR = BiquadFilter(sampleRate)

    // Midground wind-swept canopy / window sheet
    private val sheetBpL = BiquadFilter(sampleRate)
    private val sheetBpR = BiquadFilter(sampleRate)

    // Thunder resonant deep rumble filters
    private val thunderLpL1 = BiquadFilter(sampleRate)
    private val thunderLpL2 = BiquadFilter(sampleRate)
    private val thunderLpR1 = BiquadFilter(sampleRate)
    private val thunderLpR2 = BiquadFilter(sampleRate)
    private val thunderCrackBp = BiquadFilter(sampleRate)

    // Music-friendly master silk polish (gently tames harsh >5.5kHz treble so songs shine)
    private val masterSilkL = BiquadFilter(sampleRate)
    private val masterSilkR = BiquadFilter(sampleRate)
    private val masterDcBlockL = BiquadFilter(sampleRate)
    private val masterDcBlockR = BiquadFilter(sampleRate)

    private val dropVoices = Array(16) { RaindropVoice() }
    private val thunderVoices = Array(2) { ThunderVoice() }
    private var nextDropSlot = 0
    private var nextThunderSlot = 0

    // Weather macro state machine
    private var currentPhase: RainWeatherPhase = RainWeatherPhase.STEADY_RAIN
    private var startIntensity: Float = 0.56f
    private var targetIntensity: Float = 0.64f
    private var currentIntensity: Float = 0.56f
    private var phaseElapsedSec: Float = 0f
    private var phaseDurationSec: Float = 18f

    // Independent slow L/R gust walks
    private var gustL = 0.88f
    private var gustR = 0.90f
    private var gustTargetL = 0.95f
    private var gustTargetR = 0.85f
    private var gustTimerSec = 0f
    private var nextGustShiftSec = 2.4f

    // Storm lightning charge accumulator
    private var lightningCharge = 0.25f
    private var lightningThreshold = 1.0f
    private var lightningCooldownSec = 9.0f

    @Volatile
    private var lightningFlashNonce = 0
    @Volatile
    private var lightningFlashStrength = 0f
    @Volatile
    private var lastEventLabel = "Organic Storm Arc Active"
    @Volatile
    private var pendingHighlightStrong: Boolean? = null

    init {
        curtainHpL.setHighPass(115f, 0.68f)
        curtainHpR.setHighPass(115f, 0.68f)
        masterSilkL.setHighShelf(4600f, -6.5f)
        masterSilkR.setHighShelf(4600f, -6.5f)
        masterDcBlockL.setHighPass(32f, 0.707f)
        masterDcBlockR.setHighPass(32f, 0.707f)
        thunderCrackBp.setBandPass(980f, 0.85f)
        updateRainFilters(currentIntensity, gustL, gustR)
        updateThunderFilters(0.5f)
        scheduleNextWeatherPhase(initial = true)
    }

    override fun triggerOrganicHighlight(strong: Boolean): String {
        pendingHighlightStrong = strong
        // Also nudge storm energy upward briefly so the rain swells with the strike
        if (currentIntensity < 0.70f) {
            startIntensity = currentIntensity
            targetIntensity = if (strong) rng.nextRange(0.84f, 0.98f) else rng.nextRange(0.68f, 0.82f)
            phaseElapsedSec = 0f
            phaseDurationSec = rng.nextRange(9f, 15f)
            currentPhase = if (strong) RainWeatherPhase.HEAVY_DOWNPOUR else RainWeatherPhase.PASSING_SQUALL
        }
        val label = if (strong) "Forked Lightning & Rolling Thunder" else "Distant Sheet Lightning & Squall"
        lastEventLabel = label
        return label
    }

    override fun snapshotTelemetry(): GenerativeWeatherTelemetry = GenerativeWeatherTelemetry(
        phaseLabel = currentPhase.label,
        normalizedIntensity = currentIntensity.coerceIn(0f, 1f),
        lightningFlashNonce = lightningFlashNonce,
        lightningFlashStrength = lightningFlashStrength,
        waveCrestEnergy = 0f,
        lastEventLabel = lastEventLabel
    )

    override fun renderBlock(
        leftOut: FloatArray,
        rightOut: FloatArray,
        frameCount: Int
    ): GenerativeWeatherTelemetry {
        val sr = sampleRate.toFloat()
        val blockDurSec = frameCount / sr

        // 1. Advance organic weather phase (heavy -> lull -> steady -> squall -> ...)
        phaseElapsedSec += blockDurSec
        if (phaseElapsedSec >= phaseDurationSec) {
            scheduleNextWeatherPhase(initial = false)
        }
        val phaseFrac = (phaseElapsedSec / phaseDurationSec.coerceAtLeast(1f)).coerceIn(0f, 1f)
        // Smooth cosine S-curve transition between weather intensities
        val smoothFrac = (1f - cos(phaseFrac * PI).toFloat()) * 0.5f
        currentIntensity = (startIntensity + (targetIntensity - startIntensity) * smoothFrac).coerceIn(0.18f, 1.0f)

        // 2. Advance independent L/R stereo wind gusts
        gustTimerSec += blockDurSec
        if (gustTimerSec >= nextGustShiftSec) {
            gustTimerSec = 0f
            nextGustShiftSec = rng.nextRange(1.8f, 4.8f)
            val gustSpan = 0.14f + currentIntensity * 0.24f
            gustTargetL = (0.90f + rng.nextBipolar() * gustSpan).coerceIn(0.58f, 1.28f)
            gustTargetR = (0.90f + rng.nextBipolar() * gustSpan).coerceIn(0.58f, 1.28f)
        }
        val gustLerp = (blockDurSec * 0.75f).coerceIn(0.01f, 0.25f)
        gustL += (gustTargetL - gustL) * gustLerp
        gustR += (gustTargetR - gustR) * gustLerp

        // 3. Check on-demand or stochastic lightning strike
        val requestedStrong = pendingHighlightStrong
        if (requestedStrong != null) {
            pendingHighlightStrong = null
            spawnLightningAndThunder(closeStrike = requestedStrong)
        } else {
            lightningCooldownSec = (lightningCooldownSec - blockDurSec).coerceAtLeast(0f)
            if (lightningCooldownSec <= 0f) {
                // Accumulates storm charge much faster during heavy rain & squalls
                val chargeGain = blockDurSec * currentPhase.lightningChargeRate * (0.020f + 0.030f * currentIntensity)
                lightningCharge += chargeGain
                if (lightningCharge >= lightningThreshold) {
                    val isClose = currentIntensity > 0.78f && rng.nextFloat() < 0.42f
                    spawnLightningAndThunder(closeStrike = isClose)
                    lightningCharge = 0f
                    lightningThreshold = rng.nextRange(0.75f, 1.35f)
                    lightningCooldownSec = rng.nextRange(14f, 34f)
                }
            }
        }

        // Decay visual flash readout gently after emission
        if (lightningFlashStrength > 0.005f) {
            lightningFlashStrength = (lightningFlashStrength * exp(-blockDurSec * 2.8f)).coerceAtLeast(0f)
        }

        // 4. Update Biquad filter coefficients smoothly once per ~46ms block (click-free!)
        updateRainFilters(currentIntensity, gustL, gustR)

        // Update thunder filter cutoff based on active thunder voice distance/progression
        val activeThunder = thunderVoices.firstOrNull { it.active && it.delayRemainingSec <= 0f }
        if (activeThunder != null) {
            val prog = (activeThunder.elapsedSec / activeThunder.totalDurationSec.coerceAtLeast(1f)).coerceIn(0f, 1f)
            updateThunderFilters(activeThunder.distanceFactor * 0.55f + prog * 0.45f)
        }

        // Rain bed gains smoothly follow macro intensity
        val curtainGain = 0.22f + 0.44f * currentIntensity.pow(0.88f)
        val sheetGain = 0.09f + 0.30f * currentIntensity.pow(1.25f)
        // Individual droplets: ~16/s in light drizzle up to ~78/s in heavy downpour
        val dropRatePerSec = 16f + 62f * currentIntensity
        val dropProbPerSample = (dropRatePerSec / sr).coerceIn(0.0002f, 0.004f)
        val invSr = 1.0f / sr
        val twoPiOverSr = (2.0f * PI.toFloat()) / sr

        // 5. Render sample-by-sample stereo PCM
        for (i in 0 until frameCount) {
            val pL = pinkL.nextPink()
            val pR = pinkR.nextPink()

            // Layer 1: Warm distant rain curtain
            val cL = curtainHpL.process(curtainLpL2.process(curtainLpL1.process(pL))) * curtainGain * gustL
            val cR = curtainHpR.process(curtainLpR2.process(curtainLpR1.process(pR))) * curtainGain * gustR

            // Layer 2: Wind-swept foliage & eaves sheet
            val sL = sheetBpL.process(pL) * sheetGain * gustL
            val sR = sheetBpR.process(pR) * sheetGain * gustR

            var sampleL = cL + sL
            var sampleR = cR + sR

            // Layer 3: Stochastic physics-based raindrops
            if (rng.nextFloat() < dropProbPerSample) {
                spawnRaindrop(currentIntensity)
            }
            for (d in 0 until dropVoices.size) {
                val drop = dropVoices[d]
                if (!drop.active) continue

                var sig = 0f
                if (drop.splashTicks > 0) {
                    drop.splashTicks--
                    sig += pinkL.nextWhite() * drop.splashGain
                }
                if (drop.isBubbleDrop) {
                    drop.phase += twoPiOverSr * drop.freq
                    drop.freq += drop.chirpPerSample
                    sig += sin(drop.phase) * drop.amp
                } else {
                    // Leaf/window micro-tap transient
                    sig += pinkR.nextWhite() * drop.amp * 0.45f
                }

                sampleL += sig * drop.leftGain
                sampleR += sig * drop.rightGain

                drop.amp *= drop.decay
                if (drop.amp < 0.0004f && drop.splashTicks <= 0) {
                    drop.active = false
                }
            }

            // Layer 4: Multi-stage delayed rolling Thunder
            for (tvIdx in 0 until thunderVoices.size) {
                val tv = thunderVoices[tvIdx]
                if (!tv.active) continue
                if (tv.delayRemainingSec > 0f) {
                    tv.delayRemainingSec -= invSr
                    continue
                }
                val t = tv.elapsedSec
                tv.elapsedSec += invSr
                if (t >= tv.totalDurationSec) {
                    tv.active = false
                    continue
                }

                // Multi-peak rolling canyon reflection envelope
                var env = 0f
                for (p in 0 until tv.peakCount) {
                    val dt = (t - tv.peakTimes[p]) / tv.peakWidths[p]
                    val lobe = exp(-dt * dt * 0.5f) * tv.peakWeights[p]
                    env += lobe
                }
                val globalFade = exp(-t / (tv.totalDurationSec * 0.48f)) * (1f - exp(-t * 18f))
                val thunderEnv = (env * 0.65f + globalFade * 0.55f).coerceIn(0f, 1.4f)

                val rumbleL = thunderLpL2.process(thunderLpL1.process(pL * 3.8f))
                val rumbleR = thunderLpR2.process(thunderLpR1.process(pR * 3.8f))

                // Subtle deep pressure wave (36–54 Hz)
                val subHz = 50.0 - 14.0 * (t / tv.totalDurationSec)
                tv.subPhaseL += (2.0 * PI * subHz) / sampleRate
                tv.subPhaseR += (2.0 * PI * (subHz * 1.04)) / sampleRate
                val subL = sin(tv.subPhaseL).toFloat() * 0.14f * globalFade
                val subR = sin(tv.subPhaseR).toFloat() * 0.14f * globalFade

                // Initial close electric snap/crackle (decays within ~160ms)
                var crack = 0f
                if (tv.crackAmp > 0.002f) {
                    crack = thunderCrackBp.process(pinkL.nextWhite()) * tv.crackAmp
                    tv.crackAmp *= 0.9994f
                }

                val panFrac = (t / tv.totalDurationSec).coerceIn(0f, 1f)
                val pan = tv.panStart + (tv.panEnd - tv.panStart) * panFrac
                val lPan = (0.72f - pan * 0.35f).coerceIn(0.25f, 1.05f)
                val rPan = (0.72f + pan * 0.35f).coerceIn(0.25f, 1.05f)

                val thL = ((rumbleL * thunderEnv) + subL + crack) * tv.masterGain * lPan
                val thR = ((rumbleR * thunderEnv) + subR + crack) * tv.masterGain * rPan

                sampleL += thL
                sampleR += thR
            }

            // Music-friendly silk mastering + soft saturation guard (zero clipping!)
            val polishedL = masterDcBlockL.process(masterSilkL.process(sampleL))
            val polishedR = masterDcBlockR.process(masterSilkR.process(sampleR))
            leftOut[i] = tanh(polishedL * 1.15f) * 0.86f
            rightOut[i] = tanh(polishedR * 1.15f) * 0.86f
        }

        return snapshotTelemetry()
    }

    private fun scheduleNextWeatherPhase(initial: Boolean) {
        val nextPhase = if (initial) {
            RainWeatherPhase.STEADY_RAIN
        } else {
            // Natural meteorological transitions: drizzle -> steady -> heavy/squall -> lull -> steady/heavy
            val candidates = when (currentPhase) {
                RainWeatherPhase.LIGHT_DRIZZLE -> listOf(
                    RainWeatherPhase.STEADY_RAIN,
                    RainWeatherPhase.STEADY_RAIN,
                    RainWeatherPhase.HEAVY_DOWNPOUR
                )
                RainWeatherPhase.STEADY_RAIN -> listOf(
                    RainWeatherPhase.HEAVY_DOWNPOUR,
                    RainWeatherPhase.PASSING_SQUALL,
                    RainWeatherPhase.LIGHT_DRIZZLE,
                    RainWeatherPhase.CLEARING_LULL
                )
                RainWeatherPhase.HEAVY_DOWNPOUR -> listOf(
                    RainWeatherPhase.PASSING_SQUALL,
                    RainWeatherPhase.CLEARING_LULL,
                    RainWeatherPhase.STEADY_RAIN
                )
                RainWeatherPhase.PASSING_SQUALL -> listOf(
                    RainWeatherPhase.CLEARING_LULL,
                    RainWeatherPhase.STEADY_RAIN,
                    RainWeatherPhase.LIGHT_DRIZZLE
                )
                RainWeatherPhase.CLEARING_LULL -> listOf(
                    RainWeatherPhase.STEADY_RAIN,
                    RainWeatherPhase.HEAVY_DOWNPOUR,
                    RainWeatherPhase.LIGHT_DRIZZLE
                )
            }
            candidates[rng.nextInt(candidates.size)]
        }

        currentPhase = nextPhase
        startIntensity = currentIntensity
        targetIntensity = rng.nextRange(nextPhase.minIntensity, nextPhase.maxIntensity)
        phaseElapsedSec = 0f
        phaseDurationSec = rng.nextRange(nextPhase.minDurationSec, nextPhase.maxDurationSec)
    }

    private fun spawnRaindrop(intensity: Float) {
        val voice = dropVoices[nextDropSlot]
        nextDropSlot = (nextDropSlot + 1) % dropVoices.size

        // In lighter drizzle, more intimate resonant drips; in heavy rain, more crisp leaf/window patters
        val isBubble = rng.nextFloat() < (0.58f - intensity * 0.22f)
        voice.active = true
        voice.isBubbleDrop = isBubble
        val pan = rng.nextRange(-0.92f, 0.92f)
        val angle = (pan + 1f) * 0.25f * PI.toFloat()
        voice.leftGain = cos(angle)
        voice.rightGain = sin(angle)

        if (isBubble) {
            voice.freq = rng.nextRange(560f, 1850f)
            voice.chirpPerSample = rng.nextRange(0.012f, 0.032f)
            // Subtle, warm, natural level — never loud cartoonish pings!
            voice.amp = rng.nextRange(0.020f, 0.052f) * (0.75f + 0.35f * (1f - intensity * 0.4f))
            voice.decay = rng.nextRange(0.9925f, 0.9960f)
            voice.phase = 0f
            voice.splashTicks = (sampleRate * rng.nextRange(0.0005f, 0.0014f)).toInt().coerceAtLeast(8)
            voice.splashGain = voice.amp * 0.65f
        } else {
            voice.amp = rng.nextRange(0.025f, 0.068f) * (0.65f + 0.55f * intensity)
            voice.decay = rng.nextRange(0.980f, 0.990f)
            voice.splashTicks = (sampleRate * rng.nextRange(0.0008f, 0.0022f)).toInt().coerceAtLeast(10)
            voice.splashGain = voice.amp * 0.72f
        }
    }

    private fun spawnLightningAndThunder(closeStrike: Boolean) {
        val tv = thunderVoices[nextThunderSlot]
        nextThunderSlot = (nextThunderSlot + 1) % thunderVoices.size

        val distance = if (closeStrike) rng.nextRange(0.10f, 0.36f) else rng.nextRange(0.45f, 0.92f)
        tv.active = true
        tv.elapsedSec = 0f
        // Realistic speed-of-sound delay between visual lightning flash and thunder rumble
        tv.delayRemainingSec = if (closeStrike) rng.nextRange(0.28f, 0.75f) else rng.nextRange(0.95f, 2.25f)
        tv.totalDurationSec = if (closeStrike) rng.nextRange(4.8f, 7.2f) else rng.nextRange(3.8f, 6.2f)
        tv.distanceFactor = distance
        tv.panStart = rng.nextRange(-0.70f, 0.70f)
        tv.panEnd = (tv.panStart + rng.nextRange(-0.65f, 0.65f)).coerceIn(-0.85f, 0.85f)
        tv.crackAmp = if (closeStrike) rng.nextRange(0.18f, 0.34f) else 0f
        tv.masterGain = if (closeStrike) rng.nextRange(0.72f, 0.92f) else rng.nextRange(0.44f, 0.68f)

        // Generate 4–6 randomized staggered reflection lobes for non-repeating rolling thunder
        val peaks = 4 + rng.nextInt(3)
        tv.peakCount = peaks
        var cursor = 0.08f
        for (p in 0 until peaks) {
            tv.peakTimes[p] = cursor
            tv.peakWidths[p] = rng.nextRange(0.18f, 0.62f) * (1f + p * 0.22f)
            tv.peakWeights[p] = rng.nextRange(0.45f, 1.0f) * (1f - p * 0.13f).coerceAtLeast(0.25f)
            cursor += rng.nextRange(0.32f, 1.15f)
        }

        // Immediately emit visual flash event so UI flashes BEFORE the thunder arrives!
        lightningFlashStrength = if (closeStrike) rng.nextRange(0.82f, 1.0f) else rng.nextRange(0.45f, 0.72f)
        lightningFlashNonce++
        lastEventLabel = if (closeStrike) "Close Lightning & Rolling Thunder" else "Distant Lightning & Thunder"
    }

    private fun updateRainFilters(intensity: Float, gL: Float, gR: Float) {
        // Warmer & darker during light drizzle (~680 Hz), fuller & richer during heavy downpour (~2450 Hz)
        val baseCutoff = 680f + intensity * 1750f
        curtainLpL1.setLowPass((baseCutoff * (0.90f + 0.14f * gL)).coerceIn(500f, 3400f), 0.62f)
        curtainLpL2.setLowPass((baseCutoff * 1.18f).coerceIn(650f, 4200f), 0.58f)
        curtainLpR1.setLowPass((baseCutoff * (0.90f + 0.14f * gR)).coerceIn(500f, 3400f), 0.62f)
        curtainLpR2.setLowPass((baseCutoff * 1.18f).coerceIn(650f, 4200f), 0.58f)

        val sheetCenter = 1250f + intensity * 1350f
        sheetBpL.setBandPass(sheetCenter * (0.94f + 0.08f * gL), 0.72f)
        sheetBpR.setBandPass(sheetCenter * (0.94f + 0.08f * gR), 0.72f)
    }

    private fun updateThunderFilters(distanceAndDecay: Float) {
        val d = distanceAndDecay.coerceIn(0f, 1f)
        val cutoff = (175f - d * 105f).coerceIn(58f, 200f)
        thunderLpL1.setLowPass(cutoff, 0.78f)
        thunderLpL2.setLowPass(cutoff * 1.25f, 0.65f)
        thunderLpR1.setLowPass(cutoff * 0.96f, 0.78f)
        thunderLpR2.setLowPass(cutoff * 1.22f, 0.65f)
    }
}

// =============================================================================
// 2. LIVING GENERATIVE OCEAN BEACH & SURF ENGINE
// =============================================================================

/**
 * Infinite, non-repeating procedural ocean beach synthesizer engineered to blend smoothly
 * beneath any genre of music:
 * - Oceanographic Tide & Wave-Set state machine: alternates organically between Calm Lapping Tide,
 *   Rolling Coastal Surf, Seventh-Wave Breaker Sets (2–4 larger rollers in sequence), and
 *   Moonlit Sea Breeze Lulls (18–42s cycles) so waves never repeat mechanically!
 * - 3 overlapping concurrent breaking-wave voices, each with randomized wave height, duration,
 *   diagonal shoreline travel (L->R or R->L), and a 4-stage acoustic profile:
 *   (1) Deep Swell Approach -> (2) Cresting Curl & Crash -> (3) Shoreline Run-Up ->
 *   (4) Receding Undertow & Silky Wet-Sand Foam Fizz.
 * - Warm horizon ocean bed + gentle drifting coastal sea breeze + music-friendly silk mastering.
 */
class GenerativeBeachSynthesizer(
    private val sampleRate: Int = GenerativeAtmosphereFactory.SAMPLE_RATE,
    seed: Long = 0xBEA6_C0A5L
) : LiveAtmosphereSynthesizer {

    override val atmosphere: AtmosphereType = AtmosphereType.BEACH_SIDE

    private enum class OceanTidePhase(
        val label: String,
        val minEnergy: Float,
        val maxEnergy: Float,
        val minWaveIntervalSec: Float,
        val maxWaveIntervalSec: Float,
        val minDurationSec: Float,
        val maxDurationSec: Float
    ) {
        CALM_TIDE("Calm Lapping Tide", 0.30f, 0.46f, 8.2f, 12.5f, 20f, 34f),
        ROLLING_SURF("Rolling Coastal Surf", 0.56f, 0.74f, 6.2f, 9.6f, 22f, 38f),
        SEVENTH_WAVE_SET("Seventh-Wave Breaker Set", 0.80f, 1.00f, 5.2f, 7.8f, 18f, 30f),
        SEA_BREEZE_LULL("Moonlit Sea Breeze Lull", 0.34f, 0.52f, 9.0f, 13.5f, 18f, 30f)
    }

    private class OceanWaveVoice(sampleRate: Int) {
        var active = false
        var elapsedSec = 0f
        var durationSec = 9.0f
        var height = 0.7f
        var panStart = -0.35f
        var panEnd = 0.35f
        var breakPoint = 0.42f // normalized time when wave curls & crests
        val bodyLpL = BiquadFilter(sampleRate)
        val bodyLpR = BiquadFilter(sampleRate)
        val foamBpL = BiquadFilter(sampleRate)
        val foamBpR = BiquadFilter(sampleRate)
        var currentCrestEnergy = 0f
    }

    private val rng = FastAudioRng(seed)
    private val pinkL = PinkNoiseGenerator(seed xor 0x33445566778899AAL)
    private val pinkR = PinkNoiseGenerator(seed xor -0x1122334455667788L)

    // Continuous warm distant horizon ocean murmur
    private val horizonLpL = BiquadFilter(sampleRate)
    private val horizonLpR = BiquadFilter(sampleRate)
    private val horizonHpL = BiquadFilter(sampleRate)
    private val horizonHpR = BiquadFilter(sampleRate)

    // Gentle coastal sea breeze drifting L <-> R
    private val breezeBpL = BiquadFilter(sampleRate)
    private val breezeBpR = BiquadFilter(sampleRate)

    // Music-friendly master silk polish
    private val masterSilkL = BiquadFilter(sampleRate)
    private val masterSilkR = BiquadFilter(sampleRate)
    private val masterDcBlockL = BiquadFilter(sampleRate)
    private val masterDcBlockR = BiquadFilter(sampleRate)

    // 3 overlapping concurrent ocean wave voices so shoreline surf flows seamlessly
    private val waveVoices = Array(3) { OceanWaveVoice(sampleRate) }
    private var nextWaveSlot = 0
    private var nextWaveCountdownSec = 0.6f

    // Tide macro state machine
    private var currentPhase: OceanTidePhase = OceanTidePhase.ROLLING_SURF
    private var startEnergy = 0.58f
    private var targetEnergy = 0.68f
    private var currentEnergy = 0.58f
    private var phaseElapsedSec = 0f
    private var phaseDurationSec = 26f

    // Slow drifting sea breeze state
    private var breezePhase = 0f
    private var breezePan = 0f

    @Volatile
    private var currentWaveCrestEnergy = 0f
    @Volatile
    private var lastEventLabel = "Rolling Coastal Swells"
    @Volatile
    private var pendingWaveSetTrigger: Boolean? = null

    init {
        horizonHpL.setHighPass(42f, 0.707f)
        horizonHpR.setHighPass(42f, 0.707f)
        horizonLpL.setLowPass(260f, 0.62f)
        horizonLpR.setLowPass(275f, 0.62f)
        breezeBpL.setBandPass(420f, 0.85f)
        breezeBpR.setBandPass(455f, 0.85f)
        masterSilkL.setHighShelf(4200f, -7.0f)
        masterSilkR.setHighShelf(4200f, -7.0f)
        masterDcBlockL.setHighPass(30f, 0.707f)
        masterDcBlockR.setHighPass(30f, 0.707f)

        // Seed one gentle mid-roll wave immediately so listening starts lush right away
        spawnOceanWave(heightScale = 0.72f, preRollFrac = 0.16f)
        nextWaveCountdownSec = rng.nextRange(4.8f, 7.2f)
    }

    override fun triggerOrganicHighlight(strong: Boolean): String {
        pendingWaveSetTrigger = strong
        startEnergy = currentEnergy
        targetEnergy = if (strong) rng.nextRange(0.86f, 1.0f) else rng.nextRange(0.68f, 0.82f)
        currentPhase = if (strong) OceanTidePhase.SEVENTH_WAVE_SET else OceanTidePhase.ROLLING_SURF
        phaseElapsedSec = 0f
        phaseDurationSec = rng.nextRange(16f, 26f)
        val label = if (strong) "Seventh-Wave Coastal Breaker Surge" else "Bioluminescent Tide Swell"
        lastEventLabel = label
        return label
    }

    override fun snapshotTelemetry(): GenerativeWeatherTelemetry = GenerativeWeatherTelemetry(
        phaseLabel = currentPhase.label,
        normalizedIntensity = currentEnergy.coerceIn(0f, 1f),
        lightningFlashNonce = 0,
        lightningFlashStrength = 0f,
        waveCrestEnergy = currentWaveCrestEnergy.coerceIn(0f, 1f),
        lastEventLabel = lastEventLabel
    )

    override fun renderBlock(
        leftOut: FloatArray,
        rightOut: FloatArray,
        frameCount: Int
    ): GenerativeWeatherTelemetry {
        val sr = sampleRate.toFloat()
        val blockDurSec = frameCount / sr

        // 1. Advance macro tide & wave-set state machine
        phaseElapsedSec += blockDurSec
        if (phaseElapsedSec >= phaseDurationSec) {
            scheduleNextTidePhase()
        }
        val phaseFrac = (phaseElapsedSec / phaseDurationSec.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val smoothFrac = (1f - cos(phaseFrac * PI).toFloat()) * 0.5f
        currentEnergy = (startEnergy + (targetEnergy - startEnergy) * smoothFrac).coerceIn(0.24f, 1.0f)

        // 2. Spawn individual non-repeating ocean waves (or immediate breaker on trigger)
        val trig = pendingWaveSetTrigger
        if (trig != null) {
            pendingWaveSetTrigger = null
            spawnOceanWave(heightScale = if (trig) 0.96f else 0.78f, preRollFrac = 0.12f)
            nextWaveCountdownSec = rng.nextRange(4.2f, 6.2f)
        } else {
            nextWaveCountdownSec -= blockDurSec
            if (nextWaveCountdownSec <= 0f) {
                spawnOceanWave(heightScale = currentEnergy, preRollFrac = 0f)
                nextWaveCountdownSec = rng.nextRange(
                    currentPhase.minWaveIntervalSec,
                    currentPhase.maxWaveIntervalSec
                )
            }
        }

        // 3. Update horizon & gentle sea breeze filters per block
        val horizonCutoff = 190f + currentEnergy * 160f
        horizonLpL.setLowPass(horizonCutoff, 0.60f)
        horizonLpR.setLowPass(horizonCutoff * 1.06f, 0.60f)

        breezePhase += blockDurSec * 0.24f
        val breezeMod = 0.5f + 0.5f * sin(breezePhase)
        breezePan = sin(breezePhase * 0.61f) * 0.45f
        val breezeCenter = 340f + breezeMod * 240f
        breezeBpL.setBandPass(breezeCenter, 0.85f)
        breezeBpR.setBandPass(breezeCenter * 1.07f, 0.85f)

        // 4. Pre-update per-wave physical filter curves once per ~46ms block
        var peakCrest = 0f
        for (w in 0 until waveVoices.size) {
            val wave = waveVoices[w]
            if (!wave.active) continue
            val u = (wave.elapsedSec / wave.durationSec.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val bp = wave.breakPoint

            // Body cutoff rises gently during swell, blooms brightly at breaking crest, recedes smoothly
            val bodyCutoff = when {
                u < bp -> {
                    val f = u / bp
                    135f + (f * f) * (580f + 980f * wave.height)
                }
                u < bp + 0.18f -> {
                    val f = (u - bp) / 0.18f
                    val crestPeak = 715f + 1480f * wave.height
                    crestPeak * (1f - f * 0.22f)
                }
                else -> {
                    val f = ((u - (bp + 0.18f)) / (1f - (bp + 0.18f)).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                    val startRecede = (715f + 1480f * wave.height) * 0.78f
                    (startRecede * (1f - f * 0.80f)).coerceAtLeast(150f)
                }
            }
            wave.bodyLpL.setLowPass(bodyCutoff.coerceIn(120f, 2900f), 0.65f)
            wave.bodyLpR.setLowPass((bodyCutoff * 1.04f).coerceIn(120f, 2950f), 0.65f)

            // Receding whitewater foam & wet-sand fizz shimmer (peaks right after wave breaks)
            val foamCenter = 1650f + (1f - u) * 1400f
            wave.foamBpL.setBandPass(foamCenter.coerceIn(1200f, 3400f), 0.78f)
            wave.foamBpR.setBandPass((foamCenter * 1.06f).coerceIn(1200f, 3500f), 0.78f)

            // Compute live crest energy for visual wave synchronization
            val crestBell = exp(-((u - (bp + 0.04f)) / 0.11f).let { it * it }) * wave.height
            wave.currentCrestEnergy = crestBell
            if (crestBell > peakCrest) peakCrest = crestBell
        }
        currentWaveCrestEnergy = peakCrest.coerceIn(0f, 1f)

        val horizonGain = 0.24f + 0.14f * currentEnergy
        val breezeBaseGain = (0.045f + 0.075f * breezeMod) * (1.15f - 0.35f * currentEnergy)
        val breezeLeftGain = breezeBaseGain * (0.72f - breezePan * 0.45f)
        val breezeRightGain = breezeBaseGain * (0.72f + breezePan * 0.45f)
        val invSr = 1.0f / sr

        // 5. Sample-accurate stereo ocean rendering
        for (i in 0 until frameCount) {
            val pL = pinkL.nextPink()
            val pR = pinkR.nextPink()

            // Layer 1: Warm horizon ocean bed
            var outL = horizonHpL.process(horizonLpL.process(pL)) * horizonGain
            var outR = horizonHpR.process(horizonLpR.process(pR)) * horizonGain

            // Layer 3: Gentle coastal sea breeze
            outL += breezeBpL.process(pL) * breezeLeftGain
            outR += breezeBpR.process(pR) * breezeRightGain

            // Layer 2 & 4: Overlapping multi-wave breaking surf + receding foam fizz
            for (w in 0 until waveVoices.size) {
                val wave = waveVoices[w]
                if (!wave.active) continue
                wave.elapsedSec += invSr
                val u = wave.elapsedSec / wave.durationSec
                if (u >= 1.0f) {
                    wave.active = false
                    wave.currentCrestEnergy = 0f
                    continue
                }

                val bp = wave.breakPoint
                // Smooth asymmetric wave body envelope: gradual swell -> punchy crest -> velvety washout
                val bodyEnv = when {
                    u < bp -> {
                        val f = u / bp
                        sin(f * PI.toFloat() * 0.5f).pow(1.45f)
                    }
                    else -> {
                        val f = (u - bp) / (1f - bp).coerceAtLeast(0.01f)
                        exp(-f * 2.45f) * (1f - f * 0.18f)
                    }
                } * (0.34f + 0.54f * wave.height)

                // Receding wet-sand foam & bubble fizz envelope (blooms after crest, lingers during undertow)
                val foamEnv = if (u > bp - 0.04f) {
                    val f = ((u - (bp - 0.04f)) / (1.04f - bp).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                    sin(f * PI.toFloat()).pow(1.25f) * exp(-f * 1.15f) * (0.14f + 0.24f * wave.height)
                } else 0f

                // Diagonal shoreline travel across stereo field (wave rolls from one end of the beach to the other)
                val pan = wave.panStart + (wave.panEnd - wave.panStart) * u
                val panL = (0.76f - pan * 0.36f).coerceIn(0.32f, 1.06f)
                val panR = (0.76f + pan * 0.36f).coerceIn(0.32f, 1.06f)

                val bodyL = wave.bodyLpL.process(pL) * bodyEnv
                val bodyR = wave.bodyLpR.process(pR) * bodyEnv

                // Subtle wet-sand micro-sparkle on foam recession
                val foamTexL = wave.foamBpL.process(pL * 0.85f + pinkL.nextWhite() * 0.06f) * foamEnv
                val foamTexR = wave.foamBpR.process(pR * 0.85f + pinkR.nextWhite() * 0.06f) * foamEnv

                outL += (bodyL + foamTexL) * panL
                outR += (bodyR + foamTexR) * panR
            }

            val polishedL = masterDcBlockL.process(masterSilkL.process(outL))
            val polishedR = masterDcBlockR.process(masterSilkR.process(outR))
            leftOut[i] = tanh(polishedL * 1.18f) * 0.86f
            rightOut[i] = tanh(polishedR * 1.18f) * 0.86f
        }

        return snapshotTelemetry()
    }

    private fun scheduleNextTidePhase() {
        val candidates = when (currentPhase) {
            OceanTidePhase.CALM_TIDE -> listOf(
                OceanTidePhase.ROLLING_SURF,
                OceanTidePhase.ROLLING_SURF,
                OceanTidePhase.SEA_BREEZE_LULL
            )
            OceanTidePhase.ROLLING_SURF -> listOf(
                OceanTidePhase.SEVENTH_WAVE_SET,
                OceanTidePhase.CALM_TIDE,
                OceanTidePhase.SEA_BREEZE_LULL
            )
            OceanTidePhase.SEVENTH_WAVE_SET -> listOf(
                OceanTidePhase.SEA_BREEZE_LULL,
                OceanTidePhase.ROLLING_SURF,
                OceanTidePhase.CALM_TIDE
            )
            OceanTidePhase.SEA_BREEZE_LULL -> listOf(
                OceanTidePhase.ROLLING_SURF,
                OceanTidePhase.SEVENTH_WAVE_SET,
                OceanTidePhase.CALM_TIDE
            )
        }
        val next = candidates[rng.nextInt(candidates.size)]
        currentPhase = next
        startEnergy = currentEnergy
        targetEnergy = rng.nextRange(next.minEnergy, next.maxEnergy)
        phaseElapsedSec = 0f
        phaseDurationSec = rng.nextRange(next.minDurationSec, next.maxDurationSec)
    }

    private fun spawnOceanWave(heightScale: Float, preRollFrac: Float) {
        val wave = waveVoices[nextWaveSlot]
        nextWaveSlot = (nextWaveSlot + 1) % waveVoices.size

        val h = (heightScale * rng.nextRange(0.74f, 1.15f)).coerceIn(0.35f, 1.0f)
        val dur = rng.nextRange(6.8f, 12.2f)
        val leftToRight = rng.nextInt(2) == 0
        val sweep = rng.nextRange(0.28f, 0.62f)

        wave.active = true
        wave.height = h
        wave.durationSec = dur
        wave.elapsedSec = dur * preRollFrac.coerceIn(0f, 0.3f)
        wave.breakPoint = rng.nextRange(0.36f, 0.48f)
        wave.panStart = if (leftToRight) -sweep else sweep
        wave.panEnd = if (leftToRight) sweep else -sweep
        wave.currentCrestEnergy = 0f
    }
}
