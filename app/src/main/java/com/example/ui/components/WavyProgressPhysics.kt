package com.example.ui.components

import com.example.data.player.AudioTransientSnapshot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Single point in a normalized `[0f..1f]` animation keyframe track.
 */
data class KeyframePoint(
    val fraction: Float,
    val value: Float
)

/**
 * Reusable pre-allocated slot for a traveling audio-transient wave ripple.
 * Mutated in place inside [WavyKeyframeEngine] so 60/120fps frames allocate zero objects.
 */
class TransientRippleSlot {
    var active: Boolean = false
    var ageSec: Float = 0f
    var durationSec: Float = 0.58f
    var intensity: Float = 0f
    /** Normalized position (`0f` = track start, `1f` = playhead end) where this crest originates. */
    var originNormX: Float = 1f
    /** Travel speed in normalized bar-width units per second (negative travels playhead -> start). */
    var velocityNormPerSec: Float = -1.35f
    /** High-frequency sparkle weight (`0f` = sub-bass kick warmth, `1f` = crisp snare/vocal snap). */
    var sparkleTint: Float = 0f

    fun reset() {
        active = false
        ageSec = 0f
        durationSec = 0.58f
        intensity = 0f
        originNormX = 1f
        velocityNormPerSec = -1.35f
        sparkleTint = 0f
    }

    /** Normalized life `[0f..1f]` along the keyframe envelope. */
    val normalizedAge: Float
        get() = (ageSec / durationSec.coerceAtLeast(0.05f)).coerceIn(0f, 1f)

    /** Current normalized X center (`0f..1f`) of the traveling ripple crest. */
    val currentNormX: Float
        get() = (originNormX + velocityNormPerSec * ageSec).coerceIn(-0.25f, 1.15f)
}

/**
 * Pure-Kotlin keyframe curve evaluator and transient-reactive physics engine for
 * [com.example.model.ProgressBarStyle.WAVY].
 *
 * Drives:
 * 1. Elastic keyframe-interpolated play/pause wave unfold & settle curves.
 * 2. Asymmetric fast-attack / silky-decay audio energy followers (frame-rate independent).
 * 3. A fixed pool of traveling transient ripple packets with Catmull-Rom keyframe envelopes.
 * 4. Kinetic phase velocity acceleration on drum/vocal transients and playhead halo pulses.
 *
 * Designed for zero per-frame heap allocations during 60/120fps Compose `withFrameNanos` loops.
 */
class WavyKeyframeEngine {

    // Play/pause unfold keyframe progress (0f = calm flat line, 1f = full living wave)
    var playEngageProgress: Float = 0f
        private set
    var engageAmplitude: Float = 0f
        private set

    // Scrub lift keyframe progress (0f = normal, 1f = scrubbing)
    var scrubLiftProgress: Float = 0f
        private set

    // Continuous wave phase (radians) and kinetic angular velocity (rad/s)
    var primaryPhase: Float = 0f
        private set
    var harmonicPhase: Float = 0f
        private set
    var phaseVelocityRadPerSec: Float = BASE_PHASE_VELOCITY_RAD_S
        private set

    // Frame-rate independent smoothed audio telemetry (0f..1f)
    var smoothedRms: Float = 0f
        private set
    var smoothedBass: Float = 0f
        private set
    var smoothedHigh: Float = 0f
        private set
    var smoothedTransient: Float = 0f
        private set

    // Playhead halo & vertical breath pulse driven by keyframe envelope
    private var playheadPulseAgeSec: Float = PLAYHEAD_PULSE_DURATION_SEC
    private var playheadPulseStrength: Float = 0f
    var playheadPulseValue: Float = 0f
        private set

    // Transient debounce state so rapid sub-buffer jitter doesn't over-trigger ripples
    private var timeSinceLastTriggerSec: Float = 1f
    private var lastTriggerIntensity: Float = 0f
    private var previousFallbackEnergy: Float = 0f

    // Pre-allocated ring pool of traveling transient ripples (zero allocations per frame)
    val ripples: Array<TransientRippleSlot> = Array(MAX_RIPPLES) { TransientRippleSlot() }

