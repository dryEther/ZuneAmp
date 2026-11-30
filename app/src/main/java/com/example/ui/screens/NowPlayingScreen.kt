package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.remote.LrcParser
import com.example.data.remote.LyricsDisplayMode
import com.example.data.remote.LyricsTranslationState
import com.example.model.AtmosphereType
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.Track
import com.example.ui.animation.rememberAnimatedPlayerBackdropBlur
import com.example.ui.animation.zuneAtmosphereBackdropBlur
import com.example.ui.animation.zuneKenBurns
import com.example.ui.animation.zuneSubScreenSlideTransition
import com.example.ui.animation.zuneTilt
import com.example.ui.animation.zuneTrackChangeSlideTransition
import kotlin.math.roundToInt
import com.example.data.player.AtmosphereEngineSnapshot
import com.example.data.player.UsbDacSignalSnapshot
import com.example.ui.components.AtmosphereVisualOverlay
import com.example.ui.components.PlaybackSettingsSheet
import com.example.ui.components.ZuneAudioBadge
import com.example.ui.components.ZuneLiveLyricTeleprompterCard
import com.example.ui.components.ZuneSyncedLyricsViewer
import com.example.ui.components.formatTime
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

import android.content.Context
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.example.ui.theme.ArtistDynamicGradientPalette
import com.example.ui.theme.ZuneThemeColorController
import kotlin.math.cos
import kotlin.math.sin

enum class ZuneNowPlayingMode(val label: String) {
    BACKDROP("backdrop"),
    COVER("album art"),
    LYRICS("lyrics & bio")
}

/**
 * Snapshot of the slow-moving, high-blur dynamic gradient background state at a point in time,
 * driven by the dominant and companion colors extracted from the current artist's artwork.
 */
@Immutable
data class DynamicArtistGradientFrame(
    val dominantColorArgb: Int,
    val secondaryColorArgb: Int,
    val tertiaryColorArgb: Int,
    val deepAmbientColorArgb: Int,
    val primaryOrbCenterX: Float,
    val primaryOrbCenterY: Float,
    val secondaryOrbCenterX: Float,
    val secondaryOrbCenterY: Float,
    val tertiaryOrbCenterX: Float,
    val tertiaryOrbCenterY: Float,
    val primaryOrbRadiusFraction: Float,
    val secondaryOrbRadiusFraction: Float,
    val tertiaryOrbRadiusFraction: Float,
    val effectiveBlurDp: Float
)

/**
 * Resolved audio bandwidth, bit depth, sample rate, and signal chain telemetry
 * displayed on the Now Playing backdrop area when Bit-Perfect playback is active.
 */
@Immutable
data class BitPerfectBackdropTelemetry(
    val isBitPerfectActive: Boolean,
    val codecLabel: String,
    val audioBandwidthLabel: String,
    val bitDepthLabel: String,
    val sampleRateLabel: String,
    val outputRouteLabel: String,
    val compactBadgeLabel: String
)

private val BIT_DEPTH_REGEX = Regex("(\\d{1,2})\\s*-?\\s*bit", RegexOption.IGNORE_CASE)
private val SAMPLE_RATE_KHZ_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*khz", RegexOption.IGNORE_CASE)
private val KBPS_BANDWIDTH_REGEX = Regex("(\\d{2,5})\\s*kbps", RegexOption.IGNORE_CASE)

/**
 * Resolves the audio bandwidth (in kbps / Mbps), bit depth (e.g., 16-BIT / 24-BIT / 32-BIT PCM),
 * and sample rate for the Now Playing backdrop area during Bit-Perfect playback.
 */
fun resolveBitPerfectBackdropTelemetry(
    track: Track,
    playbackState: PlaybackState,
    playbackSettings: PlaybackSettings = PlaybackSettings(),
    usbDacSnapshot: UsbDacSignalSnapshot = UsbDacSignalSnapshot()
): BitPerfectBackdropTelemetry {
    val isBitPerfect = playbackState.isBitPerfectActive ||
        playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected) ||
        usbDacSnapshot.isEffectiveBitPerfect

    val rawBitrate = track.bitrate.trim()
    val upperBitrate = rawBitrate.uppercase()
    val upperFormat = track.format.trim().uppercase()

    val codecLabel = when {
        upperBitrate.contains("DSD") || upperFormat.contains("DSD") -> "DSD"
        upperBitrate.contains("FLAC") || upperFormat.contains("FLAC") -> "FLAC"
        upperBitrate.contains("ALAC") || upperFormat.contains("ALAC") -> "ALAC"
        upperBitrate.contains("WAV") || upperFormat.contains("WAV") -> "WAV"
        upperBitrate.contains("AIFF") || upperFormat.contains("AIFF") -> "AIFF"
        upperBitrate.contains("PCM") || upperFormat.contains("PCM") -> "PCM"
        upperBitrate.contains("AAC") || upperBitrate.contains("M4A") || upperFormat.contains("AAC") -> "AAC"
        upperBitrate.contains("MP3") || upperFormat.contains("MP3") -> "MP3"
        upperBitrate.contains("OGG") || upperBitrate.contains("OPUS") || upperFormat.contains("OGG") -> "OGG"
        isBitPerfect || upperFormat.contains("LOSSLESS") -> "FLAC"
        upperFormat.isNotBlank() && upperFormat != "DIRECT PLAY" -> upperFormat
        else -> "PCM"
    }

    val explicitKbps = KBPS_BANDWIDTH_REGEX.find(rawBitrate)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: playbackState.effectiveAudioBitrateKbps.takeIf { it > 0 }
        ?: 0

    val explicitBits = BIT_DEPTH_REGEX.find(rawBitrate)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: BIT_DEPTH_REGEX.find(track.format)?.groupValues?.getOrNull(1)?.toIntOrNull()

    val bitDepthNumeric = when {
        codecLabel == "DSD" -> 1
        explicitBits != null && explicitBits in listOf(16, 24, 32) -> explicitBits
        explicitKbps > 1450 -> 24
        explicitKbps in 1..1450 -> {
            if (upperBitrate.contains("HI-RES") ||
                (usbDacSnapshot.isUsbDacConnected &&
                    usbDacSnapshot.supportedBitDepthsLabel.contains("24") &&
                    !usbDacSnapshot.supportedBitDepthsLabel.contains("16"))
            ) {
                24
            } else {
                16
            }
        }
        usbDacSnapshot.isUsbDacConnected && usbDacSnapshot.supportedBitDepthsLabel.contains("24") &&
            !usbDacSnapshot.supportedBitDepthsLabel.contains("16") -> 24
        else -> 16
    }

    val bitDepthLabel = if (codecLabel == "DSD") {
        "1-BIT DSD"
    } else {
        "${bitDepthNumeric}-BIT PCM"
    }

    val explicitKhz = SAMPLE_RATE_KHZ_REGEX.find(rawBitrate)?.groupValues?.getOrNull(1)
        ?: SAMPLE_RATE_KHZ_REGEX.find(track.format)?.groupValues?.getOrNull(1)

    val sampleRateLabel = when {
        !explicitKhz.isNullOrBlank() -> "$explicitKhz KHZ"
        explicitKbps >= 8000 -> "192 KHZ"
        explicitKbps >= 4000 -> "96 KHZ"
        explicitKbps >= 2200 -> "48 KHZ"
        explicitKbps >= 1500 && bitDepthNumeric == 16 -> "48 KHZ"
        else -> "44.1 KHZ"
    }

    val resolvedKbps = if (explicitKbps > 0) {
        explicitKbps
    } else {
        when {
            bitDepthNumeric >= 24 && sampleRateLabel.startsWith("192") -> 9216
            bitDepthNumeric >= 24 && sampleRateLabel.startsWith("96") -> 4608
            bitDepthNumeric >= 24 && sampleRateLabel.startsWith("48") -> 2304
            bitDepthNumeric >= 24 -> 2116
            sampleRateLabel.startsWith("48") -> 1536
            codecLabel == "MP3" || codecLabel == "AAC" || codecLabel == "OGG" -> 320
            else -> 1411
        }
    }

    val audioBandwidthLabel = if (resolvedKbps >= 1000) {
        val mbps = String.format(java.util.Locale.US, "%.2f", resolvedKbps / 1000.0)
        "$resolvedKbps KBPS ($mbps MBPS)"
    } else {
        "$resolvedKbps KBPS"
    }

    val isUsbRouted = playbackState.isUsbDacConnected || usbDacSnapshot.isUsbDacConnected
    val outputRouteLabel = if (isUsbRouted) "USB DAC 1:1" else "UNITY 0.0 dB"
    val shortBitDepth = if (codecLabel == "DSD") "1-BIT DSD" else "${bitDepthNumeric}-BIT"
    val compactBadgeLabel = "$shortBitDepth • $resolvedKbps KBPS • $codecLabel"

    return BitPerfectBackdropTelemetry(
        isBitPerfectActive = isBitPerfect,
        codecLabel = codecLabel,
        audioBandwidthLabel = audioBandwidthLabel,
        bitDepthLabel = bitDepthLabel,
        sampleRateLabel = sampleRateLabel,
        outputRouteLabel = outputRouteLabel,
        compactBadgeLabel = compactBadgeLabel
    )
}

