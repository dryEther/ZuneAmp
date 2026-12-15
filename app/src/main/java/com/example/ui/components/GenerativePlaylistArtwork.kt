package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.model.AppSkinMode
import com.example.model.GenerativeArtArchetype
import com.example.model.GenerativeCoverSpec
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.ZuneArtworkColorExtractor
import com.example.ui.theme.ZuneWhite
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ResolvedCoverPalette(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val accent: Color,
    val baseDark: Color
)

private object GenerativeCoverPaletteCache {
    private val cache = ConcurrentHashMap<String, ResolvedCoverPalette>()

    fun get(url: String): ResolvedCoverPalette? = cache[url]

    fun put(url: String, palette: ResolvedCoverPalette) {
        if (cache.size > 64) cache.clear()
        cache[url] = palette
    }
}

/**
 * Renders instant, offline procedural album-palette generative artwork on Jetpack Compose [Canvas].
 *
 * Frame 0 renders immediately from [spec]'s deterministic palette (zero flicker), and if an anchor
 * album artwork URL is present, extracts its dominant & companion colors via
 * [ZuneArtworkColorExtractor] to seamlessly harmonize the procedural composition with the music inside.
 */
@Composable
fun GenerativePlaylistCover(
    spec: GenerativeCoverSpec,
    skinMode: AppSkinMode = AppSkinMode.ZUNE_CLASSIC,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val basePalette = remember(spec.primaryHex, spec.secondaryHex, spec.tertiaryHex, spec.accentHex, skinMode) {
        val rawPrimary = Color(spec.primaryHex)
        val rawSecondary = Color(spec.secondaryHex)
        val rawTertiary = Color(spec.tertiaryHex)
        val rawAccent = Color(spec.accentHex)
        if (skinMode == AppSkinMode.DUNE_ARRAKIS) {
            ResolvedCoverPalette(
                primary = lerp(rawPrimary, DuneSpiceOrange, 0.45f),
                secondary = lerp(rawSecondary, DuneErgSandstone, 0.45f),
                tertiary = lerp(rawTertiary, Color(0xFF4F2B1D), 0.35f),
                accent = Color(0xFFF6D5A7),
                baseDark = Color(0xFF140D09)
            )
        } else {
            ResolvedCoverPalette(
                primary = rawPrimary,
                secondary = rawSecondary,
                tertiary = rawTertiary,
                accent = rawAccent,
                baseDark = Color(0xFF0B0B10)
            )
        }
    }

    val anchorUrl = spec.anchorThumbUrls.firstOrNull().orEmpty()
    var livePalette by remember(anchorUrl, basePalette) {
        mutableStateOf(
            if (anchorUrl.isNotBlank()) GenerativeCoverPaletteCache.get(anchorUrl) ?: basePalette
            else basePalette
        )
    }

    LaunchedEffect(anchorUrl, basePalette) {
        if (anchorUrl.isBlank()) {
            livePalette = basePalette
            return@LaunchedEffect
        }
        GenerativeCoverPaletteCache.get(anchorUrl)?.let { cached ->
            livePalette = cached
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.IO) {
            try {
                val request = ImageRequest.Builder(context)
                    .data(anchorUrl)
                    .size(96)
                    .allowHardware(false)
                    .build()
                val result = context.imageLoader.execute(request)
                if (result is SuccessResult) {
                    ZuneArtworkColorExtractor.extractArtistGradientPaletteFromDrawable(
                        drawable = result.drawable,
                        sourceKey = anchorUrl
                    )
                } else null
            } catch (_: Throwable) {
                null
            }
        }
        if (extracted != null) {
            // Harmonize extracted album colors with the mix's signature identity palette
            val harmonized = ResolvedCoverPalette(
                primary = lerp(basePalette.primary, extracted.dominantColor, 0.58f),
                secondary = lerp(basePalette.secondary, extracted.secondaryColor, 0.58f),
                tertiary = lerp(basePalette.tertiary, extracted.tertiaryColor, 0.52f),
                accent = lerp(basePalette.accent, extracted.dominantColor.copy(alpha = 1f), 0.35f),
                baseDark = lerp(basePalette.baseDark, extracted.deepAmbientColor, 0.55f)
            )
            GenerativeCoverPaletteCache.put(anchorUrl, harmonized)
            livePalette = harmonized
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 14.dp else 20.dp))
            .background(livePalette.baseDark)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val rng = Random(spec.seed)
            // Deep diagonal ambient backdrop
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        livePalette.baseDark,
                        livePalette.primary.copy(alpha = 0.42f),
                        livePalette.baseDark
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                )
            )

            when (spec.archetype) {
                GenerativeArtArchetype.ORBITAL_MESH -> drawOrbitalMesh(livePalette, rng)
                GenerativeArtArchetype.SOLAR_HORIZON -> drawSolarHorizon(livePalette, rng)
                GenerativeArtArchetype.TOPOGRAPHIC_WAVE -> drawTopographicWave(livePalette, rng)
                GenerativeArtArchetype.PRISM_RIBBONS -> drawPrismRibbons(livePalette, rng)
                GenerativeArtArchetype.EDITORIAL_MONOLITH -> drawEditorialMonolith(livePalette, rng)
            }

            // Subtle tactile fine grain dots for print-poster depth
            val grainCount = if (compact) 28 else 48
            for (i in 0 until grainCount) {
                val gx = rng.nextFloat() * size.width
                val gy = rng.nextFloat() * size.height
                val gr = (0.7f + rng.nextFloat() * 1.4f)
                drawCircle(
                    color = Color.White.copy(alpha = 0.05f + rng.nextFloat() * 0.06f),
                    radius = gr,
                    center = Offset(gx, gy)
                )
            }

            // Bottom editorial contrast scrim so Zune lowercase typography pops cleanly
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.Black.copy(alpha = 0.16f),
                    0.42f to Color.Transparent,
                    0.72f to Color.Black.copy(alpha = 0.52f),
                    1.0f to Color.Black.copy(alpha = 0.84f)
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            if (spec.badgeText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.42f)
                ) {
                    Text(
                        text = spec.badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneWhite.copy(alpha = 0.94f),
                        fontWeight = FontWeight.Bold,
                        fontSize = if (compact) 8.5.sp else 9.5.sp,
                        letterSpacing = 0.9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = if (compact) 7.dp else 9.dp,
                            vertical = if (compact) 3.dp else 4.dp
                        )
                    )
                }
            } else {
                Box(modifier = Modifier)
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .padding(bottom = 5.dp)
                        .fillMaxWidth(0.28f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(livePalette.accent.copy(alpha = 0.92f))
                        .padding(vertical = 1.5.dp)
                )
                Text(
                    text = spec.titleLowercase,
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp,
                    lineHeight = if (compact) 19.sp else 25.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun DrawScope.drawOrbitalMesh(palette: ResolvedCoverPalette, rng: Random) {
    val w = size.width
    val h = size.height
    val c1 = Offset(w * (0.22f + rng.nextFloat() * 0.25f), h * (0.25f + rng.nextFloat() * 0.2f))
    val c2 = Offset(w * (0.65f + rng.nextFloat() * 0.22f), h * (0.38f + rng.nextFloat() * 0.25f))
    val c3 = Offset(w * (0.35f + rng.nextFloat() * 0.3f), h * (0.72f + rng.nextFloat() * 0.16f))

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(palette.primary.copy(alpha = 0.90f), Color.Transparent),
            center = c1,
            radius = w * 0.72f
        ),
        radius = w * 0.72f,
        center = c1
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(palette.secondary.copy(alpha = 0.82f), Color.Transparent),
            center = c2,
            radius = w * 0.68f
        ),
        radius = w * 0.68f,
        center = c2
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(palette.tertiary.copy(alpha = 0.65f), Color.Transparent),
            center = c3,
            radius = w * 0.60f
        ),
        radius = w * 0.60f,
        center = c3
    )

    // Concentric sonic rings
    val ringCenter = Offset(w * 0.74f, h * 0.30f)
    for (i in 1..5) {
        drawCircle(
            color = palette.accent.copy(alpha = (0.30f - i * 0.045f).coerceAtLeast(0.06f)),
            radius = w * (0.12f * i),
            center = ringCenter,
            style = Stroke(width = 1.5f)
        )
    }
}