    /**
     * Strongest active ripple's normalized X position (`-1f` when no visible ripple is active),
     * intensity (`0f..1f`), and sparkle tint (`0f..1f`) for rendering a subtle traveling crest highlight.
     */
    var leadRippleNormX: Float = -1f
        private set
    var leadRippleEnergy: Float = 0f
        private set
    var leadRippleSparkle: Float = 0f
        private set

    /**
     * Returns `true` when playback is paused and all keyframe envelopes, ripples, and
     * transient glows have settled cleanly back to zero so the VSYNC loop can stop cleanly.
     */
    val isSettled: Boolean
        get() {
            if (playEngageProgress > 0.002f || scrubLiftProgress > 0.002f) return false
            if (smoothedTransient > 0.005f || playheadPulseValue > 0.005f) return false
            for (i in ripples.indices) {
                if (ripples[i].active) return false
            }
            return true
        }

    fun reset() {
        playEngageProgress = 0f
        engageAmplitude = 0f
        scrubLiftProgress = 0f
        primaryPhase = 0f
        harmonicPhase = 0f
        phaseVelocityRadPerSec = BASE_PHASE_VELOCITY_RAD_S
        smoothedRms = 0f
        smoothedBass = 0f
        smoothedHigh = 0f
        smoothedTransient = 0f
        playheadPulseAgeSec = PLAYHEAD_PULSE_DURATION_SEC
        playheadPulseStrength = 0f
        playheadPulseValue = 0f
        timeSinceLastTriggerSec = 1f
        lastTriggerIntensity = 0f
        previousFallbackEnergy = 0f
        leadRippleNormX = -1f
        leadRippleEnergy = 0f
        leadRippleSparkle = 0f
        for (i in ripples.indices) {
            ripples[i].reset()
        }
    }

