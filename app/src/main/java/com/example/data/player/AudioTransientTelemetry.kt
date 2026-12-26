package com.example.data.player

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Immutable snapshot of real-time decoded PCM audio energy and onset transients.
 *
 * All energy values are normalized to `0f..1f` using adaptive gain normalization so both
 * quiet acoustic passages and loud mastered tracks trigger lively, musical visual motion
 * without pinning to saturation.
 */
data class AudioTransientSnapshot(
    val rmsLevel: Float = 0f,
    val bassEnergy: Float = 0f,
    val highEnergy: Float = 0f,
    val transientImpulse: Float = 0f,
    val timestampNanos: Long = 0L
) {
    val isSilent: Boolean
        get() = rmsLevel < 0.005f && transientImpulse < 0.005f
}

/**
 * Lock-free in-process bridge publishing decoded PCM transient telemetry from ExoPlayer's
 * audio processor thread directly to the Compose GPU draw pass.
 *
 * Requires zero Android permissions (no RECORD_AUDIO or Visualizer API) and causes zero
 * Compose recompositions because consumers read [readFresh] strictly during Draw frames.
 */
object LiveAudioTransientBus {
    @Volatile
    private var latestSnapshot: AudioTransientSnapshot = AudioTransientSnapshot()

    fun publish(snapshot: AudioTransientSnapshot) {
        latestSnapshot = snapshot
    }

    fun clear() {
        latestSnapshot = AudioTransientSnapshot()
    }

    /**
     * Returns the latest snapshot, smoothly decaying energy toward zero if the audio sink
     * has paused or stopped producing buffers (e.g. pause, stall, or unit-test preview).
     */
    fun readFresh(
        nowNanos: Long = System.nanoTime(),
        freshWindowNanos: Long = 180_000_000L,
        staleAfterNanos: Long = 420_000_000L
    ): AudioTransientSnapshot {
        val snap = latestSnapshot
        if (snap.timestampNanos <= 0L) return ZERO_SNAPSHOT
        val age = nowNanos - snap.timestampNanos
        if (age <= freshWindowNanos) return snap
        if (age >= staleAfterNanos) return ZERO_SNAPSHOT
        val fadeSpan = (staleAfterNanos - freshWindowNanos).coerceAtLeast(1L).toFloat()
        val fade = (1f - (age - freshWindowNanos).toFloat() / fadeSpan).coerceIn(0f, 1f)
        return AudioTransientSnapshot(
            rmsLevel = snap.rmsLevel * fade,
            bassEnergy = snap.bassEnergy * fade,
            highEnergy = snap.highEnergy * fade,
            transientImpulse = snap.transientImpulse * fade * fade,
            timestampNanos = snap.timestampNanos
        )
    }

    private val ZERO_SNAPSHOT = AudioTransientSnapshot()
}

/**
 * Lightweight, allocation-free, read-only PCM transient & spectral energy analyzer.
 *
 * Runs directly on ExoPlayer's decoded audio buffers before any DSP processing and
 * strictly restores `inputBuffer.position(...)` so Bit-Perfect passthrough remains
 * 100% bit-exact untouched.
 */
