package com.example.data.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.example.model.BiquadCoefficients
import com.example.model.ParametricEqConfig
import com.example.model.PeqMath
import com.example.model.VinylFilterConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Acoustic category of the currently active audio output sink used to adapt Zune Effect
 * low-end extension and spatial width cleanly without distorting tiny speakers or car cabins.
 */
enum class AudioOutputAcousticProfile {
    HEADPHONES_OR_DAC,
    EXTERNAL_SPEAKER_OR_CAR,
    BUILTIN_SPEAKER
}

/**
 * Shared lock-free coordinator holding the active [ParametricEqConfig], Bit-Perfect bypass state,
 * and active [AudioOutputAcousticProfile].
 *
 * Each ExoPlayer deck (primary player and seamless ABR standby deck) creates its own isolated
 * [ParametricEqAudioProcessor] instance bound to this controller so per-stream biquad delay lines
 * and output buffers are never shared across decks, while parameter edits from the Graphical PEQ
 * take effect immediately on all active decks without restarting playback.
 */
class ParametricEqDspController {

    internal data class StateSnapshot(
        val revision: Long,
        val config: ParametricEqConfig,
        val zuneEffectLevel: Int,
        val vinylFilter: VinylFilterConfig = VinylFilterConfig(),
        val bypassedByBitPerfect: Boolean,
        val outputProfile: AudioOutputAcousticProfile = AudioOutputAcousticProfile.HEADPHONES_OR_DAC,
        val replayGainLinear: Double = 1.0
    ) {
        val zuneEffectEnabled: Boolean
            get() = zuneEffectLevel > 0

        val vinylFilterEnabled: Boolean
            get() = vinylFilter.enabled
    }

    @Volatile
    internal var currentSnapshot: StateSnapshot = StateSnapshot(
        revision = 0L,
        config = ParametricEqConfig(),
        zuneEffectLevel = 0,
        vinylFilter = VinylFilterConfig(),
        bypassedByBitPerfect = false,
        outputProfile = AudioOutputAcousticProfile.HEADPHONES_OR_DAC,
        replayGainLinear = 1.0
    )
        private set

    @Synchronized
    fun update(
        config: ParametricEqConfig,
        bypassedByBitPerfect: Boolean,
        zuneEffectLevel: Int = currentSnapshot.zuneEffectLevel,
        vinylFilter: VinylFilterConfig = currentSnapshot.vinylFilter,
        outputProfile: AudioOutputAcousticProfile = currentSnapshot.outputProfile,
        replayGainLinear: Double = currentSnapshot.replayGainLinear
    ) {
        val clampedLevel = zuneEffectLevel.coerceIn(0, 2)
        val normalizedVinyl = vinylFilter.normalized().let {
            if (clampedLevel > 0 && it.enabled) it.copy(enabled = false) else it
        }
        val normalizedPeq = if ((clampedLevel > 0 || normalizedVinyl.enabled) && config.enabled) {
            config.copy(enabled = false)
        } else {
            config
        }
        val safeReplayGain = if (bypassedByBitPerfect || !replayGainLinear.isFinite()) {
            1.0
        } else {
            replayGainLinear.coerceIn(0.1, 2.5)
        }
        val nextRev = currentSnapshot.revision + 1L
        currentSnapshot = StateSnapshot(
            revision = nextRev,
            config = normalizedPeq,
            zuneEffectLevel = clampedLevel,
            vinylFilter = normalizedVinyl,
            bypassedByBitPerfect = bypassedByBitPerfect,
            outputProfile = outputProfile,
            replayGainLinear = safeReplayGain
        )
    }

    @OptIn(UnstableApi::class)
    fun createAudioProcessor(): ParametricEqAudioProcessor {
        return ParametricEqAudioProcessor(this)
    }

    @OptIn(UnstableApi::class)
    fun createZuneEffectAudioProcessor(): ZuneEffectAudioProcessor {
        return ZuneEffectAudioProcessor(this)
    }

    @OptIn(UnstableApi::class)
    fun createVinylWarmthAudioProcessor(): VinylWarmthAudioProcessor {
        return VinylWarmthAudioProcessor(this)
    }

