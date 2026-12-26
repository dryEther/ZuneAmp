package com.example.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.min

/**
 * Renders authentic Zune HD / Zune Desktop atmospheric widget backdrops on an offscreen [Bitmap]:
 * - Deep OLED obsidian canvas with artwork-extracted luminous ambient color orbs
 * - Subtle blurred full-bleed album-art color wash on the Expanded 4x2 card
 * - Oversized ultra-light panoramic lowercase Metro watermark typography bleeding off the edge
 * - Sharp Zune architectural hairline grid & magenta-to-orange (or Dune spice-to-blue) accent bar
 * - Luminous live playback progress hairline along the bottom edge
 */
object ZuneWidgetBackdropRenderer {

    private const val COMPACT_W = 680
    private const val COMPACT_H = 160
    private const val EXPANDED_W = 680
    private const val EXPANDED_H = 340

    private const val ZUNE_MAGENTA = 0xFFFF0084.toInt()
    private const val ZUNE_CORAL = 0xFFFF3D47.toInt()
    private const val ZUNE_ORANGE = 0xFFFF6B00.toInt()
    private const val DUNE_SPICE = 0xFFE87A24.toInt()
    private const val DUNE_BLUE = 0xFF2EB9FF.toInt()
    private const val OLED_BASE = 0xFF07090F.toInt()
    private const val DUNE_BASE = 0xFF100B08.toInt()

    data class ExtractedPalette(
        val primaryGlow: Int,
        val secondaryGlow: Int,
        val deepTint: Int
    )

