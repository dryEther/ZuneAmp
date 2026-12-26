package com.example.data.player.sonic

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import com.example.model.TrackSonicFeatures
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin, zero-native-dependency on-device acoustic Sonic Analysis engine.
 *
 * Extracts a compact 28-dimensional musical fingerprint from a 24-second center excerpt
 * (or full track if shorter):
 * - **Integrated Loudness (LUFS), True Peak, ReplayGain dB, Dynamic Range dB**
 * - **Tempo (BPM) & Rhythmic Confidence** (spectral-flux onset autocorrelation, 60..180 BPM)
 * - **Spectral Brightness (Centroid), Rolloff (85%), Flatness, Zero-Crossing Rate**
 * - **12-Bin Pitch-Class Chroma Profile** (harmonic key compatibility for DJ transitions)
 * - **8-Band Log-Mel Spectral Timbre Vector** (vocal/instrumental texture similarity)
 */
object OnDeviceAcousticAnalyzer {

    private const val TAG = "OnDeviceSonicAnalyzer"
    private const val FFT_SIZE = 1024
    private const val HOP_SIZE = 512
    private const val TARGET_ANALYSIS_RATE = 22_050
    private const val MAX_EXCERPT_SECONDS = 24
    private const val MAX_ANALYSIS_SAMPLES = TARGET_ANALYSIS_RATE * MAX_EXCERPT_SECONDS
    private const val REPLAY_GAIN_REFERENCE_LUFS = -18.0f

    private val hannWindow: FloatArray by lazy {
        FloatArray(FFT_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
        }
    }