    @OptIn(UnstableApi::class)
    fun createRenderersFactory(context: Context): RenderersFactory {
        return object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                val bufferSizeProvider = DefaultAudioTrackBufferSizeProvider.Builder()
                    .setMinPcmBufferDurationUs(350_000)
                    .setMaxPcmBufferDurationUs(1_000_000)
                    .build()
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioTrackBufferSizeProvider(bufferSizeProvider)
                    .setAudioProcessors(
                        arrayOf(
                            createAudioProcessor(),
                            createZuneEffectAudioProcessor(),
                            createVinylWarmthAudioProcessor()
                        )
                    )
                    .build()
            }

            // Audio-only music player: omit video & camera-motion MediaCodec renderers so embedded
            // album-art video tracks or standby decks never consume scarce system MediaCodec slots.
            override fun buildVideoRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: Handler,
                eventListener: VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: ArrayList<Renderer>
            ) {
                // Intentionally empty for audio-only playback
            }

            override fun buildCameraMotionRenderers(
                context: Context,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>
            ) {
                // Intentionally empty for audio-only playback
            }
        }.setEnableDecoderFallback(true)
    }
}

/**
 * Studio-grade, real-time 8-band floating-point Biquad Parametric Equalizer [AudioProcessor]
 * for Media3 ExoPlayer (`DefaultAudioSink`).
 *
 * - Processes PCM 16-bit and PCM Float streams in double-precision Direct Form II Transposed.
 * - Supports live hot-swapping of band frequencies, gains, Q-factors, filter topologies, and
 *   auto-preamp anti-clipping headroom while audio is playing with zero dropouts.
 * - Automatically performs a bit-exact zero-modification passthrough whenever PEQ is disabled
 *   or Bit-Perfect USB DAC / Unity Bypass mode is active.
 */