/**
 * Linearly interpolates between two 32-bit ARGB integers by [fraction] in `[0f..1f]`.
 */
fun interpolateArgbColor(startArgb: Int, endArgb: Int, fraction: Float): Int {
    val t = fraction.coerceIn(0f, 1f)
    if (t <= 0f) return startArgb
    if (t >= 1f) return endArgb
    val startA = (startArgb ushr 24) and 0xFF
    val startR = (startArgb ushr 16) and 0xFF
    val startG = (startArgb ushr 8) and 0xFF
    val startB = startArgb and 0xFF

    val endA = (endArgb ushr 24) and 0xFF
    val endR = (endArgb ushr 16) and 0xFF
    val endG = (endArgb ushr 8) and 0xFF
    val endB = endArgb and 0xFF

    val outA = (startA + ((endA - startA) * t).roundToInt()).coerceIn(0, 255)
    val outR = (startR + ((endR - startR) * t).roundToInt()).coerceIn(0, 255)
    val outG = (startG + ((endG - startG) * t).roundToInt()).coerceIn(0, 255)
    val outB = (startB + ((endB - startB) * t).roundToInt()).coerceIn(0, 255)

    return (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
}

/**
 * Computes the slow-moving orbital focal coordinates and high-blur parameters for the
 * music player's dynamic gradient background driven by [palette].
 */
fun computeDynamicArtistGradientFrame(
    palette: ArtistDynamicGradientPalette,
    elapsedMs: Long,
    mode: ZuneNowPlayingMode = ZuneNowPlayingMode.BACKDROP,
    baseBackdropBlurDp: Float = 28f
): DynamicArtistGradientFrame {
    val cycleMs = palette.driftCycleDurationMs.coerceAtLeast(8_000L)
    val safeElapsed = (elapsedMs % (cycleMs * 4L)).let { if (it < 0L) it + cycleMs * 4L else it }
    val basePhaseRad = (safeElapsed.toDouble() / cycleMs.toDouble()) * (2.0 * Math.PI)

    // Slow harmonic Lissajous trajectories keep the high-blur gradient orbs drifting organically
    val primaryX = (0.50 + 0.25 * sin(basePhaseRad)).toFloat().coerceIn(0.15f, 0.85f)
    val primaryY = (0.34 + 0.17 * cos(basePhaseRad * 0.75)).toFloat().coerceIn(0.14f, 0.86f)

    val secondaryX = (0.48 - 0.26 * cos(basePhaseRad * 0.85 + 1.15)).toFloat().coerceIn(0.15f, 0.85f)
    val secondaryY = (0.66 + 0.18 * sin(basePhaseRad * 0.65 + 0.72)).toFloat().coerceIn(0.14f, 0.86f)

    val tertiaryX = (0.52 + 0.22 * sin(basePhaseRad * 0.55 + 2.35)).toFloat().coerceIn(0.16f, 0.84f)
    val tertiaryY = (0.48 - 0.20 * sin(basePhaseRad * 0.90 + 1.80)).toFloat().coerceIn(0.16f, 0.84f)

    val minHighBlurDp = when (mode) {
        ZuneNowPlayingMode.BACKDROP -> 26f
        ZuneNowPlayingMode.COVER -> 32f
        ZuneNowPlayingMode.LYRICS -> 36f
    }
    val effectiveBlurDp = maxOf(baseBackdropBlurDp, palette.blurRadiusDp, minHighBlurDp).coerceIn(24f, 36f)

    return DynamicArtistGradientFrame(
        dominantColorArgb = palette.dominantColor.toArgb(),
        secondaryColorArgb = palette.secondaryColor.toArgb(),
        tertiaryColorArgb = palette.tertiaryColor.toArgb(),
        deepAmbientColorArgb = palette.deepAmbientColor.toArgb(),
        primaryOrbCenterX = primaryX,
        primaryOrbCenterY = primaryY,
        secondaryOrbCenterX = secondaryX,
        secondaryOrbCenterY = secondaryY,
        tertiaryOrbCenterX = tertiaryX,
        tertiaryOrbCenterY = tertiaryY,
        primaryOrbRadiusFraction = 0.88f,
        secondaryOrbRadiusFraction = 0.82f,
        tertiaryOrbRadiusFraction = 0.76f,
        effectiveBlurDp = effectiveBlurDp
    )
}

/**
 * Hardware-accelerated [SurfaceView] dynamic artist gradient, lighting, and scrim layer for Now Playing.
 *
 * Pulls the dominant and companion colors extracted from the current artist's artwork and renders
 * a slow-moving, high-blur multi-orb dynamic radial gradient background directly onto a GPU hardware
 * RenderNode without `SurfaceView` hole-punching, preserving the underlying artist backdrop image.
 */
class ZuneBackdropLightingSurfaceView(context: Context) : View(context) {

    companion object {
        private const val DRIFT_FRAME_INTERVAL_MS = 110L
        private const val COLOR_TRANSITION_DURATION_MS = 850L
    }

    var selectedAtmosphere: AtmosphereType = AtmosphereType.NONE
        set(value) {
            if (field != value) {
                field = value
                renderStaticLightingSurface()
            }
        }

    var accentColorArgb: Int = AndroidColor.rgb(0xEC, 0x00, 0x8C)
        set(value) {
            if (field != value) {
                field = value
                renderStaticLightingSurface()
            }
        }

    var isPlaying: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                val now = SystemClock.uptimeMillis()
                lastTickUptimeMs = now
                updateDriftLoopScheduling()
                renderStaticLightingSurface()
            }
        }

    var presentationMode: ZuneNowPlayingMode = ZuneNowPlayingMode.BACKDROP
        set(value) {
            if (field != value) {
                field = value
                renderStaticLightingSurface()
            }
        }

    private var startDominantArgb: Int = AndroidColor.rgb(0xEC, 0x00, 0x8C)
    private var startSecondaryArgb: Int = AndroidColor.rgb(0xF2, 0x65, 0x22)
    private var startTertiaryArgb: Int = AndroidColor.rgb(0xFF, 0x4D, 0xA6)
    private var startDeepAmbientArgb: Int = AndroidColor.rgb(0x12, 0x07, 0x18)

    private var currentDominantArgb: Int = startDominantArgb
    private var currentSecondaryArgb: Int = startSecondaryArgb
    private var currentTertiaryArgb: Int = startTertiaryArgb
    private var currentDeepAmbientArgb: Int = startDeepAmbientArgb

    private var targetDominantArgb: Int = startDominantArgb
    private var targetSecondaryArgb: Int = startSecondaryArgb
    private var targetTertiaryArgb: Int = startTertiaryArgb
    private var targetDeepAmbientArgb: Int = startDeepAmbientArgb

    private var colorTransitionStartUptimeMs: Long = 0L
    private var isColorTransitionActive: Boolean = false
    private var driftElapsedMs: Long = 0L
    private var lastTickUptimeMs: Long = SystemClock.uptimeMillis()

    var artistGradientPalette: ArtistDynamicGradientPalette = ArtistDynamicGradientPalette()
        set(value) {
            if (field != value) {
                field = value
                val newDom = value.dominantColor.toArgb()
                val newSec = value.secondaryColor.toArgb()
                val newTert = value.tertiaryColor.toArgb()
                val newAmb = value.deepAmbientColor.toArgb()
                if (newDom != targetDominantArgb ||
                    newSec != targetSecondaryArgb ||
                    newTert != targetTertiaryArgb ||
                    newAmb != targetDeepAmbientArgb
                ) {
                    startDominantArgb = currentDominantArgb
                    startSecondaryArgb = currentSecondaryArgb
                    startTertiaryArgb = currentTertiaryArgb
                    startDeepAmbientArgb = currentDeepAmbientArgb
                    targetDominantArgb = newDom
                    targetSecondaryArgb = newSec
                    targetTertiaryArgb = newTert
                    targetDeepAmbientArgb = newAmb
                    accentColorArgb = newDom
                    colorTransitionStartUptimeMs = SystemClock.uptimeMillis()
                    isColorTransitionActive = true
                    updateDriftLoopScheduling()
                }
                renderStaticLightingSurface()
            }
        }

    private var driftLoopScheduled = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isDither = true
    }

    private val driftTicker = object : Runnable {
        override fun run() {
            driftLoopScheduled = false
            if (!isAttachedToWindow || windowVisibility != View.VISIBLE) {
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTickUptimeMs).coerceIn(0L, 250L)
            lastTickUptimeMs = now
            // Advance slow orbital drift at full rate when playing, or gentle ambient breathing when paused
            driftElapsedMs += if (isPlaying) dt else (dt / 3L)

            if (isColorTransitionActive) {
                val progress = ((now - colorTransitionStartUptimeMs).toFloat() / COLOR_TRANSITION_DURATION_MS.toFloat())
                    .coerceIn(0f, 1f)
                currentDominantArgb = interpolateArgbColor(startDominantArgb, targetDominantArgb, progress)
                currentSecondaryArgb = interpolateArgbColor(startSecondaryArgb, targetSecondaryArgb, progress)
                currentTertiaryArgb = interpolateArgbColor(startTertiaryArgb, targetTertiaryArgb, progress)
                currentDeepAmbientArgb = interpolateArgbColor(startDeepAmbientArgb, targetDeepAmbientArgb, progress)
                if (progress >= 1f) {
                    isColorTransitionActive = false
                }
            }

            renderStaticLightingSurface()
            updateDriftLoopScheduling()
        }
    }

    /**
     * Dedicated GPU [android.graphics.RenderNode] whose [android.graphics.RecordingCanvas] (`HardwareCanvas`)
     * records all ambient backdrop lighting and shader instructions into a GPU display list so
     * background atmospheric lighting executes on the RenderThread without CPU software rasterization.
     */
    private val hardwareRenderNode: android.graphics.RenderNode? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        android.graphics.RenderNode("ZuneBackdropLightingHardwareCanvas")
    } else {
        null
    }

    val isGpuHardwareLayerEnabled: Boolean
        get() = layerType == View.LAYER_TYPE_HARDWARE

    val isHardwareCanvasSupported: Boolean
        get() = hardwareRenderNode != null

    private var cachedVerticalScrimShader: LinearGradient? = null
    private var cachedVerticalScrimHeight: Float = -1f
    private var cachedHorizontalVignetteShader: LinearGradient? = null
    private var cachedHorizontalVignetteWidth: Float = -1f

    init {
        setWillNotDraw(false)
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastTickUptimeMs = SystemClock.uptimeMillis()
        renderStaticLightingSurface()
        updateDriftLoopScheduling()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        renderStaticLightingSurface()
    }

    override fun onDetachedFromWindow() {
        stopDriftLoop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) {
            lastTickUptimeMs = SystemClock.uptimeMillis()
            renderStaticLightingSurface()
            updateDriftLoopScheduling()
        } else {
            stopDriftLoop()
        }
    }

    val isDriftLoopScheduled: Boolean
        get() = driftLoopScheduled

    private fun updateDriftLoopScheduling() {
        val shouldAnimate = isAttachedToWindow &&
            windowVisibility == View.VISIBLE &&
            isColorTransitionActive
        if (shouldAnimate && !driftLoopScheduled) {
            driftLoopScheduled = true
            postDelayed(driftTicker, DRIFT_FRAME_INTERVAL_MS)
        } else if (!shouldAnimate && driftLoopScheduled) {
            stopDriftLoop()
        }
    }

    private fun stopDriftLoop() {
        driftLoopScheduled = false
        removeCallbacks(driftTicker)
    }

    private fun withAlpha(argb: Int, alpha: Int): Int {
        return AndroidColor.argb(
            alpha.coerceIn(0, 255),
            AndroidColor.red(argb),
            AndroidColor.green(argb),
            AndroidColor.blue(argb)
        )
    }

    fun renderStaticLightingSurface() {
        invalidate()
    }

    override fun onDraw(c: AndroidCanvas) {
        super.onDraw(c)
        val widthPx = c.width
        val heightPx = c.height
        val w = widthPx.toFloat()
        val ht = heightPx.toFloat()
        if (w <= 0f || ht <= 0f) return

        val renderNode = hardwareRenderNode
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && c.isHardwareAccelerated && renderNode != null) {
            renderNode.setPosition(0, 0, widthPx, heightPx)
            val hardwareCanvas = renderNode.beginRecording(widthPx, heightPx)
            try {
                drawLightingToCanvas(hardwareCanvas, w, ht)
            } finally {
                renderNode.endRecording()
            }
            c.drawRenderNode(renderNode)
        } else {
            drawLightingToCanvas(c, w, ht)
        }
    }

    private fun drawLightingToCanvas(c: AndroidCanvas, w: Float, ht: Float) {
        val maxDim = maxOf(w, ht)

        val orbBreath = (0.5f + 0.5f * sin(driftElapsedMs.toDouble() * 0.00085)).toFloat().coerceIn(0f, 1f)
        val radiusBreathFactor = 0.94f + (orbBreath * 0.14f)

        val frame = computeDynamicArtistGradientFrame(
            palette = artistGradientPalette,
            elapsedMs = driftElapsedMs,
            mode = presentationMode
        )

            // 1. Deep ambient album hue wash (infuses shadows with the dominant color mood)
            val ambientAlpha = when (presentationMode) {
                ZuneNowPlayingMode.BACKDROP -> 124
                ZuneNowPlayingMode.COVER -> 162
                ZuneNowPlayingMode.LYRICS -> 178
            }
            paint.shader = LinearGradient(
                0f, 0f, w * 0.4f, ht,
                intArrayOf(
                    withAlpha(currentDeepAmbientArgb, ambientAlpha),
                    withAlpha(currentDeepAmbientArgb, (ambientAlpha * 0.85f).roundToInt()),
                    AndroidColor.argb(210, 6, 4, 10)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, w, ht, paint)

            // 2. High-blur slow-moving Primary Dominant Album Color Orb
            val primaryIntensity = (when (presentationMode) {
                ZuneNowPlayingMode.BACKDROP -> 116
                ZuneNowPlayingMode.COVER -> 134
                ZuneNowPlayingMode.LYRICS -> 98
            } * (0.94f + orbBreath * 0.12f)).roundToInt().coerceIn(0, 255)
            val primaryRadius = (maxDim * frame.primaryOrbRadiusFraction * radiusBreathFactor).coerceAtLeast(1f)
            paint.shader = RadialGradient(
                w * frame.primaryOrbCenterX,
                ht * frame.primaryOrbCenterY,
                primaryRadius,
                intArrayOf(
                    withAlpha(currentDominantArgb, primaryIntensity),
                    withAlpha(currentDominantArgb, (primaryIntensity * 0.72f).roundToInt()),
                    withAlpha(currentDominantArgb, (primaryIntensity * 0.34f).roundToInt()),
                    withAlpha(currentDominantArgb, (primaryIntensity * 0.10f).roundToInt()),
                    AndroidColor.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.26f, 0.56f, 0.82f, 1.0f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, w, ht, paint)

            // 3. High-blur slow-moving Secondary Companion Color Orb
            val secondaryIntensity = (primaryIntensity * 0.84f).roundToInt()
            val secondaryRadius = (maxDim * frame.secondaryOrbRadiusFraction * (1.08f - orbBreath * 0.10f)).coerceAtLeast(1f)
            paint.shader = RadialGradient(
                w * frame.secondaryOrbCenterX,
                ht * frame.secondaryOrbCenterY,
                secondaryRadius,
                intArrayOf(
                    withAlpha(currentSecondaryArgb, secondaryIntensity),
                    withAlpha(currentSecondaryArgb, (secondaryIntensity * 0.68f).roundToInt()),
                    withAlpha(currentSecondaryArgb, (secondaryIntensity * 0.28f).roundToInt()),
                    AndroidColor.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.30f, 0.66f, 1.0f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, w, ht, paint)

            // 4. High-blur slow-moving Tertiary Luminous Glow Orb
            val tertiaryIntensity = (primaryIntensity * 0.60f).roundToInt()
            val tertiaryRadius = (maxDim * frame.tertiaryOrbRadiusFraction * radiusBreathFactor).coerceAtLeast(1f)
            paint.shader = RadialGradient(
                w * frame.tertiaryOrbCenterX,
                ht * frame.tertiaryOrbCenterY,
                tertiaryRadius,
                intArrayOf(
                    withAlpha(currentTertiaryArgb, tertiaryIntensity),
                    withAlpha(currentTertiaryArgb, (tertiaryIntensity * 0.52f).roundToInt()),
                    AndroidColor.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.45f, 1.0f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, w, ht, paint)

            // 5. Optional Atmosphere radial tint
            val radius = maxDim * 0.65f
            if (selectedAtmosphere != AtmosphereType.NONE) {
                val tintColor = when (selectedAtmosphere) {
                    AtmosphereType.RAINING -> AndroidColor.argb(51, 0x38, 0xBD, 0xF8)
                    AtmosphereType.BEACH_SIDE -> AndroidColor.argb(46, 0x06, 0xB6, 0xD4)
                    AtmosphereType.FIREPLACE -> AndroidColor.argb(56, 0xF9, 0x73, 0x16)
                    AtmosphereType.NIGHT_FOREST -> AndroidColor.argb(46, 0x10, 0xB9, 0x81)
                    AtmosphereType.NONE -> AndroidColor.TRANSPARENT
                }
                paint.shader = RadialGradient(
                    w * 0.5f, ht * 0.45f, radius,
                    tintColor, AndroidColor.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                c.drawRect(0f, 0f, w, ht, paint)
            }

            // 6. Vertical cinematic readability scrim (cached across frames to eliminate JNI shader churn)
            if (cachedVerticalScrimShader == null || cachedVerticalScrimHeight != ht) {
                cachedVerticalScrimHeight = ht
                cachedVerticalScrimShader = LinearGradient(
                    0f, 0f, 0f, ht,
                    intArrayOf(
                        AndroidColor.argb(148, 0, 0, 0),
                        AndroidColor.argb(68, 0, 0, 0),
                        AndroidColor.argb(52, 0, 0, 0),
                        AndroidColor.argb(128, 0, 0, 0),
                        AndroidColor.argb(198, 0, 0, 0),
                        AndroidColor.argb(232, 0, 0, 0)
                    ),
                    floatArrayOf(0.0f, 0.24f, 0.50f, 0.72f, 0.88f, 1.0f),
                    Shader.TileMode.CLAMP
                )
            }
            paint.shader = cachedVerticalScrimShader
            c.drawRect(0f, 0f, w, ht, paint)

            // 7. Subtle horizontal vignette (cached across frames)
            if (cachedHorizontalVignetteShader == null || cachedHorizontalVignetteWidth != w) {
                cachedHorizontalVignetteWidth = w
                cachedHorizontalVignetteShader = LinearGradient(
                    0f, 0f, w, 0f,
                    intArrayOf(
                        AndroidColor.argb(82, 0, 0, 0),
                        AndroidColor.TRANSPARENT,
                        AndroidColor.TRANSPARENT,
                        AndroidColor.argb(82, 0, 0, 0)
                    ),
                    floatArrayOf(0.0f, 0.22f, 0.78f, 1.0f),
                    Shader.TileMode.CLAMP
                )
            }
            paint.shader = cachedHorizontalVignetteShader
            c.drawRect(0f, 0f, w, ht, paint)
            paint.shader = null
    }
}

/**
 * Iconic Zune "Now Playing" Experience:
 * Features full-screen artist backdrop artwork with a slow-moving, high-blur dynamic gradient
 * background pulled from the current artist's dominant artwork color, massive Swiss lowercase
 * typography, interactive presentation modes (Backdrop / Cover / Lyrics), glowing scrub bar,
 * and responsive touch controls.
 */
@Composable
fun NowPlayingScreen(
    playbackState: PlaybackState,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onCycleVisualizerMode: () -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit,
    playbackSettings: PlaybackSettings = PlaybackSettings(),
    usbDacSnapshot: UsbDacSignalSnapshot = UsbDacSignalSnapshot(),
    atmosphereSnapshot: AtmosphereEngineSnapshot = AtmosphereEngineSnapshot(),
    artistBackdropUrl: String? = null,
    onUpdatePlaybackSettings: (PlaybackSettings) -> Unit = {},
    onRescanUsbDacOutputs: () -> Unit = {},
    onTestTransition: () -> Unit = {},
    onPreviewSecondaryEffect: () -> Unit = {},
    onCollectAtmospherePacks: () -> Unit = {},
    onRefreshLyrics: () -> Unit = {},
    onToggleSmartShuffle: () -> Unit = {},
    onCycleDjMode: () -> Unit = {},
    onNavigateToArtist: (Track) -> Unit = {},
    onNavigateToAlbum: (Track) -> Unit = {},
    isCurrentTrackDownloaded: Boolean = false,
    isCurrentTrackDownloading: Boolean = false,
    onDownloadTrack: (Track) -> Unit = {},
    onRemoveDownload: (String) -> Unit = {},
    lyricsTranslationState: LyricsTranslationState = LyricsTranslationState(),
    onTranslateLyrics: () -> Unit = {},
    onSelectTranslationMode: (LyricsDisplayMode) -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onDismissTranslationNotice: () -> Unit = {},
    playlists: List<com.example.model.Playlist> = emptyList(),
    onAddTrackToPlaylist: (String, Track) -> Unit = { _, _ -> },
    onRemoveTrackFromPlaylist: (String, String) -> Unit = { _, _ -> },
    onCreatePlaylistWithTrack: (String, Track) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    var showQueue by remember { mutableStateOf(false) }
    var showPlaybackSettings by remember { mutableStateOf(false) }
    var showGuestDjSheet by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var currentMode by remember { mutableStateOf(ZuneNowPlayingMode.BACKDROP) }

    BackHandler {
        when {
            showAddToPlaylistDialog -> showAddToPlaylistDialog = false
            showGuestDjSheet -> showGuestDjSheet = false
            showQueue -> showQueue = false
            else -> onCollapse()
        }
    }

    val track = playbackState.currentTrack ?: return
    val context = LocalContext.current
    val view = LocalView.current

    // Keep display awake strictly while on the Now Playing screen when enabled in Playback Settings
    DisposableEffect(view, playbackSettings.keepScreenOnNowPlaying) {
        val previousKeepScreenOn = view.keepScreenOn
        if (playbackSettings.keepScreenOnNowPlaying) {
            view.keepScreenOn = true
        }
        onDispose {
            view.keepScreenOn = previousKeepScreenOn
        }
    }

    // Dynamic artist backdrop URL: prioritized Plex API artist backdrop URL,
    // falling back to track artist photo or album thumbnail
    val effectiveArtistBackdropUrl = artistBackdropUrl?.takeIf { it.isNotBlank() }
        ?: track.artistThumbUrl.ifEmpty { track.thumbUrl }

    // Primary backdrop image URL per mode: COVER & LYRICS anchor cleanly on the album art,
    // while BACKDROP keeps the artist photography infused with the album art's dominant palette.
    val primaryBackdropUrl = when (currentMode) {
        ZuneNowPlayingMode.BACKDROP -> effectiveArtistBackdropUrl
        ZuneNowPlayingMode.COVER, ZuneNowPlayingMode.LYRICS -> track.thumbUrl.ifBlank { effectiveArtistBackdropUrl }
    }
    val primaryBackdropType = when (currentMode) {
        ZuneNowPlayingMode.BACKDROP -> com.example.ui.components.ZuneArtworkType.ARTIST
        ZuneNowPlayingMode.COVER, ZuneNowPlayingMode.LYRICS -> com.example.ui.components.ZuneArtworkType.TRACK
    }

    // Extract dominant + companion palette primarily from the album art (falling back to artist art if absent)
    LaunchedEffect(track.id, track.artist, track.album, track.thumbUrl, effectiveArtistBackdropUrl) {
        ZuneThemeColorController.resolveAlbumBackdropGradientPalette(
            context = context,
            artistName = track.artist,
            albumTitle = track.album,
            albumArtworkUrl = track.thumbUrl,
            fallbackArtistArtworkUrl = effectiveArtistBackdropUrl
        )
    }

    val albumBackdropPalette = ZuneThemeColorController.activeAlbumBackdropPalette
    val blurredAlbumBitmap = ZuneThemeColorController.activeBlurredAlbumBackdrop

    val animatedDominantColor by animateColorAsState(
        targetValue = albumBackdropPalette.dominantColor,
        animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing),
        label = "player_backdrop_dominant"
    )
    val animatedSecondaryColor by animateColorAsState(
        targetValue = albumBackdropPalette.secondaryColor,
        animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing),
        label = "player_backdrop_secondary"
    )
    val animatedTertiaryGlow by animateColorAsState(
        targetValue = albumBackdropPalette.tertiaryColor,
        animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing),
        label = "player_backdrop_tertiary"
    )
    val animatedDeepAmbientColor by animateColorAsState(
        targetValue = albumBackdropPalette.deepAmbientColor,
        animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing),
        label = "player_backdrop_ambient"
    )

    // Subtle presentation-mode base blur: softly frames artist/album art without crushing detail
    val modeBaseBlurDp = when (currentMode) {
        ZuneNowPlayingMode.BACKDROP -> 9f
        ZuneNowPlayingMode.COVER -> 16f
        ZuneNowPlayingMode.LYRICS -> 22f
    }

    // Smoothly animated player background blur state (breathing RenderEffect + crossfaded ambient veil)
    val animatedBackdropBlur = rememberAnimatedPlayerBackdropBlur(
        playbackSettings = playbackSettings,
        isPlaying = playbackState.isPlaying,
        isTransitioning = playbackState.isTransitioning,
        modeBaseBlurDp = modeBaseBlurDp
    )
    val backdropBlurDp = animatedBackdropBlur.primaryBlurDp

    // Backdrop opacity dynamically adapts based on mode so the dominant album-art gradient shines through
    val backdropAlphaState = animateFloatAsState(
        targetValue = when (currentMode) {
            ZuneNowPlayingMode.BACKDROP -> 0.62f
            ZuneNowPlayingMode.COVER -> 0.44f
            ZuneNowPlayingMode.LYRICS -> 0.30f
        },
        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
        label = "backdrop_alpha"
    )

    // Pre-parse lyrics once per track change instead of re-parsing LRC timestamps on every positionMs tick
    val preParsedSyncedLyrics = remember(track.lyrics) {
        LrcParser.parseSyncedLines(track.lyrics)
    }
    val preParsedPlainLyrics = remember(track.lyrics) {
        LrcParser.stripTimestamps(track.lyrics)
    }
    val preParsedBackdropExcerptStatic = remember(preParsedPlainLyrics) {
        preParsedPlainLyrics
            .lines()
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("\n")
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Auto
            }
            .background(animatedDeepAmbientColor)
    ) {
        // =========================================================================
        // 1. FULL-SCREEN ALBUM-DRIVEN DOMINANT COLOR GRADIENT + SUBTLE ANIMATED BLUR
        // =========================================================================
        val selectedAtmosphere = playbackSettings.selectedAtmosphere
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                }
        ) {
            // Layer A: Smoothly animated album-art dominant color gradient canvas
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                animatedDominantColor.copy(alpha = 0.58f),
                                animatedSecondaryColor.copy(alpha = 0.42f),
                                animatedDeepAmbientColor
                            )
                        )
                    )
                    .testTag("now_playing_dynamic_gradient_background")
            )

            // Layer B: Pre-blurred album art mesh canvas (already pre-blurred in software, zero GPU offscreen RenderEffect overhead)
            if (blurredAlbumBitmap != null && playbackSettings.dynamicBackdropBlurEnabled) {
                val meshAlpha = when (currentMode) {
                    ZuneNowPlayingMode.BACKDROP -> 0.24f + (animatedBackdropBlur.orbBreathProgress * 0.14f)
                    ZuneNowPlayingMode.COVER -> 0.42f + (animatedBackdropBlur.orbBreathProgress * 0.16f)
                    ZuneNowPlayingMode.LYRICS -> 0.32f + (animatedBackdropBlur.orbBreathProgress * 0.14f)
                }
                Image(
                    bitmap = blurredAlbumBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = meshAlpha
                            scaleX = animatedBackdropBlur.ambientScale
                            scaleY = animatedBackdropBlur.ambientScale
                        }
                        .testTag("now_playing_album_blur_backdrop")
                )
            }

            // Layer C: Primary backdrop image with hardware Gaussian blur cached in a single RenderNode
            com.example.ui.components.ZuneArtworkImage(
                primaryUrl = primaryBackdropUrl,
                contentDescription = if (currentMode == ZuneNowPlayingMode.BACKDROP) {
                    "${track.artist} backdrop"
                } else {
                    "${track.album} backdrop"
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = backdropAlphaState.value
                    }
                    .zuneAtmosphereBackdropBlur(backdropBlurDp)
                    .testTag("now_playing_artist_backdrop"),
                contentScale = ContentScale.Crop,
                artworkType = primaryBackdropType,
                ratingKey = if (primaryBackdropType == com.example.ui.components.ZuneArtworkType.TRACK) {
                    track.ratingKey.ifBlank { track.id }
                } else {
                    ""
                },
                title = if (primaryBackdropType == com.example.ui.components.ZuneArtworkType.TRACK) {
                    track.title
                } else {
                    track.artist
                },
                artistName = track.artist,
                albumTitle = track.album
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    animatedDominantColor.copy(alpha = 0.54f),
                                    animatedSecondaryColor.copy(alpha = 0.34f),
                                    animatedDeepAmbientColor
                                )
                            )
                        )
                )
            }

            // Layer D: Lightweight ambient color aura (avoids decoding and blurring a second full-screen image)
            if (playbackSettings.dynamicBackdropBlurEnabled &&
                animatedBackdropBlur.ambientOverlayAlpha > 0.01f &&
                track.thumbUrl.isNotBlank()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = (animatedBackdropBlur.ambientOverlayAlpha * backdropAlphaState.value).coerceIn(0f, 0.45f)
                        }
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    animatedTertiaryGlow.copy(alpha = 0.38f),
                                    animatedDominantColor.copy(alpha = 0.18f),
                                    Color.Transparent
                                )
                            )
                        )
                        .testTag("now_playing_animated_blur_aura")
                )
            }

            // Layer E: Hardware-accelerated drifting dominant-color radial light orbs + readability scrim
            AndroidView(
                factory = { ctx ->
                    ZuneBackdropLightingSurfaceView(ctx).apply {
                        this.selectedAtmosphere = selectedAtmosphere
                        this.artistGradientPalette = albumBackdropPalette
                        this.isPlaying = playbackState.isPlaying
                        this.presentationMode = currentMode
                    }
                },
                update = { surfaceView ->
                    surfaceView.selectedAtmosphere = selectedAtmosphere
                    surfaceView.artistGradientPalette = albumBackdropPalette
                    surfaceView.isPlaying = playbackState.isPlaying
                    surfaceView.presentationMode = currentMode
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("now_playing_hardware_backdrop_surface")
            )
        }

        // =========================================================================
        // 1B. DYNAMIC ATMOSPHERE & TRANSITION OVERLAY (Rain + Lightning, Beach, Fire, Forest)
        // =========================================================================
        AtmosphereVisualOverlay(
            atmosphere = playbackSettings.selectedAtmosphere,
            isTransitioning = playbackState.isTransitioning,
            dynamicEffectsEnabled = playbackSettings.dynamicEffectsEnabled,
            crossfadeEnabled = playbackSettings.crossfadeEnabled,
            crossfadeDurationSeconds = playbackSettings.crossfadeDurationSeconds,
            crossfadeProgress = playbackState.crossfadeProgress,
            atmosphereVolume = playbackSettings.atmosphereVolume,
            transitionVariant = playbackState.transitionVariant,
            transitionVariationNonce = playbackState.transitionVariationNonce
        )

        // =========================================================================
        // 2. MAIN FOREGROUND CONTENT
        // =========================================================================
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // --- TOP APP BAR & MODE SELECTOR ---
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onCollapse,
                        modifier = Modifier.testTag("collapse_now_playing_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Collapse",
                            tint = ZuneWhite,
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "now playing",
                            style = MaterialTheme.typography.titleMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        val isBitPerfect = playbackState.isBitPerfectActive ||
                            playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected)
                        val subtitleBadge = buildString {
                            if (isCurrentTrackDownloaded) {
                                append("OFFLINE • ")
                            }
                            append(if (isBitPerfect) "BIT-PERFECT" else "DIRECT PLAY")
                            if (playbackState.isUsbDacConnected) {
                                append(" • USB DAC")
                            }
                            if (playbackState.shuffle) {
                                append(if (playbackState.smartShuffle) " • SMART SHUFFLE" else " • SHUFFLE")
                            }
                            when (playbackState.repeatMode) {
                                RepeatMode.ALL -> append(" • REPEAT ALL")
                                RepeatMode.ONE -> append(" • REPEAT 1")
                                RepeatMode.OFF -> {}
                            }
                            if (playbackState.djMode != DjMode.OFF) {
                                append(" • DJ ${playbackState.djMode.shortLabel}")
                            }
                            if (playbackSettings.crossfadeEnabled && !isBitPerfect) {
                                append(" • XFADE ${playbackSettings.crossfadeDurationSeconds}S")
                            }
                            if (playbackSettings.selectedAtmosphere != AtmosphereType.NONE && !isBitPerfect) {
                                append(" • ${playbackSettings.selectedAtmosphere.tag.uppercase()}")
                                if (playbackSettings.dynamicBackdropBlurEnabled && backdropBlurDp > 0.5f) {
                                    append(" • BLUR ${backdropBlurDp.toInt()}DP")
                                }
                            }
                        }
                        Text(
                            text = subtitleBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isBitPerfect) ZuneCyan else PlexGold,
                            fontSize = 9.sp,
                            letterSpacing = 1.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { showPlaybackSettings = true },
                            modifier = Modifier.testTag("open_playback_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Playback Settings & Atmospheres",
                                tint = if (playbackSettings.selectedAtmosphere != AtmosphereType.NONE || playbackSettings.crossfadeEnabled) ZunePink else ZuneTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        IconButton(
                            onClick = { showQueue = !showQueue },
                            modifier = Modifier.testTag("toggle_queue_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = "Queue",
                                tint = if (showQueue) ZunePink else ZuneTextSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        val isDjActiveTopBar = playbackState.djMode != DjMode.OFF
                        IconButton(
                            onClick = { showGuestDjSheet = true },
                            modifier = Modifier.testTag("now_playing_guest_dj_button")
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = if (isDjActiveTopBar) {
                                        "Guest DJ active: ${playbackState.djMode.title}"
                                    } else {
                                        "Guest DJ"
                                    },
                                    tint = if (isDjActiveTopBar) ZuneCyan else ZuneTextSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                                if (isDjActiveTopBar) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(ZuneCyan)
                                    )
                                }
                            }
                        }
                    }
                }

                // Interactive Zune Experience Mode Switcher (Backdrop / Album Art / Lyrics)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZuneNowPlayingMode.entries.forEach { mode ->
                        val isSelected = currentMode == mode
                        Column(
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { currentMode = mode },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) ZuneWhite else ZuneTextTertiary,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                letterSpacing = 1.sp
                            )
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .height(2.dp)
                                        .width(24.dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(ZunePink, ZuneOrange)
                                            )
                                        )
                                )
                            } else {
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                }
            }

            // --- CENTER STAGE VIEW (BACKDROP / COVER / LYRICS) ---
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = currentMode,
                    transitionSpec = {
                        zuneSubScreenSlideTransition(
                            isForward = targetState.ordinal >= initialState.ordinal
                        )
                    },
                    label = "center_stage_view"
                ) { mode ->
                    when (mode) {
                        ZuneNowPlayingMode.BACKDROP -> {
                            // Unobstructed full-screen backdrop view with floating album badge and quote
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 8.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                                horizontalAlignment = Alignment.Start
                            ) {
                                // Top row + Bit-Perfect Backdrop Telemetry HUD
                                val bitPerfectTelemetry = remember(
                                    track,
                                    playbackState.isBitPerfectActive,
                                    playbackState.isUsbDacConnected,
                                    playbackState.effectiveAudioBitrateKbps,
                                    playbackSettings.bitPerfectStreamingEnabled,
                                    playbackSettings.usbDacSupportEnabled,
                                    playbackSettings.usbDacAutoBitPerfect,
                                    usbDacSnapshot
                                ) {
                                    resolveBitPerfectBackdropTelemetry(
                                        track = track,
                                        playbackState = playbackState,
                                        playbackSettings = playbackSettings,
                                        usbDacSnapshot = usbDacSnapshot
                                    )
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Floating Glassy Album Badge (tap to view full cover) + Master Chip
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        // Interactive floating album tile with 3D tilt
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(ZuneSurfaceVariant.copy(alpha = 0.72f))
                                                .border(
                                                    width = 1.dp,
                                                    color = Color.White.copy(alpha = 0.15f),
                                                    shape = RoundedCornerShape(16.dp)
                                                )
                                                .clickable { currentMode = ZuneNowPlayingMode.COVER }
                                                .zuneTilt(scaleDown = 0.94f)
                                                .padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(54.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(ZuneDarkBackground)
                                            ) {
                                                com.example.ui.components.ZuneArtworkImage(
                                                    primaryUrl = track.thumbUrl,
                                                    contentDescription = track.album,
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop,
                                                    artworkType = com.example.ui.components.ZuneArtworkType.TRACK,
                                                    ratingKey = track.ratingKey.ifBlank { track.id },
                                                    title = track.title,
                                                    artistName = track.artist,
                                                    albumTitle = track.album
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(
                                                                Brush.linearGradient(
                                                                    listOf(ZunePink, ZuneOrange)
                                                                )
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = track.title.take(1).uppercase(),
                                                            color = ZuneWhite,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }

                                            Spacer(modifier = Modifier.width(10.dp))

                                            Column {
                                                Text(
                                                    text = "ALBUM VIEW",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZunePinkGlow,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    letterSpacing = 1.sp
                                                )
                                                Text(
                                                    text = track.album,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = ZuneWhite,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.width(130.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Bit-Perfect Audio Bandwidth & Bit Depth Backdrop HUD
                                    if (bitPerfectTelemetry.isBitPerfectActive) {
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.56f),
                                            shape = RoundedCornerShape(14.dp),
                                            border = androidx.compose.foundation.BorderStroke(
                                                1.dp,
                                                ZuneCyan.copy(alpha = 0.35f)
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { showPlaybackSettings = true }
                                                .testTag("now_playing_backdrop_bit_perfect_hud")
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                // Audio Bandwidth Column
                                                Column(
                                                    horizontalAlignment = Alignment.Start
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(5.dp)
                                                                .clip(CircleShape)
                                                                .background(ZuneCyan)
                                                        )
                                                        Text(
                                                            text = "AUDIO BANDWIDTH",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = ZuneTextTertiary,
                                                            fontSize = 8.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            letterSpacing = 1.sp
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = bitPerfectTelemetry.audioBandwidthLabel,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = ZuneCyan,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = 0.6.sp,
                                                        modifier = Modifier.testTag("now_playing_backdrop_audio_bandwidth")
                                                    )
                                                }

                                                // Bit Depth & Sample Rate Column
                                                Column(
                                                    horizontalAlignment = Alignment.End
                                                ) {
                                                    Text(
                                                        text = "BIT DEPTH • ${bitPerfectTelemetry.outputRouteLabel}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = ZuneTextTertiary,
                                                        fontSize = 8.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = 1.sp
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = "${bitPerfectTelemetry.bitDepthLabel} • ${bitPerfectTelemetry.sampleRateLabel}",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = PlexGold,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = 0.6.sp,
                                                        modifier = Modifier.testTag("now_playing_backdrop_bit_depth")
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Real-time Synced Lyric Teleprompter or Mood Teaser floating over artist photography
                                if (track.lyrics.isNotEmpty()) {
                                    ZuneLiveLyricTeleprompterCard(
                                        syncedLines = preParsedSyncedLyrics,
                                        staticExcerpt = preParsedBackdropExcerptStatic,
                                        positionMs = playbackState.positionMs,
                                        durationMs = track.durationMs,
                                        isPlaying = playbackState.isPlaying,
                                        isBuffering = playbackState.isBuffering,
                                        onOpenLyricsMode = {
                                            currentMode = ZuneNowPlayingMode.LYRICS
                                        },
                                        translationState = lyricsTranslationState
                                    )
                                } else {
                                    Spacer(modifier = Modifier.height(1.dp))
                                }
                            }
                        }

                        ZuneNowPlayingMode.COVER -> {
                            // Classic Square CD / Vinyl Jewel Case with 3D Tilt Feedback
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.85f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .border(
                                        width = 1.5.dp,
                                        color = Color.White.copy(alpha = 0.20f),
                                        shape = RoundedCornerShape(24.dp)
                                    )
                                    .zuneTilt(scaleDown = 0.95f)
                                    .background(ZuneSurfaceVariant)
                            ) {
                                com.example.ui.components.ZuneArtworkImage(
                                    primaryUrl = track.thumbUrl,
                                    contentDescription = track.album,
                                    modifier = Modifier.matchParentSize(),
                                    contentScale = ContentScale.Crop,
                                    artworkType = com.example.ui.components.ZuneArtworkType.TRACK,
                                    ratingKey = track.ratingKey.ifBlank { track.id },
                                    title = track.title,
                                    artistName = track.artist,
                                    albumTitle = track.album
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(ZunePinkGlow, ZuneOrange)
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = track.title.take(1).uppercase(),
                                            color = ZuneWhite,
                                            fontSize = 68.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                if (playbackState.isBuffering) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .background(Color.Black.copy(alpha = 0.45f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(color = ZunePink)
                                    }
                                }
                            }
                        }

                        ZuneNowPlayingMode.LYRICS -> {
                            ZuneSyncedLyricsViewer(
                                track = track,
                                syncedLines = preParsedSyncedLyrics,
                                plainLyrics = preParsedPlainLyrics,
                                positionMs = playbackState.positionMs,
                                durationMs = track.durationMs,
                                isPlaying = playbackState.isPlaying,
                                isBuffering = playbackState.isBuffering,
                                isLoadingLyrics = playbackState.isLoadingLyrics,
                                lyricsSource = playbackState.lyricsSource,
                                audioSignalPathLabel = playbackState.audioSignalPathLabel,
                                isBitPerfectActive = playbackState.isBitPerfectActive || playbackSettings.bitPerfectStreamingEnabled,
                                onSeekTo = onSeekTo,
                                onRefreshLyrics = onRefreshLyrics,
                                translationState = lyricsTranslationState,
                                onTranslateLyrics = onTranslateLyrics,
                                onSelectTranslationMode = onSelectTranslationMode,
                                onOpenAiSettings = onOpenAiSettings,
                                onDismissTranslationNotice = onDismissTranslationNotice
                            )
                        }
                    }
                }
            }

            // =========================================================================
            // 3. ICONIC ZUNE MASSIVE TYPOGRAPHY SECTION WITH TRACK-CHANGE SLIDE
            // =========================================================================
            AnimatedContent(
                targetState = track,
                contentKey = { it.id },
                transitionSpec = { zuneTrackChangeSlideTransition(isForward = true) },
                modifier = Modifier.fillMaxWidth(),
                label = "now_playing_track_typography"
            ) { activeTrack ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    // Massive lowercase artist name characteristic of the original Zune (Clickable to view Artist)
                    Text(
                        text = activeTrack.artist.lowercase(),
                        style = MaterialTheme.typography.displayMedium,
                        fontSize = 42.sp,
                        lineHeight = 44.sp,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-2).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onNavigateToArtist(activeTrack) }
                            .padding(vertical = 2.dp)
                            .testTag("now_playing_artist_name")
                    )

                    // Bold track title with Zune neon pink glow
                    Text(
                        text = activeTrack.title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                        color = ZunePinkGlow,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    // Album & Release Year subline (Clickable to view Album)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeTrack.album,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZuneTextSecondary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onNavigateToAlbum(activeTrack) }
                                .padding(vertical = 4.dp, horizontal = 2.dp)
                                .testTag("now_playing_album_name")
                        )
                        if (activeTrack.year > 0) {
                            Text(
                                text = "  •  ${activeTrack.year}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ZuneTextTertiary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            color = ZuneSurfaceHighlight.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            val formatBadge = when {
                                playbackState.isBitPerfectActive -> "BIT-PERFECT FLAC"
                                playbackState.effectiveAudioBitrateKbps > 0 && playbackState.adaptiveAudioQualityLabel.isNotBlank() ->
                                    "PLEX ${playbackState.adaptiveAudioQualityLabel.uppercase()}"
                                com.example.data.player.MusicPlayerManager.isLosslessTrack(activeTrack) ->
                                    "PLEX OGG 256 KBPS (${playbackState.networkType.uppercase()})"
                                playbackState.adaptiveAudioQualityLabel.isNotBlank() ->
                                    "${activeTrack.format.uppercase()} • ${playbackState.adaptiveAudioQualityLabel.uppercase()}"
                                else -> activeTrack.format.uppercase()
                            }
                            Text(
                                text = formatBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexGold,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("now_playing_audio_format_badge")
                            )
                        }
                    }
                }
            }

            // =========================================================================
            // 4. SCRUB BAR / PROGRESS SLIDER (Simple, Pixel Wavy, Plexamp Pitch Diagram)
            // =========================================================================
            com.example.ui.components.ZuneSmoothProgressBar(
                positionMs = playbackState.positionMs,
                durationMs = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs,
                isPlaying = playbackState.isPlaying,
                isBuffering = playbackState.isBuffering,
                style = playbackSettings.progressBarStyle,
                trackKey = track.ratingKey.ifBlank { track.id },
                visualizerBands = playbackState.visualizerBands,
                onSeekTo = onSeekTo,
                onStyleChange = { newStyle ->
                    onUpdatePlaybackSettings(playbackSettings.copy(progressBarStyle = newStyle))
                }
            )

            // =========================================================================
            // 6. TRANSPORT CONTROLS DECK (GPU-cached hardware layer)
            // =========================================================================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = onToggleShuffle,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (playbackState.shuffle) ZunePink.copy(alpha = 0.22f) else Color.Transparent
                            )
                            .border(
                                width = if (playbackState.shuffle) 1.dp else 0.dp,
                                color = if (playbackState.shuffle) ZunePink.copy(alpha = 0.65f) else Color.Transparent,
                                shape = CircleShape
                            )
                            .testTag("shuffle_toggle_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = if (playbackState.shuffle) "Shuffle On" else "Shuffle Off",
                            tint = if (playbackState.shuffle) ZunePink else ZuneTextTertiary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = if (playbackState.shuffle) "SHUFFLE" else "OFF",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 8.sp,
                        fontWeight = if (playbackState.shuffle) FontWeight.Bold else FontWeight.Normal,
                        color = if (playbackState.shuffle) ZunePink else ZuneTextTertiary,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.testTag("shuffle_state_label")
                    )
                }

                IconButton(
                    onClick = onPrevious,
                    modifier = Modifier.testTag("previous_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous Track",
                        tint = ZuneWhite,
                        modifier = Modifier.size(36.dp)
                    )
                }

                // Oversized Zune glowing play/pause button with 3D perspective tilt
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(ZunePink, ZuneOrange))
                        )
                        .zuneTilt(scaleDown = 0.91f, onClick = onTogglePlayPause)
                        .testTag("now_playing_play_pause_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = ZuneWhite,
                        modifier = Modifier.size(38.dp)
                    )
                }

                IconButton(
                    onClick = onNext,
                    modifier = Modifier.testTag("next_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next Track",
                        tint = ZuneWhite,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val isRepeatActive = playbackState.repeatMode != RepeatMode.OFF
                    val repeatLabel = when (playbackState.repeatMode) {
                        RepeatMode.OFF -> "OFF"
                        RepeatMode.ALL -> "ALL"
                        RepeatMode.ONE -> "ONE"
                    }
                    IconButton(
                        onClick = onToggleRepeat,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (isRepeatActive) ZunePink.copy(alpha = 0.22f) else Color.Transparent
                            )
                            .border(
                                width = if (isRepeatActive) 1.dp else 0.dp,
                                color = if (isRepeatActive) ZunePink.copy(alpha = 0.65f) else Color.Transparent,
                                shape = CircleShape
                            )
                            .testTag("repeat_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (playbackState.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            contentDescription = "Repeat $repeatLabel",
                            tint = if (isRepeatActive) ZunePink else ZuneTextTertiary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = repeatLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 8.sp,
                        fontWeight = if (isRepeatActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (isRepeatActive) ZunePink else ZuneTextTertiary,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.testTag("repeat_state_label")
                    )
                }
            }

            // =========================================================================
            // 7. BOTTOM METADATA BAR
            // =========================================================================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onToggleFavorite(track) },
                        modifier = Modifier.testTag("favorite_button")
                    ) {
                        Icon(
                            imageVector = if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (track.isFavorite) ZunePink else ZuneTextSecondary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    IconButton(
                        onClick = { showAddToPlaylistDialog = true },
                        modifier = Modifier.testTag("now_playing_add_to_playlist_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add to Playlist",
                            tint = ZuneCyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            val trackId = track.ratingKey.ifBlank { track.id }
                            if (isCurrentTrackDownloaded) {
                                onRemoveDownload(trackId)
                            } else {
                                onDownloadTrack(track)
                            }
                        },
                        modifier = Modifier.testTag("now_playing_download_button")
                    ) {
                        if (isCurrentTrackDownloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = PlexGold,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (isCurrentTrackDownloaded) Icons.Default.CheckCircle else Icons.Default.Download,
                                contentDescription = if (isCurrentTrackDownloaded) "Downloaded for Offline" else "Download Track for Offline",
                                tint = if (isCurrentTrackDownloaded) ZuneGreen else ZuneTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "Track ${playbackState.queueIndex + 1} of ${playbackState.queue.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ZuneTextTertiary
                )

                ZuneAudioBadge(bitrate = track.bitrate)
            }
        }

        // =========================================================================
        // 8. SLIDE-UP INTERACTIVE QUEUE DRAWER
        // =========================================================================
        AnimatedVisibility(
            visible = showQueue,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { it }
            ) + slideInHorizontally(
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                initialOffsetX = { (it * 0.06f).roundToInt() }
            ) + fadeIn(animationSpec = tween(210)),
            exit = slideOutVertically(
                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                targetOffsetY = { it }
            ) + slideOutHorizontally(
                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                targetOffsetX = { (it * 0.06f).roundToInt() }
            ) + fadeOut(animationSpec = tween(165)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(480.dp)
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
                color = Color(0xFF14121A),
                tonalElevation = 16.dp,
                shadowElevation = 24.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    // Clean, full-width header row so "play queue" never wraps or gets squeezed
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "play queue",
                                style = MaterialTheme.typography.headlineSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Light,
                                letterSpacing = (-0.5).sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if ((playbackState.djMode != DjMode.OFF || (playbackState.shuffle && playbackState.smartShuffle)) &&
                                    playbackState.smartShuffleSummary.isNotBlank()
                                ) {
                                    "${playbackState.queue.size} tracks • ${playbackState.smartShuffleSummary}"
                                } else {
                                    "${playbackState.queue.size} tracks in line"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (playbackState.djMode != DjMode.OFF) ZuneCyan
                                else if (playbackState.shuffle && playbackState.smartShuffle) PlexGold
                                else ZuneTextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(onClick = { showQueue = false }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close queue",
                                tint = ZuneTextSecondary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Dedicated second-row queue action bar with balanced spacing
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (playbackState.shuffle) ZunePink.copy(alpha = 0.22f) else ZuneSurfaceHighlight
                                )
                                .clickable { onToggleShuffle() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("queue_shuffle_toggle_chip")
                        ) {
                            Text(
                                text = if (playbackState.shuffle) "SHUFFLE ON" else "SHUFFLE OFF",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (playbackState.shuffle) ZunePink else ZuneTextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (playbackState.repeatMode != RepeatMode.OFF) ZunePink.copy(alpha = 0.22f) else ZuneSurfaceHighlight
                                )
                                .clickable { onToggleRepeat() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("queue_repeat_toggle_chip")
                        ) {
                            val repeatChipLabel = when (playbackState.repeatMode) {
                                RepeatMode.OFF -> "REPEAT OFF"
                                RepeatMode.ALL -> "REPEAT ALL"
                                RepeatMode.ONE -> "REPEAT 1"
                            }
                            Text(
                                text = repeatChipLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (playbackState.repeatMode != RepeatMode.OFF) ZunePink else ZuneTextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (playbackState.smartShuffle) ZunePink.copy(alpha = 0.22f) else ZuneSurfaceHighlight
                                )
                                .clickable { onToggleSmartShuffle() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("smart_shuffle_mode_chip")
                        ) {
                            Text(
                                text = if (playbackState.smartShuffle) "SMART ★" else "STD",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (playbackState.smartShuffle) ZunePink else ZuneTextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        val isQueueDjActive = playbackState.djMode != DjMode.OFF
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isQueueDjActive) ZuneCyan.copy(alpha = 0.22f) else ZuneSurfaceHighlight
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isQueueDjActive) ZuneCyan.copy(alpha = 0.65f) else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { showGuestDjSheet = true }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("guest_dj_mode_chip"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = if (isQueueDjActive) ZuneCyan else ZuneTextSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = if (isQueueDjActive) playbackState.djMode.title.uppercase() else "GUEST DJ",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isQueueDjActive) ZuneCyan else ZuneTextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(playbackState.queue) { idx, item ->
                            val isCurrent = idx == playbackState.queueIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isCurrent) ZuneSurfaceHighlight else Color.Transparent)
                                    .clickable {
                                        onSelectQueueIndex(idx)
                                        showQueue = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.width(28.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (isCurrent && playbackState.isPlaying) {
                                        Icon(
                                            imageVector = Icons.Default.Equalizer,
                                            contentDescription = "Playing",
                                            tint = ZunePink,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isCurrent) ZunePink else ZuneTextTertiary
                                        )
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isCurrent) ZunePink else ZuneWhite,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if ((playbackState.djMode != DjMode.OFF || (playbackState.shuffle && playbackState.smartShuffle)) &&
                                            item.smartShuffleReason.isNotBlank()
                                        ) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            val isDjTag = playbackState.djMode != DjMode.OFF
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(
                                                        when {
                                                            isDjTag -> ZuneCyan.copy(alpha = 0.20f)
                                                            item.skipCount > 0 -> ZunePink.copy(alpha = 0.22f)
                                                            else -> PlexGold.copy(alpha = 0.18f)
                                                        }
                                                    )
                                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                                            ) {
                                                Text(
                                                    text = item.smartShuffleReason,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = when {
                                                        isDjTag -> ZuneCyan
                                                        item.skipCount > 0 -> ZunePink
                                                        else -> PlexGold
                                                    },
                                                    fontSize = 8.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "${item.artist}  •  ${item.album}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Text(
                                    text = formatTime(item.durationMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneTextTertiary
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showGuestDjSheet) {
            GuestDjModalSheet(
                activeDjMode = playbackState.djMode,
                onSelectDjMode = { selectedMode ->
                    showGuestDjSheet = false
                    onUpdatePlaybackSettings(playbackSettings.copy(djMode = selectedMode))
                },
                onDismiss = { showGuestDjSheet = false }
            )
        }

        if (showAddToPlaylistDialog) {
            ZuneAddTrackToPlaylistDialog(
                track = track,
                playlists = playlists,
                onAddTrackToPlaylist = onAddTrackToPlaylist,
                onRemoveTrackFromPlaylist = onRemoveTrackFromPlaylist,
                onCreatePlaylistWithTrack = { title, selectedTrack ->
                    onCreatePlaylistWithTrack(title, selectedTrack)
                },
                onDismiss = { showAddToPlaylistDialog = false }
            )
        }

        if (showPlaybackSettings) {
            PlaybackSettingsSheet(
                settings = playbackSettings,
                usbDacSnapshot = usbDacSnapshot,
                atmosphereSnapshot = atmosphereSnapshot,
                onUpdateSettings = onUpdatePlaybackSettings,
                onRescanUsbDac = onRescanUsbDacOutputs,
                onTestTransition = onTestTransition,
                onPreviewSecondaryEffect = onPreviewSecondaryEffect,
                onCollectAtmospherePacks = onCollectAtmospherePacks,
                onDismiss = { showPlaybackSettings = false }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GuestDjModalSheet(
    activeDjMode: DjMode,
    onSelectDjMode: (DjMode) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121018),
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .testTag("guest_dj_modal_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ZuneCyan.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = ZuneCyan,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "guest dj",
                            style = MaterialTheme.typography.headlineSmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = "Automated sonic & metadata queue companions",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )
                    }
                }

                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Guest DJ",
                        tint = ZuneTextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DjMode.entries) { mode ->
                    val isSelected = activeDjMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isSelected) ZuneCyan.copy(alpha = 0.16f) else ZuneSurfaceVariant.copy(alpha = 0.65f)
                            )
                            .border(
                                width = 1.dp,
                                color = if (isSelected) ZuneCyan else Color.White.copy(alpha = 0.06f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelectDjMode(mode) }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("guest_dj_sheet_option_${mode.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = mode.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isSelected) ZuneCyan else ZuneWhite,
                                    fontWeight = FontWeight.Bold
                                )
                                if (mode != DjMode.OFF) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                if (isSelected) ZuneCyan.copy(alpha = 0.24f) else ZuneSurfaceHighlight
                                            )
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = mode.shortLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isSelected) ZuneCyan else ZuneTextSecondary,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = mode.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) ZuneTextPrimary else ZuneTextSecondary,
                                fontSize = 11.sp
                            )
                        }

                        if (isSelected) {
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(ZuneCyan),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = Color.Black,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