private fun DrawScope.drawSolarHorizon(palette: ResolvedCoverPalette, rng: Random) {
    val w = size.width
    val h = size.height
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to palette.baseDark,
            0.35f to palette.secondary.copy(alpha = 0.78f),
            0.65f to palette.primary.copy(alpha = 0.92f),
            1.0f to palette.baseDark
        )
    )

    val sunCenter = Offset(w * (0.58f + rng.nextFloat() * 0.18f), h * 0.42f)
    val sunRadius = w * 0.28f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(palette.accent.copy(alpha = 0.96f), palette.primary.copy(alpha = 0.65f), Color.Transparent),
            center = sunCenter,
            radius = sunRadius * 1.45f
        ),
        radius = sunRadius * 1.45f,
        center = sunCenter
    )
    drawCircle(
        color = palette.accent.copy(alpha = 0.88f),
        radius = sunRadius * 0.56f,
        center = sunCenter
    )

    // Architectural horizon refraction bars
    val horizonY = h * 0.56f
    for (i in 0..6) {
        val y = horizonY + i * (h * 0.055f)
        drawLine(
            color = palette.accent.copy(alpha = (0.34f - i * 0.04f).coerceAtLeast(0.06f)),
            start = Offset(0f, y),
            end = Offset(w, y),
            strokeWidth = (2.8f - i * 0.3f).coerceAtLeast(0.8f)
        )
    }
}

