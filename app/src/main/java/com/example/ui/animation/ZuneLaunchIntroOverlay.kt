package com.example.ui.animation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.model.AppSkinMode
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure geometry helper computing normalized [0..1] vertices as the golden Plex chevron (`>`)
 * performs a 3D perspective flip into the lower half of the ZuneAmp `Z` (`/_`) while the upper
 * horizontal bar materializes directly out of the welded top-right shoulder.
 */
internal object LaunchLogoGeometry {

    data class Quad(
        val topLeft: Offset,
        val topRight: Offset,
        val bottomRight: Offset,
        val bottomLeft: Offset
    )

    data class Frame(
        /** 7-vertex closed polygon representing the Plex chevron (`>`) morphing & flipping into the lower Z (`/_`). */
        val lowerPolygon: List<Offset>,
        /** Upper horizontal bar of the `Z` materializing right-to-left from the welded top-right corner. */
        val upperBar: Quad?,
        /** 0f..1f horizontal materialization progress of the upper bar. */
        val upperBarReveal: Float,
        /** 0f..1f intensity of the metallic edge glint as the arrow passes 90° during its 3D flip. */
        val flipEdgeFlash: Float,
        /** 0f..1f smooth color blend from Plex Gold (0f) to ZuneAmp / active skin gradient (1f). */
        val colorProgress: Float
    )

    // 7-vertex clockwise perimeter of the crisp Plex chevron (>)
    private val plexStart = listOf(
        Offset(0.26f, 0.14f), // v0: upper-arm inner top
        Offset(0.48f, 0.14f), // v1: upper-arm outer top
        Offset(0.76f, 0.50f), // v2: sharp right tip (top)
        Offset(0.76f, 0.50f), // v3: sharp right tip (bottom)
        Offset(0.48f, 0.86f), // v4: lower-arm outer bottom
        Offset(0.26f, 0.86f), // v5: lower-arm inner bottom
        Offset(0.54f, 0.50f)  // v6: inner notch
    )

    // Pre-image (horizontally un-mirrored: x -> 1 - x) of the exact lower-Z (/_) polygon matching zune_app_logo.png.
    // After the 180° Y-axis flip, these 7 vertices land exactly on:
    //   v0=(0.82, 0.305), v1=(0.60, 0.305), v2=(0.18, 0.695), v3=(0.18, 0.84),
    //   v4=(0.82, 0.84),  v5=(0.82, 0.695), v6=(0.40, 0.695)
    private val lowerZUnmirrored = listOf(
        Offset(0.18f, 0.305f), // v0 -> (0.82, 0.305) diagonal inner top
        Offset(0.40f, 0.305f), // v1 -> (0.60, 0.305) diagonal outer top
        Offset(0.82f, 0.695f), // v2 -> (0.18, 0.695) bottom-left outer bevel top
        Offset(0.82f, 0.840f), // v3 -> (0.18, 0.840) bottom-left outer bevel bottom
        Offset(0.18f, 0.840f), // v4 -> (0.82, 0.840) bottom-right bottom
        Offset(0.18f, 0.695f), // v5 -> (0.82, 0.695) bottom-right top
        Offset(0.60f, 0.695f)  // v6 -> (0.40, 0.695) inner elbow
    )

    private const val PERSPECTIVE_DEPTH = 2.6f
    private const val BAR_HEIGHT = 0.145f
    private const val Z_LEFT_X = 0.18f

