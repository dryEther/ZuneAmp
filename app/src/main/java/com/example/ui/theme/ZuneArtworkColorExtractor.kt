package com.example.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import com.example.data.local.ArtworkResolutionStage
import com.example.data.remote.OnlineArtworkClient
import com.example.model.AppSkinMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Holds a cohesive Zune/Dune dynamic theme palette extracted from album or artist artwork.
 */
@Stable
data class ZuneDynamicThemePalette(
    val primaryAccent: Color = DefaultZunePink,
    val secondaryAccent: Color = DefaultZuneOrange,
    val primaryGlow: Color = DefaultZunePinkGlow,
    val sourceKey: String = "default",
    val deepAmbient: Color = Color(0xFF120718)
) {
    fun toArtistDynamicGradientPalette(artistName: String = ""): ArtistDynamicGradientPalette {
        return ArtistDynamicGradientPalette(
            dominantColor = primaryAccent,
            secondaryColor = secondaryAccent,
            tertiaryColor = primaryGlow,
            deepAmbientColor = deepAmbient,
            artistName = artistName,
            sourceKey = sourceKey
        )
    }
}

/**
 * Holds the dominant and companion gradient colors extracted from the current artist's artwork
 * to drive the slow-moving, high-blur dynamic gradient background in the music player view.
 */
@Stable
data class ArtistDynamicGradientPalette(
    val dominantColor: Color = DefaultZunePink,
    val secondaryColor: Color = DefaultZuneOrange,
    val tertiaryColor: Color = DefaultZunePinkGlow,
    val deepAmbientColor: Color = Color(0xFF120718),
    val blurRadiusDp: Float = 34f,
    val driftCycleDurationMs: Long = 28_000L,
    val artistName: String = "",
    val sourceKey: String = "default"
)

/**
 * Reactive controller that manages the current target and smoothly animated Zune/Dune theme
 * accent colors extracted from the currently displayed album, artist, or track artwork.
 */
object ZuneThemeColorController {
    private const val MAX_PALETTE_CACHE_ENTRIES = 128
    private const val MAX_BLURRED_BACKDROP_CACHE_ENTRIES = 16
    private val paletteCache = ConcurrentHashMap<String, ZuneDynamicThemePalette>()
    private val artistGradientCache = ConcurrentHashMap<String, ArtistDynamicGradientPalette>()
    private val albumBackdropCache = ConcurrentHashMap<String, ArtistDynamicGradientPalette>()
    private val blurredBackdropCache = ConcurrentHashMap<String, ImageBitmap>()

    /** Currently active visual skin mode (ZuneAmp Classic vs. DuneAmp: Arrakis Field Deck). */
    var activeSkinMode by mutableStateOf(AppSkinMode.ZUNE_CLASSIC)
        private set

    fun defaultPaletteForSkin(skinMode: AppSkinMode = activeSkinMode): ZuneDynamicThemePalette {
        return when (skinMode) {
            AppSkinMode.ZUNE_CLASSIC -> ZuneDynamicThemePalette(
                primaryAccent = DefaultZunePink,
                secondaryAccent = DefaultZuneOrange,
                primaryGlow = DefaultZunePinkGlow,
                sourceKey = "default_zune",
                deepAmbient = Color(0xFF120718)
            )
            AppSkinMode.DUNE_ARRAKIS -> ZuneDynamicThemePalette(
                primaryAccent = DuneSpiceOrange,
                secondaryAccent = DuneErgSandstone,
                primaryGlow = DunePoisonBlue,
                sourceKey = "default_dune",
                deepAmbient = Color(0xFF160B05)
            )
        }
    }

