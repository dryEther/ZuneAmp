package com.example.data.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.model.BiquadCoefficients
import com.example.model.PeqBand
import com.example.model.PeqFilterType
import com.example.model.PeqMath
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time 64-bit floating-point **sonic-signature-dependent** psychoacoustic DSP processor
 * implementing **The Zune Effect** across two clean, distortion-free modes (`1 = Zune Effect`,
 * `2 = Zune Effect +`).
 *
 * Strictly mutually exclusive with the 8-band Graphical PEQ and Bit-Perfect mode, adapting
 * continuously to each recording's real-time spectral balance, dynamic headroom, and active
 * audio output device:
 *
 * 1. **Real-Time 3-Band Spectral Signature & Headroom Analyzer**:
 *    Tracks smoothed RMS energy across Low (< 120 Hz), Mid (120 Hz..3.2 kHz), and Air (> 3.2 kHz)
 *    plus fast peak envelopes. Automatically grants full warm low-end lift to lean/vintage tracks
 *    while smoothly scaling back bass boost on already bass-heavy or loud modern masters—eliminating
 *    sub-bass boom and clipping via zipper-free parallel boost-delta modulation.
 * 2. **Per-Band Adaptive Low Anchor & Independent Bass Envelope Limiter**:
 *    Mono-locks deep sub-bass (< 120 Hz), applies adaptive warmth scaled by spectral headroom and
 *    output acoustic profile (full on headphones/DACs, moderated on speakers/car, protected on
 *    built-in phone speakers), and guards low excursions with an independent envelope limiter so
 *    heavy bass never intermodulates or ducks vocals.
 * 3. **Content-Adaptive Presence, Silky Air & Output-Aware 3D Spatial Stage**:
 *    Adapts high-shelf sparkle so bright/sibilant tracks stay silky, pairs micro-transient clarity
 *    with inter-aural Haas side decorrelation and open-air early reflections diffused through dual
 *    asymmetric Schroeder all-pass filters.
 * 4. **Stereo-Linked True Envelope Master Limiter + Safety Ceiling**:
 *    Uses an attack/release stereo-linked gain limiter (0.4 ms attack, 95 ms release) before a
 *    gentle emergency `-0.13 dBFS` ceiling, preserving pure sine waveforms and locked stereo imaging.
 */
