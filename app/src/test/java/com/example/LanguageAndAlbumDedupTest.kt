package com.example

import com.example.data.player.AlbumTrackDeduplicator
import com.example.data.player.LibraryDistributionPromptEngine
import com.example.data.player.SmartShuffleEngine
import com.example.data.player.SongLanguageDetector
import com.example.model.DjMode
import com.example.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Pure-JVM unit tests for:
 * 1. SongLanguageDetector (script detection, genre/path hints, romanized cues, artist inheritance,
 *    and natural same-language streak sequencing).
 * 2. SmartShuffleEngine & LibraryDistributionPromptEngine integration with language momentum and
 *    album duplicate filtering.
 * 3. AlbumTrackDeduplicator (grouping same-name & near-same-duration tracks within an album,
 *    keeping distinct editions separate, quality-first ranking with file size tie-breaks, and
 *    deduplicated default album queues).
 */
class LanguageAndAlbumDedupTest {

    private fun sampleTrack(
        id: String,
        title: String,
        artist: String = "Artist A",
        album: String = "Album 1",
        parentRatingKey: String = "alb_1",
        durationMs: Long = 210_000L,
        genre: String = "Pop",
        format: String = "MP3",
        bitrate: String = "MP3 • 320kbps",
        fileSizeBytes: Long = 8_500_000L,
        filePath: String = "/music/$album/$title.mp3",
        lyrics: String = "",
        languageCode: String = "",
        trackIndex: Int = 1,
        year: Int = 2020
    ): Track = Track(
        id = id,
        ratingKey = id,
        parentRatingKey = parentRatingKey,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        streamUrl = "https://plex.local/library/parts/$id/file",
        thumbUrl = "",
        year = year,
        genre = genre,
        bitrate = bitrate,
        format = format,
        trackIndex = trackIndex,
        lyrics = lyrics,
        fileSizeBytes = fileSizeBytes,
        filePath = filePath,
        languageCode = languageCode
    )

    // -------------------------------------------------------------------------
    // 1. SongLanguageDetector tests
    // -------------------------------------------------------------------------

    @Test
    fun detectFromTrack_identifiesUnicodeScriptsReliably() {
        val hindi = sampleTrack(id = "t1", title = "तुम ही हो", artist = "Arijit Singh")
        val tamil = sampleTrack(id = "t2", title = "முன்பே வா", artist = "Shreya Ghoshal")
        val japanese = sampleTrack(id = "t3", title = "夜に駆ける", artist = "YOASOBI")
        val korean = sampleTrack(id = "t4", title = "봄날", artist = "BTS")
        val arabic = sampleTrack(id = "t5", title = "حبيبي يا نور العين", artist = "Amr Diab")

        assertEquals("hi", SongLanguageDetector.detectLanguageCode(hindi))
        assertEquals("ta", SongLanguageDetector.detectLanguageCode(tamil))
        assertEquals("ja", SongLanguageDetector.detectLanguageCode(japanese))
        assertEquals("ko", SongLanguageDetector.detectLanguageCode(korean))
        assertEquals("ar", SongLanguageDetector.detectLanguageCode(arabic))
    }

    @Test
    fun detectFromTrack_identifiesGenrePathAndRomanizedCues() {
        val bollywoodByGenre = sampleTrack(id = "g1", title = "Track 01", genre = "Bollywood")
        val spanishByPath = sampleTrack(id = "g2", title = "Track 02", filePath = "/media/Spanish/Latin Hits/song.flac")
        val romanizedHindi = sampleTrack(id = "g3", title = "Tum Hi Ho", album = "Aashiqui 2", genre = "Pop")
        val englishTrack = sampleTrack(
            id = "g4",
            title = "Never Going Back Again",
            genre = "Classic Rock",
            lyrics = "She broke down and let me in, never going back again with you"
        )

        assertEquals("hi", SongLanguageDetector.detectLanguageCode(bollywoodByGenre))
        assertEquals("es", SongLanguageDetector.detectLanguageCode(spanishByPath))
        assertEquals("hi", SongLanguageDetector.detectLanguageCode(romanizedHindi))
        assertEquals("en", SongLanguageDetector.detectLanguageCode(englishTrack))
    }

    @Test
    fun enrichTracksWithLanguage_inheritsArtistDominantLanguageForUnlabeledTracks() {
        val tracks = listOf(
            sampleTrack(id = "a1", title = "Tum Hi Ho", artist = "Arijit Singh", genre = "Bollywood"),
            sampleTrack(id = "a2", title = "Kesariya", artist = "Arijit Singh", genre = "Bollywood"),
            // English-looking title with generic genre, should inherit Hindi from artist majority
            sampleTrack(id = "a3", title = "Soulmate", artist = "Arijit Singh", genre = "Music")
        )

        val enriched = SongLanguageDetector.enrichTracksWithLanguage(tracks)
        assertEquals("hi", enriched[0].languageCode)
        assertEquals("hi", enriched[1].languageCode)
        assertEquals("hi", enriched[2].languageCode)
    }

