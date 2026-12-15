package com.example.data.player

import android.content.Context
import android.net.Uri
import android.util.Log
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.example.model.AbrTransitionPhase
import com.example.model.AbrTransitionState
import com.example.model.AudioQualityTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * YouTube-style Dual-Deck Seamless ABR Handoff Coordinator.
 *
 * Pre-buffers an upgraded (or protectively downgraded) audio quality tier on a silent standby
 * [ExoPlayer] targeting `targetPosMs = currentPosMs + leadTimeMs`, verifies healthy buffer headroom
 * (`>= 3.5s`), aligns the playback clock cleanly, and executes an imperceptible ~150ms equal-power
 * cosine crossfade (`cos(θ)` outgoing / `sin(θ)` incoming) before atomically promoting the standby
 * player into the primary playback slot.
 *
 * If anything fails (slow server, track change, user seek, pause, or timeout), the standby deck is
 * silently discarded and active audio continues completely untouched.
 */
class SeamlessAbrHandoffCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val mediaSourceFactory: DefaultMediaSourceFactory,
    private val parametricEqDspController: ParametricEqDspController? = null
) {
    companion object {
        private const val TAG = "SeamlessAbrHandoff"
        private const val STANDBY_LEAD_TIME_MS = 5_000L
        private const val STANDBY_MIN_BUFFER_READY_MS = 3_200L
        private const val STANDBY_PREPARE_TIMEOUT_MS = 7_500L
        private const val CROSSFADE_STEPS = 10
        private const val CROSSFADE_STEP_MS = 16L // 160ms smooth equal-power cosine handoff
        private const val CODEC_PRESSURE_COOLDOWN_MS = 60_000L
    }

    @Volatile
    private var handoffJob: Job? = null

    @Volatile
    private var standbyPlayer: ExoPlayer? = null

    @Volatile
    private var codecPressureCooldownUntilMs: Long = 0L

    @Volatile
    var isHandoffInProgress: Boolean = false
        private set

    @Volatile
    var isCrossfadingNow: Boolean = false
        private set

    /**
     * Suppresses dual-deck standby creation temporarily when the OS MediaResourceManager
     * reclaims a MediaCodec or rejects a secondary decoder, protecting primary playback.
     */
    fun recordCodecPressureCooldown(nowMs: Long = android.os.SystemClock.elapsedRealtime()) {
        codecPressureCooldownUntilMs = maxOf(codecPressureCooldownUntilMs, nowMs + CODEC_PRESSURE_COOLDOWN_MS)
    }

    fun isInCodecPressureCooldown(nowMs: Long = android.os.SystemClock.elapsedRealtime()): Boolean {
        return nowMs < codecPressureCooldownUntilMs
    }

    /**
     * Cancels any in-flight standby pre-buffer and releases the standby deck immediately.
     * Safe to invoke on track changes, manual seeks, pause, or manager teardown.
     */
    fun cancel(onResetTransitionState: (() -> Unit)? = null) {
        handoffJob?.cancel()
        handoffJob = null
        isHandoffInProgress = false
        isCrossfadingNow = false
        releaseStandbyPlayerOnly()
        onResetTransitionState?.invoke()
    }

    private fun releaseStandbyPlayerOnly() {
        val player = standbyPlayer
        standbyPlayer = null
        if (player != null) {
            try {
                player.stop()
                player.release()
            } catch (_: Exception) {}
        }
    }

    /**
     * Initiates a YouTube-style seamless mid-song quality switch onto [targetTier].
     *
     * @param ratingKey Track identifier for verification against track changes.
     * @param targetTier Target [AudioQualityTier] to switch into.
     * @param isUpgrade True if stepping up quality, false if protective step-down.
     * @param resolveTargetStreamUrl Builds `(streamUri, transcodeOffsetMs, rawResolvedUrl)` for the exact target timestamp.
     * @param getPrimaryPlayer Returns the currently active [ExoPlayer].
     * @param getPrimaryPositionMs Returns the absolute track playback position in ms (including any transcode offset).
     * @param isStillValidForHandoff Returns true while the same track is actively playing without Bit-Perfect or manual seek interference.
     * @param getTargetVolume Returns the active playback gain (1.0f normally, 0.2f when ducked).
     * @param onTransitionStateChanged Emits subtle UI badge animation states.
     * @param onPromoteStandbyPlayer Atomically promotes the standby player as the active deck & releases the old deck.
     * @param onHandoffAborted Invoked if standby timed out or errored so ABR controller can back off gracefully.
     */
    fun startHandoff(
        ratingKey: String,
        targetTier: AudioQualityTier,
        isUpgrade: Boolean,
        resolveTargetStreamUrl: suspend (targetPositionMs: Long) -> Triple<Uri, Long, String>?,
        getPrimaryPlayer: () -> ExoPlayer?,
        getPrimaryPositionMs: () -> Long,
        isStillValidForHandoff: () -> Boolean,
        getTargetVolume: () -> Float,
        onTransitionStateChanged: (AbrTransitionState) -> Unit,
        onPromoteStandbyPlayer: (
            newPlayer: ExoPlayer,
            oldPlayer: ExoPlayer,
            newTier: AudioQualityTier,
            newTranscodeOffsetMs: Long,
            newResolvedUrl: String
        ) -> Unit,
        onHandoffAborted: () -> Unit
    ) {
        if (isHandoffInProgress) return
        if (isInCodecPressureCooldown()) {
            Log.i(TAG, "Deferring dual-deck ABR handoff during MediaCodec pressure cooldown")
            onHandoffAborted()
            return
        }
        isHandoffInProgress = true

        handoffJob = scope.launch {
            var localStandby: ExoPlayer? = null
            var promoted = false
            try {
                if (!isStillValidForHandoff()) {
                    onHandoffAborted()
                    return@launch
                }

                val initialPosMs = getPrimaryPositionMs().coerceAtLeast(0L)
                // Snap target timestamp up to a clean whole-second boundary ~5s ahead so Plex ?offset= aligns accurately
                val rawTargetMs = initialPosMs + STANDBY_LEAD_TIME_MS
                val snappedTargetSec = (rawTargetMs / 1000L).coerceAtLeast(1L)
                val targetPosMs = snappedTargetSec * 1000L

                onTransitionStateChanged(
                    AbrTransitionState(
                        phase = if (isUpgrade) AbrTransitionPhase.PREPARING_UPGRADE else AbrTransitionPhase.STEPPING_DOWN,
                        targetTier = targetTier
                    )
                )

                val resolved = resolveTargetStreamUrl(targetPosMs)
                if (resolved == null || !isActive || !isStillValidForHandoff()) {
                    onHandoffAborted()
                    return@launch
                }
                val (streamUri, standbyTranscodeOffsetMs, rawResolvedUrl) = resolved

                // Build a lightweight standby ExoPlayer that shares OkHttp pooling & buffers silently
                val standbyLoadControl = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs = */ 12_000,
                        /* maxBufferMs = */ 45_000,
                        /* bufferForPlaybackMs = */ 250,
                        /* bufferForPlaybackAfterRebufferMs = */ 1_000
                    )
                    .setBackBuffer(15_000, true)
                    .build()

                val audioAttributes = AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build()

                val renderersFactory = parametricEqDspController?.createRenderersFactory(context)
                    ?: createAudioOnlyRenderersFactory(context)
                val created = ExoPlayer.Builder(context, renderersFactory)
                    .setMediaSourceFactory(mediaSourceFactory)
                    .setLoadControl(standbyLoadControl)
                    .setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                    .setWakeMode(C.WAKE_MODE_NETWORK)
                    .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
                    .build()
                localStandby = created
                standbyPlayer = created

                var standbyError = false
                created.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        standbyError = true
                        val action = MediaCodecRecoveryPolicy.classify(error)
                        if (action != MediaCodecRecoveryPolicy.RecoveryAction.STANDARD_STREAM_FALLBACK) {
                            recordCodecPressureCooldown()
                        }
                        Log.w(TAG, "Standby ABR deck failed for $targetTier: ${error.errorCodeName} (action=$action)")
                    }
                })

                val mediaItem = MediaItem.Builder()
                    .setMediaId(ratingKey)
                    .setUri(streamUri)
                    .build()

                created.volume = 0f
                created.playWhenReady = false
                if (standbyTranscodeOffsetMs == 0L && targetPosMs > 0L) {
                    // Direct Play / Original HTTP Range stream: seek directly to exact targetPosMs
                    created.setMediaItem(mediaItem, targetPosMs)
                } else {
                    // Live Plex Universal Transcode with ?offset=<snappedTargetSec>: starts at targetPosMs
                    created.setMediaItem(mediaItem)
                }
                created.prepare()

                // Phase 1: Wait until standby reaches STATE_READY with >= 3.2s buffered ahead (bounded timeout)
                val waitStartMs = android.os.SystemClock.elapsedRealtime()
                var standbyReadyWithHeadroom = false
                while (isActive && !standbyError && isStillValidForHandoff()) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - waitStartMs
                    if (elapsed > STANDBY_PREPARE_TIMEOUT_MS) {
                        Log.w(TAG, "Standby ABR prepare timed out after ${elapsed}ms for $targetTier; keeping primary stream")
                        break
                    }
                    val state = created.playbackState
                    val bufferedAhead = created.totalBufferedDuration.coerceAtLeast(0L)
                    if (state == Player.STATE_READY && bufferedAhead >= STANDBY_MIN_BUFFER_READY_MS) {
                        standbyReadyWithHeadroom = true
                        break
                    }
                    // If Direct Play file finished buffering the entire remaining track quickly (< 3.2s left), also allow
                    if (state == Player.STATE_READY && bufferedAhead >= 1_500L && elapsed >= 1_500L) {
                        standbyReadyWithHeadroom = true
                        break
                    }
                    delay(80L)
                }

                if (!standbyReadyWithHeadroom || standbyError || !isActive || !isStillValidForHandoff()) {
                    onHandoffAborted()
                    return@launch
                }

                // Phase 2: Clock alignment — wait until primary reaches targetPosMs (or resync if Direct Play)
                var currentPrimaryPos = getPrimaryPositionMs()
                if (currentPrimaryPos > targetPosMs + 350L) {
                    if (standbyTranscodeOffsetMs == 0L) {
                        // Direct Play is natively seekable: align standby slightly ahead of current cursor
                        val adjustedTarget = currentPrimaryPos + 600L
                        created.seekTo(adjustedTarget)
                        var settleWait = 0
                        while (isActive && settleWait < 20 && created.playbackState != Player.STATE_READY) {
                            delay(50L)
                            settleWait++
                        }
                        while (isActive && isStillValidForHandoff() && getPrimaryPositionMs() < adjustedTarget - 45L) {
                            delay(20L)
                        }
                    } else {
                        // Offset transcode missed its window; abort cleanly without disturbing audio
                        Log.i(TAG, "Primary passed offset transcode target (${currentPrimaryPos}ms > ${targetPosMs}ms); deferring upgrade")
                        onHandoffAborted()
                        return@launch
                    }
                } else {
                    while (isActive && isStillValidForHandoff()) {
                        currentPrimaryPos = getPrimaryPositionMs()
                        val remainingToTarget = targetPosMs - currentPrimaryPos
                        if (remainingToTarget <= 35L) break
                        delay(if (remainingToTarget > 200L) 60L else 18L)
                    }
                }

                val primaryPlayer = getPrimaryPlayer()
                if (primaryPlayer == null || !isActive || !isStillValidForHandoff() || standbyError) {
                    onHandoffAborted()
                    return@launch
                }

                // Phase 3: Imperceptible ~160ms Equal-Power Cosine Crossfade
                isCrossfadingNow = true
                onTransitionStateChanged(
                    AbrTransitionState(
                        phase = if (isUpgrade) AbrTransitionPhase.CROSSFADING_UP else AbrTransitionPhase.STEPPING_DOWN,
                        targetTier = targetTier
                    )
                )

                val baseGain = getTargetVolume().coerceIn(0.1f, 1.0f)
                created.volume = 0f
                created.playWhenReady = true
                created.play()

                for (step in 1..CROSSFADE_STEPS) {
                    if (!isActive) break
                    val t = step.toFloat() / CROSSFADE_STEPS.toFloat()
                    val theta = t * (PI.toFloat() * 0.5f)
                    val outGain = (cos(theta) * baseGain).coerceIn(0f, 1f)
                    val inGain = (sin(theta) * baseGain).coerceIn(0f, 1f)
                    try {
                        primaryPlayer.volume = outGain
                        created.volume = inGain
                    } catch (_: Exception) {}
                    delay(CROSSFADE_STEP_MS)
                }

                if (!isActive) {
                    try { primaryPlayer.volume = baseGain } catch (_: Exception) {}
                    onHandoffAborted()
                    return@launch
                }

                // Phase 4: Atomic promotion — transfer ownership of standby player to MusicPlayerManager
                created.volume = baseGain
                standbyPlayer = null // Ownership transferred so finally block doesn't release the active deck!
                promoted = true
                isCrossfadingNow = false

                onPromoteStandbyPlayer(
                    created,
                    primaryPlayer,
                    targetTier,
                    standbyTranscodeOffsetMs,
                    rawResolvedUrl
                )
                Log.i(TAG, "Seamless ABR handoff completed -> $targetTier at ~${getPrimaryPositionMs()}ms")
            } catch (e: Exception) {
                Log.w(TAG, "Seamless ABR handoff aborted safely: ${e.message}")
                if (!promoted) {
                    onHandoffAborted()
                }
            } finally {
                isCrossfadingNow = false
                isHandoffInProgress = false
                if (!promoted) {
                    try {
                        localStandby?.stop()
                        localStandby?.release()
                    } catch (_: Exception) {}
                    if (standbyPlayer === localStandby) {
                        standbyPlayer = null
                    }
                }
                onTransitionStateChanged(AbrTransitionState(phase = AbrTransitionPhase.IDLE, targetTier = null))
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun createAudioOnlyRenderersFactory(context: Context): DefaultRenderersFactory {
        return object : DefaultRenderersFactory(context) {
            override fun buildVideoRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: Handler,
                eventListener: VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: ArrayList<Renderer>
            ) {
                // Audio-only standby deck
            }

            override fun buildCameraMotionRenderers(
                context: Context,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>
            ) {
                // Audio-only standby deck
            }
        }.setEnableDecoderFallback(true)
    }
}
