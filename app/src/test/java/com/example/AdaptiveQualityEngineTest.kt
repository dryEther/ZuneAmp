package com.example

import com.example.data.player.AbrSwitchDecision
import com.example.data.player.AdaptiveAbrLadderController
import com.example.data.player.NetworkStabilitySnapshot
import com.example.data.player.NetworkType
import com.example.model.AudioQualityTier
import com.example.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveQualityEngineTest {

    private fun sampleTrack(idx: Int, format: String = "FLAC", bitrate: String = "960 kbps FLAC"): Track =
        Track(
            id = "track_$idx",
            ratingKey = "rk_$idx",
            title = "Track $idx",
            artist = "Artist $idx",
            album = "Album",
            durationMs = 240_000L,
            streamUrl = "https://plex.example.com/library/parts/$idx/file.flac",
            format = format,
            bitrate = bitrate
        )

    @Test
    fun wifiStartsOptimisticallyAtOriginalAndStepsDownWhenCongested() {
        var nowMs = 1_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_1")

        // 1. Fresh Wi-Fi starts directly at ORIGINAL
        val goodWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 15_000,
            stabilityScore = 0.92f,
            hasMeasuredSamples = false
        )
        val initialTier = controller.resolveInitialTierForNewTrack(
            snapshot = goodWifi,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.ORIGINAL, initialTier)

        // 2. Congested Wi-Fi cannot sustain 960 kbps FLAC and buffer falls under 8s -> protective step-down
        val congestedWifi = goodWifi.copy(
            sustainedThroughputKbps = 580,
            stabilityScore = 0.42f,
            hasMeasuredSamples = true
        )
        val d1 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 25_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 6_500L,
            snapshot = congestedWifi,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, d1)

        // After sustain window (3s), controller steps down smoothly without stalling
        nowMs += 3_200L
        val d2 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ORIGINAL,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 28_200L,
            durationMs = 240_000L,
            bufferedAheadMs = 5_800L,
            snapshot = congestedWifi,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertTrue("Expected protective downgrade on congested Wi-Fi, got $d2", d2 is AbrSwitchDecision.Downgrade)
        val downgradedTier = (d2 as AbrSwitchDecision.Downgrade).targetTier
        assertTrue("Expected downgraded tier below ORIGINAL, got $downgradedTier", downgradedTier.isLowerThan(AudioQualityTier.ORIGINAL))
        controller.onSwitchCommitted(downgradedTier, congestedWifi)

        // 3. Once Wi-Fi recovers past cooldown + dwell, it climbs back up cleanly
        nowMs += AdaptiveAbrLadderController.SWITCH_COOLDOWN_MS + 1_000L
        val recoveredWifi = goodWifi.copy(
            sustainedThroughputKbps = 8_500,
            stabilityScore = 0.90f,
            hasMeasuredSamples = true
        )
        // First evaluation starts dwell timer -> Hold
        val u1 = controller.evaluateMidSongTransition(
            activeTier = downgradedTier,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 45_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 22_000L,
            snapshot = recoveredWifi,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, u1)

        // After Wi-Fi dwell -> Upgrade approved
        nowMs += AdaptiveAbrLadderController.WIFI_UPGRADE_DWELL_MS + 500L
        val u2 = controller.evaluateMidSongTransition(
            activeTier = downgradedTier,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 53_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 25_000L,
            snapshot = recoveredWifi,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertTrue("Expected smooth upgrade after Wi-Fi dwell, got $u2", u2 is AbrSwitchDecision.Upgrade)
        assertTrue((u2 as AbrSwitchDecision.Upgrade).targetTier.isHigherThan(downgradedTier))
    }

    @Test
    fun cellularClimbsGraduallyOneRungAtATimeWithDwellAndRespectsMobileCap() {
        var nowMs = 10_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_2")

        val strongCellular = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 2_400,
            stabilityScore = 0.80f,
            signalLevel = 4,
            hasMeasuredSamples = true
        )

        // Starting from BALANCED_128 on cellular with mobile cap = 256 -> first step must be HIGH_192 (NOT jumping straight to 256!)
        val holdBeforeDwell = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.BALANCED_128,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 12_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 20_000L,
            snapshot = strongCellular,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 256,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, holdBeforeDwell)

        nowMs += AdaptiveAbrLadderController.CELLULAR_UPGRADE_DWELL_MS + 500L
        val step1 = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.BALANCED_128,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 22_500L,
            durationMs = 240_000L,
            bufferedAheadMs = 24_000L,
            snapshot = strongCellular,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 256,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertTrue(step1 is AbrSwitchDecision.Upgrade)
        assertEquals(AudioQualityTier.HIGH_192, (step1 as AbrSwitchDecision.Upgrade).targetTier)
        controller.onSwitchCommitted(AudioQualityTier.HIGH_192, strongCellular)

        // Immediately after commit (within 15s cooldown) -> Hold
        nowMs += 4_000L
        val duringCooldown = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.HIGH_192,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 26_500L,
            durationMs = 240_000L,
            bufferedAheadMs = 26_000L,
            snapshot = strongCellular,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 256,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, duringCooldown)

        // At mobile cap ULTRA_256 -> never upgrades past cap
        nowMs += AdaptiveAbrLadderController.SWITCH_COOLDOWN_MS + AdaptiveAbrLadderController.CELLULAR_UPGRADE_DWELL_MS + 2_000L
        val atCap = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.ULTRA_256,
            isPlayingFromLocalCache = false,
            isOfflineDownloaded = false,
            positionMs = 60_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 30_000L,
            snapshot = strongCellular,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 256,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, atCap)
    }

    @Test
    fun survivalLocalCacheUpgradesSeamlesslyWhenGoodNetworkReturns() {
        var nowMs = 5_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_surv")

        val recoveredWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 9_000,
            stabilityScore = 0.90f,
            hasMeasuredSamples = true
        )

        // Playing locally from a 64k survival cache -> starts escape dwell timer
        val first = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.SURVIVAL_64,
            isPlayingFromLocalCache = true,
            isOfflineDownloaded = false,
            positionMs = 10_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 0L,
            snapshot = recoveredWifi,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(AbrSwitchDecision.Hold, first)

        nowMs += AdaptiveAbrLadderController.SURVIVAL_ESCAPE_DWELL_MS + 500L
        val upgraded = controller.evaluateMidSongTransition(
            activeTier = AudioQualityTier.SURVIVAL_64,
            isPlayingFromLocalCache = true,
            isOfflineDownloaded = false,
            positionMs = 15_000L,
            durationMs = 240_000L,
            bufferedAheadMs = 0L,
            snapshot = recoveredWifi,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertTrue("Expected survival cache to seamlessly upgrade on strong Wi-Fi", upgraded is AbrSwitchDecision.Upgrade)
        assertEquals(AudioQualityTier.HIGH_192, (upgraded as AbrSwitchDecision.Upgrade).targetTier)
    }

    @Test
    fun weakSignalPrefetchPlannerSchedulesThreeToFiveSurvivalTracksAndPromotesOnRecovery() {
        val controller = AdaptiveAbrLadderController()
        val upcoming = (1..5).map { sampleTrack(it) }

        // 1. Weak unstable cellular -> schedules 5 compact 64k survival tracks
        val weakSnap = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 210,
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
            snapshot = weakSnap,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(5, survivalPlan.size)
        assertTrue(survivalPlan.all { it.isSurvivalPass && it.targetTier == AudioQualityTier.SURVIVAL_64 && it.maxPrefetchBytes == 0L })

        // 2. Later, strong Wi-Fi arrives while tracks 1..3 only have SURVIVAL_64 -> promotes them to ORIGINAL!
        val wifiSnap = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 14_000,
            stabilityScore = 0.92f,
            signalLevel = 4,
            isSurvivalModeActive = false,
            recommendedLookaheadTracks = 3,
            hasMeasuredSamples = true
        )
        val existingSurvival = mapOf(
            "rk_1" to AudioQualityTier.SURVIVAL_64,
            "rk_2" to AudioQualityTier.SURVIVAL_64,
            "rk_3" to AudioQualityTier.SURVIVAL_64
        )
        val promotionPlan = controller.buildQueuePrefetchPlan(
            upcomingTracks = upcoming,
            existingCachedTierByKey = existingSurvival,
            hasDirectPrefixByKey = emptyMap(),
            offlineKeys = emptySet(),
            snapshot = wifiSnap,
            alwaysTranscodeOnMobileData = true,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false
        )
        assertEquals(3, promotionPlan.size)
        assertTrue(promotionPlan.all { it.isQualityPromotion && it.targetTier == AudioQualityTier.ORIGINAL })
    }

    @Test
    fun fast5gCellularStartsAtOriginalAndClimbsToFlacWithoutGettingStuckAt128k() {
        var nowMs = 1_000L
        val controller = AdaptiveAbrLadderController(clockMs = { nowMs })
        controller.onTrackChanged("rk_5g")

        // 1. Fresh 5G+ right after Wi-Fi disconnect (hasMeasuredSamples = false, strong OS link speed + 4 bars)
        val fresh5g = NetworkStabilitySnapshot(
            transportType = NetworkType.CELLULAR,
            isConnected = true,
            isMetered = true,
            sustainedThroughputKbps = 12_000,
            stabilityScore = 0.84f,
            signalLevel = 4,
            hasMeasuredSamples = false
        )
        val initial5gTier = controller.resolveInitialTierForNewTrack(
            snapshot = fresh5g,
            sourceBitrateKbps = 960,
            isLosslessSource = true,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 128,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            isAvailableOffline = false
        )
        assertEquals(AudioQualityTier.ORIGINAL, initial5gTier)

        // 2. If a track was playing at 128k on cellular and 5G+ proves fast & stable (uncapped), it climbs all the way to ORIGINAL
        val measured5g = fresh5g.copy(hasMeasuredSamples = true, sustainedThroughputKbps = 9_500, stabilityScore = 0.88f)
        var currentTier = AudioQualityTier.BALANCED_128
        var posMs = 15_000L
        val climbedTiers = mutableListOf<AudioQualityTier>()
        repeat(4) {
            // Trigger dwell start
            controller.evaluateMidSongTransition(
                activeTier = currentTier,
                isPlayingFromLocalCache = false,
                isOfflineDownloaded = false,
                positionMs = posMs,
                durationMs = 240_000L,
                bufferedAheadMs = 24_000L,
                snapshot = measured5g,
                sourceBitrateKbps = 960,
                isLosslessSource = true,
                alwaysTranscodeOnMobileData = false,
                mobileDataMaxBitrateKbps = 128,
                adaptiveStreamingEnabled = true,
                bitPerfectActive = false
            )
            nowMs += AdaptiveAbrLadderController.CELLULAR_UPGRADE_DWELL_MS + 500L
            posMs += AdaptiveAbrLadderController.CELLULAR_UPGRADE_DWELL_MS + 500L
            val decision = controller.evaluateMidSongTransition(
                activeTier = currentTier,
                isPlayingFromLocalCache = false,
                isOfflineDownloaded = false,
                positionMs = posMs,
                durationMs = 240_000L,
                bufferedAheadMs = 24_000L,
                snapshot = measured5g,
                sourceBitrateKbps = 960,
                isLosslessSource = true,
                alwaysTranscodeOnMobileData = false,
                mobileDataMaxBitrateKbps = 128,
                adaptiveStreamingEnabled = true,
                bitPerfectActive = false
            )
            if (decision is AbrSwitchDecision.Upgrade) {
                currentTier = decision.targetTier
                climbedTiers.add(currentTier)
                controller.onSwitchCommitted(currentTier, measured5g)
                nowMs += AdaptiveAbrLadderController.SWITCH_COOLDOWN_MS + 1_000L
                posMs += AdaptiveAbrLadderController.SWITCH_COOLDOWN_MS + 1_000L
            }
        }
        assertEquals(AudioQualityTier.ORIGINAL, currentTier)
        assertTrue("Expected gradual climb through 192 -> 256 -> ORIGINAL, got $climbedTiers", climbedTiers.contains(AudioQualityTier.HIGH_192))
    }
}