    private fun lerpOffset(a: Offset, b: Offset, t: Float): Offset {
        return Offset(
            x = a.x + (b.x - a.x) * t,
            y = a.y + (b.y - a.y) * t
        )
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    /**
     * Computes the full transformed frame for [transformProgress] in [0f, 1f]:
     * - `0.00f`: crisp right-pointing Plex chevron (`>`) in Plex Gold.
     * - `0.00f..0.88f`: 3D horizontal flip (`0° -> 180°`) around vertical axis while settling
     *   into the exact lower part of `Z` (`/_`) and transitioning colors to ZuneAmp.
     * - `0.45f..1.00f`: the upper horizontal bar of `Z` materializes out of the welded top-right
     *   shoulder (`v0`) and sweeps right-to-left to complete the full geometric `Z`.
     */
    fun computeFrame(transformProgress: Float): Frame {
        val t = transformProgress.coerceIn(0f, 1f)

        // 1. 3D flip angle (0 -> PI) completes smoothly by t = 0.88 so the lower Z locks solidly
        val flipT = smoothStep(0.0f, 0.88f, t)
        val theta = flipT * PI
        val cosT = cos(theta).toFloat()
        val sinT = sin(theta).toFloat()

        // 2. Subtle metallic edge flash when crossing 90° (cosT ≈ 0)
        val flipEdgeFlash = (1f - (abs(cosT) / 0.24f)).coerceIn(0f, 1f)

        // 3. Base shape morph from Plex chevron to lower-Z pre-image synced with the flip
        val shapeT = smoothStep(0.12f, 0.90f, t)

        // Project all 7 vertices through real 3D Y-axis rotation + perspective
        val projected = List(plexStart.size) { i ->
            val base = lerpOffset(plexStart[i], lowerZUnmirrored[i], shapeT)
            val dx = base.x - 0.5f
            val dy = base.y - 0.5f
            val x3d = dx * cosT
            val z3d = dx * sinT
            val persp = PERSPECTIVE_DEPTH / (PERSPECTIVE_DEPTH - z3d)
            Offset(
                x = 0.5f + x3d * persp,
                y = 0.5f + dy * persp
            )
        }

        // 4. Materialize upper horizontal bar right-to-left directly from welded top-right shoulder v0
        val upperRaw = ((t - 0.45f) / 0.55f).coerceIn(0f, 1f)
        val upperReveal = easeOutCubic(upperRaw)
        val upperBar = if (upperReveal > 0.005f) {
            val shoulder = projected[0] // v0 arrives at (0.82, 0.305)
            val rightX = shoulder.x
            // Tiny 0.002f overlap eliminates any anti-aliased subpixel hairline at the weld seam
            val bottomY = shoulder.y + 0.002f
            val barThickness = BAR_HEIGHT * (0.45f + 0.55f * smoothStep(0f, 0.45f, upperReveal))
            val topY = (shoulder.y - barThickness).coerceAtLeast(0.16f)
            val leftX = rightX + (Z_LEFT_X - rightX) * upperReveal
            Quad(
                topLeft = Offset(leftX, topY),
                topRight = Offset(rightX, topY),
                bottomRight = Offset(rightX, bottomY),
                bottomLeft = Offset(leftX, bottomY)
            )
        } else {
            null
        }

        // 5. Color transitions smoothly from Plex Gold to ZuneAmp as the arrow flips & forges the Z
        val colorProgress = smoothStep(0.18f, 0.88f, t)

        return Frame(
            lowerPolygon = projected,
            upperBar = upperBar,
            upperBarReveal = upperReveal,
            flipEdgeFlash = flipEdgeFlash,
            colorProgress = colorProgress
        )
    }
}

private val IntroObsidianBackground = Color(0xFF0B0E15)
private val PlexGoldBright = Color(0xFFFFC63A)
private val PlexGoldCore = Color(0xFFE5A00D)
private val PlexGoldDeep = Color(0xFFC97A00)

private val ZuneLogoMagenta = Color(0xFFFF0084)
private val ZuneLogoCoral = Color(0xFFFF3D47)
private val ZuneLogoOrange = Color(0xFFFF6B00)

private val DuneLogoSpice = Color(0xFFE05A1B)
private val DuneLogoSandstone = Color(0xFFDFA858)
private val DuneLogoPoisonBlue = Color(0xFF00D8FF)

/**
 * Full-screen cinematic launch overlay:
 * 1. Golden Plex arrow slides briskly in from the left to center.
 * 2. The arrow flips in 3D to become the lower half of the Z while shifting from Plex Gold to
 *    ZuneAmp colors and materializing the upper horizontal bar directly out of the top-right shoulder.
 * 3. As soon as the Z forms, it immediately zooms into the player screen with Netflix-style
 *    chromatic light ribbons.
 */
@Composable
fun ZuneLaunchIntroOverlay(
    skinMode: AppSkinMode = AppSkinMode.ZUNE_CLASSIC,
    onZoomRevealProgress: (Float) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val slideIn = remember { Animatable(0f) }
    val transform = remember { Animatable(0f) }
    val glint = remember { Animatable(0f) }
    val zoom = remember { Animatable(0f) }

    val slideEasing = remember { CubicBezierEasing(0.16f, 1.0f, 0.30f, 1.0f) }
    val transformEasing = remember { CubicBezierEasing(0.42f, 0.0f, 0.20f, 1.0f) }
    val zoomEasing = remember { CubicBezierEasing(0.65f, 0.0f, 0.85f, 0.25f) }

    LaunchedEffect(Unit) {
        // Phase 1: Plex arrow slides smoothly in from offscreen left to center (0ms -> 340ms)
        slideIn.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 340, easing = slideEasing)
        )
        // Brief 70ms register beat so the Plex arrow reads cleanly at center
        delay(70L)

