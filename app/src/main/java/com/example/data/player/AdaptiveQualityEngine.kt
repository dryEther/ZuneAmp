package com.example.data.player

import com.example.model.AudioQualityTier
import com.example.model.Track
import kotlin.math.max
import kotlin.math.min

/**
 * Real-time stability and throughput snapshot computed from continuous proxy transfer sampling,
 * throughput variance/jitter, TTFB latency spikes, cellular signal-bar history, and rebuffer events.
 */
data class NetworkStabilitySnapshot(
    val transportType: NetworkType = NetworkType.WIFI,
    val isConnected: Boolean = true,
    val isMetered: Boolean = false,
    val sustainedThroughputKbps: Int = 15_000,
    val throughputJitterRatio: Float = 0f,
    val stabilityScore: Float = 1.0f, // 0.0 (severe instability) .. 1.0 (rock-solid)
    val recentRebufferCount: Int = 0,
    val signalLevel: Int = 4, // 0..4
    val isSignalMostlyWeak: Boolean = false,
    val isSurvivalModeActive: Boolean = false,
    val recommendedLookaheadTracks: Int = 2, // 3..5 in survival mode, 1..2 on steady high-tier
    val hasMeasuredSamples: Boolean = false
) {
    val isWifiOrEthernet: Boolean
        get() = transportType == NetworkType.WIFI || transportType == NetworkType.ETHERNET

    val isCellularOrMetered: Boolean
        get() = transportType == NetworkType.CELLULAR || (isMetered && !isWifiOrEthernet)
}

/**
 * Planned prefetch job emitted by the Two-Pass / Three-Pass Queue Prefetch Planner.
 */
data class QueuePrefetchDirective(
    val track: Track,
    val ratingKey: String,
    val queueOffset: Int, // 1 = immediate next, 2..5 = lookahead
    val targetTier: AudioQualityTier,
    val maxPrefetchBytes: Long, // <= 0L means download full track
    val isSurvivalPass: Boolean,
    val isQualityPromotion: Boolean
)

/**
 * Decision emitted by [AdaptiveAbrLadderController] during active playback.
 */
sealed class AbrSwitchDecision {
    data object Hold : AbrSwitchDecision()
    data class Upgrade(val targetTier: AudioQualityTier, val reason: String) : AbrSwitchDecision()
    data class Downgrade(val targetTier: AudioQualityTier, val reason: String) : AbrSwitchDecision()
}

/**
 * Pure, deterministic state machine governing:
 * 1. Initial quality selection (Wi-Fi Original-first probing vs. cellular gradual start).
 * 2. Mid-song YouTube-style stepwise ABR upgrades with headroom hysteresis, dwell timers, and cooldowns.
 * 3. Fast protective step-downs before buffer starvation occurs (including congested Wi-Fi FLAC protection).
 * 4. Multi-pass queue prefetch planning (3–5 track low-quality survival cushion on weak/unstable networks,
 *    plus opportunistic promotion of survival-cached upcoming tracks once signal recovers).
 */
