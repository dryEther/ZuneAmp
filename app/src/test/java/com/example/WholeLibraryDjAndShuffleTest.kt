package com.example

import com.example.data.local.TrackListeningHabitEntity
import com.example.data.player.LibraryCatalogIndex
import com.example.data.player.MixSessionState
import com.example.data.player.SmartShuffleEngine
import com.example.model.DjMode
import com.example.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WholeLibraryDjAndShuffleTest {

    private fun buildMassiveLibrary(size: Int = 6000): List<Track> {
        val genres = listOf("Electronic", "Alt Rock", "Jazz", "Bollywood", "Synthpop", "Classical", "Hip-Hop", "Indie Folk")
        val languages = listOf("en", "en", "hi", "hi", "ja", "es")
        val tracks = ArrayList<Track>(size)

        for (i in 0 until size) {
            val artistIdx = i / 6 // 1000 distinct artists, 6 tracks each across 3 albums
            val trackInArtist = i % 6
            val albumNum = trackInArtist / 2 + 1
            val genre = genres[artistIdx % genres.size]
            val lang = languages[artistIdx % languages.size]
            val year = 1975 + ((artistIdx * 3) % 50) // spans 1975..2024
            val isHeavyHit = (i % 10 == 0)
            val isFavorite = (i % 15 == 0)
            val viewCount = when {
                isHeavyHit -> 18
                i % 5 == 0 -> 3
                else -> 0 // 60%+ unplayed vault
            }
            val skipCount = if (i % 17 == 0) 2 else 0
            val title = when (i) {
                0 -> "Midnight Mirage"
                5420 -> "Midnight Mirage (Live Acoustic Version)" // Deep tail cover at index 5,420!
                1200 -> "Neon Horizon"
                5890 -> "Neon Horizon (Club Remix)" // Deep tail remix at index 5,890!
                2300 -> "Golden Rain"
                5123 -> "Golden Rain (Unplugged)" // Deep tail unplugged at index 5,123!
                else -> "Track ${i + 1} Echo ${artistIdx % 40}"
            }
            val artist = if (i == 5420) "Cover Collective 5420" else "Artist_${String.format("%04d", artistIdx)}"
            tracks.add(
                Track(
                    id = "trk_$i",
                    ratingKey = "trk_$i",
                    parentRatingKey = "alb_${artistIdx}_$albumNum",
                    title = title,
                    artist = artist,
                    album = "Album_${artistIdx}_$albumNum",
                    durationMs = 170_000L + ((i % 7) * 20_000L),
                    streamUrl = "https://plex.local/library/parts/$i/file.flac",
                    year = year,
                    genre = genre,
                    trackIndex = (trackInArtist % 2) + (albumNum * 3) - 2, // 1..8
                    isFavorite = isFavorite,
                    viewCount = viewCount,
                    skipCount = skipCount,
                    languageCode = lang,
                    fileSizeBytes = 32_000_000L,
                    format = "FLAC"
                )
            )
        }
        return tracks
    }

    @Test
    fun wholeLibraryShuffleAndDjs_reachDeepTailBeyondIndex5000_withoutHeadTruncation() {
        val catalog = buildMassiveLibrary(6000)
        val index = LibraryCatalogIndex.build(catalog)
        assertEquals(6000, index.size)

        val shuffleBatch = SmartShuffleEngine.startWholeLibraryShuffleSession(
            index = index,
            smartShuffle = true,
            anchorTrack = catalog[0],
            initialBatchSize = 60,
            seed = 101L
        )
        assertNotNull(shuffleBatch)
        val shuffleIndices = shuffleBatch!!.tracks.drop(1).map {
            it.ratingKey.removePrefix("trk_").toInt()
        }
        // Must sample across the full 0..5999 span, including deep tail past index 4500!
        assertTrue(
            "Smart Shuffle should sample tracks past index 4500, max was ${shuffleIndices.maxOrNull()}",
            shuffleIndices.any { it >= 4500 }
        )
        assertTrue(
            "Smart Shuffle should have wide whole-library spread (median > 1500), got ${shuffleIndices.sorted()[shuffleIndices.size / 2]}",
            shuffleIndices.sorted()[shuffleIndices.size / 2] > 1500
        )
    }

    @Test
    fun allSevenPlexampGuestDjs_enforceOfficialBehavior_andDisableWithoutSonicAnalysis() = kotlinx.coroutines.runBlocking {
        val catalog = buildMassiveLibrary(200)
        val anchor = catalog[0] // Artist_0000, Electronic, 1975
        val upcoming = listOf(catalog[12], catalog[24])
        val sonicBridge = catalog[50]

        val fakeSonicSource = object : com.example.data.player.PlexSonicDataSource {
            override suspend fun fetchNearestTracks(
                ratingKey: String,
                limit: Int,
                maxDistance: Float?
            ): List<Track> {
                val baseIdx = ratingKey.removePrefix("trk_").toIntOrNull() ?: 0
                return catalog
                    .filter { it.ratingKey != ratingKey }
                    .sortedBy { abs((it.ratingKey.removePrefix("trk_").toIntOrNull() ?: 0) - (baseIdx + 1)) }
                    .take(limit)
            }

            override suspend fun fetchSonicPath(
                startRatingKey: String,
                endRatingKey: String,
                maxBridgeTracks: Int
            ): List<Track> = listOf(sonicBridge).take(maxBridgeTracks)

            override suspend fun fetchArtistTracks(artistName: String, limit: Int): List<Track> =
                catalog.filter { it.artist.equals(artistName, ignoreCase = true) }.take(limit)

            override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int): List<Track> =
                catalog.filter { abs(it.year - targetYear) <= spanYears }.take(limit)
        }

        // Verify strict Sonic Analysis gating: ALL 7 Guest DJs return null when disabled
        val guestDjs = DjMode.entries.filter { it != DjMode.OFF }
        assertEquals("Official Plexamp lineup has exactly 7 Guest DJs", 7, guestDjs.size)
        for (mode in guestDjs) {
            assertNull(
                "Guest DJ $mode must be disabled when Sonic Analysis is not enabled",
                com.example.data.player.PlexampGuestDjEngine.buildQueue(
                    mode = mode,
                    anchorTrack = anchor,
                    upcomingTracks = upcoming,
                    dataSource = fakeSonicSource,
                    sonicAnalysisEnabled = false
                )
            )
        }

        // 1. DJ Stretch inserts Plex Sonic Path bridge between upcoming tracks
        val stretch = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = DjMode.DJ_STRETCH,
            anchorTrack = anchor,
            upcomingTracks = upcoming,
            dataSource = fakeSonicSource,
            sonicAnalysisEnabled = true
        )!!
        assertEquals(anchor.ratingKey, stretch.tracks[0].ratingKey)
        assertEquals(sonicBridge.ratingKey, stretch.tracks[1].ratingKey)
        assertTrue(stretch.tracks[1].smartShuffleReason.contains("SONIC BRIDGE"))

        // 2. DJ Gemini follows each track with the nearest Plex Sonic track
        val gemini = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = DjMode.DJ_GEMINI,
            anchorTrack = anchor,
            upcomingTracks = upcoming,
            dataSource = fakeSonicSource,
            sonicAnalysisEnabled = true
        )!!
        assertEquals(anchor.ratingKey, gemini.tracks[0].ratingKey)
        assertTrue(gemini.tracks[1].smartShuffleReason.contains("DJ GEMINI"))

        // 3. DJ Freeze locks onto anchor's Plex Sonic neighborhood
        val freeze = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = DjMode.DJ_FREEZE,
            anchorTrack = anchor,
            upcomingTracks = upcoming,
            dataSource = fakeSonicSource,
            sonicAnalysisEnabled = true
        )!!
        assertEquals(anchor.ratingKey, freeze.tracks[0].ratingKey)
        assertTrue(freeze.tracks.drop(1).all { it.smartShuffleReason.contains("DJ FREEZE") })

        // 4. DJ Twofer inserts a second track by the exact same artist right after anchor
        val twofer = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = DjMode.DJ_TWOFER,
            anchorTrack = anchor,
            upcomingTracks = upcoming,
            dataSource = fakeSonicSource,
            sonicAnalysisEnabled = true
        )!!
        assertEquals(anchor.artist, twofer.tracks[0].artist)
        assertEquals(anchor.artist, twofer.tracks[1].artist)
        assertNotEquals(anchor.album, twofer.tracks[1].album)

        // 5. DJ Groupie queues tracks by current artist first
        val groupie = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = DjMode.DJ_GROUPIE,
            anchorTrack = anchor,
            upcomingTracks = emptyList(),
            dataSource = fakeSonicSource,
            sonicAnalysisEnabled = true
        )!!
        assertEquals(anchor.artist, groupie.tracks[0].artist)
        assertEquals(anchor.artist, groupie.tracks[1].artist)
        assertEquals(anchor.artist, groupie.tracks[2].artist)

        // 6. DJ Contempo prioritizes tracks within ±5 years of anchor
        val contempo = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = DjMode.DJ_CONTEMPO,
            anchorTrack = anchor,
            upcomingTracks = emptyList(),
            dataSource = fakeSonicSource,
            sonicAnalysisEnabled = true
        )!!
        assertTrue(contempo.tracks.drop(1).take(10).all { abs(it.year - anchor.year) <= 5 })

        // 7. DJ Doppelgänger strictly picks a different artist right after each seed
        val doppel = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = DjMode.DJ_DOPPELGANGER,
            anchorTrack = anchor,
            upcomingTracks = emptyList(),
            dataSource = fakeSonicSource,
            sonicAnalysisEnabled = true
        )!!
        for (i in 1 until doppel.tracks.size) {
            assertNotEquals(doppel.tracks[i - 1].artist, doppel.tracks[i].artist)
        }
    }

    @Test
    fun autoRefill_streamsContinuousUniqueTracks_andEnforcesCooldownAndArtistSpacing() {
        val catalog = buildMassiveLibrary(2000)
        val nowMs = 1_750_000_000_000L
        // Put tracks 10..60 on cross-session recent cooldown (played 2 hours ago)
        val recentHabits = (10..60).associate { idx ->
            "trk_$idx" to TrackListeningHabitEntity(
                ratingKey = "trk_$idx",
                title = catalog[idx].title,
                artist = catalog[idx].artist,
                playCount = 5,
                completionCount = 5,
                skipCount = 0,
                lastPlayedAt = nowMs - 2L * 60L * 60L * 1000L,
                lastSkippedAt = 0L
            )
        }

        val index = LibraryCatalogIndex.build(catalog, habitsByRatingKey = recentHabits)
        val initial = SmartShuffleEngine.startWholeLibraryShuffleSession(
            index = index,
            smartShuffle = true,
            anchorTrack = catalog[0],
            habitsByRatingKey = recentHabits,
            initialBatchSize = 60,
            nowMs = nowMs,
            seed = 909L
        )!!

        val combined = initial.tracks.toMutableList()
        val session = initial.sessionState

        // Perform 3 consecutive +30 auto-refills -> 150 total tracks!
        repeat(3) { step ->
            val refill = SmartShuffleEngine.refillSessionBatch(
                index = index,
                session = session,
                batchSize = MixSessionState.DEFAULT_REFILL_BATCH_SIZE,
                nowMs = nowMs,
                seed = 1000L + step
            )
            assertEquals(30, refill.tracks.size)
            combined.addAll(refill.tracks)
        }

        assertEquals(150, combined.size)
        assertEquals("Auto-refill must never duplicate tracks within a session", 150, combined.map { it.ratingKey }.toSet().size)

        // Verify cross-session cooldown respected
        val cooldownViolations = combined.drop(1).count { it.ratingKey in recentHabits.keys }
        assertEquals("Recently played cooldown tracks should not appear in a rich library", 0, cooldownViolations)

        // Verify minimum artist spacing (>= 6 gap) across the entire 150-track stream!
        for (i in combined.indices) {
            val end = minOf(combined.size, i + 6)
            for (j in (i + 1) until end) {
                assertNotEquals(
                    "Artist spacing violated between index $i and $j (${combined[i].artist})",
                    combined[i].artist,
                    combined[j].artist
                )
            }
        }
    }

    @Test
    fun libraryCatalogIndex_deduplicatesAlbumVariants_andKeepsLanguageStreaksCohesive() {
        val mp3Low = Track(
            id = "dup_mp3",
            ratingKey = "dup_mp3",
            parentRatingKey = "alb_1",
            title = "Starlight",
            artist = "Muse",
            album = "Black Holes",
            durationMs = 240_000L,
            streamUrl = "https://plex.local/mp3",
            bitrate = "192 kbps",
            format = "MP3",
            fileSizeBytes = 5_000_000L,
            languageCode = "en"
        )
        val flacMaster = mp3Low.copy(
            id = "dup_flac",
            ratingKey = "dup_flac",
            streamUrl = "https://plex.local/flac",
            bitrate = "1040 kbps",
            format = "FLAC",
            fileSizeBytes = 34_000_000L
        )
        val extraHindi = (1..20).map { i ->
            Track(
                id = "hi_$i",
                ratingKey = "hi_$i",
                title = "Hindi Song $i",
                artist = "Hindi Artist $i",
                album = "Hindi Album $i",
                durationMs = 220_000L,
                streamUrl = "https://plex.local/hi_$i",
                languageCode = "hi"
            )
        }
        val extraEnglish = (1..20).map { i ->
            Track(
                id = "en_$i",
                ratingKey = "en_$i",
                title = "English Song $i",
                artist = "English Artist $i",
                album = "English Album $i",
                durationMs = 220_000L,
                streamUrl = "https://plex.local/en_$i",
                languageCode = "en"
            )
        }

        val index = LibraryCatalogIndex.build(listOf(mp3Low, flacMaster) + extraHindi + extraEnglish)
        assertTrue("FLAC master must be kept", index.byKey.containsKey("dup_flac"))
        assertTrue("Lower-quality duplicate MP3 must be excluded", !index.byKey.containsKey("dup_mp3"))

        // Language streak test starting on a Hindi track
        val batch = SmartShuffleEngine.startWholeLibraryShuffleSession(
            index = index,
            smartShuffle = false,
            anchorTrack = extraHindi.first(),
            initialBatchSize = 20,
            seed = 55L
        )!!
        // First 3 tracks must stay cohesive in Hindi!
        assertEquals(listOf("hi", "hi", "hi"), batch.tracks.take(3).map { it.languageCode })
    }
}
