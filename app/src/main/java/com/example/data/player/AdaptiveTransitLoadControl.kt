package com.example.data.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator

/**
 * Adaptive LoadControl that dynamically toggles buffer parameters between Wi-Fi and Cellular/Transit modes:
 *
 * - Wi-Fi Mode:
 *   - bufferForPlaybackMs = 250ms (ultra-rapid zero-latency startup)
 *   - bufferForPlaybackAfterRebufferMs = 1,000ms
 *   - minBufferMs = 15,000ms (15s)
 *   - maxBufferMs = 60,000ms (60s)
 *   - backBufferDurationMs = 30,000ms (30s rewind)
 *
 * - Cellular / Transit Mode:
 *   - bufferForPlaybackMs = 500ms
 *   - bufferForPlaybackAfterRebufferMs = 2,000ms
 *   - minBufferMs = 35,000ms (35s deep buffer to absorb cell tower handovers and subway dead zones)
 *   - maxBufferMs = 120,000ms (120s deep buffer ceiling)
 *   - backBufferDurationMs = 20,000ms (20s)
 *
 * Allows pre-emptively flushing stale allocations on network interface handovers to prevent stalls.
 */
class AdaptiveTransitLoadControl(
    private val sharedAllocator: DefaultAllocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
) : LoadControl {

    companion object {
        private const val TAG = "AdaptiveTransitLoad"
        private const val WIFI_BACK_BUFFER_MS = 30_000
        private const val TRANSIT_BACK_BUFFER_MS = 20_000
        private const val SURVIVAL_BACK_BUFFER_MS = 20_000
        private const val RECOVERY_BACK_BUFFER_MS = 30_000
    }

    @Volatile
    private var isTransitMode: Boolean = false

    @Volatile
    private var isAggressiveRecoveryBuffering: Boolean = false

    @Volatile
    private var isUnstableSurvivalBuffering: Boolean = false

    @Volatile
    var lastObservedBufferedDurationMs: Long = 0L
        private set

    // All dynamic buffer profiles MUST share the same Allocator instance so ExoPlayer's
    // MediaPeriod sample queues, back-buffer accounting, and seek evictions stay 100% consistent
    // whenever network conditions switch profiles mid-song.
    private val wifiControl: LoadControl = DefaultLoadControl.Builder()
        .setAllocator(sharedAllocator)
        .setBufferDurationsMs(
            /* minBufferMs = */ 15_000,
            /* maxBufferMs = */ 60_000,
            /* bufferForPlaybackMs = */ 250,
            /* bufferForPlaybackAfterRebufferMs = */ 1_000
        )
        .setBackBuffer(
            /* backBufferDurationMs = */ WIFI_BACK_BUFFER_MS,
            /* retainBackBufferFromKeyframe = */ true
        )
        .build()

    private val transitControl: LoadControl = DefaultLoadControl.Builder()
        .setAllocator(sharedAllocator)
        .setBufferDurationsMs(
            /* minBufferMs = */ 35_000,
            /* maxBufferMs = */ 120_000,
            /* bufferForPlaybackMs = */ 500,
            /* bufferForPlaybackAfterRebufferMs = */ 2_000
        )
        .setBackBuffer(
            /* backBufferDurationMs = */ TRANSIT_BACK_BUFFER_MS,
            /* retainBackBufferFromKeyframe = */ true
        )
        .build()

    /**
     * Deep survival cushion activated when network stability drops (high jitter, weak signal, or
     * rebuffer stalls) so ExoPlayer stretches in-memory headroom (55s–180s) alongside multi-track
     * low-bitrate survival pre-caching.
     */
    private val unstableSurvivalControl: LoadControl = DefaultLoadControl.Builder()
        .setAllocator(sharedAllocator)
        .setBufferDurationsMs(
            /* minBufferMs = */ 55_000,
            /* maxBufferMs = */ 180_000,
            /* bufferForPlaybackMs = */ 400,
            /* bufferForPlaybackAfterRebufferMs = */ 1_500
        )
        .setBackBuffer(
            /* backBufferDurationMs = */ SURVIVAL_BACK_BUFFER_MS,
            /* retainBackBufferFromKeyframe = */ true
        )
        .build()

    /**
     * Ultra-deep opportunistic buffer activated when non-Wi-Fi signal has been mostly weak
     * and the device enters a good network window (90s min buffer, 240s max buffer) so ExoPlayer
     * downloads as much of the active stream as possible before the next dead zone.
     */
    private val aggressiveRecoveryControl: LoadControl = DefaultLoadControl.Builder()
        .setAllocator(sharedAllocator)
        .setBufferDurationsMs(
            /* minBufferMs = */ 90_000,
            /* maxBufferMs = */ 240_000,
            /* bufferForPlaybackMs = */ 250,
            /* bufferForPlaybackAfterRebufferMs = */ 1_000
        )
        .setBackBuffer(
            /* backBufferDurationMs = */ RECOVERY_BACK_BUFFER_MS,
            /* retainBackBufferFromKeyframe = */ true
        )
        .build()

    private val activeControl: LoadControl
        get() = when {
            isAggressiveRecoveryBuffering -> aggressiveRecoveryControl
            isUnstableSurvivalBuffering -> unstableSurvivalControl
            isTransitMode -> transitControl
            else -> wifiControl
        }

    fun setTransitMode(enabled: Boolean) {
        if (isTransitMode != enabled) {
            isTransitMode = enabled
            try {
                Log.i(TAG, "Adjusted LoadControl profile: isTransitMode=$enabled (target buffer ${if (enabled) "35s-120s" else "15s-60s"})")
            } catch (_: Throwable) {}
        }
    }

    fun isTransitMode(): Boolean = isTransitMode

    fun setAggressiveRecoveryBuffering(enabled: Boolean) {
        if (isAggressiveRecoveryBuffering != enabled) {
            isAggressiveRecoveryBuffering = enabled
            try {
                Log.i(
                    TAG,
                    "Adjusted LoadControl profile: isAggressiveRecoveryBuffering=$enabled (target buffer ${if (enabled) "90s-240s aggressive" else if (isTransitMode) "35s-120s" else "15s-60s"})"
                )
            } catch (_: Throwable) {}
        }
    }

    fun isAggressiveRecoveryBuffering(): Boolean = isAggressiveRecoveryBuffering

    fun setUnstableSurvivalBuffering(enabled: Boolean) {
        if (isUnstableSurvivalBuffering != enabled) {
            isUnstableSurvivalBuffering = enabled
            try {
                Log.i(TAG, "Adjusted LoadControl profile: isUnstableSurvivalBuffering=$enabled")
            } catch (_: Throwable) {}
        }
    }

    fun updateFromStability(snapshot: NetworkStabilitySnapshot, aggressiveRecovery: Boolean) {
        setTransitMode(snapshot.isCellularOrMetered)
        setAggressiveRecoveryBuffering(aggressiveRecovery)
        setUnstableSurvivalBuffering(snapshot.isSurvivalModeActive || snapshot.stabilityScore < 0.55f)
    }

    /**
     * Returns the active profile's configured ExoPlayer back-buffer duration in milliseconds
     * (e.g. 30,000ms on Wi-Fi / Aggressive Recovery, 20,000ms on Cellular Transit / Survival).
     */
    fun currentBackBufferDurationMs(): Long = when {
        isAggressiveRecoveryBuffering -> RECOVERY_BACK_BUFFER_MS.toLong()
        isUnstableSurvivalBuffering -> SURVIVAL_BACK_BUFFER_MS.toLong()
        isTransitMode -> TRANSIT_BACK_BUFFER_MS.toLong()
        else -> WIFI_BACK_BUFFER_MS.toLong()
    }

    /**
     * Pre-emptively trims unused allocations in memory to prevent memory bloat or stale segment stalls.
     */
    fun flushStaleBuffer() {
        try {
            sharedAllocator.trim()
            try {
                Log.d(TAG, "Flushed and trimmed shared allocator buffer allocations")
            } catch (_: Throwable) {}
        } catch (e: Exception) {
            try {
                Log.w(TAG, "Exception flushing stale buffer", e)
            } catch (_: Throwable) {}
        }
    }

    override fun getAllocator(): Allocator = sharedAllocator

    @Suppress("DEPRECATION")
    override fun onPrepared() {
        wifiControl.onPrepared()
        transitControl.onPrepared()
        unstableSurvivalControl.onPrepared()
        aggressiveRecoveryControl.onPrepared()
    }

    override fun onPrepared(playerId: PlayerId) {
        wifiControl.onPrepared(playerId)
        transitControl.onPrepared(playerId)
        unstableSurvivalControl.onPrepared(playerId)
        aggressiveRecoveryControl.onPrepared(playerId)
    }

    @Suppress("DEPRECATION")
    override fun onTracksSelected(
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        renderers: Array<Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        wifiControl.onTracksSelected(timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
        transitControl.onTracksSelected(timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
        unstableSurvivalControl.onTracksSelected(timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
        aggressiveRecoveryControl.onTracksSelected(timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
    }

    @Suppress("DEPRECATION")
    override fun onTracksSelected(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        renderers: Array<Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        wifiControl.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
        transitControl.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
        unstableSurvivalControl.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
        aggressiveRecoveryControl.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
    }

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        wifiControl.onTracksSelected(parameters, trackGroups, trackSelections)
        transitControl.onTracksSelected(parameters, trackGroups, trackSelections)
        unstableSurvivalControl.onTracksSelected(parameters, trackGroups, trackSelections)
        aggressiveRecoveryControl.onTracksSelected(parameters, trackGroups, trackSelections)
    }

    @Suppress("DEPRECATION")
    override fun onTracksSelected(
        renderers: Array<Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        wifiControl.onTracksSelected(renderers, trackGroups, trackSelections)
        transitControl.onTracksSelected(renderers, trackGroups, trackSelections)
        unstableSurvivalControl.onTracksSelected(renderers, trackGroups, trackSelections)
        aggressiveRecoveryControl.onTracksSelected(renderers, trackGroups, trackSelections)
    }

    @Suppress("DEPRECATION")
    override fun onStopped() {
        wifiControl.onStopped()
        transitControl.onStopped()
        unstableSurvivalControl.onStopped()
        aggressiveRecoveryControl.onStopped()
    }

    override fun onStopped(playerId: PlayerId) {
        wifiControl.onStopped(playerId)
        transitControl.onStopped(playerId)
        unstableSurvivalControl.onStopped(playerId)
        aggressiveRecoveryControl.onStopped(playerId)
    }

    @Suppress("DEPRECATION")
    override fun onReleased() {
        wifiControl.onReleased()
        transitControl.onReleased()
        unstableSurvivalControl.onReleased()
        aggressiveRecoveryControl.onReleased()
    }

    override fun onReleased(playerId: PlayerId) {
        wifiControl.onReleased(playerId)
        transitControl.onReleased(playerId)
        unstableSurvivalControl.onReleased(playerId)
        aggressiveRecoveryControl.onReleased(playerId)
    }

    @Suppress("DEPRECATION")
    override fun getBackBufferDurationUs(): Long = currentBackBufferDurationMs() * 1000L

    override fun getBackBufferDurationUs(playerId: PlayerId): Long = activeControl.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(): Boolean = activeControl.retainBackBufferFromKeyframe()

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
        activeControl.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        lastObservedBufferedDurationMs = (parameters.bufferedDurationUs / 1000L).coerceAtLeast(0L)
        return activeControl.shouldContinueLoading(parameters)
    }

    override fun shouldContinueLoading(playbackPositionUs: Long, bufferedDurationUs: Long, playbackSpeed: Float): Boolean {
        lastObservedBufferedDurationMs = (bufferedDurationUs / 1000L).coerceAtLeast(0L)
        return activeControl.shouldContinueLoading(playbackPositionUs, bufferedDurationUs, playbackSpeed)
    }

    override fun shouldContinuePreloading(timeline: Timeline, mediaPeriodId: MediaPeriodId, bufferedDurationUs: Long): Boolean =
        activeControl.shouldContinuePreloading(timeline, mediaPeriodId, bufferedDurationUs)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
        activeControl.shouldStartPlayback(parameters)

    override fun shouldStartPlayback(
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean = activeControl.shouldStartPlayback(
        timeline, mediaPeriodId, bufferedDurationUs, playbackSpeed, rebuffering, targetLiveOffsetUs
    )

    override fun shouldStartPlayback(
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean = activeControl.shouldStartPlayback(bufferedDurationUs, playbackSpeed, rebuffering, targetLiveOffsetUs)
}