    /**
     * Advances the keyframe choreography and wave physics by [dtSec] seconds.
     */
    fun step(
        dtSec: Float,
        isPlaying: Boolean,
        isScrubbing: Boolean,
        snapshot: AudioTransientSnapshot,
        fallbackBands: List<Float> = emptyList()
    ) {
        val dt = dtSec.coerceIn(0.001f, 0.065f)
        timeSinceLastTriggerSec = (timeSinceLastTriggerSec + dt).coerceAtMost(5f)

        // 1. Advance play/pause & scrub keyframe timelines
        val engageActive = isPlaying || isScrubbing
        playEngageProgress = if (engageActive) {
            (playEngageProgress + dt / PLAY_ENGAGE_DURATION_SEC).coerceAtMost(1f)
        } else {
            (playEngageProgress - dt / PAUSE_SETTLE_DURATION_SEC).coerceAtLeast(0f)
        }
        scrubLiftProgress = if (isScrubbing) {
            (scrubLiftProgress + dt / 0.18f).coerceAtMost(1f)
        } else {
            (scrubLiftProgress - dt / 0.24f).coerceAtLeast(0f)
        }

        val baseKeyframeAmp = if (engageActive) {
            evaluateKeyframeCurve(PLAY_ENGAGE_KEYFRAMES, playEngageProgress)
        } else {
            evaluateKeyframeCurve(PAUSE_SETTLE_KEYFRAMES, playEngageProgress)
        }
        val scrubCurve = evaluateKeyframeCurve(SCRUB_LIFT_KEYFRAMES, scrubLiftProgress)
        engageAmplitude = (baseKeyframeAmp * (1f + scrubCurve * 0.16f)).coerceAtLeast(0f)

        // 2. Resolve live PCM audio telemetry (or fallback band energy delta if audio sink inactive)
        var targetRms = 0f
        var targetBass = 0f
        var targetHigh = 0f
        var targetTransient = 0f

        if (isPlaying) {
            if (!snapshot.isSilent) {
                targetRms = snapshot.rmsLevel.coerceIn(0f, 1f)
                targetBass = snapshot.bassEnergy.coerceIn(0f, 1f)
                targetHigh = snapshot.highEnergy.coerceIn(0f, 1f)
                targetTransient = snapshot.transientImpulse.coerceIn(0f, 1f)
            } else if (fallbackBands.isNotEmpty()) {
                var sum = 0f
                var lowSum = 0f
                var highSum = 0f
                val count = fallbackBands.size
                val lowEnd = (count / 3).coerceAtLeast(1)
                val highStart = ((count * 2) / 3).coerceAtMost(count - 1)
                for (i in 0 until count) {
                    val v = fallbackBands[i].coerceIn(0f, 1f)
                    sum += v
                    if (i < lowEnd) lowSum += v
                    if (i >= highStart) highSum += v
                }
                val avg = sum / count.toFloat()
                val lowAvg = lowSum / lowEnd.toFloat()
                val highAvg = highSum / (count - highStart).coerceAtLeast(1).toFloat()
                val delta = (avg - previousFallbackEnergy).coerceAtLeast(0f)
                previousFallbackEnergy = previousFallbackEnergy + (avg - previousFallbackEnergy) *
                    expAlpha(dt, 0.14f)
                targetRms = avg
                targetBass = lowAvg
                targetHigh = highAvg
                targetTransient = (delta * 3.4f).coerceIn(0f, 1f)
            }
        } else {
            previousFallbackEnergy *= (1f - expAlpha(dt, 0.12f))
        }

        // 3. Asymmetric frame-rate independent envelope followers (fast attack, smooth release)
        smoothedRms = followSmooth(smoothedRms, targetRms, dt, attackTau = 0.045f, releaseTau = 0.22f)
        smoothedBass = followSmooth(smoothedBass, targetBass, dt, attackTau = 0.040f, releaseTau = 0.20f)
        smoothedHigh = followSmooth(smoothedHigh, targetHigh, dt, attackTau = 0.032f, releaseTau = 0.16f)
        smoothedTransient = followSmooth(
            smoothedTransient,
            targetTransient,
            dt,
            attackTau = 0.022f,
            releaseTau = 0.19f
        )

        // 4. Spawn traveling keyframe ripple when an audio transient onset hits
        if (isPlaying && targetTransient >= TRANSIENT_TRIGGER_THRESHOLD) {
            val cooldownElapsed = timeSinceLastTriggerSec >= TRANSIENT_COOLDOWN_SEC
            val strongerReTrigger = timeSinceLastTriggerSec >= TRANSIENT_FAST_RETRIGGER_SEC &&
                targetTransient >= lastTriggerIntensity + 0.24f
            if (cooldownElapsed || strongerReTrigger) {
                spawnTransientRipple(
                    intensity = targetTransient,
                    sparkleTint = (targetHigh / (targetBass + targetHigh + 0.05f)).coerceIn(0f, 1f)
                )
                timeSinceLastTriggerSec = 0f
                lastTriggerIntensity = targetTransient
            }
        }

        // 5. Advance traveling ripples & compute lead crest highlight
        var bestEnergy = 0f
        var bestNormX = -1f
        var bestSparkle = 0f
        for (i in ripples.indices) {
            val slot = ripples[i]
            if (!slot.active) continue
            slot.ageSec += dt
            if (slot.ageSec >= slot.durationSec) {
                slot.reset()
                continue
            }
            val env = evaluateKeyframeCurve(TRANSIENT_RIPPLE_KEYFRAMES, slot.normalizedAge)
            val energy = env * slot.intensity
            val pos = slot.currentNormX
            if (energy > bestEnergy && pos in 0.04f..0.98f) {
                bestEnergy = energy
                bestNormX = pos
                bestSparkle = slot.sparkleTint
            }
        }
        leadRippleEnergy = bestEnergy
        leadRippleNormX = bestNormX
        leadRippleSparkle = bestSparkle

        // 6. Advance playhead halo pulse keyframe envelope
        if (playheadPulseAgeSec < PLAYHEAD_PULSE_DURATION_SEC) {
            playheadPulseAgeSec = (playheadPulseAgeSec + dt).coerceAtMost(PLAYHEAD_PULSE_DURATION_SEC)
            val normAge = (playheadPulseAgeSec / PLAYHEAD_PULSE_DURATION_SEC).coerceIn(0f, 1f)
            playheadPulseValue = evaluateKeyframeCurve(PLAYHEAD_PULSE_KEYFRAMES, normAge) *
                playheadPulseStrength
        } else {
            playheadPulseValue = 0f
        }

        // 7. Kinetic phase velocity: cruises gracefully, surges on beats, eases smoothly back
        val targetVelocity = if (isPlaying) {
            BASE_PHASE_VELOCITY_RAD_S +
                smoothedRms * 1.15f +
                smoothedBass * 0.65f +
                smoothedTransient * 2.85f
        } else if (isScrubbing) {
            1.65f
        } else {
            BASE_PHASE_VELOCITY_RAD_S * 0.45f * playEngageProgress
        }
        phaseVelocityRadPerSec = followSmooth(
            current = phaseVelocityRadPerSec,
            target = targetVelocity,
            dt = dt,
            attackTau = 0.06f,
            releaseTau = 0.28f
        )

        primaryPhase = wrapPhase(primaryPhase + dt * phaseVelocityRadPerSec)
        harmonicPhase = wrapPhase(harmonicPhase + dt * phaseVelocityRadPerSec * 1.24f)
    }