        // Phase 2: 3D flip into lower-Z + color transition + upper bar materialization (410ms -> 1050ms)
        coroutineScope {
            launch {
                transform.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 640, easing = transformEasing)
                )
            }
            launch {
                // Quick specular glint sweeps across just as the upper bar completes the Z
                delay(460L)
                glint.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 220, easing = LinearEasing)
                )
            }
        }

        // Crisp micro-beat (45ms) so the forged Z locks, then immediately launch the Netflix zoom-in
        delay(45L)

        // Phase 3: Netflix-style exponential zoom-in straight into the live player UI
        zoom.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 500, easing = zoomEasing)
        ) {
            onZoomRevealProgress(value)
        }
        onZoomRevealProgress(1f)
        onFinished()
    }

    val slide = slideIn.value
    val t = transform.value
    val g = glint.value
    val z = zoom.value

    // Backdrop holds solid obsidian until the Z rushes past the lens, then dissolves cleanly
    val backdropAlpha = 1f - ((z - 0.15f) / 0.65f).coerceIn(0f, 1f)
    // Emblem fades gently near the peak of the zoom dive so there is never a harsh cut
    val entryAlpha = (slide / 0.22f).coerceIn(0f, 1f)
    val logoAlpha = entryAlpha * (1f - ((z - 0.56f) / 0.44f).coerceIn(0f, 1f))

    val targetTopColor = if (skinMode == AppSkinMode.DUNE_ARRAKIS) DuneLogoSpice else ZuneLogoMagenta
    val targetMidColor = if (skinMode == AppSkinMode.DUNE_ARRAKIS) DuneLogoSandstone else ZuneLogoCoral
    val targetBottomColor = if (skinMode == AppSkinMode.DUNE_ARRAKIS) DuneLogoPoisonBlue else ZuneLogoOrange

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(IntroObsidianBackground.copy(alpha = backdropAlpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onZoomRevealProgress(1f)
                onFinished()
            }
            .semantics { contentDescription = "ZuneAmp launch animation" }
            .testTag("zune_launch_intro_overlay")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = logoAlpha }
        ) {
            val minDim = minOf(size.width, size.height)
            val baseLogoSize = (minDim * 0.40f).coerceIn(120f, 360f)
            val center = Offset(size.width / 2f, size.height / 2f)

            val frame = LaunchLogoGeometry.computeFrame(t)
            val colorT = frame.colorProgress

            val topColor = lerp(PlexGoldBright, targetTopColor, colorT)
            val midColor = lerp(PlexGoldCore, targetMidColor, colorT)
            val bottomColor = lerp(PlexGoldDeep, targetBottomColor, colorT)

            // Slide-in horizontal displacement: enters from offscreen left and brakes smoothly to 0f
            val slideOffsetX = -(1f - slide) * (size.width * 0.55f + baseLogoSize * 0.6f)
            val emblemCenter = Offset(center.x + slideOffsetX, center.y)

            // Subtle kinetic speed trail while the Plex arrow slides in from the left
            if (slide < 0.96f) {
                val trailAlpha = (1f - slide) * 0.42f * entryAlpha
                val trailWidth = baseLogoSize * (1.25f * (1f - slide) + 0.25f)
                val trailHeight = baseLogoSize * 0.58f
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            PlexGoldCore.copy(alpha = trailAlpha * 0.45f),
                            PlexGoldBright.copy(alpha = trailAlpha)
                        ),
                        startX = emblemCenter.x - trailWidth,
                        endX = emblemCenter.x
                    ),
                    topLeft = Offset(emblemCenter.x - trailWidth, emblemCenter.y - trailHeight / 2f),
                    size = Size(trailWidth, trailHeight),
                    blendMode = BlendMode.Plus
                )
            }

            // Ambient volumetric glow following the emblem and expanding during Netflix zoom
            val glowRadius = baseLogoSize * (0.95f + 0.35f * colorT + frame.flipEdgeFlash * 0.30f + z * 2.3f)
            val glowAlpha = (0.22f + 0.16f * colorT + frame.flipEdgeFlash * 0.18f) * (1f - z * 0.7f).coerceAtLeast(0f)
            if (glowAlpha > 0.01f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            midColor.copy(alpha = glowAlpha),
                            topColor.copy(alpha = glowAlpha * 0.45f),
                            Color.Transparent
                        ),
                        center = emblemCenter,
                        radius = glowRadius
                    ),
                    radius = glowRadius,
                    center = emblemCenter
                )
            }

            // Netflix-style chromatic light ribbons streaking outward during the zoom-in rush
            if (z > 0.03f) {
                val ribbonFade = sin((z * PI).toFloat()).coerceIn(0f, 1f)
                drawZoomRibbons(
                    center = center,
                    logoSize = baseLogoSize,
                    zoomProgress = z,
                    alphaScale = ribbonFade * 0.70f,
                    colors = listOf(topColor, midColor, PlexGoldBright, bottomColor, topColor)
                )
            }

            // Scale choreography: subtle punch as Z locks -> exponential Netflix zoom rush
            val lockPunch = 1f + 0.05f * sin((g * PI).toFloat()).coerceAtLeast(0f)
            val zoomScale = 1f + (z * z * z) * 26f + (z * 0.9f)
            val totalScale = lockPunch * zoomScale

            withTransform({
                scale(scaleX = totalScale, scaleY = totalScale, pivot = emblemCenter)
            }) {
                val left = emblemCenter.x - baseLogoSize / 2f
                val top = emblemCenter.y - baseLogoSize / 2f

                val fillBrush = Brush.linearGradient(
                    colors = listOf(topColor, midColor, bottomColor),
                    start = Offset(left + baseLogoSize * 0.18f, top + baseLogoSize * 0.16f),
                    end = Offset(left + baseLogoSize * 0.82f, top + baseLogoSize * 0.84f)
                )

                // Draw lower polygon (Plex arrow flipping smoothly into the lower Z)
                val lowerPath = Path().apply {
                    addPolygon(frame.lowerPolygon, left, top, baseLogoSize)
                }
                drawPath(path = lowerPath, brush = fillBrush, alpha = 1f)

                // Draw materializing upper horizontal bar of Z
                val upperQuad = frame.upperBar
                val upperPath = if (upperQuad != null) {
                    Path().apply { addQuad(upperQuad, left, top, baseLogoSize) }
                } else {
                    null
                }
                if (upperQuad != null && upperPath != null) {
                    val barAlpha = (frame.upperBarReveal * 1.45f).coerceIn(0f, 1f)
                    drawPath(path = upperPath, brush = fillBrush, alpha = barAlpha)

                    // Glowing materialization spark at the left-moving forging edge of the upper bar
                    if (frame.upperBarReveal in 0.02f..0.96f) {
                        val sparkAlpha = sin((frame.upperBarReveal * PI).toFloat()).coerceIn(0f, 1f) * 0.85f
                        val edgeX = left + upperQuad.topLeft.x * baseLogoSize
                        val edgeCenterY = top + ((upperQuad.topLeft.y + upperQuad.bottomLeft.y) / 2f) * baseLogoSize
                        val sparkRadius = baseLogoSize * 0.16f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = sparkAlpha),
                                    topColor.copy(alpha = sparkAlpha * 0.7f),
                                    Color.Transparent
                                ),
                                center = Offset(edgeX, edgeCenterY),
                                radius = sparkRadius
                            ),
                            radius = sparkRadius,
                            center = Offset(edgeX, edgeCenterY),
                            blendMode = BlendMode.Plus
                        )
                    }
                }

                // Metallic vertical energy glint at the 90° crossing of the 3D flip
                if (frame.flipEdgeFlash > 0.02f) {
                    val flashHeight = baseLogoSize * 0.78f
                    val flashWidth = baseLogoSize * (0.045f + 0.055f * frame.flipEdgeFlash)
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = frame.flipEdgeFlash * 0.78f),
                                midColor.copy(alpha = frame.flipEdgeFlash * 0.65f),
                                Color.Transparent
                            ),
                            startY = emblemCenter.y - flashHeight / 2f,
                            endY = emblemCenter.y + flashHeight / 2f
                        ),
                        topLeft = Offset(emblemCenter.x - flashWidth / 2f, emblemCenter.y - flashHeight / 2f),
                        size = Size(flashWidth, flashHeight),
                        blendMode = BlendMode.Plus
                    )
                }

                // Crisp specular diagonal light sheen sweeping across the completed Z right before zoom
                if (g > 0.01f && g < 0.99f) {
                    val combinedPath = Path().apply {
                        addPath(lowerPath)
                        if (upperPath != null) addPath(upperPath)
                    }
                    clipPath(combinedPath) {
                        val sweepOffset = (g * 2.2f - 0.6f) * baseLogoSize
                        val sheenStart = Offset(left + sweepOffset - baseLogoSize * 0.24f, top)
                        val sheenEnd = Offset(left + sweepOffset + baseLogoSize * 0.24f, top + baseLogoSize)
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.60f),
                                    Color.Transparent
                                ),
                                start = sheenStart,
                                end = sheenEnd
                            ),
                            topLeft = Offset(left, top),
                            size = Size(baseLogoSize, baseLogoSize),
                            blendMode = BlendMode.Screen
                        )
                    }
                }
            }
        }
    }
}

