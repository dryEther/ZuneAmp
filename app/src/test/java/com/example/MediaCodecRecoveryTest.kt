package com.example

import androidx.media3.common.PlaybackException
import com.example.data.player.MediaCodecRecoveryPolicy
import com.example.data.player.MediaCodecRecoveryPolicy.RecoveryAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCodecRecoveryTest {

    @Test
    fun classifyRaw_detectsResourceManagerReclamation() {
        assertEquals(
            RecoveryAction.REBUILD_AFTER_CODEC_RECLAIM,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
            )
        )
        assertEquals(
            RecoveryAction.REBUILD_AFTER_CODEC_RECLAIM,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_DECODING_FAILED,
                hasReclaimedCause = true
            )
        )
    }

    @Test
    fun classifyRaw_detectsDecoderAndAudioTrackFailuresForRebuild() {
        assertEquals(
            RecoveryAction.REBUILD_AND_FALLBACK,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
            )
        )
        assertEquals(
            RecoveryAction.REBUILD_AND_FALLBACK,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_DECODING_FAILED
            )
        )
        assertEquals(
            RecoveryAction.REBUILD_AND_FALLBACK,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
            )
        )
        assertEquals(
            RecoveryAction.REBUILD_AND_FALLBACK,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_UNSPECIFIED,
                hasCodecExceptionCause = true
            )
        )
    }

    @Test
    fun classifyRaw_keepsNetworkErrorsOnStandardStreamFallback() {
        assertEquals(
            RecoveryAction.STANDARD_STREAM_FALLBACK,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
            )
        )
        assertEquals(
            RecoveryAction.STANDARD_STREAM_FALLBACK,
            MediaCodecRecoveryPolicy.classifyRaw(
                errorCode = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
            )
        )
    }

    @Test
    fun isReclaimedMessage_matchesAndroidMediaCodecResourceManagerLogs() {
        assertTrue(MediaCodecRecoveryPolicy.isReclaimedMessage("MediaCodec: Released by resource manager"))
        assertTrue(MediaCodecRecoveryPolicy.isReclaimedMessage("android.media.MediaCodec\$CodecException: Error 0x44c (ERROR_RECLAIMED)"))
        assertFalse(MediaCodecRecoveryPolicy.isReclaimedMessage("SocketTimeoutException: timeout"))
        assertFalse(MediaCodecRecoveryPolicy.isReclaimedMessage(null))
    }
}
