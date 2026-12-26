package com.example.data.player

import com.example.model.AtmosphereType
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Real-time non-repeating procedural stereo PCM synthesizer for the **Midnight Vinyl**
 * generative atmosphere (`AtmosphereType.MIDNIGHT_VINYL`).
 *
 * Crafts a cozy, intimate late-night turntable & tube-amp listening room bed that pairs
 * organically with music and complements the adjustable [VinylWarmthAudioProcessor] filter:
 * - Soft 33 1/3 RPM platter bearing & plinth sub-warmth (`~55 Hz` & `110 Hz`, subtly breathing)
 * - Band-shaped late-night room tone & velvety lead-in groove hiss modulated once per revolution
 * - Sparse binaural stereo dust micro-ticks & organic warm vinyl ticks
 * - Real-time **Stylus Needle Drop** organic highlight on track changes or preview taps
 */
internal class GenerativeMidnightVinylSynthesizer(
    private val sampleRate: Int = GenerativeAtmosphereFactory.SAMPLE_RATE,
    seed: Long = System.nanoTime()
) : LiveAtmosphereSynthesizer {

    override val atmosphere: AtmosphereType = AtmosphereType.MIDNIGHT_VINYL

    private val rng = FastAudioRng(seed xor 0x3333_5649_4E59_4C01L)
    private val pinkL = PinkNoiseGenerator(seed xor 0x1122_3344_5566_7788L)
    private val pinkR = PinkNoiseGenerator(seed xor 0x6877_6655_4433_2211L)

    // Smooth room tone & groove shaping filters
    private val grooveHpL = BiquadFilter(sampleRate).apply { setHighPass(240f, 0.70f) }
    private val grooveHpR = BiquadFilter(sampleRate).apply { setHighPass(240f, 0.70f) }
    private val grooveLpL = BiquadFilter(sampleRate).apply { setLowPass(4200f, 0.65f) }
    private val grooveLpR = BiquadFilter(sampleRate).apply { setLowPass(4200f, 0.65f) }
    private val roomWarmLpL = BiquadFilter(sampleRate).apply { setLowPass(420f, 0.70f) }
    private val roomWarmLpR = BiquadFilter(sampleRate).apply { setLowPass(420f, 0.70f) }

    private val invSr = 1.0f / sampleRate.toFloat()
    private val platterPhaseInc = (2.0 * PI * (33.333333 / 60.0) / sampleRate).toFloat()
    private val humPhaseInc = (2.0 * PI * 58.0 / sampleRate).toFloat()
    private val driftPhaseInc = (2.0 * PI * 0.018 / sampleRate).toFloat()

    private var platterPhase = 0f
    private var humPhase = 0f
    private var driftPhase = 0f

    // Decaying dust micro-ticks & warm needle-drop impulse states
    private val tickDecay = exp(-1.0 / (0.00075 * sampleRate)).toFloat()
    private val warmPopDecay = exp(-1.0 / (0.0042 * sampleRate)).toFloat()
    private val thumpDecay = exp(-1.0 / (0.038 * sampleRate)).toFloat()
    private var tickL = 0f
    private var tickR = 0f
    private var warmPopL = 0f
    private var warmPopR = 0f
    private var needleThumpEnv = 0f
    private var needleThumpPhase = 0f
    private var needleSwishEnv = 0f

    @Volatile
    private var pendingHighlightStrength: Float = 0f

    @Volatile
    private var lastEventLabel: String = "33⅓ RPM Velvet Lead-In"

    @Volatile
    private var lastIntensity: Float = 0.48f

    override fun triggerOrganicHighlight(strong: Boolean): String {
        pendingHighlightStrength = if (strong) 1.0f else 0.65f
        val label = if (strong) "Stylus Needle Drop & Tube Bloom" else "Soft Inner-Groove Shift"
        lastEventLabel = label
        return label
    }

    override fun snapshotTelemetry(): GenerativeWeatherTelemetry {
        val phase = when {
            needleSwishEnv > 0.12f -> "Stylus Touchdown & Lead-In Warmth"
            lastIntensity > 0.62f -> "Late-Night Tube Bloom & Groove Drift"
            lastIntensity > 0.42f -> "33⅓ RPM Steady Platter Spin"
            else -> "Quiet Midnight Listening Room"
        }
        return GenerativeWeatherTelemetry(
            phaseLabel = phase,
            normalizedIntensity = lastIntensity,
            waveCrestEnergy = needleSwishEnv.coerceIn(0f, 1f),
            lastEventLabel = lastEventLabel
        )
    }

    override fun renderBlock(
        leftOut: FloatArray,
        rightOut: FloatArray,
        frameCount: Int
    ): GenerativeWeatherTelemetry {
        val highlight = pendingHighlightStrength
        if (highlight > 0f) {
            pendingHighlightStrength = 0f
            needleThumpEnv = (needleThumpEnv + 0.52f * highlight).coerceAtMost(0.85f)
            needleSwishEnv = (needleSwishEnv + 0.65f * highlight).coerceAtMost(1.0f)
            // Soft stylus touch micro-tick
            tickL += 0.22f * highlight
            tickR += 0.19f * highlight
        }

        val swishDecay = exp(-1.0 / (0.55 * sampleRate)).toFloat()
        val thumpFreqInc = (2.0 * PI * 74.0 * invSr).toFloat()

        for (i in 0 until frameCount) {
            platterPhase += platterPhaseInc
            if (platterPhase >= TWO_PI_F) platterPhase -= TWO_PI_F

            humPhase += humPhaseInc
            if (humPhase >= TWO_PI_F) humPhase -= TWO_PI_F

            driftPhase += driftPhaseInc
            if (driftPhase >= TWO_PI_F) driftPhase -= TWO_PI_F

            // Slow breathing room warmth & 33 1/3 RPM platter modulation
            val roomDrift = 0.78f + 0.22f * sin(driftPhase)
            val platterBreath = 0.84f + 0.16f * sin(platterPhase)

            // Layer 1: Ultra-warm turntable plinth & tube filament whisper (~58 Hz + soft 2nd harmonic)
            val plinthHum = (sin(humPhase) * 0.022f + sin(humPhase * 2f) * 0.008f) * roomDrift

            // Layer 2: Cozy listening-room bed + lead-in groove hiss
            val pL = pinkL.nextPink()
            val pR = pinkR.nextPink()
            val warmRoomL = roomWarmLpL.process(pL) * 0.11f * roomDrift
            val warmRoomR = roomWarmLpR.process(pR) * 0.11f * roomDrift

            val swishBoost = 1.0f + needleSwishEnv * 1.45f
            val grooveL = grooveLpL.process(grooveHpL.process(pL)) * 0.095f * platterBreath * swishBoost
            val grooveR = grooveLpR.process(grooveHpR.process(pR)) * 0.095f * platterBreath * swishBoost

            // Layer 3: Sparse organic dust micro-ticks & gentle warm vinyl pops
            if (rng.nextFloat() < 7.5f * invSr) {
                val amp = rng.nextRange(0.05f, 0.19f) * (if (rng.nextFloat() < 0.5f) 1f else -1f)
                if (rng.nextFloat() < 0.5f) {
                    tickL += amp
                    tickR += amp * 0.32f
                } else {
                    tickR += amp
                    tickL += amp * 0.32f
                }
            }
            if (rng.nextFloat() < 1.1f * invSr) {
                val popAmp = rng.nextRange(0.06f, 0.22f) * (if (rng.nextFloat() < 0.5f) 1f else -1f)
                val pan = rng.nextFloat()
                warmPopL += popAmp * (0.35f + 0.65f * pan)
                warmPopR += popAmp * (0.35f + 0.65f * (1f - pan))
            }

            tickL *= tickDecay
            tickR *= tickDecay
            warmPopL *= warmPopDecay
            warmPopR *= warmPopDecay

            // Layer 4: Stylus touchdown resonance thump (only active during needle drop highlight)
            var thumpSample = 0f
            if (needleThumpEnv > 0.0005f) {
                needleThumpPhase += thumpFreqInc
                if (needleThumpPhase >= TWO_PI_F) needleThumpPhase -= TWO_PI_F
                thumpSample = sin(needleThumpPhase) * needleThumpEnv * 0.28f
                needleThumpEnv *= thumpDecay
            }
            if (needleSwishEnv > 0.0005f) {
                needleSwishEnv *= swishDecay
            }

            val rawL = plinthHum + warmRoomL + grooveL + tickL * 0.42f + warmPopL * 0.38f + thumpSample
            val rawR = plinthHum + warmRoomR + grooveR + tickR * 0.42f + warmPopR * 0.38f + thumpSample

            leftOut[i] = tanh(rawL * 1.15f)
            rightOut[i] = tanh(rawR * 1.15f)
        }

        lastIntensity = (0.38f + 0.24f * (0.5f + 0.5f * sin(driftPhase)) + needleSwishEnv * 0.30f)
            .coerceIn(0.25f, 1.0f)

        return snapshotTelemetry()
    }

    companion object {
        private const val TWO_PI_F = (2.0 * PI).toFloat()
    }
}
