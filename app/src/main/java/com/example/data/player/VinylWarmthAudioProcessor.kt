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
import com.example.model.VinylFilterConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Real-time 64-bit floating-point **Vinyl Warmth & Crackle** special PCM DSP processor
 * (sibling special filter to [ZuneEffectAudioProcessor]).
 *
 * Strictly mutually exclusive with The Zune Effect, 8-Band Graphical PEQ, and Bit-Perfect Audio:
 *
 * 1. **Elliptical Sub-120 Hz Lathe Mono-Anchor**:
 *    Gently centers deep sub-bass just like physical vinyl mastering lathes for focused punch.
 * 2. **Adjustable Analog Warmth & Moving-Magnet Cartridge Roll-Off (`warmth: 0..1`)**:
 *    Uses zipper-free parallel boost/blend deltas across a warm 185 Hz analog low-shelf, a rich
 *    340 Hz body bloom, a silky high-frequency cartridge low-pass roll-off, asymmetric soft-triode
 *    2nd-harmonic tube saturation with DC-blocking, and subtle phono-cartridge stereo crosstalk.
 * 3. **Adjustable Procedural Vinyl Crackle & 33 1/3 RPM Groove Floor (`crackle: 0..1`)**:
 *    Synthesizes allocation-free stereo micro-ticks, occasional warm dust pops, and a soft
 *    33 1/3 RPM (`0.555 Hz`) rotationally modulated pink surface floor with gentle silence gating.
 * 4. **Stereo-Linked Envelope Limiter + `-0.13 dBFS` Safety Ceiling**:
 *    Guarantees warm, distortion-free headroom even on loud modern masters.
 */
