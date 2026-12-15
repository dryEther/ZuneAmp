package com.example

import com.example.data.remote.LrcParser
import com.example.ui.components.LyricsSyncOffsetStore
import com.example.ui.components.applyLyricSyncOffsetMs
import com.example.ui.components.computeLyricSyncOffsetMs
import com.example.ui.components.computeSeekPositionForSyncedLine
import com.example.ui.components.formatLyricSyncOffsetLabel
import com.example.ui.screens.resolveMetadataHorizontalSwipeDirection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class NowPlayingInteractionAndResyncTest {

    @Before
    fun setUp() {
        LyricsSyncOffsetStore.clearAll()
    }

    @After
    fun tearDown() {
        LyricsSyncOffsetStore.clearAll()
    }

    @Test
    fun metadataHorizontalSwipe_classifiesLeftNextAndRightPrevious() {
        val threshold = 100f
        assertEquals(1, resolveMetadataHorizontalSwipeDirection(-100f, threshold))
        assertEquals(1, resolveMetadataHorizontalSwipeDirection(-185f, threshold))
        assertEquals(-1, resolveMetadataHorizontalSwipeDirection(100f, threshold))
        assertEquals(-1, resolveMetadataHorizontalSwipeDirection(160f, threshold))
        assertEquals(0, resolveMetadataHorizontalSwipeDirection(-45f, threshold))
        assertEquals(0, resolveMetadataHorizontalSwipeDirection(45f, threshold))
        assertEquals(0, resolveMetadataHorizontalSwipeDirection(-200f, 0f))
    }

    @Test
    fun lyricsResync_earlyLyricsPositiveDeviation_alignsAndStaysSynced() {
        val lrc = """
            [00:10.00] First line
            [00:20.00] Second line
            [00:30.00] Third line
            [00:40.00] Fourth line
        """.trimIndent()
        val lines = LrcParser.parseSyncedLines(lrc)
        assertEquals(4, lines.size)

        // Lyrics are 2.5s early: at audio position 22_500ms, the song is actually at "[00:20.00] Second line"
        val offsetMs = computeLyricSyncOffsetMs(actualPositionMs = 22_500L, targetLineTimestampMs = lines[1].timestampMs)
        assertEquals(2_500L, offsetMs)

        // Immediately maps audio 22_500ms -> lyric 20_000ms (index 1)
        val syncedNow = applyLyricSyncOffsetMs(22_500L, offsetMs)
        assertEquals(20_000L, syncedNow)
        assertEquals(1, LrcParser.findActiveLineIndex(lines, syncedNow))

        // 10 seconds later at audio 32_500ms -> lyric 30_000ms (index 2)
        val syncedLater = applyLyricSyncOffsetMs(32_500L, offsetMs)
        assertEquals(2, LrcParser.findActiveLineIndex(lines, syncedLater))

        // Tapping line 3 ([00:40.00]) seeks audio to 42_500ms to match the resynced alignment
        assertEquals(
            42_500L,
            computeSeekPositionForSyncedLine(lines[3].timestampMs, offsetMs, durationMs = 180_000L)
        )
        assertEquals("+2.5s", formatLyricSyncOffsetLabel(offsetMs))
    }

    @Test
    fun lyricsResync_lateLyricsNegativeDeviation_alignsAndClampsSafely() {
        val lrc = """
            [00:10.00] Opening verse
            [00:25.00] Chorus line
        """.trimIndent()
        val lines = LrcParser.parseSyncedLines(lrc)

        // Lyrics are 3.0s late: at audio position 22_000ms, the singer already reached "[00:25.00] Chorus line"
        val offsetMs = computeLyricSyncOffsetMs(actualPositionMs = 22_000L, targetLineTimestampMs = lines[1].timestampMs)
        assertEquals(-3_000L, offsetMs)

        val effectiveAt22s = applyLyricSyncOffsetMs(22_000L, offsetMs)
        assertEquals(25_000L, effectiveAt22s)
        assertEquals(1, LrcParser.findActiveLineIndex(lines, effectiveAt22s))

        // Seeking to a line whose adjusted timestamp would go negative clamps safely to 0L
        assertEquals(0L, computeSeekPositionForSyncedLine(1_000L, offsetMs, durationMs = 120_000L))
        assertEquals("-3.0s", formatLyricSyncOffsetLabel(offsetMs))
    }

    @Test
    fun lyricsSyncOffsetStore_persistsAndClearsPerTrackKey() {
        assertEquals(0L, LyricsSyncOffsetStore.getOffsetMs("rk_42"))
        LyricsSyncOffsetStore.setOffsetMs("rk_42", 1_400L)
        assertEquals(1_400L, LyricsSyncOffsetStore.getOffsetMs("rk_42"))
        assertEquals(0L, LyricsSyncOffsetStore.getOffsetMs("rk_99"))

        LyricsSyncOffsetStore.setOffsetMs("rk_42", 0L)
        assertEquals(0L, LyricsSyncOffsetStore.getOffsetMs("rk_42"))
    }
}