    /**
     * Decodes a short center musical excerpt from a SAF `content://` URI (or `file://` URI)
     * via Android's hardware-accelerated `MediaExtractor` + `MediaCodec` and computes its
     * [TrackSonicFeatures] fingerprint.
     */
    fun analyzeUri(
        context: Context,
        uri: Uri,
        sourceId: String,
        ratingKey: String,
        origin: String = TrackSonicFeatures.ORIGIN_LOCAL_DSP
    ): TrackSonicFeatures? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            decodeAndAnalyze(extractor, sourceId, ratingKey, origin)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed sonic analysis for URI $uri: ${t.message}")
            null
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Decodes a center excerpt from a cached/downloaded local [File] (e.g. for non-Sonic remote
     * servers) and computes its [TrackSonicFeatures] fingerprint.
     */
    fun analyzeFile(
        file: File,
        sourceId: String,
        ratingKey: String,
        origin: String = TrackSonicFeatures.ORIGIN_CACHED_STREAM_DSP
    ): TrackSonicFeatures? {
        if (!file.exists() || file.length() < 4096L) return null
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            decodeAndAnalyze(extractor, sourceId, ratingKey, origin)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed sonic analysis for file ${file.name}: ${t.message}")
            null
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun decodeAndAnalyze(
        extractor: MediaExtractor,
        sourceId: String,
        ratingKey: String,
        origin: String
    ): TrackSonicFeatures? {
        var audioTrackIdx = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/", ignoreCase = true)) {
                audioTrackIdx = i
                format = f
                break
            }
        }
        if (audioTrackIdx < 0 || format == null) return null

        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION)
        } else {
            0L
        }
        val initialSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            44_100
        }
        val initialChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
        } else {
            2
        }

        extractor.selectTrack(audioTrackIdx)

        // Seek to ~30% into longer tracks to skip silent intros/outros and capture core groove
        if (durationUs > 45_000_000L) {
            val seekUs = (durationUs * 3L) / 10L
            try {
                extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            } catch (_: Exception) {
            }
        }

        var codec: MediaCodec? = null
        return try {
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = initialSampleRate
            var channels = initialChannels
            var decimation = max(1, (sampleRate + TARGET_ANALYSIS_RATE / 2) / TARGET_ANALYSIS_RATE)
            var effectiveRate = sampleRate / decimation

            val pcmOut = FloatArray(MAX_ANALYSIS_SAMPLES)
            var outCount = 0
            var frameCounter = 0

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var noOutputLoops = 0

            while (!outputDone && outCount < MAX_ANALYSIS_SAMPLES && noOutputLoops < 200) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val read = extractor.readSampleData(inBuf, 0)
                            if (read < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                when {
                    outIdx >= 0 -> {
                        noOutputLoops = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outCount = appendDecimatedMonoPcm16(
                                buffer = outBuf,
                                offset = bufferInfo.offset,
                                size = bufferInfo.size,
                                channels = channels,
                                decimation = decimation,
                                dst = pcmOut,
                                dstCount = outCount,
                                frameCounterRef = intArrayOf(frameCounter)
                            ).also { (_, nextFrameCounter) ->
                                frameCounter = nextFrameCounter
                            }.first
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                        }
                        decimation = max(1, (sampleRate + TARGET_ANALYSIS_RATE / 2) / TARGET_ANALYSIS_RATE)
                        effectiveRate = (sampleRate / decimation).coerceAtLeast(8_000)
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        noOutputLoops++
                    }
                }
            }

            if (outCount < FFT_SIZE * 4) return null
            analyzeMonoPcm(
                samples = pcmOut,
                sampleCount = outCount,
                sampleRateHz = effectiveRate,
                sourceId = sourceId,
                ratingKey = ratingKey,
                origin = origin
            )
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Reads Little-Endian 16-bit PCM explicitly regardless of `ByteBuffer.order()` (immune to
     * Android `MediaCodec`'s `BIG_ENDIAN` buffer tag), downmixes to mono, and decimates cleanly.
     */
    private fun appendDecimatedMonoPcm16(
        buffer: ByteBuffer,
        offset: Int,
        size: Int,
        channels: Int,
        decimation: Int,
        dst: FloatArray,
        dstCount: Int,
        frameCounterRef: IntArray
    ): Pair<Int, Int> {
        val bytesPerFrame = channels * 2
        if (bytesPerFrame <= 0) return dstCount to frameCounterRef[0]
        val frameCount = size / bytesPerFrame
        val invChannels = 1f / (channels.toFloat() * 32768f)
        var outIdx = dstCount
        var fc = frameCounterRef[0]
        var pos = offset

        for (f in 0 until frameCount) {
            if (outIdx >= dst.size) break
            if (fc % decimation == 0) {
                var sum = 0f
                var chPos = pos
                for (ch in 0 until channels) {
                    val lo = buffer.get(chPos).toInt() and 0xFF
                    val hi = buffer.get(chPos + 1).toInt()
                    sum += ((hi shl 8) or lo).toFloat()
                    chPos += 2
                }
                dst[outIdx++] = sum * invChannels
            }
            fc++
            pos += bytesPerFrame
        }
        return outIdx to fc
    }

    /**
     * Pure-Kotlin deterministic acoustic feature extractor operating on normalized mono PCM
     * (`-1f..1f`). Directly callable in unit tests on JVM with zero Android runtime dependencies.
     */
    fun analyzeMonoPcm(
        samples: FloatArray,
        sampleCount: Int = samples.size,
        sampleRateHz: Int = TARGET_ANALYSIS_RATE,
        sourceId: String,
        ratingKey: String,
        origin: String = TrackSonicFeatures.ORIGIN_LOCAL_DSP
    ): TrackSonicFeatures {
        val n = sampleCount.coerceIn(0, samples.size)
        val sr = sampleRateHz.coerceIn(8_000, 192_000).toDouble()
        if (n < FFT_SIZE) {
            return defaultSilentProfile(sourceId, ratingKey, origin)
        }

        // 1. Time-domain True Peak, Integrated Loudness (approx LUFS), Zero-Crossing Rate
        var peakAbs = 0.0
        var sumSqAll = 0.0
        var zeroCrossings = 0
        var prevSign = samples[0] >= 0f
        // Light K-weighting 1-pole high-pass (~60 Hz) removes sub-audible DC rumble from loudness
        val hpAlpha = exp(-2.0 * PI * 60.0 / sr)
        var hpPrevIn = 0.0
        var hpPrevOut = 0.0
        var weightedSumSq = 0.0

        for (i in 0 until n) {
            val raw = samples[i].toDouble().let { if (it.isFinite()) it.coerceIn(-2.0, 2.0) else 0.0 }
            val a = abs(raw)
            if (a > peakAbs) peakAbs = a
            sumSqAll += raw * raw

            val sign = raw >= 0.0
            if (sign != prevSign) {
                zeroCrossings++
                prevSign = sign
            }

            val hpOut = hpAlpha * (hpPrevOut + raw - hpPrevIn)
            hpPrevIn = raw
            hpPrevOut = hpOut
            weightedSumSq += hpOut * hpOut
        }

        val overallRms = sqrt(sumSqAll / n.toDouble())
        val weightedRms = sqrt(weightedSumSq / n.toDouble())
        val loudnessLufs = if (weightedRms > 1e-6) {
            (20.0 * log10(weightedRms) - 0.691).toFloat().coerceIn(-55f, 0f)
        } else {
            -55f
        }
        val replayGainDb = (REPLAY_GAIN_REFERENCE_LUFS - loudnessLufs).coerceIn(-15f, 12f)
        val zcr = (zeroCrossings.toDouble() / n.toDouble()).toFloat().coerceIn(0f, 1f)

        // 2. Short-time FFT spectral analysis (Hann window, 50% overlap)
        val frameCount = ((n - FFT_SIZE) / HOP_SIZE) + 1
        val re = DoubleArray(FFT_SIZE)
        val im = DoubleArray(FFT_SIZE)
        val halfBins = FFT_SIZE / 2
        val prevMag = DoubleArray(halfBins)
        val onsetFlux = DoubleArray(frameCount)
        val frameRmsDb = DoubleArray(frameCount)

        val melAccum = DoubleArray(8)
        val chromaAccum = DoubleArray(12)
        var centroidSum = 0.0
        var rolloffSum = 0.0
        var flatnessSum = 0.0
        var activeFrames = 0

        val nyquist = sr * 0.5
        val binHz = sr / FFT_SIZE.toDouble()

        // Precompute Mel-band index (8 log-spaced perceptual bands from 60 Hz..min(10 kHz, Nyquist))
        val melMin = hzToMel(60.0)
        val melMax = hzToMel(min(10_000.0, nyquist))
        val binToMelBand = IntArray(halfBins) { bin ->
            val f = bin * binHz
            if (f < 55.0) -1
            else {
                val frac = ((hzToMel(f) - melMin) / (melMax - melMin).coerceAtLeast(1.0))
                (frac * 8.0).toInt().coerceIn(0, 7)
            }
        }
        // Precompute 12-bin Pitch-Class Chroma mapping (65 Hz..2400 Hz musical fundamental range)
        val binToChroma = IntArray(halfBins) { bin ->
            val f = bin * binHz
            if (f !in 65.0..2400.0) -1
            else {
                val midi = (12.0 * log2(f / 440.0) + 69.0).roundToInt()
                ((midi % 12) + 12) % 12
            }
        }

        val win = hannWindow
        for (frame in 0 until frameCount) {
            val base = frame * HOP_SIZE
            var frameSq = 0.0
            for (i in 0 until FFT_SIZE) {
                val s = samples[base + i].toDouble()
                frameSq += s * s
                re[i] = s * win[i]
                im[i] = 0.0
            }
            val rms = sqrt(frameSq / FFT_SIZE.toDouble())
            frameRmsDb[frame] = if (rms > 1e-6) 20.0 * log10(rms) else -90.0

            fftInPlace(re, im)

            var magSum = 0.0
            var weightedFreqSum = 0.0
            var logMagSum = 0.0
            var flux = 0.0
            var nonZeroBins = 0

            val frameMel = DoubleArray(8)
            for (b in 1 until halfBins) {
                val mag = sqrt(re[b] * re[b] + im[b] * im[b])
                val diff = mag - prevMag[b]
                if (diff > 0.0) flux += diff
                prevMag[b] = mag

                if (mag > 1e-9) {
                    magSum += mag
                    weightedFreqSum += mag * (b * binHz)
                    logMagSum += ln(mag)
                    nonZeroBins++
                }

                val melIdx = binToMelBand[b]
                if (melIdx >= 0) {
                    frameMel[melIdx] += mag * mag
                }
                val chromaIdx = binToChroma[b]
                if (chromaIdx >= 0) {
                    chromaAccum[chromaIdx] += mag * mag
                }
            }

            onsetFlux[frame] = flux

            if (rms > 0.002 && magSum > 1e-6) {
                activeFrames++
                val centroidHz = weightedFreqSum / magSum
                centroidSum += (centroidHz / nyquist).coerceIn(0.0, 1.0)

                val rolloffTarget = magSum * 0.85
                var cumMag = 0.0
                var rollBin = halfBins - 1
                for (b in 1 until halfBins) {
                    cumMag += prevMag[b]
                    if (cumMag >= rolloffTarget) {
                        rollBin = b
                        break
                    }
                }
                rolloffSum += ((rollBin * binHz) / nyquist).coerceIn(0.0, 1.0)

                val geoMean = exp(logMagSum / nonZeroBins.coerceAtLeast(1))
                val arithMean = magSum / nonZeroBins.coerceAtLeast(1)
                flatnessSum += (geoMean / arithMean.coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)

                for (m in 0 until 8) {
                    melAccum[m] += ln(1.0 + frameMel[m])
                }
            }
        }

        // Dynamic range: P95 - P10 of active frame loudness in dB
        val activeDb = frameRmsDb.filter { it > -70.0 }.sorted()
        val dynamicRangeDb = if (activeDb.size >= 10) {
            val p10 = activeDb[(activeDb.size * 0.10).toInt().coerceIn(0, activeDb.lastIndex)]
            val p95 = activeDb[(activeDb.size * 0.95).toInt().coerceIn(0, activeDb.lastIndex)]
            (p95 - p10).toFloat().coerceIn(0f, 40f)
        } else {
            6f
        }

        val invActive = 1.0 / activeFrames.coerceAtLeast(1).toDouble()
        val spectralCentroidNorm = (centroidSum * invActive).toFloat().coerceIn(0f, 1f)
        val spectralRolloffNorm = (rolloffSum * invActive).toFloat().coerceIn(0f, 1f)
        val spectralFlatness = (flatnessSum * invActive).toFloat().coerceIn(0f, 1f)
        val energy = (overallRms * 2.2).toFloat().coerceIn(0f, 1f)

        val melNorm = l2Normalize(melAccum)
        val chromaNorm = l2Normalize(chromaAccum)

        // 3. Tempo / BPM estimation via onset flux autocorrelation (60..180 BPM)
        val (bpm, bpmConfidence) = estimateTempoBpm(onsetFlux, sr / HOP_SIZE.toDouble())

        return TrackSonicFeatures(
            sourceId = sourceId,
            ratingKey = ratingKey,
            bpm = bpm,
            bpmConfidence = bpmConfidence,
            loudnessLufs = loudnessLufs,
            replayGainDb = replayGainDb,
            truePeakLinear = peakAbs.toFloat().coerceIn(0f, 2f),
            dynamicRangeDb = dynamicRangeDb,
            energy = energy,
            spectralCentroidNorm = spectralCentroidNorm,
            spectralRolloffNorm = spectralRolloffNorm,
            spectralFlatness = spectralFlatness,
            zeroCrossingRate = zcr,
            chroma12 = chromaNorm,
            melTimbre8 = melNorm,
            origin = origin,
            analyzerVersion = TrackSonicFeatures.CURRENT_ANALYZER_VERSION,
            analyzedAtMs = System.currentTimeMillis()
        )
    }

    private fun estimateTempoBpm(onsetFlux: DoubleArray, frameRateHz: Double): Pair<Float, Float> {
        val n = onsetFlux.size
        if (n < 64 || frameRateHz <= 1.0) return 110f to 0f

        // Zero out cold-start frame 0 (prevMag was empty) and apply light 3-tap smoothing (~23ms)
        // so non-integer beat periods (e.g., 120 BPM = 21.53 frames) correlate cleanly across lags.
        val smoothed = DoubleArray(n)
        for (i in 1 until n - 1) {
            val prev = if (i - 1 == 0) 0.0 else onsetFlux[i - 1]
            smoothed[i] = 0.25 * prev + 0.50 * onsetFlux[i] + 0.25 * onsetFlux[i + 1]
        }

        // Remove global average to isolate rhythmic attacks
        val mean = smoothed.average()
        val centered = DoubleArray(n) { i -> max(0.0, smoothed[i] - mean) }
        var totalEnergy = 0.0
        for (v in centered) totalEnergy += v * v
        if (totalEnergy < 1e-8) return 110f to 0f

        val minLag = (frameRateHz * 60.0 / 180.0).roundToInt().coerceAtLeast(4)
        val maxLag = (frameRateHz * 60.0 / 60.0).roundToInt().coerceAtMost(n / 2 - 1)
        if (maxLag <= minLag) return 110f to 0f

        val rawCorr = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) {
            var sum = 0.0
            val limit = n - lag
            for (i in 0 until limit) {
                sum += centered[i] * centered[i + lag]
            }
            rawCorr[lag] = sum / limit.coerceAtLeast(1)
        }

        fun peakNear(centerLag: Int): Double {
            var best = 0.0
            for (d in -1..1) {
                val idx = centerLag + d
                if (idx in minLag..maxLag && rawCorr[idx] > best) {
                    best = rawCorr[idx]
                }
            }
            return best
        }

        // Reinforce musical metrical harmonics (half-lag / double-lag) and favor natural 80..150 BPM center
        var bestLag = minLag
        var bestScore = -1.0
        var avgScore = 0.0
        var lagCount = 0

        for (lag in minLag..maxLag) {
            var score = rawCorr[lag]
            val doubleLag = lag * 2
            if (doubleLag <= maxLag) score += 0.35 * peakNear(doubleLag)
            val halfLag = lag / 2
            if (halfLag >= minLag) score += 0.20 * peakNear(halfLag)

            val candidateBpm = (frameRateHz * 60.0) / lag.toDouble()
            // Mild Gaussian perceptual prior centered near 115 BPM prevents sub-harmonic lock
            val prior = exp(-0.5 * ((candidateBpm - 115.0) / 55.0).let { it * it })
            val weighted = score * (0.75 + 0.25 * prior)

            avgScore += weighted
            lagCount++
            if (weighted > bestScore) {
                bestScore = weighted
                bestLag = lag
            }
        }

        val meanScore = avgScore / lagCount.coerceAtLeast(1)
        val bpm = ((frameRateHz * 60.0) / bestLag.toDouble()).toFloat().coerceIn(60f, 180f)
        val confidence = if (meanScore > 1e-9) {
            ((bestScore / meanScore - 1.0) / 3.5).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        return bpm to confidence
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)

    private fun l2Normalize(values: DoubleArray): List<Float> {
        var normSq = 0.0
        for (v in values) normSq += v * v
        val inv = if (normSq > 1e-12) 1.0 / sqrt(normSq) else 0.0
        return List(values.size) { i -> (values[i] * inv).toFloat().coerceIn(0f, 1f) }
    }

    /**
     * Iterative in-place radix-2 Cooley-Tukey FFT (`re.size` must be a power of 2).
     */
    private fun fftInPlace(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len.toDouble()
            val wStepRe = cos(angle)
            val wStepIm = sin(angle)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextWRe = wRe * wStepRe - wIm * wStepIm
                    wIm = wRe * wStepIm + wIm * wStepRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun defaultSilentProfile(
        sourceId: String,
        ratingKey: String,
        origin: String
    ): TrackSonicFeatures = TrackSonicFeatures(
        sourceId = sourceId,
        ratingKey = ratingKey,
        bpm = 110f,
        bpmConfidence = 0f,
        loudnessLufs = -24f,
        replayGainDb = 0f,
        truePeakLinear = 0f,
        dynamicRangeDb = 0f,
        energy = 0f,
        spectralCentroidNorm = 0f,
        spectralRolloffNorm = 0f,
        spectralFlatness = 0f,
        zeroCrossingRate = 0f,
        chroma12 = List(12) { 0f },
        melTimbre8 = List(8) { 0f },
        origin = origin,
        analyzerVersion = TrackSonicFeatures.CURRENT_ANALYZER_VERSION,
        analyzedAtMs = System.currentTimeMillis()
    )
}
