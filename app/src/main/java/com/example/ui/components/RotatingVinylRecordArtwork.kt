package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZunePink
import kotlin.math.cos
import kotlin.math.sin

/**
 * Photorealistic rotating 12-inch LP vinyl record framing the active track's album artwork as the
 * spinning center label.
 *
 * Features:
 * - GPU-accelerated smooth rotation (`~28°/s`, 12.8s per revolution) using `Animatable` with
 *   natural inertial coast-down on pause (never snaps back to `0°`).
 * - Deep pressed-vinyl disc with concentric micro-grooves, lead-in/run-out tracks, and metallic
 *   center spindle hole.
 * - Fixed overhead anisotropic bowtie specular sheen so the spinning grooves shimmer realistically
 *   under studio light.
 * - Optional brushed-metal S-curved tonearm that gently engages onto the outer groove during
 *   playback and parks slightly outward when paused.
 */
@Composable
fun RotatingVinylRecordArtwork(
    isPlaying: Boolean,
    isDuneSkin: Boolean,
    modifier: Modifier = Modifier,
    showTonearm: Boolean = true,
    recordTestTag: String = "now_playing_vinyl_record",
    artworkContent: @Composable BoxScope.() -> Unit
) {
    val accentGold = if (isDuneSkin) DuneErgSandstone else PlexGold
    val accentWarm = if (isDuneSkin) DuneSpiceOrange else ZunePink

    // Continuous GPU-only platter rotation: spins smoothly when playing, coasts gently to a stop on pause
    val platterRotation = remember { Animatable(0f) }

    LaunchedEffect(isPlaying) {
        val currentMod = ((platterRotation.value % 360f) + 360f) % 360f
        platterRotation.snapTo(currentMod)
        if (isPlaying) {
            platterRotation.animateTo(
                targetValue = currentMod + 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 12_800, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                )
            )
        } else {
            // Subtle inertial platter coast-down on pause
            platterRotation.animateTo(
                targetValue = currentMod + 10f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
            )
        }
    }

    // Tonearm swing angle (0f = parked just off edge, 1f = stylus seated cleanly in the outer groove)
    val tonearmEngagement by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing),
        label = "vinyl_tonearm_engagement"
    )

    Box(
        modifier = modifier.testTag(recordTestTag),
        contentAlignment = Alignment.Center
    ) {
        // 1. Soft turntable platter drop shadow + warm ambient halo
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerR = size.minDimension * 0.50f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.72f),
                        accentGold.copy(alpha = 0.22f),
                        accentWarm.copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = outerR
                ),
                radius = outerR,
                center = center
            )
        }

        // 2. Rotating Vinyl Disc + Micro-Grooves + Center Album Label + Spindle
        Box(
            modifier = Modifier
                .fillMaxSize(0.94f)
                .graphicsLayer { rotationZ = platterRotation.value % 360f },
            contentAlignment = Alignment.Center
        ) {
            // Pressed black vinyl grooves (rotates with platter)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val discR = size.minDimension / 2f
                val labelR = discR * 0.57f

                // Deep obsidian pressed-vinyl substrate
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to Color(0xFF141419),
                            0.57f to Color(0xFF0A0A0D),
                            0.72f to Color(0xFF18181F),
                            0.85f to Color(0xFF0C0C10),
                            0.96f to Color(0xFF1A1A22),
                            1.00f to Color(0xFF070709)
                        ),
                        center = center,
                        radius = discR
                    ),
                    radius = discR,
                    center = center
                )

                // Concentric vinyl micro-grooves + track gap dividers
                val grooveCount = if (discR > 160f) 24 else 12
                val grooveStart = labelR * 1.08f
                val grooveEnd = discR * 0.965f
                val step = (grooveEnd - grooveStart) / grooveCount.coerceAtLeast(1)
                for (g in 0 until grooveCount) {
                    val r = grooveStart + g * step
                    val isTrackGap = (g == grooveCount / 3) || (g == (grooveCount * 2) / 3)
                    val grooveAlpha = when {
                        isTrackGap -> 0.24f
                        g % 3 == 0 -> 0.15f
                        g % 2 == 0 -> 0.09f
                        else -> 0.05f
                    }
                    val grooveColor = if (isTrackGap) Color(0xFF020204) else Color.White.copy(alpha = grooveAlpha)
                    drawCircle(
                        color = grooveColor,
                        radius = r,
                        center = center,
                        style = Stroke(width = if (isTrackGap) 1.5.dp.toPx() else 0.7.dp.toPx())
                    )
                }

                // Subtle rotating sheen flecks on the vinyl ridges so rotation is visibly unmistakable
                val dotAngleRad = 0.55f
                val dotRadius = (grooveStart + grooveEnd) * 0.5f
                val markerX = center.x + cos(dotAngleRad) * dotRadius
                val markerY = center.y + sin(dotAngleRad) * dotRadius
                drawCircle(
                    color = accentGold.copy(alpha = 0.22f),
                    radius = (discR * 0.018f).coerceAtLeast(1.5f),
                    center = Offset(markerX, markerY)
                )

                // Glossy run-out dead-wax band around center label
                drawCircle(
                    color = Color.White.copy(alpha = 0.11f),
                    radius = labelR * 1.045f,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )

                // Outer edge rim highlight
                drawCircle(
                    color = accentGold.copy(alpha = 0.34f),
                    radius = discR - 0.8.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.3.dp.toPx())
                )
            }

            // Center Circular Album Art Label (57% of disc diameter)
            Box(
                modifier = Modifier
                    .fillMaxSize(0.57f)
                    .clip(CircleShape)
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                accentGold.copy(alpha = 0.85f),
                                accentWarm.copy(alpha = 0.65f),
                                accentGold.copy(alpha = 0.45f)
                            )
                        ),
                        shape = CircleShape
                    )
                    .background(Color(0xFF141418)),
                contentAlignment = Alignment.Center
            ) {
                artworkContent()

                // Delicate matte paper label crease & center brushed-metal spindle hole
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val labelR = size.minDimension / 2f

                    // Inner paper-label stamp ring
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.24f),
                        radius = labelR * 0.88f,
                        center = center,
                        style = Stroke(width = 0.9.dp.toPx())
                    )

                    // Center machined spindle collar & dark bore
                    val collarR = (labelR * 0.18f).coerceAtLeast(4.5.dp.toPx())
                    val boreR = (labelR * 0.105f).coerceAtLeast(2.5.dp.toPx())
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF44444D), Color(0xFF19191F)),
                            center = center,
                            radius = collarR
                        ),
                        radius = collarR,
                        center = center
                    )
                    drawCircle(
                        color = accentGold.copy(alpha = 0.55f),
                        radius = collarR,
                        center = center,
                        style = Stroke(width = 1.dp.toPx())
                    )
                    drawCircle(
                        color = Color(0xFF050507),
                        radius = boreR,
                        center = center
                    )
                }
            }
        }

        // 3. Fixed Studio Anisotropic Bowtie Vinyl Specular Sheen (does NOT rotate with platter)
        Canvas(modifier = Modifier.fillMaxSize(0.94f)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val discR = size.minDimension / 2f
            val ringMidR = discR * 0.785f
            val ringStroke = discR * 0.41f
            drawCircle(
                brush = Brush.sweepGradient(
                    colorStops = arrayOf(
                        0.00f to Color.Transparent,
                        0.08f to Color.White.copy(alpha = 0.13f),
                        0.15f to Color.Transparent,
                        0.48f to Color.Transparent,
                        0.58f to Color.White.copy(alpha = 0.11f),
                        0.66f to Color.Transparent,
                        1.00f to Color.Transparent
                    ),
                    center = center
                ),
                radius = ringMidR,
                center = center,
                style = Stroke(width = ringStroke)
            )
        }

        // 4. Sleek Brushed-Metal Turntable Tonearm (top-right pivot, gently engages groove when playing)
        if (showTonearm) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val pivot = Offset(w * 0.89f, h * 0.13f)
                val armLength = size.minDimension * 0.50f
                // Engaged: swings inward over outer grooves (+22°); Parked: swings slightly outward (+4°)
                val swingDeg = 4f + tonearmEngagement * 18f

                // Pivot gimbal mount base
                val baseR = (size.minDimension * 0.068f).coerceAtLeast(10.dp.toPx())
                drawCircle(
                    color = Color.Black.copy(alpha = 0.55f),
                    radius = baseR * 1.15f,
                    center = pivot + Offset(1.5.dp.toPx(), 2.dp.toPx())
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF6B6B76), Color(0xFF2A2A32), Color(0xFF141418)),
                        center = pivot,
                        radius = baseR
                    ),
                    radius = baseR,
                    center = pivot
                )
                drawCircle(
                    color = accentGold.copy(alpha = 0.60f),
                    radius = baseR,
                    center = pivot,
                    style = Stroke(width = 1.dp.toPx())
                )

                // Rotating tonearm tube + angled cartridge headshell
                rotate(degrees = swingDeg, pivot = pivot) {
                    val elbow = Offset(pivot.x - armLength * 0.04f, pivot.y + armLength * 0.70f)
                    val tip = Offset(pivot.x - armLength * 0.24f, pivot.y + armLength * 0.96f)

                    // Soft tonearm shadow
                    val shadowPath = Path().apply {
                        moveTo(pivot.x + 2.dp.toPx(), pivot.y + 3.dp.toPx())
                        quadraticTo(
                            elbow.x + 2.dp.toPx(),
                            elbow.y + 3.dp.toPx(),
                            tip.x + 2.dp.toPx(),
                            tip.y + 3.dp.toPx()
                        )
                    }
                    drawPath(
                        path = shadowPath,
                        color = Color.Black.copy(alpha = 0.42f),
                        style = Stroke(width = 4.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    // Metallic S-curved arm wand
                    val armPath = Path().apply {
                        moveTo(pivot.x, pivot.y)
                        quadraticTo(elbow.x, elbow.y, tip.x, tip.y)
                    }
                    drawPath(
                        path = armPath,
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFFD6D6DE), Color(0xFF8C8C98), Color(0xFFEAEAF2)),
                            start = pivot,
                            end = tip
                        ),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    // Matte obsidian headshell cartridge + luminous stylus tip
                    val headshellStart = Offset(
                        tip.x + (elbow.x - tip.x) * 0.16f,
                        tip.y + (elbow.y - tip.y) * 0.16f
                    )
                    drawLine(
                        color = Color(0xFF1F1F26),
                        start = headshellStart,
                        end = tip,
                        strokeWidth = 6.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCircle(
                        color = if (isPlaying) accentGold else Color(0xFF7A7A86),
                        radius = 2.4.dp.toPx(),
                        center = tip
                    )
                }

                // Center bearing cap on pivot
                drawCircle(
                    color = accentGold.copy(alpha = 0.85f),
                    radius = baseR * 0.34f,
                    center = pivot
                )
            }
        }
    }
}
