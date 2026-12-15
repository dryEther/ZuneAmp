package com.example.data.player

import android.media.MediaCodec
import androidx.media3.common.PlaybackException

/**
 * Pure classification helpers for Android MediaCodec resource-reclamation and decoder errors
 * (e.g. `E/MediaCodec: Released by resource manager` / `ERROR_CODE_DECODING_RESOURCES_RECLAIMED`).
 */
object MediaCodecRecoveryPolicy {

    enum class RecoveryAction {
        /** Non-codec/sink error (e.g. HTTP/network/source error) — handle via normal stream fallback. */
        STANDARD_STREAM_FALLBACK,
        /** System MediaResourceManager reclaimed an active MediaCodec — release decks, cool down dual-deck ABR, and rebuild player. */
        REBUILD_AFTER_CODEC_RECLAIM,
        /** Decoder or AudioTrack failed fatally — rebuild player and fall back to a safer codec/stream if needed. */
        REBUILD_AND_FALLBACK
    }

    /**
     * Classifies a Media3 [PlaybackException] into the exact player recovery strategy needed.
     */
    fun classify(error: PlaybackException): RecoveryAction {
        val causeMessage = collectCauseMessages(error)
        val hasReclaimedCause = hasCodecReclaimedCause(error, causeMessage)
        return classifyRaw(
            errorCode = error.errorCode,
            hasReclaimedCause = hasReclaimedCause,
            hasCodecExceptionCause = hasMediaCodecExceptionCause(error)
        )
    }

    /**
     * Pure-JVM testable decision function decoupled from Android [PlaybackException] construction.
     */
    fun classifyRaw(
        errorCode: Int,
        hasReclaimedCause: Boolean = false,
        hasCodecExceptionCause: Boolean = false
    ): RecoveryAction {
        if (errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED || hasReclaimedCause) {
            return RecoveryAction.REBUILD_AFTER_CODEC_RECLAIM
        }
        val isDecoderOrSinkFailure = errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
            hasCodecExceptionCause
        return if (isDecoderOrSinkFailure) {
            RecoveryAction.REBUILD_AND_FALLBACK
        } else {
            RecoveryAction.STANDARD_STREAM_FALLBACK
        }
    }

    /**
     * Checks whether a combined error message indicates Android `MediaResourceManager` reclamation.
     */
    fun isReclaimedMessage(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        val lower = message.lowercase()
        return lower.contains("released by resource manager") ||
            lower.contains("error_reclaimed") ||
            lower.contains("resources_reclaimed") ||
            lower.contains("codec reclaimed") ||
            lower.contains("resource manager")
    }

    private fun hasCodecReclaimedCause(root: Throwable, combinedMessages: String): Boolean {
        if (isReclaimedMessage(combinedMessages)) return true
        var cur: Throwable? = root
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is MediaCodec.CodecException &&
                cur.errorCode == MediaCodec.CodecException.ERROR_RECLAIMED
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun hasMediaCodecExceptionCause(root: Throwable): Boolean {
        var cur: Throwable? = root
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is MediaCodec.CodecException) return true
            val className = cur.javaClass.name
            if (className.contains("MediaCodec", ignoreCase = true) ||
                className.contains("Decoder", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun collectCauseMessages(root: Throwable): String {
        val sb = StringBuilder()
        var cur: Throwable? = root
        var depth = 0
        while (cur != null && depth < 8) {
            val msg = cur.message
            if (!msg.isNullOrBlank()) {
                if (sb.isNotEmpty()) sb.append(" | ")
                sb.append(msg)
            }
            cur = cur.cause
            depth++
        }
        return sb.toString()
    }
}