    private fun blendColors(base: Color, overlay: Color, overlayWeight: Float): Color {
        val w = overlayWeight.coerceIn(0f, 1f)
        val inv = 1f - w
        return Color(
            red = (base.red * inv + overlay.red * w).coerceIn(0f, 1f),
            green = (base.green * inv + overlay.green * w).coerceIn(0f, 1f),
            blue = (base.blue * inv + overlay.blue * w).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    private fun gradePaletteForSkin(
        palette: ZuneDynamicThemePalette,
        skinMode: AppSkinMode = activeSkinMode
    ): ZuneDynamicThemePalette {
        if (skinMode != AppSkinMode.DUNE_ARRAKIS) return palette
        return palette.copy(
            primaryAccent = DuneSpiceOrange,
            secondaryAccent = DuneErgSandstone,
            primaryGlow = DunePoisonBlue,
            deepAmbient = Color(0xFF160B05)
        )
    }

    private fun gradeGradientForSkin(
        gradient: ArtistDynamicGradientPalette,
        skinMode: AppSkinMode = activeSkinMode
    ): ArtistDynamicGradientPalette {
        if (skinMode != AppSkinMode.DUNE_ARRAKIS) return gradient
        return gradient.copy(
            dominantColor = blendColors(gradient.dominantColor, DuneSpiceOrange, 0.78f),
            secondaryColor = blendColors(gradient.secondaryColor, DuneErgSandstone, 0.72f),
            tertiaryColor = DunePoisonBlue,
            deepAmbientColor = Color(0xFF140904)
        )
    }

    fun setSkinMode(skinMode: AppSkinMode) {
        val changed = activeSkinMode != skinMode
        activeSkinMode = skinMode
        if (skinMode == AppSkinMode.DUNE_ARRAKIS) {
            val duneDefault = defaultPaletteForSkin(AppSkinMode.DUNE_ARRAKIS)
            targetPalette = duneDefault
            animatedPrimary = duneDefault.primaryAccent
            animatedSecondary = duneDefault.secondaryAccent
            animatedGlow = duneDefault.primaryGlow
            activeArtistGradientPalette = gradeGradientForSkin(activeArtistGradientPalette, AppSkinMode.DUNE_ARRAKIS)
            activeAlbumBackdropPalette = gradeGradientForSkin(activeAlbumBackdropPalette, AppSkinMode.DUNE_ARRAKIS)
        } else if (changed && skinMode == AppSkinMode.ZUNE_CLASSIC) {
            val cached = if (activeArtworkSourceKey.isNotEmpty()) paletteCache[activeArtworkSourceKey] else null
            if (cached != null && isAutoDynamicEnabled) {
                applyPalette(cached)
            } else {
                val zuneDefault = defaultPaletteForSkin(AppSkinMode.ZUNE_CLASSIC)
                targetPalette = zuneDefault
                animatedPrimary = zuneDefault.primaryAccent
                animatedSecondary = zuneDefault.secondaryAccent
                animatedGlow = zuneDefault.primaryGlow
            }
            val cachedBackdrop = if (activeAlbumBackdropKey.isNotEmpty()) albumBackdropCache[activeAlbumBackdropKey] else null
            if (cachedBackdrop != null) {
                activeAlbumBackdropPalette = cachedBackdrop
                activeArtistGradientPalette = cachedBackdrop
            }
        }
    }

    /** Target palette resolved from the most recently active album/artist/track artwork. */
    var targetPalette by mutableStateOf(ZuneDynamicThemePalette())
        private set

    /** Dominant multi-stop gradient palette extracted from the current artist's artwork for Now Playing. */
    var activeArtistGradientPalette by mutableStateOf(ArtistDynamicGradientPalette())
        private set

    /** Dominant multi-stop gradient palette extracted primarily from the active album art for the player backdrop. */
    var activeAlbumBackdropPalette by mutableStateOf(ArtistDynamicGradientPalette())
        private set

    /** Pre-blurred compact album art backdrop bitmap used for smooth animated blur across all Android versions. */
    var activeBlurredAlbumBackdrop by mutableStateOf<ImageBitmap?>(null)
        private set

    /** Smoothly interpolated primary accent color (replaces static ZunePink across the UI). */
    var animatedPrimary by mutableStateOf(DefaultZunePink)
        internal set

    /** Smoothly interpolated secondary accent color (replaces static ZuneOrange across the UI). */
    var animatedSecondary by mutableStateOf(DefaultZuneOrange)
        internal set

    /** Smoothly interpolated highlight glow color (replaces static ZunePinkGlow across the UI). */
    var animatedGlow by mutableStateOf(DefaultZunePinkGlow)
        internal set

    /** Currently active logical artwork key that owns the theme accent. */
    @Volatile
    var activeArtworkSourceKey: String = ""
        private set

    /** Currently active album key owning the Now Playing backdrop palette. */
    @Volatile
    var activeAlbumBackdropKey: String = ""
        private set

    /** Whether dynamic extraction from artwork is enabled (true) or user picked a custom accent (false). */
    var isAutoDynamicEnabled by mutableStateOf(true)
        private set

    /** Currently chosen manual accent color hex/key or empty if auto-dynamic. */
    var selectedAccentId by mutableStateOf("auto")
        private set

    fun setActiveSourceKey(sourceKey: String) {
        activeArtworkSourceKey = sourceKey.trim()
        if (isAutoDynamicEnabled) {
            val cached = paletteCache[activeArtworkSourceKey]
            if (cached != null) {
                applyPalette(cached)
            }
        }
    }

    fun applyPalette(palette: ZuneDynamicThemePalette) {
        if (palette.sourceKey.isNotEmpty()) {
            if (paletteCache.size >= MAX_PALETTE_CACHE_ENTRIES) {
                val keysToDrop = paletteCache.keys
                    .filter { it != activeArtworkSourceKey }
                    .take(MAX_PALETTE_CACHE_ENTRIES / 4)
                keysToDrop.forEach { paletteCache.remove(it) }
            }
            paletteCache[palette.sourceKey] = palette
        }
        val effectivePalette = gradePaletteForSkin(palette)
        if (targetPalette == effectivePalette) return
        targetPalette = effectivePalette
        // Also update animated colors immediately as initial values so non-composed callers see the update
        animatedPrimary = effectivePalette.primaryAccent
        animatedSecondary = effectivePalette.secondaryAccent
        animatedGlow = effectivePalette.primaryGlow
        // Synchronize artist gradient fallback if no artist-specific gradient overrides it yet
        if (activeArtistGradientPalette.sourceKey == "default" ||
            activeArtistGradientPalette.sourceKey == palette.sourceKey
        ) {
            activeArtistGradientPalette = gradeGradientForSkin(
                effectivePalette.toArtistDynamicGradientPalette(
                    artistName = activeArtistGradientPalette.artistName
                )
            )
        }
    }

    fun applyArtistGradientPalette(gradientPalette: ArtistDynamicGradientPalette) {
        if (gradientPalette.sourceKey.isNotEmpty()) {
            if (artistGradientCache.size >= MAX_PALETTE_CACHE_ENTRIES) {
                val keysToDrop = artistGradientCache.keys.take(MAX_PALETTE_CACHE_ENTRIES / 4)
                keysToDrop.forEach { artistGradientCache.remove(it) }
            }
            artistGradientCache[gradientPalette.sourceKey] = gradientPalette
        }
        activeArtistGradientPalette = gradeGradientForSkin(gradientPalette)
    }

    fun applyAlbumBackdropPalette(
        gradientPalette: ArtistDynamicGradientPalette,
        blurredBackdrop: ImageBitmap? = null
    ) {
        if (gradientPalette.sourceKey.isNotEmpty()) {
            if (albumBackdropCache.size >= MAX_PALETTE_CACHE_ENTRIES) {
                val keysToDrop = albumBackdropCache.keys
                    .filter { it != activeAlbumBackdropKey }
                    .take(MAX_PALETTE_CACHE_ENTRIES / 4)
                keysToDrop.forEach { albumBackdropCache.remove(it) }
            }
            albumBackdropCache[gradientPalette.sourceKey] = gradientPalette
            if (blurredBackdrop != null) {
                if (blurredBackdropCache.size >= MAX_BLURRED_BACKDROP_CACHE_ENTRIES) {
                    val blurKeysToDrop = blurredBackdropCache.keys
                        .filter { it != activeAlbumBackdropKey }
                        .take(MAX_BLURRED_BACKDROP_CACHE_ENTRIES / 3)
                    blurKeysToDrop.forEach { blurredBackdropCache.remove(it) }
                }
                blurredBackdropCache[gradientPalette.sourceKey] = blurredBackdrop
            }
        }
        val effectiveGradient = gradeGradientForSkin(gradientPalette)
        activeAlbumBackdropPalette = effectiveGradient
        activeArtistGradientPalette = effectiveGradient
        if (blurredBackdrop != null) {
            activeBlurredAlbumBackdrop = blurredBackdrop
        } else if (gradientPalette.sourceKey.isNotEmpty()) {
            activeBlurredAlbumBackdrop = blurredBackdropCache[gradientPalette.sourceKey]
        }
    }

    /**
     * Sets a user-selected static accent color (e.g. Zune Magenta, Tangerine, Cyan, Emerald, Purple, Crimson, etc.)
     * and automatically calculates secondary and glow accents.
     */
    fun setManualAccentColor(id: String, primary: Color, secondary: Color? = null) {
        selectedAccentId = id
        isAutoDynamicEnabled = false
        val hsl = FloatArray(3)
        val argb = primary.toArgb()
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        ZuneArtworkColorExtractor.rgbToHsl(r, g, b, hsl)

        val secColor = secondary ?: run {
            val secHue = (hsl[0] + 26f) % 360f
            val secSat = (hsl[1] * 1.02f).coerceIn(0.65f, 0.98f)
            val secLight = (hsl[2] + 0.04f).coerceIn(0.50f, 0.70f)
            ZuneArtworkColorExtractor.hslToComposeColor(secHue, secSat, secLight)
        }

        val glowColor = run {
            val glowLight = (hsl[2] + 0.14f).coerceIn(0.60f, 0.82f)
            ZuneArtworkColorExtractor.hslToComposeColor(hsl[0], (hsl[1] * 1.05f).coerceIn(0.70f, 1f), glowLight)
        }

        val manualPalette = ZuneDynamicThemePalette(
            primaryAccent = primary,
            secondaryAccent = secColor,
            primaryGlow = glowColor,
            sourceKey = "manual_$id"
        )
        applyPalette(manualPalette)
    }

    /** Active manual hue in degrees [0f..360f]. Defaults to 330f (Zune Magenta / Neon Pink). */
    private var _manualHue by mutableStateOf(330f)
    val manualHue: Float get() = _manualHue

    /**
     * Sets the accent color directly from a hue angle in degrees (0f..360f).
     * Converts to vibrant Compose Color, calculates harmonized secondary and glow accents,
     * and applies the palette across the entire application immediately.
     */
    fun setManualHue(hue: Float) {
        val clampedHue = ((hue % 360f) + 360f) % 360f
        _manualHue = clampedHue
        val primary = ZuneArtworkColorExtractor.hslToComposeColor(
            h = clampedHue,
            s = 0.90f,
            l = 0.54f
        )
        val id = "hue_${clampedHue.toInt()}"
        setManualAccentColor(id = id, primary = primary)
    }

    /**
     * Resolves a human-readable title for a given hue angle.
     */
    fun getHueTitle(hue: Float = manualHue): String {
        val h = ((hue % 360f) + 360f) % 360f
        return when {
            h < 15f || h >= 345f -> "Crimson Red"
            h < 40f -> "Sunset Orange"
            h < 65f -> "Amber Gold"
            h < 85f -> "Lime Yellow"
            h < 155f -> "Emerald Green"
            h < 190f -> "Mint Turquoise"
            h < 225f -> "Electric Cyan"
            h < 265f -> "Cobalt Blue"
            h < 295f -> "Deep Violet"
            h < 345f -> "Zune Magenta"
            else -> "Ruby Red"
        }
    }

    /**
     * Restores automatic dynamic artwork color adaptation.
     */
    fun setAutoDynamicMode() {
        selectedAccentId = "auto"
        isAutoDynamicEnabled = true
        val cached = if (activeArtworkSourceKey.isNotEmpty()) paletteCache[activeArtworkSourceKey] else null
        if (cached != null) {
            applyPalette(cached)
        } else {
            resetToDefault()
        }
    }

    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            val activeKey = activeArtworkSourceKey
            val activeEntry = if (activeKey.isNotEmpty()) paletteCache[activeKey] else null
            val activeAlbumKey = activeAlbumBackdropKey
            val activeAlbumEntry = if (activeAlbumKey.isNotEmpty()) albumBackdropCache[activeAlbumKey] else null
            val activeBlurEntry = if (activeAlbumKey.isNotEmpty()) blurredBackdropCache[activeAlbumKey] else null
            paletteCache.clear()
            artistGradientCache.clear()
            albumBackdropCache.clear()
            blurredBackdropCache.clear()
            if (activeKey.isNotEmpty() && activeEntry != null) {
                paletteCache[activeKey] = activeEntry
            }
            if (activeAlbumKey.isNotEmpty() && activeAlbumEntry != null) {
                albumBackdropCache[activeAlbumKey] = activeAlbumEntry
            }
            if (activeAlbumKey.isNotEmpty() && activeBlurEntry != null) {
                blurredBackdropCache[activeAlbumKey] = activeBlurEntry
            }
        }
    }

