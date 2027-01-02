package com.example

import com.example.data.player.AbrSwitchDecision
import com.example.data.player.AdaptiveAbrLadderController
import com.example.data.player.NetworkStabilitySnapshot
import com.example.data.player.NetworkType
import com.example.model.AudioQualityTier
import com.example.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM unit tests for [AdaptiveAbrLadderController]:
 * - Wi-Fi starts directly at Original quality with zero mid-song glitches.
 * - Buffer-fill velocity detects genuinely slow Wi-Fi/cellular links and steps down in ONE direct
 *   jump to the optimal sustainable tier (~1.35x headroom), only when actually starving/stalling.
 * - Mid-song upward upgrades are NEVER emitted (eliminating Plex transcode offset frame-drift glitches);
 *   improvements apply cleanly at the next track boundary and via background prefetch promotion.
 * - Mobile Data starts at 192 kbps Opus medium-high default (respecting Mobile Data Saver caps)
 *   and jumps directly to the optimal tier on the next track once real throughput is measured.
 * - Weak-signal survival prefetch cushion (3–5 tracks) and automatic Wi-Fi Original promotion.
 */
class AdaptiveQualityEngineTest {

    private fun sampleTrack(idx: Int, lossless: Boolean = true): Track = Track(
        id = "trk_$idx",
        ratingKey = "rk_$idx",
        title = "Track $idx",
        artist = "Artist",
        album = "Album",
        durationMs = 240_000L,
        streamUrl = "https://plex.local/library/parts/$idx/file.${if (lossless) "flac" else "mp3"}",
        format = if (lossless) "FLAC" else "MP3",
        bitrate = if (lossless) "950 kbps" else "320 kbps"
    )

