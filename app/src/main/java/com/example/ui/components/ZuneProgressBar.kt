package com.example.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppSkinMode
import com.example.model.ProgressBarStyle
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneThemeColorController
import com.example.ui.theme.ZuneWhite
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Acoustic bar sample for Plexamp-style Pitch & Frequency Waveform Diagram.
 * @param amplitude Normalized loudness envelope (0.14f..1.0f)
 * @param pitchRatio Normalized spectral centroid / frequency pitch (0.0f = deep sub-bass, 1.0f = high treble)
 */
data class FrequencyBarSample(
    val amplitude: Float,
    val pitchRatio: Float
)

/**
 * Deterministically synthesizes a rich, realistic acoustic waveform & pitch/frequency diagram
 * for a track based on its [trackKey] and [durationMs].
 */
fun generateTrackFrequencyDiagram(
    trackKey: String,
    durationMs: Long,
    barCount: Int = 68
): List<FrequencyBarSample> {
    val safeBars = barCount.coerceIn(16, 128)
    val seedStr = trackKey.ifBlank { "zune_default_track" }
    var hash = 2166136261L
    for (ch in seedStr) {
        hash = (hash xor ch.code.toLong()) * 16777619L
    }
    hash = hash xor durationMs

    val phaseA = ((hash and 0xFFL) / 255f) * (2f * PI.toFloat())
    val phaseB = (((hash shr 8) and 0xFFL) / 255f) * (2f * PI.toFloat())
    val phaseC = (((hash shr 16) and 0xFFL) / 255f) * (2f * PI.toFloat())
    val freqA = 3.2f + (((hash shr 24) and 0x1FL) / 31f) * 3.5f
    val freqB = 9.5f + (((hash shr 32) and 0x1FL) / 31f) * 7.0f
    val freqC = 21.0f + (((hash shr 40) and 0x1FL) / 31f) * 12.0f

    return List(safeBars) { index ->
        val t = index.toFloat() / (safeBars - 1).coerceAtLeast(1).toFloat()

        // Song macro structure envelope: intro rise, verse/chorus body, brief bridge dip around 0.68, climax, outro fade
        val introEnv = (t / 0.07f).coerceIn(0.22f, 1.0f)
        val outroEnv = ((1f - t) / 0.08f).coerceIn(0.18f, 1.0f)
        val bridgeDip = 1.0f - 0.34f * kotlin.math.exp(-((t - 0.68f) * (t - 0.68f)) / 0.0035f)
        val chorusBoost = 1.0f + 0.18f * kotlin.math.exp(-((t - 0.82f) * (t - 0.82f)) / 0.008f)
        val macroEnvelope = (introEnv * outroEnv * bridgeDip * chorusBoost).coerceIn(0.15f, 1.12f)

        // Multi-band harmonic oscillations for realistic transient peaks and valleys
        val waveLow = abs(sin(t * freqA * PI.toFloat() + phaseA))
        val waveMid = abs(cos(t * freqB * PI.toFloat() + phaseB))
        val waveHigh = abs(sin(t * freqC * PI.toFloat() + phaseC))

        val rawAmp = (0.45f * waveLow + 0.35f * waveMid + 0.20f * waveHigh) * macroEnvelope
        val normalizedAmp = (0.14f + rawAmp * 0.84f).coerceIn(0.14f, 1.0f)

        // Spectral pitch centroid: blends harmonic content and transient energy
        val rawPitch = (0.50f * waveHigh + 0.32f * waveMid + 0.18f * (1f - waveLow))
        val normalizedPitch = rawPitch.coerceIn(0.05f, 0.98f)

        FrequencyBarSample(
            amplitude = normalizedAmp,
            pitchRatio = normalizedPitch
        )
    }
}

/**
 * Maps a normalized pitch/frequency ratio (0.0f = sub-bass, 0.5f = midrange, 1.0f = high frequency)
 * to a signature Zune // Plexamp color.
 */
