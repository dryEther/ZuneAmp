package com.example

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.test.core.app.ApplicationProvider
import com.example.data.player.MusicPlayerManager
import com.example.data.player.ParametricEqDspController
import com.example.model.ParametricEqConfig
import com.example.model.PlaybackSettings
import com.example.model.Track
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ZuneEffectDspPipelineTest {

    @OptIn(UnstableApi::class)
    @Test
    fun audioProcessingPipeline_allZuneLevelsAndSampleRates_producesCleanAudibleOutput() {
        val controller = ParametricEqDspController()
        val peq = controller.createAudioProcessor()
        val zune = controller.createZuneEffectAudioProcessor()
        val pipeline = AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(peq, zune))

        val sampleRates = listOf(44_100, 48_000, 96_000, 192_000)
        val encodings = listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)
        val channelsList = listOf(1, 2, 6)

        for (sr in sampleRates) {
            for (enc in encodings) {
                for (ch in channelsList) {
                    val format = AudioProcessor.AudioFormat(sr, ch, enc)
                    val outFmt = pipeline.configure(format)
                    assertEquals("Format mismatch sr=$sr ch=$ch enc=$enc", format, outFmt)
                    pipeline.flush()
                    assertTrue("Pipeline should be operational sr=$sr ch=$ch enc=$enc", pipeline.isOperational)

                    for (level in 0..2) {
                        controller.update(
                            config = ParametricEqConfig(enabled = false),
                            bypassedByBitPerfect = false,
                            zuneEffectLevel = level
                        )
                        val frames = 1024
                        val bytesPerSample = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
                        val byteCount = frames * ch * bytesPerSample
                        val input = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())

                        for (f in 0 until frames) {
                            val t = f.toDouble() / sr.toDouble()
                            val sampleL = 0.45 * sin(2.0 * PI * 60.0 * t) + 0.30 * sin(2.0 * PI * 440.0 * t) + 0.20 * sin(2.0 * PI * 8000.0 * t)
                            val sampleR = 0.45 * sin(2.0 * PI * 60.0 * t) + 0.30 * sin(2.0 * PI * 660.0 * t) + 0.20 * sin(2.0 * PI * 9000.0 * t)
                            for (c in 0 until ch) {
                                val v = if (c % 2 == 0) sampleL else sampleR
                                if (enc == C.ENCODING_PCM_FLOAT) {
                                    input.putFloat(v.toFloat())
                                } else {
                                    input.putShort((v * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                                }
                            }
                        }
                        input.flip()

                        pipeline.queueInput(input)
                        assertEquals("Input buffer must be fully consumed (sr=$sr ch=$ch enc=$enc lv=$level)", 0, input.remaining())

                        val out = pipeline.output
                        assertEquals("Output byte count must match input (sr=$sr ch=$ch enc=$enc lv=$level)", byteCount, out.remaining())

                        var energy = 0.0
                        var maxSample = 0.0
                        while (out.hasRemaining()) {
                            val v = if (enc == C.ENCODING_PCM_FLOAT) {
                                val fl = out.float.toDouble()
                                assertFalse("NaN output at sr=$sr ch=$ch lv=$level", fl.isNaN())
                                assertFalse("Inf output at sr=$sr ch=$ch lv=$level", fl.isInfinite())
                                fl
                            } else {
                                out.short.toDouble() / 32768.0
                            }
                            energy += v * v
                            if (abs(v) > maxSample) maxSample = abs(v)
                        }
                        val rms = sqrt(energy / (frames * ch))
                        assertTrue("Expected audible non-zero RMS at sr=$sr ch=$ch enc=$enc lv=$level (got $rms)", rms > 0.05)
                        assertTrue("Expected bounded peak at sr=$sr ch=$ch enc=$enc lv=$level (got $maxSample)", maxSample <= 1.01)
                    }

                    // Drain EOS
                    pipeline.queueEndOfStream()
                    while (!pipeline.isEnded) {
                        val tail = pipeline.output
                        tail.position(tail.limit())
                    }
                    assertTrue(pipeline.isEnded)
                }
            }
        }
        pipeline.reset()
    }

    @OptIn(UnstableApi::class)
    @Test
    fun zuneEffect_edgeCases_nonAlignedBuffer_nanFloat_andStereoToMono_doNotCrashOrStall() {
        val controller = ParametricEqDspController()
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 2
        )
        val peq = controller.createAudioProcessor()
        val zune = controller.createZuneEffectAudioProcessor()
        val pipeline = AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(peq, zune))

        // 1. 6-channel 16-bit PCM with 4096-byte buffer (4096 % 12 == 4 -> unaligned!)
        pipeline.configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_16BIT))
        pipeline.flush()
        repeat(4) {
            val unaligned = ByteBuffer.allocateDirect(4096).order(ByteOrder.nativeOrder())
            for (i in 0 until 4096) unaligned.put((i and 0x7F).toByte())
            unaligned.flip()
            pipeline.queueInput(unaligned)
            assertEquals("Unaligned 6ch buffer must be 100% consumed without stalling", 0, unaligned.remaining())
            val uOut = pipeline.output
            assertEquals("Output size must match input size", 4096, uOut.remaining())
            uOut.position(uOut.limit())
        }

        // 2. Stereo -> Mono while active
        pipeline.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        pipeline.flush()
        val stereoBuf = ByteBuffer.allocateDirect(512).order(ByteOrder.nativeOrder())
        repeat(256) { stereoBuf.putShort(12000) }
        stereoBuf.flip()
        pipeline.queueInput(stereoBuf)
        assertEquals(0, stereoBuf.remaining())
        val stereoOut = pipeline.output
        stereoOut.position(stereoOut.limit())

        pipeline.configure(AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT))
        pipeline.flush()
        val monoBuf = ByteBuffer.allocateDirect(256).order(ByteOrder.nativeOrder())
        repeat(128) { monoBuf.putShort(12000) }
        monoBuf.flip()
        pipeline.queueInput(monoBuf)
        assertEquals(0, monoBuf.remaining())
        val monoOut = pipeline.output
        assertEquals(256, monoOut.remaining())
        assertEquals(12000.toShort(), monoOut.short)
        monoOut.position(monoOut.limit())

        // 3. NaN/Infinity PCM Float resilience (must never poison DSP memory or emit NaN)
        pipeline.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        pipeline.flush()
        val nanBuf = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder())
        nanBuf.putFloat(Float.NaN)
        nanBuf.putFloat(Float.POSITIVE_INFINITY)
        nanBuf.putFloat(Float.NEGATIVE_INFINITY)
        nanBuf.putFloat(0.5f)
        repeat(12) { nanBuf.putFloat(0.2f) }
        nanBuf.flip()
        pipeline.queueInput(nanBuf)
        assertEquals(0, nanBuf.remaining())
        val nanOut = pipeline.output
        var finiteNonZeroCount = 0
        while (nanOut.hasRemaining()) {
            val v = nanOut.float
            assertTrue("Output must always be finite after NaN/Inf input (got $v)", v.isFinite())
            if (abs(v) > 0.01f) finiteNonZeroCount++
        }
        assertTrue("Audio should recover immediately after NaN/Inf input", finiteNonZeroCount > 0)

        // 4. ParametricEqAudioProcessor NaN/Infinity & odd-byte resilience
        controller.update(
            config = ParametricEqConfig(enabled = true),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0
        )
        val peqNanBuf = ByteBuffer.allocateDirect(34).order(ByteOrder.nativeOrder())
        peqNanBuf.putFloat(Float.NaN)
        peqNanBuf.putFloat(Float.POSITIVE_INFINITY)
        repeat(6) { peqNanBuf.putFloat(0.25f) }
        peqNanBuf.put(0x01)
        peqNanBuf.put(0x02)
        peqNanBuf.flip()
        pipeline.queueInput(peqNanBuf)
        assertEquals("PEQ must consume 100% of buffer including trailing odd bytes", 0, peqNanBuf.remaining())
        val peqNanOut = pipeline.output
        assertEquals(34, peqNanOut.remaining())
        repeat(8) {
            val v = peqNanOut.float
            assertTrue("PEQ output must always be finite (got $v)", v.isFinite())
        }
        pipeline.reset()
    }

    @Test
    fun playbackSettings_zuneEffectCyclesTwoModesAndClampsLegacyLevels() {
        val off = PlaybackSettings(zuneEffectLevel = 0, parametricEq = ParametricEqConfig(enabled = true))
        val standard = off.cycleZuneEffectLevel()
        assertEquals(1, standard.zuneEffectLevel)
        assertFalse("Enabling Zune Effect must disable PEQ", standard.parametricEq.enabled)

        val plus = standard.cycleZuneEffectLevel()
        assertEquals(2, plus.zuneEffectLevel)
        assertFalse("Zune Effect + must keep PEQ disabled", plus.parametricEq.enabled)

        val backOff = plus.cycleZuneEffectLevel()
        assertEquals(0, backOff.zuneEffectLevel)

        // Legacy levels 3 and 4 clamp cleanly to level 2 (Zune Effect +)
        assertEquals(2, PlaybackSettings().withZuneEffectLevel(3).zuneEffectLevel)
        assertEquals(2, PlaybackSettings().withZuneEffectLevel(4).zuneEffectLevel)
    }

    @Test
    fun playbackSettings_audioProcessingGroup_enforcesThreeWayMutualExclusion() {
        // 1. Start with PEQ enabled -> enabling Bit-Perfect turns PEQ & Zune Effect off
        val peqOn = PlaybackSettings().withParametricEq(ParametricEqConfig(enabled = true))
        assertTrue(peqOn.parametricEq.enabled)
        assertEquals(0, peqOn.zuneEffectLevel)
        assertFalse(peqOn.bitPerfectStreamingEnabled)

        val bitPerfectFromPeq = peqOn.withBitPerfectStreaming(true)
        assertTrue(bitPerfectFromPeq.bitPerfectStreamingEnabled)
        assertFalse("Enabling Bit-Perfect must disable PEQ", bitPerfectFromPeq.parametricEq.enabled)
        assertEquals("Enabling Bit-Perfect must disable Zune Effect", 0, bitPerfectFromPeq.zuneEffectLevel)

        // 2. From Bit-Perfect -> enabling Zune Effect turns Bit-Perfect & PEQ off
        val zuneFromBitPerfect = bitPerfectFromPeq.cycleZuneEffectLevel(disableAutoBitPerfect = true)
        assertEquals(1, zuneFromBitPerfect.zuneEffectLevel)
        assertFalse("Enabling Zune Effect must disable Bit-Perfect", zuneFromBitPerfect.bitPerfectStreamingEnabled)
        assertFalse("Enabling Zune Effect must disable PEQ", zuneFromBitPerfect.parametricEq.enabled)
        assertFalse("USB DAC auto-bit-perfect must yield when explicitly switching to Zune Effect", zuneFromBitPerfect.usbDacAutoBitPerfect)

        // 3. From Zune Effect -> enabling Bit-Perfect turns Zune Effect & PEQ off
        val bitPerfectFromZune = zuneFromBitPerfect.withBitPerfectStreaming(true)
        assertTrue(bitPerfectFromZune.bitPerfectStreamingEnabled)
        assertEquals("Enabling Bit-Perfect must disable Zune Effect", 0, bitPerfectFromZune.zuneEffectLevel)
        assertFalse("Enabling Bit-Perfect must keep PEQ disabled", bitPerfectFromZune.parametricEq.enabled)

        // 4. From Bit-Perfect -> enabling PEQ turns Bit-Perfect & Zune Effect off
        val peqFromBitPerfect = bitPerfectFromZune.withParametricEq(
            ParametricEqConfig(enabled = true),
            disableAutoBitPerfect = true
        )
        assertTrue(peqFromBitPerfect.parametricEq.enabled)
        assertFalse("Enabling PEQ must disable Bit-Perfect", peqFromBitPerfect.bitPerfectStreamingEnabled)
        assertEquals("Enabling PEQ must keep Zune Effect off", 0, peqFromBitPerfect.zuneEffectLevel)

        // 5. Turning Bit-Perfect off with USB DAC connected disables both explicit & auto bit-perfect
        val usbBitPerfect = PlaybackSettings(
            bitPerfectStreamingEnabled = true,
            usbDacSupportEnabled = true,
            usbDacAutoBitPerfect = true
        )
        val allOff = usbBitPerfect.withBitPerfectStreaming(enabled = false, disableAutoBitPerfectWhenOff = true)
        assertFalse(allOff.isEffectiveBitPerfect(isUsbDacConnected = true))
        assertFalse(allOff.parametricEq.enabled)
        assertEquals(0, allOff.zuneEffectLevel)
    }

    @OptIn(UnstableApi::class)
    @Test
    fun zuneEffect_adaptsBassScaleBySonicSignature_andPreventsHeavyBassDistortion() {
        val sr = 48_000
        val controller = ParametricEqDspController()
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 2,
            outputProfile = com.example.data.player.AudioOutputAcousticProfile.HEADPHONES_OR_DAC
        )
        val zune = controller.createZuneEffectAudioProcessor()
        val format = AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT)
        zune.configure(format)
        zune.flush()

        // 1. Lean / acoustic sonic signature -> adaptive bass scale stays high (full Zune warmth)
        val blockFrames = 1024
        var sampleIdx = 0L
        repeat(70) { // ~1.5 seconds
            val buf = ByteBuffer.allocateDirect(blockFrames * 8).order(ByteOrder.nativeOrder())
            for (i in 0 until blockFrames) {
                val t = (sampleIdx++).toDouble() / sr
                val vL = 0.08 * sin(2.0 * PI * 60.0 * t) + 0.34 * sin(2.0 * PI * 800.0 * t) + 0.10 * sin(2.0 * PI * 6000.0 * t)
                val vR = 0.08 * sin(2.0 * PI * 60.0 * t) + 0.34 * sin(2.0 * PI * 920.0 * t) + 0.10 * sin(2.0 * PI * 6400.0 * t)
                buf.putFloat(vL.toFloat())
                buf.putFloat(vR.toFloat())
            }
            buf.flip()
            zune.queueInput(buf)
            val out = zune.output
            out.position(out.limit())
        }
        val leanBassScale = zune.currentAdaptiveBassScaleForTest
        assertTrue(
            "Lean tracks should retain high adaptive bass warmth (got $leanBassScale)",
            leanBassScale > 0.85
        )

        // 2. Hot, bass-heavy modern master -> adaptive bass scale automatically pulls back
        zune.flush()
        sampleIdx = 0L
        var steadyMaxPeak = 0.0
        val capturedL = DoubleArray(sr / 2) // Capture final 0.5s for spectral THD check
        var capturePos = 0

        repeat(96) { block -> // ~2.0 seconds of hot 60 Hz sub-bass (-1.7 dBFS)
            val buf = ByteBuffer.allocateDirect(blockFrames * 8).order(ByteOrder.nativeOrder())
            for (i in 0 until blockFrames) {
                val t = (sampleIdx++).toDouble() / sr
                val sub = 0.82 * sin(2.0 * PI * 60.0 * t)
                buf.putFloat(sub.toFloat())
                buf.putFloat(sub.toFloat())
            }
            buf.flip()
            zune.queueInput(buf)
            val out = zune.output
            for (i in 0 until blockFrames) {
                val oL = out.float.toDouble()
                val oR = out.float.toDouble()
                if (block >= 48) {
                    steadyMaxPeak = maxOf(steadyMaxPeak, abs(oL), abs(oR))
                    if (capturePos < capturedL.size) {
                        capturedL[capturePos++] = oL
                    }
                }
            }
        }

        val heavyBassScale = zune.currentAdaptiveBassScaleForTest
        assertTrue(
            "Bass-heavy hot master must dial back adaptive bass scale (got $heavyBassScale)",
            heavyBassScale < 0.25
        )
        assertTrue(
            "Output peak must stay strictly below clipping ceiling (got $steadyMaxPeak)",
            steadyMaxPeak <= 0.96
        )

        // Compute DFT harmonic distortion on steady-state 60 Hz sine (fundamental vs 2nd..5th harmonics)
        val n = capturePos
        fun dftMag(freqHz: Double): Double {
            var re = 0.0
            var im = 0.0
            val step = 2.0 * PI * freqHz / sr
            for (k in 0 until n) {
                val angle = step * k
                re += capturedL[k] * kotlin.math.cos(angle)
                im -= capturedL[k] * sin(angle)
            }
            return sqrt(re * re + im * im)
        }
        val f1 = dftMag(60.0)
        val harmonicsRms = sqrt(
            dftMag(120.0).let { it * it } +
                dftMag(180.0).let { it * it } +
                dftMag(240.0).let { it * it } +
                dftMag(300.0).let { it * it }
        )
        val thdRatio = if (f1 > 1e-6) harmonicsRms / f1 else 1.0
        assertTrue(
            "Hot 60 Hz sub-bass on Zune Effect + must remain clean and undistorted (THD=${"%.2f".format(thdRatio * 100)}%)",
            thdRatio < 0.035
        )

        // 3. Built-in phone speaker profile protects tiny drivers even on lean signals
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 2,
            outputProfile = com.example.data.player.AudioOutputAcousticProfile.BUILTIN_SPEAKER
        )
        zune.flush()
        sampleIdx = 0L
        repeat(70) {
            val buf = ByteBuffer.allocateDirect(blockFrames * 8).order(ByteOrder.nativeOrder())
            for (i in 0 until blockFrames) {
                val t = (sampleIdx++).toDouble() / sr
                val v = 0.08 * sin(2.0 * PI * 60.0 * t) + 0.34 * sin(2.0 * PI * 800.0 * t)
                buf.putFloat(v.toFloat())
                buf.putFloat(v.toFloat())
            }
            buf.flip()
            zune.queueInput(buf)
            val out = zune.output
            out.position(out.limit())
        }
        val speakerBassScale = zune.currentAdaptiveBassScaleForTest
        assertTrue(
            "Built-in speaker output profile should cap sub-bass lift (got $speakerBassScale vs headphone $leanBassScale)",
            speakerBassScale < 0.45 && speakerBassScale < leanBassScale
        )

        assertEquals(
            com.example.data.player.AudioOutputAcousticProfile.BUILTIN_SPEAKER,
            com.example.data.player.UsbDacAudioRouter.mapOutputAcousticProfile(
                android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            )
        )
        assertEquals(
            com.example.data.player.AudioOutputAcousticProfile.EXTERNAL_SPEAKER_OR_CAR,
            com.example.data.player.UsbDacAudioRouter.mapOutputAcousticProfile(
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                "Honda Car Audio"
            )
        )
        assertEquals(
            com.example.data.player.AudioOutputAcousticProfile.HEADPHONES_OR_DAC,
            com.example.data.player.UsbDacAudioRouter.mapOutputAcousticProfile(
                android.media.AudioDeviceInfo.TYPE_USB_DEVICE,
                "FiiO KA13"
            )
        )
        zune.reset()
    }

    @OptIn(UnstableApi::class)
    @Test
    fun defaultAudioSink_withCustomProcessors_handlesAllPcmFormatsAndStreaming() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = ParametricEqDspController()
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 2
        )
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(false)
            .setAudioProcessors(
                arrayOf(
                    controller.createAudioProcessor(),
                    controller.createZuneEffectAudioProcessor()
                )
            )
            .build()

        val formats = listOf(
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setChannelCount(2).setSampleRate(44_100).setPcmEncoding(C.ENCODING_PCM_16BIT).build(),
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setChannelCount(2).setSampleRate(48_000).setPcmEncoding(C.ENCODING_PCM_16BIT).build(),
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setChannelCount(2).setSampleRate(96_000).setPcmEncoding(C.ENCODING_PCM_24BIT).build(),
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setChannelCount(2).setSampleRate(48_000).setPcmEncoding(C.ENCODING_PCM_FLOAT).build(),
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setChannelCount(1).setSampleRate(44_100).setPcmEncoding(C.ENCODING_PCM_16BIT).build()
        )
        for (fmt in formats) {
            val supported = sink.supportsFormat(fmt)
            assertTrue("Sink must support format $fmt", supported)
            sink.configure(fmt, 0, null)
            sink.play()
            sink.flush()
        }
        sink.reset()
    }

    @OptIn(UnstableApi::class)
    @Test
    fun musicPlayerManager_streamsFromMockPlexServerViaLoopbackProxy() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wavBytes = buildStereoWavBytes(sampleRate = 44_100, durationSeconds = 2)
        val requestsReceived = AtomicInteger(0)
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    requestsReceived.incrementAndGet()
                    thread(isDaemon = true) {
                        sock.use { s ->
                            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                            reader.readLine() ?: return@use
                            while (true) {
                                val h = reader.readLine() ?: break
                                if (h.isBlank()) break
                            }
                            val out = s.getOutputStream()
                            val headers = "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: audio/wav\r\n" +
                                "Content-Length: ${wavBytes.size}\r\n" +
                                "Accept-Ranges: bytes\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(headers.toByteArray(Charsets.UTF_8))
                            out.write(wavBytes)
                            out.flush()
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        // Simulate local LAN Wi-Fi WITHOUT NET_CAPABILITY_INTERNET to verify LAN playback never stalls
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            shadowOf(cm).setNetworkCapabilities(activeNetwork, caps)
        }

        val manager = MusicPlayerManager(context)
        try {
            assertTrue("Local LAN Wi-Fi must be treated as connected", manager.networkMonitor.connectivityState.value.isConnected)
            manager.updateActiveServer("http://127.0.0.1:$port", "tok123")
            manager.updatePlaybackSettings(PlaybackSettings(zuneEffectLevel = 2))
            val track = Track(
                id = "t1",
                ratingKey = "101",
                title = "Test Track",
                artist = "Test Artist",
                album = "Test Album",
                durationMs = 2_000L,
                streamUrl = "http://127.0.0.1:$port/library/parts/101/file.wav?X-Plex-Token=tok123",
                format = "WAV",
                bitrate = "1411 kbps"
            )
            manager.playTrack(track, listOf(track))
            repeat(60) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(50)
                if (requestsReceived.get() > 0 && !manager.playbackState.value.isBuffering) return@repeat
            }
            val state = manager.playbackState.value
            assertTrue("Mock Plex server should have received audio stream request", requestsReceived.get() > 0)
            assertTrue("Playback should be active", state.isPlaying)
        } finally {
            manager.release()
            try { server.close() } catch (_: Exception) {}
            serverThread.interrupt()
        }
    }

    private fun buildStereoWavBytes(sampleRate: Int, durationSeconds: Int): ByteArray {
        val numChannels = 2
        val bitsPerSample = 16
        val numSamples = sampleRate * durationSeconds
        val dataSize = numSamples * numChannels * (bitsPerSample / 8)
        val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)

        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1) // PCM
        buffer.putShort(numChannels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * numChannels * bitsPerSample / 8)
        buffer.putShort((numChannels * bitsPerSample / 8).toShort())
        buffer.putShort(bitsPerSample.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)

        for (i in 0 until numSamples) {
            val s = (0.4 * sin(2.0 * PI * 440.0 * i / sampleRate) * 32767.0).toInt().toShort()
            buffer.putShort(s)
            buffer.putShort(s)
        }
        return buffer.array()
    }

    @OptIn(UnstableApi::class)
    @Test
    fun zuneEffect_realTimeThroughputAndHotMasterDistortionStayCleanAndFast(): Unit {
        val sr = 48_000
        val controller = ParametricEqDspController()
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 2,
            outputProfile = com.example.data.player.AudioOutputAcousticProfile.HEADPHONES_OR_DAC
        )
        val zune = controller.createZuneEffectAudioProcessor()
        zune.configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_16BIT))
        zune.flush()

        val blockFrames = 1024
        val inputChunk = ByteBuffer.allocateDirect(blockFrames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until blockFrames) {
            val t = i.toDouble() / sr
            // Hot -0.5 dBFS multi-tone stereo master (bass + mid + presence + air)
            val l = (0.34 * sin(2.0 * PI * 65.0 * t) +
                0.28 * sin(2.0 * PI * 440.0 * t) +
                0.18 * sin(2.0 * PI * 2800.0 * t) +
                0.12 * sin(2.0 * PI * 9500.0 * t)).coerceIn(-0.95, 0.95)
            val r = (0.34 * sin(2.0 * PI * 65.0 * t) +
                0.26 * sin(2.0 * PI * 520.0 * t) +
                0.18 * sin(2.0 * PI * 3100.0 * t) +
                0.12 * sin(2.0 * PI * 10200.0 * t)).coerceIn(-0.95, 0.95)
            inputChunk.putShort((l * 32767.0).toInt().toShort())
            inputChunk.putShort((r * 32767.0).toInt().toShort())
        }
        inputChunk.flip()

        // Warm up JIT slightly
        repeat(8) {
            inputChunk.rewind()
            zune.queueInput(inputChunk)
            val out = zune.output
            out.position(out.limit())
        }

        // Benchmark 2.0 full seconds of 48 kHz stereo PCM16 (~94 blocks of 1024 frames)
        val totalBlocks = 94
        var maxPeak = 0.0
        var consecutiveFullScaleCount = 0
        var maxConsecutiveFullScale = 0
        val startNs = System.nanoTime()
        repeat(totalBlocks) {
            inputChunk.rewind()
            zune.queueInput(inputChunk)
            val out = zune.output
            while (out.hasRemaining()) {
                val s = out.short.toInt()
                val norm = abs(s.toDouble()) / 32768.0
                if (norm > maxPeak) maxPeak = norm
                if (abs(s) >= 32765) {
                    consecutiveFullScaleCount++
                    if (consecutiveFullScaleCount > maxConsecutiveFullScale) {
                        maxConsecutiveFullScale = consecutiveFullScaleCount
                    }
                } else {
                    consecutiveFullScaleCount = 0
                }
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        assertTrue(
            "2.0s of 48kHz stereo Zune Effect+ must process far faster than real-time to prevent AudioTrack underruns (took ${"%.1f".format(elapsedMs)} ms)",
            elapsedMs < 300.0
        )
        assertTrue(
            "Hot stereo master must stay cleanly below hard clipping (maxPeak=$maxPeak)",
            maxPeak <= 0.99
        )
        assertEquals(
            "Must never produce flat-top hard-clipping runs (maxConsecutiveFullScale=$maxConsecutiveFullScale)",
            0,
            maxConsecutiveFullScale
        )

        // Verify pure 1 kHz stereo sine THD on Zune Effect + stays ultra-clean (< 1%)
        zune.flush()
        val captured = DoubleArray(sr / 2)
        var capPos = 0
        var sampleIdx = 0L
        repeat(72) { block ->
            val buf = ByteBuffer.allocateDirect(blockFrames * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until blockFrames) {
                val t = (sampleIdx++).toDouble() / sr
                val v = 0.72 * sin(2.0 * PI * 1000.0 * t)
                val s = (v * 32767.0).toInt().toShort()
                buf.putShort(s)
                buf.putShort(s)
            }
            buf.flip()
            zune.queueInput(buf)
            val out = zune.output
            for (i in 0 until blockFrames) {
                val l = out.short.toDouble() / 32768.0
                out.short // consume R
                if (block >= 32 && capPos < captured.size) {
                    captured[capPos++] = l
                }
            }
        }
        fun dftMag1k(freqHz: Double): Double {
            var re = 0.0
            var im = 0.0
            val step = 2.0 * PI * freqHz / sr
            for (k in 0 until capPos) {
                val angle = step * k
                re += captured[k] * kotlin.math.cos(angle)
                im -= captured[k] * sin(angle)
            }
            return sqrt(re * re + im * im)
        }
        val f1 = dftMag1k(1000.0)
        val harm = sqrt(
            dftMag1k(2000.0).let { it * it } +
                dftMag1k(3000.0).let { it * it } +
                dftMag1k(4000.0).let { it * it } +
                dftMag1k(5000.0).let { it * it }
        )
        val thd = if (f1 > 1e-6) harm / f1 else 1.0
        assertTrue(
            "1 kHz stereo tone through Zune Effect+ must have ultra-low THD (got ${"%.3f".format(thd * 100)}%)",
            thd < 0.01
        )
        zune.reset()
    }
}