    @Test
    fun wifiStartsDirectlyAtOriginalAndHoldsWithZeroMidSongSwitches() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        val freshWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 25_000,
            stabilityScore = 0.92f,
            hasMeasuredSamples = false
        )

        val initialTier = controller.resolveInitialTierForNewTrack(
            snapshot = freshWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.ORIGINAL, initialTier)

        controller.onTrackChanged("rk_1")
        // Simulate normal playback with healthy top-of-buffer sawtooth (ExoPlayer pauses fetches at 25s)
        val tick1 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 15_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 26_000L,
            snapshot = freshWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        nowMs += 2_000L
        val tick2 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 17_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 24_000L,
            snapshot = freshWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, tick1)
        assertEquals(AbrSwitchDecision.Hold, tick2)
    }

    @Test
    fun congestedWifiEstimatesSpeedFromBufferVelocityAndStepsDownInOneDirectJump() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_congested_wifi")

        // Wi-Fi starts at Original (950 kbps FLAC) but actual link can only deliver ~350 kbps
        val congestedWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 380,
            stabilityScore = 0.72f,
            recentRebufferCount = 0,
            hasMeasuredSamples = true
        )

        // Tick 1: Buffer at 4.6s
        val d1 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 20_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 4_600L,
            snapshot = congestedWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, d1)

        // Tick 2 (+2s): Buffer drained 4.6s -> 3.4s (velocity ~0.40x -> ~380 kbps real throughput)
        nowMs += 2_000L
        val d2 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 22_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 3_400L,
            snapshot = congestedWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        // Sustained drain begins
        assertEquals(AbrSwitchDecision.Hold, d2)

        // Tick 3 (+2.2s): Buffer drained 3.4s -> 2.1s -> triggers emergency step-down in ONE jump!
        nowMs += 2_200L
        val d3 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 24_200L,
            durationMs = 240_000L,
            bufferedAheadMs = 2_100L,
            snapshot = congestedWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertTrue("Expected emergency direct downgrade, got $d3", d3 is AbrSwitchDecision.Downgrade)
        val target = (d3 as AbrSwitchDecision.Downgrade).targetTier
        // At ~380 kbps with 1.35x headroom, 256k needs 345 kbps -> jumps directly from ORIGINAL to 256k/192k (NOT 320k!)
        assertTrue(
            "Expected direct jump to sustainable tier <= ULTRA_256 (not 320k), got $target",
            target.rank <= AudioQualityTier.ULTRA_256.rank && target.rank >= AudioQualityTier.HIGH_192.rank
        )
        assertTrue("Buffer fill velocity should reflect drain (< 0.85x)", controller.currentBufferFillVelocity < 0.85f)
    }

    @Test
    fun wifiRecoveryNeverGlitchesMidSongAndResumesOriginalOnNextTrack() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_1")

        // Commit a previous emergency Wi-Fi step-down to 192k
        val congestedWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 320,
            stabilityScore = 0.60f,
            recentRebufferCount = 1,
            hasMeasuredSamples = true
        )
        controller.onSwitchCommitted(AudioQualityTier.HIGH_192, congestedWifi)

        // Wi-Fi suddenly recovers to 18 Mbps while Track 1 is still playing at 192k
        val recoveredWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 18_000,
            stabilityScore = 0.94f,
            recentRebufferCount = 0,
            hasMeasuredSamples = true
        )

        // Advance well past old dwell/cooldown windows: MUST NEVER emit Upgrade mid-song!
        for (step in 1..6) {
            nowMs += 10_000L
            val decision = controller.evaluateMidSongTransition(
                activeTier = AudioQualityTier.HIGH_192,
                isPlayingFromLocalCache = false,
                isOfflineDownloaded = false,
                positionMs = 20_000L + (step * 10_000L),
                durationMs = 240_000L,
                bufferedAheadMs = 18_000L,
                snapshot = recoveredWifi,
                sourceBitrateKbps = 950,
                isLosslessSource = true,
                alwaysTranscodeOnMobileData = false,
                mobileDataMaxBitrateKbps = 192,
                adaptiveStreamingEnabled = true,
                bitPerfectActive = false
            )
            assertEquals("Must hold mid-song to guarantee zero upgrade glitch", AbrSwitchDecision.Hold, decision)
        }

        // Next track starts cleanly at ORIGINAL immediately!
        controller.onTrackChanged("rk_2")
        val nextTrackTier = controller.resolveInitialTierForNewTrack(
            snapshot = recoveredWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.ORIGINAL, nextTrackTier)
    }

    @Test
    fun freshMobileDataStartsAt192KbpsOpusAndRespectsMobileCap() {
        val controller = AdaptiveAbrLadderController()
        val freshCellular = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 3_500,
            stabilityScore = 0.78f,
            signalLevel = 3,
            hasMeasuredSamples = false
        )

        // Without Mobile Data Saver cap -> starts at medium-high 192 kbps Opus
        val defaultStart = controller.resolveInitialTierForNewTrack(
            snapshot = freshCellular,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 256,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.HIGH_192, defaultStart)

        // With Mobile Data Saver cap at 128 kbps -> respects cap
        val cappedStart = controller.resolveInitialTierForNewTrack(
            snapshot = freshCellular,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 128,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.BALANCED_128, cappedStart)

        // Weak 1-bar cellular in survival mode -> starts safely in survival tier
        val weakCell = freshCellular.copy(
            signalLevel = 1,
            sustainedThroughputKbps = 200,
            stabilityScore = 0.32f,
            isSurvivalModeActive = true
        )
        val weakStart = controller.resolveInitialTierForNewTrack(
            snapshot = weakCell,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.SURVIVAL_64, weakStart)
    }

    @Test
    fun fastMeasured5GJumpsDirectlyToOptimalTierOnNextTrackWithZeroMidSongGlitch() {
        var nowMs = 5_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_cell_1")

        // Real unthrottled samples confirm fast 5G (8 Mbps) while Track 1 is playing at 192k
        val fast5G = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 8_000,
            stabilityScore = 0.88f,
            signalLevel = 4,
            hasMeasuredSamples = true
        )

        // Mid-song MUST Hold (no 192 -> 256 glitch!)
        nowMs += 20_000L
        val midSong = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.HIGH_192,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 30_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 18_000L,
            snapshot = fast5G,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 320,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, midSong)

        // Very next track jumps directly to ORIGINAL (8000 kbps >> 950 * 1.45 = 1377 kbps) without crawling rungs!
        controller.onTrackChanged("rk_cell_2")
        val nextTrackTier = controller.resolveInitialTierForNewTrack(
            snapshot = fast5G,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 320,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.ORIGINAL, nextTrackTier)

        // With Mobile Data Saver cap at 256 kbps, next track jumps directly to 256 kbps Opus
        val cappedNextTier = controller.resolveInitialTierForNewTrack(
            snapshot = fast5G,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 256,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.ULTRA_256, cappedNextTier)
    }

    @Test
    fun healthyBufferNeverTriggersSpuriousMidSongDowngrade() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_healthy_buf")

        // Temporary speed dip, but player still has 14 seconds buffered ahead
        val briefDip = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 450,
            stabilityScore = 0.62f,
            recentRebufferCount = 0,
            hasMeasuredSamples = true
        )

        val d1 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 30_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 15_000L,
            snapshot = briefDip,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        nowMs += 3_000L
        val d2 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 33_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 13_500L,
            snapshot = briefDip,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, d1)
        assertEquals(AbrSwitchDecision.Hold, d2)
    }

    @Test
    fun survivalModePlans3To5TrackCushionAndWifiRecoveryPromotesToFullOriginal() {
        val controller = AdaptiveAbrLadderController()
        val upcoming = (1..5).map { sampleTrack(it, lossless = true) }

        val weakCellular = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 190,
            stabilityScore = 0.28f,
            signalLevel = 1,
            isSignalMostlyWeak = true,
            isSurvivalModeActive = true,
            recommendedLookaheadTracks = 5,
            hasMeasuredSamples = true
        )

        val survivalPlan = controller.buildQueuePrefetchPlan(
            upcomingTracks = upcoming,
            existingCachedTierByKey = emptyMap(),
            hasDirectPrefixByKey = emptyMap(),
            offlineKeys = emptySet(),
            snapshot = weakCellular,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )

        assertEquals("Expected 5-track survival cushion", 5, survivalPlan.size)
        assertTrue(survivalPlan.all { it.isSurvivalPass })
        assertTrue(survivalPlan.all { it.targetTier == AudioQualityTier.SURVIVAL_64 })
        assertTrue(survivalPlan.all { it.maxPrefetchBytes == 0L })

        // Now return to fast Wi-Fi with tracks 1..3 only cached at SURVIVAL_64
        val strongWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 22_000,
            stabilityScore = 0.95f,
            signalLevel = 4,
            isSurvivalModeActive = false,
            recommendedLookaheadTracks = 3,
            hasMeasuredSamples = true
        )

        val cachedMap = mapOf(
            "rk_1" to AudioQualityTier.SURVIVAL_64,
            "rk_2" to AudioQualityTier.SURVIVAL_64,
            "rk_3" to AudioQualityTier.LOW_96
        )

        val promotionPlan = controller.buildQueuePrefetchPlan(
            upcomingTracks = upcoming,
            existingCachedTierByKey = cachedMap,
            hasDirectPrefixByKey = emptyMap(),
            offlineKeys = emptySet(),
            snapshot = strongWifi,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )

        assertEquals("Should promote all 3 survival-cached tracks on Wi-Fi", 3, promotionPlan.size)
        assertTrue(promotionPlan.all { it.isQualityPromotion })
        assertFalse(promotionPlan.any { it.isSurvivalPass })
        assertTrue(promotionPlan.all { it.targetTier == AudioQualityTier.ORIGINAL })
        assertTrue(
            "Promotion on Wi-Fi should download full Original (0L) to atomically replace survival cache",
            promotionPlan.all { it.maxPrefetchBytes == 0L }
        )
    }

    @Test
    fun bitPerfectAndOfflineNeverTriggerMidSongSwitches() {
        val controller = AdaptiveAbrLadderController()
        val poorNet = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 120,
            stabilityScore = 0.2f,
            recentRebufferCount = 3,
            hasMeasuredSamples = true
        )

        assertEquals(
            AbrSwitchDecision.Hold,
            controller.evaluateMidSongTransition(
                activeTier = AudioQualityTier.ORIGINAL,
                isPlayingFromLocalCache = false,
                isOfflineDownloaded = false,
                positionMs = 20_000L,
                durationMs = 200_000L,
                bufferedAheadMs = 1_500L,
                snapshot = poorNet,
                sourceBitrateKbps = 950,
                isLosslessSource = true,
                alwaysTranscodeOnMobileData = false,
                mobileDataMaxBitrateKbps = 192,
                adaptiveStreamingEnabled = true,
                bitPerfectActive = true,
                isCurrentlyBuffering = true
            )
        )
        assertEquals(
            AbrSwitchDecision.Hold,
            controller.evaluateMidSongTransition(
                activeTier = AudioQualityTier.ORIGINAL,
                isPlayingFromLocalCache = true,
                isOfflineDownloaded = true,
                positionMs = 20_000L,
                durationMs = 200_000L,
                bufferedAheadMs = 1_500L,
                snapshot = poorNet,
                sourceBitrateKbps = 950,
                isLosslessSource = true,
                alwaysTranscodeOnMobileData = false,
                mobileDataMaxBitrateKbps = 192,
                adaptiveStreamingEnabled = true,
                bitPerfectActive = false,
                isCurrentlyBuffering = true
            )
        )
    }

    @Test
    fun uncachedWifiStartupBufferingNeverTriggersTranscodeDowngrades() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_uncached_random")

        val freshWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 15_000,
            stabilityScore = 0.90f,
            hasMeasuredSamples = false
        )

        // Simulate tapping an uncached random track on Wi-Fi with Bit-Perfect OFF:
        // ExoPlayer is in STATE_BUFFERING with 0ms buffered at pos=0..4s while opening the FLAC stream.
        for (posMs in listOf(0L, 1_500L, 4_000L, 7_500L)) {
            nowMs += 2_000L
            val decision = controller.evaluateMidSongTransition(
                activeTier = AudioQualityTier.ORIGINAL,
                isPlayingFromLocalCache = false,
                isOfflineDownloaded = false,
                positionMs = posMs,
                durationMs = 240_000L,
                bufferedAheadMs = 0L,
                snapshot = freshWifi,
                sourceBitrateKbps = 950,
                isLosslessSource = true,
                alwaysTranscodeOnMobileData = false,
                mobileDataMaxBitrateKbps = 128,
                adaptiveStreamingEnabled = true,
                bitPerfectActive = false,
                isCurrentlyBuffering = true
            )
            assertEquals(
                "Initial buffering of uncached Wi-Fi song at pos=${posMs}ms must NEVER downgrade",
                AbrSwitchDecision.Hold,
                decision
            )
        }
    }

    @Test
    fun serverSideTranscodingPolicyLocksExactRateWithoutMidSongCycling() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_server_policy")

        val cellular = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 400,
            stabilityScore = 0.40f,
            signalLevel = 1,
            isSurvivalModeActive = true,
            hasMeasuredSamples = true
        )

        // Adaptive OFF + Server-Side Mobile Transcode ON @ 192 kbps -> locks cleanly to HIGH_192, never cycles rates!
        val mobileTier = controller.resolveInitialTierForNewTrack(
            snapshot = cellular,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = false,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.HIGH_192, mobileTier)

        val midSongDecision = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.HIGH_192,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 30_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 1_000L,
            snapshot = cellular,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = false,
            bitPerfectActive = false,
            isCurrentlyBuffering = true
        )
        assertEquals(
            "When adaptive rate switching is OFF, server-side transcoding must never cycle rates mid-song",
            AbrSwitchDecision.Hold,
            midSongDecision
        )
    }

    @Test
    fun wifiNeverCascadesMultipleMidSongTranscodeDowngradesOnSameTrack() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_single_step_wifi")

        val slowWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 350,
            stabilityScore = 0.65f,
            recentRebufferCount = 1,
            hasMeasuredSamples = true
        )

        // Commit one downgrade on this track
        controller.onSwitchCommitted(AudioQualityTier.HIGH_192, slowWifi)

        // Even well after cooldown with buffering active, unmetered Wi-Fi must NOT keep stepping down again
        nowMs += 30_000L
        val secondAttempt = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.HIGH_192,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 55_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 1_500L,
            snapshot = slowWifi,
            sourceBitrateKbps = 950,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 128,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isCurrentlyBuffering = true
        )
        assertEquals(
            "Wi-Fi must never cycle through multiple transcode rates on the same track",
            AbrSwitchDecision.Hold,
            secondAttempt
        )
    }
}