    fun resetToDefault() {
        activeArtworkSourceKey = ""
        activeAlbumBackdropKey = ""
        val def = defaultPaletteForSkin(activeSkinMode)
        targetPalette = def
        animatedPrimary = def.primaryAccent
        animatedSecondary = def.secondaryAccent
        animatedGlow = def.primaryGlow
        activeArtistGradientPalette = def.toArtistDynamicGradientPalette()
        activeAlbumBackdropPalette = def.toArtistDynamicGradientPalette()
        activeBlurredAlbumBackdrop = null
    }

    fun getCachedPalette(sourceKey: String): ZuneDynamicThemePalette? {
        if (sourceKey.isBlank()) return null
        return paletteCache[sourceKey.trim()]
    }

    fun getCachedArtistGradientPalette(sourceKey: String): ArtistDynamicGradientPalette? {
        if (sourceKey.isBlank()) return null
        return artistGradientCache[sourceKey.trim()]
    }

    /**
     * Called when an artist artwork Drawable finishes loading in [com.example.ui.components.ZuneArtworkImage].
     * Extracts the dominant and companion gradient palette from the artist's artwork for the
     * music player's slow-moving, high-blur dynamic gradient background.
     */
    suspend fun onArtistArtworkDrawableLoaded(
        artistName: String,
        sourceKey: String,
        drawable: Drawable
    ) {
        val cleanKey = sourceKey.trim().ifEmpty { OnlineArtworkClient.artistCacheKey(artistName) }
        if (cleanKey.isEmpty()) return

        artistGradientCache[cleanKey]?.let { cached ->
            withContext(Dispatchers.Main.immediate) {
                applyArtistGradientPalette(cached)
            }
            return
        }

        val extracted = withContext(Dispatchers.Default) {
            ZuneArtworkColorExtractor.extractArtistGradientPaletteFromDrawable(
                drawable = drawable,
                artistName = artistName,
                sourceKey = cleanKey
            )
        }
        if (extracted != null) {
            artistGradientCache[cleanKey] = extracted
            val artistKey = OnlineArtworkClient.artistCacheKey(artistName)
            if (artistKey.isNotEmpty()) {
                artistGradientCache[artistKey] = extracted
            }
            withContext(Dispatchers.Main.immediate) {
                applyArtistGradientPalette(extracted)
                // Only fall back onto activeAlbumBackdropPalette if no album-specific palette is active
                val hasResolvedAlbumBackdrop = activeAlbumBackdropKey.isNotEmpty() &&
                    albumBackdropCache.containsKey(activeAlbumBackdropKey)
                if (!hasResolvedAlbumBackdrop) {
                    activeAlbumBackdropPalette = extracted
                }
                if (isAutoDynamicEnabled && !hasResolvedAlbumBackdrop) {
                    applyPalette(
                        ZuneDynamicThemePalette(
                            primaryAccent = extracted.dominantColor,
                            secondaryAccent = extracted.secondaryColor,
                            primaryGlow = extracted.tertiaryColor,
                            sourceKey = cleanKey,
                            deepAmbient = extracted.deepAmbientColor
                        )
                    )
                }
            }
        }
    }

    fun matchesActiveAlbumBackdrop(
        artistName: String,
        albumTitle: String,
        sourceKey: String
    ): Boolean {
        val currentKey = activeAlbumBackdropKey
        if (currentKey.isBlank()) return false
        val cleanSource = sourceKey.trim()
        if (cleanSource.equals(currentKey, ignoreCase = true)) return true
        val albumKey = OnlineArtworkClient.albumCacheKey(artistName, albumTitle)
        return albumKey.isNotEmpty() && albumKey.equals(currentKey, ignoreCase = true)
    }

    /**
     * Called when an album or track cover Drawable finishes loading in
     * [com.example.ui.components.ZuneArtworkImage]. Extracts dominant + companion colors
     * and generates a soft blurred backdrop image directly from the album art.
     */
    suspend fun onAlbumArtworkDrawableLoaded(
        artistName: String,
        albumTitle: String,
        sourceKey: String,
        drawable: Drawable
    ) {
        val albumKey = OnlineArtworkClient.albumCacheKey(artistName, albumTitle)
        val cleanKey = albumKey.ifEmpty { sourceKey.trim() }
        if (cleanKey.isEmpty()) return

        val existing = albumBackdropCache[cleanKey]
        val existingBlur = blurredBackdropCache[cleanKey]
        if (existing != null && existingBlur != null) {
            if (matchesActiveAlbumBackdrop(artistName, albumTitle, sourceKey)) {
                withContext(Dispatchers.Main.immediate) {
                    applyAlbumBackdropPalette(existing, existingBlur)
                }
            }
            return
        }

        val (extracted, blurredBitmap) = withContext(Dispatchers.Default) {
            val bitmap = ZuneArtworkColorExtractor.drawableToSampledBitmap(drawable, maxDim = 64)
            val palette = bitmap?.let {
                ZuneArtworkColorExtractor.extractArtistGradientPaletteFromBitmap(
                    bitmap = it,
                    artistName = artistName,
                    sourceKey = cleanKey
                )
            }
            val blurred = bitmap?.let {
                ZuneArtworkColorExtractor.createBlurredBackdropImageBitmap(it)
            }
            palette to blurred
        }

        if (extracted != null) {
            albumBackdropCache[cleanKey] = extracted
            if (blurredBitmap != null) {
                blurredBackdropCache[cleanKey] = blurredBitmap
            }
            val stillActive = activeAlbumBackdropKey.isEmpty() ||
                matchesActiveAlbumBackdrop(artistName, albumTitle, sourceKey)
            if (stillActive) {
                withContext(Dispatchers.Main.immediate) {
                    applyAlbumBackdropPalette(extracted, blurredBitmap)
                    if (isAutoDynamicEnabled) {
                        applyPalette(
                            ZuneDynamicThemePalette(
                                primaryAccent = extracted.dominantColor,
                                secondaryAccent = extracted.secondaryColor,
                                primaryGlow = extracted.tertiaryColor,
                                sourceKey = cleanKey,
                                deepAmbient = extracted.deepAmbientColor
                            )
                        )
                    }
                }
            }
        }
    }