private fun pitchRatioToColor(
    pitchRatio: Float,
    primaryColor: Color,
    secondaryColor: Color,
    highFreqColor: Color,
    peakCyanColor: Color
): Color {
    val p = pitchRatio.coerceIn(0f, 1f)
    return when {
        p < 0.40f -> {
            val f = (p / 0.40f).coerceIn(0f, 1f)
            lerpColor(primaryColor, secondaryColor, f)
        }
        p < 0.78f -> {
            val f = ((p - 0.40f) / 0.38f).coerceIn(0f, 1f)
            lerpColor(secondaryColor, highFreqColor, f)
        }
        else -> {
            val f = ((p - 0.78f) / 0.22f).coerceIn(0f, 1f)
            lerpColor(highFreqColor, peakCyanColor, f)
        }
    }
}

private fun lerpColor(start: Color, stop: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (stop.red - start.red) * f,
        green = start.green + (stop.green - start.green) * f,
        blue = start.blue + (stop.blue - start.blue) * f,
        alpha = start.alpha + (stop.alpha - start.alpha) * f
    )
}

/**
 * Hardware-accelerated, zero-recomposition 60/120 FPS fluid interactive scrub bar supporting three designs:
 * 1. [ProgressBarStyle.SIMPLE]: Clean linear Zune gradient bar with glowing playhead thumb.
 * 2. [ProgressBarStyle.WAVY]: Google Pixel-inspired animated sinusoidal wave bar that flows while playing.
 * 3. [ProgressBarStyle.FREQUENCY_DIAGRAM]: Plexamp-inspired symmetric audio pitch & frequency waveform diagram.
 *
 * Performance Architecture:
 * - All 60/120 Hz state reads (`interpolatedPositionMs`, `wavePhase`, `scrubFraction`) are deferred strictly
 *   to the GPU `drawWithCache` / `onDrawBehind` phase inside an offscreen `Modifier.graphicsLayer`,
 *   eliminating Composition and Layout invalidations during playback and scrubbing.
 * - Pre-allocates and resets a single `Path` instance and caches `Brush` shaders across frames.
 * - Quantizes elapsed timestamp text (`1 Hz`) and accessibility semantics (`2%` steps) via `derivedStateOf`
 *   so the main thread never experiences Semantics or Text layout thrashing.
 */