    /**
     * Evaluates the primary wave's vertical displacement (in pixels) at [x] along `[leftX..playedEndX]`.
     * Combines fundamental sine, transient-modulated 2nd harmonic overtone, traveling keyframe
     * ripple crests, and C1-smooth raised-cosine edge tapering.
     */
    fun evaluatePrimaryOffsetPx(
        x: Float,
        leftX: Float,
        playedEndX: Float,
        wavelengthPx: Float,
        baseMaxAmpPx: Float,
        edgeTaperPx: Float
    ): Float {
        if (engageAmplitude <= 0.004f) return 0f
        val span = (playedEndX - leftX).coerceAtLeast(1f)
        val normX = ((x - leftX) / span).coerceIn(0f, 1f)
        val taper = raisedCosineEdgeTaper(x, leftX, playedEndX, edgeTaperPx)
        if (taper <= 0.001f) return 0f

        val rippleBoost = evaluateRippleBoostAt(normX)
        // Dynamic amplitude envelope reacts cleanly to RMS bed, bass punch, and local transient crests
        val dynamicMultiplier = (
            0.66f +
                smoothedRms * 0.28f +
                smoothedBass * 0.24f +
                smoothedTransient * 0.34f +
                rippleBoost * 0.56f
            ).coerceIn(0.45f, 1.85f)

        val angle = ((x - leftX) / wavelengthPx) * TWO_PI - primaryPhase
        val fundamental = sin(angle)

        // Subtle 2nd harmonic adds crisp tactile bite on vocal/snare transients without breaking wave purity
        val harmonicWeight = (0.06f + smoothedHigh * 0.14f + smoothedTransient * 0.12f + rippleBoost * 0.10f)
            .coerceIn(0f, 0.32f)
        val overtone = sin(angle * 2f + 0.42f) * harmonicWeight

        val combinedWave = (fundamental + overtone) / (1f + harmonicWeight * 0.6f)
        return combinedWave * baseMaxAmpPx * engageAmplitude * dynamicMultiplier * taper
    }

    /**
     * Evaluates the secondary harmonic ghost trail's vertical displacement (in pixels) for depth.
     * Phase-lagged and slightly wider wavelength so bass & transient hits cast a luminous echo.
     */
    fun evaluateHarmonicGhostOffsetPx(
        x: Float,
        leftX: Float,
        playedEndX: Float,
        wavelengthPx: Float,
        baseMaxAmpPx: Float,
        edgeTaperPx: Float
    ): Float {
        if (engageAmplitude <= 0.004f) return 0f
        val span = (playedEndX - leftX).coerceAtLeast(1f)
        val normX = ((x - leftX) / span).coerceIn(0f, 1f)
        val taper = raisedCosineEdgeTaper(x, leftX, playedEndX, edgeTaperPx)
        if (taper <= 0.001f) return 0f

        val rippleBoost = evaluateRippleBoostAt(normX)
        val ghostMultiplier = (
            0.42f +
                smoothedBass * 0.42f +
                smoothedTransient * 0.38f +
                rippleBoost * 0.72f
            ).coerceIn(0.32f, 1.65f)

        val ghostAngle = ((x - leftX) / (wavelengthPx * 1.18f)) * TWO_PI - harmonicPhase - 0.95f
        return sin(ghostAngle) * baseMaxAmpPx * 0.78f * engageAmplitude * ghostMultiplier * taper
    }

