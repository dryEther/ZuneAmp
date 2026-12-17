package com.example

import com.example.data.local.PlayHistoryEntity
import com.example.data.player.SmartPlaylistEngine
import com.example.data.player.SonicAdventureEngine
import com.example.data.remote.FreshReleaseEntry
import com.example.data.remote.OpenMusicIntelligenceClient
import com.example.data.player.ReplayGainMode
import com.example.model.DeviceAudioProfile
import com.example.model.ParametricEqConfig
import com.example.model.PlaybackSettings
import com.example.model.SmartPlaylistKind
import com.example.model.TimeOfDayBucket
import com.example.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SonicIntelligenceAndAutoEqTest {

    // =========================================================================
    // 1. AUTO EQ PER DEVICE (DeviceAudioProfile)
    // =========================================================================

    @Test
    fun stableAudioDeviceKey_distinguishesBluetoothUsbWiredAndSpeaker() {
        val btKey1 = DeviceAudioProfile.buildStableAudioDeviceKey(
            deviceType = 8, // TYPE_BLUETOOTH_A2DP
            productName = "Sony WH-1000XM5",
            address = "AA:BB:CC:DD:EE:FF"
        )
        val btKey2 = DeviceAudioProfile.buildStableAudioDeviceKey(
            deviceType = 8,
            productName = "AirPods Pro",
            address = "11:22:33:44:55:66"
        )
        val usbKey = DeviceAudioProfile.buildStableAudioDeviceKey(
            deviceType = 22, // TYPE_USB_HEADSET
            productName = "FiiO KA13 DAC",
            address = ""
        )
        val speakerKey = DeviceAudioProfile.buildStableAudioDeviceKey(
            deviceType = 2, // TYPE_BUILTIN_SPEAKER
            productName = "Pixel Speaker",
            address = ""
        )

        assertEquals("bluetooth::sony_wh_1000xm5", btKey1)
        assertNotEquals(btKey1, btKey2)
        assertEquals("usb_dac::fiio_ka13_dac", usbKey)
        assertEquals("builtin_speaker::device", speakerKey)
    }

    @Test
    fun deviceAudioProfile_fromAndApplyPreservesAllFourManagedSettings() {
        val customPeq = ParametricEqConfig(
            enabled = true,
            preampDb = -2.5f,
            activePresetId = "warm_bass"
        )
        val originalSettings = PlaybackSettings(
            autoEqPerDeviceEnabled = true,
            parametricEq = customPeq,
            zuneEffectLevel = 0,
            replayGainMode = ReplayGainMode.ALBUM,
            bitPerfectStreamingEnabled = false,
            crossfadeEnabled = true,
            crossfadeDurationSeconds = 8
        )

        val profile = DeviceAudioProfile.fromPlaybackSettings(
            deviceKey = "bluetooth::sony_wh_1000xm5",
            displayName = "Sony WH-1000XM5",
            deviceTypeLabel = "Bluetooth Audio",
            settings = originalSettings
        )

        assertEquals("bluetooth::sony_wh_1000xm5", profile.deviceKey)
        assertEquals("Sony WH-1000XM5", profile.displayName)
        assertEquals(ReplayGainMode.ALBUM, profile.replayGainMode)
        assertTrue(profile.parametricEq.enabled)
        assertEquals("warm_bass", profile.parametricEq.activePresetId)
        assertEquals(0, profile.zuneEffectLevel)
        assertFalse(profile.bitPerfectEnabled)
        assertEquals("PEQ (Warm bass) • RG Album", profile.toSummaryLabel())

        // Apply onto a different current PlaybackSettings (e.g., Zune Effect ON, ReplayGain OFF, Crossfade 4s)
        val currentSettings = PlaybackSettings(
            autoEqPerDeviceEnabled = true,
            parametricEq = ParametricEqConfig(enabled = false),
            zuneEffectLevel = 2,
            replayGainMode = ReplayGainMode.OFF,
            bitPerfectStreamingEnabled = true,
            crossfadeEnabled = false,
            crossfadeDurationSeconds = 4
        )
        val applied = DeviceAudioProfile.applyToPlaybackSettings(currentSettings, profile)
        assertTrue(applied.parametricEq.enabled)
        assertEquals(0, applied.zuneEffectLevel)
        assertEquals(ReplayGainMode.ALBUM, applied.replayGainMode)
        assertFalse(applied.bitPerfectStreamingEnabled)
        // Unrelated settings must stay untouched
        assertFalse(applied.crossfadeEnabled)
        assertEquals(4, applied.crossfadeDurationSeconds)

        // Applying a Zune Effect + profile must enforce mutual exclusion with PEQ & Bit-Perfect
        val zuneProfile = profile.copy(
            parametricEq = customPeq.copy(enabled = true),
            zuneEffectLevel = 2,
            bitPerfectEnabled = false
        )
        val appliedZune = DeviceAudioProfile.applyToPlaybackSettings(currentSettings, zuneProfile)
        assertEquals(2, appliedZune.zuneEffectLevel)
        assertFalse(appliedZune.parametricEq.enabled)
        assertFalse(appliedZune.bitPerfectStreamingEnabled)
    }

    @Test
    fun hasManagedAudioSettingsChanged_ignoresUnrelatedSettings() {
        val base = PlaybackSettings(
            autoEqPerDeviceEnabled = true,
            zuneEffectLevel = 1,
            replayGainMode = ReplayGainMode.TRACK,
            bitPerfectStreamingEnabled = false
        )
        val unrelatedChange = base.copy(crossfadeDurationSeconds = 12, smartShuffleEnabled = false)
        assertFalse(DeviceAudioProfile.hasManagedAudioSettingsChanged(base, unrelatedChange))

        val replayGainChange = base.copy(replayGainMode = ReplayGainMode.ALBUM)
        assertTrue(DeviceAudioProfile.hasManagedAudioSettingsChanged(base, replayGainChange))

        val bitPerfectChange = base.copy(bitPerfectStreamingEnabled = true)
        assertTrue(DeviceAudioProfile.hasManagedAudioSettingsChanged(base, bitPerfectChange))
    }

    // =========================================================================
    // 2. LISTENBRAINZ & MUSICBRAINZ ARTIST MATCHING NORMALIZER
    // =========================================================================

    @Test
    fun openMusicIntelligence_normalizesArtistCreditsAndStripsLeadingThe() {
        assertEquals("midnight", OpenMusicIntelligenceClient.normalizeArtistForMatch("The Midnight feat. Nikki Flores"))
        assertEquals("daft punk", OpenMusicIntelligenceClient.normalizeArtistForMatch("Daft Punk ft. Pharrell Williams"))
        assertEquals("bon iver", OpenMusicIntelligenceClient.normalizeArtistForMatch("  Bon   Iver! "))
        assertEquals("a r rahman", OpenMusicIntelligenceClient.normalizeArtistForMatch("A.R. Rahman featuring Shreya Ghoshal"))
    }

    // =========================================================================
    // 3. AUTO-UPDATING SMART PLAYLISTS ENGINE & GENERATIVE ART SPEC
    // =========================================================================

    @Test
    fun timeOfDayBuckets_andStalenessRules_triggerAutoRefreshAccurately() {
        assertEquals(TimeOfDayBucket.MORNING, TimeOfDayBucket.fromHourOfDay(8))
        assertEquals(TimeOfDayBucket.AFTERNOON, TimeOfDayBucket.fromHourOfDay(14))
        assertEquals(TimeOfDayBucket.GOLDEN_HOUR, TimeOfDayBucket.fromHourOfDay(18))
        assertEquals(TimeOfDayBucket.LATE_NIGHT, TimeOfDayBucket.fromHourOfDay(23))
        assertEquals(TimeOfDayBucket.LATE_NIGHT, TimeOfDayBucket.fromHourOfDay(2))

        val sampleTracks = createSampleLibrary()
        val nowMs = 1_760_000_000_000L
        val morningBundles = SmartPlaylistEngine.buildSmartPlaylists(
            allTracks = sampleTracks,
            currentHour24 = 9,
            nowMs = nowMs
        )
        assertTrue(morningBundles.isNotEmpty())
        assertEquals(TimeOfDayBucket.MORNING, morningBundles.first().timeBucket)

        // Same hour, same count, fresh timestamp -> no refresh needed
        assertFalse(
            SmartPlaylistEngine.needsAutoRefresh(
                existing = morningBundles,
                currentHour24 = 10,
                lastLibraryTrackCount = sampleTracks.size,
                currentLibraryTrackCount = sampleTracks.size,
                nowMs = nowMs + 60_000L
            )
        )
        // Evening hour shift -> must refresh!
        assertTrue(
            SmartPlaylistEngine.needsAutoRefresh(
                existing = morningBundles,
                currentHour24 = 19,
                lastLibraryTrackCount = sampleTracks.size,
                currentLibraryTrackCount = sampleTracks.size,
                nowMs = nowMs + 60_000L
            )
        )
        // Library sync added 1 track -> must refresh!
        assertTrue(
            SmartPlaylistEngine.needsAutoRefresh(
                existing = morningBundles,
                currentHour24 = 10,
                lastLibraryTrackCount = sampleTracks.size,
                currentLibraryTrackCount = sampleTracks.size + 1,
                nowMs = nowMs + 60_000L
            )
        )
    }

    @Test
    fun smartPlaylistEngine_matchesFreshReleasesAndPlexSonicNeighbors() {
        val library = createSampleLibrary()
        val sonicGem = library.first { it.id == "t8" } // Unplayed synthwave gem
        val recentlyPlayed = listOf(
            PlayHistoryEntity(
                ratingKey = "t1",
                title = library[0].title,
                artist = library[0].artist,
                album = library[0].album,
                durationMs = library[0].durationMs,
                streamUrl = "",
                thumbUrl = "",
                playedAt = 1_760_000_000_000L
            )
        )
        val freshReleases = listOf(
            FreshReleaseEntry(
                releaseName = "Neon Horizon",
                artistName = "The Midnight",
                releaseDate = "2026-12-01"
            )
        )

        val bundles = SmartPlaylistEngine.buildSmartPlaylists(
            allTracks = library,
            recentlyAddedTracks = listOf(library.first { it.id == "t6" }),
            playHistory = recentlyPlayed,
            favoriteTracks = listOf(library[0]),
            sonicNeighborsBySeed = mapOf("t1" to listOf(sonicGem)),
            similarArtistsBySeed = mapOf("The Midnight" to listOf("FM-84", "Timecop1983")),
            freshReleases = freshReleases,
            currentHour24 = 22,
            nowMs = 1_760_000_000_000L
        )

        val releaseRadar = bundles.firstOrNull { it.kind == SmartPlaylistKind.RELEASE_RADAR }
        assertNotNull(releaseRadar)
        assertTrue(releaseRadar!!.freshReleaseHighlights.any { it.contains("Neon Horizon") })

        val sonicDiscovery = bundles.firstOrNull { it.kind == SmartPlaylistKind.SONIC_DISCOVERY }
        assertNotNull(sonicDiscovery)
        // Recently played track t1 must be excluded from Sonic Discovery, while sonicGem t8 must be included near top
        assertFalse(sonicDiscovery!!.tracks.any { it.id == "t1" })
        assertTrue(sonicDiscovery.tracks.take(3).any { it.id == "t8" })
        assertTrue(sonicDiscovery.coverSpec.seed != 0L)
    }

    // =========================================================================
    // 4. SONIC ADVENTURE & LOCAL HYBRID SONIC SAGE
    // =========================================================================

    @Test
    fun sonicAdventure_preservesAnchorsInOrderAndPrioritizesSharedSonicBridge() {
        val library = createSampleLibrary()
        val anchorStart = library.first { it.id == "t1" }
        val anchorEnd = library.first { it.id == "t5" }
        val sharedBridgeTrack = library.first { it.id == "t4" }

        val adventure = SonicAdventureEngine.buildSonicAdventure(
            anchors = listOf(anchorStart, anchorEnd),
            allTracks = library,
            sonicNeighborsByAnchorKey = mapOf(
                anchorStart.ratingKey to listOf(sharedBridgeTrack, library.first { it.id == "t2" }),
                anchorEnd.ratingKey to listOf(sharedBridgeTrack, library.first { it.id == "t7" })
            ),
            stepsPerBridge = 3
        )

        assertEquals(SmartPlaylistKind.SONIC_ADVENTURE, adventure.kind)
        assertEquals(anchorStart.id, adventure.tracks.first().id)
        assertEquals(anchorEnd.id, adventure.tracks.last().id)
        // Zero duplicates across the entire journey
        assertEquals(adventure.tracks.size, adventure.tracks.map { it.id }.distinct().size)
        // Anchors are tracked by exact indices
        assertTrue(adventure.anchorTrackIndices.contains(0))
        assertTrue(adventure.anchorTrackIndices.contains(adventure.tracks.lastIndex))
        // Shared Plex Sonic neighbor must be woven into the bridge!
        assertTrue(adventure.tracks.any { it.id == sharedBridgeTrack.id })
    }

    @Test
    fun sonicAdventure_usesExactPlexComputePathOrderWhenProvided() {
        val library = createSampleLibrary()
        val a1 = library.first { it.id == "t1" }
        val a2 = library.first { it.id == "t5" }
        val a3 = library.first { it.id == "t10" }
        val leg1Bridge = listOf(library.first { it.id == "t3" }, library.first { it.id == "t9" })
        val leg2Bridge = listOf(library.first { it.id == "t7" }, library.first { it.id == "t8" })

        val adventure = SonicAdventureEngine.buildSonicAdventure(
            anchors = listOf(a1, a2, a3),
            allTracks = library,
            computedPathsByPairKey = mapOf(
                "${a1.ratingKey}->${a2.ratingKey}" to leg1Bridge,
                "${a2.ratingKey}->${a3.ratingKey}" to leg2Bridge
            )
        )

        assertEquals(
            listOf("t1", "t3", "t9", "t5", "t7", "t8", "t10"),
            adventure.tracks.map { it.id }
        )
        assertEquals(setOf(0, 3, 6), adventure.anchorTrackIndices)
        assertEquals("PLEX SONIC ADVENTURE", adventure.sourceBadge)
        assertTrue(adventure.reasonLine.contains("Plex Media Server Sonic Path"))
    }

    @Test
    fun hybridSonicSage_parsesNaturalLanguagePromptLocallyWithoutApiKey() {
        val library = createSampleLibrary()
        val bundle = SonicAdventureEngine.buildLocalHybridSonicSage(
            prompt = "late-night ambient piano drive",
            allTracks = library,
            sonicNeighbors = listOf(library.first { it.id == "t9" }),
            similarArtists = setOf("Nils Frahm")
        )

        assertEquals(SmartPlaylistKind.SONIC_SAGE, bundle.kind)
        assertTrue(bundle.tracks.isNotEmpty())
        // Ambient piano late-night track should rank near the very top
        assertTrue(bundle.tracks.take(3).any { it.id == "t9" || it.genre.equals("Ambient", ignoreCase = true) })
        assertTrue(bundle.sourceBadge.contains("SONIC SAGE"))
    }

    private fun createSampleLibrary(): List<Track> = listOf(
        Track("t1", "t1", "", "Sunset", "The Midnight", "Neon Horizon", 240_000, "", year = 2026, genre = "Synthwave", viewCount = 12, isFavorite = true, loudnessLufs = -10.5f),
        Track("t2", "t2", "", "Running in the Night", "FM-84", "Atlas", 265_000, "", year = 2016, genre = "Synthwave", viewCount = 3, loudnessLufs = -10.8f),
        Track("t3", "t3", "", "Awake", "Tycho", "Awake", 280_000, "", year = 2014, genre = "Ambient", viewCount = 1, loudnessLufs = -12.4f),
        Track("t4", "t4", "", "On the Run", "Timecop1983", "Night Drive", 250_000, "", year = 2018, genre = "Synthwave", viewCount = 2, loudnessLufs = -11.2f),
        Track("t5", "t5", "", "Holocene", "Bon Iver", "Bon Iver", 336_000, "", year = 2011, genre = "Indie Folk", viewCount = 8, loudnessLufs = -13.6f),
        Track("t6", "t6", "", "Fresh Drop Anthem", "The Midnight", "Neon Horizon", 220_000, "", year = 2026, genre = "Synthwave", addedAt = 1_759_900_000L, viewCount = 0),
        Track("t7", "t7", "", "Re: Stacks", "Bon Iver", "For Emma", 390_000, "", year = 2008, genre = "Acoustic", viewCount = 0, loudnessLufs = -14.2f),
        Track("t8", "t8", "", "Hidden Synth Gem", "FM-84", "Atlas Deluxe", 255_000, "", year = 2019, genre = "Synthwave", viewCount = 0, loudnessLufs = -11.0f),
        Track("t9", "t9", "", "Says", "Nils Frahm", "Spaces", 495_000, "", year = 2013, genre = "Ambient", viewCount = 0, loudnessLufs = -15.5f),
        Track("t10", "t10", "", "Morning Coffee", "Norah Jones", "Come Away With Me", 215_000, "", year = 2002, genre = "Acoustic Jazz", viewCount = 5, loudnessLufs = -12.8f)
    )
}
