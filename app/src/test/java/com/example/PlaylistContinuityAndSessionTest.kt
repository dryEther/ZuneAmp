package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PlexServerStorage
import com.example.data.player.MusicPlayerManager
import com.example.data.player.PlexAudioCacheManager
import com.example.model.AudioQualityTier
import com.example.model.Track
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistContinuityAndSessionTest {

    private fun extractParam(url: String, name: String): String {
        return Regex("(?:[?&])$name=([^&]+)").find(url)?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun createValidOggPayload(sizeBytes: Int = 96 * 1024): ByteArray {
        val data = ByteArray(sizeBytes) { ((it * 31) and 0xFF).toByte() }
        // OggS capture pattern so isValidAudioBytes passes
        data[0] = 'O'.code.toByte()
        data[1] = 'g'.code.toByte()
        data[2] = 'g'.code.toByte()
        data[3] = 'S'.code.toByte()
        return data
    }

    @Test
    fun `foreground playback, prefetch, and ABR transcode URLs get isolated Plex sessions prefixed by persistent ID`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val persistentId = PlexServerStorage.getOrCreatePersistentMediaSessionId(context)
        val manager = MusicPlayerManager(context)
        try {
            manager.updateActiveServer(
                serverUrl = "https://plex.example.com:32400",
                token = "test-token",
                candidates = emptyList()
            )
            val track = Track(
                id = "101",
                ratingKey = "101",
                title = "Track One",
                artist = "Artist",
                album = "Album",
                durationMs = 210_000L,
                streamUrl = ""
            )

            // Default direct call preserves exact persistentSessionId for compatibility
            val defaultTranscode = manager.buildPlexOggTranscodeUrl(track, 192)!!
            assertEquals(persistentId, extractParam(defaultTranscode, "session"))
            assertEquals(persistentId, extractParam(defaultTranscode, "X-Plex-Session-Identifier"))

            // Scoped live playback, prefetch, and ABR URLs must each carry unique session IDs
            val playUrl1 = manager.withFreshTranscodeSession(defaultTranscode, "play")
            val playUrl2 = manager.withFreshTranscodeSession(defaultTranscode, "play")
            val abrUrl = manager.withFreshTranscodeSession(defaultTranscode, "abr")
            val recUrl = manager.withFreshTranscodeSession(defaultTranscode, "rec")

            val playSession1 = extractParam(playUrl1, "session")
            val playSession2 = extractParam(playUrl2, "session")
            val abrSession = extractParam(abrUrl, "session")
            val recSession = extractParam(recUrl, "session")

            assertTrue(playSession1.startsWith("${persistentId}_play_"))
            assertTrue(playSession2.startsWith("${persistentId}_play_"))
            assertTrue(abrSession.startsWith("${persistentId}_abr_"))
            assertTrue(recSession.startsWith("${persistentId}_rec_"))

            assertEquals(playSession1, extractParam(playUrl1, "X-Plex-Session-Identifier"))
            assertNotEquals(playSession1, playSession2)
            assertNotEquals(playSession1, abrSession)
            assertNotEquals(playSession1, recSession)

            // Direct /library/parts/ URLs must remain untouched by withFreshTranscodeSession
            val directPartUrl = "https://plex.example.com:32400/library/parts/555/123/file.flac?X-Plex-Token=test-token"
            assertEquals(directPartUrl, manager.withFreshTranscodeSession(directPartUrl, "play"))
        } finally {
            manager.release()
        }
    }

    @Test
    fun `ensureIsolatedPrefetchTranscodeUrl isolates prefetch transcode sessions and leaves direct parts untouched`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val persistentId = PlexServerStorage.getOrCreatePersistentMediaSessionId(context)
        val cacheManager = PlexAudioCacheManager(context)
        try {
            val baseTranscode =
                "https://plex.example.com:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F42&session=$persistentId&X-Plex-Session-Identifier=$persistentId&X-Plex-Token=abc"

            val pf1 = cacheManager.ensureIsolatedPrefetchTranscodeUrl(baseTranscode, "42")
            val pf2 = cacheManager.ensureIsolatedPrefetchTranscodeUrl(baseTranscode, "43")

            val s1 = extractParam(pf1, "session")
            val s2 = extractParam(pf2, "session")

            assertTrue("Prefetch session should preserve persistent prefix", s1.startsWith("${persistentId}_pf_42_"))
            assertTrue("Prefetch session should preserve persistent prefix", s2.startsWith("${persistentId}_pf_43_"))
            assertEquals(s1, extractParam(pf1, "X-Plex-Session-Identifier"))
            assertNotEquals(persistentId, s1)
            assertNotEquals(s1, s2)

            val directUrl = "https://plex.example.com:32400/library/parts/99/1/song.flac?X-Plex-Token=abc"
            assertEquals(directUrl, cacheManager.ensureIsolatedPrefetchTranscodeUrl(directUrl, "99"))
        } finally {
            cacheManager.release()
        }
    }

    @Test
    fun `fixTranscodeUrl preserves already-scoped persistent session IDs instead of collapsing them`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val persistentId = PlexServerStorage.getOrCreatePersistentMediaSessionId(context)
        val manager = MusicPlayerManager(context)
        try {
            val scopedSession = "${persistentId}_play_7"
            val scopedUrl =
                "https://plex.example.com:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F77&session=$scopedSession&X-Plex-Session-Identifier=$scopedSession&X-Plex-Token=abc"

            val fixed = manager.fixTranscodeUrl(scopedUrl)
            assertEquals(scopedSession, extractParam(fixed, "session"))
            assertEquals(scopedSession, extractParam(fixed, "X-Plex-Session-Identifier"))

            // Foreign / legacy random session IDs should be normalized to a scoped persistent play session
            val legacyUrl =
                "https://plex.example.com:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F77&session=legacy-random-999&X-Plex-Token=abc"
            val normalized = manager.fixTranscodeUrl(legacyUrl)
            val normalizedSession = extractParam(normalized, "session")
            assertTrue(normalizedSession.startsWith("${persistentId}_play_"))
            assertEquals(normalizedSession, extractParam(normalized, "X-Plex-Session-Identifier"))
            assertFalse(normalized.contains("legacy-random-999"))
        } finally {
            manager.release()
        }
    }

    @Test
    fun `upstream and loopback OkHttp clients have isolated high-capacity dispatchers above default 5-per-host cap`() {
        val upstream = MusicPlayerManager.getSharedHttpClient()
        val loopback = MusicPlayerManager.getLoopbackHttpClient()

        assertNotSame("Loopback and upstream OkHttpClients must be isolated", upstream, loopback)
        assertNotSame("Loopback and upstream Dispatchers must be isolated", upstream.dispatcher, loopback.dispatcher)
        assertTrue(
            "Upstream maxRequestsPerHost (${upstream.dispatcher.maxRequestsPerHost}) must exceed OkHttp default 5",
            upstream.dispatcher.maxRequestsPerHost >= 32
        )
        assertTrue(
            "Loopback maxRequestsPerHost (${loopback.dispatcher.maxRequestsPerHost}) must exceed OkHttp default 5",
            loopback.dispatcher.maxRequestsPerHost >= 32
        )
    }

    @Test
    fun `proxy stream URL stays compact with many candidates and candidate transcodes get isolated sessions`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val persistentId = PlexServerStorage.getOrCreatePersistentMediaSessionId(context)
        val manager = MusicPlayerManager(context)
        try {
            manager.updateActiveServer(
                serverUrl = "https://plex.example.com:32400",
                token = "long-test-token-1234567890",
                candidates = listOf(
                    "https://192-168-1-10.abcd.plex.direct:32400",
                    "https://203-0-113-5.abcd.plex.direct:32400"
                )
            )
            val track = Track(
                id = "202",
                ratingKey = "202",
                title = "Compact Proxy Track",
                artist = "Artist",
                album = "Album",
                durationMs = 240_000L,
                streamUrl = "https://plex.example.com:32400/library/parts/202/1/song.flac?X-Plex-Token=long-test-token-1234567890"
            )
            val primary = manager.buildPlexOggTranscodeUrl(track, 192, sessionScope = "play")!!
            val candidates = manager.buildAdaptiveCandidateUrls(track, primary)
            assertTrue("Expected multiple adaptive candidates", candidates.size >= 5)

            // Every transcode candidate built by buildAdaptiveCandidateUrls must have an isolated cand session
            val transcodeSessions = candidates
                .filter { it.contains("/music/:/transcode/") }
                .map { extractParam(it, "session") }
            assertTrue(transcodeSessions.isNotEmpty())
            assertTrue(
                "All transcode candidates should be scoped instead of colliding on bare persistentMediaSessionId",
                transcodeSessions.all { it.startsWith("${persistentId}_cand_") }
            )

            val proxyUrl = manager.audioCacheManager.getProxyStreamUrl(
                ratingKey = track.ratingKey,
                directUrl = primary,
                candidateUrls = candidates,
                expectedDurationMs = track.durationMs
            )
            assertTrue(
                "Proxy URL should use compact registry ID (?rid=...) instead of multi-KB query string: $proxyUrl",
                proxyUrl.contains("rid=") && proxyUrl.length < 140
            )
        } finally {
            manager.release()
        }
    }

    @Test
    fun `buildPlexTranscodeStopUrl constructs valid Plex stop endpoint for transcode URLs only`() {
        val transcodeUrl =
            "https://plex.example.com:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F10&session=sess_play_6&X-Plex-Token=tok123&X-Plex-Client-Identifier=cid99"
        val stopPair = PlexAudioCacheManager.buildPlexTranscodeStopUrl(transcodeUrl)
        assertNotNull(stopPair)
        val (sessionId, stopUrl) = stopPair!!
        assertEquals("sess_play_6", sessionId)
        assertTrue(stopUrl.startsWith("https://plex.example.com:32400/music/:/transcode/universal/stop?"))
        assertEquals("sess_play_6", extractParam(stopUrl, "session"))
        assertEquals("tok123", extractParam(stopUrl, "X-Plex-Token"))
        assertEquals("cid99", extractParam(stopUrl, "X-Plex-Client-Identifier"))

        val directUrl = "https://plex.example.com:32400/library/parts/10/1/song.flac?X-Plex-Token=tok123"
        assertEquals(null, PlexAudioCacheManager.buildPlexTranscodeStopUrl(directUrl))
    }

    @Test
    fun `small file 206 prefetch commits as complete track and pre-existing complete prefix never forwards HTTP 416`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val payload = createValidOggPayload(sizeBytes = 128 * 1024)
        val running = AtomicBoolean(true)
        val executor = Executors.newCachedThreadPool()
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort

        executor.execute {
            while (running.get()) {
                val socket = try { serverSocket.accept() } catch (_: Exception) { break }
                executor.execute {
                    socket.use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        var rangeHeader: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                rangeHeader = line.substringAfter(":").trim()
                            }
                        }
                        val out = sock.getOutputStream()
                        val startByte = Regex("bytes=(\\d+)-").find(rangeHeader.orEmpty())
                            ?.groupValues?.getOrNull(1)?.toLongOrNull()
                        if (startByte != null && startByte >= payload.size) {
                            val resp = "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                                "Content-Range: bytes */${payload.size}\r\n" +
                                "Content-Length: 0\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(resp.toByteArray())
                            out.flush()
                        } else if (startByte != null) {
                            val start = startByte.toInt()
                            val requestedEnd = Regex("bytes=\\d+-(\\d+)").find(rangeHeader.orEmpty())
                                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                            val end = (requestedEnd ?: (payload.size - 1)).coerceAtMost(payload.size - 1)
                            val len = end - start + 1
                            val headers = "HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Type: audio/ogg\r\n" +
                                "Content-Range: bytes $start-$end/${payload.size}\r\n" +
                                "Content-Length: $len\r\n" +
                                "Accept-Ranges: bytes\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(headers.toByteArray())
                            out.write(payload, start, len)
                            out.flush()
                        } else {
                            val headers = "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: audio/ogg\r\n" +
                                "Content-Length: ${payload.size}\r\n" +
                                "Accept-Ranges: bytes\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(headers.toByteArray())
                            out.write(payload)
                            out.flush()
                        }
                    }
                }
            }
        }

        val cacheManager = PlexAudioCacheManager(context, MusicPlayerManager.getSharedHttpClient())
        val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        try {
            // Case A: Small-file partial prefetch receives 206 covering 100% of file -> commits as complete track
            val keyA = "small_206_track"
            cacheManager.evictSmartCacheFile(keyA)
            val urlA = "http://127.0.0.1:$port/library/parts/901/1/small.ogg?X-Plex-Token=tok"
            cacheManager.prefetchTrack(
                ratingKey = keyA,
                directUrl = urlA,
                maxPrefetchBytes = 4L * 1024L * 1024L,
                targetTier = AudioQualityTier.ORIGINAL,
                expectedDurationMs = 15_000L
            )
            val deadline = System.currentTimeMillis() + 8_000L
            while (!cacheManager.isCached(keyA, 15_000L) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50L)
            }
            assertTrue("Small file 206 prefetch should be promoted to complete cache", cacheManager.isCached(keyA, 15_000L))
            assertFalse("Partial prefix file should be cleaned up once complete", cacheManager.getPartialPrefixFile(keyA).exists())

            // Case B: Legacy complete prefix_*.part file hitting upstream HTTP 416 on continuation probe
            val keyB = "legacy_complete_prefix"
            cacheManager.evictSmartCacheFile(keyB)
            val urlB = "http://127.0.0.1:$port/library/parts/902/1/small.ogg?X-Plex-Token=tok"
            cacheManager.getPartialPrefixFile(keyB).writeBytes(payload)
            cacheManager.writePrefixSourceFingerprint(keyB, urlB)

            val proxyUrlB = cacheManager.getProxyStreamUrl(
                ratingKey = keyB,
                directUrl = urlB,
                expectedDurationMs = 15_000L
            )
            client.newCall(Request.Builder().url(proxyUrlB).build()).execute().use { resp ->
                assertEquals("Proxy must NEVER forward HTTP 416 for a byte-0 request", 200, resp.code)
                val bodyBytes = resp.body?.bytes() ?: ByteArray(0)
                assertEquals(payload.size, bodyBytes.size)
            }
            assertTrue("Complete prefix should be promoted to smart cache after 416 probe", cacheManager.isCached(keyB, 15_000L))
        } finally {
            running.set(false)
            try { serverSocket.close() } catch (_: Exception) {}
            executor.shutdownNow()
            cacheManager.release()
        }
    }

    @Test
    fun `twelve sequential DJ tracks succeed through proxy under strict 5-session Plex server limit without stalling on track 6`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val payload = createValidOggPayload(sizeBytes = 64 * 1024)
        val running = AtomicBoolean(true)
        val executor = Executors.newCachedThreadPool()
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort

        val activePlexSessions = ConcurrentHashMap.newKeySet<String>()
        val stoppedPlexSessions = ConcurrentHashMap.newKeySet<String>()
        val maxObservedConcurrentSessions = AtomicInteger(0)
        val rejected503Count = AtomicInteger(0)
        val stopSignalLatch = CountDownLatch(12)

        executor.execute {
            while (running.get()) {
                val socket = try { serverSocket.accept() } catch (_: Exception) { break }
                executor.execute {
                    socket.use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val path = reqLine.split(" ").getOrNull(1).orEmpty()
                        val sessionId = extractParam(path, "session")
                        val out = sock.getOutputStream()

                        if (path.startsWith("/music/:/transcode/universal/stop")) {
                            if (sessionId.isNotBlank()) {
                                activePlexSessions.remove(sessionId)
                                if (stoppedPlexSessions.add(sessionId)) {
                                    stopSignalLatch.countDown()
                                }
                            }
                            val resp = "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            out.write(resp.toByteArray())
                            out.flush()
                            return@use
                        }

                        if (path.startsWith("/music/:/transcode/universal/start")) {
                            if (sessionId.isNotBlank()) {
                                activePlexSessions.add(sessionId)
                            }
                            val currentActive = activePlexSessions.size
                            maxObservedConcurrentSessions.accumulateAndGet(currentActive, ::maxOf)
                            // Enforce strict 5-concurrent-transcode-session ceiling like real Plex Media Server
                            if (currentActive > 5) {
                                rejected503Count.incrementAndGet()
                                val resp = "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                out.write(resp.toByteArray())
                                out.flush()
                                return@use
                            }
                            val headers = "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: audio/ogg\r\n" +
                                "Content-Length: ${payload.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(headers.toByteArray())
                            out.write(payload)
                            out.flush()
                            return@use
                        }

                        val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        out.write(notFound.toByteArray())
                        out.flush()
                    }
                }
            }
        }

        val cacheManager = PlexAudioCacheManager(context, MusicPlayerManager.getSharedHttpClient())
        val loopbackClient = MusicPlayerManager.getLoopbackHttpClient()
        try {
            // Stream 12 sequential transcoded tracks (crossing tracks #6 and #12!)
            for (trackNum in 1..12) {
                val key = "dj_track_$trackNum"
                cacheManager.evictSmartCacheFile(key)
                val sessionId = "persistent_dj_play_$trackNum"
                val transcodeUrl =
                    "http://127.0.0.1:$port/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F$trackNum&maxAudioBitrate=192&session=$sessionId&X-Plex-Session-Identifier=$sessionId&X-Plex-Token=tok&X-Plex-Client-Identifier=cid"
                val proxyUrl = cacheManager.getProxyStreamUrl(
                    ratingKey = key,
                    directUrl = transcodeUrl,
                    bypassLocalCache = true,
                    noCache = true,
                    expectedDurationMs = 15_000L
                )
                loopbackClient.newCall(Request.Builder().url(proxyUrl).build()).execute().use { resp ->
                    assertEquals(
                        "DJ track #$trackNum must stream with HTTP 200 (never fail on track #6!)",
                        200,
                        resp.code
                    )
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    assertEquals("DJ track #$trackNum should deliver full payload", payload.size, bytes.size)
                }
                // Give the async Plex stop call a brief moment to complete between tracks
                val stopDeadline = System.currentTimeMillis() + 2_000L
                while (activePlexSessions.contains(sessionId) && System.currentTimeMillis() < stopDeadline) {
                    Thread.sleep(20L)
                }
            }

            assertTrue(
                "All 12 Plex transcoder sessions should receive /music/:/transcode/universal/stop",
                stopSignalLatch.await(5, TimeUnit.SECONDS)
            )
            assertEquals("Zero tracks should hit the 5-session ceiling", 0, rejected503Count.get())
            assertTrue(
                "Concurrent active Plex sessions (${maxObservedConcurrentSessions.get()}) must stay within <= 5",
                maxObservedConcurrentSessions.get() <= 5
            )
            assertEquals("No Plex transcode sessions should remain leaked", 0, activePlexSessions.size)
        } finally {
            running.set(false)
            try { serverSocket.close() } catch (_: Exception) {}
            executor.shutdownNow()
            cacheManager.release()
        }
    }
}