@OptIn(UnstableApi::class)
class ZuneEffectAudioProcessor(
    private val controller: ParametricEqDspController
) : BaseAudioProcessor() {

    private data class LevelDspProfile(
        val level: Int,
        val subPeakGainDb: Float,
        val lowShelfGainDb: Float,
        val deMudCutDb: Float,
        val presenceGainDb: Float,
        val airShelfGainDb: Float,
        val midStereoWidth: Double,
        val airStereoWidth: Double,
        val haasSideDelayMs: Double,
        val haasBlend: Double,
        val reflectionGain: Double,
        val transientDrive: Double,
        val bassHarmonicDrive: Double,
        val outputMakeupGain: Double
    )

    private var channelCount: Int = 2
    private var sampleRateHz: Double = 48_000.0
    private var pcmEncoding: Int = C.ENCODING_PCM_16BIT
    private var activeLevel: Int = 0
    private var activeOutputProfile: AudioOutputAcousticProfile = AudioOutputAcousticProfile.HEADPHONES_OR_DAC

    // Clickless wet/dry crossfade state (0.0 = bit-exact bypass, 1.0 = active Zune Effect level)
    private var currentWet: Double = 0.0
    private var targetWet: Double = 0.0
    private var wetRampStep: Double = 1.0 / 720.0

    // Smoothed level & output-device parameters so switching modes or outputs never clicks
    private var curMidWidth: Double = 1.38
    private var tgtMidWidth: Double = 1.38
    private var curAirWidth: Double = 1.55
    private var tgtAirWidth: Double = 1.55
    private var curHaasBlend: Double = 0.30
    private var tgtHaasBlend: Double = 0.30
    private var curReflectionGain: Double = 0.15
    private var tgtReflectionGain: Double = 0.15
    private var curTransientDrive: Double = 0.50
    private var tgtTransientDrive: Double = 0.50
    private var curBassHarmonicDrive: Double = 0.025
    private var tgtBassHarmonicDrive: Double = 0.025
    private var curOutputGain: Double = 1.00
    private var tgtOutputGain: Double = 1.00
    private var curOutputBassScale: Double = 1.0
    private var tgtOutputBassScale: Double = 1.0
    private var curOutputSpatialScale: Double = 1.0
    private var tgtOutputSpatialScale: Double = 1.0

    // Complementary 1-pole phase-coherent crossover & envelope coefficients
    private var alphaLow: Double = 0.016
    private var alphaAir: Double = 0.376
    private var alphaRefHp: Double = 0.041
    private var alphaRefLp: Double = 0.640
    private var alphaEnvFast: Double = 0.014
    private var alphaEnvSlow: Double = 0.00075

    // Sonic-signature adaptive analysis & envelope limiter coefficients
    private var alphaSpectralRms: Double = 0.000046
    private var alphaPeakAttack: Double = 0.0042
    private var alphaPeakRelease: Double = 0.000104
    private var alphaAdaptiveDown: Double = 0.00060
    private var alphaAdaptiveUp: Double = 0.000017
    private var alphaLowLimAttack: Double = 0.014
    private var alphaLowLimRelease: Double = 0.00023
    private var alphaMasterLimAttack: Double = 0.050
    private var alphaMasterLimRelease: Double = 0.00022

    // Real-time spectral energy & dynamic headroom states
    private var rmsLowSq: Double = 0.0
    private var rmsMidSq: Double = 0.0
    private var rmsAirSq: Double = 0.0
    private var fastLowPeak: Double = 0.0
    private var fastFullPeak: Double = 0.0
    private var curAdaptiveBassScale: Double = 1.0
    private var curAdaptiveAirScale: Double = 1.0
    private var lowBandLimiterGain: Double = 1.0
    private var masterLimiterGain: Double = 1.0

    /** Exposed internally for deterministic DSP unit tests. */
    internal val currentAdaptiveBassScaleForTest: Double
        get() = curAdaptiveBassScale

    internal val currentAdaptiveAirScaleForTest: Double
        get() = curAdaptiveAirScale

    // 1-pole crossover memory (Left / Right)
    private var lpLowL = 0.0
    private var lpLowR = 0.0
    private var lpAirL = 0.0
    private var lpAirR = 0.0

    // Reflection send band-limit filter memory
    private var refHpStateL = 0.0
    private var refHpStateR = 0.0
    private var refLpStateL = 0.0
    private var refLpStateR = 0.0

    // Low-end & presence biquad cascade coefficients
    private var subPeakCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY
    private var lowShelfCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY
    private var deMudCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY
    private var presenceCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY
    private var airShelfCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY

    // Biquad delay states (Direct Form II Transposed)
    private var subZ1L = 0.0
    private var subZ2L = 0.0
    private var subZ1R = 0.0
    private var subZ2R = 0.0

    private var lsZ1L = 0.0
    private var lsZ2L = 0.0
    private var lsZ1R = 0.0
    private var lsZ2R = 0.0

    private var mudZ1L = 0.0
    private var mudZ2L = 0.0
    private var mudZ1R = 0.0
    private var mudZ2R = 0.0

    private var presZ1L = 0.0
    private var presZ2L = 0.0
    private var presZ1R = 0.0
    private var presZ2R = 0.0

    private var airZ1L = 0.0
    private var airZ2L = 0.0
    private var airZ1R = 0.0
    private var airZ2R = 0.0

    // Dynamic micro-transient envelope followers (Left / Right)
    private var envFastL = 0.0
    private var envSlowL = 0.0
    private var envFastR = 0.0
    private var envSlowR = 0.0

    // Haas Side-Channel Inter-Aural Micro-Delay ring buffer
    private var haasBuf = DoubleArray(1024)
    private var haasMask = 1023
    private var haasWritePos = 0
    private var haasDelaySamples = 44

    // Open-Air Early Reflection ring buffers (sized dynamically for sample rate)
    private var delayBufL = DoubleArray(2048)
    private var delayBufR = DoubleArray(2048)
    private var delayMask = 2047
    private var delayWritePos = 0
    private var tap1Samples = 379
    private var tap2Samples = 590
    private var tap3Samples = 802
    private var tap4Samples = 1013

    // Dual asymmetric Schroeder all-pass diffusers for comb-free spatial silkiness
    private var apBufL = DoubleArray(256)
    private var apBufR = DoubleArray(256)
    private var apLenL = 149
    private var apLenR = 179
    private var apIdxL = 0
    private var apIdxR = 0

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

            configureBaseRates(sampleRateHz)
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
            targetWet = if (initialLevel > 0) 1.0 else 0.0
            currentWet = targetWet
            inputAudioFormat
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "ZuneEffect onConfigure failed; bypassing processor safely", t)
            resetDspMemory()
            activeLevel = 0
            currentWet = 0.0
            targetWet = 0.0
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun onFlush() {
        resetDspMemory()
    }

    override fun onReset() {
        resetDspMemory()
        currentWet = 0.0
        targetWet = 0.0
        activeLevel = 0
    }

    private fun configureBaseRates(sr: Double) {
        wetRampStep = 1.0 / (0.015 * sr).coerceAtLeast(64.0)

        // Exact exponential 1-pole crossover coefficients: alpha = 1 - exp(-2*pi*fc/sr)
        alphaLow = 1.0 - exp(-2.0 * PI * 120.0 / sr)
        alphaAir = 1.0 - exp(-2.0 * PI * 3200.0 / sr)
        alphaRefHp = 1.0 - exp(-2.0 * PI * 300.0 / sr)
        alphaRefLp = 1.0 - exp(-2.0 * PI * 8200.0 / sr)

        // Micro-transient envelope followers: ~1.2 ms fast attack vs ~26 ms baseline
        alphaEnvFast = 1.0 - exp(-1.0 / (0.0012 * sr).coerceAtLeast(1.0))
        alphaEnvSlow = 1.0 - exp(-1.0 / (0.026 * sr).coerceAtLeast(1.0))

        // Sonic-signature adaptive spectral RMS (~450 ms) and peak (~5 ms attack / ~200 ms release)
        alphaSpectralRms = 1.0 - exp(-1.0 / (0.45 * sr).coerceAtLeast(1.0))
        alphaPeakAttack = 1.0 - exp(-1.0 / (0.005 * sr).coerceAtLeast(1.0))
        alphaPeakRelease = 1.0 - exp(-1.0 / (0.200 * sr).coerceAtLeast(1.0))

        // Asymmetric adaptive smoothing: fast pull-back (~35 ms) catches heavy bass hits cleanly;
        // slow recovery (~1.2 s) keeps perceived loudness rock-steady with zero pumping.
        alphaAdaptiveDown = 1.0 - exp(-1.0 / (0.035 * sr).coerceAtLeast(1.0))
        alphaAdaptiveUp = 1.0 - exp(-1.0 / (1.20 * sr).coerceAtLeast(1.0))

        // Per-band low envelope limiter (~1.5 ms attack / ~90 ms release)
        alphaLowLimAttack = 1.0 - exp(-1.0 / (0.0015 * sr).coerceAtLeast(1.0))
        alphaLowLimRelease = 1.0 - exp(-1.0 / (0.090 * sr).coerceAtLeast(1.0))

        // Stereo-linked true envelope master limiter (~0.4 ms attack / ~95 ms release)
        alphaMasterLimAttack = 1.0 - exp(-1.0 / (0.0004 * sr).coerceAtLeast(1.0))
        alphaMasterLimRelease = 1.0 - exp(-1.0 / (0.095 * sr).coerceAtLeast(1.0))

        // Prime-spaced early reflection taps (7.9 ms, 12.3 ms, 16.7 ms, 21.1 ms)
        tap1Samples = (0.0079 * sr).roundToInt().coerceAtLeast(16)
        tap2Samples = (0.0123 * sr).roundToInt().coerceAtLeast(24)
        tap3Samples = (0.0167 * sr).roundToInt().coerceAtLeast(32)
        tap4Samples = (0.0211 * sr).roundToInt().coerceAtLeast(40)

        var bufSize = 1024
        val needed = tap4Samples + 64
        while (bufSize < needed) {
            bufSize = bufSize shl 1
        }
        if (delayBufL.size != bufSize) {
            delayBufL = DoubleArray(bufSize)
            delayBufR = DoubleArray(bufSize)
        }
        delayMask = bufSize - 1

        var haasSize = 512
        val haasNeeded = (0.003 * sr).roundToInt() + 32
        while (haasSize < haasNeeded) {
            haasSize = haasSize shl 1
        }
        if (haasBuf.size != haasSize) {
            haasBuf = DoubleArray(haasSize)
        }
        haasMask = haasSize - 1

        // Asymmetric Schroeder all-pass lengths (3.1 ms L, 3.7 ms R)
        apLenL = (0.0031 * sr).roundToInt().coerceAtLeast(17)
        apLenR = (0.0037 * sr).roundToInt().coerceAtLeast(23)
        if (apBufL.size != apLenL) apBufL = DoubleArray(apLenL)
        if (apBufR.size != apLenR) apBufR = DoubleArray(apLenR)
    }

    private fun applyOutputProfile(profile: AudioOutputAcousticProfile, snapImmediately: Boolean) {
        when (profile) {
            AudioOutputAcousticProfile.HEADPHONES_OR_DAC -> {
                tgtOutputBassScale = 1.0
                tgtOutputSpatialScale = 1.0
            }
            AudioOutputAcousticProfile.EXTERNAL_SPEAKER_OR_CAR -> {
                tgtOutputBassScale = 0.82
                tgtOutputSpatialScale = 0.62
            }
            AudioOutputAcousticProfile.BUILTIN_SPEAKER -> {
                tgtOutputBassScale = 0.35
                tgtOutputSpatialScale = 0.78
            }
        }
        if (snapImmediately) {
            curOutputBassScale = tgtOutputBassScale
            curOutputSpatialScale = tgtOutputSpatialScale
        }
    }

    private fun applyLevelProfile(level: Int, snapImmediately: Boolean) {
        val profile = LEVEL_PROFILES[(level - 1).coerceIn(0, LEVEL_PROFILES.lastIndex)]
        val sr = sampleRateHz

        // 1. Resonant sub-punch at 58 Hz + warm low shelf at 95 Hz (modulated via adaptive delta)
        subPeakCoeff = PeqMath.computeCoefficients(
            band = PeqBand(0, 58f, profile.subPeakGainDb, 0.90f, PeqFilterType.PEAKING, true),
            sampleRateHz = sr
        )
        lowShelfCoeff = PeqMath.computeCoefficients(
            band = PeqBand(1, 95f, profile.lowShelfGainDb, 0.75f, PeqFilterType.LOW_SHELF, true),
            sampleRateHz = sr
        )
        // 2. Low-mid de-mud carve at 250 Hz for vocal & instrument separation
        deMudCoeff = PeqMath.computeCoefficients(
            band = PeqBand(2, 250f, profile.deMudCutDb, 1.15f, PeqFilterType.PEAKING, true),
            sampleRateHz = sr
        )
        // 3. Upper-mid presence focus (3.4 kHz) + high-frequency air shelf (10.5 kHz)
        presenceCoeff = PeqMath.computeCoefficients(
            band = PeqBand(3, 3400f, profile.presenceGainDb, 1.25f, PeqFilterType.PEAKING, true),
            sampleRateHz = sr
        )
        airShelfCoeff = PeqMath.computeCoefficients(
            band = PeqBand(4, 10500f, profile.airShelfGainDb, 0.72f, PeqFilterType.HIGH_SHELF, true),
            sampleRateHz = sr
        )

        haasDelaySamples = ((profile.haasSideDelayMs / 1000.0) * sr).roundToInt().coerceIn(8, haasMask - 4)

        tgtMidWidth = profile.midStereoWidth
        tgtAirWidth = profile.airStereoWidth
        tgtHaasBlend = profile.haasBlend
        tgtReflectionGain = profile.reflectionGain
        tgtTransientDrive = profile.transientDrive
        tgtBassHarmonicDrive = profile.bassHarmonicDrive
        tgtOutputGain = profile.outputMakeupGain

        if (snapImmediately) {
            curMidWidth = tgtMidWidth
            curAirWidth = tgtAirWidth
            curHaasBlend = tgtHaasBlend
            curReflectionGain = tgtReflectionGain
            curTransientDrive = tgtTransientDrive
            curBassHarmonicDrive = tgtBassHarmonicDrive
            curOutputGain = tgtOutputGain
        }
    }

    private fun resetDspMemory() {
        lpLowL = 0.0
        lpLowR = 0.0
        lpAirL = 0.0
        lpAirR = 0.0
        refHpStateL = 0.0
        refHpStateR = 0.0
        refLpStateL = 0.0
        refLpStateR = 0.0
        subZ1L = 0.0
        subZ2L = 0.0
        subZ1R = 0.0
        subZ2R = 0.0
        lsZ1L = 0.0
        lsZ2L = 0.0
        lsZ1R = 0.0
        lsZ2R = 0.0
        mudZ1L = 0.0
        mudZ2L = 0.0
        mudZ1R = 0.0
        mudZ2R = 0.0
        presZ1L = 0.0
        presZ2L = 0.0
        presZ1R = 0.0
        presZ2R = 0.0
        airZ1L = 0.0
        airZ2L = 0.0
        airZ1R = 0.0
        airZ2R = 0.0
        envFastL = 0.0
        envSlowL = 0.0
        envFastR = 0.0
        envSlowR = 0.0
        rmsLowSq = 0.0
        rmsMidSq = 0.0
        rmsAirSq = 0.0
        fastLowPeak = 0.0
        fastFullPeak = 0.0
        curAdaptiveBassScale = curOutputBassScale.coerceIn(0.10, 1.0)
        curAdaptiveAirScale = 1.0
        lowBandLimiterGain = 1.0
        masterLimiterGain = 1.0
        haasBuf.fill(0.0)
        haasWritePos = 0
        delayBufL.fill(0.0)
        delayBufR.fill(0.0)
        delayWritePos = 0
        apBufL.fill(0.0)
        apBufR.fill(0.0)
        apIdxL = 0
        apIdxR = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val startPos = inputBuffer.position()
        val out = replaceOutputBuffer(remaining)
        if (out.order() != inputBuffer.order()) {
            out.order(inputBuffer.order())
        }

        // Stereo-only DSP: immediately force bit-exact passthrough for mono or invalid channel layouts
        if (channelCount < 2) {
            activeLevel = 0
            targetWet = 0.0
            currentWet = 0.0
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
            applyOutputProfile(snap.outputProfile, snapImmediately = currentWet == 0.0)
        }

        if (desiredLevel > 0 && desiredLevel != activeLevel) {
            val wasOff = activeLevel == 0 && currentWet == 0.0
            activeLevel = desiredLevel
            applyLevelProfile(desiredLevel, snapImmediately = wasOff)
        } else if (desiredLevel == 0) {
            activeLevel = 0
        }

        targetWet = if (desiredLevel > 0) 1.0 else 0.0

        // Bit-exact zero-modification passthrough when off (after crossfade completes) or Bit-Perfect
        if (targetWet == 0.0 && currentWet == 0.0) {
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
            currentWet = 0.0
            targetWet = 0.0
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
        val frameCount = input.remaining() / bytesPerFrame
        val invScale = 1.0 / 32768.0

        for (f in 0 until frameCount) {
            val rawL = input.short.toDouble() * invScale
            val rawR = input.short.toDouble() * invScale

            val wet = advanceWetAndSmoothParams()
            val processed = processStereoSample(rawL, rawR, wet)

            val outL = if (processed[0].isFinite()) processed[0] else 0.0
            val outR = if (processed[1].isFinite()) processed[1] else 0.0
            val sL = (outL * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
            val sR = (outR * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
            output.putShort(sL)
            output.putShort(sR)

            for (ch in 2 until channelCount) {
                output.putShort(input.short)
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
        val frameCount = input.remaining() / bytesPerFrame

        for (f in 0 until frameCount) {
            val fL = input.float.toDouble()
            val fR = input.float.toDouble()
            val rawL = if (fL.isFinite()) fL.coerceIn(-4.0, 4.0) else 0.0
            val rawR = if (fR.isFinite()) fR.coerceIn(-4.0, 4.0) else 0.0

            val wet = advanceWetAndSmoothParams()
            val processed = processStereoSample(rawL, rawR, wet)

            val outL = if (processed[0].isFinite()) processed[0].toFloat() else 0f
            val outR = if (processed[1].isFinite()) processed[1].toFloat() else 0f
            output.putFloat(outL)
            output.putFloat(outR)

            for (ch in 2 until channelCount) {
                val extra = input.float
                output.putFloat(if (extra.isFinite()) extra else 0f)
            }
        }
        while (input.hasRemaining() && output.hasRemaining()) {
            output.put(input.get())
        }
    }

    private fun advanceWetAndSmoothParams(): Double {
        if (currentWet < targetWet) {
            currentWet = (currentWet + wetRampStep).coerceAtMost(targetWet)
        } else if (currentWet > targetWet) {
            currentWet = (currentWet - wetRampStep).coerceAtLeast(targetWet)
        }
        // Smoothly interpolate level & output parameters over ~15 ms
        val s = wetRampStep
        curMidWidth += (tgtMidWidth - curMidWidth) * s
        curAirWidth += (tgtAirWidth - curAirWidth) * s
        curHaasBlend += (tgtHaasBlend - curHaasBlend) * s
        curReflectionGain += (tgtReflectionGain - curReflectionGain) * s
        curTransientDrive += (tgtTransientDrive - curTransientDrive) * s
        curBassHarmonicDrive += (tgtBassHarmonicDrive - curBassHarmonicDrive) * s
        curOutputGain += (tgtOutputGain - curOutputGain) * s
        curOutputBassScale += (tgtOutputBassScale - curOutputBassScale) * s
        curOutputSpatialScale += (tgtOutputSpatialScale - curOutputSpatialScale) * s
        return currentWet
    }

    private val stereoScratch = DoubleArray(2)

    private fun processStereoSample(rawInL: Double, rawInR: Double, wet: Double): DoubleArray {
        val inL = if (rawInL.isFinite()) rawInL else 0.0
        val inR = if (rawInR.isFinite()) rawInR else 0.0

        // -----------------------------------------------------------------
        // STAGE 1: Phase-Coherent 3-Band Split (low + mid + air == input)
        // -----------------------------------------------------------------
        lpLowL = flushDenormal(lpLowL + alphaLow * (inL - lpLowL))
        lpLowR = flushDenormal(lpLowR + alphaLow * (inR - lpLowR))
        val upperL = inL - lpLowL
        val upperR = inR - lpLowR

        lpAirL = flushDenormal(lpAirL + alphaAir * (upperL - lpAirL))
        lpAirR = flushDenormal(lpAirR + alphaAir * (upperR - lpAirR))
        val midL = lpAirL
        val midR = lpAirR
        val airL = upperL - midL
        val airR = upperR - midR

        // -----------------------------------------------------------------
        // STAGE 1B: Real-Time Sonic-Signature & Headroom Analyzer
        // -----------------------------------------------------------------
        val lowEnergy = 0.5 * (lpLowL * lpLowL + lpLowR * lpLowR)
        val midEnergy = 0.5 * (midL * midL + midR * midR)
        val airEnergy = 0.5 * (airL * airL + airR * airR)
        rmsLowSq = flushDenormal(rmsLowSq + alphaSpectralRms * (lowEnergy - rmsLowSq))
        rmsMidSq = flushDenormal(rmsMidSq + alphaSpectralRms * (midEnergy - rmsMidSq))
        rmsAirSq = flushDenormal(rmsAirSq + alphaSpectralRms * (airEnergy - rmsAirSq))

        val instLowPeak = max(abs(lpLowL), abs(lpLowR))
        val lowPeakAlpha = if (instLowPeak > fastLowPeak) alphaPeakAttack else alphaPeakRelease
        fastLowPeak = flushDenormal(fastLowPeak + lowPeakAlpha * (instLowPeak - fastLowPeak))

        val instFullPeak = max(abs(inL), abs(inR))
        val fullPeakAlpha = if (instFullPeak > fastFullPeak) alphaPeakAttack else alphaPeakRelease
        fastFullPeak = flushDenormal(fastFullPeak + fullPeakAlpha * (instFullPeak - fastFullPeak))

        val rmsLow = sqrt(rmsLowSq)
        val rmsMid = sqrt(rmsMidSq)
        val rmsAir = sqrt(rmsAirSq)

        // Spectral Bass Dominance: lean/vintage tracks (ratio <= 0.85) get 1.0x warm boost;
        // already bass-heavy modern masters (ratio > 0.85..2.05) gracefully dial down to 0.18x.
        val bassRatio = rmsLow / (rmsMid + 0.03)
        val excessBass = ((bassRatio - 0.85) / 1.20).coerceIn(0.0, 1.0)
        val spectralBassScale = 1.0 - 0.82 * excessBass

        // Headroom Guard: protects hot masters & deep sub drops before they can ever clip.
        val lowHot = ((fastLowPeak - 0.34) / 0.44).coerceIn(0.0, 1.0)
        val lowHeadroomScale = 1.0 - 0.88 * lowHot
        val fullHot = ((fastFullPeak - 0.68) / 0.27).coerceIn(0.0, 1.0)
        val fullHeadroomScale = 1.0 - 0.75 * fullHot
        val headroomBassScale = min(lowHeadroomScale, fullHeadroomScale)

        val targetBassScale = (spectralBassScale * headroomBassScale * curOutputBassScale)
            .coerceIn(0.08, 1.0)
        val bassSmoothAlpha = if (targetBassScale < curAdaptiveBassScale) alphaAdaptiveDown else alphaAdaptiveUp
        curAdaptiveBassScale += bassSmoothAlpha * (targetBassScale - curAdaptiveBassScale)

        // Spectral Air Guard: keeps bright/sibilant recordings silky instead of harsh.
        val airRatio = rmsAir / (rmsMid + 0.03)
        val excessAir = ((airRatio - 0.60) / 0.80).coerceIn(0.0, 1.0)
        val targetAirScale = (1.0 - 0.50 * excessAir).coerceIn(0.50, 1.0)
        val airSmoothAlpha = if (targetAirScale < curAdaptiveAirScale) alphaAdaptiveDown else alphaAdaptiveUp
        curAdaptiveAirScale += airSmoothAlpha * (targetAirScale - curAdaptiveAirScale)

        // -----------------------------------------------------------------
        // STAGE 2: Adaptive Mono-Locked Sub Anchor (< 120 Hz) + Per-Band Limiter
        // -----------------------------------------------------------------
        val lowMid = 0.5 * (lpLowL + lpLowR)
        val lowSide = 0.5 * (lpLowL - lpLowR)
        val unityLowL = lowMid + lowSide * 0.12
        val unityLowR = lowMid - lowSide * 0.12

        // Fixed biquad cascade runs continuously for zero zipper noise; only its boost delta is modulated
        val sp = subPeakCoeff
        val spOutL = sp.b0 * unityLowL + subZ1L
        subZ1L = flushDenormal(sp.b1 * unityLowL - sp.a1 * spOutL + subZ2L)
        subZ2L = flushDenormal(sp.b2 * unityLowL - sp.a2 * spOutL)

        val spOutR = sp.b0 * unityLowR + subZ1R
        subZ1R = flushDenormal(sp.b1 * unityLowR - sp.a1 * spOutR + subZ2R)
        subZ2R = flushDenormal(sp.b2 * unityLowR - sp.a2 * spOutR)

        val ls = lowShelfCoeff
        val lsOutL = ls.b0 * spOutL + lsZ1L
        lsZ1L = flushDenormal(ls.b1 * spOutL - ls.a1 * lsOutL + lsZ2L)
        lsZ2L = flushDenormal(ls.b2 * spOutL - ls.a2 * lsOutL)

        val lsOutR = ls.b0 * spOutR + lsZ1R
        lsZ1R = flushDenormal(ls.b1 * spOutR - ls.a1 * lsOutR + lsZ2R)
        lsZ2R = flushDenormal(ls.b2 * spOutR - ls.a2 * lsOutR)

        val bassDeltaL = lsOutL - unityLowL
        val bassDeltaR = lsOutR - unityLowR

        // Bounded subtle warmth that scales down quadratically on hot bass so pure sub-bass stays clean
        val adaptiveHarmonic = curBassHarmonicDrive * curAdaptiveBassScale * curAdaptiveBassScale
        val warmOvertoneL = adaptiveHarmonic * (unityLowL * abs(unityLowL)) / (1.0 + 3.0 * abs(unityLowL))
        val warmOvertoneR = adaptiveHarmonic * (unityLowR * abs(unityLowR)) / (1.0 + 3.0 * abs(unityLowR))

        val shapedLowL = unityLowL + bassDeltaL * curAdaptiveBassScale + warmOvertoneL
        val shapedLowR = unityLowR + bassDeltaR * curAdaptiveBassScale + warmOvertoneR

        // Independent per-band low envelope limiter: prevents sub excursions from ever clipping
        // or intermodulating vocals/mids, while keeping sine waveforms pure.
        val lowPeak = max(abs(shapedLowL), abs(shapedLowR))
        val desiredLowGain = if (lowPeak > LOW_BAND_LIMITER_THRESHOLD) {
            LOW_BAND_LIMITER_THRESHOLD / lowPeak
        } else {
            1.0
        }
        val lowLimAlpha = if (desiredLowGain < lowBandLimiterGain) alphaLowLimAttack else alphaLowLimRelease
        lowBandLimiterGain += lowLimAlpha * (desiredLowGain - lowBandLimiterGain)

        val anchoredLowL = shapedLowL * lowBandLimiterGain
        val anchoredLowR = shapedLowR * lowBandLimiterGain

        // -----------------------------------------------------------------
        // STAGE 3: 250 Hz De-Mud Carve + Adaptive Presence & Air + 3D Stage
        // -----------------------------------------------------------------
        val dm = deMudCoeff
        val dmOutL = dm.b0 * midL + mudZ1L
        mudZ1L = flushDenormal(dm.b1 * midL - dm.a1 * dmOutL + mudZ2L)
        mudZ2L = flushDenormal(dm.b2 * midL - dm.a2 * dmOutL)

        val dmOutR = dm.b0 * midR + mudZ1R
        mudZ1R = flushDenormal(dm.b1 * midR - dm.a1 * dmOutR + mudZ2R)
        mudZ2R = flushDenormal(dm.b2 * midR - dm.a2 * dmOutR)

        val pr = presenceCoeff
        val cleanMidL = pr.b0 * dmOutL + presZ1L
        presZ1L = flushDenormal(pr.b1 * dmOutL - pr.a1 * cleanMidL + presZ2L)
        presZ2L = flushDenormal(pr.b2 * dmOutL - pr.a2 * cleanMidL)

        val cleanMidR = pr.b0 * dmOutR + presZ1R
        presZ1R = flushDenormal(pr.b1 * dmOutR - pr.a1 * cleanMidR + presZ2R)
        presZ2R = flushDenormal(pr.b2 * dmOutR - pr.a2 * cleanMidR)

        // Content-adaptive 10.5 kHz High-Shelf Air Lift (parallel delta avoids zipper noise)
        val airB = airShelfCoeff
        val shelfAirL = airB.b0 * airL + airZ1L
        airZ1L = flushDenormal(airB.b1 * airL - airB.a1 * shelfAirL + airZ2L)
        airZ2L = flushDenormal(airB.b2 * airL - airB.a2 * shelfAirL)

        val shelfAirR = airB.b0 * airR + airZ1R
        airZ1R = flushDenormal(airB.b1 * airR - airB.a1 * shelfAirR + airZ2R)
        airZ2R = flushDenormal(airB.b2 * airR - airB.a2 * shelfAirR)

        val adaptedAirL = airL + (shelfAirL - airL) * curAdaptiveAirScale
        val adaptedAirR = airR + (shelfAirR - airR) * curAdaptiveAirScale

        val absAirL = abs(adaptedAirL)
        val absAirR = abs(adaptedAirR)
        envFastL = flushDenormal(envFastL + alphaEnvFast * (absAirL - envFastL))
        envSlowL = flushDenormal(envSlowL + alphaEnvSlow * (absAirL - envSlowL))
        envFastR = flushDenormal(envFastR + alphaEnvFast * (absAirR - envFastR))
        envSlowR = flushDenormal(envSlowR + alphaEnvSlow * (absAirR - envSlowR))

        val transL = (envFastL - envSlowL).coerceIn(0.0, 0.30)
        val transR = (envFastR - envSlowR).coerceIn(0.0, 0.30)
        val tDrive = curTransientDrive * curAdaptiveAirScale
        val artAirL = adaptedAirL * (1.0 + transL * tDrive) +
            (0.018 * tDrive) * (adaptedAirL * absAirL) / (1.0 + 2.5 * absAirL)
        val artAirR = adaptedAirR * (1.0 + transR * tDrive) +
            (0.018 * tDrive) * (adaptedAirR * absAirR) / (1.0 + 2.5 * absAirR)

        // Mid/Side Decomposition + Output-Device-Aware Haas 3D Stage
        val mMid = 0.5 * (cleanMidL + cleanMidR)
        val sMid = 0.5 * (cleanMidL - cleanMidR)
        val mAir = 0.5 * (artAirL + artAirR)
        val sAir = 0.5 * (artAirL - artAirR)

        val effMidWidth = 1.0 + (curMidWidth - 1.0) * curOutputSpatialScale
        val effAirWidth = 1.0 + (curAirWidth - 1.0) * curOutputSpatialScale
        val effHaasBlend = curHaasBlend * curOutputSpatialScale

        val hw = haasWritePos
        haasBuf[hw] = (sMid + sAir) + 0.18 * (mMid + mAir)
        haasWritePos = (hw + 1) and haasMask
        val haasDelayed = haasBuf[(hw - haasDelaySamples) and haasMask] * effHaasBlend

        val wideMidL = mMid + sMid * effMidWidth + haasDelayed * 0.55
        val wideMidR = mMid - sMid * effMidWidth - haasDelayed * 0.55

        val wideAirL = mAir * 1.06 + sAir * effAirWidth + haasDelayed * 0.72
        val wideAirR = mAir * 1.06 - sAir * effAirWidth - haasDelayed * 0.72

        // -----------------------------------------------------------------
        // STAGE 4: Open-Air Amphitheater Early Reflections
        // -----------------------------------------------------------------
        val refRawL = cleanMidL + artAirL * 0.85
        val refRawR = cleanMidR + artAirR * 0.85
        refHpStateL = flushDenormal(refHpStateL + alphaRefHp * (refRawL - refHpStateL))
        refHpStateR = flushDenormal(refHpStateR + alphaRefHp * (refRawR - refHpStateR))
        val refHpL = refRawL - refHpStateL
        val refHpR = refRawR - refHpStateR

        refLpStateL = flushDenormal(refLpStateL + alphaRefLp * (refHpL - refLpStateL))
        refLpStateR = flushDenormal(refLpStateR + alphaRefLp * (refHpR - refLpStateR))

        val wPos = delayWritePos
        delayBufL[wPos] = refLpStateL
        delayBufR[wPos] = refLpStateR
        delayWritePos = (wPos + 1) and delayMask

        val refGain = curReflectionGain * curOutputSpatialScale
        val rTapL = (
            delayBufR[(wPos - tap1Samples) and delayMask] * 0.46 -
            delayBufL[(wPos - tap2Samples) and delayMask] * 0.34 +
            delayBufR[(wPos - tap3Samples) and delayMask] * 0.24 -
            delayBufL[(wPos - tap4Samples) and delayMask] * 0.16
        ) * refGain

        val rTapR = (
            delayBufL[(wPos - tap1Samples) and delayMask] * 0.46 -
            delayBufR[(wPos - tap2Samples) and delayMask] * 0.34 +
            delayBufL[(wPos - tap3Samples) and delayMask] * 0.24 -
            delayBufR[(wPos - tap4Samples) and delayMask] * 0.16
        ) * refGain

        // Asymmetric Schroeder All-Pass Diffuser (g = 0.48)
        val apDelayedL = apBufL[apIdxL]
        val apOutL = -0.48 * rTapL + apDelayedL
        apBufL[apIdxL] = flushDenormal(rTapL + 0.48 * apOutL)
        apIdxL = if (apIdxL + 1 >= apLenL) 0 else apIdxL + 1

        val apDelayedR = apBufR[apIdxR]
        val apOutR = -0.48 * rTapR + apDelayedR
        apBufR[apIdxR] = flushDenormal(rTapR + 0.48 * apOutR)
        apIdxR = if (apIdxR + 1 >= apLenR) 0 else apIdxR + 1

        // -----------------------------------------------------------------
        // STAGE 5: Recombine + Stereo-Linked True Envelope Limiter
        // -----------------------------------------------------------------
        val wetL = (anchoredLowL + wideMidL + wideAirL + apOutL) * curOutputGain
        val wetR = (anchoredLowR + wideMidR + wideAirR + apOutR) * curOutputGain

        val dryMix = 1.0 - wet
        val mixedL = inL * dryMix + wetL * wet
        val mixedR = inR * dryMix + wetR * wet

        if (!mixedL.isFinite() || !mixedR.isFinite()) {
            // Self-heal immediately if any non-finite value ever enters the feedback network
            resetDspMemory()
            stereoScratch[0] = safetyCeiling(inL)
            stereoScratch[1] = safetyCeiling(inR)
            return stereoScratch
        }

        // Stereo-linked attack/release envelope limiter preserves pure waveform shape & stereo center
        val masterPeak = max(abs(mixedL), abs(mixedR))
        val desiredMasterGain = if (masterPeak > MASTER_LIMITER_THRESHOLD) {
            MASTER_LIMITER_THRESHOLD / masterPeak
        } else {
            1.0
        }
        val masterLimAlpha = if (desiredMasterGain < masterLimiterGain) {
            alphaMasterLimAttack
        } else {
            alphaMasterLimRelease
        }
        masterLimiterGain += masterLimAlpha * (desiredMasterGain - masterLimiterGain)

        stereoScratch[0] = safetyCeiling(mixedL * masterLimiterGain)
        stereoScratch[1] = safetyCeiling(mixedR * masterLimiterGain)
        return stereoScratch
    }

    private fun flushDenormal(v: Double): Double {
        if (!v.isFinite() || abs(v) < 1e-18) return 0.0
        return v
    }

    /**
     * Gentle emergency ceiling starting at `-0.53 dBFS` (`0.94`) and smoothly asymptoting at
     * `-0.13 dBFS` (`0.985`). Because the true envelope limiters above hold sustained signals
     * cleanly below `0.89`, this guardrail only catches single-sample sub-millisecond overshoots.
     */
    private fun safetyCeiling(x: Double): Double {
        if (!x.isFinite()) return 0.0
        val ax = abs(x)
        if (ax <= SAFETY_CEILING_THRESHOLD) return x
        val excess = (ax - SAFETY_CEILING_THRESHOLD) / SAFETY_CEILING_HEADROOM
        val limited = SAFETY_CEILING_THRESHOLD + SAFETY_CEILING_HEADROOM * tanh(excess)
        return if (x >= 0.0) limited else -limited
    }

    companion object {
        private const val TAG = "ZuneEffectDSP"
        private const val LOW_BAND_LIMITER_THRESHOLD = 0.72
        private const val MASTER_LIMITER_THRESHOLD = 0.89
        private const val SAFETY_CEILING_THRESHOLD = 0.94
        private const val SAFETY_CEILING_HEADROOM = 0.045 // Asymptotic ceiling at 0.985 (-0.13 dBFS)

        /**
         * Two clean, distortion-free adaptive profiles:
         * - Level 1 (Zune Effect): Crisp open-air lift, natural stereo expansion, adaptive warm bass
         * - Level 2 (Zune Effect +): Deeper 3D width, fuller adaptive sub-bass & silky air shimmer
         */
        private val LEVEL_PROFILES = listOf(
            LevelDspProfile(
                level = 1,
                subPeakGainDb = 2.6f,
                lowShelfGainDb = 1.2f,
                deMudCutDb = -1.1f,
                presenceGainDb = 1.2f,
                airShelfGainDb = 2.2f,
                midStereoWidth = 1.38,
                airStereoWidth = 1.55,
                haasSideDelayMs = 0.65,
                haasBlend = 0.30,
                reflectionGain = 0.15,
                transientDrive = 0.46,
                bassHarmonicDrive = 0.025,
                outputMakeupGain = 1.00
            ),
            LevelDspProfile(
                level = 2,
                subPeakGainDb = 4.0f,
                lowShelfGainDb = 1.9f,
                deMudCutDb = -1.7f,
                presenceGainDb = 1.9f,
                airShelfGainDb = 3.4f,
                midStereoWidth = 1.60,
                airStereoWidth = 1.82,
                haasSideDelayMs = 0.88,
                haasBlend = 0.42,
                reflectionGain = 0.21,
                transientDrive = 0.65,
                bassHarmonicDrive = 0.040,
                outputMakeupGain = 1.01
            )
        )
    }
}