class AdaptiveAbrLadderController(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val SWITCH_COOLDOWN_MS = 15_000L
        const val MIN_REMAINING_TRACK_MS_FOR_SWITCH = 18_000L
        const val MIN_PLAYBACK_ELAPSED_MS_FOR_UPGRADE = 4_000L

        const val WIFI_UPGRADE_DWELL_MS = 7_500L
        const val CELLULAR_UPGRADE_DWELL_MS = 10_000L
        const val SURVIVAL_ESCAPE_DWELL_MS = 4_500L
        const val DOWNGRADE_SUSTAIN_MS = 2_800L
        const val WIFI_DEGRADATION_MEMORY_MS = 35_000L

        const val PROTECTIVE_BUFFER_FLOOR_MS = 8_000L
        const val DRAINING_BUFFER_FLOOR_MS = 11_500L
        const val UPGRADE_MIN_STABILITY_SCORE = 0.65f
        const val SURVIVAL_ESCAPE_MIN_STABILITY_SCORE = 0.58f

        const val WIFI_ORIGINAL_HEADROOM_FACTOR = 1.45f
        const val TRANSCODE_UPGRADE_HEADROOM_FACTOR = 1.90f
        const val PROTECTIVE_DOWNGRADE_RATIO = 1.15f

        const val WIFI_NEXT_TRACK_ORIGINAL_PREFIX_BYTES = 4L * 1024L * 1024L // 4 MB lossless head buffer
        const val WIFI_STRONG_NEXT_TRACK_PREFIX_BYTES = 6L * 1024L * 1024L // 6 MB deep lossless head buffer
        const val STEADY_SKIP_PREFIX_BYTES = 1280L * 1024L // 1.25 MB instant-skip cushion
    }

    private var lastSwitchTimeMs: Long = 0L
    private var upgradeEligibleSinceMs: Long = 0L
    private var downgradeConditionSinceMs: Long = 0L
    private var lastObservedBufferMs: Long = -1L
    private var lastWifiDegradationTimeMs: Long = 0L
    private var lastWifiSustainableTier: AudioQualityTier = AudioQualityTier.ORIGINAL
    private var lastTrackKey: String = ""

    fun onTrackChanged(ratingKey: String) {
        if (ratingKey != lastTrackKey) {
            lastTrackKey = ratingKey
            upgradeEligibleSinceMs = 0L
            downgradeConditionSinceMs = 0L
            lastObservedBufferMs = -1L
            // Allow immediate evaluation on a new track after MIN_PLAYBACK_ELAPSED_MS_FOR_UPGRADE
            lastSwitchTimeMs = 0L
        }
    }

    fun onSwitchCommitted(newTier: AudioQualityTier, snapshot: NetworkStabilitySnapshot) {
        val now = clockMs()
        lastSwitchTimeMs = now
        upgradeEligibleSinceMs = 0L
        downgradeConditionSinceMs = 0L
        if (snapshot.isWifiOrEthernet && !newTier.isOriginal) {
            lastWifiDegradationTimeMs = now
            lastWifiSustainableTier = newTier
        } else if (snapshot.isWifiOrEthernet && newTier.isOriginal) {
            lastWifiDegradationTimeMs = 0L
            lastWifiSustainableTier = AudioQualityTier.ORIGINAL
        }
    }

    fun onSwitchAborted() {
        // Back off briefly so we don't spam standby player attempts on flaky links
        upgradeEligibleSinceMs = clockMs()
    }

    /**
     * Resolves the maximum allowed quality tier given transport and user settings.
     */
    fun resolveMaxAllowedTier(
        snapshot: NetworkStabilitySnapshot,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean
    ): AudioQualityTier {
        if (bitPerfectActive && (!alwaysTranscodeOnMobileData || !snapshot.isCellularOrMetered)) {
            return AudioQualityTier.ORIGINAL
        }
        if (alwaysTranscodeOnMobileData && snapshot.isCellularOrMetered) {
            return AudioQualityTier.capFromMaxBitrateKbps(mobileDataMaxBitrateKbps)
        }
        if (!adaptiveStreamingEnabled) {
            return AudioQualityTier.ORIGINAL
        }
        return AudioQualityTier.ORIGINAL
    }

    /**
     * Resolves the initial quality tier when starting a new remote track:
     * - On Wi-Fi / Ethernet: starts optimistically at [AudioQualityTier.ORIGINAL] unless Wi-Fi
     *   recently proved congested/degraded within [WIFI_DEGRADATION_MEMORY_MS].
     * - On Cellular: starts conservatively at a sustainable rung based on current speed & stability
     *   (never overshooting), so playback starts fast and climbs smoothly upward.
     */
    fun resolveInitialTierForNewTrack(
        snapshot: NetworkStabilitySnapshot,
        sourceBitrateKbps: Int,
        isLosslessSource: Boolean,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean,
        isAvailableOffline: Boolean
    ): AudioQualityTier {
        if (isAvailableOffline) return AudioQualityTier.ORIGINAL
        val cap = resolveMaxAllowedTier(
            snapshot = snapshot,
            alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = adaptiveStreamingEnabled,
            bitPerfectActive = bitPerfectActive
        )
        if (bitPerfectActive && cap == AudioQualityTier.ORIGINAL) return AudioQualityTier.ORIGINAL
        if (!adaptiveStreamingEnabled && !(alwaysTranscodeOnMobileData && snapshot.isCellularOrMetered)) {
            return cap
        }
        if (!snapshot.isConnected) return AudioQualityTier.SURVIVAL_64

        val now = clockMs()
        if (snapshot.isWifiOrEthernet && !snapshot.isMetered) {
            val wifiRecentlyDegraded = lastWifiDegradationTimeMs > 0L &&
                (now - lastWifiDegradationTimeMs) <= WIFI_DEGRADATION_MEMORY_MS
            val severelyCongestedWifi = snapshot.hasMeasuredSamples &&
                snapshot.recentRebufferCount >= 2 &&
                snapshot.sustainedThroughputKbps < (sourceBitrateKbps.coerceAtLeast(320) * 0.9f).toInt()
            if (!wifiRecentlyDegraded && !severelyCongestedWifi) {
                // Optimistic Wi-Fi Original-first start
                return cap
            }
            val sustainable = highestSustainableTierForSpeed(
                speedKbps = snapshot.sustainedThroughputKbps,
                stabilityScore = snapshot.stabilityScore,
                sourceBitrateKbps = sourceBitrateKbps,
                isLosslessSource = isLosslessSource,
                cap = cap,
                safetyMultiplier = 1.35f
            )
            return if (wifiRecentlyDegraded) {
                minTier(sustainable, lastWifiSustainableTier.nextHigher(cap))
            } else {
                sustainable
            }
        }

        // Cellular / metered network: conservative sustainable start, then climb gradually
        if (snapshot.isSurvivalModeActive) {
            return minTier(
                if (snapshot.sustainedThroughputKbps < 220 || snapshot.signalLevel <= 0 || snapshot.recentRebufferCount >= 2) {
                    AudioQualityTier.SURVIVAL_64
                } else {
                    AudioQualityTier.LOW_96
                },
                cap
            )
        }
        val cellularSustainable = highestSustainableTierForSpeed(
            speedKbps = snapshot.sustainedThroughputKbps,
            stabilityScore = snapshot.stabilityScore,
            sourceBitrateKbps = sourceBitrateKbps,
            isLosslessSource = isLosslessSource,
            cap = cap,
            safetyMultiplier = if (snapshot.stabilityScore < 0.70f) 2.2f else 1.85f
        )
        // On fresh cellular sessions with no throughput samples yet:
        // - Strong 5G/5G+/fast LTE (high OS link speed + >= 3 bars + healthy stability) starts sustainably
        //   up to ORIGINAL/high tier without unnecessarily dropping to 128 kbps.
        // - Uncertain / moderate cellular starts conservatively (<= 128k) and climbs smoothly once real samples arrive.
        return if (!snapshot.hasMeasuredSamples) {
            when {
                snapshot.sustainedThroughputKbps >= 4_500 &&
                    snapshot.signalLevel >= 3 &&
                    snapshot.stabilityScore >= 0.72f -> cellularSustainable
                snapshot.sustainedThroughputKbps >= 2_000 &&
                    snapshot.signalLevel >= 2 &&
                    snapshot.stabilityScore >= 0.65f -> minTier(cellularSustainable, AudioQualityTier.HIGH_192)
                else -> minTier(cellularSustainable, AudioQualityTier.BALANCED_128)
            }
        } else {
            cellularSustainable
        }
    }

    /**
     * Evaluates whether the currently playing track should seamlessly upgrade or protectively step down
     * mid-song via the dual-deck shadow player.
     */
    fun evaluateMidSongTransition(
        activeTier: AudioQualityTier,
        isPlayingFromLocalCache: Boolean,
        isOfflineDownloaded: Boolean,
        positionMs: Long,
        durationMs: Long,
        bufferedAheadMs: Long,
        snapshot: NetworkStabilitySnapshot,
        sourceBitrateKbps: Int,
        isLosslessSource: Boolean,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean
    ): AbrSwitchDecision {
        if (isOfflineDownloaded || bitPerfectActive || !snapshot.isConnected) {
            resetTimers(bufferedAheadMs)
            return AbrSwitchDecision.Hold
        }
        if (!adaptiveStreamingEnabled && !(alwaysTranscodeOnMobileData && snapshot.isCellularOrMetered)) {
            resetTimers(bufferedAheadMs)
            return AbrSwitchDecision.Hold
        }
        val remainingMs = if (durationMs > 0L) (durationMs - positionMs) else Long.MAX_VALUE
        if (remainingMs < MIN_REMAINING_TRACK_MS_FOR_SWITCH) {
            resetTimers(bufferedAheadMs)
            return AbrSwitchDecision.Hold
        }

        val now = clockMs()
        val cap = resolveMaxAllowedTier(
            snapshot = snapshot,
            alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = adaptiveStreamingEnabled,
            bitPerfectActive = bitPerfectActive
        )

        val prevBuffer = lastObservedBufferMs
        val isBufferDraining = prevBuffer >= 0L && bufferedAheadMs + 500L < prevBuffer
        lastObservedBufferMs = bufferedAheadMs

        // 1. Respect hard mobile cap immediately if user switched from Wi-Fi Original to Cellular with mobile transcode enabled
        if (activeTier.isHigherThan(cap)) {
            val cappedTarget = highestSustainableTierForSpeed(
                speedKbps = snapshot.sustainedThroughputKbps,
                stabilityScore = snapshot.stabilityScore,
                sourceBitrateKbps = sourceBitrateKbps,
                isLosslessSource = isLosslessSource,
                cap = cap,
                safetyMultiplier = 1.6f
            )
            return AbrSwitchDecision.Downgrade(cappedTarget, "Mobile transcode cap active")
        }

        // 2. Protective Step-Down (fast path, only when streaming remotely, not playing from a complete local file)
        if (!isPlayingFromLocalCache && activeTier != AudioQualityTier.SURVIVAL_64) {
            val activeBitrate = activeTier.effectiveBitrateKbps(sourceBitrateKbps)
            val throughputRatio = snapshot.sustainedThroughputKbps.toFloat() / activeBitrate.coerceAtLeast(64).toFloat()
            val starvingSoon = bufferedAheadMs in 1L until PROTECTIVE_BUFFER_FLOOR_MS ||
                (isBufferDraining && bufferedAheadMs in 1L until DRAINING_BUFFER_FLOOR_MS)
            val throughputInsufficient = snapshot.hasMeasuredSamples && throughputRatio < PROTECTIVE_DOWNGRADE_RATIO
            val severeStallPressure = snapshot.recentRebufferCount >= 1 && throughputRatio < 1.55f

            if (starvingSoon && (throughputInsufficient || severeStallPressure || snapshot.stabilityScore < 0.45f)) {
                if (downgradeConditionSinceMs == 0L) {
                    downgradeConditionSinceMs = now
                }
                val urgentStarvation = bufferedAheadMs < 5_000L || snapshot.recentRebufferCount >= 2
                if (urgentStarvation || (now - downgradeConditionSinceMs) >= DOWNGRADE_SUSTAIN_MS) {
                    val safeLowerCap = activeTier.nextLower()
                    val sustainable = highestSustainableTierForSpeed(
                        speedKbps = snapshot.sustainedThroughputKbps,
                        stabilityScore = snapshot.stabilityScore,
                        sourceBitrateKbps = sourceBitrateKbps,
                        isLosslessSource = isLosslessSource,
                        cap = safeLowerCap,
                        safetyMultiplier = 1.35f
                    )
                    upgradeEligibleSinceMs = 0L
                    return AbrSwitchDecision.Downgrade(
                        targetTier = sustainable,
                        reason = "Protective step-down (buf=${bufferedAheadMs}ms, speed=${snapshot.sustainedThroughputKbps}kbps)"
                    )
                }
            } else if (throughputInsufficient && snapshot.stabilityScore < 0.50f) {
                if (downgradeConditionSinceMs == 0L) downgradeConditionSinceMs = now
                if ((now - downgradeConditionSinceMs) >= DOWNGRADE_SUSTAIN_MS * 2L) {
                    val safeLower = activeTier.nextLower()
                    upgradeEligibleSinceMs = 0L
                    return AbrSwitchDecision.Downgrade(
                        targetTier = safeLower,
                        reason = "Sustained low throughput (${snapshot.sustainedThroughputKbps}kbps for ${activeBitrate}kbps)"
                    )
                }
            } else {
                downgradeConditionSinceMs = 0L
            }
        } else {
            downgradeConditionSinceMs = 0L
        }

        // 3. Gradual Step-Up (hysteresis + dwell timer + cooldown)
        if (!activeTier.isLowerThan(cap)) {
            upgradeEligibleSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        val cooldownElapsed = lastSwitchTimeMs == 0L || (now - lastSwitchTimeMs) >= SWITCH_COOLDOWN_MS
        if (!cooldownElapsed || positionMs < MIN_PLAYBACK_ELAPSED_MS_FOR_UPGRADE) {
            return AbrSwitchDecision.Hold
        }

        val isEscapingSurvival = activeTier.isSurvival
        val minStability = if (isEscapingSurvival) SURVIVAL_ESCAPE_MIN_STABILITY_SCORE else UPGRADE_MIN_STABILITY_SCORE
        if (snapshot.stabilityScore < minStability || snapshot.recentRebufferCount > 0) {
            upgradeEligibleSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        // Determine candidate next rung:
        // - Cellular: strictly one rung at a time (gradual climb), except lifting from SURVIVAL_64 -> BALANCED_128 if 5G/LTE is very strong
        // - Wi-Fi: climb smoothly toward ORIGINAL; if escaping a survival cache onto strong Wi-Fi, allow a controlled 2-rung lift (e.g., 64 -> 192 -> ORIGINAL)
        val candidateNextTier = resolveNextUpgradeRung(
            activeTier = activeTier,
            cap = cap,
            snapshot = snapshot,
            sourceBitrateKbps = sourceBitrateKbps,
            isLosslessSource = isLosslessSource
        )
        if (candidateNextTier == null || !candidateNextTier.isHigherThan(activeTier)) {
            upgradeEligibleSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        val requiredHeadroom = if (candidateNextTier.isOriginal) {
            WIFI_ORIGINAL_HEADROOM_FACTOR
        } else {
            TRANSCODE_UPGRADE_HEADROOM_FACTOR
        }
        val neededSpeedKbps = (candidateNextTier.effectiveBitrateKbps(sourceBitrateKbps) * requiredHeadroom).toInt()
        val hasEnoughSpeed = snapshot.sustainedThroughputKbps >= neededSpeedKbps
        val hasHealthyBuffer = isPlayingFromLocalCache || bufferedAheadMs >= 10_000L

        if (!hasEnoughSpeed || !hasHealthyBuffer) {
            upgradeEligibleSinceMs = 0L
            return AbrSwitchDecision.Hold
        }

        if (upgradeEligibleSinceMs == 0L) {
            upgradeEligibleSinceMs = now
            return AbrSwitchDecision.Hold
        }

        val requiredDwellMs = when {
            isEscapingSurvival && snapshot.isWifiOrEthernet -> SURVIVAL_ESCAPE_DWELL_MS
            isEscapingSurvival && snapshot.sustainedThroughputKbps >= 2_500 -> SURVIVAL_ESCAPE_DWELL_MS + 1_500L
            snapshot.isWifiOrEthernet -> WIFI_UPGRADE_DWELL_MS
            else -> CELLULAR_UPGRADE_DWELL_MS
        }

        if ((now - upgradeEligibleSinceMs) >= requiredDwellMs) {
            return AbrSwitchDecision.Upgrade(
                targetTier = candidateNextTier,
                reason = "Sustained ${snapshot.sustainedThroughputKbps}kbps (stability=${"%.2f".format(snapshot.stabilityScore)})"
            )
        }

        return AbrSwitchDecision.Hold
    }

    /**
     * Multi-pass adaptive queue prefetch planner:
     * - Weak / Unstable Network (Survival Mode): prioritizes compact 64–96 kbps full survival copies
     *   for the next 3–5 upcoming tracks so playback rolls uninterrupted through dead zones.
     * - Good Cellular / Strong Wi-Fi:
     *   - Pass 1: Ensures immediate Track +1 has generous headroom at target tier (Original lossless prefix
     *     on Wi-Fi, or current stable transcode on cellular).
     *   - Pass 2: Promotes any survival-only buffered upcoming tracks (+1..+3) up to the stronger tier.
     *   - Pass 3: Adds a fast-skip head cushion for Track +2 so skipping feels instantaneous.
     */
    fun buildQueuePrefetchPlan(
        upcomingTracks: List<Track>,
        existingCachedTierByKey: Map<String, AudioQualityTier?>,
        hasDirectPrefixByKey: Map<String, Boolean>,
        offlineKeys: Set<String>,
        snapshot: NetworkStabilitySnapshot,
        alwaysTranscodeOnMobileData: Boolean,
        mobileDataMaxBitrateKbps: Int,
        adaptiveStreamingEnabled: Boolean,
        bitPerfectActive: Boolean
    ): List<QueuePrefetchDirective> {
        if (!snapshot.isConnected || upcomingTracks.isEmpty()) return emptyList()

        val directives = mutableListOf<QueuePrefetchDirective>()
        val cap = resolveMaxAllowedTier(
            snapshot = snapshot,
            alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
            adaptiveStreamingEnabled = adaptiveStreamingEnabled,
            bitPerfectActive = bitPerfectActive
        )

        // Survival mode: weak signal, high jitter, low throughput, or recent stalls -> buffer 3 to 5 tracks at 64-96 kbps
        if (snapshot.isSurvivalModeActive && !bitPerfectActive) {
            val survivalTier = minTier(
                if (snapshot.sustainedThroughputKbps < 260 || snapshot.signalLevel <= 1 || snapshot.recentRebufferCount >= 2) {
                    AudioQualityTier.SURVIVAL_64
                } else {
                    AudioQualityTier.LOW_96
                },
                cap
            )
            val lookaheadCount = snapshot.recommendedLookaheadTracks.coerceIn(3, 5)
            for ((idx, track) in upcomingTracks.take(lookaheadCount).withIndex()) {
                val key = track.ratingKey.ifBlank { track.id }
                if (key.isBlank() || key in offlineKeys) continue
                val existingTier = existingCachedTierByKey[key]
                // Skip if we already have at least the survival tier (or higher) cached completely
                if (existingTier != null && existingTier.rank >= survivalTier.rank) continue
                directives.add(
                    QueuePrefetchDirective(
                        track = track,
                        ratingKey = key,
                        queueOffset = idx + 1,
                        targetTier = survivalTier,
                        maxPrefetchBytes = 0L, // Full compact survival copy (~1.2-1.8 MB) so dead zones never interrupt
                        isSurvivalPass = true,
                        isQualityPromotion = false
                    )
                )
            }
            return directives
        }

        // Healthy / Recovering network:
        // Determine target tier for immediate lookahead
        val steadyLookahead = snapshot.recommendedLookaheadTracks.coerceIn(2, 4)
        for ((idx, track) in upcomingTracks.take(steadyLookahead).withIndex()) {
            val key = track.ratingKey.ifBlank { track.id }
            if (key.isBlank() || key in offlineKeys) continue
            val isLossless = MusicPlayerManager.isLosslessTrack(track)
            val sourceKbps = parseEstimatedTrackBitrateKbps(track, isLossless)
            val targetTier = resolveInitialTierForNewTrack(
                snapshot = snapshot,
                sourceBitrateKbps = sourceKbps,
                isLosslessSource = isLossless,
                alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
                mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
                adaptiveStreamingEnabled = adaptiveStreamingEnabled,
                bitPerfectActive = bitPerfectActive,
                isAvailableOffline = false
            )

            val existingTier = existingCachedTierByKey[key]
            val hasDirectPrefix = hasDirectPrefixByKey[key] == true

            // Already cached at or above target tier
            if (existingTier != null && existingTier.rank >= targetTier.rank) continue
            // Immediate next or skip track already has an Original direct-play prefix when targeting Original
            if (targetTier.isOriginal && existingTier == null && hasDirectPrefix) continue

            val isPromotion = existingTier != null && targetTier.isHigherThan(existingTier)
            // On steady networks without promotion need, keep lookahead tight (+1 deep, +2 skip cushion)
            if (idx >= 2 && !isPromotion && !snapshot.isSignalMostlyWeak) {
                continue
            }

            val prefetchBytes = when {
                !targetTier.isOriginal -> 0L // Complete transcoded Ogg file (cannot byte-range stitch transcodes cleanly)
                idx == 0 && snapshot.stabilityScore >= 0.75f && snapshot.sustainedThroughputKbps >= 6_000 ->
                    WIFI_STRONG_NEXT_TRACK_PREFIX_BYTES
                idx == 0 -> WIFI_NEXT_TRACK_ORIGINAL_PREFIX_BYTES
                else -> STEADY_SKIP_PREFIX_BYTES
            }

            directives.add(
                QueuePrefetchDirective(
                    track = track,
                    ratingKey = key,
                    queueOffset = idx + 1,
                    targetTier = targetTier,
                    maxPrefetchBytes = prefetchBytes,
                    isSurvivalPass = false,
                    isQualityPromotion = isPromotion
                )
            )
        }

        return directives
    }

    private fun resolveNextUpgradeRung(
        activeTier: AudioQualityTier,
        cap: AudioQualityTier,
        snapshot: NetworkStabilitySnapshot,
        sourceBitrateKbps: Int,
        isLosslessSource: Boolean
    ): AudioQualityTier? {
        if (!activeTier.isLowerThan(cap)) return null
        val singleStep = activeTier.nextHigher(cap)

        // When escaping a 64k survival cache onto strong steady Wi-Fi/5G, allow a smooth 2-rung lift
        // (e.g. 64 -> 128 on cellular, or 64 -> 192 on fast Wi-Fi) so the listener isn't stuck on 64k too long,
        // while still climbing smoothly rather than jumping blindly to lossless.
        if (activeTier == AudioQualityTier.SURVIVAL_64 && snapshot.stabilityScore >= 0.72f) {
            if (snapshot.isWifiOrEthernet && snapshot.sustainedThroughputKbps >= 3_500) {
                return minTier(AudioQualityTier.HIGH_192, cap)
            }
            if (snapshot.sustainedThroughputKbps >= 1_800) {
                return minTier(AudioQualityTier.BALANCED_128, cap)
            }
        }

        // On strong Wi-Fi or fast 5G+/LTE climbing from >= 256k, step smoothly into ORIGINAL
        // once sustained throughput clearly exceeds native source bitrate with safe headroom.
        val allowDirectStepToOriginal = cap == AudioQualityTier.ORIGINAL &&
            activeTier.rank >= AudioQualityTier.ULTRA_256.rank &&
            (snapshot.isWifiOrEthernet || (snapshot.signalLevel >= 3 && snapshot.stabilityScore >= 0.72f))
        if (allowDirectStepToOriginal) {
            val neededForOriginal = (sourceBitrateKbps.coerceAtLeast(if (isLosslessSource) 950 else 320) * WIFI_ORIGINAL_HEADROOM_FACTOR).toInt()
            if (snapshot.sustainedThroughputKbps >= neededForOriginal) {
                return AudioQualityTier.ORIGINAL
            }
        }

        return singleStep
    }

    fun highestSustainableTierForSpeed(
        speedKbps: Int,
        stabilityScore: Float,
        sourceBitrateKbps: Int,
        isLosslessSource: Boolean,
        cap: AudioQualityTier,
        safetyMultiplier: Float
    ): AudioQualityTier {
        val stabilityPenalty = when {
            stabilityScore < 0.35f -> 1.45f
            stabilityScore < 0.55f -> 1.25f
            stabilityScore < 0.70f -> 1.10f
            else -> 1.0f
        }
        val effectiveMargin = safetyMultiplier * stabilityPenalty
        val candidates = AudioQualityTier.entries.filter { it.rank <= cap.rank }.reversed()
        for (tier in candidates) {
            val needed = (tier.effectiveBitrateKbps(
                sourceBitrateKbps = sourceBitrateKbps.coerceAtLeast(if (isLosslessSource) 950 else 320)
            ) * effectiveMargin).toInt()
            if (speedKbps >= needed) {
                return tier
            }
        }
        return AudioQualityTier.SURVIVAL_64
    }

    private fun resetTimers(bufferedAheadMs: Long) {
        upgradeEligibleSinceMs = 0L
        downgradeConditionSinceMs = 0L
        lastObservedBufferMs = bufferedAheadMs
    }

    private fun minTier(a: AudioQualityTier, b: AudioQualityTier): AudioQualityTier =
        if (a.rank <= b.rank) a else b

    fun parseEstimatedTrackBitrateKbps(track: Track?, isLossless: Boolean): Int {
        if (track == null) return if (isLossless) 950 else 320
        val match = Regex("(\\d{2,5})\\s*kbps", RegexOption.IGNORE_CASE).find(track.bitrate)
        val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (parsed != null && parsed in 48..9999) return parsed
        return if (isLossless) 950 else 320
    }
}