@Composable
fun ZuneSmoothProgressBar(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    style: ProgressBarStyle,
    trackKey: String,
    visualizerBands: List<Float>,
    onSeekTo: (Long) -> Unit,
    onStyleChange: ((ProgressBarStyle) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val currentOnSeekTo by rememberUpdatedState(onSeekTo)
    val currentSafeDuration by rememberUpdatedState(safeDuration)
    val currentVisualizerBands by rememberUpdatedState(visualizerBands)
    val currentIsPlaying by rememberUpdatedState(isPlaying)

    // Interactive scrubbing state
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    // Post-release seek hold-off to prevent snap-back while ExoPlayer asynchronously seeks
    var settledFraction by remember { mutableFloatStateOf(-1f) }
    var settledRealtimeMs by remember { mutableLongStateOf(0L) }

    // Frame-rate interpolated playback position (read ONLY in Draw phase or derived 1Hz state)
    var interpolatedPositionMs by remember { mutableLongStateOf(positionMs.coerceIn(0L, safeDuration)) }
    var anchorPositionMs by remember { mutableLongStateOf(positionMs.coerceIn(0L, safeDuration)) }
    var anchorRealtimeMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    // Continuous wave phase for Pixel Wavy style (read ONLY in Draw phase)
    var wavePhase by remember { mutableFloatStateOf(0f) }

    // Reset settle state when track changes
    LaunchedEffect(trackKey) {
        settledFraction = -1f
        settledRealtimeMs = 0L
        anchorPositionMs = positionMs.coerceIn(0L, safeDuration)
        anchorRealtimeMs = SystemClock.elapsedRealtime()
        interpolatedPositionMs = anchorPositionMs
    }

    // Re-anchor when positionMs updates from player manager
    LaunchedEffect(positionMs, durationMs, isPlaying, isBuffering) {
        val clampedIncoming = positionMs.coerceIn(0L, safeDuration)
        val now = SystemClock.elapsedRealtime()
        val withinSettleWindow = settledFraction >= 0f && (now - settledRealtimeMs) < 3500L
        if (withinSettleWindow) {
            val targetMs = (settledFraction * safeDuration).toLong()
            if (!isBuffering && abs(clampedIncoming - targetMs) <= 1800L) {
                settledFraction = -1f
                anchorPositionMs = clampedIncoming
                anchorRealtimeMs = now
                interpolatedPositionMs = clampedIncoming
            }
        } else {
            settledFraction = -1f
            val backwardDelta = interpolatedPositionMs - clampedIncoming
            if (!isPlaying || backwardDelta !in 1L..180L) {
                anchorPositionMs = clampedIncoming
                anchorRealtimeMs = now
                interpolatedPositionMs = clampedIncoming
            }
        }
    }

    // Energy-efficient frame loop — updates state consumed exclusively inside drawWithCache
    LaunchedEffect(isPlaying, isBuffering, isScrubbing, style, safeDuration) {
        if (!isPlaying || isBuffering) return@LaunchedEffect
        var lastRealtimeMs = SystemClock.elapsedRealtime()
        val frameDelayMs = if (style == ProgressBarStyle.WAVY) 180L else 500L
        val minPositionStepMs = if (style == ProgressBarStyle.WAVY) 150L else 350L
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val dtSeconds = ((now - lastRealtimeMs) / 1000f).coerceIn(0.01f, 0.60f)
            lastRealtimeMs = now

            if (style == ProgressBarStyle.WAVY) {
                wavePhase = (wavePhase + dtSeconds * 3.2f) % (2f * PI.toFloat())
            }

            if (!isScrubbing) {
                val targetPos = if (settledFraction >= 0f && (now - settledRealtimeMs) < 3500L) {
                    val baseMs = (settledFraction * safeDuration).toLong()
                    (baseMs + (now - settledRealtimeMs)).coerceIn(0L, safeDuration)
                } else {
                    val elapsedSinceAnchor = (now - anchorRealtimeMs).coerceAtLeast(0L)
                    (anchorPositionMs + elapsedSinceAnchor).coerceIn(0L, safeDuration)
                }
                if (abs(targetPos - interpolatedPositionMs) >= minPositionStepMs) {
                    interpolatedPositionMs = targetPos
                }
            }
            kotlinx.coroutines.delay(frameDelayMs)
        }
    }

    // Helper that resolves current playback fraction without triggering Composition when called inside DrawScope
    val resolveFraction: () -> Float = remember(safeDuration) {
        {
            when {
                isScrubbing -> scrubFraction.coerceIn(0f, 1f)
                settledFraction >= 0f && (SystemClock.elapsedRealtime() - settledRealtimeMs) < 3500L -> {
                    settledFraction.coerceIn(0f, 1f)
                }
                else -> (interpolatedPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    // Quantized 1Hz elapsed seconds for the timestamp label (recomputes at most once per second unless scrubbing)
    val displayedElapsedSeconds by remember(safeDuration) {
        derivedStateOf {
            val frac = resolveFraction()
            ((frac * safeDuration).toLong().coerceIn(0L, safeDuration)) / 1000L
        }
    }

    // Quantized semantics fraction (50 steps = 2% increments) to prevent Accessibility Semantics ANRs
    val quantizedSemanticFraction by remember(safeDuration) {
        derivedStateOf {
            val frac = resolveFraction()
            ((frac * 50f).roundToInt() / 50f).coerceIn(0f, 1f)
        }
    }

    // Smooth visual animations for thumb scale and Pixel wave amplitude (read inside DrawScope)
    val scrubScaleState = animateFloatAsState(
        targetValue = if (isScrubbing) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "scrub_scale"
    )

    val waveAmplitudeState = animateFloatAsState(
        targetValue = when {
            style != ProgressBarStyle.WAVY -> 0f
            isScrubbing -> 1.15f
            isPlaying && !isBuffering -> 1.0f
            else -> 0.0f
        },
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "wave_amplitude"
    )

    val activeSkinMode = ZuneThemeColorController.activeSkinMode
    val isDuneSkin = activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    val primaryColor = ZunePink
    val glowColor = if (isDuneSkin) ZuneCyan else ZunePinkGlow
    val secondaryColor = ZuneOrange
    val goldColor = PlexGold
    val cyanColor = ZuneCyan
    val trackBgColor = ZuneSurfaceHighlight
    val whiteColor = if (isDuneSkin) ZuneCyan else ZuneWhite

    // Precompute deterministic Plexamp frequency/pitch diagram & colors once per track
    val frequencySamples = remember(trackKey, safeDuration) {
        generateTrackFrequencyDiagram(trackKey = trackKey, durationMs = safeDuration, barCount = 68)
    }
    val precomputedPitchColors = remember(frequencySamples, primaryColor, secondaryColor, goldColor, cyanColor) {
        Array(frequencySamples.size) { i ->
            pitchRatioToColor(
                pitchRatio = frequencySamples[i].pitchRatio,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor,
                highFreqColor = goldColor,
                peakCyanColor = cyanColor
            )
        }
    }
    val precomputedLowerPitchColors = remember(precomputedPitchColors) {
        Array(precomputedPitchColors.size) { i ->
            precomputedPitchColors[i].copy(alpha = 0.48f)
        }
    }

    // Reusable Path instance so WAVY mode allocates zero objects during 60/120fps drawing
    val reusableWavePath = remember { Path() }

    val density = LocalDensity.current
    val horizontalPadPx = with(density) { 10.dp.toPx() }

    Column(modifier = modifier.fillMaxWidth()) {
        // Hardware-Accelerated Interactive Scrub Layer (48.dp touch target)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .graphicsLayer {
                    // Dedicated hardware RenderNode layer isolates 60/120fps draw invalidations
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .semantics(mergeDescendants = true) {
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = quantizedSemanticFraction,
                        range = 0f..1f
                    )
                    setProgress { targetValue ->
                        val clamped = targetValue.coerceIn(0f, 1f)
                        settledFraction = clamped
                        settledRealtimeMs = SystemClock.elapsedRealtime()
                        currentOnSeekTo((clamped * currentSafeDuration).toLong())
                        true
                    }
                }
                .pointerInput(trackKey) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val usableWidth = (size.width.toFloat() - horizontalPadPx * 2f).coerceAtLeast(1f)
                        val initialFrac = ((down.position.x - horizontalPadPx) / usableWidth).coerceIn(0f, 1f)
                        isScrubbing = true
                        scrubFraction = initialFrac
                        down.consume()

                        var latestFrac = initialFrac
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull()
                            if (change != null && change.pressed) {
                                latestFrac = ((change.position.x - horizontalPadPx) / usableWidth).coerceIn(0f, 1f)
                                scrubFraction = latestFrac
                                change.consume()
                            }
                        } while (event.changes.any { it.pressed })

                        settledFraction = latestFrac
                        settledRealtimeMs = SystemClock.elapsedRealtime()
                        val targetMs = (latestFrac * currentSafeDuration).toLong().coerceIn(0L, currentSafeDuration)
                        anchorPositionMs = targetMs
                        anchorRealtimeMs = settledRealtimeMs
                        interpolatedPositionMs = targetMs
                        isScrubbing = false
                        currentOnSeekTo(targetMs)
                    }
                }
                .testTag("track_scrub_bar"),
            contentAlignment = Alignment.Center
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .drawWithCache {
                        val leftX = horizontalPadPx
                        val rightX = (size.width - horizontalPadPx).coerceAtLeast(leftX + 1f)
                        val trackWidth = (rightX - leftX).coerceAtLeast(1f)
                        val centerY = size.height / 2f

                        val activeBrush = Brush.horizontalGradient(
                            colors = listOf(primaryColor, secondaryColor, goldColor),
                            startX = leftX,
                            endX = rightX
                        )

                        val baseSimpleStrokePx = 4.dp.toPx()
                        val extraSimpleStrokePx = 2.5.dp.toPx()
                        val bloomAddPx = 6.dp.toPx()
                        val baseThumbRadiusPx = 7.dp.toPx()
                        val extraThumbRadiusPx = 3.5.dp.toPx()
                        val innerThumbInsetPx = 2.5.dp.toPx()

                        val maxWaveBaseAmpPx = 5.5.dp.toPx()
                        val wavelengthPx = 28.dp.toPx()
                        val baseWaveStrokePx = 3.5.dp.toPx()
                        val extraWaveStrokePx = 1.2.dp.toPx()
                        val thumbGapPx = 7.dp.toPx()
                        val unplayedWaveStrokePx = 3.dp.toPx()
                        val waveStepPx = 3.dp.toPx().coerceAtLeast(2.5f)
                        val edgeTaperPx = 12.dp.toPx()
                        val waveGlowAddPx = 5.dp.toPx()
                        val basePillWidthPx = 4.5.dp.toPx()
                        val extraPillWidthPx = 2.5.dp.toPx()
                        val basePillHeightPx = 18.dp.toPx()
                        val extraPillHeightPx = 7.dp.toPx()
                        val pillHaloAddPx = 6.dp.toPx()

                        val barCount = frequencySamples.size
                        val slotWidth = trackWidth / barCount.toFloat()
                        val barWidth = (slotWidth * 0.64f).coerceIn(2.dp.toPx(), 6.dp.toPx())
                        val barCorner = CornerRadius(barWidth / 2f, barWidth / 2f)
                        val maxUpperHeight = size.height * 0.54f
                        val maxLowerHeight = size.height * 0.30f
                        val minUpperPx = 2.5.dp.toPx()
                        val minLowerPx = 1.8.dp.toPx()
                        val centerGap = 1.2.dp.toPx()
                        val unplayedUpperColor = trackBgColor.copy(alpha = 0.72f)
                        val unplayedLowerColor = trackBgColor.copy(alpha = 0.34f)
                        val baseCursorWidthPx = 2.8.dp.toPx()
                        val extraCursorWidthPx = 1.6.dp.toPx()
                        val cursorHaloAddPx = 4.dp.toPx()

                        onDrawBehind {
                            val currentFraction = resolveFraction()
                            val scrubScale = scrubScaleState.value
                            val playheadX = leftX + trackWidth * currentFraction

                            when (style) {
                                ProgressBarStyle.SIMPLE -> {
                                    val strokePx = baseSimpleStrokePx + scrubScale * extraSimpleStrokePx
                                    drawLine(
                                        color = trackBgColor,
                                        start = Offset(leftX, centerY),
                                        end = Offset(rightX, centerY),
                                        strokeWidth = strokePx,
                                        cap = StrokeCap.Round
                                    )

                                    if (playheadX > leftX + 1f) {
                                        drawLine(
                                            brush = activeBrush,
                                            start = Offset(leftX, centerY),
                                            end = Offset(playheadX, centerY),
                                            strokeWidth = strokePx + bloomAddPx,
                                            cap = StrokeCap.Round,
                                            alpha = 0.24f + scrubScale * 0.16f
                                        )
                                        drawLine(
                                            brush = activeBrush,
                                            start = Offset(leftX, centerY),
                                            end = Offset(playheadX, centerY),
                                            strokeWidth = strokePx,
                                            cap = StrokeCap.Round
                                        )
                                    }

                                    val thumbRadius = baseThumbRadiusPx + scrubScale * extraThumbRadiusPx
                                    if (scrubScale > 0.01f) {
                                        drawCircle(
                                            color = glowColor.copy(alpha = 0.32f * scrubScale),
                                            radius = thumbRadius + baseThumbRadiusPx * scrubScale,
                                            center = Offset(playheadX, centerY)
                                        )
                                    }
                                    drawCircle(
                                        color = whiteColor,
                                        radius = thumbRadius,
                                        center = Offset(playheadX, centerY)
                                    )
                                    drawCircle(
                                        color = primaryColor,
                                        radius = (thumbRadius - innerThumbInsetPx).coerceAtLeast(2f),
                                        center = Offset(playheadX, centerY)
                                    )
                                }

                                ProgressBarStyle.WAVY -> {
                                    val waveAmp = maxWaveBaseAmpPx * waveAmplitudeState.value
                                    val currentPhase = wavePhase
                                    val strokePx = baseWaveStrokePx + scrubScale * extraWaveStrokePx

                                    val unplayedStartX = (playheadX + thumbGapPx).coerceAtMost(rightX)
                                    if (unplayedStartX < rightX) {
                                        drawLine(
                                            color = trackBgColor,
                                            start = Offset(unplayedStartX, centerY),
                                            end = Offset(rightX, centerY),
                                            strokeWidth = unplayedWaveStrokePx,
                                            cap = StrokeCap.Round
                                        )
                                    }

                                    val playedEndX = (playheadX - thumbGapPx * 0.6f).coerceAtLeast(leftX)
                                    if (playedEndX > leftX + 1f) {
                                        if (waveAmp <= 0.4f) {
                                            drawLine(
                                                brush = activeBrush,
                                                start = Offset(leftX, centerY),
                                                end = Offset(playedEndX, centerY),
                                                strokeWidth = strokePx,
                                                cap = StrokeCap.Round
                                            )
                                        } else {
                                            reusableWavePath.reset()
                                            var x = leftX
                                            var isFirst = true
                                            while (x <= playedEndX) {
                                                val distFromStart = (x - leftX).coerceAtLeast(0f)
                                                val distFromEnd = (playedEndX - x).coerceAtLeast(0f)
                                                val taper = (minOf(distFromStart, distFromEnd) / edgeTaperPx).coerceIn(0.15f, 1f)
                                                val angle = ((x - leftX) / wavelengthPx) * (2f * PI.toFloat()) - currentPhase
                                                val y = centerY + sin(angle) * waveAmp * taper
                                                if (isFirst) {
                                                    reusableWavePath.moveTo(x, y)
                                                    isFirst = false
                                                } else {
                                                    reusableWavePath.lineTo(x, y)
                                                }
                                                x += waveStepPx
                                            }
                                            val finalAngle = ((playedEndX - leftX) / wavelengthPx) * (2f * PI.toFloat()) - currentPhase
                                            val finalY = centerY + sin(finalAngle) * waveAmp * 0.25f
                                            reusableWavePath.lineTo(playedEndX, finalY)

                                            drawPath(
                                                path = reusableWavePath,
                                                brush = activeBrush,
                                                style = Stroke(width = strokePx + waveGlowAddPx, cap = StrokeCap.Round),
                                                alpha = 0.22f
                                            )
                                            drawPath(
                                                path = reusableWavePath,
                                                brush = activeBrush,
                                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                            )
                                        }
                                    }

                                    val pillWidth = basePillWidthPx + scrubScale * extraPillWidthPx
                                    val pillHeight = basePillHeightPx + scrubScale * extraPillHeightPx
                                    if (scrubScale > 0.01f) {
                                        drawRoundRect(
                                            color = glowColor.copy(alpha = 0.35f * scrubScale),
                                            topLeft = Offset(
                                                playheadX - (pillWidth + pillHaloAddPx) / 2f,
                                                centerY - (pillHeight + pillHaloAddPx) / 2f
                                            ),
                                            size = Size(pillWidth + pillHaloAddPx, pillHeight + pillHaloAddPx),
                                            cornerRadius = CornerRadius(pillWidth, pillWidth)
                                        )
                                    }
                                    drawRoundRect(
                                        color = whiteColor,
                                        topLeft = Offset(playheadX - pillWidth / 2f, centerY - pillHeight / 2f),
                                        size = Size(pillWidth, pillHeight),
                                        cornerRadius = CornerRadius(pillWidth / 2f, pillWidth / 2f)
                                    )
                                }

                                ProgressBarStyle.FREQUENCY_DIAGRAM -> {
                                    val playheadBarIndex = (currentFraction * (barCount - 1)).toInt().coerceIn(0, barCount - 1)
                                    val bands = currentVisualizerBands
                                    val playingNow = currentIsPlaying
                                    val liveEnergy = if (playingNow && bands.isNotEmpty()) {
                                        var sum = 0f
                                        for (b in bands) sum += b
                                        (sum / bands.size).coerceIn(0.1f, 1.0f)
                                    } else {
                                        0f
                                    }

                                    for (i in 0 until barCount) {
                                        val sample = frequencySamples[i]
                                        val barCenterX = leftX + (i + 0.5f) * slotWidth
                                        val isPlayed = i <= playheadBarIndex
                                        val distFromPlayhead = abs(i - playheadBarIndex)

                                        val liveBoost = if (playingNow && distFromPlayhead <= 2) {
                                            1.0f + (3 - distFromPlayhead) * 0.06f * liveEnergy
                                        } else {
                                            1.0f
                                        }
                                        val scrubBoost = if (scrubScale > 0.01f && distFromPlayhead <= 2) {
                                            1.0f + (3 - distFromPlayhead) * 0.08f * scrubScale
                                        } else {
                                            1.0f
                                        }

                                        val effectiveAmp = (sample.amplitude * liveBoost * scrubBoost).coerceIn(0.12f, 1.0f)
                                        val upperH = (maxUpperHeight * effectiveAmp).coerceAtLeast(minUpperPx)
                                        val lowerH = (maxLowerHeight * effectiveAmp).coerceAtLeast(minLowerPx)

                                        val upperColor = if (isPlayed) precomputedPitchColors[i] else unplayedUpperColor
                                        val lowerColor = if (isPlayed) precomputedLowerPitchColors[i] else unplayedLowerColor

                                        drawRoundRect(
                                            color = upperColor,
                                            topLeft = Offset(barCenterX - barWidth / 2f, centerY - centerGap / 2f - upperH),
                                            size = Size(barWidth, upperH),
                                            cornerRadius = barCorner
                                        )

                                        drawRoundRect(
                                            color = lowerColor,
                                            topLeft = Offset(barCenterX - barWidth / 2f, centerY + centerGap / 2f),
                                            size = Size(barWidth, lowerH),
                                            cornerRadius = barCorner
                                        )
                                    }

                                    val cursorWidth = baseCursorWidthPx + scrubScale * extraCursorWidthPx
                                    val cursorHeight = size.height * (0.86f + scrubScale * 0.12f)
                                    drawRoundRect(
                                        color = glowColor.copy(alpha = 0.40f),
                                        topLeft = Offset(
                                            playheadX - (cursorWidth + cursorHaloAddPx) / 2f,
                                            centerY - cursorHeight / 2f
                                        ),
                                        size = Size(cursorWidth + cursorHaloAddPx, cursorHeight),
                                        cornerRadius = CornerRadius(cursorWidth, cursorWidth)
                                    )
                                    drawRoundRect(
                                        color = whiteColor,
                                        topLeft = Offset(playheadX - cursorWidth / 2f, centerY - cursorHeight / 2f),
                                        size = Size(cursorWidth, cursorHeight),
                                        cornerRadius = CornerRadius(cursorWidth / 2f, cursorWidth / 2f)
                                    )
                                }
                            }
                        }
                    }
            )
        }

        // Bottom Row: Elapsed Time (1Hz quantized) • Interactive Style Switcher Pills • Total Duration
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatTime(displayedElapsedSeconds * 1000L),
                style = MaterialTheme.typography.labelSmall,
                color = if (isScrubbing) ZunePinkGlow else ZuneTextSecondary,
                fontWeight = if (isScrubbing) FontWeight.Bold else FontWeight.Normal,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("progress_bar_elapsed_time")
            )

            if (onStyleChange != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(ZuneSurfaceVariant.copy(alpha = 0.65f))
                        .border(
                            width = 0.5.dp,
                            color = Color.White.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(10.dp)
                        )
                        .padding(horizontal = 3.dp, vertical = 2.dp)
                        .testTag("now_playing_progress_style_switcher"),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ProgressBarStyle.entries.forEach { option ->
                        val isSelected = option == style
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (isSelected) ZunePink.copy(alpha = 0.28f) else Color.Transparent
                                )
                                .clickable { onStyleChange(option) }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                .testTag("progress_style_chip_${option.id}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = option.displayShortLabel(activeSkinMode).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 8.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) (if (isDuneSkin) ZuneCyan else ZuneWhite) else ZuneTextTertiary,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
                }
            }

            Text(
                text = formatTime(safeDuration),
                style = MaterialTheme.typography.labelSmall,
                color = ZuneTextTertiary,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("progress_bar_total_time")
            )
        }
    }
}

