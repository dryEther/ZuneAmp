package com.example

import android.bluetooth.BluetoothProfile
import com.example.data.player.DiagnosticCategory
import com.example.data.player.PlaybackDiagnosticsLog
import com.example.data.player.PlexAudioCacheManager
import com.example.data.player.ZuneMediaSessionService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class CarBluetoothAndMobileNetworkTest {

    @Before
    fun resetDiagnostics() {
        PlaybackDiagnosticsLog.clearAll()
    }

    @Test
    fun isPrivateOrLanUrl_detectsDottedAndDashedPlexDirectLanAddresses() {
        // Standard RFC1918 & local hostnames
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("http://192.168.1.50:32400"))
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://10.0.0.12:32400"))
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("http://172.16.4.10:32400"))
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("http://100.88.1.5:32400"))
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("http://nas.local:32400"))

        // Plex dashed .plex.direct LAN hostnames (previously missed on cellular!)
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://192-168-1-50.abc123def456.plex.direct:32400"))
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://10-0-0-8.abc123def456.plex.direct:32400"))
        assertTrue(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://172-20-10-4.abc123def456.plex.direct:32400"))

        // Public WAN and Plex Relay endpoints must NOT be treated as LAN
        assertFalse(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://73-162-44-19.abc123def456.plex.direct:32400"))
        assertFalse(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://73.162.44.19:32400"))
        assertFalse(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://139-162-214-88.abc123def456.plex.direct:8443"))
        assertFalse(PlaybackDiagnosticsLog.isPrivateOrLanUrl("https://plex.mydomain.com:32400"))

        assertEquals("Local LAN", PlaybackDiagnosticsLog.classifyServerRouteType("https://192-168-1-50.abc123def456.plex.direct:32400"))
        assertEquals("Remote WAN", PlaybackDiagnosticsLog.classifyServerRouteType("https://73-162-44-19.abc123def456.plex.direct:32400"))
        assertEquals("Plex Relay", PlaybackDiagnosticsLog.classifyServerRouteType("https://139-162-214-88.abc123def456.plex.direct:8443"))
    }

    @Test
    fun diagnosticsLog_redactsPlexTokensEverywhere() {
        val leaked = "Failed GET https://73-162-44-19.abc.plex.direct:32400/library/parts/1/file.flac?X-Plex-Token=SECRET_TOKEN_123&token=ALT_SECRET"
        PlaybackDiagnosticsLog.updateEnvironment(
            networkLabel = "Cellular",
            activeServerUrl = "https://73-162-44-19.abc.plex.direct:32400?X-Plex-Token=SECRET_TOKEN_123",
            audioOutputLabel = "Car Bluetooth A2DP"
        )
        PlaybackDiagnosticsLog.record(DiagnosticCategory.ROUTE, leaked, isError = true)

        val report = PlaybackDiagnosticsLog.formatShareableReport()
        assertFalse("Report must never contain raw X-Plex-Token", report.contains("SECRET_TOKEN_123"))
        assertFalse("Report must never contain raw token parameter", report.contains("ALT_SECRET"))
        assertTrue(report.contains("X-Plex-Token=***"))
        assertTrue(report.contains("Network: Cellular"))
        assertTrue(report.contains("Remote WAN"))
    }

    @Test
    fun proxyCandidateSelection_preservesRemoteWanAndRelayHostsEvenWithManyLanBitrateVariants() {
        val deadLanPrimary = "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.ogg?maxAudioBitrate=320"
        val rawCandidates = listOf(
            // 9 bitrate/codec variants all on the same dead LAN host (previously filled the 8-item cap!)
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.ogg?maxAudioBitrate=256",
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.ogg?maxAudioBitrate=192",
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.ogg?maxAudioBitrate=128",
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.ogg?maxAudioBitrate=96",
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.ogg?maxAudioBitrate=64",
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.ogg?audioCodec=vorbis",
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.mp3?maxAudioBitrate=192",
            "https://192-168-1-50.abc.plex.direct:32400/music/:/transcode/universal/start.mp3?maxAudioBitrate=320",
            "https://192-168-1-50.abc.plex.direct:32400/library/parts/99/file.flac",
            // Remote WAN & Plex Relay failover hosts appended afterward
            "https://73-162-44-19.abc.plex.direct:32400",
            "https://139-162-214-88.abc.plex.direct:8443"
        )

        val prioritized = PlexAudioCacheManager.selectPrioritizedProxyCandidates(
            primaryUrl = deadLanPrimary,
            rawCandidates = rawCandidates,
            allowTranscodeCandidates = true,
            maxTotal = 14
        )

        val wanIndex = prioritized.indexOfFirst { it.startsWith("https://73-162-44-19.abc.plex.direct:32400/music/:/transcode/") }
        val relayIndex = prioritized.indexOfFirst { it.startsWith("https://139-162-214-88.abc.plex.direct:8443/music/:/transcode/") }

        assertTrue("Remote WAN candidate must be preserved and ranked near top (was $wanIndex)", wanIndex in 1..4)
        assertTrue("Plex Relay candidate must be preserved and ranked near top (was $relayIndex)", relayIndex in 1..5)
    }

    @Test
    fun hostLevelNetworkFailureDetector_identifiesDeadHostExceptions() {
        assertTrue(PlexAudioCacheManager.isHostLevelNetworkFailure(ConnectException("ECONNREFUSED")))
        assertTrue(PlexAudioCacheManager.isHostLevelNetworkFailure(SocketTimeoutException("connect timed out")))
        assertTrue(PlexAudioCacheManager.isHostLevelNetworkFailure(UnknownHostException("Unable to resolve host")))
        assertTrue(PlexAudioCacheManager.isHostLevelNetworkFailure(NoRouteToHostException("No route to host")))
        assertTrue(PlexAudioCacheManager.isHostLevelNetworkFailure(SSLHandshakeException("Handshake failed")))
        assertTrue(PlexAudioCacheManager.isHostLevelNetworkFailure(IOException("Wrapped", ConnectException("refused"))))
        assertFalse(PlexAudioCacheManager.isHostLevelNetworkFailure(IllegalStateException("Local parser error")))
    }

    @Test
    fun bluetoothProfileBroadcastPolicy_ignoresCarHfpChurnAndSecondaryDisconnects() {
        val hfpAction = "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"
        val a2dpAction = "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"

        // HFP/SCO phone-call profile disconnects must NEVER pause media playback in cars
        assertFalse(
            ZuneMediaSessionService.shouldPauseOnBluetoothProfileBroadcast(
                action = hfpAction,
                newState = BluetoothProfile.STATE_DISCONNECTED,
                previousState = BluetoothProfile.STATE_CONNECTED,
                hasOtherActiveExternalMediaSink = false
            )
        )

        // Transient A2DP STATE_DISCONNECTING must not prematurely pause
        assertFalse(
            ZuneMediaSessionService.shouldPauseOnBluetoothProfileBroadcast(
                action = a2dpAction,
                newState = BluetoothProfile.STATE_DISCONNECTING,
                previousState = BluetoothProfile.STATE_CONNECTED,
                hasOtherActiveExternalMediaSink = false
            )
        )

        // Secondary Bluetooth device (e.g., earbuds) disconnecting while Car A2DP is still connected must NOT pause
        assertFalse(
            ZuneMediaSessionService.shouldPauseOnBluetoothProfileBroadcast(
                action = a2dpAction,
                newState = BluetoothProfile.STATE_DISCONNECTED,
                previousState = BluetoothProfile.STATE_CONNECTED,
                hasOtherActiveExternalMediaSink = true
            )
        )

        // Genuine A2DP disconnect when no external audio sink remains MUST pause to protect speaker
        assertTrue(
            ZuneMediaSessionService.shouldPauseOnBluetoothProfileBroadcast(
                action = a2dpAction,
                newState = BluetoothProfile.STATE_DISCONNECTED,
                previousState = BluetoothProfile.STATE_CONNECTED,
                hasOtherActiveExternalMediaSink = false
            )
        )
    }
}