@OptIn(UnstableApi::class)
class ParametricEqAudioProcessor(
    private val controller: ParametricEqDspController
) : BaseAudioProcessor() {

    private var channelCount: Int = 2
    private var sampleRateHz: Double = 48_000.0
    private var pcmEncoding: Int = C.ENCODING_PCM_16BIT

    private var appliedRevision: Long = -1L
    private var isProcessingActive: Boolean = false
    private var preampLinear: Double = 1.0
    private var activeBands: Array<BiquadCoefficients> = emptyArray()

    // Direct Form II Transposed filter delay memory: [bandIndex][channelIndex]
    private var z1: Array<DoubleArray> = emptyArray()
    private var z2: Array<DoubleArray> = emptyArray()

    // Read-only in-process PCM transient analyzer for reactive Now Playing visuals
    private val transientAnalyzer = PcmAudioTransientAnalyzer()

    // Reusable bulk I/O scratch buffer (eliminates per-sample DirectByteBuffer JNI crossings & byte-order hazards)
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
            appliedRevision = -1L
            transientAnalyzer.configure(sampleRateHz, channelCount)
            syncCoefficientsIfNeeded(resetState = true)
            inputAudioFormat
        } catch (t: Throwable) {
            android.util.Log.e("ParametricEqDSP", "PEQ onConfigure failed; bypassing safely", t)
            isProcessingActive = false
            clearFilterDelayState()
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun onFlush() {
        clearFilterDelayState()
        transientAnalyzer.reset()
        LiveAudioTransientBus.clear()
    }

    override fun onReset() {
        activeBands = emptyArray()
        z1 = emptyArray()
        z2 = emptyArray()
        appliedRevision = -1L
        isProcessingActive = false
        transientAnalyzer.reset()
        LiveAudioTransientBus.clear()
    }

    private fun clearFilterDelayState() {
        for (i in z1.indices) {
            z1[i].fill(0.0)
            z2[i].fill(0.0)
        }
    }

    private fun syncCoefficientsIfNeeded(resetState: Boolean) {
        val snap = controller.currentSnapshot
        if (!resetState && snap.revision == appliedRevision) return
        appliedRevision = snap.revision

        // Bit-Perfect mode guarantees 100% untouched zero-modification PCM passthrough
        if (snap.bypassedByBitPerfect) {
            isProcessingActive = false
            activeBands = emptyArray()
            preampLinear = 1.0
            return
        }

        val wasActive = isProcessingActive
        val hadPeqBands = activeBands.isNotEmpty()
        val replayGain = if (snap.replayGainLinear.isFinite()) snap.replayGainLinear.coerceIn(0.1, 2.5) else 1.0
        val hasReplayGain = kotlin.math.abs(replayGain - 1.0) >= 0.004
        val peqActive = snap.config.enabled && snap.zuneEffectLevel == 0 && !snap.vinylFilter.enabled

        if (!peqActive) {
            if (!hasReplayGain) {
                isProcessingActive = false
                activeBands = emptyArray()
                preampLinear = 1.0
                return
            }
            activeBands = emptyArray()
            preampLinear = replayGain
            isProcessingActive = true
            return
        }

        val bands = snap.config.bands
        val computed = Array(bands.size) { idx ->
            PeqMath.computeCoefficients(bands[idx], sampleRateHz)
        }
        val anyNonIdentity = computed.any { !it.isIdentity }
        val effectivePreampDb = snap.config.computeEffectivePreampDb(sampleRateHz)
        preampLinear = PeqMath.dbToLinear(effectivePreampDb) * replayGain

        if (!anyNonIdentity && kotlin.math.abs(effectivePreampDb) < 0.02f && !hasReplayGain) {
            isProcessingActive = false
            return
        }

        if (resetState || !wasActive || !hadPeqBands || z1.size != computed.size || (z1.isNotEmpty() && z1[0].size != channelCount)) {
            z1 = Array(computed.size) { DoubleArray(channelCount) }
            z2 = Array(computed.size) { DoubleArray(channelCount) }
        }
        activeBands = computed
        isProcessingActive = true
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val startPos = inputBuffer.position()
        try {
            transientAnalyzer.analyzeBufferAndPublish(
                buffer = inputBuffer,
                isFloatPcm = (pcmEncoding == C.ENCODING_PCM_FLOAT)
            )
        } catch (_: Throwable) {
            // Never disrupt audio playback if telemetry scan fails; restore cursor strictly
            inputBuffer.position(startPos)
        }
        syncCoefficientsIfNeeded(resetState = false)

        val outBuffer = replaceOutputBuffer(remaining)
        // Android MediaCodec PCM buffers arrive tagged BIG_ENDIAN despite containing native
        // Little-Endian PCM bytes. Always keep output in nativeOrder() and decode/encode explicitly.
        if (outBuffer.order() != ByteOrder.nativeOrder()) {
            outBuffer.order(ByteOrder.nativeOrder())
        }
        if (!isProcessingActive) {
            outBuffer.put(inputBuffer)
            outBuffer.flip()
            return
        }

        val bands = activeBands
        val bandCount = bands.size
        val channels = channelCount.coerceAtLeast(1)
        val gain = if (preampLinear.isFinite()) preampLinear else 1.0

        try {
            if (pcmEncoding == C.ENCODING_PCM_16BIT) {
                val bytesPerFrame = channels * 2
                if (ioScratchBytes.size < bytesPerFrame) {
                    ioScratchBytes = ByteArray(bytesPerFrame * 64)
                }
                val ioBuf = ioScratchBytes
                val framesPerChunk = (ioBuf.size / bytesPerFrame).coerceAtLeast(1)
                var framesLeft = remaining / bytesPerFrame
                while (framesLeft > 0) {
                    val framesNow = min(framesLeft, framesPerChunk)
                    val chunkBytes = framesNow * bytesPerFrame
                    inputBuffer.get(ioBuf, 0, chunkBytes)
                    var offset = 0
                    for (f in 0 until framesNow) {
                        for (ch in 0 until channels) {
                            val lo = ioBuf[offset].toInt() and 0xFF
                            val hi = ioBuf[offset + 1].toInt()
                            val rawSample = (hi shl 8) or lo
                            var x = (rawSample.toDouble() / 32768.0) * gain
                            for (b in 0 until bandCount) {
                                val c = bands[b]
                                if (c.isIdentity) continue
                                val y = c.b0 * x + z1[b][ch]
                                val nextZ1 = c.b1 * x - c.a1 * y + z2[b][ch]
                                val nextZ2 = c.b2 * x - c.a2 * y
                                if (y.isFinite() && nextZ1.isFinite() && nextZ2.isFinite()) {
                                    z1[b][ch] = if (kotlin.math.abs(nextZ1) < 1e-18) 0.0 else nextZ1
                                    z2[b][ch] = if (kotlin.math.abs(nextZ2) < 1e-18) 0.0 else nextZ2
                                    x = y
                                } else {
                                    z1[b][ch] = 0.0
                                    z2[b][ch] = 0.0
                                    x = 0.0
                                }
                            }
                            val safeX = if (x.isFinite()) x else 0.0
                            val clamped = (safeX * 32767.0).roundToInt().coerceIn(-32768, 32767)
                            ioBuf[offset] = (clamped and 0xFF).toByte()
                            ioBuf[offset + 1] = ((clamped ushr 8) and 0xFF).toByte()
                            offset += 2
                        }
                    }
                    outBuffer.put(ioBuf, 0, chunkBytes)
                    framesLeft -= framesNow
                }
            } else {
                val bytesPerFrame = channels * 4
                if (ioScratchBytes.size < bytesPerFrame) {
                    ioScratchBytes = ByteArray(bytesPerFrame * 64)
                }
                val ioBuf = ioScratchBytes
                val framesPerChunk = (ioBuf.size / bytesPerFrame).coerceAtLeast(1)
                var framesLeft = remaining / bytesPerFrame
                while (framesLeft > 0) {
                    val framesNow = min(framesLeft, framesPerChunk)
                    val chunkBytes = framesNow * bytesPerFrame
                    inputBuffer.get(ioBuf, 0, chunkBytes)
                    var offset = 0
                    for (f in 0 until framesNow) {
                        for (ch in 0 until channels) {
                            val bits = (ioBuf[offset].toInt() and 0xFF) or
                                ((ioBuf[offset + 1].toInt() and 0xFF) shl 8) or
                                ((ioBuf[offset + 2].toInt() and 0xFF) shl 16) or
                                ((ioBuf[offset + 3].toInt() and 0xFF) shl 24)
                            val raw = Float.fromBits(bits).toDouble()
                            var x = (if (raw.isFinite()) raw.coerceIn(-4.0, 4.0) else 0.0) * gain
                            for (b in 0 until bandCount) {
                                val c = bands[b]
                                if (c.isIdentity) continue
                                val y = c.b0 * x + z1[b][ch]
                                val nextZ1 = c.b1 * x - c.a1 * y + z2[b][ch]
                                val nextZ2 = c.b2 * x - c.a2 * y
                                if (y.isFinite() && nextZ1.isFinite() && nextZ2.isFinite()) {
                                    z1[b][ch] = if (kotlin.math.abs(nextZ1) < 1e-18) 0.0 else nextZ1
                                    z2[b][ch] = if (kotlin.math.abs(nextZ2) < 1e-18) 0.0 else nextZ2
                                    x = y
                                } else {
                                    z1[b][ch] = 0.0
                                    z2[b][ch] = 0.0
                                    x = 0.0
                                }
                            }
                            val safeX = if (x.isFinite()) x.coerceIn(-1.0, 1.0) else 0.0
                            val outBits = safeX.toFloat().toRawBits()
                            ioBuf[offset] = (outBits and 0xFF).toByte()
                            ioBuf[offset + 1] = ((outBits ushr 8) and 0xFF).toByte()
                            ioBuf[offset + 2] = ((outBits ushr 16) and 0xFF).toByte()
                            ioBuf[offset + 3] = ((outBits ushr 24) and 0xFF).toByte()
                            offset += 4
                        }
                    }
                    outBuffer.put(ioBuf, 0, chunkBytes)
                    framesLeft -= framesNow
                }
            }
            // Guarantee 100% consumption of inputBuffer even on odd trailing bytes
            while (inputBuffer.hasRemaining() && outBuffer.hasRemaining()) {
                outBuffer.put(inputBuffer.get())
            }
        } catch (t: Throwable) {
            android.util.Log.e("ParametricEqDSP", "PEQ queueInput failed; falling back to bit-exact passthrough", t)
            clearFilterDelayState()
            isProcessingActive = false
            inputBuffer.position(startPos)
            outBuffer.clear()
            outBuffer.put(inputBuffer)
        }

        outBuffer.flip()
    }

    companion object {
        private const val IO_SCRATCH_BYTES = 8192
    }
}