    /**
     * Computes localized Gaussian crest swell `[0f..1.25f]` contributed by active traveling
     * transient ripples at normalized horizontal position [normX].
     */
    fun evaluateRippleBoostAt(normX: Float): Float {
        var total = 0f
        for (i in ripples.indices) {
            val slot = ripples[i]
            if (!slot.active) continue
            val envelope = evaluateKeyframeCurve(TRANSIENT_RIPPLE_KEYFRAMES, slot.normalizedAge)
            if (envelope <= 0.002f) continue
            val dist = normX - slot.currentNormX
            val width = 0.14f + slot.normalizedAge * 0.14f
            val spatial = exp(-(dist * dist) / (2f * width * width))
            total += envelope * slot.intensity * spatial
        }
        return total.coerceIn(0f, 1.25f)
    }

    private fun spawnTransientRipple(intensity: Float, sparkleTint: Float) {
        // Pick first inactive slot, or recycle the oldest active slot
        var chosen = ripples[0]
        var maxAge = -1f
        for (i in ripples.indices) {
            val candidate = ripples[i]
            if (!candidate.active) {
                chosen = candidate
                break
            }
            if (candidate.ageSec > maxAge) {
                maxAge = candidate.ageSec
                chosen = candidate
            }
        }
        chosen.active = true
        chosen.ageSec = 0f
        chosen.durationSec = 0.54f + intensity * 0.22f
        chosen.intensity = intensity.coerceIn(0.18f, 1f)
        chosen.originNormX = 0.98f
        chosen.velocityNormPerSec = -(1.15f + intensity * 0.65f)
        chosen.sparkleTint = sparkleTint

        // Trigger synchronized playhead halo pulse keyframe
        playheadPulseAgeSec = 0f
        playheadPulseStrength = intensity.coerceIn(0.22f, 1f)
    }

    private fun followSmooth(
        current: Float,
        target: Float,
        dt: Float,
        attackTau: Float,
        releaseTau: Float
    ): Float {
        val tau = if (target >= current) attackTau else releaseTau
        val alpha = expAlpha(dt, tau)
        return current + (target - current) * alpha
    }

    private fun expAlpha(dt: Float, tau: Float): Float {
        return (1f - exp(-dt / tau.coerceAtLeast(0.002f))).coerceIn(0f, 1f)
    }

    private fun wrapPhase(rad: Float): Float {
        var r = rad % TWO_PI
        if (r < 0f) r += TWO_PI
        return r
    }

