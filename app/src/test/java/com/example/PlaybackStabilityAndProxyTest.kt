package com.example

import android.app.Application
import androidx.media3.common.C
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.test.core.app.ApplicationProvider
import com.example.data.player.AdaptiveTransitLoadControl
import com.example.data.player.PlexAudioCacheManager
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaybackStabilityAndProxyTest {

    @Test
    fun adaptiveTransitLoadControl_enforcesBoundedRamCapAndSingleAllocatorAcrossProfiles(): Unit {
        val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
        val loadControl = AdaptiveTransitLoadControl(allocator)

        assertSame(allocator, loadControl.allocator)
        assertEquals(30_000L, loadControl.currentBackBufferDurationMs())
        assertEquals(AdaptiveTransitLoadControl.WIFI_TARGET_BUFFER_BYTES, loadControl.currentMaxTargetBufferBytes())

        loadControl.onPrepared(PlayerId.UNSET)

        // Below Wi-Fi minBuffer (12s) -> should continue loading
        assertTrue(loadControl.shouldContinueLoading(0L, 5_000_000L, 1.0f))
        // Hysteresis between minBuffer (12s) and maxBuffer (30s) -> keeps loading
        assertTrue(loadControl.shouldContinueLoading(0L, 20_000_000L, 1.0f))
        // At/above Wi-Fi maxBuffer (30s) -> stops loading
        assertFalse(loadControl.shouldContinueLoading(0L, 35_000_000L, 1.0f))

        // Switch to Transit -> higher maxBuffer (50s) and 16MB cap, same allocator
        loadControl.setTransitMode(true)
        assertSame(allocator, loadControl.allocator)
        assertEquals(20_000L, loadControl.currentBackBufferDurationMs())
        assertEquals(AdaptiveTransitLoadControl.TRANSIT_TARGET_BUFFER_BYTES, loadControl.currentMaxTargetBufferBytes())
        assertTrue(loadControl.shouldContinueLoading(0L, 15_000_000L, 1.0f))

        // Switch to Aggressive Recovery -> 20MB cap, 30s back-buffer, still same allocator
        loadControl.setAggressiveRecoveryBuffering(true)
        assertSame(allocator, loadControl.allocator)
        assertEquals(30_000L, loadControl.currentBackBufferDurationMs())
        assertEquals(AdaptiveTransitLoadControl.RECOVERY_TARGET_BUFFER_BYTES, loadControl.currentMaxTargetBufferBytes())

        // Verify startup buffer threshold works for initial playback and after rebuffering
        assertFalse(loadControl.shouldStartPlayback(100_000L, 1.0f, false, C.TIME_UNSET))
        assertTrue(loadControl.shouldStartPlayback(300_000L, 1.0f, false, C.TIME_UNSET))
        assertFalse(loadControl.shouldStartPlayback(500_000L, 1.0f, true, C.TIME_UNSET))
        assertTrue(loadControl.shouldStartPlayback(1_200_000L, 1.0f, true, C.TIME_UNSET))

        // Simulate hitting the hard RAM cap -> must stop loading even when bufferedDurationUs is low
        val allocations = ArrayList<androidx.media3.exoplayer.upstream.Allocation>()
        while (allocator.totalBytesAllocated < loadControl.currentMaxTargetBufferBytes()) {
            allocations.add(allocator.allocate())
        }
        assertFalse(
            "LoadControl must enforce hard RAM cap to prevent Hi-Res FLAC OOM",
            loadControl.shouldContinueLoading(0L, 1_000_000L, 1.0f)
        )
        allocations.forEach { allocator.release(it) }

        loadControl.onStopped(PlayerId.UNSET)
        loadControl.onReleased(PlayerId.UNSET)
    }

    @Test
    fun proxyRemoteStream_decoupledSpoolingDelivers100PercentWhenClientPausesMidTrack(): Unit {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val cacheManager = PlexAudioCacheManager(context)
        val ratingKey = "spool_test_${System.currentTimeMillis()}"

        // Build a 192 KB synthetic FLAC-headered audio payload
        val payloadSize = 192 * 1024
        val expectedPayload = ByteArray(payloadSize) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
        expectedPayload[0] = 'f'.code.toByte()
        expectedPayload[1] = 'L'.code.toByte()
        expectedPayload[2] = 'a'.code.toByte()
        expectedPayload[3] = 'C'.code.toByte()

        val upstreamFinishedLatch = CountDownLatch(1)
        val upstreamServer = ServerSocket(0)
        val upstreamPort = upstreamServer.localPort
        val serverThread = thread(isDaemon = true) {
            try {
                upstreamServer.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isBlank()) break
                    }
                    val out = client.getOutputStream()
                    val headers = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: audio/flac\r\n" +
                        "Content-Length: $payloadSize\r\n" +
                        "Connection: close\r\n\r\n"
                    out.write(headers.toByteArray(Charsets.UTF_8))
                    out.write(expectedPayload)
                    out.flush()
                    upstreamFinishedLatch.countDown()
                }
            } catch (_: Exception) {}
        }

        try {
            val directUrl = "http://127.0.0.1:$upstreamPort/library/parts/9001/file.flac"
            val proxyUrl = cacheManager.getProxyStreamUrl(
                ratingKey = ratingKey,
                directUrl = directUrl,
                expectedDurationMs = 15_000L
            )
            assertTrue("Proxy server should bind to localhost", proxyUrl.startsWith("http://127.0.0.1:"))

            val connection = URL(proxyUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 10000
            assertEquals(200, connection.responseCode)

            val received = ByteArrayOutputStream(payloadSize)
            connection.inputStream.use { input ->
                val chunk = ByteArray(8192)
                var readTotal = 0
                var pausedOnce = false
                while (true) {
                    val n = input.read(chunk)
                    if (n == -1) break
                    received.write(chunk, 0, n)
                    readTotal += n
                    if (!pausedOnce && readTotal >= 32 * 1024) {
                        pausedOnce = true
                        // Simulate ExoPlayer filling its buffer and pausing socket reads mid-track.
                        // Because upstream spooling is decoupled, the upstream server finishes
                        // delivering all bytes into the spool file while the client is paused!
                        assertTrue(
                            "Upstream server should finish spooling even while client pauses reading",
                            upstreamFinishedLatch.await(3, TimeUnit.SECONDS)
                        )
                        Thread.sleep(250L)
                    }
                }
            }
            connection.disconnect()

            val actualPayload = received.toByteArray()
            assertEquals("Client must receive 100% of audio bytes without truncation", payloadSize, actualPayload.size)
            assertArrayEquals("Streamed bytes must match upstream payload exactly", expectedPayload, actualPayload)

            // Wait briefly for proxy finally block to commit the complete smart-cache file
            var cachedFile = cacheManager.getCachedFile(ratingKey, expectedDurationMs = 15_000L)
            var attempts = 0
            while (cachedFile == null && attempts < 20) {
                Thread.sleep(50L)
                cachedFile = cacheManager.getCachedFile(ratingKey, expectedDurationMs = 15_000L)
                attempts++
            }
            assertNotNull("Completed proxied track must be committed to smart cache", cachedFile)
            assertEquals(payloadSize.toLong(), cachedFile!!.length())
            assertTrue(
                "Committed track must appear in O(1) listFullyCachedTrackKeys",
                ratingKey in cacheManager.listFullyCachedTrackKeys()
            )
        } finally {
            cacheManager.evictSmartCacheFile(ratingKey)
            cacheManager.release()
            runCatching { upstreamServer.close() }
            serverThread.join(1000L)
        }
    }

    @Test
    fun wifiUncachedTrackWithBitPerfectOffStreamsDirectOriginalWithoutTranscodeCascade(): Unit {
        val context: android.content.Context = androidx.test.core.app.ApplicationProvider.getApplicationContext()
        val settingsStorage = com.example.data.local.PlaybackSettingsStorage(context)
        val defaultSettings = settingsStorage.getSettings()
        assertFalse(
            "Default adaptiveAudioStreamingEnabled must be false so Wi-Fi never cycles transcode rates",
            defaultSettings.adaptiveAudioStreamingEnabled
        )

        val manager = com.example.data.player.MusicPlayerManager(context)
        try {
            manager.updatePlaybackSettings(
                defaultSettings.copy(
                    bitPerfectStreamingEnabled = false,
                    adaptiveAudioStreamingEnabled = false,
                    alwaysTranscodeOnMobileData = true,
                    mobileDataMaxBitrateKbps = 192
                )
            )
            manager.updateActiveServer(
                serverUrl = "https://plex.example.com:32400",
                token = "test-token-wifi",
                candidates = listOf("https://192-168-1-20.abcd.plex.direct:32400")
            )
            manager.networkMonitor.overrideNetworkStateForTesting(
                type = com.example.data.player.NetworkType.WIFI,
                isMetered = false,
                isConnected = true
            )

            val track = com.example.model.Track(
                id = "uncached_wifi_1",
                ratingKey = "uncached_wifi_1",
                title = "Random Uncached Song",
                artist = "Artist",
                album = "Album",
                durationMs = 240_000L,
                streamUrl = "https://plex.example.com:32400/library/parts/901/1/song.flac?X-Plex-Token=test-token-wifi",
                format = "FLAC",
                bitrate = "980 kbps"
            )

            val playableUrl = manager.getPlayableUrl(track)
            assertTrue(
                "Uncached Wi-Fi track with Bit-Perfect OFF must stream direct /library/parts/ Original: $playableUrl",
                playableUrl.contains("/library/parts/")
            )

            val candidates = manager.buildAdaptiveCandidateUrls(track, playableUrl)
            assertTrue(
                "Direct Wi-Fi failover candidates must NOT inject cascading reduced-bitrate Ogg transcodes: $candidates",
                candidates.none { it.contains("start.ogg", ignoreCase = true) || it.contains("directPlay=0", ignoreCase = true) }
            )

            // Switching to Mobile Data with Server-Side Transcoding ON should produce a clean server-side transcode URL
            manager.networkMonitor.overrideNetworkStateForTesting(
                type = com.example.data.player.NetworkType.CELLULAR,
                isMetered = true,
                isConnected = true
            )
            val mobileUrl = manager.getPlayableUrl(track)
            assertTrue(
                "Mobile Data with Server-Side Transcoding ON must request Plex server-side transcode: $mobileUrl",
                mobileUrl.contains("/music/:/transcode/universal/start.ogg") &&
                    mobileUrl.contains("directPlay=0") &&
                    mobileUrl.contains("maxAudioBitrate=192")
            )
        } finally {
            manager.release()
        }
    }
}
