package com.example

import com.example.data.player.AudioTransientSnapshot
import com.example.data.player.LiveAudioTransientBus
import com.example.data.player.PcmAudioTransientAnalyzer
import com.example.ui.components.WavyKeyframeEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class WavyProgressTransientTest {

    @After
    fun tearDown() {
        LiveAudioTransientBus.clear()
    }

    @Test
    fun pcmAnalyzer_preservesByteBufferCursorAndDetectsKickTransient() {
        val analyzer = PcmAudioTransientAnalyzer(minPublishIntervalNanos = 0L)
        analyzer.configure(sampleRateHz = 48_000.0, channelCount = 2)

        // Feed quiet bed first so slow baseline settles low
        val quietSamples = FloatArray(128) { idx ->
            (sin(2.0 * PI * 440.0 * idx / 4800.0) * 0.05).toFloat()
        }
        var tNanos = 1_000_000_000L
        var steadySnap = AudioTransientSnapshot()
        repeat(15) {
            tNanos += 20_000_000L
            steadySnap = analyzer.analyzeMonoSamples(quietSamples, effectiveSampleRateHz = 4800.0, nowNanos = tNanos)
        }

        // Now inject a sharp 80 Hz kick drum burst into a stereo 16-bit PCM ByteBuffer
        val frameCount = 512
        val byteBuffer = ByteBuffer.allocate(frameCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frameCount) {
            val sample = (sin(2.0 * PI * 80.0 * i / 48_000.0) * 0.85 * 32767.0).toInt()
                .coerceIn(-32768, 32767).toShort()
            byteBuffer.putShort(sample)
            byteBuffer.putShort(sample)
        }
        byteBuffer.flip()
        val initialPos = byteBuffer.position()
        val initialLimit = byteBuffer.limit()

        val burstSnap = analyzer.analyzeBufferAndPublish(
            buffer = byteBuffer,
            isFloatPcm = false,
            nowNanos = tNanos + 20_000_000L
        )

        // Bit-exact safety: position and limit must remain 100% untouched
        assertEquals(initialPos, byteBuffer.position())
        assertEquals(initialLimit, byteBuffer.limit())

        assertTrue("Burst snapshot should be non-null", burstSnap != null)
        assertTrue(
            "Transient impulse (${burstSnap!!.transientImpulse}) should spike well above quiet steady state (${steadySnap.transientImpulse})",
            burstSnap.transientImpulse > 0.25f && burstSnap.transientImpulse > steadySnap.transientImpulse + 0.2f
        )
        assertTrue("Bass energy should be elevated on 80Hz kick", burstSnap.bassEnergy > 0.2f)

        // Bus should expose fresh snapshot and decay smoothly once stale
        val fresh = LiveAudioTransientBus.readFresh(nowNanos = tNanos + 30_000_000L)
        assertEquals(burstSnap.transientImpulse, fresh.transientImpulse, 0.001f)
        val stale = LiveAudioTransientBus.readFresh(nowNanos = tNanos + 900_000_000L)
        assertEquals(0f, stale.transientImpulse, 0.001f)
    }

    @Test
    fun keyframeCurveEvaluator_interpolatesOvershootAndBoundsCleanly() {
        val start = WavyKeyframeEngine.evaluateKeyframeCurve(WavyKeyframeEngine.PLAY_ENGAGE_KEYFRAMES, 0f)
        val peak = WavyKeyframeEngine.evaluateKeyframeCurve(WavyKeyframeEngine.PLAY_ENGAGE_KEYFRAMES, 0.62f)
        val end = WavyKeyframeEngine.evaluateKeyframeCurve(WavyKeyframeEngine.PLAY_ENGAGE_KEYFRAMES, 1f)

        assertEquals(0f, start, 0.001f)
        assertTrue("Play engage curve should have elastic overshoot > 1.0 (was $peak)", peak > 1.05f)
        assertEquals(1f, end, 0.001f)

        // Transient ripple envelope rises quickly to peak then returns cleanly to zero
        val ripplePeak = WavyKeyframeEngine.evaluateKeyframeCurve(WavyKeyframeEngine.TRANSIENT_RIPPLE_KEYFRAMES, 0.11f)
        val rippleTail = WavyKeyframeEngine.evaluateKeyframeCurve(WavyKeyframeEngine.TRANSIENT_RIPPLE_KEYFRAMES, 1.0f)
        assertTrue("Transient ripple peak should reach ~1.0 (was $ripplePeak)", ripplePeak > 0.95f)
        assertEquals(0f, rippleTail, 0.001f)
    }

    @Test
    fun wavyEngine_reactsToTransientsSpawnsRipplesAndSettlesOnPause() {
        val engine = WavyKeyframeEngine()

        // 1. Warm up playback with steady low audio
        val calmSnap = AudioTransientSnapshot(
            rmsLevel = 0.22f,
            bassEnergy = 0.18f,
            highEnergy = 0.15f,
            transientImpulse = 0.02f,
            timestampNanos = 1_000L
        )
        repeat(40) {
            engine.step(dtSec = 1f / 60f, isPlaying = true, isScrubbing = false, snapshot = calmSnap)
        }
        val calmVelocity = engine.phaseVelocityRadPerSec
        val calmMaxDisp = maxWaveDisplacement(engine)

        // 2. Hit with strong percussive transient
        val transientSnap = AudioTransientSnapshot(
            rmsLevel = 0.85f,
            bassEnergy = 0.90f,
            highEnergy = 0.65f,
            transientImpulse = 0.88f,
            timestampNanos = 2_000L
        )
        repeat(8) {
            engine.step(dtSec = 1f / 60f, isPlaying = true, isScrubbing = false, snapshot = transientSnap)
        }
        val excitedVelocity = engine.phaseVelocityRadPerSec
        val excitedMaxDisp = maxWaveDisplacement(engine)

        assertTrue(
            "Phase velocity should accelerate on transient ($excitedVelocity vs $calmVelocity)",
            excitedVelocity > calmVelocity + 0.6f
        )
        assertTrue(
            "Wave amplitude should swell noticeably on transient ($excitedMaxDisp vs $calmMaxDisp)",
            excitedMaxDisp > calmMaxDisp * 1.25f
        )
        assertTrue("At least one traveling ripple should be active", engine.ripples.any { it.active })
        assertTrue("Playhead pulse should activate on transient hit", engine.playheadPulseValue > 0.1f)
        assertFalse("Engine should not be settled while actively animating", engine.isSettled)

        // 3. Pause playback and let keyframe settle curve complete cleanly
        repeat(120) {
            engine.step(dtSec = 1f / 60f, isPlaying = false, isScrubbing = false, snapshot = AudioTransientSnapshot())
        }
        assertTrue("Engine should reach settled resting state after pause", engine.isSettled)
        assertEquals(0f, engine.engageAmplitude, 0.01f)
    }

    private fun maxWaveDisplacement(engine: WavyKeyframeEngine): Float {
        var maxAbs = 0f
        var x = 0f
        while (x <= 300f) {
            val y = engine.evaluatePrimaryOffsetPx(
                x = x,
                leftX = 0f,
                playedEndX = 300f,
                wavelengthPx = 60f,
                baseMaxAmpPx = 12f,
                edgeTaperPx = 28f
            )
            assertTrue("Wave displacement must remain finite", y.isFinite())
            val absY = abs(y)
            if (absY > maxAbs) maxAbs = absY
            x += 5f
        }
        return maxAbs
    }
}