    /**
     * Resolves and extracts the dominant color gradient palette + blurred ambient bitmap
     * primarily from the current **album art** (checking memory cache, persistent disk cache,
     * and Coil), falling back to artist artwork only when album art is unavailable.
     */
    suspend fun resolveAlbumBackdropGradientPalette(
        context: Context,
        artistName: String,
        albumTitle: String,
        albumArtworkUrl: String,
        fallbackArtistArtworkUrl: String = ""
    ): ArtistDynamicGradientPalette {
        val cleanArtist = artistName.trim()
        val cleanAlbum = albumTitle.trim()
        val cleanAlbumUrl = albumArtworkUrl.trim()
        val cleanFallbackUrl = fallbackArtistArtworkUrl.trim()

        val albumKey = if (cleanAlbum.isNotEmpty() || cleanArtist.isNotEmpty()) {
            OnlineArtworkClient.albumCacheKey(cleanArtist, cleanAlbum)
        } else {
            ""
        }
        val albumUrlKey = if (cleanAlbumUrl.isNotEmpty()) {
            OnlineArtworkClient.normalizeUrlCacheKey(cleanAlbumUrl)
        } else {
            ""
        }
        val fallbackUrlKey = if (cleanFallbackUrl.isNotEmpty()) {
            OnlineArtworkClient.normalizeUrlCacheKey(cleanFallbackUrl)
        } else {
            ""
        }
        val artistKey = OnlineArtworkClient.artistCacheKey(cleanArtist)
        val lookupKey = albumKey.ifEmpty { albumUrlKey }.ifEmpty { fallbackUrlKey }.ifEmpty { artistKey }

        if (lookupKey.isEmpty()) {
            return activeAlbumBackdropPalette
        }

        activeAlbumBackdropKey = lookupKey

        val cachedPalette = albumBackdropCache[lookupKey]
            ?: albumUrlKey.takeIf { it.isNotEmpty() }?.let { albumBackdropCache[it] }
        val cachedBlur = blurredBackdropCache[lookupKey]
            ?: albumUrlKey.takeIf { it.isNotEmpty() }?.let { blurredBackdropCache[it] }
        if (cachedPalette != null && cachedBlur != null) {
            withContext(Dispatchers.Main.immediate) {
                applyAlbumBackdropPalette(cachedPalette, cachedBlur)
                if (isAutoDynamicEnabled) {
                    applyPalette(
                        ZuneDynamicThemePalette(
                            primaryAccent = cachedPalette.dominantColor,
                            secondaryAccent = cachedPalette.secondaryColor,
                            primaryGlow = cachedPalette.tertiaryColor,
                            sourceKey = lookupKey,
                            deepAmbient = cachedPalette.deepAmbientColor
                        )
                    )
                }
            }
            return cachedPalette
        }

        val resolvedPair = withContext(Dispatchers.IO) {
            // 1. Prioritize album art on disk cache (by URL first, then album cache key)
            val albumDiskFile = (if (cleanAlbumUrl.isNotEmpty()) {
                OnlineArtworkClient.getDiskCachedFileByUrl(cleanAlbumUrl, ArtworkResolutionStage.LOW_RES)
                    ?: OnlineArtworkClient.getDiskCachedFileByUrl(cleanAlbumUrl, ArtworkResolutionStage.FULL_RES)
            } else null)
                ?: (if (albumKey.isNotEmpty()) {
                    OnlineArtworkClient.getDiskCachedFile(albumKey, ArtworkResolutionStage.LOW_RES)
                        ?: OnlineArtworkClient.getDiskCachedFile(albumKey, ArtworkResolutionStage.FULL_RES)
                } else null)

            if (albumDiskFile != null && albumDiskFile.exists()) {
                val bmp = decodeSampledBitmapFromFile(albumDiskFile, targetDim = 64)
                if (bmp != null) {
                    try {
                        val palette = ZuneArtworkColorExtractor.extractArtistGradientPaletteFromBitmap(
                            bitmap = bmp,
                            artistName = cleanArtist,
                            sourceKey = lookupKey
                        )
                        if (palette != null) {
                            val blurred = ZuneArtworkColorExtractor.createBlurredBackdropImageBitmap(bmp)
                            return@withContext palette to blurred
                        }
                    } finally {
                        if (!bmp.isRecycled) {
                            runCatching { bmp.recycle() }
                        }
                    }
                }
            }

            // 2. Fetch album art via Coil (if URL present) before falling back to artist artwork
            val urlsToTry = listOf(cleanAlbumUrl, cleanFallbackUrl).filter { it.isNotEmpty() }.distinct()
            for (url in urlsToTry) {
                try {
                    val request = ImageRequest.Builder(context)
                        .data(url)
                        .size(64, 64)
                        .scale(Scale.FILL)
                        .allowHardware(false)
                        .build()
                    val result = Coil.imageLoader(context).execute(request)
                    if (result is SuccessResult) {
                        val bmp = ZuneArtworkColorExtractor.drawableToSampledBitmap(result.drawable, maxDim = 64)
                        if (bmp != null) {
                            val palette = ZuneArtworkColorExtractor.extractArtistGradientPaletteFromBitmap(
                                bitmap = bmp,
                                artistName = cleanArtist,
                                sourceKey = lookupKey
                            )
                            if (palette != null) {
                                val blurred = ZuneArtworkColorExtractor.createBlurredBackdropImageBitmap(bmp)
                                return@withContext palette to blurred
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            // 3. Final fallback: artist disk cache
            val fallbackDiskFile = (if (cleanFallbackUrl.isNotEmpty()) {
                OnlineArtworkClient.getDiskCachedFileByUrl(cleanFallbackUrl, ArtworkResolutionStage.LOW_RES)
                    ?: OnlineArtworkClient.getDiskCachedFileByUrl(cleanFallbackUrl, ArtworkResolutionStage.FULL_RES)
            } else null)
                ?: (if (artistKey.isNotEmpty()) {
                    OnlineArtworkClient.getDiskCachedFile(artistKey, ArtworkResolutionStage.LOW_RES)
                        ?: OnlineArtworkClient.getDiskCachedFile(artistKey, ArtworkResolutionStage.FULL_RES)
                } else null)

            if (fallbackDiskFile != null && fallbackDiskFile.exists()) {
                val bmp = decodeSampledBitmapFromFile(fallbackDiskFile, targetDim = 64)
                if (bmp != null) {
                    try {
                        val palette = ZuneArtworkColorExtractor.extractArtistGradientPaletteFromBitmap(
                            bitmap = bmp,
                            artistName = cleanArtist,
                            sourceKey = lookupKey
                        )
                        if (palette != null) {
                            val blurred = ZuneArtworkColorExtractor.createBlurredBackdropImageBitmap(bmp)
                            return@withContext palette to blurred
                        }
                    } finally {
                        if (!bmp.isRecycled) {
                            runCatching { bmp.recycle() }
                        }
                    }
                }
            }

            null
        }

        if (resolvedPair != null) {
            val (palette, blurred) = resolvedPair
            albumBackdropCache[lookupKey] = palette
            if (albumUrlKey.isNotEmpty()) {
                albumBackdropCache[albumUrlKey] = palette
            }
            if (blurred != null) {
                blurredBackdropCache[lookupKey] = blurred
                if (albumUrlKey.isNotEmpty()) {
                    blurredBackdropCache[albumUrlKey] = blurred
                }
            }
            if (activeAlbumBackdropKey == lookupKey) {
                withContext(Dispatchers.Main.immediate) {
                    applyAlbumBackdropPalette(palette, blurred)
                    if (isAutoDynamicEnabled) {
                        applyPalette(
                            ZuneDynamicThemePalette(
                                primaryAccent = palette.dominantColor,
                                secondaryAccent = palette.secondaryColor,
                                primaryGlow = palette.tertiaryColor,
                                sourceKey = lookupKey,
                                deepAmbient = palette.deepAmbientColor
                            )
                        )
                    }
                }
            }
            return palette
        }

        return activeAlbumBackdropPalette
    }

    /**
     * Resolves and extracts the dominant color gradient palette from the current artist's artwork
     * (checking memory cache, persistent disk LRU cache for artist/backdrop/album, and Coil's image loader).
     */
    suspend fun resolveArtistGradientPalette(
        context: Context,
        artistName: String,
        artistArtworkUrl: String,
        fallbackArtworkUrl: String = ""
    ): ArtistDynamicGradientPalette {
        val cleanArtist = artistName.trim()
        val cleanPrimaryUrl = artistArtworkUrl.trim()
        val cleanFallbackUrl = fallbackArtworkUrl.trim()
        val effectiveUrl = cleanPrimaryUrl.ifEmpty { cleanFallbackUrl }
        val artistKey = OnlineArtworkClient.artistCacheKey(cleanArtist)
        val urlKey = if (effectiveUrl.isNotEmpty()) OnlineArtworkClient.normalizeUrlCacheKey(effectiveUrl) else ""
        val lookupKey = urlKey.ifEmpty { artistKey }

        if (lookupKey.isEmpty()) {
            return activeArtistGradientPalette
        }

        artistGradientCache[lookupKey]?.let { cached ->
            withContext(Dispatchers.Main.immediate) {
                applyArtistGradientPalette(cached)
            }
            return cached
        }
        if (artistKey.isNotEmpty()) {
            artistGradientCache[artistKey]?.let { cached ->
                withContext(Dispatchers.Main.immediate) {
                    applyArtistGradientPalette(cached)
                }
                return cached
            }
        }

        val extracted = withContext(Dispatchers.IO) {
            val diskFile = (if (artistKey.isNotEmpty()) {
                OnlineArtworkClient.getDiskCachedFile(artistKey, ArtworkResolutionStage.LOW_RES)
                    ?: OnlineArtworkClient.getDiskCachedFile(artistKey, ArtworkResolutionStage.FULL_RES)
            } else null)
                ?: (if (cleanPrimaryUrl.isNotEmpty()) {
                    OnlineArtworkClient.getDiskCachedFileByUrl(cleanPrimaryUrl, ArtworkResolutionStage.LOW_RES)
                        ?: OnlineArtworkClient.getDiskCachedFileByUrl(cleanPrimaryUrl, ArtworkResolutionStage.FULL_RES)
                } else null)
                ?: (if (cleanFallbackUrl.isNotEmpty()) {
                    OnlineArtworkClient.getDiskCachedFileByUrl(cleanFallbackUrl, ArtworkResolutionStage.LOW_RES)
                        ?: OnlineArtworkClient.getDiskCachedFileByUrl(cleanFallbackUrl, ArtworkResolutionStage.FULL_RES)
                } else null)

            if (diskFile != null && diskFile.exists()) {
                val bmp = decodeSampledBitmapFromFile(diskFile, targetDim = 64)
                if (bmp != null) {
                    try {
                        val palette = ZuneArtworkColorExtractor.extractArtistGradientPaletteFromBitmap(
                            bitmap = bmp,
                            artistName = cleanArtist,
                            sourceKey = lookupKey
                        )
                        if (palette != null) return@withContext palette
                    } finally {
                        if (!bmp.isRecycled) {
                            runCatching { bmp.recycle() }
                        }
                    }
                }
            }

            val urlsToTry = listOf(cleanPrimaryUrl, cleanFallbackUrl).filter { it.isNotEmpty() }.distinct()
            for (url in urlsToTry) {
                try {
                    val request = ImageRequest.Builder(context)
                        .data(url)
                        .size(64, 64)
                        .scale(Scale.FILL)
                        .allowHardware(false)
                        .build()
                    val result = Coil.imageLoader(context).execute(request)
                    if (result is SuccessResult) {
                        val palette = ZuneArtworkColorExtractor.extractArtistGradientPaletteFromDrawable(
                            drawable = result.drawable,
                            artistName = cleanArtist,
                            sourceKey = lookupKey
                        )
                        if (palette != null) return@withContext palette
                    }
                } catch (_: Throwable) {
                }
            }

            null
        }

        if (extracted != null) {
            artistGradientCache[lookupKey] = extracted
            if (artistKey.isNotEmpty()) {
                artistGradientCache[artistKey] = extracted
            }
            withContext(Dispatchers.Main.immediate) {
                applyArtistGradientPalette(extracted)
                if (isAutoDynamicEnabled) {
                    applyPalette(
                        ZuneDynamicThemePalette(
                            primaryAccent = extracted.dominantColor,
                            secondaryAccent = extracted.secondaryColor,
                            primaryGlow = extracted.tertiaryColor,
                            sourceKey = lookupKey,
                            deepAmbient = extracted.deepAmbientColor
                        )
                    )
                }
            }
            return extracted
        }

        return activeArtistGradientPalette
    }

    /**
     * Called when an artwork Drawable finishes loading in [com.example.ui.components.ZuneArtworkImage].
     * If [sourceKey] matches the active displayed artwork, extracts the dominant vibrant palette
     * and updates the UI theme.
     */
    suspend fun onArtworkDrawableLoaded(
        sourceKey: String,
        drawable: Drawable,
        forceApply: Boolean = false
    ) {
        val cleanKey = sourceKey.trim()
        if (cleanKey.isEmpty()) return

        val shouldApply = (forceApply ||
            (activeArtworkSourceKey.isNotEmpty() && activeArtworkSourceKey.equals(cleanKey, ignoreCase = true))) &&
            (isAutoDynamicEnabled || forceApply)

        if (!shouldApply) {
            return
        }

        val cached = paletteCache[cleanKey]
        if (cached != null) {
            withContext(Dispatchers.Main.immediate) {
                applyPalette(cached)
            }
            return
        }

        val extracted = withContext(Dispatchers.Default) {
            ZuneArtworkColorExtractor.extractPaletteFromDrawable(drawable, cleanKey)
        }
        if (extracted != null) {
            paletteCache[cleanKey] = extracted
            if (isAutoDynamicEnabled && activeArtworkSourceKey.equals(cleanKey, ignoreCase = true)) {
                withContext(Dispatchers.Main.immediate) {
                    applyPalette(extracted)
                }
            }
        }
    }

    /**
     * Resolves and extracts the dominant Zune theme color from the currently displayed
     * album, artist, or track artwork (checking memory cache, persistent disk LRU cache,
     * and Coil's image loader).
     */
    suspend fun updateFromDisplayedArtwork(
        context: Context,
        sourceKey: String,
        artworkUrl: String
    ) {
        val cleanKey = sourceKey.trim()
        val cleanUrl = artworkUrl.trim()
        if (cleanKey.isEmpty() && cleanUrl.isEmpty()) {
            return
        }

        val effectiveKey = cleanKey.ifEmpty { OnlineArtworkClient.normalizeUrlCacheKey(cleanUrl) }
        activeArtworkSourceKey = effectiveKey

        if (!isAutoDynamicEnabled) {
            return
        }

        paletteCache[effectiveKey]?.let { cached ->
            withContext(Dispatchers.Main.immediate) {
                applyPalette(cached)
            }
            return
        }

        val extractedPalette = withContext(Dispatchers.IO) {
            // 1. Check persistent ArtworkDiskLruCache (LOW_RES is 96x96 and fast to decode)
            val diskFile = OnlineArtworkClient.getDiskCachedFile(effectiveKey, ArtworkResolutionStage.LOW_RES)
                ?: OnlineArtworkClient.getDiskCachedFile(effectiveKey, ArtworkResolutionStage.FULL_RES)
                ?: OnlineArtworkClient.getDiskCachedFileByUrl(cleanUrl, ArtworkResolutionStage.LOW_RES)
                ?: OnlineArtworkClient.getDiskCachedFileByUrl(cleanUrl, ArtworkResolutionStage.FULL_RES)

            if (diskFile != null && diskFile.exists()) {
                val bmp = decodeSampledBitmapFromFile(diskFile, targetDim = 64)
                if (bmp != null) {
                    try {
                        val palette = ZuneArtworkColorExtractor.extractPaletteFromBitmap(bmp, effectiveKey)
                        if (palette != null) return@withContext palette
                    } finally {
                        if (!bmp.isRecycled) {
                            runCatching { bmp.recycle() }
                        }
                    }
                }
            }

            // 2. Request a compact 64x64 bitmap via Coil if URL is available
            if (cleanUrl.isNotEmpty()) {
                try {
                    val request = ImageRequest.Builder(context)
                        .data(cleanUrl)
                        .size(64, 64)
                        .scale(Scale.FILL)
                        .allowHardware(false)
                        .build()
                    val result = Coil.imageLoader(context).execute(request)
                    if (result is SuccessResult) {
                        val palette = ZuneArtworkColorExtractor.extractPaletteFromDrawable(
                            drawable = result.drawable,
                            sourceKey = effectiveKey
                        )
                        if (palette != null) return@withContext palette
                    }
                } catch (_: Throwable) {
                }
            }

            null
        }

        if (extractedPalette != null) {
            paletteCache[effectiveKey] = extractedPalette
            if (activeArtworkSourceKey == effectiveKey) {
                withContext(Dispatchers.Main.immediate) {
                    applyPalette(extractedPalette)
                }
            }
        }
    }

    private const val MAX_DECODE_FILE_BYTES = 24L * 1024L * 1024L
    private const val MAX_DECODE_DIMENSION = 16384
    private const val MIN_IMAGE_HEADER_BYTES = 12

    private fun hasValidImageHeader(header: ByteArray, length: Int): Boolean {
        if (length < MIN_IMAGE_HEADER_BYTES || header.size < MIN_IMAGE_HEADER_BYTES) return false
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        // JPEG: FF D8 FF
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 &&
            (header[4].toInt() and 0xFF) == 0x0D &&
            (header[5].toInt() and 0xFF) == 0x0A &&
            (header[6].toInt() and 0xFF) == 0x1A &&
            (header[7].toInt() and 0xFF) == 0x0A
        ) return true
        // GIF87a / GIF89a
        if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38 &&
            ((header[4].toInt() and 0xFF) == 0x37 || (header[4].toInt() and 0xFF) == 0x39) &&
            (header[5].toInt() and 0xFF) == 0x61
        ) return true
        // WebP: RIFF....WEBP
        if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 &&
            (header[8].toInt() and 0xFF) == 0x57 &&
            (header[9].toInt() and 0xFF) == 0x45 &&
            (header[10].toInt() and 0xFF) == 0x42 &&
            (header[11].toInt() and 0xFF) == 0x50
        ) return true
        // BMP: BM
        if (b0 == 0x42 && b1 == 0x4D) return true
        // HEIF / AVIF / ISOBMFF: ....ftyp
        if ((header[4].toInt() and 0xFF) == 0x66 &&
            (header[5].toInt() and 0xFF) == 0x74 &&
            (header[6].toInt() and 0xFF) == 0x79 &&
            (header[7].toInt() and 0xFF) == 0x70
        ) return true
        return false
    }

    internal fun decodeSampledBitmapFromFile(file: java.io.File?, targetDim: Int = 64): Bitmap? {
        if (file == null) return null
        val safeTarget = targetDim.coerceIn(16, 512)
        return try {
            if (!file.exists() || !file.isFile || !file.canRead()) return null
            val fileLength = file.length()
            if (fileLength < MIN_IMAGE_HEADER_BYTES || fileLength > MAX_DECODE_FILE_BYTES) return null
            val header = ByteArray(MIN_IMAGE_HEADER_BYTES)
            val bytesRead = java.io.FileInputStream(file).use { fis ->
                var total = 0
                while (total < MIN_IMAGE_HEADER_BYTES) {
                    val read = fis.read(header, total, MIN_IMAGE_HEADER_BYTES - total)
                    if (read <= 0) break
                    total += read
                }
                total
            }
            if (!hasValidImageHeader(header, bytesRead)) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val outW = bounds.outWidth
            val outH = bounds.outHeight
            if (outW <= 0 || outH <= 0 || outW > MAX_DECODE_DIMENSION || outH > MAX_DECODE_DIMENSION) {
                return null
            }
            var sampleSize = 1
            while (outW / (sampleSize * 2) >= safeTarget &&
                outH / (sampleSize * 2) >= safeTarget
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
            if (decoded.isRecycled || decoded.width <= 0 || decoded.height <= 0) {
                return null
            }
            decoded
        } catch (_: Throwable) {
            null
        }
    }

    internal fun decodeSampledBitmap(bytes: ByteArray?, targetDim: Int): Bitmap? {
        if (bytes == null || bytes.size < MIN_IMAGE_HEADER_BYTES || bytes.size > MAX_DECODE_FILE_BYTES) return null
        if (!hasValidImageHeader(bytes, bytes.size)) return null
        val safeTarget = targetDim.coerceIn(16, 512)
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val outW = bounds.outWidth
            val outH = bounds.outHeight
            if (outW <= 0 || outH <= 0 || outW > MAX_DECODE_DIMENSION || outH > MAX_DECODE_DIMENSION) {
                return null
            }
            var sampleSize = 1
            while (outW / (sampleSize * 2) >= safeTarget &&
                outH / (sampleSize * 2) >= safeTarget
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
            if (decoded.isRecycled || decoded.width <= 0 || decoded.height <= 0) {
                return null
            }
            decoded
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Pure-Kotlin dominant color extraction and Zune HSL color grading engine.
 *
 * Extracts the most visually dominant vibrant hue from album or artist artwork, filters
 * out muddy grays/blacks/whites, and normalizes saturation and lightness so the UI's
 * primary accent, secondary gradient partner, and glow highlight always remain legible
 * and vivid against Zune's dark OLED surfaces.
 */
object ZuneArtworkColorExtractor {
    private const val NUM_HUE_BUCKETS = 36 // 10-degree hue bins

    private fun isHardwareBitmap(bitmap: Bitmap): Boolean {
        return android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
    }

    fun drawableToSampledBitmap(drawable: Drawable?, maxDim: Int = 64): Bitmap? {
        if (drawable == null) return null
        val safeMaxDim = maxDim.coerceIn(16, 256)
        return try {
            if (drawable is BitmapDrawable) {
                val src = drawable.bitmap ?: return null
                if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
                val copiedHardware = if (isHardwareBitmap(src)) {
                    src.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                } else {
                    null
                }
                val safe = copiedHardware ?: src
                if (safe.isRecycled || safe.width <= 0 || safe.height <= 0) {
                    if (copiedHardware != null && !copiedHardware.isRecycled) runCatching { copiedHardware.recycle() }
                    return null
                }
                val targetW = min(safe.width, safeMaxDim).coerceAtLeast(1)
                val targetH = min(safe.height, safeMaxDim).coerceAtLeast(1)
                if (safe.width != targetW || safe.height != targetH) {
                    val scaled = Bitmap.createScaledBitmap(safe, targetW, targetH, true)
                    if (copiedHardware != null && copiedHardware !== scaled && !copiedHardware.isRecycled) {
                        runCatching { copiedHardware.recycle() }
                    }
                    scaled.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
                } else {
                    safe
                }
            } else {
                val width = drawable.intrinsicWidth.coerceIn(16, safeMaxDim)
                val height = drawable.intrinsicHeight.coerceIn(16, safeMaxDim)
                val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val prevBounds = drawable.copyBounds()
                try {
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                } finally {
                    drawable.bounds = prevBounds
                }
                bmp.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Produces a compact 48x48 Gaussian-approximated blurred [ImageBitmap] directly from album art
     * pixels via a fast 2-pass separable box blur, enabling silky-smooth backdrop blur on all API levels.
     */
    fun createBlurredBackdropImageBitmap(bitmap: Bitmap?, radius: Int = 5): ImageBitmap? {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        var copiedHardware: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val safe = if (isHardwareBitmap(bitmap)) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { copiedHardware = it } ?: return null
            } else {
                bitmap
            }
            if (safe.isRecycled || safe.width <= 0 || safe.height <= 0) return null
            val targetSize = 48
            scaled = if (safe.width != targetSize || safe.height != targetSize) {
                Bitmap.createScaledBitmap(safe, targetSize, targetSize, true)
            } else {
                safe.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            }
            val workBitmap = scaled ?: return null
            if (workBitmap.isRecycled || workBitmap.width < targetSize || workBitmap.height < targetSize) {
                return null
            }
            val pixels = IntArray(targetSize * targetSize)
            workBitmap.getPixels(pixels, 0, targetSize, 0, 0, targetSize, targetSize)
            val blurredPixels = boxBlurArgbPixels(pixels, targetSize, targetSize, radius = radius, passes = 2)
            val outBitmap = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
            outBitmap.setPixels(blurredPixels, 0, targetSize, 0, 0, targetSize, targetSize)
            outBitmap.asImageBitmap()
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== bitmap && scaled !== copiedHardware && !scaled!!.isRecycled) {
                runCatching { scaled!!.recycle() }
            }
            if (copiedHardware != null && copiedHardware !== bitmap && !copiedHardware!!.isRecycled) {
                runCatching { copiedHardware!!.recycle() }
            }
        }
    }

    /**
     * Pure-Kotlin 2-pass separable box blur on ARGB pixel buffers (clamped edges, zero native deps).
     */
    fun boxBlurArgbPixels(
        src: IntArray,
        width: Int,
        height: Int,
        radius: Int = 4,
        passes: Int = 2
    ): IntArray {
        if (src.isEmpty() || width <= 0 || height <= 0 || radius <= 0 || passes <= 0) {
            return src.copyOf()
        }
        val total = width * height
        if (src.size < total) return src.copyOf()

        var current = src.copyOf()
        val temp = IntArray(total)
        val out = IntArray(total)
        val kernelSize = radius * 2 + 1

        repeat(passes) {
            // Horizontal pass
            for (y in 0 until height) {
                val rowOffset = y * width
                for (x in 0 until width) {
                    var sumA = 0
                    var sumR = 0
                    var sumG = 0
                    var sumB = 0
                    for (dx in -radius..radius) {
                        val sx = (x + dx).coerceIn(0, width - 1)
                        val argb = current[rowOffset + sx]
                        sumA += (argb ushr 24) and 0xFF
                        sumR += (argb ushr 16) and 0xFF
                        sumG += (argb ushr 8) and 0xFF
                        sumB += argb and 0xFF
                    }
                    temp[rowOffset + x] = ((sumA / kernelSize) shl 24) or
                        ((sumR / kernelSize) shl 16) or
                        ((sumG / kernelSize) shl 8) or
                        (sumB / kernelSize)
                }
            }
            // Vertical pass
            for (y in 0 until height) {
                for (x in 0 until width) {
                    var sumA = 0
                    var sumR = 0
                    var sumG = 0
                    var sumB = 0
                    for (dy in -radius..radius) {
                        val sy = (y + dy).coerceIn(0, height - 1)
                        val argb = temp[sy * width + x]
                        sumA += (argb ushr 24) and 0xFF
                        sumR += (argb ushr 16) and 0xFF
                        sumG += (argb ushr 8) and 0xFF
                        sumB += argb and 0xFF
                    }
                    out[y * width + x] = ((sumA / kernelSize) shl 24) or
                        ((sumR / kernelSize) shl 16) or
                        ((sumG / kernelSize) shl 8) or
                        (sumB / kernelSize)
                }
            }
            current = out.copyOf()
        }
        return current
    }

    /**
     * Extracts a [ZuneDynamicThemePalette] from a [Drawable] by rasterizing it to a
     * compact 48x48 software [Bitmap] and analyzing its pixel distribution.
     */
    fun extractPaletteFromDrawable(
        drawable: Drawable,
        sourceKey: String = ""
    ): ZuneDynamicThemePalette? {
        return try {
            val bitmap = drawableToSampledBitmap(drawable, maxDim = 64)
            bitmap?.let { extractPaletteFromBitmap(it, sourceKey) }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Extracts an [ArtistDynamicGradientPalette] from a [Drawable] for the music player's
     * slow-moving, high-blur dynamic gradient background.
     */
    fun extractArtistGradientPaletteFromDrawable(
        drawable: Drawable?,
        artistName: String = "",
        sourceKey: String = ""
    ): ArtistDynamicGradientPalette? {
        return try {
            val bitmap = drawableToSampledBitmap(drawable, maxDim = 64)
            bitmap?.let { extractArtistGradientPaletteFromBitmap(it, artistName, sourceKey) }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Extracts a [ZuneDynamicThemePalette] from an Android [Bitmap].
     */
    fun extractPaletteFromBitmap(
        bitmap: Bitmap?,
        sourceKey: String = ""
    ): ZuneDynamicThemePalette? {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        var copiedHardware: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val safeBitmap = if (isHardwareBitmap(bitmap)) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { copiedHardware = it } ?: return null
            } else {
                bitmap
            }
            if (safeBitmap.isRecycled || safeBitmap.width <= 0 || safeBitmap.height <= 0) return null
            val sampleW = min(safeBitmap.width, 48).coerceAtLeast(1)
            val sampleH = min(safeBitmap.height, 48).coerceAtLeast(1)
            val workBitmap = if (safeBitmap.width != sampleW || safeBitmap.height != sampleH) {
                Bitmap.createScaledBitmap(safeBitmap, sampleW, sampleH, true).also { scaled = it }
            } else {
                safeBitmap
            }
            if (workBitmap.isRecycled || workBitmap.width < sampleW || workBitmap.height < sampleH) return null
            val pixels = IntArray(sampleW * sampleH)
            workBitmap.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
            extractZuneThemePaletteFromPixels(pixels, sourceKey)
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== bitmap && scaled !== copiedHardware && !scaled!!.isRecycled) {
                runCatching { scaled!!.recycle() }
            }
            if (copiedHardware != null && copiedHardware !== bitmap && !copiedHardware!!.isRecycled) {
                runCatching { copiedHardware!!.recycle() }
            }
        }
    }

    /**
     * Extracts an [ArtistDynamicGradientPalette] from an Android [Bitmap].
     */
    fun extractArtistGradientPaletteFromBitmap(
        bitmap: Bitmap?,
        artistName: String = "",
        sourceKey: String = ""
    ): ArtistDynamicGradientPalette? {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        var copiedHardware: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val safeBitmap = if (isHardwareBitmap(bitmap)) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { copiedHardware = it } ?: return null
            } else {
                bitmap
            }
            if (safeBitmap.isRecycled || safeBitmap.width <= 0 || safeBitmap.height <= 0) return null
            val sampleW = min(safeBitmap.width, 48).coerceAtLeast(1)
            val sampleH = min(safeBitmap.height, 48).coerceAtLeast(1)
            val workBitmap = if (safeBitmap.width != sampleW || safeBitmap.height != sampleH) {
                Bitmap.createScaledBitmap(safeBitmap, sampleW, sampleH, true).also { scaled = it }
            } else {
                safeBitmap
            }
            if (workBitmap.isRecycled || workBitmap.width < sampleW || workBitmap.height < sampleH) return null
            val pixels = IntArray(sampleW * sampleH)
            workBitmap.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
            extractArtistGradientPaletteFromPixels(pixels, artistName, sourceKey)
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== bitmap && scaled !== copiedHardware && !scaled!!.isRecycled) {
                runCatching { scaled!!.recycle() }
            }
            if (copiedHardware != null && copiedHardware !== bitmap && !copiedHardware!!.isRecycled) {
                runCatching { copiedHardware!!.recycle() }
            }
        }
    }

    /**
     * Pure-Kotlin dominant color extractor operating directly on an array of ARGB pixels.
     *
     * 1. Converts each non-transparent pixel into HSL.
     * 2. Ignores near-black (`L < 0.12`), near-white (`L > 0.92`), and low-saturation grays (`S < 0.15`).
     * 3. Accumulates vibrancy-weighted scores across 36 hue buckets (10° per bucket).
     * 4. Computes the weighted average hue, saturation, and lightness of the winning bucket,
     *    then grades saturation into `[0.65, 0.95]` and lightness into `[0.50, 0.64]` for
     *    authentic Zune neon/jewel vibrancy on dark backgrounds.
     * 5. Derives a complementary secondary gradient accent (+28° hue shift) and a lighter glow color.
     */
    fun extractZuneThemePaletteFromPixels(
        pixels: IntArray,
        sourceKey: String = ""
    ): ZuneDynamicThemePalette {
        val artistPalette = extractArtistGradientPaletteFromPixels(
            pixels = pixels,
            artistName = "",
            sourceKey = sourceKey
        )
        return ZuneDynamicThemePalette(
            primaryAccent = artistPalette.dominantColor,
            secondaryAccent = artistPalette.secondaryColor,
            primaryGlow = artistPalette.tertiaryColor,
            sourceKey = sourceKey,
            deepAmbient = artistPalette.deepAmbientColor
        )
    }

    /**
     * Extracts an [ArtistDynamicGradientPalette] (dominant color, secondary companion color,
     * tertiary luminous glow, and deep ambient shadow color) from raw ARGB pixels of the
     * current artist's artwork.
     */
    fun extractArtistGradientPaletteFromPixels(
        pixels: IntArray,
        artistName: String = "",
        sourceKey: String = ""
    ): ArtistDynamicGradientPalette {
        if (pixels.isEmpty()) {
            return ArtistDynamicGradientPalette(artistName = artistName, sourceKey = sourceKey)
        }

        val bucketWeights = FloatArray(NUM_HUE_BUCKETS)
        val bucketHueSum = FloatArray(NUM_HUE_BUCKETS)
        val bucketSatSum = FloatArray(NUM_HUE_BUCKETS)
        val bucketLightSum = FloatArray(NUM_HUE_BUCKETS)

        var fallbackR = 0L
        var fallbackG = 0L
        var fallbackB = 0L
        var validOpaqueCount = 0

        val hsl = FloatArray(3)

        for (argb in pixels) {
            val alpha = (argb ushr 24) and 0xFF
            if (alpha < 128) continue

            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF

            fallbackR += r
            fallbackG += g
            fallbackB += b
            validOpaqueCount++

            rgbToHsl(r, g, b, hsl)
            val hue = hsl[0]       // 0f..360f
            val sat = hsl[1]       // 0f..1f
            val light = hsl[2]     // 0f..1f

            // Filter out near-black, near-white, and desaturated neutral grays
            if (light < 0.12f || light > 0.92f || sat < 0.15f) continue

            // Favor mid-lightness (0.50) and high saturation so extracted accent pops on dark UI
            val lightnessPreference = (1f - abs(light - 0.52f) * 1.45f).coerceIn(0.2f, 1f)
            val vibrancyWeight = sat.pow(1.35f) * lightnessPreference

            val bucketIndex = ((hue / 360f) * NUM_HUE_BUCKETS).toInt().coerceIn(0, NUM_HUE_BUCKETS - 1)
            bucketWeights[bucketIndex] += vibrancyWeight
            bucketHueSum[bucketIndex] += hue * vibrancyWeight
            bucketSatSum[bucketIndex] += sat * vibrancyWeight
            bucketLightSum[bucketIndex] += light * vibrancyWeight
        }

        var bestBucket = -1
        var bestWeight = 0f
        for (i in 0 until NUM_HUE_BUCKETS) {
            if (bucketWeights[i] > bestWeight) {
                bestWeight = bucketWeights[i]
                bestBucket = i
            }
        }

        val dominantHsl = if (bestBucket >= 0 && bestWeight > 0f) {
            val avgHue = (bucketHueSum[bestBucket] / bestWeight) % 360f
            val avgSat = (bucketSatSum[bestBucket] / bestWeight).coerceIn(0.65f, 0.95f)
            val avgLight = (bucketLightSum[bestBucket] / bestWeight).coerceIn(0.50f, 0.64f)
            floatArrayOf(avgHue, avgSat, avgLight)
        } else if (validOpaqueCount > 0) {
            // Monochrome/grayscale cover art fallback: use average RGB boosted into a sleek Zune accent
            val avgR = (fallbackR / validOpaqueCount).toInt()
            val avgG = (fallbackG / validOpaqueCount).toInt()
            val avgB = (fallbackB / validOpaqueCount).toInt()
            rgbToHsl(avgR, avgG, avgB, hsl)
            val baseHue = if (hsl[1] < 0.05f) 324f else hsl[0] // Default to Zune Magenta hue if pure achromatic
            floatArrayOf(
                baseHue,
                hsl[1].coerceIn(0.62f, 0.90f),
                hsl[2].coerceIn(0.52f, 0.64f)
            )
        } else {
            return ArtistDynamicGradientPalette(artistName = artistName, sourceKey = sourceKey)
        }

        // Look for a distinct secondary hue cluster in the artist's artwork (separated by >= 30 degrees)
        var secondBucket = -1
        var secondWeight = 0f
        if (bestBucket >= 0 && bestWeight > 0f) {
            for (i in 0 until NUM_HUE_BUCKETS) {
                val rawBucketDiff = abs(i - bestBucket)
                val circularBucketDist = min(rawBucketDiff, NUM_HUE_BUCKETS - rawBucketDiff)
                if (circularBucketDist >= 3 && bucketWeights[i] > secondWeight) {
                    secondWeight = bucketWeights[i]
                    secondBucket = i
                }
            }
        }

        val dominantColor = hslToComposeColor(
            h = dominantHsl[0],
            s = dominantHsl[1],
            l = dominantHsl[2]
        )

        val secondaryColor = if (secondBucket >= 0 && secondWeight >= bestWeight * 0.22f) {
            val secHue = (bucketHueSum[secondBucket] / secondWeight) % 360f
            val secSat = (bucketSatSum[secondBucket] / secondWeight).coerceIn(0.66f, 0.95f)
            val secLight = (bucketLightSum[secondBucket] / secondWeight).coerceIn(0.50f, 0.66f)
            hslToComposeColor(h = secHue, s = secSat, l = secLight)
        } else {
            // Secondary accent shifts hue by +28 degrees for warm Zune dual-tone gradients
            val secondaryHue = (dominantHsl[0] + 28f) % 360f
            val secondarySat = (dominantHsl[1] * 1.04f).coerceIn(0.68f, 0.96f)
            val secondaryLight = (dominantHsl[2] + 0.04f).coerceIn(0.52f, 0.68f)
            hslToComposeColor(
                h = secondaryHue,
                s = secondarySat,
                l = secondaryLight
            )
        }

        // Luminous glow variant (+14% lightness)
        val glowLight = (dominantHsl[2] + 0.14f).coerceIn(0.62f, 0.78f)
        val glowColor = hslToComposeColor(
            h = dominantHsl[0],
            s = (dominantHsl[1] * 1.05f).coerceIn(0.70f, 1.0f),
            l = glowLight
        )

        // Deep ambient shadow color tinted with the artist's dominant hue
        val deepAmbientColor = hslToComposeColor(
            h = dominantHsl[0],
            s = (dominantHsl[1] * 0.72f).coerceIn(0.42f, 0.75f),
            l = 0.11f
        )

        return ArtistDynamicGradientPalette(
            dominantColor = dominantColor,
            secondaryColor = secondaryColor,
            tertiaryColor = glowColor,
            deepAmbientColor = deepAmbientColor,
            blurRadiusDp = 34f,
            driftCycleDurationMs = 28_000L,
            artistName = artistName,
            sourceKey = sourceKey
        )
    }

    /**
     * Converts 8-bit RGB channels `[0..255]` into HSL (`outHsl[0] = 0..360`, `outHsl[1] = 0..1`, `outHsl[2] = 0..1`).
     */
    internal fun rgbToHsl(r: Int, g: Int, b: Int, outHsl: FloatArray) {
        val rf = (r.coerceIn(0, 255)) / 255f
        val gf = (g.coerceIn(0, 255)) / 255f
        val bf = (b.coerceIn(0, 255)) / 255f

        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC

        val l = (maxC + minC) * 0.5f
        if (delta < 0.00001f) {
            outHsl[0] = 0f
            outHsl[1] = 0f
            outHsl[2] = l
            return
        }

        val s = if (l > 0.5f) {
            delta / (2f - maxC - minC).coerceAtLeast(0.0001f)
        } else {
            delta / (maxC + minC).coerceAtLeast(0.0001f)
        }

        var h = when (maxC) {
            rf -> ((gf - bf) / delta) + (if (gf < bf) 6f else 0f)
            gf -> ((bf - rf) / delta) + 2f
            else -> ((rf - gf) / delta) + 4f
        }
        h = (h * 60f) % 360f
        if (h < 0f) h += 360f

        outHsl[0] = h
        outHsl[1] = s.coerceIn(0f, 1f)
        outHsl[2] = l.coerceIn(0f, 1f)
    }

    /**
     * Converts HSL (`h` in `0..360`, `s` in `0..1`, `l` in `0..1`) into a Jetpack Compose [Color].
     */
    internal fun hslToComposeColor(h: Float, s: Float, l: Float): Color {
        val normH = ((h % 360f) + 360f) % 360f
        val normS = s.coerceIn(0f, 1f)
        val normL = l.coerceIn(0f, 1f)

        val c = (1f - abs(2f * normL - 1f)) * normS
        val x = c * (1f - abs(((normH / 60f) % 2f) - 1f))
        val m = normL - c * 0.5f

        val (rPrime, gPrime, bPrime) = when {
            normH < 60f -> Triple(c, x, 0f)
            normH < 120f -> Triple(x, c, 0f)
            normH < 180f -> Triple(0f, c, x)
            normH < 240f -> Triple(0f, x, c)
            normH < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }

        val r = ((rPrime + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((gPrime + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((bPrime + m) * 255f).roundToInt().coerceIn(0, 255)

        val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        return Color(argb)
    }

    /**
     * Helper to convert a Compose [Color] into its 32-bit ARGB integer representation.
     */
    fun colorToArgbInt(color: Color): Int = color.toArgb()
}