@OptIn(UnstableApi::class)
class VinylWarmthAudioProcessor(
    private val controller: ParametricEqDspController
) : BaseAudioProcessor() {

    private var channelCount: Int = 2
    private var sampleRateHz: Double = 48_000.0
    private var pcmEncoding: Int = C.ENCODING_PCM_16BIT

    // Clickless wet/dry & parameter smoothing (15 ms)
    private var currentWet: Double = 0.0
    private var targetWet: Double = 0.0
    private var wetRampStep: Double = 1.0 / 720.0

    private var curWarmth: Double = 0.68
    private var tgtWarmth: Double = 0.68
    private var curCrackle: Double = 0.45
    private var tgtCrackle: Double = 0.45

    // 1-pole crossover & envelope coefficients
    private var alphaSubMono: Double = 0.016
    private var alphaDcBlock: Double = 0.0005
    private var alphaCrackleHp: Double = 0.14
    private var alphaCrackleLp: Double = 0.56
    private var alphaSignalGateAttack: Double = 0.010
    private var alphaSignalGateRelease: Double = 0.00008
    private var alphaLimAttack: Double = 0.045
    private var alphaLimRelease: Double = 0.00022

    // Fixed reference analog biquad filters (modulated via zipper-free parallel wet delta)
    private var warmShelfCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY
    private var bodyBloomCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY
    private var cartridgeLpCoeff: BiquadCoefficients = BiquadCoefficients.IDENTITY

    // Sub-bass mono-anchor state
    private var subLpL: Double = 0.0
    private var subLpR: Double = 0.0

    // Biquad states (Direct Form II Transposed)
    private var wsZ1L = 0.0
    private var wsZ2L = 0.0
    private var wsZ1R = 0.0
    private var wsZ2R = 0.0

    private var bbZ1L = 0.0
    private var bbZ2L = 0.0
    private var bbZ1R = 0.0
    private var bbZ2R = 0.0

    private var lpZ1L = 0.0
    private var lpZ2L = 0.0
    private var lpZ1R = 0.0
    private var lpZ2R = 0.0

    // Tube saturation DC-blocker memory
    private var dcStateL = 0.0
    private var dcStateR = 0.0

    // Procedural vinyl crackle & 33 1/3 RPM platter modulation state
    private val rng = FastAudioRng(0x5649_4E59_4C33_334CL) // Deterministic analog vinyl seed
    private val pinkL = PinkNoiseGenerator(0x1973_00A1L)
    private val pinkR = PinkNoiseGenerator(0x1973_00B2L)
    private var platterPhaseRad: Double = 0.0
    private var platterPhaseInc: Double = (2.0 * PI * (33.333333 / 60.0)) / 48_000.0

    // Decaying micro-tick & warm dust-pop impulse envelopes (L/R)
    private var tickEnvL: Double = 0.0
    private var tickEnvR: Double = 0.0
    private var popEnvL: Double = 0.0
    private var popEnvR: Double = 0.0
    private var tickDecay: Double = 0.86
    private var popDecay: Double = 0.965
    private var crackleHpStateL: Double = 0.0
    private var crackleHpStateR: Double = 0.0
    private var crackleLpStateL: Double = 0.0
    private var crackleLpStateR: Double = 0.0

    // Signal presence envelope (keeps dead silence clean while staying alive on active music)
    private var signalPresenceEnv: Double = 0.0
    private var masterLimiterGain: Double = 1.0
    private var platterLfoCounter: Int = 0
    private var cachedRevolutionBreath: Double = 0.82

    private val stereoScratch = DoubleArray(2)
    private var ioScratchBytes: ByteArray = ByteArray(IO_SCRATCH_BYTES)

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

            configureRatesAndFilters(sampleRateHz)
            resetDspMemory()

            val snap = controller.currentSnapshot
            val active = !snap.bypassedByBitPerfect && snap.vinylFilter.enabled && channelCount >= 2
            applyTargetConfig(snap.vinylFilter, active = active, snapWet = true, snapToneParams = true)
            inputAudioFormat
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "VinylWarmth onConfigure failed; bypassing safely", t)
            resetDspMemory()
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
    }

    private fun configureRatesAndFilters(sr: Double) {
        wetRampStep = 1.0 / (0.025 * sr).coerceAtLeast(64.0)
        platterPhaseInc = (2.0 * PI * PLATTER_ROTATION_HZ) / sr

        alphaSubMono = 1.0 - exp(-2.0 * PI * 120.0 / sr)
        alphaDcBlock = 1.0 - exp(-2.0 * PI * 18.0 / sr)
        alphaCrackleHp = 1.0 - exp(-2.0 * PI * 680.0 / sr)
        alphaCrackleLp = 1.0 - exp(-2.0 * PI * 6200.0 / sr)

        alphaSignalGateAttack = 1.0 - exp(-1.0 / (0.004 * sr).coerceAtLeast(1.0))
        alphaSignalGateRelease = 1.0 - exp(-1.0 / (0.65 * sr).coerceAtLeast(1.0))

        alphaLimAttack = 1.0 - exp(-1.0 / (0.00045 * sr).coerceAtLeast(1.0))
        alphaLimRelease = 1.0 - exp(-1.0 / (0.095 * sr).coerceAtLeast(1.0))

        // Impulse decays tuned for authentic crisp vinyl dust ticks (~0.65 ms) & warm pops (~3.2 ms)
        tickDecay = exp(-1.0 / (0.00065 * sr).coerceAtLeast(1.0))
        popDecay = exp(-1.0 / (0.0032 * sr).coerceAtLeast(1.0))

        // Reference full-warmth analog biquads (blended smoothly by curWarmth)
        warmShelfCoeff = PeqMath.computeCoefficients(
            band = PeqBand(0, 185f, 3.6f, 0.70f, PeqFilterType.LOW_SHELF, true),
            sampleRateHz = sr
        )
        bodyBloomCoeff = PeqMath.computeCoefficients(
            band = PeqBand(1, 340f, 1.4f, 0.85f, PeqFilterType.PEAKING, true),
            sampleRateHz = sr
        )
        // Moving-magnet cartridge smooth HF low-pass reference at 6.6 kHz
        cartridgeLpCoeff = PeqMath.computeCoefficients(
            band = PeqBand(2, 6600f, 0f, 0.65f, PeqFilterType.LOW_PASS, true),
            sampleRateHz = sr
        )
    }

    private fun applyTargetConfig(
        config: VinylFilterConfig,
        active: Boolean,
        snapWet: Boolean,
        snapToneParams: Boolean
    ) {
        val norm = config.normalized()
        targetWet = if (active) 1.0 else 0.0
        tgtWarmth = norm.warmth.toDouble()
        tgtCrackle = norm.crackle.toDouble()
        if (snapWet) {
            currentWet = targetWet
        }
        if (snapToneParams) {
            curWarmth = tgtWarmth
            curCrackle = tgtCrackle
        }
    }

    private fun resetDspMemory() {
        subLpL = 0.0
        subLpR = 0.0
        wsZ1L = 0.0
        wsZ2L = 0.0
        wsZ1R = 0.0
        wsZ2R = 0.0
        bbZ1L = 0.0
        bbZ2L = 0.0
        bbZ1R = 0.0
        bbZ2R = 0.0
        lpZ1L = 0.0
        lpZ2L = 0.0
        lpZ1R = 0.0
        lpZ2R = 0.0
        dcStateL = 0.0
        dcStateR = 0.0
        tickEnvL = 0.0
        tickEnvR = 0.0
        popEnvL = 0.0
        popEnvR = 0.0
        crackleHpStateL = 0.0
        crackleHpStateR = 0.0
        crackleLpStateL = 0.0
        crackleLpStateR = 0.0
        signalPresenceEnv = 0.0
        masterLimiterGain = 1.0
        platterLfoCounter = 0
        cachedRevolutionBreath = 0.82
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

        if (channelCount < 2) {
            targetWet = 0.0
            currentWet = 0.0
            out.put(inputBuffer)
            out.flip()
            return
        }

        val snap = controller.currentSnapshot
        val active = !snap.bypassedByBitPerfect && snap.vinylFilter.enabled
        val wasOff = currentWet == 0.0
        if (wasOff && active) {
            // Freshly engaging Vinyl mid-song: clear stale filter/limiter memory, snap warmth/crackle
            // targets, and let currentWet smoothly ramp 0.0 -> 1.0 over ~25 ms for a clickless crossfade.
            resetDspMemory()
        }
        applyTargetConfig(
            config = snap.vinylFilter,
            active = active,
            snapWet = false,
            snapToneParams = wasOff && active
        )

        // Bit-exact zero-modification passthrough when off or bypassed by Bit-Perfect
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
            while (inputBuffer.hasRemaining() && out.hasRemaining()) {
                out.put(inputBuffer.get())
            }
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "VinylWarmth queueInput failed; falling back to bit-exact PCM", t)
            resetDspMemory()
            currentWet = 0.0
            targetWet = 0.0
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
        val invScale = 1.0 / 32768.0

        while (framesRemaining > 0) {
            val framesNow = min(framesRemaining, framesPerChunk)
            val chunkBytes = framesNow * bytesPerFrame
            input.get(ioBuf, 0, chunkBytes)

            var offset = 0
            for (f in 0 until framesNow) {
                val rawLShort = (ioBuf[offset + 1].toInt() shl 8) or (ioBuf[offset].toInt() and 0xFF)
                val rawRShort = (ioBuf[offset + 3].toInt() shl 8) or (ioBuf[offset + 2].toInt() and 0xFF)
                val rawL = rawLShort.toDouble() * invScale
                val rawR = rawRShort.toDouble() * invScale

                val wet = advanceSmoothing()
                val processed = processStereoSample(rawL, rawR, wet)

                val outL = if (processed[0].isFinite()) processed[0] else 0.0
                val outR = if (processed[1].isFinite()) processed[1] else 0.0
                val sL = (outL * 32767.0).roundToInt().coerceIn(-32768, 32767)
                val sR = (outR * 32767.0).roundToInt().coerceIn(-32768, 32767)
                ioBuf[offset] = (sL and 0xFF).toByte()
                ioBuf[offset + 1] = ((sL ushr 8) and 0xFF).toByte()
                ioBuf[offset + 2] = (sR and 0xFF).toByte()
                ioBuf[offset + 3] = ((sR ushr 8) and 0xFF).toByte()

                offset += bytesPerFrame
            }

            output.put(ioBuf, 0, chunkBytes)
            framesRemaining -= framesNow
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
                val fL = Float.fromBits(bitsL).toDouble()
                val fR = Float.fromBits(bitsR).toDouble()
                val rawL = if (fL.isFinite()) fL.coerceIn(-4.0, 4.0) else 0.0
                val rawR = if (fR.isFinite()) fR.coerceIn(-4.0, 4.0) else 0.0

                val wet = advanceSmoothing()
                val processed = processStereoSample(rawL, rawR, wet)

                val outBitsL = (if (processed[0].isFinite()) processed[0].toFloat() else 0f).toRawBits()
                val outBitsR = (if (processed[1].isFinite()) processed[1].toFloat() else 0f).toRawBits()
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

            output.put(ioBuf, 0, chunkBytes)
            framesRemaining -= framesNow
        }
        while (input.hasRemaining() && output.hasRemaining()) {
            output.put(input.get())
        }
    }

    private fun advanceSmoothing(): Double {
        if (currentWet < targetWet) {
            currentWet = (currentWet + wetRampStep).coerceAtMost(targetWet)
        } else if (currentWet > targetWet) {
            currentWet = (currentWet - wetRampStep).coerceAtLeast(targetWet)
        }
        val s = wetRampStep
        curWarmth += (tgtWarmth - curWarmth) * s
        curCrackle += (tgtCrackle - curCrackle) * s
        return currentWet
    }

    private fun processStereoSample(rawInL: Double, rawInR: Double, wet: Double): DoubleArray {
        val inL = if (rawInL.isFinite()) rawInL else 0.0
        val inR = if (rawInR.isFinite()) rawInR else 0.0

        val warmth = curWarmth.coerceIn(0.0, 1.0)
        val crackle = curCrackle.coerceIn(0.0, 1.0)

        // Track music presence so silent tracks/pauses don't emit unwanted static
        val instLevel = max(abs(inL), abs(inR))
        val gateAlpha = if (instLevel > signalPresenceEnv) alphaSignalGateAttack else alphaSignalGateRelease
        signalPresenceEnv = flushDenormal(signalPresenceEnv + gateAlpha * (instLevel - signalPresenceEnv))
        val presenceGate = ((signalPresenceEnv - 0.00025) / 0.0035).coerceIn(0.0, 1.0)

        // -----------------------------------------------------------------
        // STAGE 1: Elliptical Sub-120 Hz Lathe Mono-Anchor
        // -----------------------------------------------------------------
        subLpL = flushDenormal(subLpL + alphaSubMono * (inL - subLpL))
        subLpR = flushDenormal(subLpR + alphaSubMono * (inR - subLpR))
        val upperL = inL - subLpL
        val upperR = inR - subLpR

        val lowMid = 0.5 * (subLpL + subLpR)
        val lowSide = 0.5 * (subLpL - subLpR)
        val monoTightness = 1.0 - 0.78 * warmth
        val anchoredL = (lowMid + lowSide * monoTightness) + upperL
        val anchoredR = (lowMid - lowSide * monoTightness) + upperR

        // -----------------------------------------------------------------
        // STAGE 2: Analog Warmth Shelf + Body Bloom + Moving-Magnet HF Roll-Off
        // -----------------------------------------------------------------
        val ws = warmShelfCoeff
        val wsOutL = ws.b0 * anchoredL + wsZ1L
        wsZ1L = flushDenormal(ws.b1 * anchoredL - ws.a1 * wsOutL + wsZ2L)
        wsZ2L = flushDenormal(ws.b2 * anchoredL - ws.a2 * wsOutL)

        val wsOutR = ws.b0 * anchoredR + wsZ1R
        wsZ1R = flushDenormal(ws.b1 * anchoredR - ws.a1 * wsOutR + wsZ2R)
        wsZ2R = flushDenormal(ws.b2 * anchoredR - ws.a2 * wsOutR)

        val bb = bodyBloomCoeff
        val bbOutL = bb.b0 * wsOutL + bbZ1L
        bbZ1L = flushDenormal(bb.b1 * wsOutL - bb.a1 * bbOutL + bbZ2L)
        bbZ2L = flushDenormal(bb.b2 * wsOutL - bb.a2 * bbOutL)

        val bbOutR = bb.b0 * wsOutR + bbZ1R
        bbZ1R = flushDenormal(bb.b1 * wsOutR - bb.a1 * bbOutR + bbZ2R)
        bbZ2R = flushDenormal(bb.b2 * wsOutR - bb.a2 * bbOutR)

        // Parallel warmth delta eliminates zipper noise while sliding warmth continuously
        val warmedL = anchoredL + (bbOutL - anchoredL) * warmth
        val warmedR = anchoredR + (bbOutR - anchoredR) * warmth

        // Silky high-frequency cartridge low-pass blend (softens harsh digital upper treble)
        val lp = cartridgeLpCoeff
        val lpOutL = lp.b0 * warmedL + lpZ1L
        lpZ1L = flushDenormal(lp.b1 * warmedL - lp.a1 * lpOutL + lpZ2L)
        lpZ2L = flushDenormal(lp.b2 * warmedL - lp.a2 * lpOutL)

        val lpOutR = lp.b0 * warmedR + lpZ1R
        lpZ1R = flushDenormal(lp.b1 * warmedR - lp.a1 * lpOutR + lpZ2R)
        lpZ2R = flushDenormal(lp.b2 * warmedR - lp.a2 * lpOutR)

        val cartridgeBlend = (warmth * 0.72).coerceIn(0.0, 0.72)
        val rolledL = warmedL + (lpOutL - warmedL) * cartridgeBlend
        val rolledR = warmedR + (lpOutR - warmedR) * cartridgeBlend

        // -----------------------------------------------------------------
        // STAGE 3: Asymmetric Soft-Triode 2nd-Harmonic Tube Saturation + Crosstalk
        // -----------------------------------------------------------------
        val tubeDrive = 0.085 * warmth
        val satRawL = rolledL + tubeDrive * (rolledL * rolledL) / (1.0 + 1.8 * abs(rolledL))
        val satRawR = rolledR + tubeDrive * (rolledR * rolledR) / (1.0 + 1.8 * abs(rolledR))

        // High-pass DC-blocker strips any even-harmonic DC offset cleanly
        dcStateL = flushDenormal(dcStateL + alphaDcBlock * (satRawL - dcStateL))
        dcStateR = flushDenormal(dcStateR + alphaDcBlock * (satRawR - dcStateR))
        val tubeL = satRawL - dcStateL
        val tubeR = satRawR - dcStateR

        // Subtle phono-cartridge stereo crosstalk (4%..10% gentle L/R analog cohesion)
        val crosstalk = 0.04 + 0.06 * warmth
        val analogL = tubeL * (1.0 - crosstalk) + tubeR * crosstalk
        val analogR = tubeR * (1.0 - crosstalk) + tubeL * crosstalk

        // -----------------------------------------------------------------
        // STAGE 4: Procedural Vinyl Crackle, Dust Pops & 33 1/3 RPM Groove Floor
        // -----------------------------------------------------------------
        var vinylNoiseL = 0.0
        var vinylNoiseR = 0.0
        if (crackle > 0.002 && presenceGate > 0.001) {
            platterPhaseRad += platterPhaseInc
            if (platterPhaseRad >= TWO_PI) platterPhaseRad -= TWO_PI
            if ((platterLfoCounter and 0x1F) == 0) {
                cachedRevolutionBreath = 0.82 + 0.18 * sin(platterPhaseRad)
            }
            platterLfoCounter++
            val revolutionBreath = cachedRevolutionBreath

            // Soft continuous pink surface groove bed
            val floorGain = (0.0022 + 0.0075 * crackle * crackle) * revolutionBreath
            val bedL = pinkL.nextPink().toDouble() * floorGain
            val bedR = pinkR.nextPink().toDouble() * floorGain

            // Stochastic micro-ticks (rate scales smoothly from ~2/sec to ~28/sec)
            val tickProb = (2.0 + 26.0 * crackle * crackle) / sampleRateHz
            if (rng.nextFloat().toDouble() < tickProb) {
                val amp = (0.018 + 0.055 * crackle) * (0.45 + 0.55 * rng.nextFloat().toDouble())
                val polarity = if (rng.nextFloat() < 0.5f) 1.0 else -1.0
                if (rng.nextFloat() < 0.5f) {
                    tickEnvL += amp * polarity
                    tickEnvR += amp * polarity * 0.35
                } else {
                    tickEnvR += amp * polarity
                    tickEnvL += amp * polarity * 0.35
                }
            }

            // Occasional warmer vintage dust pops (~0.3/sec to ~3.2/sec)
            val popProb = (0.3 + 2.9 * crackle * crackle) / sampleRateHz
            if (rng.nextFloat().toDouble() < popProb) {
                val popAmp = (0.025 + 0.085 * crackle) * (0.4 + 0.6 * rng.nextFloat().toDouble())
                val polarity = if (rng.nextFloat() < 0.5f) 1.0 else -1.0
                val pan = rng.nextFloat().toDouble()
                popEnvL += popAmp * polarity * (0.35 + 0.65 * pan)
                popEnvR += popAmp * polarity * (0.35 + 0.65 * (1.0 - pan))
            }

            tickEnvL = flushDenormal(tickEnvL * tickDecay)
            tickEnvR = flushDenormal(tickEnvR * tickDecay)
            popEnvL = flushDenormal(popEnvL * popDecay)
            popEnvR = flushDenormal(popEnvR * popDecay)

            val rawCrackleL = bedL + tickEnvL + popEnvL
            val rawCrackleR = bedR + tickEnvR + popEnvR

            // Band-shape vinyl dust so it sounds woody & organic rather than digital clicks
            crackleHpStateL = flushDenormal(crackleHpStateL + alphaCrackleHp * (rawCrackleL - crackleHpStateL))
            crackleHpStateR = flushDenormal(crackleHpStateR + alphaCrackleHp * (rawCrackleR - crackleHpStateR))
            val hpL = rawCrackleL - crackleHpStateL
            val hpR = rawCrackleR - crackleHpStateR

            crackleLpStateL = flushDenormal(crackleLpStateL + alphaCrackleLp * (hpL - crackleLpStateL))
            crackleLpStateR = flushDenormal(crackleLpStateR + alphaCrackleLp * (hpR - crackleLpStateR))

            vinylNoiseL = (crackleLpStateL + bedL * 0.45) * presenceGate
            vinylNoiseR = (crackleLpStateR + bedR * 0.45) * presenceGate
        }

        // Gentle compensation keeps perceived loudness balanced with raw input
        val makeupGain = 1.0 - 0.06 * warmth
        val wetL = analogL * makeupGain + vinylNoiseL
        val wetR = analogR * makeupGain + vinylNoiseR

        val dryMix = 1.0 - wet
        val mixedL = inL * dryMix + wetL * wet
        val mixedR = inR * dryMix + wetR * wet

        if (!mixedL.isFinite() || !mixedR.isFinite()) {
            resetDspMemory()
            stereoScratch[0] = safetyCeiling(inL)
            stereoScratch[1] = safetyCeiling(inR)
            return stereoScratch
        }

        // -----------------------------------------------------------------
        // STAGE 5: Stereo-Linked Envelope Limiter + Safety Ceiling
        // -----------------------------------------------------------------
        val peak = max(abs(mixedL), abs(mixedR))
        val desiredGain = if (peak > MASTER_LIMITER_THRESHOLD) {
            MASTER_LIMITER_THRESHOLD / peak
        } else {
            1.0
        }
        val limAlpha = if (desiredGain < masterLimiterGain) alphaLimAttack else alphaLimRelease
        masterLimiterGain += limAlpha * (desiredGain - masterLimiterGain)

        stereoScratch[0] = safetyCeiling(mixedL * masterLimiterGain)
        stereoScratch[1] = safetyCeiling(mixedR * masterLimiterGain)
        return stereoScratch
    }

    private fun flushDenormal(v: Double): Double {
        if (!v.isFinite() || abs(v) < 1e-18) return 0.0
        return v
    }

    private fun safetyCeiling(x: Double): Double {
        if (!x.isFinite()) return 0.0
        val ax = abs(x)
        if (ax <= SAFETY_CEILING_THRESHOLD) return x
        val excess = (ax - SAFETY_CEILING_THRESHOLD) / SAFETY_CEILING_HEADROOM
        val limited = SAFETY_CEILING_THRESHOLD + SAFETY_CEILING_HEADROOM * fastTanh(excess)
        return if (x >= 0.0) limited else -limited
    }

    private fun fastTanh(x: Double): Double {
        if (x >= 3.0) return 1.0
        if (x <= -3.0) return -1.0
        val x2 = x * x
        return (x * (27.0 + x2)) / (27.0 + 9.0 * x2)
    }

    companion object {
        private const val TAG = "VinylWarmthDSP"
        private const val IO_SCRATCH_BYTES = 8192
        private const val TWO_PI = 2.0 * PI
        private const val PLATTER_ROTATION_HZ = 33.333333 / 60.0 // 0.5555... Hz (33 1/3 RPM)
        private const val MASTER_LIMITER_THRESHOLD = 0.89
        private const val SAFETY_CEILING_THRESHOLD = 0.94
        private const val SAFETY_CEILING_HEADROOM = 0.045
    }
}
