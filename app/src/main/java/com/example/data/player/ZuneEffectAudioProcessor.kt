package com.example.data.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.model.PeqBand
import com.example.model.PeqFilterType
import com.example.model.PeqMath
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-efficiency, real-time 32-bit floating-point **sonic-signature-dependent** psychoacoustic
 * DSP processor implementing **The Zune Effect** across two clean, distortion-free modes
 * (`1 = Zune Effect`, `2 = Zune Effect +`).
 *
 * Engineered specifically for glitch-free real-time mobile playback with zero audio-thread
 * allocations, register-hoisted tight loops, and studio-grade headroom:
 *
 * 1. **Phase-Coherent Full-Band Adaptive Tonal Shaping (Zero Crossover Phase Cancellation)**:
 *    Uses a single precomputed reference EQ cascade (60 Hz sub-punch, 105 Hz warm low-shelf,
 *    260 Hz low-mid de-mud, 3.0 kHz vocal presence, 10.5 kHz open-air shelf) blended via
 *    zipper-free parallel deltas. Switching between Off, Zune Effect, and Zune Effect + never
 *    reallocates or jumps biquad coefficients.
 * 2. **Real-Time Block-Rate Spectral Signature & Headroom Analyzer**:
 *    Tracks smoothed Low (< 120 Hz), Mid (120 Hz..3.2 kHz), and Air (> 3.2 kHz) energy plus
 *    fast peak envelopes. Lean/vintage tracks get full Zune warmth while hot/bass-heavy masters
 *    and built-in phone speakers automatically scale back sub-bass lift before clipping can occur.
 * 3. **Mono-Anchored Sub-Bass & Phase-Safe Stereo Stage Expansion (Zero Comb Filtering)**:
 *    Anchors deep sub-bass (< 120 Hz) cleanly in the center while expanding mid and air stereo
 *    width using clean frequency-selective Mid/Side processing plus subtle, band-limited open-air
 *    ambience — completely free of metallic Haas comb-filtering or high-frequency waveshaper grit.
 * 4. **Calibrated Headroom & Transparent Stereo-Linked Envelope Limiter**:
 *    Maintains clean internal headroom so loud modern masters stay strictly below clipping with
 *    near-zero harmonic distortion and rock-steady stereo imaging.
 */
