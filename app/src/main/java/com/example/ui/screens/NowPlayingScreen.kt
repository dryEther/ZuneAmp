package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.DirectionsCar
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.example.model.AbrTransitionPhase
import com.example.model.AtmosphereType
import com.example.model.AudioQualityTier
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.Track
import com.example.model.TrackBufferVisualState
import com.example.ui.animation.rememberAnimatedPlayerBackdropBlur
import com.example.ui.animation.zuneAtmosphereBackdropBlur
import com.example.ui.animation.zuneKenBurns
import com.example.ui.animation.zuneSubScreenSlideTransition
import com.example.ui.animation.zuneTilt
import com.example.ui.animation.zuneTrackChangeSlideTransition
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.example.data.player.AtmosphereEngineSnapshot
import com.example.data.player.UsbDacSignalSnapshot
import com.example.ui.components.AtmosphereVisualOverlay
import com.example.ui.components.GraphicalPeqModalSheet
import com.example.ui.components.NowPlayingAudioModeGroup
import com.example.ui.components.PlaybackSettingsSheet
import com.example.ui.components.LyricsSyncOffsetStore
import com.example.ui.components.ZuneAudioBadge
import com.example.ui.components.ZuneLiveLyricTeleprompterCard
import com.example.ui.components.ZuneSyncedLyricsViewer
import com.example.ui.components.formatTime
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneFontFamily
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.DuneTelemetryFontFamily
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
    LYRICS("lyrics & bio"),
    VIDEO("video")
}

/**
 * Pure classifier for horizontal swipe navigation on the Now Playing song/artist/album metadata block.
 * Returns `+1` for swipe left (next track in queue/shuffle order), `-1` for swipe right (previous track),
 * or `0` when the drag distance did not cross [thresholdPx].
 */