    @Test
    fun applyLanguageMomentumSequencing_groupsSameLanguageStreaksAndPreservesAnchor() {
        // Interleaved English and Hindi tracks (would cause whiplash every track without momentum)
        val interleaved = listOf(
            sampleTrack(id = "h1", title = "Hindi 1", artist = "Artist H1", languageCode = "hi"),
            sampleTrack(id = "e1", title = "English 1", artist = "Artist E1", languageCode = "en"),
            sampleTrack(id = "h2", title = "Hindi 2", artist = "Artist H2", languageCode = "hi"),
            sampleTrack(id = "e2", title = "English 2", artist = "Artist E2", languageCode = "en"),
            sampleTrack(id = "h3", title = "Hindi 3", artist = "Artist H3", languageCode = "hi"),
            sampleTrack(id = "e3", title = "English 3", artist = "Artist E3", languageCode = "en"),
            sampleTrack(id = "h4", title = "Hindi 4", artist = "Artist H4", languageCode = "hi"),
            sampleTrack(id = "e4", title = "English 4", artist = "Artist E4", languageCode = "en")
        )

        val sequenced = SongLanguageDetector.applyLanguageMomentumSequencing(
            orderedTracks = interleaved,
            keepFirstTrackLocked = true,
            preferredStartLanguage = "hi",
            minStreak = 3,
            maxStreak = 4
        )

        assertEquals("h1", sequenced.first().id)
        // First 3+ tracks should stay in Hindi before transitioning cleanly to English
        assertEquals(listOf("hi", "hi", "hi"), sequenced.take(3).map { it.languageCode })
        // Count language transitions: interleaved had 7 transitions; momentum should have <= 2
        val transitions = sequenced.zipWithNext().count { (a, b) -> a.languageCode != b.languageCode }
        assertTrue("Expected <= 2 language transitions, got $transitions", transitions <= 2)
    }

    @Test
    fun smartShuffleAndAiPlaylist_respectLanguageMomentumAndExplicitLanguageQuery() {
        val mixedCatalog = listOf(
            sampleTrack(id = "h1", title = "Tum Hi Ho", artist = "Arijit Singh", genre = "Bollywood", languageCode = "hi"),
            sampleTrack(id = "e1", title = "Blinding Lights", artist = "The Weeknd", genre = "Synthpop", languageCode = "en"),
            sampleTrack(id = "h2", title = "Channa Mereya", artist = "Pritam", genre = "Bollywood", languageCode = "hi"),
            sampleTrack(id = "e2", title = "Dreams", artist = "Fleetwood Mac", genre = "Classic Rock", languageCode = "en"),
            sampleTrack(id = "h3", title = "Raabta", artist = "Shreya Ghoshal", genre = "Bollywood", languageCode = "hi"),
            sampleTrack(id = "e3", title = "Hotel California", artist = "Eagles", genre = "Classic Rock", languageCode = "en"),
            sampleTrack(id = "h4", title = "Kabira", artist = "Rekha Bhardwaj", genre = "Bollywood", languageCode = "hi"),
            sampleTrack(id = "e4", title = "Bohemian Rhapsody", artist = "Queen", genre = "Classic Rock", languageCode = "en")
        )

        // Smart Shuffle anchored on Hindi track should stay on Hindi for initial streak
        val smartResult = SmartShuffleEngine.buildSmartShuffleQueue(
            tracks = mixedCatalog,
            anchorTrack = mixedCatalog.first(),
            random = Random(42),
            jitterMax = 0.0
        )
        assertEquals("h1", smartResult.orderedQueue.first().id)
        assertEquals(listOf("hi", "hi", "hi"), smartResult.orderedQueue.take(3).map { it.languageCode })

        // Guest DJ Stretch anchored on Hindi should also keep Hindi wave together
        val stretchResult = SmartShuffleEngine.applyDjMode(
            mode = DjMode.DJ_STRETCH,
            tracks = mixedCatalog,
            anchorTrack = mixedCatalog.first()
        )
        assertEquals(listOf("hi", "hi", "hi"), stretchResult.orderedQueue.take(3).map { it.languageCode })

        // AI Playlist explicitly requesting Hindi should surface Hindi tracks at top
        val aiResult = LibraryDistributionPromptEngine.generateDynamicPlaylistFromPrompt(
            userQuery = "Late night Hindi chill",
            tracks = mixedCatalog,
            maxTracks = 4
        )
        assertTrue(aiResult.digest.compressedMachineReadableDigest.contains("L_DIST:"))
        assertEquals(listOf("hi", "hi", "hi", "hi"), aiResult.playlist.tracks.map { it.languageCode })
    }

    // -------------------------------------------------------------------------
    // 2. AlbumTrackDeduplicator tests
    // -------------------------------------------------------------------------