    /**
     * Extracts two vibrant, high-saturation ambient glow colors from [artworkBitmap] using fast
     * grid sampling (no external Palette library required). Falls back to signature Zune Magenta &
     * Warm Orange (or Dune Spice & Poison Blue) when idle or when artwork is monochrome.
     */
    fun extractAmbientPalette(
        artworkBitmap: Bitmap?,
        skinIsDune: Boolean
    ): ExtractedPalette {
        val defaultPrimary = if (skinIsDune) DUNE_SPICE else ZUNE_MAGENTA
        val defaultSecondary = if (skinIsDune) DUNE_BLUE else ZUNE_ORANGE
        val defaultDeep = if (skinIsDune) 0xFF1A110A.toInt() else 0xFF130916.toInt()

        if (artworkBitmap == null || artworkBitmap.isRecycled || artworkBitmap.width <= 0 || artworkBitmap.height <= 0) {
            return ExtractedPalette(defaultPrimary, defaultSecondary, defaultDeep)
        }

        val w = artworkBitmap.width
        val h = artworkBitmap.height
        val stepX = max(1, w / 10)
        val stepY = max(1, h / 10)
        val hsv = FloatArray(3)

        var bestPrimary = defaultPrimary
        var bestPrimaryScore = -1f
        var bestPrimaryHue = -1f

        var bestSecondary = defaultSecondary
        var bestSecondaryScore = -1f

        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0

        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val pixel = artworkBitmap.getPixel(x, y)
                if (Color.alpha(pixel) >= 180) {
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    rSum += r
                    gSum += g
                    bSum += b
                    count++

                    Color.RGBToHSV(r, g, b, hsv)
                    val sat = hsv[1]
                    val value = hsv[2]
                    // Prefer vivid, mid-to-bright colors for luminous Zune orbs
                    val vibrancy = sat * 1.4f + (1f - kotlin.math.abs(value - 0.68f)) * 0.6f
                    if (sat >= 0.25f && value >= 0.22f && vibrancy > bestPrimaryScore) {
                        bestPrimaryScore = vibrancy
                        bestPrimary = boostForZuneGlow(pixel)
                        bestPrimaryHue = hsv[0]
                    }
                }
                x += stepX
            }
            y += stepY
        }

        if (bestPrimaryHue >= 0f) {
            y = stepY / 2
            while (y < h) {
                var x = stepX / 2
                while (x < w) {
                    val pixel = artworkBitmap.getPixel(x, y)
                    if (Color.alpha(pixel) >= 180) {
                        Color.RGBToHSV(Color.red(pixel), Color.green(pixel), Color.blue(pixel), hsv)
                        val hueDiff = min(
                            kotlin.math.abs(hsv[0] - bestPrimaryHue),
                            360f - kotlin.math.abs(hsv[0] - bestPrimaryHue)
                        )
                        val sat = hsv[1]
                        val value = hsv[2]
                        if (sat >= 0.22f && value >= 0.20f && hueDiff >= 38f) {
                            val score = sat * 1.2f + (hueDiff / 180f) * 0.6f
                            if (score > bestSecondaryScore) {
                                bestSecondaryScore = score
                                bestSecondary = boostForZuneGlow(pixel)
                            }
                        }
                    }
                    x += stepX
                }
                y += stepY
            }
        }

        val deepTint = if (count > 0) {
            val avgR = ((rSum / count) * 0.16f).toInt().coerceIn(8, 36)
            val avgG = ((gSum / count) * 0.12f).toInt().coerceIn(6, 28)
            val avgB = ((bSum / count) * 0.18f).toInt().coerceIn(10, 42)
            Color.rgb(avgR, avgG, avgB)
        } else {
            defaultDeep
        }

        return ExtractedPalette(
            primaryGlow = bestPrimary,
            secondaryGlow = bestSecondary,
            deepTint = deepTint
        )
    }

    /**
     * Renders the Compact 4x1 Zune Metro atmospheric backdrop bitmap.
     */
    fun renderCompactBackdrop(
        snapshot: ZuneWidgetSnapshot,
        artworkBitmap: Bitmap?
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(COMPACT_W, COMPACT_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = COMPACT_W.toFloat()
        val h = COMPACT_H.toFloat()
        val cornerRadius = 14f

        val clipPath = Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), cornerRadius, cornerRadius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)

        val palette = extractAmbientPalette(artworkBitmap, snapshot.skinIsDune)
        val baseColor = if (snapshot.skinIsDune) DUNE_BASE else OLED_BASE

        // 1. Deep OLED base gradient tinted subtly with album palette
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(baseColor, palette.deepTint, baseColor),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 2. Soft full-bleed atmospheric artwork wash on the left half
        drawSoftArtworkWash(canvas, artworkBitmap, w * 0.56f, h, alpha = 64, baseColor = baseColor)

        // 3. Luminous Zune ambient color orbs (echoing Now Playing spring-physics orbs)
        drawAmbientOrb(canvas, cx = w * 0.14f, cy = h * 0.52f, radius = h * 1.15f, color = palette.primaryGlow, centerAlpha = 110)
        drawAmbientOrb(canvas, cx = w * 0.86f, cy = h * 0.18f, radius = h * 0.95f, color = palette.secondaryGlow, centerAlpha = 76)

        // 4. Oversized ultra-light lowercase Zune Metro panoramic watermark bleeding off-edge
        val watermarkText = if (snapshot.hasTrack && snapshot.artist.isNotBlank()) {
            snapshot.artist.lowercase()
        } else {
            "now playing"
        }
        drawPanoramicWatermark(
            canvas = canvas,
            text = watermarkText,
            x = w * 0.16f,
            baselineY = h * 0.90f,
            textSize = 92f,
            alpha = 20
        )

        // 5. Signature vertical Zune magenta-to-orange (or Dune spice-to-blue) edge rail on the left
        val edgeColors = if (snapshot.skinIsDune) {
            intArrayOf(DUNE_SPICE, DUNE_BLUE)
        } else {
            intArrayOf(ZUNE_MAGENTA, ZUNE_CORAL, ZUNE_ORANGE)
        }
        val leftRailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h, edgeColors, null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, 6f, h, leftRailPaint)

        // 6. Live luminous playback progress hairline along bottom edge
        drawProgressHairline(
            canvas = canvas,
            w = w,
            h = h,
            progress = snapshot.progressFraction,
            hasTrack = snapshot.hasTrack,
            skinIsDune = snapshot.skinIsDune,
            primaryGlow = palette.primaryGlow
        )

        // 7. Crisp architectural hairline border
        drawOuterHairlineBorder(canvas, w, h, cornerRadius, snapshot.skinIsDune)

        canvas.restore()
        return bitmap
    }

    /**
     * Renders the Expanded 4x2 Zune HD editorial artwork-card backdrop bitmap.
     */
    fun renderExpandedBackdrop(
        snapshot: ZuneWidgetSnapshot,
        artworkBitmap: Bitmap?
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(EXPANDED_W, EXPANDED_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = EXPANDED_W.toFloat()
        val h = EXPANDED_H.toFloat()
        val cornerRadius = 16f

        val clipPath = Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), cornerRadius, cornerRadius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)

        val palette = extractAmbientPalette(artworkBitmap, snapshot.skinIsDune)
        val baseColor = if (snapshot.skinIsDune) DUNE_BASE else OLED_BASE

        // 1. Deep editorial obsidian gradient
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(baseColor, palette.deepTint, baseColor),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 2. Full-bleed atmospheric album artwork wash fading smoothly into active dark base
        drawSoftArtworkWash(canvas, artworkBitmap, w * 0.78f, h, alpha = 78, baseColor = baseColor)

        // 3. Multi-orb ambient lighting matching ZuneAmp's Now Playing canvas
        drawAmbientOrb(canvas, cx = w * 0.16f, cy = h * 0.34f, radius = h * 0.92f, color = palette.primaryGlow, centerAlpha = 115)
        drawAmbientOrb(canvas, cx = w * 0.88f, cy = h * 0.20f, radius = h * 0.72f, color = palette.secondaryGlow, centerAlpha = 88)
        drawAmbientOrb(canvas, cx = w * 0.56f, cy = h * 0.96f, radius = h * 0.62f, color = if (snapshot.skinIsDune) DUNE_SPICE else ZUNE_MAGENTA, centerAlpha = 54)

        // 4. Giant ultra-light panoramic Zune Metro watermarks bleeding edge-to-edge
        val topWatermark = if (snapshot.hasTrack && snapshot.artist.isNotBlank()) {
            snapshot.artist.lowercase()
        } else {
            "now playing"
        }
        drawPanoramicWatermark(
            canvas = canvas,
            text = topWatermark,
            x = w * 0.25f,
            baselineY = h * 0.36f,
            textSize = 118f,
            alpha = 22
        )
        drawPanoramicWatermark(
            canvas = canvas,
            text = if (snapshot.skinIsDune) "arrakis  field deck" else "zune  metro  hi-fi",
            x = w * 0.04f,
            baselineY = h * 0.96f,
            textSize = 72f,
            alpha = 14
        )

        // 5. Subtle Swiss editorial divider above bottom transport deck
        val transportDividerY = h * 0.69f
        val deckScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, transportDividerY - 12f, 0f, h,
                intArrayOf(Color.TRANSPARENT, 0x8C05070C.toInt(), 0xCC05070C.toInt()),
                floatArrayOf(0f, 0.25f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, transportDividerY - 12f, w, h, deckScrimPaint)

        val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, transportDividerY, w, transportDividerY,
                intArrayOf(
                    withAlpha(if (snapshot.skinIsDune) DUNE_SPICE else ZUNE_MAGENTA, 180),
                    withAlpha(if (snapshot.skinIsDune) DUNE_BLUE else ZUNE_ORANGE, 90),
                    0x14FFFFFF
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            strokeWidth = 1.5f
        }
        canvas.drawLine(24f, transportDividerY, w - 24f, transportDividerY, hairlinePaint)

        // 6. Signature vertical Zune gradient rail along left edge
        val edgeColors = if (snapshot.skinIsDune) {
            intArrayOf(DUNE_SPICE, DUNE_BLUE)
        } else {
            intArrayOf(ZUNE_MAGENTA, ZUNE_CORAL, ZUNE_ORANGE)
        }
        val leftRailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h, edgeColors, null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, 6f, h, leftRailPaint)

        // 7. Live playback progress hairline along bottom edge
        drawProgressHairline(
            canvas = canvas,
            w = w,
            h = h,
            progress = snapshot.progressFraction,
            hasTrack = snapshot.hasTrack,
            skinIsDune = snapshot.skinIsDune,
            primaryGlow = palette.primaryGlow
        )

        // 8. Crisp architectural outer hairline border
        drawOuterHairlineBorder(canvas, w, h, cornerRadius, snapshot.skinIsDune)

        canvas.restore()
        return bitmap
    }

    /**
     * Prepares crisp Zune-style album artwork with tight editorial corners (not bubbly circles)
     * and a subtle specular rim highlight so it pops against the obsidian atmosphere.
     */
    fun createZuneTileArtwork(source: Bitmap, targetPx: Int = 256): Bitmap {
        val scaled = if (source.width != targetPx || source.height != targetPx) {
            Bitmap.createScaledBitmap(source, targetPx, targetPx, true)
        } else {
            source
        }
        val output = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val rect = RectF(0f, 0f, targetPx.toFloat(), targetPx.toFloat())
        val cornerRadius = targetPx * 0.045f // Sharp Zune Metro tile geometry

        val clipPath = Path().apply {
            addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawBitmap(scaled, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // Subtle inner top-left specular bevel
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = 0x38FFFFFF
        }
        canvas.drawRoundRect(
            RectF(1.25f, 1.25f, targetPx - 1.25f, targetPx - 1.25f),
            cornerRadius,
            cornerRadius,
            borderPaint
        )
        canvas.restore()

        if (scaled !== source && !scaled.isRecycled) {
            scaled.recycle()
        }
        return output
    }

    private fun drawSoftArtworkWash(
        canvas: Canvas,
        artworkBitmap: Bitmap?,
        washWidth: Float,
        h: Float,
        alpha: Int,
        baseColor: Int
    ) {
        if (artworkBitmap == null || artworkBitmap.isRecycled || artworkBitmap.width <= 0 || artworkBitmap.height <= 0) {
            return
        }
        // Downscale sharply then upscale with bilinear filtering for a fast, dreamy atmospheric blur
        val tiny = runCatching { Bitmap.createScaledBitmap(artworkBitmap, 24, 24, true) }.getOrNull() ?: return
        val src = Rect(0, 0, tiny.width, tiny.height)
        val dst = RectF(0f, 0f, washWidth, h)
        val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = alpha
        }
        canvas.drawBitmap(tiny, src, dst, artPaint)
        if (!tiny.isRecycled) tiny.recycle()

        // Smooth horizontal fade from wash into deep OLED/Arrakis base so text stays razor legible
        val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, washWidth, 0f,
                intArrayOf(
                    withAlpha(baseColor, 0x38),
                    withAlpha(baseColor, 0xB8),
                    withAlpha(baseColor, 0xFF)
                ),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, washWidth + 4f, h, fadePaint)
    }

    private fun drawAmbientOrb(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        centerAlpha: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(
                    withAlpha(color, centerAlpha),
                    withAlpha(color, centerAlpha / 3),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun drawPanoramicWatermark(
        canvas: Canvas,
        text: String,
        x: Float,
        baselineY: Float,
        textSize: Float,
        alpha: Int
    ) {
        if (text.isBlank()) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(alpha, 255, 255, 255)
            this.textSize = textSize
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
            letterSpacing = -0.04f
        }
        canvas.drawText(text, x, baselineY, paint)
    }

    private fun drawProgressHairline(
        canvas: Canvas,
        w: Float,
        h: Float,
        progress: Float,
        hasTrack: Boolean,
        skinIsDune: Boolean,
        primaryGlow: Int
    ) {
        val barHeight = 4f
        val top = h - barHeight
        // Track bed
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x22FFFFFF
        }
        canvas.drawRect(6f, top, w, h, trackPaint)

        val effectiveProgress = if (hasTrack) progress.coerceIn(0.03f, 1f) else 0.28f
        val fillRight = 6f + (w - 6f) * effectiveProgress
        val fillColors = if (skinIsDune) {
            intArrayOf(DUNE_SPICE, DUNE_BLUE)
        } else {
            intArrayOf(ZUNE_MAGENTA, ZUNE_CORAL, ZUNE_ORANGE)
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(6f, top, fillRight.coerceAtLeast(16f), top, fillColors, null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(6f, top, fillRight, h, fillPaint)

        // Luminous playhead spark at tip when playing/loaded
        if (hasTrack) {
            val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    fillRight, h - 2f, 18f,
                    intArrayOf(withAlpha(primaryGlow, 220), Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(fillRight, h - 2f, 18f, sparkPaint)
        }
    }

    private fun drawOuterHairlineBorder(
        canvas: Canvas,
        w: Float,
        h: Float,
        cornerRadius: Float,
        skinIsDune: Boolean
    ) {
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = if (skinIsDune) 0x4CE87A24 else 0x26FFFFFF
        }
        canvas.drawRoundRect(
            RectF(0.75f, 0.75f, w - 0.75f, h - 0.75f),
            cornerRadius,
            cornerRadius,
            borderPaint
        )
    }

    private fun boostForZuneGlow(color: Int): Int {
        val hsv = FloatArray(3)
        Color.RGBToHSV(Color.red(color), Color.green(color), Color.blue(color), hsv)
        hsv[1] = (hsv[1] * 1.25f).coerceIn(0.45f, 1f)
        hsv[2] = hsv[2].coerceIn(0.55f, 0.96f)
        return Color.HSVToColor(hsv)
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }
}