@OptIn(UnstableApi::class)
class ZuneEffectAudioProcessor(
    private val controller: ParametricEqDspController
) : BaseAudioProcessor() {

    private data class LevelDspProfile(
        val level: Int,
        val bassStrength: Float,
        val midStrength: Float,
        val airStrength: Float,
        val midStereoWidth: Float,
        val airStereoWidth: Float,
        val ambienceGain: Float,
        val outputMakeupGain: Float
    )

    private var channelCount: Int = 2
    private var sampleRateHz: Double = 48_000.0
    private var pcmEncoding: Int = C.ENCODING_PCM_16BIT
    private var activeLevel: Int = 0
    private var activeOutputProfile: AudioOutputAcousticProfile = AudioOutputAcousticProfile.HEADPHONES_OR_DAC

    // Clickless wet/dry crossfade state (0f = bit-exact bypass, 1f = active Zune Effect)
    private var currentWet: Float = 0f
    private var targetWet: Float = 0f
    private var wetRampStep: Float = 1f / 1200f

    // Block-smoothed level & output-device parameters (zero zipper noise, zero coefficient jumps)
    private var curBassStrength: Float = 0.68f
    private var tgtBassStrength: Float = 0.68f
    private var curMidStrength: Float = 0.68f
    private var tgtMidStrength: Float = 0.68f
    private var curAirStrength: Float = 0.68f
    private var tgtAirStrength: Float = 0.68f
    private var curMidWidth: Float = 1.18f
    private var tgtMidWidth: Float = 1.18f
    private var curAirWidth: Float = 1.28f
    private var tgtAirWidth: Float = 1.28f
    private var curAmbienceGain: Float = 0.035f
    private var tgtAmbienceGain: Float = 0.035f
    private var curOutputGain: Float = 0.92f
    private var tgtOutputGain: Float = 0.92f
    private var curOutputBassScale: Float = 1f
    private var tgtOutputBassScale: Float = 1f
    private var curOutputSpatialScale: Float = 1f
    private var tgtOutputSpatialScale: Float = 1f

    // 1-pole crossover, ambience band-limit & envelope coefficients
    private var alphaLow: Float = 0.0156f
    private var alphaAir: Float = 0.342f
    private var alphaAmbHp: Float = 0.051f
    private var alphaAmbLp: Float = 0.513f
    private var alphaParamBlock: Float = 0.05f

    // Block-rate sonic-signature analysis & per-sample limiter coefficients
    private var alphaSpectralRmsBlock: Float = 0.003f
    private var alphaPeakAttackBlock: Float = 0.25f
    private var alphaPeakReleaseBlock: Float = 0.007f
    private var alphaAdaptiveDownBlock: Float = 0.038f
    private var alphaAdaptiveUpBlock: Float = 0.0011f
    private var alphaMasterLimAttack: Float = 0.065f
    private var alphaMasterLimRelease: Float = 0.00021f

    // Real-time spectral energy & dynamic headroom states
    private var rmsLowSq: Float = 0f
    private var rmsMidSq: Float = 0f
    private var rmsAirSq: Float = 0f
    private var fastLowPeak: Float = 0f
    private var fastFullPeak: Float = 0f
    private var curAdaptiveBassScale: Float = 1f
    private var curAdaptiveAirScale: Float = 1f
    private var masterLimiterGain: Float = 1f
    private var antiDenormalSign: Float = ANTI_DENORMAL_OFFSET

    // Reusable bulk I/O scratch buffer (eliminates per-sample DirectByteBuffer JNI overhead)
    private var ioScratchBytes: ByteArray = ByteArray(IO_SCRATCH_BYTES)

    /** Exposed internally for deterministic DSP unit tests. */
    internal val currentAdaptiveBassScaleForTest: Double
        get() = curAdaptiveBassScale.toDouble()

    internal val currentAdaptiveAirScaleForTest: Double
        get() = curAdaptiveAirScale.toDouble()

    // 1-pole crossover & ambience filter memory (Left / Right)
    private var lpLowL = 0f
    private var lpLowR = 0f
    private var lpAirL = 0f
    private var lpAirR = 0f
    private var ambHpL = 0f
    private var ambHpR = 0f
    private var ambLpL = 0f
    private var ambLpR = 0f

    // Precomputed flat Float biquad coefficients (computed ONCE in onConfigure — zero audio-thread allocs)
    // 1. Sub-bass punch (60 Hz peak)
    private var subB0 = 1f; private var subB1 = 0f; private var subB2 = 0f; private var subA1 = 0f; private var subA2 = 0f
    // 2. Warm low-shelf (105 Hz)
    private var lsB0 = 1f; private var lsB1 = 0f; private var lsB2 = 0f; private var lsA1 = 0f; private var lsA2 = 0f
    // 3. Low-mid de-mud carve (260 Hz)
    private var mudB0 = 1f; private var mudB1 = 0f; private var mudB2 = 0f; private var mudA1 = 0f; private var mudA2 = 0f
    // 4. Vocal presence clarity (3.0 kHz)
    private var presB0 = 1f; private var presB1 = 0f; private var presB2 = 0f; private var presA1 = 0f; private var presA2 = 0f
    // 5. Open-air high shelf (10.5 kHz)
    private var airB0 = 1f; private var airB1 = 0f; private var airB2 = 0f; private var airA1 = 0f; private var airA2 = 0f

    // Biquad delay states (Direct Form II Transposed — flat primitives for register hoisting)
    private var subZ1L = 0f; private var subZ2L = 0f; private var subZ1R = 0f; private var subZ2R = 0f
    private var lsZ1L = 0f; private var lsZ2L = 0f; private var lsZ1R = 0f; private var lsZ2R = 0f
    private var mudZ1L = 0f; private var mudZ2L = 0f; private var mudZ1R = 0f; private var mudZ2R = 0f
    private var presZ1L = 0f; private var presZ2L = 0f; private var presZ1R = 0f; private var presZ2R = 0f
    private var airZ1L = 0f; private var airZ2L = 0f; private var airZ1R = 0f; private var airZ2R = 0f

    // Subtle open-air stereo ambience delay ring buffers (sized dynamically for sample rate)
    private var delayBufL = FloatArray(1024)
    private var delayBufR = FloatArray(1024)
    private var delayMask = 1023
    private var delayWritePos = 0
    private var tapLSamples = 541
    private var tapRSamples = 719

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val inChannels = inputAudioFormat.channelCount
        val inRate = inputAudioFormat.sampleRate
        if (inChannels !in 1..8 || inRate <= 0) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return try {
            channelCount = inChannels
            sampleRateHz = inRate.toDouble().coerceIn(8_000.0, 384_000.0)
            pcmEncoding = encoding

            configureRatesAndReferenceFilters(sampleRateHz)
            resetDspMemory()

            val snap = controller.currentSnapshot
            val initialLevel = if (!snap.bypassedByBitPerfect && channelCount >= 2) {
                snap.zuneEffectLevel.coerceIn(0, 2)
            } else {
                0
            }
            activeLevel = initialLevel
            activeOutputProfile = snap.outputProfile
            applyOutputProfile(snap.outputProfile, snapImmediately = true)
            applyLevelProfile(initialLevel.coerceAtLeast(1), snapImmediately = true)
            targetWet = if (initialLevel > 0) 1f else 0f
            currentWet = targetWet
            inputAudioFormat
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "ZuneEffect onConfigure failed; bypassing processor safely", t)
            resetDspMemory()
            activeLevel = 0
            currentWet = 0f
            targetWet = 0f
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun onFlush() {
        resetDspMemory()
    }

    override fun onReset() {
        resetDspMemory()
        currentWet = 0f
        targetWet = 0f
        activeLevel = 0
    }

    private fun configureRatesAndReferenceFilters(sr: Double) {
        // 25 ms clickless wet/dry crossfade
        wetRampStep = (1.0 / (0.025 * sr).coerceAtLeast(64.0)).toFloat()

        // 1-pole crossover & ambience band-limiting coefficients
        alphaLow = (1.0 - exp(-2.0 * PI * 120.0 / sr)).toFloat()
        alphaAir = (1.0 - exp(-2.0 * PI * 3200.0 / sr)).toFloat()
        alphaAmbHp = (1.0 - exp(-2.0 * PI * 400.0 / sr)).toFloat()
        alphaAmbLp = (1.0 - exp(-2.0 * PI * 5500.0 / sr)).toFloat()

        // Block-rate (every CONTROL_BLOCK_FRAMES samples) smoothing & spectral analysis coefficients
        val blockDurationSec = CONTROL_BLOCK_FRAMES.toDouble() / sr
        alphaParamBlock = (1.0 - exp(-blockDurationSec / 0.020)).toFloat().coerceIn(0.01f, 0.5f)
        alphaSpectralRmsBlock = (1.0 - exp(-blockDurationSec / 0.42)).toFloat().coerceIn(0.0005f, 0.2f)
        alphaPeakAttackBlock = (1.0 - exp(-blockDurationSec / 0.006)).toFloat().coerceIn(0.02f, 0.85f)
        alphaPeakReleaseBlock = (1.0 - exp(-blockDurationSec / 0.200)).toFloat().coerceIn(0.001f, 0.2f)
        alphaAdaptiveDownBlock = (1.0 - exp(-blockDurationSec / 0.035)).toFloat().coerceIn(0.005f, 0.5f)
        alphaAdaptiveUpBlock = (1.0 - exp(-blockDurationSec / 1.10)).toFloat().coerceIn(0.0003f, 0.1f)

        // Stereo-linked true envelope master limiter (~0.3 ms attack / ~100 ms release)
        alphaMasterLimAttack = (1.0 - exp(-1.0 / (0.0003 * sr).coerceAtLeast(1.0))).toFloat()
        alphaMasterLimRelease = (1.0 - exp(-1.0 / (0.100 * sr).coerceAtLeast(1.0))).toFloat()

        // Precompute fixed max-strength reference biquads once per format configuration:
        // Level 1 & Level 2 smoothly scale their parallel deltas without ever jumping coefficients.
        val sub = PeqMath.computeCoefficients(
            band = PeqBand(0, 60f, 3.0f, 0.90f, PeqFilterType.PEAKING, true),
            sampleRateHz = sr
        )
        subB0 = sub.b0.toFloat(); subB1 = sub.b1.toFloat(); subB2 = sub.b2.toFloat()
        subA1 = sub.a1.toFloat(); subA2 = sub.a2.toFloat()

        val ls = PeqMath.computeCoefficients(
            band = PeqBand(1, 105f, 1.4f, 0.72f, PeqFilterType.LOW_SHELF, true),
            sampleRateHz = sr
        )
        lsB0 = ls.b0.toFloat(); lsB1 = ls.b1.toFloat(); lsB2 = ls.b2.toFloat()
        lsA1 = ls.a1.toFloat(); lsA2 = ls.a2.toFloat()

        val mud = PeqMath.computeCoefficients(
            band = PeqBand(2, 260f, -1.4f, 1.15f, PeqFilterType.PEAKING, true),
            sampleRateHz = sr
        )
        mudB0 = mud.b0.toFloat(); mudB1 = mud.b1.toFloat(); mudB2 = mud.b2.toFloat()
        mudA1 = mud.a1.toFloat(); mudA2 = mud.a2.toFloat()

        val pres = PeqMath.computeCoefficients(
            band = PeqBand(3, 3000f, 1.4f, 1.15f, PeqFilterType.PEAKING, true),
            sampleRateHz = sr
        )
        presB0 = pres.b0.toFloat(); presB1 = pres.b1.toFloat(); presB2 = pres.b2.toFloat()
        presA1 = pres.a1.toFloat(); presA2 = pres.a2.toFloat()

        val air = PeqMath.computeCoefficients(
            band = PeqBand(4, 10500f, 2.6f, 0.72f, PeqFilterType.HIGH_SHELF, true),
            sampleRateHz = sr
        )
        airB0 = air.b0.toFloat(); airB1 = air.b1.toFloat(); airB2 = air.b2.toFloat()
        airA1 = air.a1.toFloat(); airA2 = air.a2.toFloat()

        // Asymmetric prime-spaced subtle open-air stereo ambience taps (11.3 ms L / 14.9 ms R)
        tapLSamples = (0.0113 * sr).roundToInt().coerceAtLeast(32)
        tapRSamples = (0.0149 * sr).roundToInt().coerceAtLeast(48)
        var bufSize = 1024
        val needed = tapRSamples + 64
        while (bufSize < needed) {
            bufSize = bufSize shl 1
        }
        if (delayBufL.size != bufSize) {
            delayBufL = FloatArray(bufSize)
            delayBufR = FloatArray(bufSize)
        }
        delayMask = bufSize - 1
    }

    private fun applyOutputProfile(profile: AudioOutputAcousticProfile, snapImmediately: Boolean) {
        when (profile) {
            AudioOutputAcousticProfile.HEADPHONES_OR_DAC -> {
                tgtOutputBassScale = 1.0f
                tgtOutputSpatialScale = 1.0f
            }
            AudioOutputAcousticProfile.EXTERNAL_SPEAKER_OR_CAR -> {
                tgtOutputBassScale = 0.80f
                tgtOutputSpatialScale = 0.55f
            }
            AudioOutputAcousticProfile.BUILTIN_SPEAKER -> {
                tgtOutputBassScale = 0.35f
                tgtOutputSpatialScale = 0.70f
            }
        }
        if (snapImmediately) {
            curOutputBassScale = tgtOutputBassScale
            curOutputSpatialScale = tgtOutputSpatialScale
        }
    }

    private fun applyLevelProfile(level: Int, snapImmediately: Boolean) {
        val profile = LEVEL_PROFILES[(level - 1).coerceIn(0, LEVEL_PROFILES.lastIndex)]
        tgtBassStrength = profile.bassStrength
        tgtMidStrength = profile.midStrength
        tgtAirStrength = profile.airStrength
        tgtMidWidth = profile.midStereoWidth
        tgtAirWidth = profile.airStereoWidth
        tgtAmbienceGain = profile.ambienceGain
        tgtOutputGain = profile.outputMakeupGain

        if (snapImmediately) {
            curBassStrength = tgtBassStrength
            curMidStrength = tgtMidStrength
            curAirStrength = tgtAirStrength
            curMidWidth = tgtMidWidth
            curAirWidth = tgtAirWidth
            curAmbienceGain = tgtAmbienceGain
            curOutputGain = tgtOutputGain
        }
    }

    private fun resetDspMemory() {
        lpLowL = 0f; lpLowR = 0f
        lpAirL = 0f; lpAirR = 0f
        ambHpL = 0f; ambHpR = 0f
        ambLpL = 0f; ambLpR = 0f
        subZ1L = 0f; subZ2L = 0f; subZ1R = 0f; subZ2R = 0f
        lsZ1L = 0f; lsZ2L = 0f; lsZ1R = 0f; lsZ2R = 0f
        mudZ1L = 0f; mudZ2L = 0f; mudZ1R = 0f; mudZ2R = 0f
        presZ1L = 0f; presZ2L = 0f; presZ1R = 0f; presZ2R = 0f
        airZ1L = 0f; airZ2L = 0f; airZ1R = 0f; airZ2R = 0f
        rmsLowSq = 0f
        rmsMidSq = 0f
        rmsAirSq = 0f
        fastLowPeak = 0f
        fastFullPeak = 0f
        curAdaptiveBassScale = curOutputBassScale.coerceIn(0.10f, 1.0f)
        curAdaptiveAirScale = 1.0f
        masterLimiterGain = 1.0f
        delayBufL.fill(0f)
        delayBufR.fill(0f)
        delayWritePos = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val startPos = inputBuffer.position()
        val out = replaceOutputBuffer(remaining)
        // Android MediaCodec PCM buffers arrive tagged BIG_ENDIAN despite containing native
        // Little-Endian PCM bytes. Always keep output in nativeOrder() and decode/encode explicitly.
        if (out.order() != ByteOrder.nativeOrder()) {
            out.order(ByteOrder.nativeOrder())
        }

        // Stereo-only DSP: immediately force bit-exact passthrough for mono or invalid channel layouts
        if (channelCount < 2) {
            activeLevel = 0
            targetWet = 0f
            currentWet = 0f
            out.put(inputBuffer)
            out.flip()
            return
        }

        val snap = controller.currentSnapshot
        val desiredLevel = if (!snap.bypassedByBitPerfect) {
            snap.zuneEffectLevel.coerceIn(0, 2)
        } else {
            0
        }

        if (snap.outputProfile != activeOutputProfile) {
            activeOutputProfile = snap.outputProfile
            applyOutputProfile(snap.outputProfile, snapImmediately = currentWet == 0f)
        }

        if (desiredLevel > 0 && desiredLevel != activeLevel) {
            val wasOff = currentWet == 0f
            if (wasOff) {
                resetDspMemory()
            }
            activeLevel = desiredLevel
            applyLevelProfile(desiredLevel, snapImmediately = wasOff)
        } else if (desiredLevel == 0) {
            activeLevel = 0
        }

        targetWet = if (desiredLevel > 0) 1f else 0f

        // Bit-exact zero-modification passthrough when off (after crossfade completes) or Bit-Perfect
        if (targetWet == 0f && currentWet == 0f) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        try {
            when (pcmEncoding) {
                C.ENCODING_PCM_16BIT -> processPcm16(inputBuffer, out)
                C.ENCODING_PCM_FLOAT -> processPcmFloat(inputBuffer, out)
                else -> out.put(inputBuffer)
            }
            // Guarantee 100% consumption of inputBuffer so DefaultAudioSink never spins on trailing bytes
            while (inputBuffer.hasRemaining() && out.hasRemaining()) {
                out.put(inputBuffer.get())
            }
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "ZuneEffect queueInput failed; falling back to bit-exact PCM passthrough", t)
            resetDspMemory()
            currentWet = 0f
            targetWet = 0f
            activeLevel = 0
            inputBuffer.position(startPos)
            out.clear()
            out.put(inputBuffer)
        }
        out.flip()
    }

    private fun processPcm16(input: ByteBuffer, output: ByteBuffer) {
        val bytesPerFrame = channelCount * 2
        if (bytesPerFrame < 4) {
            output.put(input)
            return
        }
        if (ioScratchBytes.size < bytesPerFrame) {
            ioScratchBytes = ByteArray(bytesPerFrame * 64)
        }
        val ioBuf = ioScratchBytes
        val framesPerChunk = (ioBuf.size / bytesPerFrame).coerceAtLeast(1)
        var framesRemaining = input.remaining() / bytesPerFrame

        // Hoist ALL hot coefficients and DSP state into local JVM/ART CPU registers
        val aLow = alphaLow
        val aAir = alphaAir
        val aAmbHp = alphaAmbHp
        val aAmbLp = alphaAmbLp
        val aLimAtk = alphaMasterLimAttack
        val aLimRel = alphaMasterLimRelease
        val wetStep = wetRampStep
        val tgtWet = targetWet

        val sB0 = subB0; val sB1 = subB1; val sB2 = subB2; val sA1 = subA1; val sA2 = subA2
        val lB0 = lsB0; val lB1 = lsB1; val lB2 = lsB2; val lA1 = lsA1; val lA2 = lsA2
        val mB0 = mudB0; val mB1 = mudB1; val mB2 = mudB2; val mA1 = mudA1; val mA2 = mudA2
        val pB0 = presB0; val pB1 = presB1; val pB2 = presB2; val pA1 = presA1; val pA2 = presA2
        val hB0 = airB0; val hB1 = airB1; val hB2 = airB2; val hA1 = airA1; val hA2 = airA2

        val dBufL = delayBufL
        val dBufR = delayBufR
        val dMask = delayMask
        val tL = tapLSamples
        val tR = tapRSamples
        var wPos = delayWritePos

        var wet = currentWet
        var lpLowL = this.lpLowL; var lpLowR = this.lpLowR
        var lpAirL = this.lpAirL; var lpAirR = this.lpAirR
        var ambHpL = this.ambHpL; var ambHpR = this.ambHpR
        var ambLpL = this.ambLpL; var ambLpR = this.ambLpR

        var sZ1L = subZ1L; var sZ2L = subZ2L; var sZ1R = subZ1R; var sZ2R = subZ2R
        var lZ1L = lsZ1L; var lZ2L = lsZ2L; var lZ1R = lsZ1R; var lZ2R = lsZ2R
        var mZ1L = mudZ1L; var mZ2L = mudZ2L; var mZ1R = mudZ1R; var mZ2R = mudZ2R
        var pZ1L = presZ1L; var pZ2L = presZ2L; var pZ1R = presZ1R; var pZ2R = presZ2R
        var hZ1L = airZ1L; var hZ2L = airZ2L; var hZ1R = airZ1R; var hZ2R = airZ2R
        var limGain = masterLimiterGain

        var bassDeltaGain = curBassStrength * curAdaptiveBassScale
        var midDeltaGain = curMidStrength
        var airDeltaGain = curAirStrength * curAdaptiveAirScale
        var effMidWidth = 1f + (curMidWidth - 1f) * curOutputSpatialScale
        var effAirWidth = 1f + (curAirWidth - 1f) * curOutputSpatialScale
        var effAmbGain = curAmbienceGain * curOutputSpatialScale
        var outGain = curOutputGain

        var blockSumLowSq = 0f
        var blockSumMidSq = 0f
        var blockSumAirSq = 0f
        var blockMaxLow = 0f
        var blockMaxFull = 0f
        var blockCount = 0
        var adSign = antiDenormalSign
        var poisoned = false

        while (framesRemaining > 0) {
            val framesNow = min(framesRemaining, framesPerChunk)
            val chunkBytes = framesNow * bytesPerFrame
            input.get(ioBuf, 0, chunkBytes)

            var offset = 0
            for (f in 0 until framesNow) {
                val rawLShort = (ioBuf[offset + 1].toInt() shl 8) or (ioBuf[offset].toInt() and 0xFF)
                val rawRShort = (ioBuf[offset + 3].toInt() shl 8) or (ioBuf[offset + 2].toInt() and 0xFF)
                val inL = rawLShort * INV_PCM16_SCALE
                val inR = rawRShort * INV_PCM16_SCALE

                // Smooth clickless wet/dry crossfade
                if (wet != tgtWet) {
                    wet = if (wet < tgtWet) {
                        val nw = wet + wetStep
                        if (nw > tgtWet) tgtWet else nw
                    } else {
                        val nw = wet - wetStep
                        if (nw < tgtWet) tgtWet else nw
                    }
                }

                // Alternate tiny sub-audible DC anti-denormal offset (prevents ARM/x86 denormal stalls with zero branches)
                adSign = -adSign
                val xL = inL + adSign
                val xR = inR + adSign

                // 1. Sub-120 Hz & 3.2 kHz analysis split + mono-anchored low-end
                lpLowL += aLow * (xL - lpLowL)
                lpLowR += aLow * (xR - lpLowR)
                val upperL = xL - lpLowL
                val upperR = xR - lpLowR
                lpAirL += aAir * (upperL - lpAirL)
                lpAirR += aAir * (upperR - lpAirR)
                val airProbeL = upperL - lpAirL
                val airProbeR = upperR - lpAirR

                // Accumulate block spectral stats (evaluated once every CONTROL_BLOCK_FRAMES)
                blockSumLowSq += lpLowL * lpLowL + lpLowR * lpLowR
                blockSumMidSq += lpAirL * lpAirL + lpAirR * lpAirR
                blockSumAirSq += airProbeL * airProbeL + airProbeR * airProbeR
                val aLo = max(abs(lpLowL), abs(lpLowR))
                if (aLo > blockMaxLow) blockMaxLow = aLo
                val aFull = max(abs(inL), abs(inR))
                if (aFull > blockMaxFull) blockMaxFull = aFull
                blockCount++

                if (blockCount >= CONTROL_BLOCK_FRAMES) {
                    updateBlockAdaptation(
                        blockCount = blockCount,
                        sumLowSq = blockSumLowSq,
                        sumMidSq = blockSumMidSq,
                        sumAirSq = blockSumAirSq,
                        maxLow = blockMaxLow,
                        maxFull = blockMaxFull
                    )
                    bassDeltaGain = curBassStrength * curAdaptiveBassScale
                    midDeltaGain = curMidStrength
                    airDeltaGain = curAirStrength * curAdaptiveAirScale
                    effMidWidth = 1f + (curMidWidth - 1f) * curOutputSpatialScale
                    effAirWidth = 1f + (curAirWidth - 1f) * curOutputSpatialScale
                    effAmbGain = curAmbienceGain * curOutputSpatialScale
                    outGain = curOutputGain
                    blockSumLowSq = 0f
                    blockSumMidSq = 0f
                    blockSumAirSq = 0f
                    blockMaxLow = 0f
                    blockMaxFull = 0f
                    blockCount = 0
                }

                // 2. Phase-coherent mono-anchored sub-bass (< 120 Hz)
                val lowMid = 0.5f * (lpLowL + lpLowR)
                val lowSide = 0.5f * (lpLowL - lpLowR)
                val anchoredL = (lowMid + lowSide * 0.25f) + upperL
                val anchoredR = (lowMid - lowSide * 0.25f) + upperR

                // 3. Coherent full-band Biquad EQ cascade with smooth parallel adaptive deltas
                // 3a. Sub punch (60 Hz) + warm low shelf (105 Hz) -> adaptive bass delta
                val subOutL = sB0 * anchoredL + sZ1L
                sZ1L = sB1 * anchoredL - sA1 * subOutL + sZ2L
                sZ2L = sB2 * anchoredL - sA2 * subOutL
                val lsOutL = lB0 * subOutL + lZ1L
                lZ1L = lB1 * subOutL - lA1 * lsOutL + lZ2L
                lZ2L = lB2 * subOutL - lA2 * lsOutL
                val eqLowL = anchoredL + (lsOutL - anchoredL) * bassDeltaGain

                val subOutR = sB0 * anchoredR + sZ1R
                sZ1R = sB1 * anchoredR - sA1 * subOutR + sZ2R
                sZ2R = sB2 * anchoredR - sA2 * subOutR
                val lsOutR = lB0 * subOutR + lZ1R
                lZ1R = lB1 * subOutR - lA1 * lsOutR + lZ2R
                lZ2R = lB2 * subOutR - lA2 * lsOutR
                val eqLowR = anchoredR + (lsOutR - anchoredR) * bassDeltaGain

                // 3b. Low-mid de-mud (260 Hz) + vocal presence (3.0 kHz) -> smooth mid delta
                val mudOutL = mB0 * eqLowL + mZ1L
                mZ1L = mB1 * eqLowL - mA1 * mudOutL + mZ2L
                mZ2L = mB2 * eqLowL - mA2 * mudOutL
                val presOutL = pB0 * mudOutL + pZ1L
                pZ1L = pB1 * mudOutL - pA1 * presOutL + pZ2L
                pZ2L = pB2 * mudOutL - pA2 * presOutL
                val eqMidL = eqLowL + (presOutL - eqLowL) * midDeltaGain

                val mudOutR = mB0 * eqLowR + mZ1R
                mZ1R = mB1 * eqLowR - mA1 * mudOutR + mZ2R
                mZ2R = mB2 * eqLowR - mA2 * mudOutR
                val presOutR = pB0 * mudOutR + pZ1R
                pZ1R = pB1 * mudOutR - pA1 * presOutR + pZ2R
                pZ2R = pB2 * mudOutR - pA2 * presOutR
                val eqMidR = eqLowR + (presOutR - eqLowR) * midDeltaGain

                // 3c. Content-adaptive open-air high shelf (10.5 kHz) -> smooth air delta
                val airOutL = hB0 * eqMidL + hZ1L
                hZ1L = hB1 * eqMidL - hA1 * airOutL + hZ2L
                hZ2L = hB2 * eqMidL - hA2 * airOutL
                val tonedL = eqMidL + (airOutL - eqMidL) * airDeltaGain

                val airOutR = hB0 * eqMidR + hZ1R
                hZ1R = hB1 * eqMidR - hA1 * airOutR + hZ2R
                hZ2R = hB2 * eqMidR - hA2 * airOutR
                val tonedR = eqMidR + (airOutR - eqMidR) * airDeltaGain

                // 4. Phase-safe frequency-selective Mid/Side stage expansion (zero comb filtering)
                val tMid = 0.5f * (tonedL + tonedR)
                val tSide = 0.5f * (tonedL - tonedR)
                // Gently widen side channel using weighted mid/air stereo width while keeping bass anchored
                val airSide = 0.5f * (airProbeL - airProbeR)
                val expandedSide = tSide * effMidWidth + airSide * (effAirWidth - effMidWidth) * 0.5f

                // 5. Subtle band-limited open-air stereo ambience (zero ringing, 2 array reads)
                ambHpL += aAmbHp * (tonedL - ambHpL)
                ambHpR += aAmbHp * (tonedR - ambHpR)
                val hpL = tonedL - ambHpL
                val hpR = tonedR - ambHpR
                ambLpL += aAmbLp * (hpL - ambLpL)
                ambLpR += aAmbLp * (hpR - ambLpR)

                dBufL[wPos] = ambLpL
                dBufR[wPos] = ambLpR
                val ambL = dBufR[(wPos - tL) and dMask] * effAmbGain
                val ambR = dBufL[(wPos - tR) and dMask] * effAmbGain
                wPos = (wPos + 1) and dMask

                val wetL = (tMid + expandedSide + ambL) * outGain
                val wetR = (tMid - expandedSide + ambR) * outGain

                val dryMix = 1f - wet
                val mixedL = inL * dryMix + wetL * wet
                val mixedR = inR * dryMix + wetR * wet

                // 6. Stereo-linked transparent envelope peak limiter + soft emergency ceiling
                val peak = max(abs(mixedL), abs(mixedR))
                val desiredLim = if (peak > MASTER_LIMITER_THRESHOLD) {
                    MASTER_LIMITER_THRESHOLD / peak
                } else {
                    1f
                }
                val limAlpha = if (desiredLim < limGain) aLimAtk else aLimRel
                limGain += limAlpha * (desiredLim - limGain)

                var outL = mixedL * limGain
                var outR = mixedR * limGain

                // Inline emergency ceiling (only active above 0.95f)
                val absOutL = abs(outL)
                if (absOutL > SAFETY_CEILING_THRESHOLD) {
                    val ex = (absOutL - SAFETY_CEILING_THRESHOLD) * INV_SAFETY_HEADROOM
                    val t = if (ex >= 3f) 1f else {
                        val e2 = ex * ex
                        (ex * (27f + e2)) / (27f + 9f * e2)
                    }
                    val lim = SAFETY_CEILING_THRESHOLD + SAFETY_CEILING_HEADROOM * t
                    outL = if (outL >= 0f) lim else -lim
                }
                val absOutR = abs(outR)
                if (absOutR > SAFETY_CEILING_THRESHOLD) {
                    val ex = (absOutR - SAFETY_CEILING_THRESHOLD) * INV_SAFETY_HEADROOM
                    val t = if (ex >= 3f) 1f else {
                        val e2 = ex * ex
                        (ex * (27f + e2)) / (27f + 9f * e2)
                    }
                    val lim = SAFETY_CEILING_THRESHOLD + SAFETY_CEILING_HEADROOM * t
                    outR = if (outR >= 0f) lim else -lim
                }

                // Fast branchless-friendly PCM16 quantize & clamp
                var sL = (outL * 32767f).toInt()
                if (sL > 32767) sL = 32767 else if (sL < -32768) sL = -32768
                var sR = (outR * 32767f).toInt()
                if (sR > 32767) sR = 32767 else if (sR < -32768) sR = -32768

                ioBuf[offset] = (sL and 0xFF).toByte()
                ioBuf[offset + 1] = ((sL ushr 8) and 0xFF).toByte()
                ioBuf[offset + 2] = (sR and 0xFF).toByte()
                ioBuf[offset + 3] = ((sR ushr 8) and 0xFF).toByte()

                offset += bytesPerFrame
            }

            if (!sZ1L.isFinite() || !lZ1L.isFinite() || !mZ1L.isFinite() || !pZ1L.isFinite() || !hZ1L.isFinite() || !limGain.isFinite()) {
                poisoned = true
            }
            output.put(ioBuf, 0, chunkBytes)
            framesRemaining -= framesNow
        }

        // Write back register-hoisted state once per buffer
        if (poisoned) {
            resetDspMemory()
        } else {
            this.currentWet = wet
            this.delayWritePos = wPos
            this.lpLowL = lpLowL; this.lpLowR = lpLowR
            this.lpAirL = lpAirL; this.lpAirR = lpAirR
            this.ambHpL = ambHpL; this.ambHpR = ambHpR
            this.ambLpL = ambLpL; this.ambLpR = ambLpR
            this.subZ1L = sZ1L; this.subZ2L = sZ2L; this.subZ1R = sZ1R; this.subZ2R = sZ2R
            this.lsZ1L = lZ1L; this.lsZ2L = lZ2L; this.lsZ1R = lZ1R; this.lsZ2R = lZ2R
            this.mudZ1L = mZ1L; this.mudZ2L = mZ2L; this.mudZ1R = mZ1R; this.mudZ2R = mZ2R
            this.presZ1L = pZ1L; this.presZ2L = pZ2L; this.presZ1R = pZ1R; this.presZ2R = pZ2R
            this.airZ1L = hZ1L; this.airZ2L = hZ2L; this.airZ1R = hZ1R; this.airZ2R = hZ2R
            this.masterLimiterGain = limGain
            this.antiDenormalSign = adSign
            if (blockCount > 0) {
                updateBlockAdaptation(
                    blockCount = blockCount,
                    sumLowSq = blockSumLowSq,
                    sumMidSq = blockSumMidSq,
                    sumAirSq = blockSumAirSq,
                    maxLow = blockMaxLow,
                    maxFull = blockMaxFull
                )
            }
        }

        while (input.hasRemaining() && output.hasRemaining()) {
            output.put(input.get())
        }
    }

    private fun processPcmFloat(input: ByteBuffer, output: ByteBuffer) {
        val bytesPerFrame = channelCount * 4
        if (bytesPerFrame < 8) {
            output.put(input)
            return
        }
        if (ioScratchBytes.size < bytesPerFrame) {
            ioScratchBytes = ByteArray(bytesPerFrame * 64)
        }
        val ioBuf = ioScratchBytes
        val framesPerChunk = (ioBuf.size / bytesPerFrame).coerceAtLeast(1)
        var framesRemaining = input.remaining() / bytesPerFrame

        // Hoist ALL hot coefficients and DSP state into local JVM/ART CPU registers
        val aLow = alphaLow
        val aAir = alphaAir
        val aAmbHp = alphaAmbHp
        val aAmbLp = alphaAmbLp
        val aLimAtk = alphaMasterLimAttack
        val aLimRel = alphaMasterLimRelease
        val wetStep = wetRampStep
        val tgtWet = targetWet

        val sB0 = subB0; val sB1 = subB1; val sB2 = subB2; val sA1 = subA1; val sA2 = subA2
        val lB0 = lsB0; val lB1 = lsB1; val lB2 = lsB2; val lA1 = lsA1; val lA2 = lsA2
        val mB0 = mudB0; val mB1 = mudB1; val mB2 = mudB2; val mA1 = mudA1; val mA2 = mudA2
        val pB0 = presB0; val pB1 = presB1; val pB2 = presB2; val pA1 = presA1; val pA2 = presA2
        val hB0 = airB0; val hB1 = airB1; val hB2 = airB2; val hA1 = airA1; val hA2 = airA2

        val dBufL = delayBufL
        val dBufR = delayBufR
        val dMask = delayMask
        val tL = tapLSamples
        val tR = tapRSamples
        var wPos = delayWritePos

        var wet = currentWet
        var lpLowL = this.lpLowL; var lpLowR = this.lpLowR
        var lpAirL = this.lpAirL; var lpAirR = this.lpAirR
        var ambHpL = this.ambHpL; var ambHpR = this.ambHpR
        var ambLpL = this.ambLpL; var ambLpR = this.ambLpR

        var sZ1L = subZ1L; var sZ2L = subZ2L; var sZ1R = subZ1R; var sZ2R = subZ2R
        var lZ1L = lsZ1L; var lZ2L = lsZ2L; var lZ1R = lsZ1R; var lZ2R = lsZ2R
        var mZ1L = mudZ1L; var mZ2L = mudZ2L; var mZ1R = mudZ1R; var mZ2R = mudZ2R
        var pZ1L = presZ1L; var pZ2L = presZ2L; var pZ1R = presZ1R; var pZ2R = presZ2R
        var hZ1L = airZ1L; var hZ2L = airZ2L; var hZ1R = airZ1R; var hZ2R = airZ2R
        var limGain = masterLimiterGain

        var bassDeltaGain = curBassStrength * curAdaptiveBassScale
        var midDeltaGain = curMidStrength
        var airDeltaGain = curAirStrength * curAdaptiveAirScale
        var effMidWidth = 1f + (curMidWidth - 1f) * curOutputSpatialScale
        var effAirWidth = 1f + (curAirWidth - 1f) * curOutputSpatialScale
        var effAmbGain = curAmbienceGain * curOutputSpatialScale
        var outGain = curOutputGain

        var blockSumLowSq = 0f
        var blockSumMidSq = 0f
        var blockSumAirSq = 0f
        var blockMaxLow = 0f
        var blockMaxFull = 0f
        var blockCount = 0
        var adSign = antiDenormalSign
        var poisoned = false

        while (framesRemaining > 0) {
            val framesNow = min(framesRemaining, framesPerChunk)
            val chunkBytes = framesNow * bytesPerFrame
            input.get(ioBuf, 0, chunkBytes)

            var offset = 0
            for (f in 0 until framesNow) {
                val bitsL = (ioBuf[offset].toInt() and 0xFF) or
                    ((ioBuf[offset + 1].toInt() and 0xFF) shl 8) or
                    ((ioBuf[offset + 2].toInt() and 0xFF) shl 16) or
                    ((ioBuf[offset + 3].toInt() and 0xFF) shl 24)
                val bitsR = (ioBuf[offset + 4].toInt() and 0xFF) or
                    ((ioBuf[offset + 5].toInt() and 0xFF) shl 8) or
                    ((ioBuf[offset + 6].toInt() and 0xFF) shl 16) or
                    ((ioBuf[offset + 7].toInt() and 0xFF) shl 24)
                val fL = Float.fromBits(bitsL)
                val fR = Float.fromBits(bitsR)
                val inL = if (fL.isFinite()) {
                    if (fL > 4f) 4f else if (fL < -4f) -4f else fL
                } else {
                    0f
                }
                val inR = if (fR.isFinite()) {
                    if (fR > 4f) 4f else if (fR < -4f) -4f else fR
                } else {
                    0f
                }

                if (wet != tgtWet) {
                    wet = if (wet < tgtWet) {
                        val nw = wet + wetStep
                        if (nw > tgtWet) tgtWet else nw
                    } else {
                        val nw = wet - wetStep
                        if (nw < tgtWet) tgtWet else nw
                    }
                }

                adSign = -adSign
                val xL = inL + adSign
                val xR = inR + adSign

                lpLowL += aLow * (xL - lpLowL)
                lpLowR += aLow * (xR - lpLowR)
                val upperL = xL - lpLowL
                val upperR = xR - lpLowR
                lpAirL += aAir * (upperL - lpAirL)
                lpAirR += aAir * (upperR - lpAirR)
                val airProbeL = upperL - lpAirL
                val airProbeR = upperR - lpAirR

                blockSumLowSq += lpLowL * lpLowL + lpLowR * lpLowR
                blockSumMidSq += lpAirL * lpAirL + lpAirR * lpAirR
                blockSumAirSq += airProbeL * airProbeL + airProbeR * airProbeR
                val aLo = max(abs(lpLowL), abs(lpLowR))
                if (aLo > blockMaxLow) blockMaxLow = aLo
                val aFull = max(abs(inL), abs(inR))
                if (aFull > blockMaxFull) blockMaxFull = aFull
                blockCount++

                if (blockCount >= CONTROL_BLOCK_FRAMES) {
                    updateBlockAdaptation(
                        blockCount = blockCount,
                        sumLowSq = blockSumLowSq,
                        sumMidSq = blockSumMidSq,
                        sumAirSq = blockSumAirSq,
                        maxLow = blockMaxLow,
                        maxFull = blockMaxFull
                    )
                    bassDeltaGain = curBassStrength * curAdaptiveBassScale
                    midDeltaGain = curMidStrength
                    airDeltaGain = curAirStrength * curAdaptiveAirScale
                    effMidWidth = 1f + (curMidWidth - 1f) * curOutputSpatialScale
                    effAirWidth = 1f + (curAirWidth - 1f) * curOutputSpatialScale
                    effAmbGain = curAmbienceGain * curOutputSpatialScale
                    outGain = curOutputGain
                    blockSumLowSq = 0f
                    blockSumMidSq = 0f
                    blockSumAirSq = 0f
                    blockMaxLow = 0f
                    blockMaxFull = 0f
                    blockCount = 0
                }

                val lowMid = 0.5f * (lpLowL + lpLowR)
                val lowSide = 0.5f * (lpLowL - lpLowR)
                val anchoredL = (lowMid + lowSide * 0.25f) + upperL
                val anchoredR = (lowMid - lowSide * 0.25f) + upperR

                val subOutL = sB0 * anchoredL + sZ1L
                sZ1L = sB1 * anchoredL - sA1 * subOutL + sZ2L
                sZ2L = sB2 * anchoredL - sA2 * subOutL
                val lsOutL = lB0 * subOutL + lZ1L
                lZ1L = lB1 * subOutL - lA1 * lsOutL + lZ2L
                lZ2L = lB2 * subOutL - lA2 * lsOutL
                val eqLowL = anchoredL + (lsOutL - anchoredL) * bassDeltaGain

                val subOutR = sB0 * anchoredR + sZ1R
                sZ1R = sB1 * anchoredR - sA1 * subOutR + sZ2R
                sZ2R = sB2 * anchoredR - sA2 * subOutR
                val lsOutR = lB0 * subOutR + lZ1R
                lZ1R = lB1 * subOutR - lA1 * lsOutR + lZ2R
                lZ2R = lB2 * subOutR - lA2 * lsOutR
                val eqLowR = anchoredR + (lsOutR - anchoredR) * bassDeltaGain

                val mudOutL = mB0 * eqLowL + mZ1L
                mZ1L = mB1 * eqLowL - mA1 * mudOutL + mZ2L
                mZ2L = mB2 * eqLowL - mA2 * mudOutL
                val presOutL = pB0 * mudOutL + pZ1L
                pZ1L = pB1 * mudOutL - pA1 * presOutL + pZ2L
                pZ2L = pB2 * mudOutL - pA2 * presOutL
                val eqMidL = eqLowL + (presOutL - eqLowL) * midDeltaGain

                val mudOutR = mB0 * eqLowR + mZ1R
                mZ1R = mB1 * eqLowR - mA1 * mudOutR + mZ2R
                mZ2R = mB2 * eqLowR - mA2 * mudOutR
                val presOutR = pB0 * mudOutR + pZ1R
                pZ1R = pB1 * mudOutR - pA1 * presOutR + pZ2R
                pZ2R = pB2 * mudOutR - pA2 * presOutR
                val eqMidR = eqLowR + (presOutR - eqLowR) * midDeltaGain

                val airOutL = hB0 * eqMidL + hZ1L
                hZ1L = hB1 * eqMidL - hA1 * airOutL + hZ2L
                hZ2L = hB2 * eqMidL - hA2 * airOutL
                val tonedL = eqMidL + (airOutL - eqMidL) * airDeltaGain

                val airOutR = hB0 * eqMidR + hZ1R
                hZ1R = hB1 * eqMidR - hA1 * airOutR + hZ2R
                hZ2R = hB2 * eqMidR - hA2 * airOutR
                val tonedR = eqMidR + (airOutR - eqMidR) * airDeltaGain

                val tMid = 0.5f * (tonedL + tonedR)
                val tSide = 0.5f * (tonedL - tonedR)
                val airSide = 0.5f * (airProbeL - airProbeR)
                val expandedSide = tSide * effMidWidth + airSide * (effAirWidth - effMidWidth) * 0.5f

                ambHpL += aAmbHp * (tonedL - ambHpL)
                ambHpR += aAmbHp * (tonedR - ambHpR)
                val hpL = tonedL - ambHpL
                val hpR = tonedR - ambHpR
                ambLpL += aAmbLp * (hpL - ambLpL)
                ambLpR += aAmbLp * (hpR - ambLpR)

                dBufL[wPos] = ambLpL
                dBufR[wPos] = ambLpR
                val ambL = dBufR[(wPos - tL) and dMask] * effAmbGain
                val ambR = dBufL[(wPos - tR) and dMask] * effAmbGain
                wPos = (wPos + 1) and dMask

                val wetL = (tMid + expandedSide + ambL) * outGain
                val wetR = (tMid - expandedSide + ambR) * outGain

                val dryMix = 1f - wet
                val mixedL = inL * dryMix + wetL * wet
                val mixedR = inR * dryMix + wetR * wet

                val peak = max(abs(mixedL), abs(mixedR))
                val desiredLim = if (peak > MASTER_LIMITER_THRESHOLD) {
                    MASTER_LIMITER_THRESHOLD / peak
                } else {
                    1f
                }
                val limAlpha = if (desiredLim < limGain) aLimAtk else aLimRel
                limGain += limAlpha * (desiredLim - limGain)

                var outL = mixedL * limGain
                var outR = mixedR * limGain

                val absOutL = abs(outL)
                if (absOutL > SAFETY_CEILING_THRESHOLD) {
                    val ex = (absOutL - SAFETY_CEILING_THRESHOLD) * INV_SAFETY_HEADROOM
                    val t = if (ex >= 3f) 1f else {
                        val e2 = ex * ex
                        (ex * (27f + e2)) / (27f + 9f * e2)
                    }
                    val lim = SAFETY_CEILING_THRESHOLD + SAFETY_CEILING_HEADROOM * t
                    outL = if (outL >= 0f) lim else -lim
                }
                val absOutR = abs(outR)
                if (absOutR > SAFETY_CEILING_THRESHOLD) {
                    val ex = (absOutR - SAFETY_CEILING_THRESHOLD) * INV_SAFETY_HEADROOM
                    val t = if (ex >= 3f) 1f else {
                        val e2 = ex * ex
                        (ex * (27f + e2)) / (27f + 9f * e2)
                    }
                    val lim = SAFETY_CEILING_THRESHOLD + SAFETY_CEILING_HEADROOM * t
                    outR = if (outR >= 0f) lim else -lim
                }

                val outBitsL = (if (outL.isFinite()) outL else 0f).toRawBits()
                val outBitsR = (if (outR.isFinite()) outR else 0f).toRawBits()
                ioBuf[offset] = (outBitsL and 0xFF).toByte()
                ioBuf[offset + 1] = ((outBitsL ushr 8) and 0xFF).toByte()
                ioBuf[offset + 2] = ((outBitsL ushr 16) and 0xFF).toByte()
                ioBuf[offset + 3] = ((outBitsL ushr 24) and 0xFF).toByte()
                ioBuf[offset + 4] = (outBitsR and 0xFF).toByte()
                ioBuf[offset + 5] = ((outBitsR ushr 8) and 0xFF).toByte()
                ioBuf[offset + 6] = ((outBitsR ushr 16) and 0xFF).toByte()
                ioBuf[offset + 7] = ((outBitsR ushr 24) and 0xFF).toByte()

                offset += bytesPerFrame
            }

            if (!sZ1L.isFinite() || !lZ1L.isFinite() || !mZ1L.isFinite() || !pZ1L.isFinite() || !hZ1L.isFinite() || !limGain.isFinite()) {
                poisoned = true
            }
            output.put(ioBuf, 0, chunkBytes)
            framesRemaining -= framesNow
        }

        if (poisoned) {
            resetDspMemory()
        } else {
            this.currentWet = wet
            this.delayWritePos = wPos
            this.lpLowL = lpLowL; this.lpLowR = lpLowR
            this.lpAirL = lpAirL; this.lpAirR = lpAirR
            this.ambHpL = ambHpL; this.ambHpR = ambHpR
            this.ambLpL = ambLpL; this.ambLpR = ambLpR
            this.subZ1L = sZ1L; this.subZ2L = sZ2L; this.subZ1R = sZ1R; this.subZ2R = sZ2R
            this.lsZ1L = lZ1L; this.lsZ2L = lZ2L; this.lsZ1R = lZ1R; this.lsZ2R = lZ2R
            this.mudZ1L = mZ1L; this.mudZ2L = mZ2L; this.mudZ1R = mZ1R; this.mudZ2R = mZ2R
            this.presZ1L = pZ1L; this.presZ2L = pZ2L; this.presZ1R = pZ1R; this.presZ2R = pZ2R
            this.airZ1L = hZ1L; this.airZ2L = hZ2L; this.airZ1R = hZ1R; this.airZ2R = hZ2R
            this.masterLimiterGain = limGain
            this.antiDenormalSign = adSign
            if (blockCount > 0) {
                updateBlockAdaptation(
                    blockCount = blockCount,
                    sumLowSq = blockSumLowSq,
                    sumMidSq = blockSumMidSq,
                    sumAirSq = blockSumAirSq,
                    maxLow = blockMaxLow,
                    maxFull = blockMaxFull
                )
            }
        }

        while (input.hasRemaining() && output.hasRemaining()) {
            output.put(input.get())
        }
    }

    /**
     * Block-rate (~1.3 ms at 48 kHz) sonic-signature & parameter smoother.
     * Running spectral RMS, sqrt(), and parameter interpolation once per 64 frames cuts CPU cost
     * by > 98% for the control plane while staying completely inaudible and zipper-free.
     */
    private fun updateBlockAdaptation(
        blockCount: Int,
        sumLowSq: Float,
        sumMidSq: Float,
        sumAirSq: Float,
        maxLow: Float,
        maxFull: Float
    ) {
        val invTwoN = 0.5f / blockCount.toFloat()
        val blockLowEnergy = sumLowSq * invTwoN
        val blockMidEnergy = sumMidSq * invTwoN
        val blockAirEnergy = sumAirSq * invTwoN

        val aRms = alphaSpectralRmsBlock
        rmsLowSq += aRms * (blockLowEnergy - rmsLowSq)
        rmsMidSq += aRms * (blockMidEnergy - rmsMidSq)
        rmsAirSq += aRms * (blockAirEnergy - rmsAirSq)
        if (rmsLowSq < 1e-12f) rmsLowSq = 0f
        if (rmsMidSq < 1e-12f) rmsMidSq = 0f
        if (rmsAirSq < 1e-12f) rmsAirSq = 0f

        val lowPeakAlpha = if (maxLow > fastLowPeak) alphaPeakAttackBlock else alphaPeakReleaseBlock
        fastLowPeak += lowPeakAlpha * (maxLow - fastLowPeak)
        val fullPeakAlpha = if (maxFull > fastFullPeak) alphaPeakAttackBlock else alphaPeakReleaseBlock
        fastFullPeak += fullPeakAlpha * (maxFull - fastFullPeak)

        // Smooth level & output-profile parameters
        val pAlpha = alphaParamBlock
        curBassStrength += (tgtBassStrength - curBassStrength) * pAlpha
        curMidStrength += (tgtMidStrength - curMidStrength) * pAlpha
        curAirStrength += (tgtAirStrength - curAirStrength) * pAlpha
        curMidWidth += (tgtMidWidth - curMidWidth) * pAlpha
        curAirWidth += (tgtAirWidth - curAirWidth) * pAlpha
        curAmbienceGain += (tgtAmbienceGain - curAmbienceGain) * pAlpha
        curOutputGain += (tgtOutputGain - curOutputGain) * pAlpha
        curOutputBassScale += (tgtOutputBassScale - curOutputBassScale) * pAlpha
        curOutputSpatialScale += (tgtOutputSpatialScale - curOutputSpatialScale) * pAlpha

        val rmsLow = sqrt(rmsLowSq)
        val rmsMid = sqrt(rmsMidSq)
        val rmsAir = sqrt(rmsAirSq)

        // Spectral Bass Dominance: lean/vintage tracks (ratio <= 0.85) retain full Zune warmth;
        // bass-heavy modern masters gracefully scale back boost to prevent boom or clipping.
        val bassRatio = rmsLow / (rmsMid + 0.03f)
        val excessBass = ((bassRatio - 0.85f) / 1.20f).coerceIn(0f, 1f)
        val spectralBassScale = 1f - 0.82f * excessBass

        // Headroom Guard: protects loud masters & deep sub drops cleanly
        val lowHot = ((fastLowPeak - 0.34f) / 0.44f).coerceIn(0f, 1f)
        val lowHeadroomScale = 1f - 0.88f * lowHot
        val fullHot = ((fastFullPeak - 0.68f) / 0.27f).coerceIn(0f, 1f)
        val fullHeadroomScale = 1f - 0.75f * fullHot
        val headroomBassScale = min(lowHeadroomScale, fullHeadroomScale)

        val targetBassScale = (spectralBassScale * headroomBassScale * curOutputBassScale)
            .coerceIn(0.08f, 1.0f)

        val airRatio = rmsAir / (rmsMid + 0.03f)
        val excessAir = ((airRatio - 0.60f) / 0.80f).coerceIn(0f, 1f)
        val targetAirScale = (1f - 0.50f * excessAir).coerceIn(0.50f, 1.0f)

        val bassSmoothAlpha = if (targetBassScale < curAdaptiveBassScale) alphaAdaptiveDownBlock else alphaAdaptiveUpBlock
        curAdaptiveBassScale += bassSmoothAlpha * (targetBassScale - curAdaptiveBassScale)

        val airSmoothAlpha = if (targetAirScale < curAdaptiveAirScale) alphaAdaptiveDownBlock else alphaAdaptiveUpBlock
        curAdaptiveAirScale += airSmoothAlpha * (targetAirScale - curAdaptiveAirScale)
    }

    companion object {
        private const val TAG = "ZuneEffectDSP"
        private const val IO_SCRATCH_BYTES = 8192
        private const val CONTROL_BLOCK_FRAMES = 64
        private const val INV_PCM16_SCALE = 1f / 32768f
        private const val ANTI_DENORMAL_OFFSET = 1e-20f
        private const val MASTER_LIMITER_THRESHOLD = 0.89f
        private const val SAFETY_CEILING_THRESHOLD = 0.945f
        private const val SAFETY_CEILING_HEADROOM = 0.040f // Asymptotic ceiling at 0.985f (-0.13 dBFS)
        private const val INV_SAFETY_HEADROOM = 1f / SAFETY_CEILING_HEADROOM

        /**
         * Two refined, phase-coherent adaptive Zune profiles with calibrated internal headroom:
         * - Level 1 (Zune Effect): Natural open-air presence, clean stereo lift, adaptive warm punch
         * - Level 2 (Zune Effect +): Fuller adaptive sub-bass, richer open stage & silky air shimmer
         */
        private val LEVEL_PROFILES = listOf(
            LevelDspProfile(
                level = 1,
                bassStrength = 0.68f,
                midStrength = 0.68f,
                airStrength = 0.68f,
                midStereoWidth = 1.18f,
                airStereoWidth = 1.28f,
                ambienceGain = 0.035f,
                outputMakeupGain = 0.92f
            ),
            LevelDspProfile(
                level = 2,
                bassStrength = 1.00f,
                midStrength = 1.00f,
                airStrength = 1.00f,
                midStereoWidth = 1.30f,
                airStereoWidth = 1.44f,
                ambienceGain = 0.060f,
                outputMakeupGain = 0.89f
            )
        )
    }
}
