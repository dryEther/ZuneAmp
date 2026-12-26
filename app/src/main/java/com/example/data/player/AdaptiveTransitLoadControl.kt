package com.example.data.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator
import java.util.concurrent.ConcurrentHashMap

/**
 * Single-instance, memory-bounded adaptive LoadControl that dynamically adjusts buffer windows
 * across Wi-Fi, Cellular/Transit, Unstable Survival, and Aggressive Recovery profiles while
 * sharing ONE DefaultAllocator and strictly capping in-memory sample queue allocations so
 * Hi-Res FLAC streams never exhaust heap RAM or corrupt allocator state mid-song.
 */
class AdaptiveTransitLoadControl(
    private val sharedAllocator: DefaultAllocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
) : LoadControl {

    data class BufferProfile(
        val name: String,
        val minBufferMs: Long,
        val maxBufferMs: Long,
        val bufferForPlaybackMs: Long,
        val bufferForPlaybackAfterRebufferMs: Long,
        val backBufferMs: Long,
        val maxTargetBufferBytes: Int
    ) {
        val minBufferUs: Long get() = minBufferMs * 1000L
        val maxBufferUs: Long get() = maxBufferMs * 1000L
        val bufferForPlaybackUs: Long get() = bufferForPlaybackMs * 1000L
        val bufferForPlaybackAfterRebufferUs: Long get() = bufferForPlaybackAfterRebufferMs * 1000L
        val backBufferUs: Long get() = backBufferMs * 1000L
    }

    private data class PlayerLoadState(
        @Volatile var isLoading: Boolean = false,
        @Volatile var targetBufferBytes: Int = WIFI_TARGET_BUFFER_BYTES
    )

    companion object {
        private const val TAG = "AdaptiveTransitLoad"

        private const val WIFI_BACK_BUFFER_MS = 30_000L
        private const val TRANSIT_BACK_BUFFER_MS = 20_000L
        private const val SURVIVAL_BACK_BUFFER_MS = 20_000L
        private const val RECOVERY_BACK_BUFFER_MS = 30_000L

        const val WIFI_TARGET_BUFFER_BYTES = 12 * 1024 * 1024        // 12 MB cap on Wi-Fi
        const val TRANSIT_TARGET_BUFFER_BYTES = 16 * 1024 * 1024     // 16 MB cap on Cellular/Transit
        const val SURVIVAL_TARGET_BUFFER_BYTES = 20 * 1024 * 1024    // 20 MB cap on Survival
        const val RECOVERY_TARGET_BUFFER_BYTES = 20 * 1024 * 1024    // 20 MB cap on Aggressive Recovery

        private val WIFI_PROFILE = BufferProfile(
            name = "Wi-Fi",
            minBufferMs = 12_000L,
            maxBufferMs = 30_000L,
            bufferForPlaybackMs = 250L,
            bufferForPlaybackAfterRebufferMs = 1_000L,
            backBufferMs = WIFI_BACK_BUFFER_MS,
            maxTargetBufferBytes = WIFI_TARGET_BUFFER_BYTES
        )

        private val TRANSIT_PROFILE = BufferProfile(
            name = "Transit",
            minBufferMs = 20_000L,
            maxBufferMs = 50_000L,
            bufferForPlaybackMs = 500L,
            bufferForPlaybackAfterRebufferMs = 2_000L,
            backBufferMs = TRANSIT_BACK_BUFFER_MS,
            maxTargetBufferBytes = TRANSIT_TARGET_BUFFER_BYTES
        )

        private val UNSTABLE_SURVIVAL_PROFILE = BufferProfile(
            name = "Survival",
            minBufferMs = 28_000L,
            maxBufferMs = 70_000L,
            bufferForPlaybackMs = 400L,
            bufferForPlaybackAfterRebufferMs = 1_500L,
            backBufferMs = SURVIVAL_BACK_BUFFER_MS,
            maxTargetBufferBytes = SURVIVAL_TARGET_BUFFER_BYTES
        )

        private val AGGRESSIVE_RECOVERY_PROFILE = BufferProfile(
            name = "Recovery",
            minBufferMs = 35_000L,
            maxBufferMs = 90_000L,
            bufferForPlaybackMs = 250L,
            bufferForPlaybackAfterRebufferMs = 1_000L,
            backBufferMs = RECOVERY_BACK_BUFFER_MS,
            maxTargetBufferBytes = RECOVERY_TARGET_BUFFER_BYTES
        )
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

    private val loadingStates = ConcurrentHashMap<PlayerId, PlayerLoadState>()

    fun activeProfile(): BufferProfile = when {
        isAggressiveRecoveryBuffering -> AGGRESSIVE_RECOVERY_PROFILE
        isUnstableSurvivalBuffering -> UNSTABLE_SURVIVAL_PROFILE
        isTransitMode -> TRANSIT_PROFILE
        else -> WIFI_PROFILE
    }

    fun currentMaxTargetBufferBytes(): Int = activeProfile().maxTargetBufferBytes

    fun setTransitMode(enabled: Boolean) {
        if (isTransitMode != enabled) {
            isTransitMode = enabled
            updateAllocatorTargetSize()
            try {
                val p = activeProfile()
                Log.i(TAG, "Adjusted LoadControl profile: ${p.name} (${p.minBufferMs / 1000}s-${p.maxBufferMs / 1000}s, cap=${p.maxTargetBufferBytes / (1024 * 1024)}MB)")
            } catch (_: Throwable) {}
        }
    }

    fun isTransitMode(): Boolean = isTransitMode

    fun setAggressiveRecoveryBuffering(enabled: Boolean) {
        if (isAggressiveRecoveryBuffering != enabled) {
            isAggressiveRecoveryBuffering = enabled
            updateAllocatorTargetSize()
            try {
                val p = activeProfile()
                Log.i(TAG, "Adjusted LoadControl profile: ${p.name} (aggressiveRecovery=$enabled, ${p.minBufferMs / 1000}s-${p.maxBufferMs / 1000}s)")
            } catch (_: Throwable) {}
        }
    }

    fun isAggressiveRecoveryBuffering(): Boolean = isAggressiveRecoveryBuffering

    fun setUnstableSurvivalBuffering(enabled: Boolean) {
        if (isUnstableSurvivalBuffering != enabled) {
            isUnstableSurvivalBuffering = enabled
            updateAllocatorTargetSize()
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
     * (30,000ms on Wi-Fi / Aggressive Recovery, 20,000ms on Cellular Transit / Survival).
     */
    fun currentBackBufferDurationMs(): Long = activeProfile().backBufferMs

    /**
     * Trims unused allocator buffers safely when switching network interfaces or recovering from stalls.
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

    private fun getOrCreateState(playerId: PlayerId): PlayerLoadState {
        return loadingStates.getOrPut(playerId) {
            PlayerLoadState(
                isLoading = false,
                targetBufferBytes = activeProfile().maxTargetBufferBytes
            )
        }
    }

    private fun updateAllocatorTargetSize() {
        val profileCap = activeProfile().maxTargetBufferBytes
        var totalTarget = 0
        for (state in loadingStates.values) {
            state.targetBufferBytes = profileCap
            totalTarget += profileCap
        }
        val effectiveTarget = totalTarget.coerceAtLeast(profileCap).coerceAtMost(RECOVERY_TARGET_BUFFER_BYTES * 2)
        try {
            sharedAllocator.setTargetBufferSize(effectiveTarget)
        } catch (_: Throwable) {}
    }

    private fun removePlayerState(playerId: PlayerId, resetAllocatorIfEmpty: Boolean) {
        loadingStates.remove(playerId)
        if (loadingStates.isEmpty()) {
            if (resetAllocatorIfEmpty) {
                try {
                    sharedAllocator.reset()
                } catch (_: Throwable) {}
            } else {
                try {
                    sharedAllocator.trim()
                } catch (_: Throwable) {}
            }
        } else {
            updateAllocatorTargetSize()
        }
    }

    override fun getAllocator(): Allocator = sharedAllocator

    @Suppress("DEPRECATION")
    override fun onPrepared() {
        onPrepared(PlayerId.UNSET)
    }

    override fun onPrepared(playerId: PlayerId) {
        val state = getOrCreateState(playerId)
        state.isLoading = false
        state.targetBufferBytes = activeProfile().maxTargetBufferBytes
        updateAllocatorTargetSize()
    }

    @Suppress("DEPRECATION")
    override fun onTracksSelected(
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        renderers: Array<Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        onTracksSelected(PlayerId.UNSET, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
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
        val state = getOrCreateState(playerId)
        state.targetBufferBytes = activeProfile().maxTargetBufferBytes
        updateAllocatorTargetSize()
    }

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        val state = getOrCreateState(parameters.playerId)
        state.targetBufferBytes = activeProfile().maxTargetBufferBytes
        updateAllocatorTargetSize()
    }

    @Suppress("DEPRECATION")
    override fun onTracksSelected(
        renderers: Array<Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        val state = getOrCreateState(PlayerId.UNSET)
        state.targetBufferBytes = activeProfile().maxTargetBufferBytes
        updateAllocatorTargetSize()
    }

    @Suppress("DEPRECATION")
    override fun onStopped() {
        onStopped(PlayerId.UNSET)
    }

    override fun onStopped(playerId: PlayerId) {
        removePlayerState(playerId, resetAllocatorIfEmpty = false)
    }

    @Suppress("DEPRECATION")
    override fun onReleased() {
        onReleased(PlayerId.UNSET)
    }

    override fun onReleased(playerId: PlayerId) {
        removePlayerState(playerId, resetAllocatorIfEmpty = true)
    }

    @Suppress("DEPRECATION")
    override fun getBackBufferDurationUs(): Long = activeProfile().backBufferUs

    override fun getBackBufferDurationUs(playerId: PlayerId): Long = activeProfile().backBufferUs

    @Suppress("DEPRECATION")
    override fun retainBackBufferFromKeyframe(): Boolean = true

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = true

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        return evaluateShouldContinueLoading(
            playerId = parameters.playerId,
            bufferedDurationUs = parameters.bufferedDurationUs,
            playbackSpeed = parameters.playbackSpeed
        )
    }

    @Suppress("DEPRECATION")
    override fun shouldContinueLoading(
        playbackPositionUs: Long,
        bufferedDurationUs: Long,
        playbackSpeed: Float
    ): Boolean {
        return evaluateShouldContinueLoading(
            playerId = PlayerId.UNSET,
            bufferedDurationUs = bufferedDurationUs,
            playbackSpeed = playbackSpeed
        )
    }

    private fun evaluateShouldContinueLoading(
        playerId: PlayerId,
        bufferedDurationUs: Long,
        playbackSpeed: Float
    ): Boolean {
        lastObservedBufferedDurationMs = (bufferedDurationUs / 1000L).coerceAtLeast(0L)
        val profile = activeProfile()
        val state = getOrCreateState(playerId)

        // Hard memory cap: prevent OOM regardless of stream bitrate (e.g., 24-bit/192kHz FLAC)
        val totalBytesAllocated = sharedAllocator.totalBytesAllocated
        val targetBufferSizeReached = totalBytesAllocated >= profile.maxTargetBufferBytes

        var minBufferUs = profile.minBufferUs
        if (playbackSpeed > 1f) {
            minBufferUs = minOf((minBufferUs * playbackSpeed).toLong(), profile.maxBufferUs)
        }

        if (targetBufferSizeReached) {
            state.isLoading = false
        } else if (bufferedDurationUs < minBufferUs) {
            state.isLoading = true
        } else if (bufferedDurationUs >= profile.maxBufferUs) {
            state.isLoading = false
        }
        return state.isLoading
    }

    override fun shouldContinuePreloading(
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        bufferedDurationUs: Long
    ): Boolean {
        val profile = activeProfile()
        return bufferedDurationUs < profile.minBufferUs &&
            sharedAllocator.totalBytesAllocated < profile.maxTargetBufferBytes
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        return evaluateShouldStartPlayback(
            bufferedDurationUs = parameters.bufferedDurationUs,
            playbackSpeed = parameters.playbackSpeed,
            rebuffering = parameters.rebuffering,
            targetLiveOffsetUs = parameters.targetLiveOffsetUs
        )
    }

    @Suppress("DEPRECATION")
    override fun shouldStartPlayback(
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean {
        return evaluateShouldStartPlayback(
            bufferedDurationUs = bufferedDurationUs,
            playbackSpeed = playbackSpeed,
            rebuffering = rebuffering,
            targetLiveOffsetUs = targetLiveOffsetUs
        )
    }

    @Suppress("DEPRECATION")
    override fun shouldStartPlayback(
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean {
        return evaluateShouldStartPlayback(
            bufferedDurationUs = bufferedDurationUs,
            playbackSpeed = playbackSpeed,
            rebuffering = rebuffering,
            targetLiveOffsetUs = targetLiveOffsetUs
        )
    }

    private fun evaluateShouldStartPlayback(
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean {
        val profile = activeProfile()
        val effectiveBufferedUs = if (playbackSpeed > 0f && playbackSpeed != 1f) {
            (bufferedDurationUs / playbackSpeed).toLong()
        } else {
            bufferedDurationUs
        }
        var minStartUs = if (rebuffering) {
            profile.bufferForPlaybackAfterRebufferUs
        } else {
            profile.bufferForPlaybackUs
        }
        if (targetLiveOffsetUs != C.TIME_UNSET) {
            minStartUs = minOf(targetLiveOffsetUs / 2L, minStartUs)
        }
        return minStartUs <= 0L ||
            effectiveBufferedUs >= minStartUs ||
            sharedAllocator.totalBytesAllocated >= profile.maxTargetBufferBytes
    }
}