    companion object {
        private const val TWO_PI = (2.0 * PI).toFloat()
        private const val MAX_RIPPLES = 5
        private const val BASE_PHASE_VELOCITY_RAD_S = 2.75f
        private const val PLAY_ENGAGE_DURATION_SEC = 0.44f
        private const val PAUSE_SETTLE_DURATION_SEC = 0.34f
        private const val PLAYHEAD_PULSE_DURATION_SEC = 0.42f
        private const val TRANSIENT_TRIGGER_THRESHOLD = 0.17f
        private const val TRANSIENT_COOLDOWN_SEC = 0.115f
        private const val TRANSIENT_FAST_RETRIGGER_SEC = 0.068f

        /**
         * Elastic overshoot-and-settle keyframe curve when playback begins.
         */
        val PLAY_ENGAGE_KEYFRAMES: Array<KeyframePoint> = arrayOf(
            KeyframePoint(0.00f, 0.00f),
            KeyframePoint(0.26f, 0.44f),
            KeyframePoint(0.62f, 1.15f),
            KeyframePoint(0.84f, 0.96f),
            KeyframePoint(1.00f, 1.00f)
        )

        /**
         * Silky damped settle keyframe curve when playback pauses.
         */
        val PAUSE_SETTLE_KEYFRAMES: Array<KeyframePoint> = arrayOf(
            KeyframePoint(0.00f, 0.00f),
            KeyframePoint(0.35f, 0.18f),
            KeyframePoint(0.72f, 0.68f),
            KeyframePoint(1.00f, 1.00f)
        )

        /**
         * Snappy tactile lift keyframe curve when scrubbing.
         */
        val SCRUB_LIFT_KEYFRAMES: Array<KeyframePoint> = arrayOf(
            KeyframePoint(0.00f, 0.00f),
            KeyframePoint(0.55f, 1.08f),
            KeyframePoint(1.00f, 1.00f)
        )

        /**
         * Asymmetric percussive transient ripple envelope: fast attack -> secondary swell -> velvet decay.
         */
        val TRANSIENT_RIPPLE_KEYFRAMES: Array<KeyframePoint> = arrayOf(
            KeyframePoint(0.00f, 0.00f),
            KeyframePoint(0.11f, 1.00f),
            KeyframePoint(0.28f, 0.74f),
            KeyframePoint(0.56f, 0.34f),
            KeyframePoint(0.82f, 0.09f),
            KeyframePoint(1.00f, 0.00f)
        )

        /**
         * Synchronized playhead pill halo & vertical breath pulse curve on beats.
         */
        val PLAYHEAD_PULSE_KEYFRAMES: Array<KeyframePoint> = arrayOf(
            KeyframePoint(0.00f, 0.00f),
            KeyframePoint(0.14f, 1.00f),
            KeyframePoint(0.46f, 0.36f),
            KeyframePoint(1.00f, 0.00f)
        )

        /**
         * Evaluates a smooth C1-continuous Catmull-Rom / cubic Hermite spline across ordered [keyframes]
         * at normalized time [t] in `[0f..1f]`. Allocates zero objects.
         */
        fun evaluateKeyframeCurve(keyframes: Array<KeyframePoint>, t: Float): Float {
            if (keyframes.isEmpty()) return 0f
            if (keyframes.size == 1) return keyframes[0].value
            val clampedT = t.coerceIn(keyframes.first().fraction, keyframes.last().fraction)
            if (clampedT <= keyframes.first().fraction) return keyframes.first().value
            if (clampedT >= keyframes.last().fraction) return keyframes.last().value

            var segIdx = 0
            for (i in 0 until keyframes.size - 1) {
                if (clampedT >= keyframes[i].fraction && clampedT <= keyframes[i + 1].fraction) {
                    segIdx = i
                    break
                }
            }

            val p1 = keyframes[segIdx]
            val p2 = keyframes[segIdx + 1]
            val p0 = keyframes[(segIdx - 1).coerceAtLeast(0)]
            val p3 = keyframes[(segIdx + 2).coerceAtMost(keyframes.size - 1)]

            val dt = (p2.fraction - p1.fraction).coerceAtLeast(1e-5f)
            val u = ((clampedT - p1.fraction) / dt).coerceIn(0f, 1f)

            // Non-uniform chord-scaled tangents prevent overshoot kinks on uneven keyframe spacing
            val m1 = if (segIdx == 0) {
                (p2.value - p1.value)
            } else {
                val span02 = (p2.fraction - p0.fraction).coerceAtLeast(1e-5f)
                ((p2.value - p0.value) / span02) * dt
            }
            val m2 = if (segIdx + 1 >= keyframes.size - 1) {
                (p2.value - p1.value)
            } else {
                val span13 = (p3.fraction - p1.fraction).coerceAtLeast(1e-5f)
                ((p3.value - p1.value) / span13) * dt
            }

            val u2 = u * u
            val u3 = u2 * u
            val h00 = 2f * u3 - 3f * u2 + 1f
            val h10 = u3 - 2f * u2 + u
            val h01 = -2f * u3 + 3f * u2
            val h11 = u3 - u2

            val result = h00 * p1.value + h10 * m1 + h01 * p2.value + h11 * m2
            return if (result.isFinite()) result else p1.value
        }

        /**
         * C1-smooth raised-cosine taper `[0f..1f]` near `[leftX]` and `[rightX]` so the wave
         * emerges seamlessly out of the start cap and glides cleanly into the playhead gap.
         */
        fun raisedCosineEdgeTaper(
            x: Float,
            leftX: Float,
            rightX: Float,
            taperWidthPx: Float
        ): Float {
            val safeWidth = taperWidthPx.coerceAtLeast(1f)
            val distStart = (x - leftX).coerceAtLeast(0f)
            val distEnd = (rightX - x).coerceAtLeast(0f)
            val edgeDist = minOf(distStart, distEnd)
            if (edgeDist >= safeWidth) return 1f
            val u = (edgeDist / safeWidth).coerceIn(0f, 1f)
            return 0.5f - 0.5f * cos(PI.toFloat() * u)
        }
    }
}