fun resolveMetadataHorizontalSwipeDirection(
    totalDragPx: Float,
    thresholdPx: Float
): Int {
    if (thresholdPx <= 0f) return 0
    return when {
        totalDragPx <= -thresholdPx -> 1
        totalDragPx >= thresholdPx -> -1
        else -> 0
    }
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
        ZuneNowPlayingMode.LYRICS, ZuneNowPlayingMode.VIDEO -> 36f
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
        private const val COLOR_TRANSITION_DURATION_MS = 850L
    }

    private val orbPhysics = BackdropOrbPhysicsEngine()
    private var pendingPhysicsDeltaMs: Long = 0L
    private var lastTouchMoveUptimeMs: Long = 0L

    var selectedAtmosphere: AtmosphereType = AtmosphereType.NONE
        set(value) {
            if (field != value) {
                field = value
                if (isAttachedToWindow) renderStaticLightingSurface()
            }
        }

    var accentColorArgb: Int = AndroidColor.rgb(0xEC, 0x00, 0x8C)
        set(value) {
            if (field != value) {
                field = value
                if (isAttachedToWindow) renderStaticLightingSurface()
            }
        }

    var isPlaying: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                val now = SystemClock.uptimeMillis()
                lastTickUptimeMs = now
                if (isAttachedToWindow) {
                    updateDriftLoopScheduling()
                    renderStaticLightingSurface()
                }
            }
        }

    var presentationMode: ZuneNowPlayingMode = ZuneNowPlayingMode.BACKDROP
        set(value) {
            if (field != value) {
                field = value
                if (isAttachedToWindow) renderStaticLightingSurface()
            }
        }

    val isPhysicsActive: Boolean
        get() = orbPhysics.isActive

    fun handleBackdropTouchDown(normX: Float, normY: Float) {
        if (!normX.isFinite() || !normY.isFinite()) return
        val now = SystemClock.uptimeMillis()
        lastTouchMoveUptimeMs = now
        lastTickUptimeMs = now
        orbPhysics.onTouchDown(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f))
        if (isAttachedToWindow) {
            updateDriftLoopScheduling()
            renderStaticLightingSurface()
        }
    }

    fun handleBackdropTouchMove(normX: Float, normY: Float) {
        if (!normX.isFinite() || !normY.isFinite()) return
        val now = SystemClock.uptimeMillis()
        val dtSec = ((now - lastTouchMoveUptimeMs).coerceIn(4L, 64L)) / 1000f
        lastTouchMoveUptimeMs = now
        orbPhysics.onTouchMove(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f), dtSec)
        if (isAttachedToWindow) {
            updateDriftLoopScheduling()
            renderStaticLightingSurface()
        }
    }

    fun handleBackdropTouchUp() {
        lastTickUptimeMs = SystemClock.uptimeMillis()
        orbPhysics.onTouchUp()
        if (isAttachedToWindow) {
            updateDriftLoopScheduling()
            renderStaticLightingSurface()
        }
    }

    fun triggerAmbientPulse(centerX: Float = 0.5f, centerY: Float = 0.45f) {
        if (!centerX.isFinite() || !centerY.isFinite()) return
        lastTickUptimeMs = SystemClock.uptimeMillis()
        orbPhysics.triggerAmbientBloomPulse(centerX.coerceIn(0f, 1f), centerY.coerceIn(0f, 1f))
        if (isAttachedToWindow) {
            updateDriftLoopScheduling()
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
                    if (isAttachedToWindow) {
                        updateDriftLoopScheduling()
                    }
                }
                if (isAttachedToWindow) {
                    renderStaticLightingSurface()
                }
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
            if (!isAttachedToWindow || windowVisibility != View.VISIBLE || width <= 0 || height <= 0) {
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTickUptimeMs).coerceIn(1L, 40L)
            lastTickUptimeMs = now
            // Advance orbital drift and spring physics smoothly at VSync frame rate
            driftElapsedMs += if (isPlaying) dt else (dt / 2L)
            pendingPhysicsDeltaMs = (pendingPhysicsDeltaMs + dt).coerceAtMost(40L)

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
     * Direct GPU canvas rendering flag: Android's hardware-accelerated [View.onDraw] already
     * supplies a GPU-backed `RecordingCanvas` owned by the View's native `RenderNode`.
     * Avoiding manual nested `RenderNode.beginRecording()` + `Canvas.drawRenderNode()` and
     * full-screen `LAYER_TYPE_HARDWARE` offscreen FBOs prevents fatal HWUI/RenderThread crashes
     * inside Compose `AndroidView` transitions on Android 10–16 devices.
     */
    val isGpuHardwareLayerEnabled: Boolean
        get() = layerType != View.LAYER_TYPE_SOFTWARE

    val isHardwareCanvasSupported: Boolean
        get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q

    val usesDirectHardwareCanvas: Boolean
        get() = layerType == View.LAYER_TYPE_NONE

    private var cachedVerticalScrimShader: LinearGradient? = null
    private var cachedVerticalScrimHeight: Float = -1f
    private var cachedHorizontalVignetteShader: LinearGradient? = null
    private var cachedHorizontalVignetteWidth: Float = -1f

    init {
        setWillNotDraw(false)
        setLayerType(View.LAYER_TYPE_NONE, null)
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastTickUptimeMs = SystemClock.uptimeMillis()
        if (width > 0 && height > 0) {
            renderStaticLightingSurface()
            updateDriftLoopScheduling()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && isAttachedToWindow) {
            renderStaticLightingSurface()
            updateDriftLoopScheduling()
        } else {
            stopDriftLoop()
        }
    }

    override fun onDetachedFromWindow() {
        releaseSurfaceResources()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE && isAttachedToWindow && width > 0 && height > 0) {
            lastTickUptimeMs = SystemClock.uptimeMillis()
            renderStaticLightingSurface()
            updateDriftLoopScheduling()
        } else {
            stopDriftLoop()
        }
    }

    fun releaseSurfaceResources() {
        stopDriftLoop()
        paint.shader = null
        cachedVerticalScrimShader = null
        cachedVerticalScrimHeight = -1f
        cachedHorizontalVignetteShader = null
        cachedHorizontalVignetteWidth = -1f
    }

    val isDriftLoopScheduled: Boolean
        get() = driftLoopScheduled

    private fun updateDriftLoopScheduling() {
        val shouldAnimate = isAttachedToWindow &&
            windowVisibility == View.VISIBLE &&
            width > 0 &&
            height > 0 &&
            (isColorTransitionActive || orbPhysics.isActive)
        if (shouldAnimate && !driftLoopScheduled) {
            driftLoopScheduled = true
            try {
                postOnAnimation(driftTicker)
            } catch (_: Throwable) {
                driftLoopScheduled = false
            }
        } else if (!shouldAnimate && driftLoopScheduled) {
            stopDriftLoop()
        }
    }

    private fun stopDriftLoop() {
        driftLoopScheduled = false
        try {
            removeCallbacks(driftTicker)
        } catch (_: Throwable) {
        }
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
        if (!isAttachedToWindow) return
        try {
            invalidate()
        } catch (_: Throwable) {
        }
    }

    override fun onDraw(c: AndroidCanvas) {
        super.onDraw(c)
        val widthPx = width.takeIf { it > 0 } ?: c.width
        val heightPx = height.takeIf { it > 0 } ?: c.height
        val w = widthPx.toFloat()
        val ht = heightPx.toFloat()
        if (!w.isFinite() || !ht.isFinite() || w < 1f || ht < 1f) return

        // Draw directly onto the View's hardware-accelerated RecordingCanvas without allocating
        // a nested RenderNode or offscreen FBO layer (prevents RenderThread HWUI crashes inside Compose).
        try {
            drawLightingToCanvas(c, w, ht)
        } catch (_: Throwable) {
            paint.shader = null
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
        val stepDeltaMs = pendingPhysicsDeltaMs
        pendingPhysicsDeltaMs = 0L
        val physicsFrame = orbPhysics.step(stepDeltaMs, frame)

        // 1. Deep ambient album hue wash (infuses shadows with the dominant color mood)
        val ambientAlpha = when (presentationMode) {
            ZuneNowPlayingMode.BACKDROP -> 124
            ZuneNowPlayingMode.COVER -> 162
            ZuneNowPlayingMode.LYRICS -> 178
            ZuneNowPlayingMode.VIDEO -> 196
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

        // 2. Spring-driven Primary Dominant Album Color Orb (magnetic attraction + bloom on touch)
        val basePrimaryIntensity = when (presentationMode) {
            ZuneNowPlayingMode.BACKDROP -> 118
            ZuneNowPlayingMode.COVER -> 134
            ZuneNowPlayingMode.LYRICS -> 98
            ZuneNowPlayingMode.VIDEO -> 84
        } * (0.94f + orbBreath * 0.12f)
        val primaryIntensity = (basePrimaryIntensity * (1f + physicsFrame.primary.intensityBoost))
            .roundToInt().coerceIn(0, 235)
        val primaryRadius = (maxDim * frame.primaryOrbRadiusFraction * radiusBreathFactor * physicsFrame.primary.radiusMultiplier)
            .coerceAtLeast(1f)
        paint.shader = RadialGradient(
            w * physicsFrame.primary.centerX,
            ht * physicsFrame.primary.centerY,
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

        // 3. Spring-driven Secondary Companion Color Orb (fluid counter-orbit & parting around touch)
        val secondaryIntensity = (basePrimaryIntensity * 0.84f * (1f + physicsFrame.secondary.intensityBoost))
            .roundToInt().coerceIn(0, 225)
        val secondaryRadius = (maxDim * frame.secondaryOrbRadiusFraction * (1.08f - orbBreath * 0.10f) * physicsFrame.secondary.radiusMultiplier)
            .coerceAtLeast(1f)
        paint.shader = RadialGradient(
            w * physicsFrame.secondary.centerX,
            ht * physicsFrame.secondary.centerY,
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

        // 4. Spring-driven Tertiary Luminous Glow Orb (nimble highlight chasing touch velocity)
        val tertiaryIntensity = (basePrimaryIntensity * 0.62f * (1f + physicsFrame.tertiary.intensityBoost))
            .roundToInt().coerceIn(0, 220)
        val tertiaryRadius = (maxDim * frame.tertiaryOrbRadiusFraction * radiusBreathFactor * physicsFrame.tertiary.radiusMultiplier)
            .coerceAtLeast(1f)
        paint.shader = RadialGradient(
            w * physicsFrame.tertiary.centerX,
            ht * physicsFrame.tertiary.centerY,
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

        // 4B. Interactive luminous cursor halo & expanding atmospheric ripples on touch
        val touchModeMultiplier = when (presentationMode) {
            ZuneNowPlayingMode.BACKDROP -> 1.0f
            ZuneNowPlayingMode.COVER -> 0.72f
            ZuneNowPlayingMode.LYRICS, ZuneNowPlayingMode.VIDEO -> 0.50f
        }
        if (physicsFrame.touchGlowAlpha > 0.01f) {
            val haloAlpha = (physicsFrame.touchGlowAlpha * 92f * touchModeMultiplier).roundToInt().coerceIn(0, 140)
            val haloRadius = (maxDim * physicsFrame.touchGlowRadiusFraction).coerceAtLeast(1f)
            paint.shader = RadialGradient(
                w * physicsFrame.touchGlowX,
                ht * physicsFrame.touchGlowY,
                haloRadius,
                intArrayOf(
                    withAlpha(currentTertiaryArgb, haloAlpha),
                    withAlpha(currentDominantArgb, (haloAlpha * 0.58f).roundToInt()),
                    withAlpha(currentSecondaryArgb, (haloAlpha * 0.18f).roundToInt()),
                    AndroidColor.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.34f, 0.70f, 1.0f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, w, ht, paint)
        }
        for (ripple in physicsFrame.ripples) {
            if (!ripple.active || ripple.alpha <= 0.005f) continue
            val rippleRadius = (maxDim * ripple.radiusFraction).coerceAtLeast(2f)
            val peakA = (ripple.alpha * 145f * touchModeMultiplier).roundToInt().coerceIn(0, 120)
            paint.shader = RadialGradient(
                w * ripple.centerX,
                ht * ripple.centerY,
                rippleRadius,
                intArrayOf(
                    AndroidColor.TRANSPARENT,
                    withAlpha(currentDominantArgb, (peakA * 0.16f).roundToInt()),
                    withAlpha(currentTertiaryArgb, peakA),
                    withAlpha(currentDominantArgb, (peakA * 0.24f).roundToInt()),
                    AndroidColor.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.58f, 0.82f, 0.94f, 1.0f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, w, ht, paint)
        }

            // 5. Optional Atmosphere radial tint
            val radius = maxDim * 0.65f
            if (selectedAtmosphere != AtmosphereType.NONE) {
                val tintColor = when (selectedAtmosphere) {
                    AtmosphereType.RAINING -> AndroidColor.argb(51, 0x38, 0xBD, 0xF8)
                    AtmosphereType.BEACH_SIDE -> AndroidColor.argb(46, 0x06, 0xB6, 0xD4)
                    AtmosphereType.MIDNIGHT_VINYL -> AndroidColor.argb(52, 0xF5, 0x9E, 0x0B)
                    AtmosphereType.FIREPLACE -> AndroidColor.argb(56, 0xF9, 0x73, 0x16)
                    AtmosphereType.NIGHT_FOREST -> AndroidColor.argb(46, 0x10, 0xB9, 0x81)
                    AtmosphereType.CORIOLIS_SPICE_STORM -> AndroidColor.argb(58, 0xE0, 0x5A, 0x1B)
                    AtmosphereType.SIETCH_WATER_CAVERN -> AndroidColor.argb(54, 0x00, 0xD8, 0xFF)
                    AtmosphereType.THUMPER_SHAI_HULUD -> AndroidColor.argb(54, 0xDF, 0xA8, 0x58)
                    AtmosphereType.ORNITHOPTER_COCKPIT -> AndroidColor.argb(48, 0x00, 0xD8, 0xFF)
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
    onRateTrack: (Track, Float) -> Unit = { _, _ -> },
    onCycleVisualizerMode: () -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit,
    playbackSettings: PlaybackSettings = PlaybackSettings(),
    usbDacSnapshot: UsbDacSignalSnapshot = UsbDacSignalSnapshot(),
    atmosphereSnapshot: AtmosphereEngineSnapshot = AtmosphereEngineSnapshot(),
    artistBackdropUrl: String? = null,
    artistBioState: com.example.model.ArtistBioState = com.example.model.ArtistBioState(),
    onRefreshArtistBio: () -> Unit = {},
    onUpdatePlaybackSettings: (PlaybackSettings) -> Unit = {},
    onRescanUsbDacOutputs: () -> Unit = {},
    onTestTransition: () -> Unit = {},
    onPreviewSecondaryEffect: () -> Unit = {},
    onCollectAtmospherePacks: () -> Unit = {},
    onRefreshLyrics: () -> Unit = {},
    onToggleSmartShuffle: () -> Unit = {},
    onCycleDjMode: () -> Unit = {},
    sonicCapabilityState: com.example.model.PlexSonicCapabilityState = com.example.model.PlexSonicCapabilityState(
        status = playbackState.sonicAnalysisStatus,
        detailMessage = playbackState.sonicAnalysisMessage
    ),
    onRecheckSonicAnalysis: () -> Unit = {},
    onRefreshMix: () -> Unit = {},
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
    isCarModeActive: Boolean = false,
    onToggleCarMode: (Boolean) -> Unit = {},
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onRemoveQueueItem: (Int) -> Unit = {},
    playbackDiagnostics: com.example.data.player.PlaybackDiagnosticsSnapshot = com.example.data.player.PlaybackDiagnosticsSnapshot(),
    isHealingServerRoute: Boolean = false,
    onHealServerRoute: () -> Unit = {},
    onClearDiagnostics: () -> Unit = {},
    onDismissPlaybackError: () -> Unit = {},
    youtubeVideoState: com.example.data.remote.YouTubeVideoSearchState = com.example.data.remote.YouTubeVideoSearchState(),
    onSearchYouTubeVideo: (query: String?, forceRefresh: Boolean) -> Unit = { _, _ -> },
    onSelectYouTubeVideo: (videoId: String, saveAsDefault: Boolean) -> Unit = { _, _ -> },
    onPausePlexForVideo: () -> Unit = {},
    onVideoPositionSync: (Long) -> Unit = {},
    onResumePlexAfterVideo: (resumePositionMs: Long?, shouldPlay: Boolean) -> Unit = { _, _ -> },
    selectedMode: ZuneNowPlayingMode? = null,
    onSelectedModeChange: ((ZuneNowPlayingMode) -> Unit)? = null,
    savedDeviceAudioProfiles: List<com.example.model.DeviceAudioProfile> = emptyList(),
    onDeleteDeviceAudioProfile: (String) -> Unit = {},
    onClearAllDeviceAudioProfiles: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showQueue by remember { mutableStateOf(false) }
    var showPlaybackSettings by remember { mutableStateOf(false) }
    var showGraphicalPeq by remember { mutableStateOf(false) }
    var showGuestDjSheet by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showRatingDialog by remember { mutableStateOf(false) }
    var localCurrentMode by remember { mutableStateOf(selectedMode ?: ZuneNowPlayingMode.BACKDROP) }
    val currentMode = selectedMode ?: localCurrentMode
    val updateCurrentMode: (ZuneNowPlayingMode) -> Unit = { nextMode ->
        localCurrentMode = nextMode
        onSelectedModeChange?.invoke(nextMode)
    }

    val track = playbackState.currentTrack ?: return
    val context = LocalContext.current
    val view = LocalView.current

    // Dynamic artist backdrop URL: prioritized Plex API artist backdrop URL,
    // falling back to track artist photo or album thumbnail
    val effectiveArtistBackdropUrl = artistBackdropUrl?.takeIf { it.isNotBlank() }
        ?: track.artistThumbUrl.ifEmpty { track.thumbUrl }

    // Primary backdrop image URL per mode: COVER, LYRICS & VIDEO anchor cleanly on the album art,
    // while BACKDROP keeps the artist photography infused with the album art's dominant palette.
    val primaryBackdropUrl = when (currentMode) {
        ZuneNowPlayingMode.BACKDROP -> effectiveArtistBackdropUrl
        ZuneNowPlayingMode.COVER,
        ZuneNowPlayingMode.LYRICS,
        ZuneNowPlayingMode.VIDEO -> track.thumbUrl.ifBlank { effectiveArtistBackdropUrl }
    }
    val primaryBackdropType = when (currentMode) {
        ZuneNowPlayingMode.BACKDROP -> com.example.ui.components.ZuneArtworkType.ARTIST
        ZuneNowPlayingMode.COVER,
        ZuneNowPlayingMode.LYRICS,
        ZuneNowPlayingMode.VIDEO -> com.example.ui.components.ZuneArtworkType.TRACK
    }

    // Extract dominant + companion palette primarily from the album art (falling back to artist art if absent)
    LaunchedEffect(track.id, track.artist, track.album, track.thumbUrl, effectiveArtistBackdropUrl) {
        try {
            ZuneThemeColorController.resolveAlbumBackdropGradientPalette(
                context = context,
                artistName = track.artist,
                albumTitle = track.album,
                albumArtworkUrl = track.thumbUrl,
                fallbackArtistArtworkUrl = effectiveArtistBackdropUrl
            )
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Keep existing palette safely if backdrop bitmap decoding fails
        }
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
        ZuneNowPlayingMode.VIDEO -> 24f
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
            ZuneNowPlayingMode.VIDEO -> 0.24f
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
    val currentTrackKey = remember(track.id, track.ratingKey) {
        track.ratingKey.ifBlank { track.id }
    }
    var videoSyncState by remember(currentTrackKey) {
        mutableStateOf(com.example.ui.components.YouTubePlaybackSyncState())
    }
    var videoSeekCommandCounter by remember(currentTrackKey) { mutableIntStateOf(0) }
    var videoSeekCommandPositionMs by remember(currentTrackKey) { mutableLongStateOf(0L) }
    var videoPlayPauseCommandCounter by remember(currentTrackKey) { mutableIntStateOf(0) }
    var videoRequestedPlayState by remember(currentTrackKey) { mutableStateOf(true) }

    val selectedYouTubeVideo = remember(youtubeVideoState.results, youtubeVideoState.selectedVideoId) {
        youtubeVideoState.results.firstOrNull { it.videoId == youtubeVideoState.selectedVideoId }
            ?: youtubeVideoState.results.firstOrNull()
    }
    val isVideoModeActive = currentMode == ZuneNowPlayingMode.VIDEO && !isCarModeActive
    val isVideoTimelineSynced = isVideoModeActive && selectedYouTubeVideo != null
    val trackFallbackDurationMs = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs

    LaunchedEffect(currentMode, currentTrackKey) {
        if (currentMode == ZuneNowPlayingMode.VIDEO &&
            youtubeVideoState.trackKey != currentTrackKey
        ) {
            onSearchYouTubeVideo(null, false)
        }
    }

    val handleVideoProgressUpdate: (com.example.ui.components.YouTubePlaybackSyncState) -> Unit = { nextState ->
        videoSyncState = nextState
        if (nextState.hasReportedTime && nextState.positionMs > 0L) {
            onVideoPositionSync(nextState.positionMs)
        }
    }

    val handleUnifiedSeekTo: (Long) -> Unit = { targetMs ->
        if (isVideoTimelineSynced) {
            val safeTarget = targetMs.coerceAtLeast(0L)
            videoSyncState = videoSyncState.copy(positionMs = safeTarget, hasReportedTime = true)
            videoSeekCommandPositionMs = safeTarget
            videoSeekCommandCounter += 1
            onVideoPositionSync(safeTarget)
        } else {
            onSeekTo(targetMs)
        }
    }

    val handleUnifiedTogglePlayPause: () -> Unit = {
        if (isVideoTimelineSynced && videoSyncState.isReady) {
            val nextPlay = !videoSyncState.isPlaying
            videoRequestedPlayState = nextPlay
            videoPlayPauseCommandCounter += 1
            videoSyncState = videoSyncState.copy(isPlaying = nextPlay)
            if (nextPlay) {
                onPausePlexForVideo()
            }
        } else {
            onTogglePlayPause()
        }
    }

    val resolveHandOffPositionMs: () -> Long = {
        val rawPos = if (videoSyncState.hasReportedTime && videoSyncState.positionMs > 0L) {
            videoSyncState.positionMs
        } else {
            playbackState.positionMs
        }
        if (trackFallbackDurationMs > 0L) {
            rawPos.coerceIn(0L, trackFallbackDurationMs)
        } else {
            rawPos.coerceAtLeast(0L)
        }
    }

    val handleReturnToAudioFromVideo: () -> Unit = {
        val handOffPosMs = resolveHandOffPositionMs()
        videoSyncState = com.example.ui.components.YouTubePlaybackSyncState()
        updateCurrentMode(ZuneNowPlayingMode.BACKDROP)
        onResumePlexAfterVideo(handOffPosMs, true)
    }

    val handleSelectMode: (ZuneNowPlayingMode) -> Unit = { targetMode ->
        if (targetMode != ZuneNowPlayingMode.VIDEO && currentMode == ZuneNowPlayingMode.VIDEO) {
            val handOffPosMs = resolveHandOffPositionMs()
            val shouldResumeAudio = videoSyncState.isPlaying || !videoSyncState.isReady
            videoSyncState = com.example.ui.components.YouTubePlaybackSyncState()
            updateCurrentMode(targetMode)
            onResumePlexAfterVideo(handOffPosMs, shouldResumeAudio)
        } else {
            if (targetMode == ZuneNowPlayingMode.VIDEO && currentMode != ZuneNowPlayingMode.VIDEO) {
                // Clear stale video sync so the immersive player starts at the latest live audio position
                videoSyncState = com.example.ui.components.YouTubePlaybackSyncState()
            }
            updateCurrentMode(targetMode)
        }
    }

    BackHandler {
        when {
            showRatingDialog -> showRatingDialog = false
            showGraphicalPeq -> showGraphicalPeq = false
            showAddToPlaylistDialog -> showAddToPlaylistDialog = false
            showGuestDjSheet -> showGuestDjSheet = false
            showQueue -> showQueue = false
            currentMode == ZuneNowPlayingMode.VIDEO -> handleReturnToAudioFromVideo()
            isCarModeActive -> onToggleCarMode(false)
            else -> onCollapse()
        }
    }

    val handleVideoEnded: () -> Unit = {
        if (playbackState.repeatMode == RepeatMode.ONE) {
            videoSeekCommandPositionMs = 0L
            videoSeekCommandCounter += 1
            videoRequestedPlayState = true
            videoPlayPauseCommandCounter += 1
            onVideoPositionSync(0L)
        } else {
            onNext()
        }
    }

    val handleSyncVideoToTrack: () -> Unit = {
        val targetMs = playbackState.positionMs.coerceAtLeast(0L)
        videoSeekCommandPositionMs = targetMs
        videoSeekCommandCounter += 1
        videoSyncState = videoSyncState.copy(positionMs = targetMs, hasReportedTime = true)
    }

    var lyricSyncOffsetMs by remember(currentTrackKey) {
        mutableLongStateOf(LyricsSyncOffsetStore.getOffsetMs(currentTrackKey))
    }

    // Interactive touch reactivity & spring-physics depth parallax for backdrop orbs and floating HUD
    val lightingSurfaceViewHolder = remember { object { var view: ZuneBackdropLightingSurfaceView? = null } }
    var isBackdropTouched by remember { mutableStateOf(false) }
    var touchParallaxTargetX by remember { mutableFloatStateOf(0f) }
    var touchParallaxTargetY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current.density

    val springParallaxX by animateFloatAsState(
        targetValue = touchParallaxTargetX,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "backdrop_spring_parallax_x"
    )
    val springParallaxY by animateFloatAsState(
        targetValue = touchParallaxTargetY,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "backdrop_spring_parallax_y"
    )
    val springTouchScale by animateFloatAsState(
        targetValue = if (isBackdropTouched) 1.032f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "backdrop_spring_touch_scale"
    )
    val springTouchGlowBoost by animateFloatAsState(
        targetValue = if (isBackdropTouched) 0.14f else 0.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "backdrop_spring_glow_boost"
    )

    // Subtle luminous orb bloom when entering Backdrop presentation mode
    LaunchedEffect(currentMode) {
        if (currentMode == ZuneNowPlayingMode.BACKDROP) {
            lightingSurfaceViewHolder.view?.triggerAmbientPulse(0.5f, 0.42f)
        }
    }

    // Edge-swipe gesture state: top swipe-down minimizes Now Playing; bottom left/mid/right swipe-up opens panels
    val hapticFeedback = LocalHapticFeedback.current
    var topDismissDragPx by remember { mutableFloatStateOf(0f) }
    val animatedTopDismissDragPx by animateFloatAsState(
        targetValue = topDismissDragPx,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "now_playing_top_dismiss_drag"
    )
    val isAnyOverlayPanelOpen = showQueue ||
        showPlaybackSettings ||
        showGuestDjSheet ||
        showGraphicalPeq ||
        showAddToPlaylistDialog ||
        showRatingDialog

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var activePointerId: Long? = null
                    while (true) {
                        // Passive Initial-pass observer: never consumes events so buttons, sliders,
                        // lyrics scrolling, and album taps keep 100% normal touch priority.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val activeChange = event.changes.firstOrNull { it.id.value == activePointerId }
                            ?: event.changes.firstOrNull { it.pressed }

                        if (activeChange != null && activeChange.pressed) {
                            val normX = (activeChange.position.x / w).coerceIn(0f, 1f)
                            val normY = (activeChange.position.y / h).coerceIn(0f, 1f)
                            touchParallaxTargetX = ((normX - 0.5f) * 2f).coerceIn(-1f, 1f)
                            touchParallaxTargetY = ((normY - 0.5f) * 2f).coerceIn(-1f, 1f)
                            if (activePointerId == null || activePointerId != activeChange.id.value) {
                                activePointerId = activeChange.id.value
                                isBackdropTouched = true
                                lightingSurfaceViewHolder.view?.handleBackdropTouchDown(normX, normY)
                            } else if (activeChange.position != activeChange.previousPosition) {
                                lightingSurfaceViewHolder.view?.handleBackdropTouchMove(normX, normY)
                            }
                        } else if (activePointerId != null) {
                            activePointerId = null
                            isBackdropTouched = false
                            touchParallaxTargetX = 0f
                            touchParallaxTargetY = 0f
                            lightingSurfaceViewHolder.view?.handleBackdropTouchUp()
                        }
                    }
                }
            }
            .pointerInput(currentMode, isAnyOverlayPanelOpen, isCarModeActive) {
                if (isAnyOverlayPanelOpen || isCarModeActive) return@pointerInput
                val touchSlopPx = viewConfiguration.touchSlop.coerceAtLeast(18f)
                val minimizeThresholdPx = 72.dp.toPx()
                val panelOpenThresholdPx = 58.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val startX = down.position.x
                    val startY = down.position.y
                    val inTopZone = isNowPlayingTopSwipeZone(startY, h, currentMode)
                    val inBottomZone = isNowPlayingBottomSwipeZone(startY, h)
                    if (!inTopZone && !inBottomZone) return@awaitEachGesture

                    var totalDx = 0f
                    var totalDy = 0f
                    var committedTopDismiss = false
                    var triggeredBottomPanel = false
                    var pointerId = down.id

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == pointerId }
                            ?: event.changes.firstOrNull()
                            ?: break
                        if (!change.pressed) {
                            if (committedTopDismiss) {
                                val action = resolveNowPlayingEdgeSwipeAction(
                                    startX = startX,
                                    startY = startY,
                                    totalDx = totalDx,
                                    totalDy = totalDy,
                                    widthPx = w,
                                    heightPx = h,
                                    minSwipeDistancePx = minimizeThresholdPx,
                                    currentMode = currentMode
                                )
                                topDismissDragPx = 0f
                                if (action == NowPlayingEdgeSwipeAction.MINIMIZE_NOW_PLAYING) {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onCollapse()
                                }
                            }
                            break
                        }

                        // Yield to horizontal drags (e.g. scrub bar) or already-consumed gestures
                        if (!committedTopDismiss && change.isConsumed) {
                            break
                        }

                        val dx = change.position.x - change.previousPosition.x
                        val dy = change.position.y - change.previousPosition.y
                        totalDx += dx
                        totalDy += dy

                        if (abs(totalDx) > touchSlopPx && abs(totalDx) >= abs(totalDy) && !committedTopDismiss) {
                            // Predominantly horizontal gesture (scrub bar / horizontal swipe) -> abort
                            break
                        }

                        if (inTopZone && totalDy > touchSlopPx && totalDy > abs(totalDx) * 1.35f) {
                            committedTopDismiss = true
                            change.consume()
                            topDismissDragPx = (totalDy - touchSlopPx).coerceIn(0f, h * 0.42f)
                        } else if (inBottomZone && !triggeredBottomPanel &&
                            totalDy < -touchSlopPx && abs(totalDy) > abs(totalDx) * 1.35f
                        ) {
                            val action = resolveNowPlayingEdgeSwipeAction(
                                startX = startX,
                                startY = startY,
                                totalDx = totalDx,
                                totalDy = totalDy,
                                widthPx = w,
                                heightPx = h,
                                minSwipeDistancePx = panelOpenThresholdPx,
                                currentMode = currentMode
                            )
                            if (action != NowPlayingEdgeSwipeAction.NONE) {
                                triggeredBottomPanel = true
                                change.consume()
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                lightingSurfaceViewHolder.view?.triggerAmbientPulse(
                                    centerX = (startX / w).coerceIn(0.1f, 0.9f),
                                    centerY = 0.90f
                                )
                                when (action) {
                                    NowPlayingEdgeSwipeAction.OPEN_SOUND_AND_ATMOSPHERE -> {
                                        showQueue = false
                                        showGuestDjSheet = false
                                        showPlaybackSettings = true
                                    }
                                    NowPlayingEdgeSwipeAction.OPEN_PLAYLIST_QUEUE -> {
                                        showPlaybackSettings = false
                                        showGuestDjSheet = false
                                        showQueue = true
                                    }
                                    NowPlayingEdgeSwipeAction.OPEN_GUEST_DJ -> {
                                        showPlaybackSettings = false
                                        showQueue = false
                                        showGuestDjSheet = true
                                    }
                                    else -> Unit
                                }
                                break
                            }
                        }
                    }
                    if (!committedTopDismiss && topDismissDragPx != 0f) {
                        topDismissDragPx = 0f
                    }
                }
            }
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Auto
                translationY = animatedTopDismissDragPx * 0.65f
                alpha = (1f - (animatedTopDismissDragPx / 950f)).coerceIn(0.74f, 1f)
            }
            .background(animatedDeepAmbientColor)
            .testTag("now_playing_root_container")
    ) {
        val isDockLayout = isHorizontalDockViewport(maxWidth, maxHeight)
        val shouldKeepScreenOn = com.example.ui.components.DockDisplayWakeLockPolicy.shouldKeepDisplayAwake(
            keepScreenOnNowPlaying = playbackSettings.keepScreenOnNowPlaying,
            keepScreenOnDockMode = playbackSettings.keepScreenOnDockMode,
            isCarModeActive = isCarModeActive,
            isDockLayout = isDockLayout,
            isVideoModeActive = isVideoModeActive
        )

        // Keep display awake in Car Mode, horizontal Dock Mode (when enabled), Video mode, or when Now Playing wake lock is enabled
        val activityWindow = remember(context) {
            var ctx = context
            while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) {
                ctx = ctx.baseContext
            }
            (ctx as? android.app.Activity)?.window
        }
        DisposableEffect(view, activityWindow, shouldKeepScreenOn) {
            val previousKeepScreenOn = runCatching { view.keepScreenOn }.getOrDefault(false)
            val hadWindowFlag = runCatching {
                ((activityWindow?.attributes?.flags ?: 0) and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
            }.getOrDefault(false)
            if (shouldKeepScreenOn) {
                runCatching { view.keepScreenOn = true }
                runCatching { activityWindow?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            } else {
                runCatching { view.keepScreenOn = false }
                runCatching { activityWindow?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            onDispose {
                runCatching { view.keepScreenOn = previousKeepScreenOn }
                if (!hadWindowFlag) {
                    runCatching { activityWindow?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
            }
        }
        // =========================================================================
        // 1. FULL-SCREEN BACKGROUND: IMMERSIVE CROPPED VIDEO OR ALBUM GRADIENT/BLUR
        // =========================================================================
        val selectedAtmosphere = playbackSettings.selectedAtmosphere
        val showImmersiveVideoCanvas = isVideoModeActive
        if (showImmersiveVideoCanvas) {
            com.example.ui.components.YouTubeImmersiveVideoBackground(
                track = track,
                videoState = youtubeVideoState,
                initialStartPositionMs = if (videoSyncState.hasReportedTime && videoSyncState.positionMs > 0L) {
                    videoSyncState.positionMs
                } else {
                    playbackState.positionMs
                },
                externalSeekCounter = videoSeekCommandCounter,
                externalSeekPositionMs = videoSeekCommandPositionMs,
                externalPlayPauseCounter = videoPlayPauseCommandCounter,
                externalPlayRequested = videoRequestedPlayState,
                onSearch = onSearchYouTubeVideo,
                onSelectVideo = onSelectYouTubeVideo,
                onVideoPlaybackStarted = onPausePlexForVideo,
                onVideoProgressChanged = handleVideoProgressUpdate,
                onVideoEnded = handleVideoEnded,
                modifier = Modifier.fillMaxSize()
            )

            // Subtle top-only vignette so the top-left collapse icon stays crisp without darkening the center video
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.28f),
                            0.16f to Color.Transparent,
                            1.0f to Color.Transparent
                        )
                    )
            )
        } else {
        Box(
            modifier = Modifier.fillMaxSize()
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

            // Layer B: Pre-blurred album art mesh canvas with spring-physics depth parallax
            val safeBlurredAlbumBitmap = remember(blurredAlbumBitmap) {
                blurredAlbumBitmap?.takeIf { img ->
                    runCatching {
                        val nativeBmp = img.asAndroidBitmap()
                        !nativeBmp.isRecycled && nativeBmp.width > 0 && nativeBmp.height > 0
                    }.getOrDefault(false)
                }
            }
            if (safeBlurredAlbumBitmap != null && playbackSettings.dynamicBackdropBlurEnabled) {
                val meshAlpha = when (currentMode) {
                    ZuneNowPlayingMode.BACKDROP -> 0.24f + (animatedBackdropBlur.orbBreathProgress * 0.14f)
                    ZuneNowPlayingMode.COVER -> 0.42f + (animatedBackdropBlur.orbBreathProgress * 0.16f)
                    ZuneNowPlayingMode.LYRICS -> 0.32f + (animatedBackdropBlur.orbBreathProgress * 0.14f)
                    ZuneNowPlayingMode.VIDEO -> 0.22f + (animatedBackdropBlur.orbBreathProgress * 0.10f)
                }
                Image(
                    bitmap = safeBlurredAlbumBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = meshAlpha
                            val depthScale = animatedBackdropBlur.ambientScale * springTouchScale
                            scaleX = depthScale
                            scaleY = depthScale
                            translationX = -springParallaxX * 14f * density
                            translationY = -springParallaxY * 14f * density
                        }
                        .testTag("now_playing_album_blur_backdrop")
                )
            }

            // Layer C: Primary backdrop image with hardware Gaussian blur + subtle spring parallax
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
                        val photoScale = 1.035f + (springTouchScale - 1f) * 0.55f
                        scaleX = photoScale
                        scaleY = photoScale
                        translationX = -springParallaxX * 6.5f * density
                        translationY = -springParallaxY * 6.5f * density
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

            // Layer D: Lightweight ambient color aura (responds softly to touch spring bloom)
            if (playbackSettings.dynamicBackdropBlurEnabled &&
                animatedBackdropBlur.ambientOverlayAlpha > 0.01f &&
                track.thumbUrl.isNotBlank()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = ((animatedBackdropBlur.ambientOverlayAlpha + springTouchGlowBoost) * backdropAlphaState.value)
                                .coerceIn(0f, 0.52f)
                            scaleX = springTouchScale
                            scaleY = springTouchScale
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

            // Layer E: Hardware-accelerated spring-physics floating color orbs + touch ripples + readability scrim
            AndroidView(
                factory = { ctx ->
                    ZuneBackdropLightingSurfaceView(ctx).apply {
                        this.selectedAtmosphere = selectedAtmosphere
                        this.artistGradientPalette = albumBackdropPalette
                        this.isPlaying = playbackState.isPlaying
                        this.presentationMode = currentMode
                        lightingSurfaceViewHolder.view = this
                    }
                },
                update = { surfaceView ->
                    lightingSurfaceViewHolder.view = surfaceView
                    surfaceView.selectedAtmosphere = selectedAtmosphere
                    surfaceView.artistGradientPalette = albumBackdropPalette
                    surfaceView.isPlaying = playbackState.isPlaying
                    surfaceView.presentationMode = currentMode
                },
                onRelease = { surfaceView ->
                    surfaceView.releaseSurfaceResources()
                    if (lightingSurfaceViewHolder.view === surfaceView) {
                        lightingSurfaceViewHolder.view = null
                    }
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
            transitionVariationNonce = playbackState.transitionVariationNonce,
            liveWeatherIntensity = atmosphereSnapshot.activeWeatherIntensity,
            liveLightningFlashNonce = atmosphereSnapshot.liveLightningFlashNonce,
            liveLightningFlashStrength = atmosphereSnapshot.liveLightningFlashStrength,
            liveWaveCrestEnergy = atmosphereSnapshot.liveWaveCrestEnergy
        )
        }

        // =========================================================================
        // 2. MAIN FOREGROUND CONTENT (SHORTS IMMERSIVE vs ADAPTIVE DOCK vs PORTRAIT)
        // =========================================================================
        if (showImmersiveVideoCanvas) {
            com.example.ui.components.YouTubeImmersiveShortsOverlay(
                track = track,
                videoState = youtubeVideoState,
                accentColor = if (playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS) DuneSpiceOrange else animatedDominantColor,
                isPlaying = if (videoSyncState.isReady) videoSyncState.isPlaying else playbackState.isPlaying,
                positionMs = if (videoSyncState.hasReportedTime) videoSyncState.positionMs else playbackState.positionMs,
                durationMs = videoSyncState.durationMs.takeIf { it > 0L } ?: trackFallbackDurationMs,
                trackPositionMs = playbackState.positionMs,
                onCollapse = onCollapse,
                onTogglePlayPause = handleUnifiedTogglePlayPause,
                onSeekTo = handleUnifiedSeekTo,
                onNext = onNext,
                onPrevious = onPrevious,
                onToggleFavorite = { onToggleFavorite(track) },
                onSearchVideo = onSearchYouTubeVideo,
                onSelectVideo = onSelectYouTubeVideo,
                onRequestSyncVideoToTrack = handleSyncVideoToTrack,
                onVideoPlaybackStarted = onPausePlexForVideo,
                onReturnToAudio = handleReturnToAudioFromVideo
            )
        } else if (isDockLayout && !isCarModeActive) {
            NowPlayingDockLayout(
                track = track,
                playbackState = playbackState,
                playbackSettings = playbackSettings,
                usbDacSnapshot = usbDacSnapshot,
                currentMode = currentMode,
                onSelectMode = handleSelectMode,
                animatedDominantColor = animatedDominantColor,
                animatedSecondaryColor = animatedSecondaryColor,
                preParsedSyncedLyrics = preParsedSyncedLyrics,
                preParsedPlainLyrics = preParsedPlainLyrics,
                lyricsTranslationState = lyricsTranslationState,
                artistBackdropUrl = effectiveArtistBackdropUrl,
                artistBioState = artistBioState,
                onRefreshArtistBio = onRefreshArtistBio,
                isCurrentTrackDownloaded = isCurrentTrackDownloaded,
                isCurrentTrackDownloading = isCurrentTrackDownloading,
                showQueue = showQueue,
                onToggleQueue = { showQueue = it },
                onOpenPlaybackSettings = { showPlaybackSettings = true },
                onOpenGraphicalPeq = { showGraphicalPeq = true },
                onOpenGuestDj = { showGuestDjSheet = true },
                onOpenAddToPlaylist = { showAddToPlaylistDialog = true },
                onEnterCarMode = {
                    showQueue = false
                    onToggleCarMode(true)
                },
                onCollapse = onCollapse,
                onTogglePlayPause = handleUnifiedTogglePlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                onSeekTo = handleUnifiedSeekTo,
                onToggleShuffle = onToggleShuffle,
                onToggleRepeat = onToggleRepeat,
                onToggleFavorite = onToggleFavorite,
                onRateTrack = onRateTrack,
                onOpenRatingDialog = { showRatingDialog = true },
                onDownloadTrack = onDownloadTrack,
                onRemoveDownload = onRemoveDownload,
                onSelectQueueIndex = onSelectQueueIndex,
                onMoveQueueItem = onMoveQueueItem,
                onRemoveQueueItem = onRemoveQueueItem,
                onNavigateToArtist = onNavigateToArtist,
                onNavigateToAlbum = onNavigateToAlbum,
                onUpdatePlaybackSettings = onUpdatePlaybackSettings,
                onRefreshLyrics = onRefreshLyrics,
                onTranslateLyrics = onTranslateLyrics,
                onSelectTranslationMode = onSelectTranslationMode,
                onOpenAiSettings = onOpenAiSettings,
                onDismissTranslationNotice = onDismissTranslationNotice
            )
        } else if (!isCarModeActive) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // --- TOP APP BAR & MODE SELECTOR ---
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                val isDuneSkin = playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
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

                        IconButton(
                            onClick = {
                                showQueue = false
                                onToggleCarMode(true)
                            },
                            modifier = Modifier.testTag("now_playing_car_mode_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DirectionsCar,
                                contentDescription = stringResource(com.example.R.string.now_playing_car_mode_cd),
                                tint = if (isDuneSkin) DuneErgSandstone else PlexGold,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = if (isDuneSkin) "ARRAKIS FIELD DECK" else "now playing",
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = if (isDuneSkin) DuneFontFamily else null,
                            color = if (isDuneSkin) DuneErgSandstone else ZuneWhite,
                            fontWeight = if (isDuneSkin) FontWeight.Bold else FontWeight.Light,
                            letterSpacing = if (isDuneSkin) 1.6.sp else (-0.5).sp
                        )
                        val isBitPerfect = playbackState.isBitPerfectActive ||
                            playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected)
                        val subtitleBadge = buildString {
                            if (isCurrentTrackDownloaded) {
                                append(if (isDuneSkin) "WATER SEALED • OFFLINE • " else "OFFLINE • ")
                            }
                            append(
                                when {
                                    isBitPerfect && isDuneSkin -> "HOLTZMAN PURE"
                                    isBitPerfect -> "BIT-PERFECT"
                                    isDuneSkin -> "SPICE STREAM"
                                    else -> "DIRECT PLAY"
                                }
                            )
                            if (playbackState.isUsbDacConnected) {
                                append(" • USB DAC")
                            }
                            if (playbackState.shuffle) {
                                append(
                                    when {
                                        playbackState.smartShuffle && isDuneSkin -> " • SANDWALK CADENCE"
                                        playbackState.smartShuffle -> " • SMART SHUFFLE"
                                        else -> " • SHUFFLE"
                                    }
                                )
                            }
                            when (playbackState.repeatMode) {
                                RepeatMode.ALL -> append(" • REPEAT ALL")
                                RepeatMode.ONE -> append(" • REPEAT 1")
                                RepeatMode.OFF -> {}
                            }
                            if (playbackState.djMode != DjMode.OFF) {
                                append(" • ${playbackState.djMode.displayShortLabel(playbackSettings.activeSkinMode)}")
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
                            color = if (isBitPerfect || (isDuneSkin && (isCurrentTrackDownloaded || playbackState.djMode != DjMode.OFF))) {
                                ZuneCyan
                            } else {
                                PlexGold
                            },
                            fontSize = 9.sp,
                            letterSpacing = 1.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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

                        val isSonicEnabledTopBar = sonicCapabilityState.isGuestDjEnabled
                        val isDjActiveTopBar = isSonicEnabledTopBar && playbackState.djMode != DjMode.OFF
                        IconButton(
                            onClick = { showGuestDjSheet = true },
                            modifier = Modifier.testTag("now_playing_guest_dj_button")
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = when {
                                        isDjActiveTopBar -> "Guest DJ active: ${playbackState.djMode.title}"
                                        !isSonicEnabledTopBar -> "Guest DJ disabled: Plex Sonic Analysis required"
                                        else -> "Guest DJ"
                                    },
                                    tint = when {
                                        isDjActiveTopBar -> ZuneCyan
                                        !isSonicEnabledTopBar -> ZuneTextTertiary.copy(alpha = 0.55f)
                                        else -> ZuneTextSecondary
                                    },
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
                    horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZuneNowPlayingMode.entries.forEach { mode ->
                        val isSelected = currentMode == mode
                        Column(
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { handleSelectMode(mode) }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("now_playing_mode_tab_${mode.name.lowercase()}"),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) ZuneWhite else ZuneTextTertiary,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                letterSpacing = 0.8.sp,
                                maxLines = 1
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
                            // Unobstructed interactive full-screen backdrop view with spring-physics floating HUD
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 8.dp)
                                    .testTag("now_playing_interactive_backdrop_stage"),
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
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            translationX = springParallaxX * 7f * density
                                            translationY = springParallaxY * 5f * density
                                            rotationY = springParallaxX * 2.2f
                                            rotationX = -springParallaxY * 1.6f
                                            cameraDistance = 14f * density
                                        },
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
                                        val isDuneBackdrop = playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS
                                        val badgeShape = if (isDuneBackdrop) {
                                            CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp, topEnd = 4.dp, bottomStart = 4.dp)
                                        } else {
                                            RoundedCornerShape(16.dp)
                                        }
                                        Row(
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .clip(badgeShape)
                                                .background(
                                                    if (isDuneBackdrop) Color(0xFF1A0E07).copy(alpha = 0.86f)
                                                    else ZuneSurfaceVariant.copy(alpha = 0.72f)
                                                )
                                                .border(
                                                    width = 1.dp,
                                                    brush = if (isDuneBackdrop) {
                                                        Brush.horizontalGradient(listOf(DuneSpiceOrange, DunePoisonBlue))
                                                    } else {
                                                        Brush.horizontalGradient(
                                                            listOf(
                                                                Color.White.copy(alpha = 0.15f),
                                                                Color.White.copy(alpha = 0.15f)
                                                            )
                                                        )
                                                    },
                                                    shape = badgeShape
                                                )
                                                .clickable { handleSelectMode(ZuneNowPlayingMode.COVER) }
                                                .zuneTilt(scaleDown = 0.94f)
                                                .padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            val isVinylVisualActive = playbackSettings.vinylFilter.enabled &&
                                                !(playbackState.isBitPerfectActive ||
                                                    playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected))
                                            val thumbClip = if (isDuneBackdrop) CutCornerShape(8.dp) else RoundedCornerShape(10.dp)
                                            if (isVinylVisualActive) {
                                                com.example.ui.components.RotatingVinylRecordArtwork(
                                                    isPlaying = playbackState.isPlaying,
                                                    isDuneSkin = isDuneBackdrop,
                                                    showTonearm = false,
                                                    recordTestTag = "now_playing_backdrop_vinyl_record",
                                                    modifier = Modifier.size(54.dp)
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
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .size(54.dp)
                                                        .clip(thumbClip)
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
                                            }

                                            Spacer(modifier = Modifier.width(10.dp))

                                            Column {
                                                Text(
                                                    text = when {
                                                        isVinylVisualActive -> androidx.compose.ui.res.stringResource(com.example.R.string.vinyl_record_backdrop_badge)
                                                        isDuneBackdrop -> "ORNITHOPTER // ALBUM VIEW"
                                                        else -> "ALBUM VIEW"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = if (isDuneBackdrop) DuneTelemetryFontFamily else null,
                                                    color = when {
                                                        isVinylVisualActive -> PlexGold
                                                        isDuneBackdrop -> DunePoisonBlue
                                                        else -> ZunePinkGlow
                                                    },
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    letterSpacing = 1.sp
                                                )
                                                Text(
                                                    text = track.album,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontFamily = if (isDuneBackdrop) DuneFontFamily else null,
                                                    color = ZuneWhite,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.width(120.dp)
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(
                                            horizontalAlignment = Alignment.End,
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.padding(top = 4.dp)
                                        ) {
                                            if (track.bitrate.isNotBlank()) {
                                                ZuneAudioBadge(
                                                    bitrate = track.bitrate,
                                                    modifier = Modifier.testTag("now_playing_backdrop_audio_badge")
                                                )
                                            }
                                            if (playbackState.queue.isNotEmpty()) {
                                                val safeTrackNumber = (playbackState.queueIndex + 1)
                                                    .coerceIn(1, playbackState.queue.size)
                                                Text(
                                                    text = stringResource(
                                                        com.example.R.string.now_playing_track_counter,
                                                        safeTrackNumber,
                                                        playbackState.queue.size
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZuneWhite.copy(alpha = 0.80f),
                                                    fontWeight = FontWeight.Medium,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    modifier = Modifier
                                                        .background(
                                                            Color.Black.copy(alpha = 0.36f),
                                                            RoundedCornerShape(999.dp)
                                                        )
                                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                                        .testTag("now_playing_backdrop_track_counter")
                                                )
                                            }
                                        }
                                    }

                                    // DuneAmp Imperial Ornithopter Avionics & Stillsuit Water Discipline HUD
                                    if (playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS) {
                                        val duneHudShape = CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp, topEnd = 3.dp, bottomStart = 3.dp)
                                        Surface(
                                            color = Color(0xFF150A04).copy(alpha = 0.82f),
                                            shape = duneHudShape,
                                            border = androidx.compose.foundation.BorderStroke(
                                                1.dp,
                                                Brush.horizontalGradient(listOf(DuneSpiceOrange, DunePoisonBlue))
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { showPlaybackSettings = true }
                                                .testTag("now_playing_dune_avionics_hud")
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(6.dp)
                                                                .background(DunePoisonBlue, CutCornerShape(2.dp))
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = if (isCurrentTrackDownloaded) {
                                                                "STILLSUIT WATER: 99.8% SEALED"
                                                            } else {
                                                                "STILLSUIT LINK: SPICE STREAM"
                                                            },
                                                            fontFamily = DuneTelemetryFontFamily,
                                                            color = DunePoisonBlue,
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            letterSpacing = 1.sp
                                                        )
                                                    }
                                                    Text(
                                                        text = if (playbackSettings.selectedAtmosphere != AtmosphereType.NONE) {
                                                            "ATMOS // ${playbackSettings.selectedAtmosphere.tag.uppercase()}"
                                                        } else {
                                                            "ATMOS // TAP TO ENGAGE"
                                                        },
                                                        fontFamily = DuneTelemetryFontFamily,
                                                        color = DuneErgSandstone,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = 0.8.sp
                                                    )
                                                }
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
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                translationX = springParallaxX * 4.5f * density
                                                translationY = springParallaxY * 3.5f * density
                                            }
                                    ) {
                                        ZuneLiveLyricTeleprompterCard(
                                            syncedLines = preParsedSyncedLyrics,
                                            staticExcerpt = preParsedBackdropExcerptStatic,
                                            positionMs = playbackState.positionMs,
                                            durationMs = track.durationMs,
                                            isPlaying = playbackState.isPlaying,
                                            isBuffering = playbackState.isBuffering,
                                            onOpenLyricsMode = {
                                                handleSelectMode(ZuneNowPlayingMode.LYRICS)
                                            },
                                            translationState = lyricsTranslationState,
                                            lyricSyncOffsetMs = lyricSyncOffsetMs
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.height(1.dp))
                                }
                            }
                        }

                        ZuneNowPlayingMode.COVER -> {
                            // Classic Square CD Jewel Case, Dune Reticle, OR Rotating Vinyl LP when Vinyl Effects are active
                            val isDuneCover = playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS
                            val isVinylCoverActive = playbackSettings.vinylFilter.enabled &&
                                !(playbackState.isBitPerfectActive ||
                                    playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected))
                            if (isVinylCoverActive) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.88f)
                                        .aspectRatio(1f)
                                        .zuneTilt(scaleDown = 0.96f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    com.example.ui.components.RotatingVinylRecordArtwork(
                                        isPlaying = playbackState.isPlaying,
                                        isDuneSkin = isDuneCover,
                                        showTonearm = true,
                                        recordTestTag = "now_playing_vinyl_record",
                                        modifier = Modifier.fillMaxSize()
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
                                                    fontSize = 52.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    if (playbackState.isBuffering) {
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.55f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(color = PlexGold)
                                        }
                                    }
                                }
                            } else {
                                val coverShape = if (isDuneCover) CutCornerShape(24.dp) else RoundedCornerShape(24.dp)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.85f)
                                        .aspectRatio(1f)
                                        .clip(coverShape)
                                        .border(
                                            width = if (isDuneCover) 2.dp else 1.5.dp,
                                            brush = if (isDuneCover) {
                                                Brush.linearGradient(listOf(DuneSpiceOrange, DunePoisonBlue, DuneErgSandstone))
                                            } else {
                                                Brush.linearGradient(
                                                    listOf(
                                                        Color.White.copy(alpha = 0.20f),
                                                        Color.White.copy(alpha = 0.20f)
                                                    )
                                                )
                                            },
                                            shape = coverShape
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

                                    if (isDuneCover) {
                                        // Imperial Ornithopter Cockpit Targeting Reticle Overlay
                                        Surface(
                                            color = Color(0xFF140904).copy(alpha = 0.78f),
                                            shape = CutCornerShape(bottomEnd = 10.dp),
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(12.dp)
                                                .border(1.dp, DunePoisonBlue.copy(alpha = 0.7f), CutCornerShape(bottomEnd = 10.dp))
                                        ) {
                                            Text(
                                                text = "HOLTZMAN LOCK // 22°N ARRAKIS",
                                                fontFamily = DuneTelemetryFontFamily,
                                                color = DunePoisonBlue,
                                                fontSize = 8.sp,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 1.1.sp,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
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
                                            CircularProgressIndicator(color = if (isDuneCover) DunePoisonBlue else ZunePink)
                                        }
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
                                onDismissTranslationNotice = onDismissTranslationNotice,
                                artistBioState = artistBioState,
                                artistBackdropUrl = effectiveArtistBackdropUrl,
                                onRefreshArtistBio = onRefreshArtistBio,
                                lyricSyncOffsetMs = lyricSyncOffsetMs,
                                onUpdateLyricSyncOffset = { newOffset ->
                                    lyricSyncOffsetMs = newOffset
                                    LyricsSyncOffsetStore.setOffsetMs(currentTrackKey, newOffset)
                                }
                            )
                        }

                        ZuneNowPlayingMode.VIDEO -> {
                            // Video mode is always rendered full-screen via YouTubeImmersiveVideoBackground + YouTubeImmersiveShortsOverlay
                            Box(modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }

            // =========================================================================
            // 3. ICONIC ZUNE / DUNEAMP TYPOGRAPHY SECTION WITH TRACK-CHANGE SLIDE
            //    & HORIZONTAL SWIPE FOR PREVIOUS / NEXT TRACK NAVIGATION
            // =========================================================================
            val isDuneTypography = playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS
            var swipeNavigationForward by remember { mutableStateOf(true) }
            var metadataSwipeOffsetPx by remember { mutableFloatStateOf(0f) }
            val animatedMetadataSwipeOffsetPx by animateFloatAsState(
                targetValue = metadataSwipeOffsetPx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "now_playing_metadata_swipe_offset"
            )
            val latestOnNext by rememberUpdatedState(onNext)
            val latestOnPrevious by rememberUpdatedState(onPrevious)
            val metadataSwipeThresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
            val metadataSwipeMaxVisualPx = with(LocalDensity.current) { 88.dp.toPx() }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(metadataSwipeThresholdPx, metadataSwipeMaxVisualPx) {
                        var accumulatedDx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = {
                                accumulatedDx = 0f
                                metadataSwipeOffsetPx = 0f
                            },
                            onDragCancel = {
                                accumulatedDx = 0f
                                metadataSwipeOffsetPx = 0f
                            },
                            onDragEnd = {
                                val direction = resolveMetadataHorizontalSwipeDirection(
                                    totalDragPx = accumulatedDx,
                                    thresholdPx = metadataSwipeThresholdPx
                                )
                                when (direction) {
                                    1 -> {
                                        swipeNavigationForward = true
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        latestOnNext()
                                    }
                                    -1 -> {
                                        swipeNavigationForward = false
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        latestOnPrevious()
                                    }
                                }
                                accumulatedDx = 0f
                                metadataSwipeOffsetPx = 0f
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                accumulatedDx += dragAmount
                                metadataSwipeOffsetPx = (accumulatedDx * 0.55f)
                                    .coerceIn(-metadataSwipeMaxVisualPx, metadataSwipeMaxVisualPx)
                            }
                        )
                    }
                    .graphicsLayer {
                        translationX = animatedMetadataSwipeOffsetPx
                    }
                    .testTag("now_playing_metadata_swipe_area")
            ) {
            AnimatedContent(
                targetState = track,
                contentKey = { it.id },
                transitionSpec = { zuneTrackChangeSlideTransition(isForward = swipeNavigationForward) },
                modifier = Modifier.fillMaxWidth(),
                label = "now_playing_track_typography"
            ) { activeTrack ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    if (isDuneTypography) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(DunePoisonBlue, CutCornerShape(2.dp))
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "SIETCH ACOUSTIC SIGNAL // SPICE HARMONIC LOCK",
                                fontFamily = DuneTelemetryFontFamily,
                                color = DunePoisonBlue,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.4.sp
                            )
                        }
                    }

                    // Massive artist name (Zune lowercase vs DuneAmp geometric display)
                    Text(
                        text = if (isDuneTypography) activeTrack.artist.uppercase() else activeTrack.artist.lowercase(),
                        style = MaterialTheme.typography.displayMedium,
                        fontFamily = if (isDuneTypography) DuneFontFamily else null,
                        fontSize = if (isDuneTypography) 36.sp else 42.sp,
                        lineHeight = if (isDuneTypography) 40.sp else 44.sp,
                        color = if (isDuneTypography) DuneErgSandstone else ZuneWhite,
                        fontWeight = if (isDuneTypography) FontWeight.Bold else FontWeight.Light,
                        letterSpacing = if (isDuneTypography) 1.sp else (-2).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onNavigateToArtist(activeTrack) }
                            .padding(vertical = 2.dp)
                            .testTag("now_playing_artist_name")
                    )

                    // Bold track title with Zune neon pink or Dune Water of Life Poison Blue / Spice Orange glow
                    Text(
                        text = activeTrack.title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = if (isDuneTypography) DuneFontFamily else null,
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                        color = if (isDuneTypography) DunePoisonBlue else ZunePinkGlow,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = if (isDuneTypography) 0.4.sp else (-0.5).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    // Album & Release Year subline (Clickable to view Album)
                    var showBufferPeekCaption by remember { mutableStateOf(false) }
                    LaunchedEffect(showBufferPeekCaption) {
                        if (showBufferPeekCaption) {
                            kotlinx.coroutines.delay(3_200L)
                            showBufferPeekCaption = false
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeTrack.album,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = if (isDuneTypography) DuneFontFamily else null,
                            color = if (isDuneTypography) DuneErgSandstone.copy(alpha = 0.85f) else ZuneTextSecondary,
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
                                fontFamily = if (isDuneTypography) DuneTelemetryFontFamily else null,
                                color = ZuneTextTertiary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))

                        val activeTier = playbackState.activeQualityTier
                        val abrPhase = playbackState.abrTransitionState.phase
                        val isUpgradingQuality = abrPhase == AbrTransitionPhase.PREPARING_UPGRADE ||
                            abrPhase == AbrTransitionPhase.CROSSFADING_UP
                        val isSteppingDownQuality = abrPhase == AbrTransitionPhase.STEPPING_DOWN
                        val survivalAmber = Color(0xFFFFB347)

                        val tierDotColor by animateColorAsState(
                            targetValue = when {
                                isCurrentTrackDownloaded -> ZuneGreen
                                playbackState.isBitPerfectActive -> if (isDuneTypography) DunePoisonBlue else PlexGold
                                activeTier.isOriginal -> if (isDuneTypography) DunePoisonBlue else PlexGold
                                activeTier.isSurvival -> survivalAmber
                                else -> ZuneCyan
                            },
                            animationSpec = tween(260),
                            label = "qualityDotColor"
                        )
                        val formatBadge = when {
                            isCurrentTrackDownloaded -> "OFFLINE • ORIG"
                            playbackState.isBitPerfectActive && isDuneTypography -> "HOLTZMAN PURE FLAC"
                            playbackState.isBitPerfectActive -> "BIT-PERFECT FLAC"
                            activeTier.isOriginal -> {
                                if (com.example.data.player.MusicPlayerManager.isLosslessTrack(activeTrack)) {
                                    "ORIGINAL • FLAC"
                                } else {
                                    "ORIGINAL"
                                }
                            }
                            else -> activeTier.badgeLabel
                        }

                        val upgradePulseAlpha = if (isUpgradingQuality || isSteppingDownQuality) {
                            val infiniteTransition = rememberInfiniteTransition(label = "abrBadgePulse")
                            infiniteTransition.animateFloat(
                                initialValue = 0.35f,
                                targetValue = 1.0f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(650, easing = FastOutSlowInEasing),
                                    repeatMode = AnimRepeatMode.Reverse
                                ),
                                label = "abrPulseAlpha"
                            ).value
                        } else {
                            0f
                        }

                        val badgeShape = if (isDuneTypography) CutCornerShape(4.dp) else RoundedCornerShape(4.dp)
                        Surface(
                            color = if (isDuneTypography) Color(0xFF221107) else ZuneSurfaceHighlight.copy(alpha = 0.72f),
                            shape = badgeShape,
                            border = if (isDuneTypography) {
                                androidx.compose.foundation.BorderStroke(1.dp, DuneSpiceOrange.copy(alpha = 0.65f))
                            } else if (isUpgradingQuality) {
                                androidx.compose.foundation.BorderStroke(0.75.dp, ZuneCyan.copy(alpha = 0.55f * upgradePulseAlpha))
                            } else null,
                            modifier = Modifier
                                .clip(badgeShape)
                                .clickable { showBufferPeekCaption = !showBufferPeekCaption }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(tierDotColor)
                                )
                                AnimatedContent(
                                    targetState = formatBadge,
                                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                                    label = "liveQualityBadgeText"
                                ) { labelText ->
                                    Text(
                                        text = labelText,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = if (isDuneTypography) DuneTelemetryFontFamily else null,
                                        color = tierDotColor,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.testTag("now_playing_audio_format_badge")
                                    )
                                }
                                if (isUpgradingQuality || isSteppingDownQuality) {
                                    Text(
                                        text = if (isUpgradingQuality) "↑" else "↓",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isUpgradingQuality) ZuneCyan else survivalAmber,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier
                                            .alpha(upgradePulseAlpha)
                                            .testTag("now_playing_abr_transition_arrow")
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showBufferPeekCaption,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(220))
                    ) {
                        val bufferedSec = (playbackState.bufferedAheadMs / 1000L).coerceAtLeast(0L)
                        val stabilityLabel = when {
                            playbackState.networkStabilityScore >= 0.72f -> "Stable"
                            playbackState.networkStabilityScore >= 0.50f -> "Adaptive"
                            else -> "Survival"
                        }
                        val upcomingReadyCount = playbackState.queue
                            .drop((playbackState.queueIndex + 1).coerceAtLeast(0))
                            .take(5)
                            .count { upcoming ->
                                val key = upcoming.ratingKey.ifBlank { upcoming.id }
                                val st = playbackState.queueBufferStates[key]
                                st == TrackBufferVisualState.SURVIVAL_READY ||
                                    st == TrackBufferVisualState.HIGH_READY ||
                                    st == TrackBufferVisualState.ORIGINAL_OR_OFFLINE
                            }
                        val peekSummary = buildString {
                            if (bufferedSec > 0L) append("${bufferedSec}s buffered • ")
                            append("$stabilityLabel ${playbackState.networkType}")
                            if (playbackSettings.alwaysTranscodeOnMobileData &&
                                playbackState.networkType.equals("Cellular", ignoreCase = true)
                            ) {
                                append(" • Cap ${playbackSettings.mobileDataMaxBitrateKbps}k")
                            }
                            if (upcomingReadyCount > 0) append(" • $upcomingReadyCount ready ahead")
                        }
                        Text(
                            text = peekSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .testTag("now_playing_buffer_peek_caption")
                        )
                    }
                }
            }
            }

            // =========================================================================
            // 4. SCRUB BAR / PROGRESS SLIDER (Simple, Pixel Wavy, Plexamp Pitch Diagram)
            // =========================================================================
            Box(
                modifier = Modifier.fillMaxWidth()
            ) {
                com.example.ui.components.ZuneSmoothProgressBar(
                    positionMs = playbackState.positionMs,
                    durationMs = trackFallbackDurationMs,
                    isPlaying = playbackState.isPlaying,
                    isBuffering = playbackState.isBuffering,
                    style = playbackSettings.progressBarStyle,
                    trackKey = track.ratingKey.ifBlank { track.id },
                    visualizerBands = playbackState.visualizerBands,
                    onSeekTo = handleUnifiedSeekTo,
                    onStyleChange = { newStyle ->
                        onUpdatePlaybackSettings(playbackSettings.copy(progressBarStyle = newStyle))
                    }
                )
            }

            // =========================================================================
            // 6. TRANSPORT CONTROLS DECK (GPU-cached hardware layer)
            // =========================================================================
            val sideBtnShape = if (isDuneTypography) CutCornerShape(12.dp) else CircleShape
            val mainPlayShape = if (isDuneTypography) CutCornerShape(20.dp) else CircleShape
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Auto
                    }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val activeShuffleColor = if (isDuneTypography) DunePoisonBlue else ZunePink
                    IconButton(
                        onClick = onToggleShuffle,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(sideBtnShape)
                            .background(
                                if (playbackState.shuffle) activeShuffleColor.copy(alpha = 0.22f) else Color.Transparent
                            )
                            .border(
                                width = if (playbackState.shuffle) 1.dp else 0.dp,
                                color = if (playbackState.shuffle) activeShuffleColor.copy(alpha = 0.75f) else Color.Transparent,
                                shape = sideBtnShape
                            )
                            .testTag("shuffle_toggle_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = if (playbackState.shuffle) "Shuffle On" else "Shuffle Off",
                            tint = if (playbackState.shuffle) activeShuffleColor else ZuneTextTertiary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = if (playbackState.shuffle) {
                            if (isDuneTypography) "SANDWALK" else "SHUFFLE"
                        } else {
                            "OFF"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = if (isDuneTypography) DuneTelemetryFontFamily else null,
                        fontSize = 8.sp,
                        fontWeight = if (playbackState.shuffle) FontWeight.Bold else FontWeight.Normal,
                        color = if (playbackState.shuffle) activeShuffleColor else ZuneTextTertiary,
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
                        tint = if (isDuneTypography) DuneErgSandstone else ZuneWhite,
                        modifier = Modifier.size(36.dp)
                    )
                }

                // Oversized Zune glowing circle or DuneAmp Chamfered Holtzman Core play/pause button
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(mainPlayShape)
                        .background(
                            if (isDuneTypography) {
                                Brush.linearGradient(listOf(DuneSpiceOrange, Color(0xFF8F330B)))
                            } else {
                                Brush.linearGradient(listOf(ZunePink, ZuneOrange))
                            }
                        )
                        .then(
                            if (isDuneTypography) {
                                Modifier.border(
                                    width = 1.5.dp,
                                    brush = Brush.linearGradient(listOf(DunePoisonBlue, DuneErgSandstone)),
                                    shape = mainPlayShape
                                )
                            } else {
                                Modifier
                            }
                        )
                        .zuneTilt(scaleDown = 0.91f, onClick = handleUnifiedTogglePlayPause)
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
                        tint = if (isDuneTypography) DuneErgSandstone else ZuneWhite,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val isRepeatActive = playbackState.repeatMode != RepeatMode.OFF
                    val activeRepeatColor = if (isDuneTypography) DunePoisonBlue else ZunePink
                    val repeatLabel = when (playbackState.repeatMode) {
                        RepeatMode.OFF -> "OFF"
                        RepeatMode.ALL -> "ALL"
                        RepeatMode.ONE -> "ONE"
                    }
                    IconButton(
                        onClick = onToggleRepeat,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(sideBtnShape)
                            .background(
                                if (isRepeatActive) activeRepeatColor.copy(alpha = 0.22f) else Color.Transparent
                            )
                            .border(
                                width = if (isRepeatActive) 1.dp else 0.dp,
                                color = if (isRepeatActive) activeRepeatColor.copy(alpha = 0.75f) else Color.Transparent,
                                shape = sideBtnShape
                            )
                            .testTag("repeat_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (playbackState.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            contentDescription = "Repeat $repeatLabel",
                            tint = if (isRepeatActive) activeRepeatColor else ZuneTextTertiary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = repeatLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = if (isDuneTypography) DuneTelemetryFontFamily else null,
                        fontSize = 8.sp,
                        fontWeight = if (isRepeatActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (isRepeatActive) activeRepeatColor else ZuneTextTertiary,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.testTag("repeat_state_label")
                    )
                }
            }

            // =========================================================================
            // 6B. EXCLUSIVE AUDIO PROCESSING GROUP (CENTERED DIRECTLY BELOW PLAY/PAUSE)
            // [PEQ] [Zune Effect] [Bit-Perfect] — only one can be active at a time
            // =========================================================================
            val isEffectiveBitPerfect = playbackState.isBitPerfectActive ||
                playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                NowPlayingAudioModeGroup(
                    isPeqEnabled = playbackSettings.parametricEq.enabled,
                    zuneEffectLevel = playbackSettings.zuneEffectLevel,
                    isBitPerfectActive = isEffectiveBitPerfect,
                    skinMode = playbackSettings.activeSkinMode,
                    onOpenPeq = { showGraphicalPeq = true },
                    onCycleZuneEffect = {
                        onUpdatePlaybackSettings(
                            playbackSettings.cycleActiveSpecialFilter(
                                disableAutoBitPerfect = playbackState.isUsbDacConnected
                            )
                        )
                    },
                    onToggleBitPerfect = {
                        onUpdatePlaybackSettings(
                            playbackSettings.withBitPerfectStreaming(
                                enabled = !isEffectiveBitPerfect,
                                disableAutoBitPerfectWhenOff = playbackState.isUsbDacConnected
                            )
                        )
                    },
                    vinylFilter = playbackSettings.vinylFilter,
                    onDoubleTapVinylShift = {
                        val updated = playbackSettings.toggleSpecialFilterFamily(
                            disableAutoBitPerfect = playbackState.isUsbDacConnected
                        )
                        onUpdatePlaybackSettings(updated)
                        if (updated.vinylFilter.enabled && currentMode == ZuneNowPlayingMode.BACKDROP) {
                            handleSelectMode(ZuneNowPlayingMode.COVER)
                        }
                    },
                    onLongPressSpecialFilterSettings = { showPlaybackSettings = true }
                )
            }

            // =========================================================================
            // 7. SINGLE COMPACT BOTTOM ROW: [ + PLAYLIST ]  [ ★ ★ ★ ★ ★ ]  [ ↓ OFFLINE ]
            //    Unified Favorites & Plex Ratings: 4★+ automatically marks track as Favorited
            // =========================================================================
            val effectiveTrackRating = when {
                track.userRating > 0f -> track.userRating
                track.isFavorite -> com.example.model.PlexRating.QUICK_FAVORITE_PLEX_RATING
                else -> com.example.model.PlexRating.UNRATED
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { showAddToPlaylistDialog = true },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("now_playing_add_to_playlist_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add to Playlist",
                        tint = ZuneCyan,
                        modifier = Modifier.size(23.dp)
                    )
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    com.example.ui.components.PlexStarRatingBar(
                        userRating = effectiveTrackRating,
                        onRate = { newRating -> onRateTrack(track, newRating) },
                        starSize = 24.dp,
                        starSpacing = 6.dp,
                        touchTargetSize = 48.dp,
                        favoriteColor = ZunePink,
                        compactSlider = true,
                        showNumericLabel = false,
                        testTagPrefix = "now_playing_plex_rating"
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
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("now_playing_download_button")
                ) {
                    if (isCurrentTrackDownloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = PlexGold,
                            strokeWidth = 2.dp
                        )
                    } else {
                        val isDuneOffline = playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS
                        Icon(
                            imageVector = if (isCurrentTrackDownloaded) Icons.Default.CheckCircle else Icons.Default.Download,
                            contentDescription = if (isCurrentTrackDownloaded) {
                                if (isDuneOffline) "Stillsuit Water Sealed Offline" else "Downloaded for Offline"
                            } else {
                                "Download Track for Offline"
                            },
                            tint = if (isCurrentTrackDownloaded) {
                                if (isDuneOffline) ZuneCyan else ZuneGreen
                            } else {
                                ZuneTextSecondary
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
        }

        // =========================================================================
        // 2B. MINIMALIST GLAMOROUS CAR MODE OVERLAY
        // =========================================================================
        AnimatedVisibility(
            visible = isCarModeActive,
            enter = fadeIn(tween(240)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize()
        ) {
            NowPlayingCarModeOverlay(
                track = track,
                playbackState = playbackState,
                playbackSettings = playbackSettings,
                animatedDominantColor = animatedDominantColor,
                animatedSecondaryColor = animatedSecondaryColor,
                animatedTertiaryGlow = animatedTertiaryGlow,
                preParsedSyncedLyrics = preParsedSyncedLyrics,
                onTogglePlayPause = onTogglePlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                onSeekTo = onSeekTo,
                onToggleFavorite = onToggleFavorite,
                onToggleShuffle = onToggleShuffle,
                onCycleDjMode = onCycleDjMode,
                onSelectQueueIndex = onSelectQueueIndex,
                onExitCarMode = { onToggleCarMode(false) }
            )
        }

        // =========================================================================
        // 8. SLIDE-UP INTERACTIVE QUEUE DRAWER (PORTRAIT MODE — SWIPE DOWN TO CLOSE)
        // =========================================================================
        AnimatedVisibility(
            visible = showQueue && !isDockLayout && !isCarModeActive,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.52f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showQueue = false }
                    .testTag("play_queue_backdrop_scrim")
            )
        }

        val queueListState = rememberLazyListState()
        var queueDismissDragPx by remember { mutableFloatStateOf(0f) }
        val animatedQueueDismissDragPx by animateFloatAsState(
            targetValue = queueDismissDragPx,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "play_queue_swipe_dismiss_offset"
        )
        LaunchedEffect(showQueue) {
            if (!showQueue) queueDismissDragPx = 0f
        }

        AnimatedVisibility(
            visible = showQueue && !isDockLayout && !isCarModeActive,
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
                    .graphicsLayer {
                        translationY = animatedQueueDismissDragPx
                    }
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .pointerInput(Unit) {
                        val slop = viewConfiguration.touchSlop.coerceAtLeast(16f)
                        val dismissThresholdPx = 68.dp.toPx()
                        val headerZonePx = 136.dp.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val inHeader = down.position.y <= headerZonePx
                            var totalDx = 0f
                            var totalDy = 0f
                            var draggingDown = false
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                    ?: break
                                if (!change.pressed) {
                                    if (draggingDown) {
                                        val shouldClose = queueDismissDragPx >= dismissThresholdPx
                                        queueDismissDragPx = 0f
                                        if (shouldClose) {
                                            showQueue = false
                                        }
                                    }
                                    break
                                }
                                val dx = change.position.x - change.previousPosition.x
                                val dy = change.position.y - change.previousPosition.y
                                totalDx += dx
                                totalDy += dy

                                val listAtTop = queueListState.firstVisibleItemIndex == 0 &&
                                    queueListState.firstVisibleItemScrollOffset == 0
                                if (!draggingDown && totalDy > slop && totalDy > abs(totalDx) * 1.25f && (inHeader || listAtTop)) {
                                    draggingDown = true
                                }
                                if (draggingDown) {
                                    change.consume()
                                    queueDismissDragPx = (totalDy - slop).coerceAtLeast(0f)
                                } else if (totalDy < -slop && !inHeader) {
                                    // User is scrolling up through the queue track list
                                    break
                                }
                            }
                            if (!draggingDown && queueDismissDragPx != 0f) {
                                queueDismissDragPx = 0f
                            }
                        }
                    }
                    .testTag("play_queue_drawer"),
                color = Color(0xFF14121A),
                tonalElevation = 16.dp,
                shadowElevation = 24.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    // Swipe-down drag handle pill
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(ZuneSurfaceVariant)
                        )
                    }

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
                            val bufferedAheadCount = remember(playbackState.queue, playbackState.queueIndex, playbackState.queueBufferStates) {
                                playbackState.queue
                                    .drop((playbackState.queueIndex + 1).coerceAtLeast(0))
                                    .take(5)
                                    .count { upcoming ->
                                        val key = upcoming.ratingKey.ifBlank { upcoming.id }
                                        val st = playbackState.queueBufferStates[key]
                                        st == TrackBufferVisualState.SURVIVAL_READY ||
                                            st == TrackBufferVisualState.HIGH_READY ||
                                            st == TrackBufferVisualState.ORIGINAL_OR_OFFLINE
                                    }
                            }
                            val baseQueueSubline = if ((playbackState.djMode != DjMode.OFF || playbackState.shuffle) &&
                                playbackState.smartShuffleSummary.isNotBlank()
                            ) {
                                buildString {
                                    append("${playbackState.queue.size} queued • ${playbackState.smartShuffleSummary}")
                                    if (playbackState.mixAutoRefillActive) {
                                        append(" • Auto-refill")
                                    }
                                }
                            } else {
                                "${playbackState.queue.size} tracks in line"
                            }
                            Text(
                                text = if (bufferedAheadCount > 0) {
                                    "$baseQueueSubline • $bufferedAheadCount buffered ahead"
                                } else {
                                    baseQueueSubline
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (playbackState.djMode != DjMode.OFF) ZuneCyan
                                else if (playbackState.shuffle && playbackState.smartShuffle) PlexGold
                                else ZuneTextTertiary,
                                maxLines = 2,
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

                        val isQueueSonicEnabled = sonicCapabilityState.isGuestDjEnabled
                        val isQueueDjActive = isQueueSonicEnabled && playbackState.djMode != DjMode.OFF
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
                                .alpha(if (isQueueSonicEnabled) 1f else 0.6f)
                                .clickable { showGuestDjSheet = true }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("guest_dj_mode_chip"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isQueueSonicEnabled) Icons.Default.AutoAwesome else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (isQueueDjActive) ZuneCyan else ZuneTextSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = when {
                                    !isQueueSonicEnabled -> "DJ OFF (NO SONIC)"
                                    isQueueDjActive -> playbackState.djMode.displayTitle(playbackSettings.activeSkinMode).uppercase()
                                    playbackSettings.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS -> "FREMEN DJ"
                                    else -> "GUEST DJ"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isQueueDjActive) ZuneCyan else ZuneTextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (playbackState.mixAutoRefillActive) {
                                "${stringResource(com.example.R.string.queue_reorder_hint)} • ${stringResource(com.example.R.string.queue_auto_refill_badge)}"
                            } else {
                                stringResource(com.example.R.string.queue_reorder_hint)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            fontSize = 10.sp
                        )

                        if (playbackState.djMode != DjMode.OFF || playbackState.shuffle) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(ZuneCyan.copy(alpha = 0.14f))
                                    .border(
                                        width = 0.5.dp,
                                        color = ZuneCyan.copy(alpha = 0.45f),
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .clickable { onRefreshMix() }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("queue_refresh_mix_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(com.example.R.string.queue_refresh_mix_cd),
                                    tint = ZuneCyan,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = stringResource(com.example.R.string.queue_refresh_mix),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneCyan,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    com.example.ui.components.ReorderablePlayQueueList(
                        queue = playbackState.queue,
                        activeIndex = playbackState.queueIndex,
                        queueBufferStates = playbackState.queueBufferStates,
                        onSelectQueueIndex = { idx ->
                            onSelectQueueIndex(idx)
                            showQueue = false
                        },
                        onMoveQueueItem = onMoveQueueItem,
                        onRemoveQueueItem = onRemoveQueueItem,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    )
                }
            }
        }

        if (showGuestDjSheet) {
            GuestDjModalSheet(
                activeDjMode = if (sonicCapabilityState.isGuestDjEnabled) playbackState.djMode else DjMode.OFF,
                sonicCapabilityState = sonicCapabilityState,
                skinMode = playbackSettings.activeSkinMode,
                onSelectDjMode = { selectedMode ->
                    if (selectedMode == DjMode.OFF || sonicCapabilityState.isGuestDjEnabled) {
                        showGuestDjSheet = false
                        onUpdatePlaybackSettings(playbackSettings.copy(djMode = selectedMode))
                    }
                },
                onRecheckSonicAnalysis = onRecheckSonicAnalysis,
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

        if (showRatingDialog) {
            com.example.ui.components.PlexRatingPickerDialog(
                title = track.title,
                subtitle = "${track.artist} • ${track.album}",
                currentRating = track.userRating,
                onRate = { newRating -> onRateTrack(track, newRating) },
                onDismiss = { showRatingDialog = false }
            )
        }

        if (playbackState.playbackErrorBanner.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xEE221118),
                border = androidx.compose.foundation.BorderStroke(1.dp, ZunePink.copy(alpha = 0.65f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 62.dp)
                    .fillMaxWidth()
                    .testTag("now_playing_error_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = playbackState.playbackErrorBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneWhite,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ZuneCyan.copy(alpha = 0.24f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isHealingServerRoute) { onHealServerRoute() }
                            .testTag("now_playing_error_heal_button")
                    ) {
                        Text(
                            text = if (isHealingServerRoute) {
                                stringResource(com.example.R.string.diagnostics_healing_route)
                            } else {
                                stringResource(com.example.R.string.diagnostics_heal_route)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneCyan,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White.copy(alpha = 0.12f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showPlaybackSettings = true }
                            .testTag("now_playing_error_open_log_button")
                    ) {
                        Text(
                            text = stringResource(com.example.R.string.diagnostics_open_log),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                    IconButton(
                        onClick = onDismissPlaybackError,
                        modifier = Modifier.testTag("now_playing_error_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(com.example.R.string.diagnostics_dismiss_cd),
                            tint = ZuneTextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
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
                playbackDiagnostics = playbackDiagnostics,
                isHealingServerRoute = isHealingServerRoute,
                onHealServerRoute = onHealServerRoute,
                onClearDiagnostics = onClearDiagnostics,
                savedDeviceAudioProfiles = savedDeviceAudioProfiles,
                onDeleteDeviceAudioProfile = onDeleteDeviceAudioProfile,
                onClearAllDeviceAudioProfiles = onClearAllDeviceAudioProfiles,
                onDismiss = { showPlaybackSettings = false }
            )
        }

        if (showGraphicalPeq) {
            GraphicalPeqModalSheet(
                config = playbackSettings.parametricEq,
                isBitPerfectActive = playbackState.isBitPerfectActive ||
                    playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected),
                skinMode = playbackSettings.activeSkinMode,
                visualizerBands = playbackState.visualizerBands,
                zuneEffectLevel = playbackSettings.zuneEffectLevel,
                onCycleZuneEffect = {
                    onUpdatePlaybackSettings(
                        playbackSettings.cycleZuneEffectLevel(
                            disableAutoBitPerfect = playbackState.isUsbDacConnected
                        )
                    )
                },
                onUpdateConfig = { updatedPeq ->
                    onUpdatePlaybackSettings(
                        playbackSettings.withParametricEq(
                            updatedPeq = updatedPeq,
                            disableAutoBitPerfect = playbackState.isUsbDacConnected
                        )
                    )
                },
                onDismiss = { showGraphicalPeq = false }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GuestDjModalSheet(
    activeDjMode: DjMode,
    sonicCapabilityState: com.example.model.PlexSonicCapabilityState,
    skinMode: com.example.model.AppSkinMode = com.example.model.AppSkinMode.ZUNE_CLASSIC,
    onSelectDjMode: (DjMode) -> Unit,
    onRecheckSonicAnalysis: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDuneSkin = skinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS
    val isSonicEnabled = sonicCapabilityState.isGuestDjEnabled
    val isSonicChecking = sonicCapabilityState.status == com.example.model.PlexSonicAnalysisStatus.CHECKING
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val dismissWithAnimation: () -> Unit = {
        coroutineScope.launch {
            try {
                sheetState.hide()
            } finally {
                onDismiss()
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = com.example.ui.theme.ZuneSurface,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ZuneSurfaceVariant)
            )
        }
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
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var dragAccumulator = 0f
                        detectVerticalDragGestures(
                            onDragStart = { dragAccumulator = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                if (dragAmount > 0f) dragAccumulator += dragAmount
                            },
                            onDragEnd = {
                                if (dragAccumulator >= 56.dp.toPx()) {
                                    dismissWithAnimation()
                                }
                                dragAccumulator = 0f
                            },
                            onDragCancel = { dragAccumulator = 0f }
                        )
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSonicEnabled) ZuneCyan.copy(alpha = 0.18f) else ZuneSurfaceHighlight
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSonicEnabled) Icons.Default.AutoAwesome else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (isSonicEnabled) ZuneCyan else ZuneTextSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = if (isDuneSkin) "fremen acoustic navigator" else "guest dj",
                            style = MaterialTheme.typography.headlineSmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = stringResource(com.example.R.string.guest_dj_sheet_subtitle),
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

            Spacer(modifier = Modifier.height(12.dp))

            if (!isSonicEnabled) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSonicChecking) {
                        ZuneCyan.copy(alpha = 0.10f)
                    } else {
                        ZunePink.copy(alpha = 0.12f)
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = if (isSonicChecking) {
                            ZuneCyan.copy(alpha = 0.35f)
                        } else {
                            ZunePink.copy(alpha = 0.45f)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("guest_dj_sonic_disabled_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isSonicChecking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = ZuneCyan
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = stringResource(com.example.R.string.guest_dj_disabled_lock_cd),
                                    tint = ZunePink,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = if (isSonicChecking) {
                                    stringResource(com.example.R.string.guest_dj_sonic_checking_title)
                                } else {
                                    stringResource(com.example.R.string.guest_dj_sonic_disabled_title)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isSonicChecking) ZuneCyan else ZuneWhite,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = sonicCapabilityState.detailMessage.ifBlank {
                                if (isSonicChecking) {
                                    stringResource(com.example.R.string.guest_dj_sonic_checking_desc)
                                } else {
                                    stringResource(com.example.R.string.guest_dj_sonic_disabled_default_desc)
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )
                        if (!isSonicChecking) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = onRecheckSonicAnalysis,
                                    modifier = Modifier.testTag("guest_dj_recheck_sonic_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = null,
                                        tint = ZuneCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(com.example.R.string.guest_dj_recheck_server),
                                        color = ZuneCyan,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guest_dj_options_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DjMode.entries) { mode ->
                    val isOptionEnabled = mode == DjMode.OFF || isSonicEnabled
                    val isSelected = activeDjMode == mode && isOptionEnabled
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .alpha(if (isOptionEnabled) 1f else 0.42f)
                            .background(
                                if (isSelected) ZuneCyan.copy(alpha = 0.16f) else ZuneSurfaceVariant.copy(alpha = 0.65f)
                            )
                            .border(
                                width = 1.dp,
                                color = if (isSelected) ZuneCyan else Color.White.copy(alpha = 0.06f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable(enabled = isOptionEnabled) { onSelectDjMode(mode) }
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
                                    text = mode.displayTitle(skinMode),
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
                                            text = mode.displayShortLabel(skinMode),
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
                                text = mode.displaySubtitle(skinMode),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) ZuneTextPrimary else ZuneTextSecondary,
                                fontSize = 11.sp
                            )
                        }

                        if (!isOptionEnabled) {
                            Spacer(modifier = Modifier.width(10.dp))
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = stringResource(com.example.R.string.guest_dj_disabled_lock_cd),
                                tint = ZuneTextTertiary,
                                modifier = Modifier.size(16.dp)
                            )
                        } else if (isSelected) {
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

@Composable
private fun QueueBufferStatusDot(
    state: TrackBufferVisualState,
    modifier: Modifier = Modifier
) {
    val survivalAmber = Color(0xFFFFB347)
    val description = when (state) {
        TrackBufferVisualState.ORIGINAL_OR_OFFLINE -> "Buffered at original quality"
        TrackBufferVisualState.HIGH_READY -> "Buffered at high adaptive quality"
        TrackBufferVisualState.SURVIVAL_READY -> "Survival buffer ready"
        TrackBufferVisualState.BUFFERING -> "Buffering track in background"
        TrackBufferVisualState.NONE -> "Not buffered"
    }

    when (state) {
        TrackBufferVisualState.NONE -> {
            Spacer(
                modifier = modifier
                    .size(6.dp)
                    .semantics { contentDescription = description }
            )
        }
        TrackBufferVisualState.BUFFERING -> {
            val infiniteTransition = rememberInfiniteTransition(label = "queueBufferPulse")
            val pulseAlpha by infiniteTransition.animateFloat(
                initialValue = 0.28f,
                targetValue = 0.95f,
                animationSpec = infiniteRepeatable(
                    animation = tween(720, easing = FastOutSlowInEasing),
                    repeatMode = AnimRepeatMode.Reverse
                ),
                label = "queueBufferPulseAlpha"
            )
            Box(
                modifier = modifier
                    .size(7.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .border(width = 1.4.dp, color = PlexGold, shape = CircleShape)
                    .semantics { contentDescription = description }
            )
        }
        TrackBufferVisualState.SURVIVAL_READY,
        TrackBufferVisualState.HIGH_READY,
        TrackBufferVisualState.ORIGINAL_OR_OFFLINE -> {
            val dotColor = when (state) {
                TrackBufferVisualState.ORIGINAL_OR_OFFLINE -> ZuneGreen
                TrackBufferVisualState.HIGH_READY -> ZuneCyan
                else -> survivalAmber
            }
            Box(
                modifier = modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = 0.9f))
                    .semantics { contentDescription = description }
            )
        }
    }
}