    @Test
    fun groupAlbumTracks_collapsesSameTitleAndNearSameDurationAndSelectsBestQuality() {
        val mp3Low = sampleTrack(
            id = "dup_mp3_192",
            title = "Time",
            album = "Dark Side of the Moon",
            parentRatingKey = "alb_dsotm",
            durationMs = 413_000L,
            format = "MP3",
            bitrate = "MP3 • 192kbps",
            fileSizeBytes = 9_900_000L,
            filePath = "/music/dsotm/04 Time (192).mp3",
            trackIndex = 4
        )
        val mp3High = sampleTrack(
            id = "dup_mp3_320",
            title = "Time",
            album = "Dark Side of the Moon",
            parentRatingKey = "alb_dsotm",
            durationMs = 414_200L, // within 3s tolerance
            format = "MP3",
            bitrate = "MP3 • 320kbps",
            fileSizeBytes = 16_500_000L,
            filePath = "/music/dsotm/04 Time.mp3",
            trackIndex = 4
        )
        val flac16 = sampleTrack(
            id = "dup_flac_16",
            title = "Time (FLAC)",
            album = "Dark Side of the Moon",
            parentRatingKey = "alb_dsotm",
            durationMs = 413_500L,
            format = "Lossless",
            bitrate = "16-bit / 44.1 kHz • FLAC • 980kbps",
            fileSizeBytes = 48_000_000L,
            filePath = "/music/dsotm/04 Time.flac",
            trackIndex = 4
        )
        val flac24 = sampleTrack(
            id = "dup_flac_24",
            title = "Time",
            album = "Dark Side of the Moon",
            parentRatingKey = "alb_dsotm",
            durationMs = 413_800L,
            format = "Lossless",
            bitrate = "24-bit / 96 kHz • FLAC • 2850kbps",
            fileSizeBytes = 142_000_000L,
            filePath = "/music/dsotm/04 Time [24-96].flac",
            trackIndex = 4
        )
        val nextSong = sampleTrack(
            id = "trk_money",
            title = "Money",
            album = "Dark Side of the Moon",
            parentRatingKey = "alb_dsotm",
            durationMs = 382_000L,
            format = "Lossless",
            bitrate = "16-bit / 44.1 kHz • FLAC • 920kbps",
            fileSizeBytes = 42_000_000L,
            trackIndex = 6
        )

        val groups = AlbumTrackDeduplicator.groupAlbumTracks(
            listOf(mp3Low, flac16, mp3High, flac24, nextSong)
        )

        assertEquals(2, groups.size)
        val timeGroup = groups[0]
        assertTrue(timeGroup.hasAlternates)
        assertEquals(4, timeGroup.versions.size)
        // Best quality must be 24-bit/96kHz FLAC, followed by 16-bit FLAC, 320 MP3, 192 MP3
        assertEquals("dup_flac_24", timeGroup.defaultTrack.id)
        assertEquals(
            listOf("dup_flac_24", "dup_flac_16", "dup_mp3_320", "dup_mp3_192"),
            timeGroup.versions.map { it.id }
        )

        // Second track ("Money") has no duplicates
        assertFalse(groups[1].hasAlternates)
        assertEquals("trk_money", groups[1].defaultTrack.id)

        // Sequential album queue / playlists must only include default best-quality tracks
        val defaultQueue = AlbumTrackDeduplicator.selectDefaultBestQualityTracks(
            listOf(mp3Low, flac16, mp3High, flac24, nextSong)
        )
        assertEquals(listOf("dup_flac_24", "trk_money"), defaultQueue.map { it.id })
    }

    @Test
    fun groupAlbumTracks_usesFileSizeAsTieBreakerWhenFormatAndBitrateMatch() {
        val smallerCopy = sampleTrack(
            id = "copy_small",
            title = "Starlight",
            durationMs = 240_000L,
            format = "Direct Play",
            bitrate = "",
            fileSizeBytes = 6_400_000L
        )
        val largerCopy = sampleTrack(
            id = "copy_large",
            title = "Starlight",
            durationMs = 240_500L,
            format = "Direct Play",
            bitrate = "",
            fileSizeBytes = 34_200_000L
        )

        val groups = AlbumTrackDeduplicator.groupAlbumTracks(listOf(smallerCopy, largerCopy))
        assertEquals(1, groups.size)
        assertEquals("copy_large", groups.first().defaultTrack.id)
        val diff = AlbumTrackDeduplicator.describeVersionDifference(smallerCopy, largerCopy)
        assertTrue("Expected file size difference in description, got: $diff", diff.contains("MB"))
    }

    @Test
    fun groupAlbumTracks_keepsDistinctEditionsAndDifferentDurationsSeparate() {
        val studio = sampleTrack(
            id = "ed_studio",
            title = "Everlong",
            durationMs = 250_000L
        )
        val acoustic = sampleTrack(
            id = "ed_acoustic",
            title = "Everlong (Acoustic)",
            durationMs = 251_000L // same duration, but genuinely different musical edition!
        )
        val extended = sampleTrack(
            id = "ed_extended",
            title = "Everlong",
            durationMs = 310_000L // same title, but 60 seconds longer (> 3s tolerance)
        )

        val groups = AlbumTrackDeduplicator.groupAlbumTracks(listOf(studio, acoustic, extended))
        assertEquals(3, groups.size)
        assertTrue(groups.none { it.hasAlternates })
    }
}