private fun DrawScope.drawTopographicWave(palette: ResolvedCoverPalette, rng: Random) {
    val w = size.width
    val h = size.height
    drawRect(
        brush = Brush.linearGradient(
            colors = listOf(
                palette.primary.copy(alpha = 0.65f),
                palette.secondary.copy(alpha = 0.55f),
                palette.baseDark
            ),
            start = Offset(0f, 0f),
            end = Offset(w, h)
        )
    )

    val phase = rng.nextFloat() * (2f * PI.toFloat())
    val waveCount = 7
    for (layer in 0 until waveCount) {
        val path = Path()
        val baseY = h * (0.18f + layer * 0.11f)
        val amp = h * (0.045f + (layer % 3) * 0.018f)
        val freq = 1.6f + layer * 0.28f
        path.moveTo(0f, baseY)
        val steps = 28
        for (s in 1..steps) {
            val t = s / steps.toFloat()
            val x = t * w
            val y = baseY + sin((t * freq * 2f * PI + phase + layer * 0.7f).toDouble()).toFloat() * amp
            path.lineTo(x, y)
        }
        val waveColor = when (layer % 3) {
            0 -> palette.accent
            1 -> palette.primary
            else -> palette.tertiary
        }
        drawPath(
            path = path,
            color = waveColor.copy(alpha = 0.45f + (layer % 2) * 0.22f),
            style = Stroke(width = 2.4f + (layer % 2) * 1.4f, cap = StrokeCap.Round)
        )
    }
}

private fun DrawScope.drawPrismRibbons(palette: ResolvedCoverPalette, rng: Random) {
    val w = size.width
    val h = size.height
    val skew = w * (0.24f + rng.nextFloat() * 0.16f)

    val ribbonColors = listOf(
        palette.primary.copy(alpha = 0.85f),
        palette.secondary.copy(alpha = 0.78f),
        palette.tertiary.copy(alpha = 0.72f),
        palette.accent.copy(alpha = 0.55f)
    )

    ribbonColors.forEachIndexed { idx, color ->
        val startX = -w * 0.15f + idx * (w * 0.26f)
        val ribbonWidth = w * 0.22f
        val path = Path().apply {
            moveTo(startX, h)
            lineTo(startX + skew, 0f)
            lineTo(startX + skew + ribbonWidth, 0f)
            lineTo(startX + ribbonWidth, h)
            close()
        }
        drawPath(path = path, color = color)
    }

    // Crisp geometric diagonal highlight line
    drawLine(
        color = Color.White.copy(alpha = 0.38f),
        start = Offset(w * 0.12f, h),
        end = Offset(w * 0.86f, 0f),
        strokeWidth = 2f
    )
}

private fun DrawScope.drawEditorialMonolith(palette: ResolvedCoverPalette, rng: Random) {
    val w = size.width
    val h = size.height
    // Bold Swiss grid blocks
    drawRect(
        color = palette.primary.copy(alpha = 0.72f),
        topLeft = Offset(w * 0.44f, 0f),
        size = Size(w * 0.56f, h * 0.58f)
    )
    drawRect(
        color = palette.secondary.copy(alpha = 0.62f),
        topLeft = Offset(0f, h * 0.34f),
        size = Size(w * 0.52f, h * 0.44f)
    )
    drawCircle(
        color = palette.tertiary.copy(alpha = 0.78f),
        radius = w * 0.24f,
        center = Offset(w * (0.68f + rng.nextFloat() * 0.1f), h * 0.46f)
    )

    // Minimalist kinetic dot grid in top-right quadrant
    val cols = 5
    val rows = 4
    val originX = w * 0.54f
    val originY = h * 0.12f
    val spacing = w * 0.085f
    for (r in 0 until rows) {
        for (c in 0 until cols) {
            val angle = (r * cols + c) * 0.5f
            val alpha = 0.18f + 0.28f * ((cos(angle.toDouble()).toFloat() + 1f) * 0.5f)
            drawCircle(
                color = palette.accent.copy(alpha = alpha),
                radius = 2.6f,
                center = Offset(originX + c * spacing, originY + r * spacing)
            )
        }
    }
}
