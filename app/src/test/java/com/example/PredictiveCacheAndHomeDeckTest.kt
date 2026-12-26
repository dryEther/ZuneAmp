package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PlaybackSettingsStorage
import com.example.data.player.AdaptiveAbrLadderController
import com.example.data.player.NetworkStabilitySnapshot
import com.example.data.player.NetworkType
import com.example.data.player.PredictiveRadioCacheEngine
import com.example.model.AudioQualityTier
import com.example.model.GenerativeArtArchetype
import com.example.model.GenerativeCoverSpec
import com.example.model.PlaybackSettings
import com.example.model.QuickMix
import com.example.model.SmartPlaylistBundle
import com.example.model.SmartPlaylistKind
import com.example.model.TimeOfDayBucket
import com.example.model.Track
import com.example.model.TrackSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PredictiveCacheAndHomeDeckTest {

    private fun remoteTrack(
        key: String,
        title: String = "Track $key",
        lyrics: String = ""
    ): Track = Track(
        id = key,
        ratingKey = key,
        title = title,
        artist = "Artist $key",
        album = "Album $key",
        durationMs = 210_000L,
        streamUrl = "https://plex.example.test/library/parts/$key/file.flac",
        bitrate = "960 kbps FLAC",
        lyrics = lyrics,
        sourceType = TrackSourceType.PLEX
    )

    private fun localTrack(key: String): Track = Track(
        id = key,
        ratingKey = key,
        title = "Local $key",
        artist = "Local Artist",
        album = "Device Folder",
        durationMs = 190_000L,
        streamUrl = "content://com.android.externalstorage/music/$key.mp3",
        sourceType = TrackSourceType.LOCAL_DEVICE
    )

    @Test
    fun autoWarmPlan_interleavesLeadTracksBreadthFirstAndSkipsLocalAndReady(): Unit {
        val radioA = QuickMix(
            id = "radio_a",
            title = "Library Radio",
            subtitle = "Continuous mix",
            tracks = listOf(remoteTrack("a1"), remoteTrack("a2"), remoteTrack("a3")),
            colorPrimary = 0xFFE5007D,
            colorSecondary = 0xFF7B1FA2
        )
        val radioB = QuickMix(
            id = "radio_b",
            title = "Fresh Crates",
            subtitle = "New arrivals",
            tracks = listOf(localTrack("loc_b1"), remoteTrack("b2"), remoteTrack("a2")),
            colorPrimary = 0xFF00BCD4,
            colorSecondary = 0xFF0D47A1
        )
        val smartBundle = SmartPlaylistBundle(
            id = "smart_evening",
            kind = SmartPlaylistKind.TIME_OF_DAY,
            title = "Late Night Flow",
            subtitle = "Evening mix",
            reasonLine = "Built for now",
            sourceBadge = "AUTO",
            timeBucket = TimeOfDayBucket.MORNING,
            generatedAtMs = 1_000L,
            tracks = listOf(remoteTrack("s1"), remoteTrack("s2")),
            coverSpec = GenerativeCoverSpec(
                seed = 42L,
                archetype = GenerativeArtArchetype.SOLAR_HORIZON,
                primaryHex = 0xFFFF6D00,
                secondaryHex = 0xFFE5007D,
                tertiaryHex = 0xFF7B1FA2,
                accentHex = 0xFFFFD166,
                titleLowercase = "late night flow",
                badgeText = "AUTO"
            )
        )
        val resumeFlow = listOf(remoteTrack("r1"), remoteTrack("r2"))

        val plan = PredictiveRadioCacheEngine.buildAutoWarmPlan(
            radioMixes = listOf(radioA, radioB),
            smartPlaylists = listOf(smartBundle),
            resumeFlowTracks = resumeFlow,
            alreadyReadyKeys = setOf("s1"),
            isOnWifi = true,
            wifiOnly = true,
            maxItems = 12
        )

        assertFalse(plan.wifiBlockedOnCellular)
        val plannedKeys = plan.items.map { it.track.ratingKey }

        // Local track loc_b1 and already-ready track s1 must never be queued
        assertFalse("loc_b1" in plannedKeys)
        assertFalse("s1" in plannedKeys)
        // Duplicate track a2 must appear only once
        assertEquals(plannedKeys.distinct().size, plannedKeys.size)

        // Breadth-first guarantee: depth-0 openers (a1, r1) come strictly before depth-1 tracks (a2, b2, s2, r2)
        val a1Index = plannedKeys.indexOf("a1")
        val r1Index = plannedKeys.indexOf("r1")
        val a2Index = plannedKeys.indexOf("a2")
        val b2Index = plannedKeys.indexOf("b2")
        assertTrue(a1Index in 0 until a2Index)
        assertTrue(r1Index in 0 until a2Index)
        assertTrue(r1Index in 0 until b2Index)
        assertTrue(plan.items[a1Index].isLeadTrack)
        assertTrue(plan.items[r1Index].isLeadTrack)
        assertFalse(plan.items[a2Index].isLeadTrack)
    }

    @Test
    fun autoWarmPlan_blocksOnCellularWhenWifiOnlyUnlessForced(): Unit {
        val radio = QuickMix(
            id = "radio_cellular",
            title = "Deep Cuts",
            subtitle = "Vault",
            tracks = listOf(remoteTrack("c1"), remoteTrack("c2")),
            colorPrimary = 0xFFE5007D,
            colorSecondary = 0xFF000000
        )

        val blocked = PredictiveRadioCacheEngine.buildAutoWarmPlan(
            radioMixes = listOf(radio),
            smartPlaylists = emptyList(),
            resumeFlowTracks = emptyList(),
            alreadyReadyKeys = emptySet(),
            isOnWifi = false,
            wifiOnly = true,
            forceOnCellular = false
        )
        assertTrue(blocked.wifiBlockedOnCellular)
        assertTrue(blocked.items.isEmpty())

        val forced = PredictiveRadioCacheEngine.buildAutoWarmPlan(
            radioMixes = listOf(radio),
            smartPlaylists = emptyList(),
            resumeFlowTracks = emptyList(),
            alreadyReadyKeys = emptySet(),
            isOnWifi = false,
            wifiOnly = true,
            forceOnCellular = true
        )
        assertFalse(forced.wifiBlockedOnCellular)
        assertEquals(listOf("c1", "c2"), forced.items.map { it.track.ratingKey })
    }

    @Test
    fun mixReadiness_tracksLocalLeadReadyLyricsAndActiveWarming(): Unit {
        val mixedTracks = listOf(
            remoteTrack("m1", lyrics = "[00:01.00] Hello"),
            remoteTrack("m2"),
            localTrack("m3"),
            remoteTrack("m4")
        )
        val readiness = PredictiveRadioCacheEngine.computeMixReadiness(
            mixId = "mix_1",
            mixTitle = "Heavy Rotation",
            tracks = mixedTracks,
            readyKeys = setOf("m1"),
            lyricsReadyKeys = setOf("m2"),
            activeWarmingMixId = "mix_1"
        )

        assertTrue(readiness.leadTrackReady)
        assertTrue(readiness.isWarming)
        assertFalse(readiness.allLocal)
        assertEquals(2, readiness.readyCount) // m1 (cached) + m3 (local)
        assertEquals(4, readiness.totalCount)
        assertEquals(2, readiness.lyricsReadyCount) // m1 (embedded lyrics) + m2 (lyricsReadyKeys)

        val allLocalReadiness = PredictiveRadioCacheEngine.computeMixReadiness(
            mixId = "mix_local",
            mixTitle = "Device Mix",
            tracks = listOf(localTrack("l1"), localTrack("l2")),
            readyKeys = emptySet()
        )
        assertTrue(allLocalReadiness.allLocal)
        assertTrue(allLocalReadiness.leadTrackReady)
        assertEquals(2, allLocalReadiness.readyCount)

        val onDemand = PredictiveRadioCacheEngine.buildOnDemandMixPlan(
            mixId = "mix_1",
            mixTitle = "Heavy Rotation",
            tracks = mixedTracks,
            alreadyReadyKeys = setOf("m1"),
            maxTracks = 10
        )
        // m1 is already ready, m3 is local -> only m2 and m4 should be scheduled
        assertEquals(listOf("m2", "m4"), onDemand.map { it.track.ratingKey })
    }

    @Test
    fun queuePrefetchPlan_honorsConfiguredPredictiveLookaheadTracks(): Unit {
        val controller = AdaptiveAbrLadderController(clockMs = { 100_000L })
        val upcoming = (1..12).map { idx -> remoteTrack("q_$idx") }
        val healthyWifi = NetworkStabilitySnapshot(
            transportType = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
            sustainedThroughputKbps = 24_000,
            stabilityScore = 0.96f,
            recommendedLookaheadTracks = 2,
            hasMeasuredSamples = true
        )

        val legacyDefault = controller.buildQueuePrefetchPlan(
            upcomingTracks = upcoming,
            existingCachedTierByKey = emptyMap(),
            hasDirectPrefixByKey = emptyMap(),
            offlineKeys = emptySet(),
            snapshot = healthyWifi,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            desiredLookaheadTracks = 0
        )
        assertEquals(2, legacyDefault.size)

        val lookaheadSix = controller.buildQueuePrefetchPlan(
            upcomingTracks = upcoming,
            existingCachedTierByKey = emptyMap(),
            hasDirectPrefixByKey = emptyMap(),
            offlineKeys = emptySet(),
            snapshot = healthyWifi,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            desiredLookaheadTracks = 6
        )
        assertEquals(6, lookaheadSix.size)
        assertEquals((1..6).toList(), lookaheadSix.map { it.queueOffset })
        assertTrue(lookaheadSix.all { it.targetTier == AudioQualityTier.ORIGINAL })

        val lookaheadTen = controller.buildQueuePrefetchPlan(
            upcomingTracks = upcoming,
            existingCachedTierByKey = emptyMap(),
            hasDirectPrefixByKey = emptyMap(),
            offlineKeys = emptySet(),
            snapshot = healthyWifi,
            alwaysTranscodeOnMobileData = false,
            mobileDataMaxBitrateKbps = 192,
            adaptiveStreamingEnabled = true,
            bitPerfectActive = false,
            desiredLookaheadTracks = 10
        )
        assertEquals(10, lookaheadTen.size)
    }

    @Test
    fun playbackSettingsStorage_persistsPredictiveCachePreferences(): Unit {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storage = PlaybackSettingsStorage(context)

        val custom = PlaybackSettings(
            predictiveRadioCacheEnabled = false,
            predictiveCacheWifiOnly = false,
            predictiveQueueLookaheadTracks = 10,
            predictiveLyricsPrefetchEnabled = false
        )
        storage.saveSettings(custom)

        val restored = storage.getSettings()
        assertFalse(restored.predictiveRadioCacheEnabled)
        assertFalse(restored.predictiveCacheWifiOnly)
        assertEquals(10, restored.predictiveQueueLookaheadTracks)
        assertFalse(restored.predictiveLyricsPrefetchEnabled)
    }
}
