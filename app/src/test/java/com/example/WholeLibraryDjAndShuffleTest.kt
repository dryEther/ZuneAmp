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

        // DJ Twofer must discover the exact cover sitting at index 5,420 right after anchor index 0!
        val twoferBatch = SmartShuffleEngine.startDjSession(
            mode = DjMode.DJ_TWOFER,
            index = index,
            anchorTrack = catalog[0],
            initialBatchSize = 40,
            seed = 202L
        )
        assertNotNull(twoferBatch)
        assertEquals("trk_0", twoferBatch!!.tracks[0].ratingKey)
        assertEquals(
            "DJ Twofer must reach index 5420 across the full library to pair the cover of Midnight Mirage!",
            "trk_5420",
            twoferBatch.tracks[1].ratingKey
        )
        assertTrue(twoferBatch.tracks[1].smartShuffleReason.contains("DJ TWOFER"))
    }

    @Test
    fun allEightGuestDjs_areStronglyDifferentiated_andEnforceSignatureRules() {
        val catalog = buildMassiveLibrary(3000)
        val index = LibraryCatalogIndex.build(catalog)
        val anchor = catalog[0] // Artist_0000, Electronic, 1975, en

        val batches = DjMode.entries
            .filter { it != DjMode.OFF }
            .associateWith { mode ->
                SmartShuffleEngine.startDjSession(
                    mode = mode,
                    index = index,
                    anchorTrack = anchor,
                    initialBatchSize = 40,
                    seed = 777L + mode.ordinal
                )!!
            }

        // 1. DJ Gemini: strict 2-track same-artist pairs (tracks [0,1], [2,3], [4,5] ...)
        val gemini = batches.getValue(DjMode.DJ_GEMINI).tracks
        assertEquals(anchor.artist, gemini[0].artist)
        assertEquals(anchor.artist, gemini[1].artist)
        assertNotEquals("DJ Gemini should prefer a different album for the 2nd track", gemini[0].album, gemini[1].album)
        assertEquals(gemini[2].artist, gemini[3].artist)
        assertEquals(gemini[4].artist, gemini[5].artist)
        assertNotEquals(gemini[1].artist, gemini[2].artist)

        // 2. DJ Groupie: strict 3-track artist mini-sets ([0,1,2], [3,4,5], [6,7,8])
        val groupie = batches.getValue(DjMode.DJ_GROUPIE).tracks
        assertEquals(anchor.artist, groupie[0].artist)
        assertEquals(anchor.artist, groupie[1].artist)
        assertEquals(anchor.artist, groupie[2].artist)
        assertTrue(groupie[2].smartShuffleReason.contains("SET 3/3"))
        assertEquals(groupie[3].artist, groupie[4].artist)
        assertEquals(groupie[4].artist, groupie[5].artist)
        assertNotEquals(groupie[2].artist, groupie[3].artist)

        // 3. DJ Freeze: strictly locks to anchor's Electronic genre pocket
        val freeze = batches.getValue(DjMode.DJ_FREEZE).tracks.drop(1)
        val freezeGenreMatchRatio = freeze.count { it.genre == anchor.genre }.toDouble() / freeze.size
        assertTrue("DJ Freeze must lock >= 90% to anchor genre, got $freezeGenreMatchRatio", freezeGenreMatchRatio >= 0.90)

        // 4. DJ Contempo: strictly stays within ±5 years of anchor's release year (1975 -> 1970..1980)
        val contempo = batches.getValue(DjMode.DJ_CONTEMPO).tracks.drop(1)
        assertTrue(
            "DJ Contempo must keep all tracks within ±5 years of ${anchor.year}",
            contempo.all { abs(it.year - anchor.year) <= 5 }
        )

        // 5. DJ Crate Digger: strictly surfaces unplayed non-favorite vault tracks
        val crate = batches.getValue(DjMode.DJ_CRATE_DIGGER).tracks.drop(1)
        assertTrue("DJ Crate Digger must only emit 0-play vault tracks", crate.all { it.viewCount == 0 })
        assertTrue("DJ Crate Digger must exclude favorites when vault is rich", crate.none { it.isFavorite })

        // 6. DJ Doppelgänger: 100% cross-artist consecutive transitions
        val doppel = batches.getValue(DjMode.DJ_DOPPELGANGER).tracks
        for (i in 1 until doppel.size) {
            assertNotEquals(
                "DJ Doppelgänger must never play the same artist twice in a row",
                doppel[i - 1].artist,
                doppel[i].artist
            )
        }

        // 7. DJ Stretch: emits sonic bridge + flow steps
        val stretch = batches.getValue(DjMode.DJ_STRETCH).tracks.drop(1)
        assertTrue(stretch.any { it.smartShuffleReason.contains("SONIC BRIDGE") })

        // 8. Pairwise Dissimilarity Check across all 8 DJs (excluding anchor): max Jaccard overlap must be < 0.35!
        val djList = batches.entries.toList()
        for (i in djList.indices) {
            for (j in (i + 1) until djList.size) {
                val setA = djList[i].value.tracks.drop(1).map { it.ratingKey }.toSet()
                val setB = djList[j].value.tracks.drop(1).map { it.ratingKey }.toSet()
                val inter = setA.intersect(setB).size.toDouble()
                val union = setA.union(setB).size.toDouble()
                val jaccard = if (union > 0) inter / union else 0.0
                assertTrue(
                    "${djList[i].key} and ${djList[j].key} overlapped too much (Jaccard=$jaccard)",
                    jaccard < 0.35
                )
            }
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
