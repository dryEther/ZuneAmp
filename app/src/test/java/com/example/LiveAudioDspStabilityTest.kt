package com.example

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.player.ParametricEqAudioProcessor
import com.example.data.player.ParametricEqDspController
import com.example.data.player.PcmAudioTransientAnalyzer
import com.example.data.player.VinylWarmthAudioProcessor
import com.example.data.player.ZuneEffectAudioProcessor
import com.example.model.ParametricEqConfig
import com.example.model.PeqBand
import com.example.model.PeqFilterType
import com.example.model.VinylFilterConfig
import com.example.model.VinylFilterPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Regression suite verifying real-time audio stability when toggling The Zune Effect,
 * Vinyl Warmth & Crackle, and 8-band PEQ live while a song is actively playing.
 *
 * Crucially tests `ByteOrder.BIG_ENDIAN`-tagged direct `ByteBuffer`s containing native
 * Little-Endian PCM bytes (the exact format emitted by Android `MediaCodec.getOutputBuffer()`).
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveAudioDspStabilityTest {

    @Test
    fun bigEndianTaggedMediaCodecPcm16_liveToggleZuneVinylAndPeq_staysCleanAndClickless() {
        val controller = ParametricEqDspController()
        val peq = controller.createAudioProcessor()
        val zune = controller.createZuneEffectAudioProcessor()
        val vinyl = controller.createVinylWarmthAudioProcessor()

        val sampleRate = 48_000
        val format = AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT)
        configureChain(format, peq, zune, vinyl)

        val freqHz = 440.0
        val amplitude = 0.30
        val chunkFrames = 2048
        var phaseFrame = 0

        fun nextMediaCodecBigEndianChunk(): Pair<ShortArray, ByteBuffer> {
            val samples = ShortArray(chunkFrames * 2)
            // Populate native Little-Endian PCM bytes, then tag buffer BIG_ENDIAN exactly like Android MediaCodec
            val direct = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (f in 0 until chunkFrames) {
                val v = sin(2.0 * PI * freqHz * (phaseFrame + f).toDouble() / sampleRate.toDouble()) * amplitude
                val s = (v * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
                samples[f * 2] = s
                samples[f * 2 + 1] = s
                direct.putShort(s)
                direct.putShort(s)
            }
            phaseFrame += chunkFrames
            direct.flip()
            direct.order(ByteOrder.BIG_ENDIAN)
            return samples to direct
        }

        // 1. Start OFF: exact bit-for-bit passthrough, output order normalized to nativeOrder()
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = false)
        )
        val (inOff, bufOff) = nextMediaCodecBigEndianChunk()
        val (outOff, orderOff) = runChainPcm16(bufOff, peq, zune, vinyl)
        assertEquals(ByteOrder.nativeOrder(), orderOff)
        assertEquals(inOff.size, outOff.size)
        for (i in inOff.indices) {
            assertEquals("OFF passthrough must stay bit-exact at sample $i", inOff[i], outOff[i])
        }
        var lastOutL = outOff[outOff.size - 2].toDouble() / 32768.0

        // 2. Engage Zune Effect (Level 1) LIVE while playing
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 1,
            vinylFilter = VinylFilterConfig(enabled = false)
        )
        repeat(3) { blockIdx ->
            val (_, buf) = nextMediaCodecBigEndianChunk()
            val (out, outOrder) = runChainPcm16(buf, peq, zune, vinyl)
            assertEquals(ByteOrder.nativeOrder(), outOrder)
            assertCleanSineContinuity(
                label = "Zune Effect L1 block $blockIdx",
                samples = out,
                previousTailL = lastOutL,
                maxAllowedJump = 0.08,
                minRms = 0.14,
                maxRms = 0.55,
                maxPeak = 0.96
            )
            lastOutL = out[out.size - 2].toDouble() / 32768.0
        }

        // 3. Step live from Zune Effect L1 -> Zune Effect + (L2)
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 2,
            vinylFilter = VinylFilterConfig(enabled = false)
        )
        repeat(2) { blockIdx ->
            val (_, buf) = nextMediaCodecBigEndianChunk()
            val (out, _) = runChainPcm16(buf, peq, zune, vinyl)
            assertCleanSineContinuity(
                label = "Zune Effect+ L2 block $blockIdx",
                samples = out,
                previousTailL = lastOutL,
                maxAllowedJump = 0.08,
                minRms = 0.14,
                maxRms = 0.60,
                maxPeak = 0.96
            )
            lastOutL = out[out.size - 2].toDouble() / 32768.0
        }

        // 4. Double-tap live switch directly from Zune Effect + -> Vinyl Warmth (Midnight)
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig.fromPreset(VinylFilterPreset.MIDNIGHT)
        )
        repeat(3) { blockIdx ->
            val (_, buf) = nextMediaCodecBigEndianChunk()
            val (out, outOrder) = runChainPcm16(buf, peq, zune, vinyl)
            assertEquals(ByteOrder.nativeOrder(), outOrder)
            assertCleanSineContinuity(
                label = "Vinyl Midnight block $blockIdx",
                samples = out,
                previousTailL = lastOutL,
                maxAllowedJump = 0.12, // allows subtle organic vinyl crackle ticks without distortion
                minRms = 0.14,
                maxRms = 0.55,
                maxPeak = 0.96
            )
            lastOutL = out[out.size - 2].toDouble() / 32768.0
        }

        // 5. Turn OFF completely mid-song, let 25ms ramp settle, then re-enable Zune Effect
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = false)
        )
        repeat(2) { blockIdx ->
            val (_, buf) = nextMediaCodecBigEndianChunk()
            val (out, _) = runChainPcm16(buf, peq, zune, vinyl)
            assertCleanSineContinuity(
                label = "Fade back to OFF block $blockIdx",
                samples = out,
                previousTailL = lastOutL,
                maxAllowedJump = 0.10,
                minRms = 0.14,
                maxRms = 0.45,
                maxPeak = 0.96
            )
            lastOutL = out[out.size - 2].toDouble() / 32768.0
        }

        // 6. Enable 8-Band PEQ live on BIG_ENDIAN-tagged MediaCodec buffers
        val warmPeq = ParametricEqConfig(
            enabled = true,
            bands = listOf(
                PeqBand(0, 120f, 3.0f, 0.8f, PeqFilterType.LOW_SHELF, true),
                PeqBand(1, 1000f, 1.5f, 1.0f, PeqFilterType.PEAKING, true)
            )
        )
        controller.update(
            config = warmPeq,
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = false)
        )
        repeat(2) { blockIdx ->
            val (_, buf) = nextMediaCodecBigEndianChunk()
            val (out, outOrder) = runChainPcm16(buf, peq, zune, vinyl)
            assertEquals(ByteOrder.nativeOrder(), outOrder)
            assertCleanSineContinuity(
                label = "PEQ live enable block $blockIdx",
                samples = out,
                previousTailL = lastOutL,
                maxAllowedJump = 0.12,
                minRms = 0.10,
                maxRms = 0.50,
                maxPeak = 0.96
            )
            lastOutL = out[out.size - 2].toDouble() / 32768.0
        }
    }

    @Test
    fun bigEndianTaggedMediaCodecPcmFloat_liveToggleZuneAndVinyl_noByteSwapCorruption() {
        val controller = ParametricEqDspController()
        val peq = controller.createAudioProcessor()
        val zune = controller.createZuneEffectAudioProcessor()
        val vinyl = controller.createVinylWarmthAudioProcessor()

        val sampleRate = 48_000
        val format = AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_FLOAT)
        configureChain(format, peq, zune, vinyl)

        val chunkFrames = 2048
        var phaseFrame = 0

        fun nextFloatMediaCodecBigEndianChunk(): ByteBuffer {
            val direct = ByteBuffer.allocateDirect(chunkFrames * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (f in 0 until chunkFrames) {
                val v = (sin(2.0 * PI * 330.0 * (phaseFrame + f).toDouble() / sampleRate.toDouble()) * 0.28).toFloat()
                direct.putFloat(v)
                direct.putFloat(v)
            }
            phaseFrame += chunkFrames
            direct.flip()
            direct.order(ByteOrder.BIG_ENDIAN)
            return direct
        }

        // Start OFF -> Zune Effect -> Vinyl Warmth -> OFF on Float PCM
        val stages = listOf(
            "OFF" to {
                controller.update(ParametricEqConfig(enabled = false), false, 0, VinylFilterConfig(enabled = false))
            },
            "ZUNE_1" to {
                controller.update(ParametricEqConfig(enabled = false), false, 1, VinylFilterConfig(enabled = false))
            },
            "VINYL_WARM" to {
                controller.update(
                    ParametricEqConfig(enabled = false),
                    false,
                    0,
                    VinylFilterConfig.fromPreset(VinylFilterPreset.WARM)
                )
            },
            "OFF_AGAIN" to {
                controller.update(ParametricEqConfig(enabled = false), false, 0, VinylFilterConfig(enabled = false))
            }
        )

        for ((label, activate) in stages) {
            activate()
            repeat(2) { idx ->
                val out = runChainPcmFloat(nextFloatMediaCodecBigEndianChunk(), peq, zune, vinyl)
                assertEquals(chunkFrames * 2, out.size)
                var sumSq = 0.0
                var maxAbs = 0.0
                for (sample in out) {
                    assertTrue("$label[$idx] produced non-finite float: $sample", sample.isFinite())
                    val a = abs(sample.toDouble())
                    if (a > maxAbs) maxAbs = a
                    sumSq += sample * sample
                }
                val rms = sqrt(sumSq / out.size.toDouble())
                assertTrue("$label[$idx] peak exceeded safe headroom: $maxAbs", maxAbs <= 0.99)
                assertTrue("$label[$idx] RMS out of clean range: $rms", rms in 0.12..0.55)
            }
        }
    }

    @Test
    fun vinylMidStreamEnable_rampsWetSmoothlyFromZeroWithoutInitialClick() {
        val controller = ParametricEqDspController()
        val vinyl = controller.createVinylWarmthAudioProcessor()
        val sampleRate = 48_000
        vinyl.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT))
        vinyl.flush()

        // Start OFF
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = false)
        )
        val firstBuf = ByteBuffer.allocateDirect(512 * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until 512) {
            val s = (sin(2.0 * PI * 220.0 * f / sampleRate) * 0.4 * 32767.0).roundToInt().toShort()
            firstBuf.putShort(s)
            firstBuf.putShort(s)
        }
        firstBuf.flip()
        vinyl.queueInput(firstBuf)
        val offOut = drainShorts(vinyl.output)
        val tailDry = offOut[offOut.size - 2].toDouble() / 32768.0

        // Engage Vinyl mid-stream with high warmth & zero crackle -> frame 0 must crossfade from dry, not jump
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = true, warmth = 1.0f, crackle = 0.0f)
        )
        val secondBuf = ByteBuffer.allocateDirect(1024 * 4).order(ByteOrder.LITTLE_ENDIAN)
        var firstExpected = 0.0
        for (f in 0 until 1024) {
            val v = sin(2.0 * PI * 220.0 * (512 + f) / sampleRate) * 0.4
            if (f == 0) firstExpected = v
            val s = (v * 32767.0).roundToInt().toShort()
            secondBuf.putShort(s)
            secondBuf.putShort(s)
        }
        secondBuf.flip()
        secondBuf.order(ByteOrder.BIG_ENDIAN)
        vinyl.queueInput(secondBuf)
        val engagedOut = drainShorts(vinyl.output)
        val firstOut = engagedOut[0].toDouble() / 32768.0

        assertTrue(
            "First sample after live Vinyl enable should track dry smoothly (dry=$firstExpected, out=$firstOut, tail=$tailDry)",
            abs(firstOut - firstExpected) < 0.015 && abs(firstOut - tailDry) < 0.03
        )
    }

    @Test
    fun transientAnalyzer_readsLittleEndianPcmCorrectlyFromBigEndianMediaCodecBuffer() {
        val analyzer = PcmAudioTransientAnalyzer(minPublishIntervalNanos = 0L)
        analyzer.configure(sampleRateHz = 48_000.0, channelCount = 2)

        // Pure 100 Hz quiet bass sine in Little-Endian, tagged BIG_ENDIAN like MediaCodec
        val frames = 1024
        val buf = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            val s = (sin(2.0 * PI * 100.0 * f / 48_000.0) * 0.08 * 32767.0).roundToInt().toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        buf.flip()
        buf.order(ByteOrder.BIG_ENDIAN)
        val startPos = buf.position()

        val snap = analyzer.analyzeBufferAndPublish(buf, isFloatPcm = false, nowNanos = 1_000_000_000L)
        assertEquals("Buffer position must remain untouched", startPos, buf.position())
        assertTrue("Snapshot should be produced", snap != null)
        // A pure 100 Hz sine must register stronger bass energy than high-frequency energy
        // (if byte-swapped as BIG_ENDIAN, high-frequency noise would dwarf bass energy!)
        assertTrue(
            "Expected bass energy > high energy for 100 Hz tone (bass=${snap!!.bassEnergy}, high=${snap.highEnergy})",
            snap.bassEnergy > snap.highEnergy
        )
    }

    private fun configureChain(
        format: AudioProcessor.AudioFormat,
        peq: ParametricEqAudioProcessor,
        zune: ZuneEffectAudioProcessor,
        vinyl: VinylWarmthAudioProcessor
    ) {
        val f1 = peq.configure(format)
        val f2 = zune.configure(f1)
        vinyl.configure(f2)
        peq.flush()
        zune.flush()
        vinyl.flush()
    }

    private fun runChainPcm16(
        input: ByteBuffer,
        peq: ParametricEqAudioProcessor,
        zune: ZuneEffectAudioProcessor,
        vinyl: VinylWarmthAudioProcessor
    ): Pair<ShortArray, ByteOrder> {
        peq.queueInput(input)
        val afterPeq = peq.output
        zune.queueInput(afterPeq)
        val afterZune = zune.output
        vinyl.queueInput(afterZune)
        val out = vinyl.output
        val outOrder = out.order()
        return drainShorts(out) to outOrder
    }

    private fun runChainPcmFloat(
        input: ByteBuffer,
        peq: ParametricEqAudioProcessor,
        zune: ZuneEffectAudioProcessor,
        vinyl: VinylWarmthAudioProcessor
    ): FloatArray {
        peq.queueInput(input)
        zune.queueInput(peq.output)
        vinyl.queueInput(zune.output)
        val out = vinyl.output
        val copy = out.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val count = copy.remaining() / 4
        val result = FloatArray(count)
        for (i in 0 until count) {
            result[i] = copy.float
        }
        out.position(out.limit())
        return result
    }

    private fun drainShorts(buf: ByteBuffer): ShortArray {
        val copy = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val count = copy.remaining() / 2
        val result = ShortArray(count)
        for (i in 0 until count) {
            result[i] = copy.short
        }
        buf.position(buf.limit())
        return result
    }

    private fun assertCleanSineContinuity(
        label: String,
        samples: ShortArray,
        previousTailL: Double,
        maxAllowedJump: Double,
        minRms: Double,
        maxRms: Double,
        maxPeak: Double
    ) {
        var sumSq = 0.0
        var peak = 0.0
        var maxJump = 0.0
        var prevL = previousTailL
        val frames = samples.size / 2
        for (f in 0 until frames) {
            val l = samples[f * 2].toDouble() / 32768.0
            val r = samples[f * 2 + 1].toDouble() / 32768.0
            val jump = abs(l - prevL)
            if (jump > maxJump) maxJump = jump
            prevL = l
            peak = max(peak, max(abs(l), abs(r)))
            sumSq += 0.5 * (l * l + r * r)
        }
        val rms = sqrt(sumSq / frames.toDouble())
        assertTrue("$label peak $peak exceeded $maxPeak", peak <= maxPeak)
        assertTrue("$label RMS $rms outside [$minRms, $maxRms]", rms in minRms..maxRms)
        assertTrue(
            "$label discontinuity/distortion jump $maxJump exceeded $maxAllowedJump",
            maxJump <= maxAllowedJump
        )
    }
}