/**
 * Interactive selector card used in [PlaybackSettingsSheet] and [PlexServerScreen] so users can
 * preview and pick between Simple Bar, Pixel Wavy Bar, and Plexamp Pitch/Frequency Diagram.
 */
@Composable
fun ProgressBarStyleSelectorCard(
    selectedStyle: ProgressBarStyle,
    onSelectStyle: (ProgressBarStyle) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = ZuneSurface,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("playback_sheet_progress_style_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ProgressBarStyle.entries.forEach { option ->
                val isSelected = option == selectedStyle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) ZunePink.copy(alpha = 0.16f) else ZuneSurfaceVariant.copy(alpha = 0.65f)
                        )
                        .border(
                            width = if (isSelected) 1.dp else 0.5.dp,
                            color = if (isSelected) ZunePink else Color.White.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable { onSelectStyle(option) }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("settings_progress_style_${option.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val activeSkinMode = ZuneThemeColorController.activeSkinMode
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = option.displayTitle(activeSkinMode),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (isSelected) ZuneWhite else ZuneTextPrimary,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = option.displaySubtitle(activeSkinMode),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            fontSize = 11.sp
                        )
                    }

                    ProgressBarMiniPreview(
                        style = option,
                        isSelected = isSelected,
                        modifier = Modifier
                            .width(78.dp)
                            .height(28.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgressBarMiniPreview(
    style: ProgressBarStyle,
    isSelected: Boolean,
    modifier: Modifier = Modifier
) {
    val activeColor = if (isSelected) ZunePink else ZuneTextSecondary
    val accentColor = if (isSelected) PlexGold else ZuneTextTertiary
    val trackColor = ZuneSurfaceHighlight
    val previewPath = remember { Path() }

    Canvas(
        modifier = modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
        }
    ) {
        val midY = size.height / 2f
        val splitX = size.width * 0.62f

        when (style) {
            ProgressBarStyle.SIMPLE -> {
                drawLine(
                    color = trackColor,
                    start = Offset(4f, midY),
                    end = Offset(size.width - 4f, midY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    brush = Brush.horizontalGradient(listOf(activeColor, accentColor)),
                    start = Offset(4f, midY),
                    end = Offset(splitX, midY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = ZuneWhite,
                    radius = 4.5.dp.toPx(),
                    center = Offset(splitX, midY)
                )
            }

            ProgressBarStyle.WAVY -> {
                drawLine(
                    color = trackColor,
                    start = Offset(splitX + 4.dp.toPx(), midY),
                    end = Offset(size.width - 4f, midY),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
                previewPath.reset()
                val amp = 4.dp.toPx()
                val waveLen = 14.dp.toPx()
                var x = 4f
                previewPath.moveTo(x, midY)
                while (x <= splitX - 3.dp.toPx()) {
                    val y = midY + sin(((x - 4f) / waveLen) * (2f * PI.toFloat())) * amp
                    previewPath.lineTo(x, y)
                    x += 2f
                }
                drawPath(
                    path = previewPath,
                    brush = Brush.horizontalGradient(listOf(activeColor, accentColor)),
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                )
                drawRoundRect(
                    color = ZuneWhite,
                    topLeft = Offset(splitX - 1.5.dp.toPx(), midY - 6.dp.toPx()),
                    size = Size(3.dp.toPx(), 12.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
            }

            ProgressBarStyle.FREQUENCY_DIAGRAM -> {
                val heights = floatArrayOf(0.30f, 0.55f, 0.85f, 0.62f, 0.95f, 0.45f, 0.78f, 0.90f, 0.40f, 0.68f, 0.50f, 0.32f)
                val count = heights.size
                val slot = (size.width - 6f) / count
                val bw = (slot * 0.6f).coerceAtLeast(2f)
                for (i in 0 until count) {
                    val cx = 3f + (i + 0.5f) * slot
                    val h = heights[i] * (size.height * 0.48f)
                    val played = cx <= splitX
                    val col = if (played) {
                        if (heights[i] > 0.75f) accentColor else activeColor
                    } else {
                        trackColor
                    }
                    drawRoundRect(
                        color = col,
                        topLeft = Offset(cx - bw / 2f, midY - h),
                        size = Size(bw, h * 1.65f),
                        cornerRadius = CornerRadius(bw / 2f, bw / 2f)
                    )
                }
            }
        }
    }
}