class PcmAudioTransientAnalyzer(
    private val minPublishIntervalNanos: Long = 15_000_000L // ~66 Hz cap
) {
    private var sampleRateHz: Double = 48_000.0
    private var channelCount: Int = 2

    // One-pole low-pass state for bass (~185 Hz) vs high-band split
    private var lowPassState: Float = 0f

    // Adaptive gain normalization peak follower
    private var agcPeak: Float = 0.22f

    // Dual-timescale envelope followers for onset transient detection
    private var fastRms: Float = 0f
    private var slowRms: Float = 0f
    private var fastBass: Float = 0f
    private var slowBass: Float = 0f
    private var fastHigh: Float = 0f
    private var slowHigh: Float = 0f

    private var lastPublishNanos: Long = 0L
    private var lastPublishedImpulse: Float = 0f

    // Pre-allocated scratch buffer for strided mono downmix (zero per-buffer allocations)
    private val scratchMono = FloatArray(MAX_SCRATCH_FRAMES)

    fun configure(sampleRateHz: Double, channelCount: Int) {
        this.sampleRateHz = sampleRateHz.coerceIn(8_000.0, 384_000.0)
        this.channelCount = channelCount.coerceIn(1, 8)
        reset()
    }

    fun reset() {
        lowPassState = 0f
        agcPeak = 0.22f
        fastRms = 0f
        slowRms = 0f
        fastBass = 0f
        slowBass = 0f
        fastHigh = 0f
        slowHigh = 0f
        lastPublishNanos = 0L
        lastPublishedImpulse = 0f
    }

    /**
     * Performs a fast read-only strided scan of a 16-bit or 32-bit float PCM [ByteBuffer],
     * restoring its original position before returning. Publishes to [LiveAudioTransientBus]
     * when throttled interval elapses or a fresh transient peak arrives.
     */
    fun analyzeBufferAndPublish(
        buffer: ByteBuffer,
        isFloatPcm: Boolean,
        nowNanos: Long = System.nanoTime()
    ): AudioTransientSnapshot? {
        val startPos = buffer.position()
        val remaining = buffer.remaining()
        val bytesPerSample = if (isFloatPcm) 4 else 2
        val frameBytes = bytesPerSample * channelCount
        if (remaining < frameBytes || frameBytes <= 0) return null

        val totalFrames = remaining / frameBytes
        val stride = (totalFrames / TARGET_FRAMES_PER_BUFFER).coerceAtLeast(1)
        val sampledCount = ((totalFrames + stride - 1) / stride).coerceAtMost(MAX_SCRATCH_FRAMES)
        if (sampledCount <= 0) return null

        return try {
            val invChannels = 1f / channelCount.toFloat()
            var outIdx = 0
            var frameIdx = 0
            while (frameIdx < totalFrames && outIdx < sampledCount) {
                val baseBytePos = startPos + frameIdx * frameBytes
                var monoSum = 0f
                if (isFloatPcm) {
                    for (ch in 0 until channelCount) {
                        val pos = baseBytePos + ch * 4
                        val bits = (buffer.get(pos).toInt() and 0xFF) or
                            ((buffer.get(pos + 1).toInt() and 0xFF) shl 8) or
                            ((buffer.get(pos + 2).toInt() and 0xFF) shl 16) or
                            ((buffer.get(pos + 3).toInt() and 0xFF) shl 24)
                        val raw = Float.fromBits(bits)
                        if (raw.isFinite()) {
                            monoSum += raw.coerceIn(-2f, 2f)
                        }
                    }
                } else {
                    for (ch in 0 until channelCount) {
                        val pos = baseBytePos + ch * 2
                        val lo = buffer.get(pos).toInt() and 0xFF
                        val hi = buffer.get(pos + 1).toInt()
                        val sample = (hi shl 8) or lo
                        monoSum += sample.toFloat() / 32768f
                    }
                }
                scratchMono[outIdx] = monoSum * invChannels
                outIdx++
                frameIdx += stride
            }

            val effectiveRate = (sampleRateHz / stride.toDouble()).coerceAtLeast(500.0)
            val snapshot = analyzeMonoSamples(
                samples = scratchMono,
                count = outIdx,
                effectiveSampleRateHz = effectiveRate,
                nowNanos = nowNanos
            )

            val shouldPublish = (nowNanos - lastPublishNanos) >= minPublishIntervalNanos ||
                snapshot.transientImpulse > lastPublishedImpulse + 0.14f
            if (shouldPublish) {
                lastPublishNanos = nowNanos
                lastPublishedImpulse = snapshot.transientImpulse
                LiveAudioTransientBus.publish(snapshot)
            }
            snapshot
        } finally {
            // Strictly guarantee original buffer cursor is untouched for downstream audio/bit-perfect copy
            buffer.position(startPos)
        }
    }

    /**
     * Pure-math PCM onset transient detector operating on mono samples (`-1f..1f`).
     * Exposed directly so unit tests can verify impulse response deterministically on JVM.
     */
    fun analyzeMonoSamples(
        samples: FloatArray,
        count: Int = samples.size,
        effectiveSampleRateHz: Double = sampleRateHz,
        nowNanos: Long = System.nanoTime()
    ): AudioTransientSnapshot {
        val n = count.coerceIn(0, samples.size)
        if (n == 0) {
            return AudioTransientSnapshot(timestampNanos = nowNanos)
        }

        // One-pole low-pass coefficient targeting ~185 Hz bass split
        val cutoffHz = 185.0.coerceAtMost(effectiveSampleRateHz * 0.42)
        val lpAlpha = (1.0 - exp(-2.0 * PI * cutoffHz / effectiveSampleRateHz)).toFloat()
            .coerceIn(0.02f, 0.92f)

        var sumSq = 0f
        var bassSumSq = 0f
        var highSumSq = 0f
        var lp = lowPassState

        for (i in 0 until n) {
            val x = samples[i]
            if (!x.isFinite()) continue
            lp += lpAlpha * (x - lp)
            val high = x - lp
            sumSq += x * x
            bassSumSq += lp * lp
            highSumSq += high * high
        }
        lowPassState = if (lp.isFinite() && abs(lp) > 1e-12f) lp else 0f

        val invN = 1f / n.toFloat()
        val rawRms = sqrt(sumSq * invN).coerceIn(0f, 1.5f)
        val rawBass = sqrt(bassSumSq * invN).coerceIn(0f, 1.5f)
        val rawHigh = sqrt(highSumSq * invN).coerceIn(0f, 1.5f)

        // Adaptive peak AGC: fast attack, gentle slow release with floor to prevent silence noise boost
        agcPeak = if (rawRms > agcPeak) {
            agcPeak + (rawRms - agcPeak) * 0.34f
        } else {
            (agcPeak * 0.994f).coerceAtLeast(0.08f)
        }
        val normScale = 1f / agcPeak.coerceAtLeast(0.08f)

        // Silence gate prevents noise floor from producing phantom waves during quiet intros/outros
        val silenceGate = ((rawRms - 0.0025f) / 0.0085f).coerceIn(0f, 1f)
        val normRms = (rawRms * normScale * 0.72f * silenceGate).coerceIn(0f, 1f)
        val normBass = (rawBass * normScale * 0.95f * silenceGate).coerceIn(0f, 1f)
        val normHigh = (rawHigh * normScale * 1.15f * silenceGate).coerceIn(0f, 1f)

        // Dual-timescale envelopes: fast follower reacts immediately to attacks, slow follower tracks bed
        fastRms = updateEnvelope(fastRms, normRms, attack = 0.68f, release = 0.24f)
        slowRms = updateEnvelope(slowRms, normRms, attack = 0.11f, release = 0.07f)

        fastBass = updateEnvelope(fastBass, normBass, attack = 0.72f, release = 0.26f)
        slowBass = updateEnvelope(slowBass, normBass, attack = 0.10f, release = 0.06f)

        fastHigh = updateEnvelope(fastHigh, normHigh, attack = 0.76f, release = 0.30f)
        slowHigh = updateEnvelope(slowHigh, normHigh, attack = 0.12f, release = 0.08f)

        // Positive half-wave rectified surge (fast envelope exceeding baseline)
        val fullSurge = ((fastRms - slowRms * 1.14f) / (slowRms + 0.10f)).coerceAtLeast(0f)
        val bassSurge = ((fastBass - slowBass * 1.16f) / (slowBass + 0.09f)).coerceAtLeast(0f)
        val highSurge = ((fastHigh - slowHigh * 1.20f) / (slowHigh + 0.09f)).coerceAtLeast(0f)

        val weightedSurge = (fullSurge * 0.44f + bassSurge * 0.68f + highSurge * 0.42f) * silenceGate
        val transientImpulse = if (weightedSurge > 0.01f) {
            (1f - exp(-weightedSurge * 1.45f)).coerceIn(0f, 1f)
        } else {
            0f
        }

        return AudioTransientSnapshot(
            rmsLevel = fastRms.coerceIn(0f, 1f),
            bassEnergy = fastBass.coerceIn(0f, 1f),
            highEnergy = fastHigh.coerceIn(0f, 1f),
            transientImpulse = transientImpulse,
            timestampNanos = nowNanos
        )
    }

    private fun updateEnvelope(current: Float, target: Float, attack: Float, release: Float): Float {
        val coeff = if (target >= current) attack else release
        return current + (target - current) * coeff
    }

    companion object {
        private const val TARGET_FRAMES_PER_BUFFER = 96
        private const val MAX_SCRATCH_FRAMES = 128
    }
}
