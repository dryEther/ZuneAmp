package com.example

import androidx.media3.common.C
import com.example.data.player.AdaptiveTransitLoadControl
import com.example.data.player.MusicPlayerManager
import com.example.data.player.MusicPlayerManager.Companion.SeekAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ExoPlayerSeekStrategyTest {

    private val oggTranscodeUrl =
        "https://plex.example.com/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F101&maxAudioBitrate=192"
    private val directPlayTranscodeEndpointUrl =
        "https://plex.example.com/music/:/transcode/universal/start?path=%2Flibrary%2Fmetadata%2F101&directPlay=1&audioCodec=flac"
    private val directPartUrl =
        "https://plex.example.com/library/parts/9988/1700000000/file.flac?X-Plex-Token=abc"

    @Test
    fun localCachedFile_alwaysSeeksInMemoryIgnoringTranscodeOffset() {
        val action = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 142_500L,
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = true,
            transcodeSeekOffsetMs = 60_000L,
            currentLocalPositionMs = 20_000L,
            bufferedLocalPositionMs = 50_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 240_000L,
            playerSeekable = true
        )

        assertEquals(SeekAction.InMemorySeek(playerTargetMs = 142_500L), action)
    }

    @Test
    fun directPartStream_seekableUsesInMemorySeek_unseekableReloadsAtTarget() {
        val seekableAction = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 185_000L,
            activeUrl = directPartUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 0L,
            currentLocalPositionMs = 10_000L,
            bufferedLocalPositionMs = 45_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 240_000L,
            playerSeekable = true
        )
        assertEquals(SeekAction.InMemorySeek(playerTargetMs = 185_000L), seekableAction)

        val unseekableAction = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 185_000L,
            activeUrl = directPartUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 0L,
            currentLocalPositionMs = 10_000L,
            bufferedLocalPositionMs = 45_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = C.TIME_UNSET,
            playerSeekable = false
        )
        assertEquals(SeekAction.ReloadDirectAtPosition(targetPositionMs = 185_000L), unseekableAction)
    }

    @Test
    fun plexTranscode_insideLiveRamWindow_subtractsTranscodeOffsetForInMemorySeek() {
        // Playing an offset=60s stream, currently at 1:10 (local 10s), buffered up to 1:45 (local 45s)
        val action = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 85_000L, // 1:25 (inside 1:00..1:44.5)
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 60_000L,
            currentLocalPositionMs = 10_000L,
            bufferedLocalPositionMs = 45_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 180_000L,
            playerSeekable = true
        )

        assertEquals(SeekAction.InMemorySeek(playerTargetMs = 25_000L), action)
    }

    @Test
    fun plexTranscode_backwardIntoEvictedBackBuffer_reRequestsSegmentFromPlex() {
        // Playing from 0:00 on cellular (20s back-buffer), currently at 0:55, buffered to 1:35.
        // Samples before ~0:36.5 have been evicted from ExoPlayer RAM!
        val evictedSeek = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 15_000L,
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 0L,
            currentLocalPositionMs = 55_000L,
            bufferedLocalPositionMs = 95_000L,
            backBufferDurationMs = 20_000L,
            playerDurationMs = 240_000L,
            playerSeekable = true
        )
        assertEquals(
            SeekAction.ReloadTranscodeWithOffset(offsetSeconds = 15L, targetPositionMs = 15_000L),
            evictedSeek
        )

        // Meanwhile seeking to 0:45 is STILL inside the retained 20s back-buffer (0:36.5..1:34.5)
        val retainedSeek = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 45_000L,
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 0L,
            currentLocalPositionMs = 55_000L,
            bufferedLocalPositionMs = 95_000L,
            backBufferDurationMs = 20_000L,
            playerDurationMs = 240_000L,
            playerSeekable = true
        )
        assertEquals(SeekAction.InMemorySeek(playerTargetMs = 45_000L), retainedSeek)
    }

    @Test
    fun plexTranscode_earlierThanCurrentOffsetOrPastForwardBuffer_reRequestsOffsetFromPlex() {
        // Seek backward before offset=60s (e.g. after ABR upgrade or earlier seek)
        val beforeOffset = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 42_000L,
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 60_000L,
            currentLocalPositionMs = 8_000L,
            bufferedLocalPositionMs = 40_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 180_000L,
            playerSeekable = true
        )
        assertEquals(
            SeekAction.ReloadTranscodeWithOffset(offsetSeconds = 42L, targetPositionMs = 42_000L),
            beforeOffset
        )

        // Seek forward past buffered head (offset 60s + buffered 40s = 100s)
        val pastForwardBuffer = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 155_000L,
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 60_000L,
            currentLocalPositionMs = 8_000L,
            bufferedLocalPositionMs = 40_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 180_000L,
            playerSeekable = true
        )
        assertEquals(
            SeekAction.ReloadTranscodeWithOffset(offsetSeconds = 155L, targetPositionMs = 155_000L),
            pastForwardBuffer
        )
    }

    @Test
    fun plexUniversalTranscodeWithDirectPlayFlag_outsideBufferStillReloadsWithOffset() {
        // /music/:/transcode/universal/start?...&directPlay=1 is still Plex's transcoder endpoint
        // and must use &offset=<sec> when scrubbing beyond ExoPlayer's in-memory buffer.
        val action = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 180_000L,
            activeUrl = directPlayTranscodeEndpointUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 0L,
            currentLocalPositionMs = 10_000L,
            bufferedLocalPositionMs = 35_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 240_000L,
            playerSeekable = true
        )

        assertEquals(
            SeekAction.ReloadTranscodeWithOffset(offsetSeconds = 180L, targetPositionMs = 180_000L),
            action
        )
    }

    @Test
    fun plexTranscode_seekToZeroWithinBackBufferVsEvicted() {
        val withinBackBuffer = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 0L,
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 0L,
            currentLocalPositionMs = 12_000L,
            bufferedLocalPositionMs = 45_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 240_000L,
            playerSeekable = true
        )
        assertEquals(SeekAction.InMemorySeek(playerTargetMs = 0L), withinBackBuffer)

        val evictedZero = MusicPlayerManager.resolveSeekAction(
            targetPositionMs = 0L,
            activeUrl = oggTranscodeUrl,
            isPlayingLocalFile = false,
            transcodeSeekOffsetMs = 0L,
            currentLocalPositionMs = 60_000L,
            bufferedLocalPositionMs = 100_000L,
            backBufferDurationMs = 30_000L,
            playerDurationMs = 240_000L,
            playerSeekable = true
        )
        assertEquals(
            SeekAction.ReloadTranscodeWithOffset(offsetSeconds = 0L, targetPositionMs = 0L),
            evictedZero
        )
    }

    @Test
    fun effectiveTrackDuration_preservesFullTimelineAcrossOffsetTranscodeSeeks() {
        // Track is 4:00 (240s). User scrubbed to 1:00 (offset=60s), so Plex stream duration is 3:00 (180s).
        // Total duration must stay 240s (not shrink to 180s!).
        val durWithMetadata = MusicPlayerManager.resolveEffectiveTrackDurationMs(
            playerDurationMs = 180_000L,
            trackDurationMs = 240_000L,
            transcodeSeekOffsetMs = 60_000L
        )
        assertEquals(240_000L, durWithMetadata)

        // When track metadata duration is missing, implied total is playerDur + offset.
        val durWithoutMetadata = MusicPlayerManager.resolveEffectiveTrackDurationMs(
            playerDurationMs = 180_000L,
            trackDurationMs = 0L,
            transcodeSeekOffsetMs = 60_000L
        )
        assertEquals(240_000L, durWithoutMetadata)
    }

    @Test
    fun effectiveTrackDuration_doesNotInflateWhenFullStreamServedDespiteOffset() {
        // 5-minute song (300s) resumed from video at 2:00 (120s), but server served full 5:00 file from 0:00.
        // Must detect full-stream mismatch and keep duration at 5:00 (300s), NEVER 7:00 (420s).
        org.junit.Assert.assertTrue(
            MusicPlayerManager.isFullStreamServedDespiteTranscodeOffset(
                playerDurationMs = 300_000L,
                trackDurationMs = 300_000L,
                transcodeSeekOffsetMs = 120_000L
            )
        )
        val resolvedFullStreamDur = MusicPlayerManager.resolveEffectiveTrackDurationMs(
            playerDurationMs = 300_000L,
            trackDurationMs = 300_000L,
            transcodeSeekOffsetMs = 120_000L
        )
        assertEquals(300_000L, resolvedFullStreamDur)

        // Genuine offset transcode tail (3:00 remaining for a 5:00 track at 2:00 offset) is NOT flagged.
        org.junit.Assert.assertFalse(
            MusicPlayerManager.isFullStreamServedDespiteTranscodeOffset(
                playerDurationMs = 180_000L,
                trackDurationMs = 300_000L,
                transcodeSeekOffsetMs = 120_000L
            )
        )
        assertEquals(
            300_000L,
            MusicPlayerManager.resolveEffectiveTrackDurationMs(
                playerDurationMs = 180_000L,
                trackDurationMs = 300_000L,
                transcodeSeekOffsetMs = 120_000L
            )
        )
    }

    @Test
    fun adaptiveTransitLoadControl_sharesSingleAllocatorAndReportsProfileBackBuffers() {
        val loadControl = AdaptiveTransitLoadControl()
        val wifiAllocator = loadControl.allocator
        assertEquals(30_000L, loadControl.currentBackBufferDurationMs())

        loadControl.setTransitMode(true)
        assertSame(wifiAllocator, loadControl.allocator)
        assertEquals(20_000L, loadControl.currentBackBufferDurationMs())

        loadControl.setUnstableSurvivalBuffering(true)
        assertSame(wifiAllocator, loadControl.allocator)
        assertEquals(20_000L, loadControl.currentBackBufferDurationMs())

        loadControl.setAggressiveRecoveryBuffering(true)
        assertSame(wifiAllocator, loadControl.allocator)
        assertEquals(30_000L, loadControl.currentBackBufferDurationMs())
    }
}