private fun Path.addPolygon(
    points: List<Offset>,
    originX: Float,
    originY: Float,
    scale: Float
) {
    if (points.isEmpty()) return
    moveTo(originX + points[0].x * scale, originY + points[0].y * scale)
    for (i in 1 until points.size) {
        lineTo(originX + points[i].x * scale, originY + points[i].y * scale)
    }
    close()
}

private fun Path.addQuad(
    quad: LaunchLogoGeometry.Quad,
    originX: Float,
    originY: Float,
    scale: Float
) {
    moveTo(originX + quad.topLeft.x * scale, originY + quad.topLeft.y * scale)
    lineTo(originX + quad.topRight.x * scale, originY + quad.topRight.y * scale)
    lineTo(originX + quad.bottomRight.x * scale, originY + quad.bottomRight.y * scale)
    lineTo(originX + quad.bottomLeft.x * scale, originY + quad.bottomLeft.y * scale)
    close()
}

private fun DrawScope.drawZoomRibbons(
    center: Offset,
    logoSize: Float,
    zoomProgress: Float,
    alphaScale: Float,
    colors: List<Color>
) {
    val count = colors.size
    val spread = logoSize * (0.32f + zoomProgress * 2.8f)
    val ribbonHeight = size.height * (0.48f + zoomProgress * 0.95f)
    val ribbonWidth = (logoSize * 0.08f) * (1f + zoomProgress * 2.3f)

    for (i in 0 until count) {
        val norm = (i.toFloat() / (count - 1).coerceAtLeast(1)) * 2f - 1f
        val xOffset = center.x + norm * spread
        val c = colors[i]
        withTransform({
            rotate(degrees = 24f, pivot = center)
        }) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        c.copy(alpha = alphaScale * 0.55f),
                        c.copy(alpha = alphaScale * 0.88f),
                        c.copy(alpha = alphaScale * 0.45f),
                        Color.Transparent
                    ),
                    startY = center.y - ribbonHeight / 2f,
                    endY = center.y + ribbonHeight / 2f
                ),
                topLeft = Offset(xOffset - ribbonWidth / 2f, center.y - ribbonHeight / 2f),
                size = Size(ribbonWidth, ribbonHeight),
                blendMode = BlendMode.Plus
            )
        }
    }
}
