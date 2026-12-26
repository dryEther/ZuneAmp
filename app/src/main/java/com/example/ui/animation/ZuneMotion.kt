package com.example.ui.animation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.model.Album
import com.example.model.Artist
import com.example.model.AtmosphereType
import com.example.model.PivotSection
import com.example.model.PlaybackSettings
import com.example.model.Track
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * Represents the hierarchical screen navigation destinations in the Zune UI beyond the horizontal Pivot.
 */
sealed class ZuneScreenDestination(
    val depth: Int,
    val screenKey: String
) {
    data object PivotHub : ZuneScreenDestination(depth = 0, screenKey = "pivot_hub")

    data class ArtistDetail(val artist: Artist) : ZuneScreenDestination(
        depth = 1,
        screenKey = "artist:${artist.id}"
    )

    data class AlbumDetail(val album: Album) : ZuneScreenDestination(
        depth = 2,
        screenKey = "album:${album.id}"
    )

    data class NowPlaying(val track: Track) : ZuneScreenDestination(
        depth = 3,
        screenKey = "now_playing"
    )
}

/**
 * Classifies the directional vector of a Zune screen navigation transition.
 */
enum class ZuneNavigationDirection {
    /** Drilling deeper into the hierarchy (e.g., Pivot -> Artist, Pivot -> Album, Artist -> Album) */
    FORWARD,
    /** Returning up the hierarchy (e.g., Album -> Artist, Album -> Pivot, Artist -> Pivot) */
    BACKWARD,
    /** Expanding the full-screen Now Playing experience */
    EXPAND_NOW_PLAYING,
    /** Collapsing Now Playing back to the underlying browse or detail screen */
    COLLAPSE_NOW_PLAYING,
    /** Switching laterally between sibling detail items at the same depth */
    CROSS_LATERAL
}

/**
 * Deterministic slide-in and slide-out offset and scale specification for Zune screen transitions.
 */
data class ZuneSlideOffsetSpec(
    val direction: ZuneNavigationDirection,
    val enterOffsetX: Int,
    val exitOffsetX: Int,
    val enterOffsetY: Int,
    val exitOffsetY: Int,
    val enterInitialScale: Float,
    val exitTargetScale: Float,
    val targetZIndex: Float
)

/**
 * Resolves the active [ZuneScreenDestination] from current navigation and playback state.
 */
fun resolveZuneScreenDestination(
    isNowPlayingExpanded: Boolean,
    currentTrack: Track?,
    selectedAlbum: Album?,
    selectedArtist: Artist?
): ZuneScreenDestination {
    return when {
        isNowPlayingExpanded && currentTrack != null -> ZuneScreenDestination.NowPlaying(currentTrack)
        selectedAlbum != null -> ZuneScreenDestination.AlbumDetail(selectedAlbum)
        selectedArtist != null -> ZuneScreenDestination.ArtistDetail(selectedArtist)
        else -> ZuneScreenDestination.PivotHub
    }
}

/**
 * Determines the [ZuneNavigationDirection] between two [ZuneScreenDestination] states.
 */
fun resolveZuneNavigationDirection(
    initial: ZuneScreenDestination,
    target: ZuneScreenDestination
): ZuneNavigationDirection {
    return when {
        target is ZuneScreenDestination.NowPlaying && initial !is ZuneScreenDestination.NowPlaying ->
            ZuneNavigationDirection.EXPAND_NOW_PLAYING
        initial is ZuneScreenDestination.NowPlaying && target !is ZuneScreenDestination.NowPlaying ->
            ZuneNavigationDirection.COLLAPSE_NOW_PLAYING
        target.depth > initial.depth ->
            ZuneNavigationDirection.FORWARD
        target.depth < initial.depth ->
            ZuneNavigationDirection.BACKWARD
        else ->
            ZuneNavigationDirection.CROSS_LATERAL
    }
}

/**
 * Computes the subtle Zune horizontal/vertical slide-in and slide-out pixel offsets,
 * depth scale factors, and z-index ordering for a given screen transition.
 */
fun computeZuneSlideOffsets(
    initial: ZuneScreenDestination,
    target: ZuneScreenDestination,
    fullWidth: Int,
    fullHeight: Int
): ZuneSlideOffsetSpec {
    val direction = resolveZuneNavigationDirection(initial, target)
    val safeW = fullWidth.coerceAtLeast(1)
    val safeH = fullHeight.coerceAtLeast(1)

    return when (direction) {
        ZuneNavigationDirection.FORWARD -> ZuneSlideOffsetSpec(
            direction = direction,
            enterOffsetX = (safeW * 0.22f).roundToInt(),
            exitOffsetX = -(safeW * 0.14f).roundToInt(),
            enterOffsetY = 0,
            exitOffsetY = 0,
            enterInitialScale = 0.97f,
            exitTargetScale = 0.96f,
            targetZIndex = target.depth.toFloat()
        )
        ZuneNavigationDirection.BACKWARD -> ZuneSlideOffsetSpec(
            direction = direction,
            enterOffsetX = -(safeW * 0.16f).roundToInt(),
            exitOffsetX = (safeW * 0.24f).roundToInt(),
            enterOffsetY = 0,
            exitOffsetY = 0,
            enterInitialScale = 0.96f,
            exitTargetScale = 0.97f,
            targetZIndex = target.depth.toFloat()
        )
        ZuneNavigationDirection.EXPAND_NOW_PLAYING -> ZuneSlideOffsetSpec(
            direction = direction,
            enterOffsetX = (safeW * 0.06f).roundToInt(),
            exitOffsetX = -(safeW * 0.06f).roundToInt(),
            enterOffsetY = (safeH * 0.16f).roundToInt(),
            exitOffsetY = -(safeH * 0.05f).roundToInt(),
            enterInitialScale = 0.96f,
            exitTargetScale = 0.96f,
            targetZIndex = 3f
        )
        ZuneNavigationDirection.COLLAPSE_NOW_PLAYING -> ZuneSlideOffsetSpec(
            direction = direction,
            enterOffsetX = -(safeW * 0.06f).roundToInt(),
            exitOffsetX = (safeW * 0.06f).roundToInt(),
            enterOffsetY = -(safeH * 0.05f).roundToInt(),
            exitOffsetY = (safeH * 0.16f).roundToInt(),
            enterInitialScale = 0.96f,
            exitTargetScale = 0.96f,
            targetZIndex = target.depth.toFloat()
        )
        ZuneNavigationDirection.CROSS_LATERAL -> ZuneSlideOffsetSpec(
            direction = direction,
            enterOffsetX = (safeW * 0.18f).roundToInt(),
            exitOffsetX = -(safeW * 0.14f).roundToInt(),
            enterOffsetY = 0,
            exitOffsetY = 0,
            enterInitialScale = 0.98f,
            exitTargetScale = 0.98f,
            targetZIndex = target.depth.toFloat()
        )
    }
}

/**
 * Fluid, high-performance Zune screen navigation transition (`ContentTransform`):
 * Combines subtle directional horizontal/vertical slide-in and slide-out springs with
 * slight depth scaling and fast luminance fades to emulate the Zune HD / Metro UI feel
 * across all hierarchy drill-downs, back navigation, and Now Playing transitions.
 */
fun zuneScreenNavigationTransition(
    scope: AnimatedContentTransitionScope<ZuneScreenDestination>
): ContentTransform {
    val initial = scope.initialState
    val target = scope.targetState
    val direction = resolveZuneNavigationDirection(initial, target)

    val slideSpringInt = spring<IntOffset>(
        dampingRatio = 0.88f,
        stiffness = Spring.StiffnessMedium
    )
    val scaleSpringFloat = spring<Float>(
        dampingRatio = 0.88f,
        stiffness = Spring.StiffnessMedium
    )

    val enterTransition = when (direction) {
        ZuneNavigationDirection.EXPAND_NOW_PLAYING,
        ZuneNavigationDirection.COLLAPSE_NOW_PLAYING -> {
            slideInVertically(
                animationSpec = slideSpringInt,
                initialOffsetY = { fullH ->
                    computeZuneSlideOffsets(initial, target, 1000, fullH).enterOffsetY
                }
            ) + scaleIn(
                initialScale = 0.96f,
                animationSpec = scaleSpringFloat
            ) + fadeIn(
                animationSpec = tween(durationMillis = 190, easing = LinearOutSlowInEasing)
            )
        }
        else -> {
            slideInHorizontally(
                animationSpec = slideSpringInt,
                initialOffsetX = { fullW ->
                    computeZuneSlideOffsets(initial, target, fullW, 1000).enterOffsetX
                }
            ) + scaleIn(
                initialScale = if (direction == ZuneNavigationDirection.BACKWARD) 0.96f else 0.97f,
                animationSpec = scaleSpringFloat
            ) + fadeIn(
                animationSpec = tween(durationMillis = 185, easing = LinearOutSlowInEasing)
            )
        }
    }

    val exitTransition = when (direction) {
        ZuneNavigationDirection.EXPAND_NOW_PLAYING,
        ZuneNavigationDirection.COLLAPSE_NOW_PLAYING -> {
            slideOutVertically(
                animationSpec = slideSpringInt,
                targetOffsetY = { fullH ->
                    computeZuneSlideOffsets(initial, target, 1000, fullH).exitOffsetY
                }
            ) + scaleOut(
                targetScale = 0.96f,
                animationSpec = scaleSpringFloat
            ) + fadeOut(
                animationSpec = tween(durationMillis = 155, easing = FastOutLinearInEasing)
            )
        }
        else -> {
            slideOutHorizontally(
                animationSpec = slideSpringInt,
                targetOffsetX = { fullW ->
                    computeZuneSlideOffsets(initial, target, fullW, 1000).exitOffsetX
                }
            ) + scaleOut(
                targetScale = if (direction == ZuneNavigationDirection.BACKWARD) 0.97f else 0.96f,
                animationSpec = scaleSpringFloat
            ) + fadeOut(
                animationSpec = tween(durationMillis = 150, easing = FastOutLinearInEasing)
            )
        }
    }

    val zIndex = when (direction) {
        ZuneNavigationDirection.BACKWARD -> initial.depth.toFloat() - 0.5f
        ZuneNavigationDirection.COLLAPSE_NOW_PLAYING -> 0.5f
        else -> target.depth.toFloat() + 1f
    }

    return ContentTransform(
        targetContentEnter = enterTransition,
        initialContentExit = exitTransition,
        targetContentZIndex = zIndex,
        sizeTransform = SizeTransform(clip = false)
    )
}

/**
 * Subtle Zune horizontal slide-in and slide-out transition for sub-screen blades,
 * Now Playing experience modes (Backdrop / Cover / Lyrics), Settings sub-categories,
 * and Universal Search results.
 */
fun zuneSubScreenSlideTransition(
    isForward: Boolean = true,
    enterSlideFraction: Float = 0.16f,
    exitSlideFraction: Float = 0.12f
): ContentTransform {
    val slideSpring = spring<IntOffset>(
        dampingRatio = 0.86f,
        stiffness = Spring.StiffnessMedium
    )
    val enter = slideInHorizontally(
        animationSpec = slideSpring,
        initialOffsetX = { fullWidth ->
            val offset = (fullWidth * enterSlideFraction).roundToInt()
            if (isForward) offset else -offset
        }
    ) + fadeIn(
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
    ) + scaleIn(
        initialScale = 0.98f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMedium)
    )

    val exit = slideOutHorizontally(
        animationSpec = slideSpring,
        targetOffsetX = { fullWidth ->
            val offset = (fullWidth * exitSlideFraction).roundToInt()
            if (isForward) -offset else offset
        }
    ) + fadeOut(
        animationSpec = tween(durationMillis = 150, easing = FastOutLinearInEasing)
    ) + scaleOut(
        targetScale = 0.98f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMedium)
    )

    return ContentTransform(
        targetContentEnter = enter,
        initialContentExit = exit,
        targetContentZIndex = 0f,
        sizeTransform = SizeTransform(clip = false)
    )
}

/**
 * Crisp Zune kinetic slide-in / slide-out transition when advancing or changing tracks.
 */
fun zuneTrackChangeSlideTransition(isForward: Boolean = true): ContentTransform {
    val enter = slideInHorizontally(
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium),
        initialOffsetX = { fullWidth ->
            val delta = (fullWidth * 0.14f).roundToInt()
            if (isForward) delta else -delta
        }
    ) + fadeIn(animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing))

    val exit = slideOutHorizontally(
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium),
        targetOffsetX = { fullWidth ->
            val delta = (fullWidth * 0.10f).roundToInt()
            if (isForward) -delta else delta
        }
    ) + fadeOut(animationSpec = tween(durationMillis = 140, easing = FastOutLinearInEasing))

    return ContentTransform(
        targetContentEnter = enter,
        initialContentExit = exit,
        targetContentZIndex = 0f,
        sizeTransform = SizeTransform(clip = false)
    )
}

/**
 * Staggered horizontal slide-in modifier for child sections inside Zune detail screens,
 * creating the signature cascaded velocity feel when a screen enters.
 */
fun Modifier.zuneCascadedSlideIn(
    delayMs: Int = 0,
    initialOffsetDp: Float = 20f
): Modifier = composed {
    var visible by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (delayMs > 0) kotlinx.coroutines.delay(delayMs.toLong())
        visible = true
    }

    val animatedOffsetDp by animateFloatAsState(
        targetValue = if (visible) 0f else initialOffsetDp,
        animationSpec = spring(
            dampingRatio = 0.84f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "zune_cascaded_slide_offset"
    )

    val animatedAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "zune_cascaded_slide_alpha"
    )

    this.graphicsLayer {
        this.translationX = animatedOffsetDp * density
        this.alpha = animatedAlpha
    }
}

/**
 * The Iconic Windows Phone / Zune "Tilt Effect":
 * Depresses in 3D perspective towards the touch center with realistic camera distance,
 * snappy spring snap-back, and subtle down-scaling on press.
 */
fun Modifier.zuneTilt(
    scaleDown: Float = 0.95f,
    maxTiltDegrees: Float = 7f,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null
): Modifier = composed {
    var isPressed by remember { mutableStateOf(false) }
    var tiltX by remember { mutableFloatStateOf(0f) }
    var tiltY by remember { mutableFloatStateOf(0f) }
    val currentOnClick by androidx.compose.runtime.rememberUpdatedState(onClick)
    val currentOnLongClick by androidx.compose.runtime.rememberUpdatedState(onLongClick)
    val haptic = LocalHapticFeedback.current

    val animatedScale by animateFloatAsState(
        targetValue = if (isPressed) scaleDown else 1f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "zune_tilt_scale"
    )

    val animatedTiltX by animateFloatAsState(
        targetValue = if (isPressed) tiltX else 0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
        label = "zune_tilt_x"
    )

    val animatedTiltY by animateFloatAsState(
        targetValue = if (isPressed) tiltY else 0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
        label = "zune_tilt_y"
    )

    this
        .graphicsLayer {
            this.scaleX = animatedScale
            this.scaleY = animatedScale
            this.rotationX = animatedTiltX
            this.rotationY = animatedTiltY
            this.cameraDistance = 16f * density
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val width = size.width.toFloat()
                val height = size.height.toFloat()

                if (width > 0 && height > 0) {
                    val normalizedX = ((down.position.x / width) - 0.5f) * 2f // -1f to 1f
                    val normalizedY = ((down.position.y / height) - 0.5f) * 2f // -1f to 1f
                    tiltY = normalizedX * maxTiltDegrees
                    tiltX = -normalizedY * maxTiltDegrees
                }
                isPressed = true

                val longClickHandler = currentOnLongClick
                if (longClickHandler != null) {
                    var triggeredLongClick = false
                    val up = try {
                        withTimeout(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation()
                        }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        triggeredLongClick = true
                        isPressed = false
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        longClickHandler.invoke()
                        waitForUpOrCancellation()?.consume()
                        null
                    }
                    isPressed = false
                    if (!triggeredLongClick && up != null && !up.isConsumed) {
                        currentOnClick?.invoke()
                    }
                } else {
                    val up = waitForUpOrCancellation()
                    isPressed = false
                    if (up != null && !up.isConsumed) {
                        currentOnClick?.invoke()
                    }
                }
            }
        }
}

/**
 * Windows Mobile / Zune directional pivot sliding transition:
 * Moves with momentum based on whether the target section is to the left or right,
 * with cascaded velocity and fading.
 */
fun zunePivotTransition(
    scope: AnimatedContentTransitionScope<PivotSection>
): ContentTransform {
    val initial = scope.initialState
    val target = scope.targetState
    val isForward = target.ordinal >= initial.ordinal

    val enterSlide = slideInHorizontally(
        initialOffsetX = { fullWidth -> if (isForward) (fullWidth * 0.45f).roundToInt() else -(fullWidth * 0.45f).roundToInt() },
        animationSpec = spring(
            dampingRatio = 0.82f,
            stiffness = Spring.StiffnessMediumLow
        )
    ) + fadeIn(
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
    )

    val exitSlide = slideOutHorizontally(
        targetOffsetX = { fullWidth -> if (isForward) -(fullWidth * 0.35f).roundToInt() else (fullWidth * 0.35f).roundToInt() },
        animationSpec = spring(
            dampingRatio = 0.85f,
            stiffness = Spring.StiffnessMediumLow
        )
    ) + fadeOut(
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
    )

    return enterSlide togetherWith exitSlide
}

/**
 * Windows Phone Turnstile Entry Transition (3D swivel + slide from right)
 */
fun Modifier.zuneTurnstileIn(delayMs: Int = 0): Modifier = composed {
    var visible by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (delayMs > 0) kotlinx.coroutines.delay(delayMs.toLong())
        visible = true
    }

    val animatedRotation by animateFloatAsState(
        targetValue = if (visible) 0f else -14f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "turnstile_rot"
    )

    val animatedOffset by animateFloatAsState(
        targetValue = if (visible) 0f else 36f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "turnstile_offset"
    )

    val animatedAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "turnstile_alpha"
    )

    this.graphicsLayer {
        this.rotationY = animatedRotation
        this.translationX = animatedOffset
        this.alpha = animatedAlpha
        this.cameraDistance = 16f * density
    }
}

/**
 * Authentic Zune "Now Playing" Ken Burns cinematic drifting motion:
 * Slowly scales and pans the artist backdrop like the legendary Zune Desktop player.
 */
fun Modifier.zuneKenBurns(): Modifier = this.graphicsLayer {
    // Static overscan framing allows the full-screen Gaussian-blurred artist backdrop
    // RenderNode to be cached once in GPU VRAM instead of re-blurring at 60/120Hz.
    this.scaleX = 1.08f
    this.scaleY = 1.08f
}

/**
 * Dynamically computes and animates the Gaussian blur radius (in dp) for artist backdrops
 * based on the ambient [playbackSettings], [isTransitioning] state, and [modeBlurBonusDp].
 * Uses discrete target states rather than a 60Hz infinite loop so the hardware RenderEffect
 * blur shader is not recreated on every frame.
 */
@Composable
fun rememberAtmosphereBackdropBlurDp(
    playbackSettings: PlaybackSettings,
    isTransitioning: Boolean = false,
    modeBlurBonusDp: Float = 0f
): State<Float> {
    val rawTargetBlurDp = remember(
        playbackSettings.dynamicBackdropBlurEnabled,
        playbackSettings.selectedAtmosphere,
        playbackSettings.atmosphereVolume,
        playbackSettings.backdropBlurScale,
        playbackSettings.crossfadeEnabled,
        isTransitioning,
        modeBlurBonusDp
    ) {
        playbackSettings.computeTargetBackdropBlurDp(
            isTransitioning = isTransitioning,
            modeBlurBonusDp = modeBlurBonusDp,
            wavePhase = if (isTransitioning) 0.65f else 0f
        ).roundToInt().toFloat()
    }

    return animateFloatAsState(
        targetValue = rawTargetBlurDp,
        animationSpec = tween(
            durationMillis = if (isTransitioning) 260 else 360,
            easing = FastOutSlowInEasing
        ),
        label = "animated_backdrop_blur_dp"
    )
}

/**
 * Represents the smoothly animated subtle blur and ambient crossfade state for the Now Playing
 * player background.
 */
@Immutable
data class AnimatedPlayerBackdropBlurState(
    val primaryBlurDp: Float,
    val ambientOverlayBlurDp: Float,
    val ambientOverlayAlpha: Float,
    val ambientScale: Float,
    val orbBreathProgress: Float
)

/**
 * Computes a subtle, breathing Gaussian blur radius (in dp) for the player background driven by
 * [playbackSettings], presentation [modeBaseBlurDp], normalized [breathProgress] (`0f..1f`), and
 * [isTransitioning] state.
 */
fun computeSubtleAnimatedPlayerBlurDp(
    playbackSettings: PlaybackSettings,
    modeBaseBlurDp: Float,
    breathProgress: Float,
    isTransitioning: Boolean = false
): Float {
    val clampedBreath = breathProgress.coerceIn(0f, 1f)
    if (!playbackSettings.dynamicBackdropBlurEnabled) {
        return modeBaseBlurDp.coerceIn(0f, 36f)
    }
    val wavePhase = (clampedBreath * 2f) - 1f
    val scale = playbackSettings.backdropBlurScale.coerceIn(0.25f, 2.0f)
    val subtleBreathDelta = if (isTransitioning) {
        (wavePhase * 2.0f) + 3.5f
    } else {
        wavePhase * 2.0f
    }
    val atmosphereContribution = if (playbackSettings.selectedAtmosphere != AtmosphereType.NONE) {
        playbackSettings.computeTargetBackdropBlurDp(
            isTransitioning = isTransitioning,
            modeBlurBonusDp = 0f,
            wavePhase = wavePhase
        ) * 0.45f
    } else if (isTransitioning && playbackSettings.crossfadeEnabled) {
        2.5f * scale
    } else {
        0f
    }
    return (modeBaseBlurDp + (subtleBreathDelta * scale) + atmosphereContribution).coerceIn(0f, 36f)
}

/**
 * Produces a silky-smooth, subtle animated blur state for the Now Playing player background.
 * Animates an ambient secondary blurred layer's alpha and scale at frame rate while stepping the
 * base RenderEffect blur radius smoothly across subtle bounds so GPU blur shaders are never
 * thrashed every frame.
 */
@Composable
fun rememberAnimatedPlayerBackdropBlur(
    playbackSettings: PlaybackSettings,
    isPlaying: Boolean,
    isTransitioning: Boolean = false,
    modeBaseBlurDp: Float = 9f
): AnimatedPlayerBackdropBlurState {
    val breathProgress = when {
        !playbackSettings.dynamicBackdropBlurEnabled -> 0.5f
        isTransitioning -> 1f
        isPlaying -> 0.45f
        else -> 0.25f
    }

    val targetPrimaryBlurDp = remember(
        playbackSettings.dynamicBackdropBlurEnabled,
        playbackSettings.selectedAtmosphere,
        playbackSettings.atmosphereVolume,
        playbackSettings.backdropBlurScale,
        playbackSettings.crossfadeEnabled,
        isTransitioning,
        modeBaseBlurDp,
        (breathProgress * 4f).roundToInt()
    ) {
        computeSubtleAnimatedPlayerBlurDp(
            playbackSettings = playbackSettings,
            modeBaseBlurDp = modeBaseBlurDp,
            breathProgress = breathProgress,
            isTransitioning = isTransitioning
        ).roundToInt().toFloat()
    }

    val animatedPrimaryBlurDp by animateFloatAsState(
        targetValue = targetPrimaryBlurDp,
        animationSpec = tween(
            durationMillis = if (isTransitioning) 320 else 700,
            easing = FastOutSlowInEasing
        ),
        label = "player_primary_blur_dp"
    )

    val targetOverlayAlpha = if (playbackSettings.dynamicBackdropBlurEnabled) {
        val baseAlpha = 0.22f + (breathProgress * 0.20f)
        if (isTransitioning) (baseAlpha + 0.14f).coerceIn(0f, 0.65f) else baseAlpha
    } else {
        0f
    }

    val animatedOverlayAlpha by animateFloatAsState(
        targetValue = targetOverlayAlpha,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "player_ambient_overlay_alpha"
    )

    val ambientScale = if (playbackSettings.dynamicBackdropBlurEnabled) {
        1.06f + (breathProgress * 0.045f) + (if (isTransitioning) 0.02f else 0f)
    } else {
        1.06f
    }

    val overlayBlurDp = (animatedPrimaryBlurDp + 9f).coerceIn(10f, 36f)

    return AnimatedPlayerBackdropBlurState(
        primaryBlurDp = animatedPrimaryBlurDp,
        ambientOverlayBlurDp = overlayBlurDp,
        ambientOverlayAlpha = animatedOverlayAlpha,
        ambientScale = ambientScale,
        orbBreathProgress = breathProgress
    )
}

/**
 * Applies a hardware-accelerated Gaussian blur effect to artist backdrop images with automatic
 * subtle overscan scale compensation and quantized radius steps so blurred edges remain seamless
 * without rebuilding GPU RenderEffects on sub-pixel float steps.
 */
fun Modifier.zuneAtmosphereBackdropBlur(blurRadiusDp: Float): Modifier {
    val quantizedRadius = (((blurRadiusDp.coerceIn(0f, 24f) / 4f).roundToInt()) * 4).toFloat()
    if (quantizedRadius <= 0.5f) return this
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
        return this
    }
    return this.blur(
        radius = quantizedRadius.dp,
        edgeTreatment = BlurredEdgeTreatment.Rectangle
    )
}

/**
 * Custom Zune Pivot Snap Distance:
 * Mimics the iconic momentum-based scrolling of the original Zune HD & Windows Phone 7 Pivot interface.
 * Light flicks snap crisply to the immediate next or previous category, while high-velocity
 * inertial flicks glide across up to 2 categories before magnetic spring settling.
 */
class ZunePivotSnapDistance(
    private val maxPagesPerFlick: Int = 2,
    private val multiPageVelocityThreshold: Float = 2600f
) : PagerSnapDistance {
    override fun calculateTargetPage(
        startPage: Int,
        suggestedTargetPage: Int,
        velocity: Float,
        pageSize: Int,
        pageSpacing: Int
    ): Int {
        val rawDelta = suggestedTargetPage - startPage
        if (rawDelta == 0) return startPage

        val allowedSpan = if (velocity.absoluteValue >= multiPageVelocityThreshold) {
            maxPagesPerFlick
        } else {
            1
        }

        val clampedDelta = rawDelta.coerceIn(-allowedSpan, allowedSpan)
        return startPage + clampedDelta
    }
}

/**
 * Iconic Zune Momentum Snapping Scroll Behavior (`TargetedFlingBehavior`) for `HorizontalPager`:
 * - Uses low-friction exponential decay (`frictionMultiplier = 0.72f`) for effortless coasting.
 * - Uses a responsive, slightly underdamped magnetic spring (`dampingRatio = 0.80f`) to settle into
 *   the target category with the signature Zune kinetic cushion.
 * - Snaps at a responsive 22% positional threshold (`snapPositionalThreshold = 0.22f`).
 */
@Composable
fun rememberZunePivotFlingBehavior(
    pagerState: PagerState,
    maxPagesPerFlick: Int = 2
): TargetedFlingBehavior {
    val zuneSnapDistance = remember(maxPagesPerFlick) {
        ZunePivotSnapDistance(maxPagesPerFlick = maxPagesPerFlick)
    }

    return PagerDefaults.flingBehavior(
        state = pagerState,
        pagerSnapDistance = zuneSnapDistance,
        decayAnimationSpec = exponentialDecay(
            frictionMultiplier = 0.72f,
            absVelocityThreshold = 0.5f
        ),
        snapAnimationSpec = spring(
            dampingRatio = 0.86f,
            stiffness = Spring.StiffnessMedium
        ),
        snapPositionalThreshold = 0.18f
    )
}

/**
 * Zune Pivot Page Parallax & Momentum Transform:
 * Applies subtle 3D perspective tilt, depth scaling, and horizontal parallax lag
 * to each page inside the Pivot pager as the user scrolls or flings between categories.
 */
/**
 * Deterministic multi-plane Zune Pivot parallax transform metrics for a given [pageOffset]
 * (`(currentPage - page) + currentPageOffsetFraction`) and [viewportWidthPx].
 */
data class ZunePivotParallaxTransform(
    val pageOffset: Float,
    val contentTranslationXPx: Float,
    val headerParallaxRatio: Float,
    val backgroundWatermarkTranslationXPx: Float,
    val scale: Float,
    val alpha: Float,
    val rotationYDegrees: Float
)

/**
 * Computes the multi-layer Zune HD / Windows Phone 7 Pivot parallax transform for a page at [pageOffset]:
 * - Background watermark plane drifts at `0.20x` counter-parallax (`backgroundWatermarkTranslationXPx`).
 * - Panoramic header ribbon translates at `0.38x` speed (`headerParallaxRatio`).
 * - Page foreground container applies a non-overlapping differential parallax separation (`0.08x` peak
 *   at mid-swipe, returning strictly to `0f` at `pageOffset = 0` and `±1` so resting adjacent tabs
 *   never overlap the active tab), subtle 3D turnstile perspective yaw (`rotationYDegrees` up to `±4.0°`),
 *   subtle depth scale (`1.0f -> 0.955f`), and smooth luminance attenuation (`1.0f -> 0.70f`).
 */
fun computeZunePivotParallaxTransform(
    pageOffset: Float,
    viewportWidthPx: Float
): ZunePivotParallaxTransform {
    val safeWidth = viewportWidthPx.coerceAtLeast(1f)
    val clampedOffset = pageOffset.coerceIn(-1.5f, 1.5f)
    val absOffset = clampedOffset.absoluteValue.coerceIn(0f, 1f)
    // Smooth boundary envelope: 0f at rest (0f and ±1f), peaking at 0.5f mid-swipe so
    // off-screen adjacent tabs never protrude onto the active viewport.
    val swipeEnvelope = (1f - absOffset).coerceIn(0f, 1f)

    // Negative sign pushes exiting left pages (+offset) further left and entering right pages (-offset)
    // slightly further right, opening a clean Zune seam gap instead of overlapping neighboring tabs.
    val contentTranslationX = -clampedOffset * safeWidth * 0.08f * swipeEnvelope
    val backgroundTranslationX = -clampedOffset * safeWidth * 0.20f
    val scale = 1f - (absOffset * 0.045f)
    val alpha = (1f - (absOffset * 0.30f)).coerceIn(0.70f, 1f)
    val rotationY = (-clampedOffset * 4.0f * swipeEnvelope).coerceIn(-4.5f, 4.5f)

    return ZunePivotParallaxTransform(
        pageOffset = clampedOffset,
        contentTranslationXPx = contentTranslationX,
        headerParallaxRatio = 0.38f,
        backgroundWatermarkTranslationXPx = backgroundTranslationX,
        scale = scale,
        alpha = alpha,
        rotationYDegrees = rotationY
    )
}

/**
 * Legacy static CompositionLocal retained for compatibility. Prefer [LocalZunePivotPageOffsetProvider]
 * so reading live pager offsets happens strictly inside `graphicsLayer` with zero recomposition.
 */
val LocalZunePivotPageOffset = compositionLocalOf { 0f }

/**
 * Draw-phase lambda provider for the enclosing page's signed offset
 * (`(pagerState.currentPage - page) + pagerState.currentPageOffsetFraction`).
 * Because the lambda reference is stable across frames, child composables using [zuneParallaxLayer]
 * NEVER recompose during horizontal swipes — only GPU RenderNode translations update at 60–120fps.
 */
val LocalZunePivotPageOffsetProvider = staticCompositionLocalOf<() -> Float> { { 0f } }

/**
 * Provides the enclosing page index inside [ZuneSwipeablePivot] so registered horizontal content zones
 * are scoped to their specific Pivot tab.
 */
val LocalZunePivotPageIndex = compositionLocalOf { 0 }

/**
 * Computes the intra-page horizontal parallax displacement (in pixels) for an internal UI band
 * at [depthFactor] when its enclosing Pivot page is at [pageOffset]:
 * - Returns `0f` when stationary (`|pageOffset| < 0.001f`).
 * - During a horizontal tab transition, shifts layers proportionally to [depthFactor] so foreground
 *   carousels, mid-ground headers, and lead-in search/filter bars shear and settle with Zune momentum.
 */
fun computeIntraPageLayerParallaxPx(
    pageOffset: Float,
    maxParallaxPx: Float,
    depthFactor: Float
): Float {
    if (pageOffset.absoluteValue < 0.001f) return 0f
    val clamped = pageOffset.coerceIn(-1f, 1f)
    return -clamped * maxParallaxPx * depthFactor
}

/**
 * Applies staggered intra-page horizontal parallax to a child section inside a Zune Pivot screen.
 * Invokes [LocalZunePivotPageOffsetProvider] strictly inside the `graphicsLayer` draw-phase lambda
 * so swiping between tabs updates GPU RenderNode translations at 60/120fps with ZERO recomposition.
 */
fun Modifier.zuneParallaxLayer(
    depthFactor: Float = 0.65f,
    maxParallaxDp: Float = 38f
): Modifier = composed {
    val offsetProvider = LocalZunePivotPageOffsetProvider.current
    this.graphicsLayer {
        val pageOffset = offsetProvider()
        val maxPx = maxParallaxDp * density
        this.translationX = computeIntraPageLayerParallaxPx(
            pageOffset = pageOffset,
            maxParallaxPx = maxPx,
            depthFactor = depthFactor
        )
    }
}

/**
 * Zune Pivot Page Parallax & Momentum Transform:
 * Applies subtle 3D perspective turnstile yaw, depth scaling, luminance fade, and differential
 * horizontal parallax to each page inside the Pivot pager as the user scrolls or flings between categories.
 */
fun Modifier.zunePivotPageParallax(
    page: Int,
    pagerState: PagerState
): Modifier = this.graphicsLayer {
    val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
    val transform = computeZunePivotParallaxTransform(
        pageOffset = pageOffset,
        viewportWidthPx = size.width
    )

    this.transformOrigin = TransformOrigin(
        pivotFractionX = if (pageOffset < 0f) 0f else 1f,
        pivotFractionY = 0.45f
    )
    this.scaleX = transform.scale
    this.scaleY = transform.scale
    this.alpha = transform.alpha
    this.translationX = transform.contentTranslationXPx
    this.rotationY = transform.rotationYDegrees
    this.cameraDistance = 20f * density
}

/**
 * Directional axis classification for disambiguating horizontal Pivot tab swipes
 * from vertical media list scrolling.
 */
enum class ZuneSwipeAxisLock {
    UNDECIDED,
    HORIZONTAL,
    VERTICAL
}

/**
 * Classifies a pointer drag displacement `(dx, dy)` against [touchSlopPx] so that:
 * - Predominantly left/right swipes (`|dx| >= touchSlop * 0.72` and `|dx| > |dy| * 1.12`)
 *   lock to [ZuneSwipeAxisLock.HORIZONTAL] and change tabs even when a vertical media list is present.
 * - Predominantly up/down drags (`|dy| >= touchSlop * 0.72` and `|dy| >= |dx| * 0.90`)
 *   lock to [ZuneSwipeAxisLock.VERTICAL] and scroll the vertical media list (or trigger Pull-to-Refresh).
 */
fun classifyZuneGestureAxis(
    dx: Float,
    dy: Float,
    touchSlopPx: Float
): ZuneSwipeAxisLock {
    val absDx = dx.absoluteValue
    val absDy = dy.absoluteValue
    val threshold = (touchSlopPx * 0.72f).coerceAtLeast(6f)
    return when {
        absDx >= threshold && absDx > absDy * 1.12f -> ZuneSwipeAxisLock.HORIZONTAL
        absDy >= threshold && absDy >= absDx * 0.90f -> ZuneSwipeAxisLock.VERTICAL
        else -> ZuneSwipeAxisLock.UNDECIDED
    }
}

/**
 * Categorizes horizontally interactive child regions inside a Zune Pivot tab so the gesture
 * coordinator can intelligently distinguish between "horizontal swipe to see content" and
 * "horizontal swipe to switch tabs".
 */
enum class ZuneHorizontalContentKind {
    /** Horizontally scrollable media strip (`LazyRow` of albums, tracks, artists, or sonic mixes) */
    CAROUSEL,
    /** Horizontally scrollable filter/sort pill strip or suggestion chip bar (`Row.horizontalScroll`) */
    FILTER_STRIP,
    /** Embedded nested horizontal pager (e.g., `ZuneCollectionPivot`) */
    NESTED_PAGER,
    /** Continuous horizontal drag control (e.g., `Slider`, `ZuneRainbowColorBar`, quick pivot bar) */
    INTERACTIVE_CONTROL
}

/**
 * Resolved high-level intent for a touch gesture inside `ZuneSwipeablePivot`.
 */
enum class ZuneHorizontalGestureIntent {
    /** Movement is still within touch slop or awaiting boundary breakaway confirmation */
    UNDECIDED,
    /** Up/down gesture scrolling the vertical media catalog or triggering pull-to-refresh */
    VERTICAL_SCROLL,
    /** Horizontal swipe revealing content inside a child carousel, filter strip, or slider */
    CONTENT_HORIZONTAL_SCROLL,
    /** Horizontal swipe switching between main Zune Pivot navigation sections with parallax */
    PIVOT_TAB_SWITCH
}

/**
 * Represents a registered horizontally-interactive child region on a specific Pivot page.
 * - [canScrollBackward]: true when content exists to the left (revealed when the user swipes right, `dx > 0`).
 * - [canScrollForward]: true when content exists to the right (revealed when the user swipes left, `dx < 0`).
 */
data class ZuneHorizontalContentZone(
    val id: String,
    val pageIndex: Int,
    val boundsInRoot: Rect = Rect.Zero,
    val kind: ZuneHorizontalContentKind,
    val canScrollBackward: () -> Boolean,
    val canScrollForward: () -> Boolean,
    val boundsProvider: () -> Rect = { boundsInRoot }
)

/**
 * Coordinates registered horizontal content regions across Pivot pages so `zuneDirectionalPagerInterceptor`
 * can hit-test where a touch began and query whether the child container has scrollable content
 * in the direction of the user's horizontal swipe.
 */
class ZuneHorizontalContentRegistry {
    private val zones = LinkedHashMap<String, ZuneHorizontalContentZone>()
    private val activePointerZones = LinkedHashMap<Long, String>()

    fun registerOrUpdateZone(zone: ZuneHorizontalContentZone) {
        zones[zone.id] = zone
    }

    fun unregisterZone(id: String) {
        zones.remove(id)
        val stalePointers = activePointerZones.entries
            .filter { it.value == id }
            .map { it.key }
        stalePointers.forEach { activePointerZones.remove(it) }
    }

    fun markPointerDownInZone(pointerIdValue: Long, zoneId: String) {
        activePointerZones[pointerIdValue] = zoneId
    }

    fun clearPointerDownInZone(pointerIdValue: Long, zoneId: String) {
        if (activePointerZones[pointerIdValue] == zoneId) {
            activePointerZones.remove(pointerIdValue)
        }
    }

    /**
     * Returns the registered horizontal content zone on [activePageIndex] that directly received
     * Compose's native pointer-down hit-test for [pointerIdValue], immune to LazyColumn scroll or
     * graphicsLayer coordinate drift.
     */
    fun findTouchedZone(pointerIdValue: Long, activePageIndex: Int): ZuneHorizontalContentZone? {
        val zoneId = activePointerZones[pointerIdValue] ?: return null
        val zone = zones[zoneId] ?: return null
        return if (zone.pageIndex == activePageIndex) zone else null
    }

    fun clearAll() {
        zones.clear()
        activePointerZones.clear()
    }

    /**
     * Finds the deepest / most recently registered horizontal content zone on [activePageIndex]
     * whose live root bounds contain [rootPosition].
     */
    fun findZoneAt(rootPosition: Offset, activePageIndex: Int): ZuneHorizontalContentZone? {
        var matched: ZuneHorizontalContentZone? = null
        for (zone in zones.values) {
            if (zone.pageIndex == activePageIndex) {
                val liveBounds = zone.boundsProvider()
                if (!liveBounds.isEmpty && liveBounds.contains(rootPosition)) {
                    matched = zone
                }
            }
        }
        return matched
    }
}

val LocalZuneHorizontalContentRegistry = compositionLocalOf<ZuneHorizontalContentRegistry?> { null }

/**
 * Intelligent Zune gesture disambiguator that distinguishes between:
 * 1. **Horizontal Swipe to See Content (`CONTENT_HORIZONTAL_SCROLL`)**:
 *    - Touch starts inside an `INTERACTIVE_CONTROL` (e.g., Slider, Rainbow Color Bar) -> always `CONTENT_HORIZONTAL_SCROLL`.
 *    - Touch starts inside a `CAROUSEL`, `FILTER_STRIP`, or `NESTED_PAGER` AND that container can scroll
 *      in the direction of the swipe (`dx < 0` -> `canContentScrollForward`, `dx > 0` -> `canContentScrollBackward`) ->
 *      returns `CONTENT_HORIZONTAL_SCROLL` so the user smoothly scrolls through the carousel/strip items.
 *    - Once a gesture locks onto `CONTENT_HORIZONTAL_SCROLL` (`wasAlreadyScrollingContent = true`), it remains
 *      locked for the rest of that drag so flinging a carousel to its end stops cleanly at the boundary
 *      without accidentally switching Pivot tabs.
 * 2. **Horizontal Swipe to Switch Tabs (`PIVOT_TAB_SWITCH`)**:
 *    - Touch starts in the left/right screen edge bezel (`startXInViewport <= edgeBezelWidthPx` or
 *      `startXInViewport >= viewportWidthPx - edgeBezelWidthPx`) on a non-control area -> immediately switches tabs.
 *    - Touch starts outside any horizontal content zone (`hitZoneKind == null`, such as vertical song/artist/album lists,
 *      pinned tiles, headers, or empty space) -> immediately switches tabs with real-time Zune parallax.
 *    - Touch starts inside a horizontal strip whose items already fit completely on screen (`!canContentScrollBackward && !canContentScrollForward`) ->
 *      immediately switches tabs.
 *    - Touch starts inside a carousel/strip that is ALREADY at its boundary in the swipe direction (`!canScrollInSwipeDirection` at touch-down),
 *      and the user intentionally pulls past the boundary breakaway threshold (`|dx| >= touchSlopPx * 2.15f` and `|dx| > |dy| * 1.40f`) ->
 *      hands off to `PIVOT_TAB_SWITCH` so the user can still switch tabs from an edge-resting carousel.
 */
fun resolveZuneHorizontalGestureIntent(
    dx: Float,
    dy: Float,
    touchSlopPx: Float,
    startXInViewport: Float = 500f,
    viewportWidthPx: Float = 1080f,
    edgeBezelWidthPx: Float = 24f,
    hitZoneKind: ZuneHorizontalContentKind? = null,
    canContentScrollBackward: Boolean = false,
    canContentScrollForward: Boolean = false,
    wasAlreadyScrollingContent: Boolean = false
): ZuneHorizontalGestureIntent {
    if (wasAlreadyScrollingContent) {
        return ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL
    }

    val axis = classifyZuneGestureAxis(dx = dx, dy = dy, touchSlopPx = touchSlopPx)
    if (axis == ZuneSwipeAxisLock.UNDECIDED) {
        return ZuneHorizontalGestureIntent.UNDECIDED
    }
    if (axis == ZuneSwipeAxisLock.VERTICAL) {
        return ZuneHorizontalGestureIntent.VERTICAL_SCROLL
    }

    // Continuous interactive controls (sliders, color bars) always own horizontal drags
    if (hitZoneKind == ZuneHorizontalContentKind.INTERACTIVE_CONTROL) {
        return ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL
    }

    // Screen edge bezel priority: starting a swipe at the left or right screen edge always switches Pivot tabs
    val safeViewportW = viewportWidthPx.coerceAtLeast(1f)
    val effectiveBezel = edgeBezelWidthPx.coerceAtLeast(0f)
    val isEdgeBezelSwipe = safeViewportW > effectiveBezel * 3f &&
        (startXInViewport <= effectiveBezel || startXInViewport >= safeViewportW - effectiveBezel)
    if (isEdgeBezelSwipe) {
        return ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH
    }

    // Outside any horizontally-scrollable content strip -> horizontal swipe switches Pivot tabs
    if (hitZoneKind == null) {
        return ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH
    }

    // Inside a CAROUSEL, FILTER_STRIP, or NESTED_PAGER:
    // Finger moving LEFT (dx < 0) pulls content from the right (canContentScrollForward).
    // Finger moving RIGHT (dx > 0) pulls content from the left (canContentScrollBackward).
    val canScrollInSwipeDirection = if (dx < 0f) {
        canContentScrollForward
    } else {
        canContentScrollBackward
    }

    if (canScrollInSwipeDirection) {
        return ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL
    }

    // If the strip cannot scroll in EITHER direction (all items fit within viewport), switch tabs immediately
    if (!canContentScrollForward && !canContentScrollBackward) {
        return ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH
    }

    // The strip is scrollable overall, but is already resting at its boundary in the swipe direction:
    // Require an intentional boundary breakaway pull before switching Pivot tabs.
    val breakawayThresholdPx = (touchSlopPx * 2.15f).coerceAtLeast(28f)
    val absDx = dx.absoluteValue
    val absDy = dy.absoluteValue
    return if (absDx >= breakawayThresholdPx && absDx > absDy * 1.40f) {
        ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH
    } else {
        ZuneHorizontalGestureIntent.UNDECIDED
    }
}

/**
 * Registers a horizontally-interactive child region with [LocalZuneHorizontalContentRegistry]
 * so [zuneDirectionalPagerInterceptor] can distinguish between horizontal swipes meant to scroll
 * child content vs horizontal swipes meant to switch main Zune Pivot tabs.
 */
fun Modifier.zuneHorizontalContentRegion(
    id: String,
    kind: ZuneHorizontalContentKind,
    canScrollBackward: () -> Boolean,
    canScrollForward: () -> Boolean
): Modifier = composed {
    val registry = LocalZuneHorizontalContentRegistry.current
    val pageIndex = LocalZunePivotPageIndex.current
    val zoneKey = remember(pageIndex, id) { "p${pageIndex}_$id" }
    val latestCanBackward by androidx.compose.runtime.rememberUpdatedState(canScrollBackward)
    val latestCanForward by androidx.compose.runtime.rememberUpdatedState(canScrollForward)
    val coordinatesRef = remember(zoneKey) { arrayOfNulls<LayoutCoordinates>(1) }

    DisposableEffect(registry, zoneKey, pageIndex, kind) {
        if (registry != null) {
            registry.registerOrUpdateZone(
                ZuneHorizontalContentZone(
                    id = zoneKey,
                    pageIndex = pageIndex,
                    kind = kind,
                    canScrollBackward = { latestCanBackward() },
                    canScrollForward = { latestCanForward() },
                    boundsProvider = {
                        coordinatesRef[0]?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
                    }
                )
            )
        }
        onDispose {
            coordinatesRef[0] = null
            registry?.unregisterZone(zoneKey)
        }
    }

    this
        .onGloballyPositioned { coordinates ->
            coordinatesRef[0] = coordinates
            if (registry != null) {
                registry.registerOrUpdateZone(
                    ZuneHorizontalContentZone(
                        id = zoneKey,
                        pageIndex = pageIndex,
                        boundsInRoot = if (coordinates.isAttached) coordinates.boundsInRoot() else Rect.Zero,
                        kind = kind,
                        canScrollBackward = { latestCanBackward() },
                        canScrollForward = { latestCanForward() },
                        boundsProvider = {
                            coordinatesRef[0]?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
                        }
                    )
                )
            }
        }
        .pointerInput(registry, zoneKey) {
            if (registry == null) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                registry.markPointerDownInZone(down.id.value, zoneKey)
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                } finally {
                    registry.clearPointerDownInZone(down.id.value, zoneKey)
                }
            }
        }
}

/**
 * Convenience modifier for `LazyRow` media carousels inside a Zune Pivot tab.
 */
fun Modifier.zuneHorizontalCarousel(
    state: LazyListState,
    id: String
): Modifier = this.zuneHorizontalContentRegion(
    id = id,
    kind = ZuneHorizontalContentKind.CAROUSEL,
    canScrollBackward = { state.canScrollBackward },
    canScrollForward = { state.canScrollForward }
)

/**
 * Convenience modifier for horizontally scrollable `Row(Modifier.horizontalScroll(state))` filter/chip strips.
 */
fun Modifier.zuneHorizontalScrollStrip(
    state: ScrollState,
    id: String
): Modifier = this.zuneHorizontalContentRegion(
    id = id,
    kind = ZuneHorizontalContentKind.FILTER_STRIP,
    canScrollBackward = { state.canScrollBackward },
    canScrollForward = { state.canScrollForward }
)

/**
 * Convenience modifier for nested `HorizontalPager` components inside a Zune Pivot tab.
 */
fun Modifier.zuneHorizontalNestedPager(
    state: PagerState,
    id: String
): Modifier = this.zuneHorizontalContentRegion(
    id = id,
    kind = ZuneHorizontalContentKind.NESTED_PAGER,
    canScrollBackward = { state.canScrollBackward },
    canScrollForward = { state.canScrollForward }
)

/**
 * Convenience modifier for continuous horizontal drag controls (sliders, color bars, scrubbers)
 * that should always capture horizontal drag gestures without triggering Pivot tab switches.
 */
fun Modifier.zuneHorizontalControl(
    id: String
): Modifier = this.zuneHorizontalContentRegion(
    id = id,
    kind = ZuneHorizontalContentKind.INTERACTIVE_CONTROL,
    canScrollBackward = { true },
    canScrollForward = { true }
)

/**
 * Maps a continuous horizontal pointer displacement (`currentX - anchorX`) into a smooth,
 * invertible continuous page delta across all [pageCount] tabs:
 * - Short drags (`|norm| <= linearThreshold`) stay crisp 1:1 (or 1.45x on the header) so quick
 *   single-tab flicks feel natural and predictable.
 * - Longer continuous swipes smoothly accelerate via a C¹ quadratic curve so a single uninterrupted
 *   drag across ~80% of the screen width (~72% on the header) travels cleanly through ALL tabs
 *   (`music → ... → settings`) and reverses back along the exact same curve with zero drift.
 */
fun computeContinuousMultiTabPageOffset(
    displacementPx: Float,
    viewportWidthPx: Float,
    pageCount: Int,
    isHeaderScrub: Boolean = false
): Float {
    val safeWidth = viewportWidthPx.coerceAtLeast(1f)
    val maxTravelPages = (pageCount - 1).coerceAtLeast(1).toFloat()
    // Finger moving LEFT (displacementPx < 0) advances forward (+) through tabs;
    // Finger moving RIGHT (displacementPx > 0) glides backward (-) through tabs.
    val norm = -displacementPx / safeWidth
    val absNorm = norm.absoluteValue
    if (absNorm < 0.0001f) return 0f

    val linearThreshold = if (isHeaderScrub) 0.14f else 0.24f
    val fullSpanThreshold = if (isHeaderScrub) 0.72f else 0.80f
    val baseSlope = if (isHeaderScrub) 1.45f else 1.0f

    val magnitudePages = if (absNorm <= linearThreshold) {
        absNorm * baseSlope
    } else {
        val basePages = linearThreshold * baseSlope
        val spanWidth = (fullSpanThreshold - linearThreshold).coerceAtLeast(0.1f)
        val u = (absNorm - linearThreshold) / spanWidth
        val linearContinuation = baseSlope * spanWidth
        val remainingPages = (maxTravelPages - basePages).coerceAtLeast(linearContinuation)
        // C¹-smooth quadratic ramp: matches baseSlope exactly at u = 0 and reaches maxTravelPages at u = 1
        basePages + (linearContinuation * u) + ((remainingPages - linearContinuation) * u * u)
    }

    return norm.sign * magnitudePages.coerceAtMost(maxTravelPages)
}

/**
 * Resolves the final landing page when a user lifts their finger after either a quick 1-tab flick
 * or a continuous single-swipe multi-tab scrub across the Pivot header or main swipe area.
 */
fun resolveMultiTabScrubTargetPage(
    startPage: Int,
    currentContinuousPage: Float,
    totalDxPx: Float,
    effectiveDxPx: Float,
    velocityXPxPerSec: Float,
    viewportWidthPx: Float,
    pageCount: Int,
    isHeaderScrub: Boolean = false,
    wasMultiTabScrubbing: Boolean = false
): Int {
    val safePageCount = pageCount.coerceAtLeast(1)
    val maxIndex = safePageCount - 1
    val clampedContinuous = currentContinuousPage.coerceIn(0f, maxIndex.toFloat())
    val safeWidth = viewportWidthPx.coerceAtLeast(1f)
    val traveledPages = (clampedContinuous - startPage.toFloat()).absoluteValue

    // If the user scrubbed continuously across tabs, land directly on the tab beneath their thumb
    // (with only a subtle velocity nudge if still gliding quickly at release).
    if (wasMultiTabScrubbing || traveledPages >= 0.78f) {
        val velocityNudge = when {
            velocityXPxPerSec <= -1600f -> 0.35f
            velocityXPxPerSec >= 1600f -> -0.35f
            else -> 0f
        }
        return (clampedContinuous + velocityNudge).roundToInt().coerceIn(0, maxIndex)
    }

    // Classic crisp 1-tab flick for short swipes
    val distanceThreshold = if (isHeaderScrub) 0.09f else 0.12f
    val effectiveThreshold = if (isHeaderScrub) 0.08f else 0.09f
    val velocityThreshold = if (isHeaderScrub) 220f else 240f

    val distanceTriggered = totalDxPx.absoluteValue >= safeWidth * distanceThreshold ||
        effectiveDxPx.absoluteValue >= safeWidth * effectiveThreshold
    val velocityTriggered = velocityXPxPerSec.absoluteValue >= velocityThreshold

    val pageDelta = if (distanceTriggered || velocityTriggered) {
        val sign = if (totalDxPx.absoluteValue >= safeWidth * 0.06f) {
            if (totalDxPx < 0f) 1 else -1
        } else {
            if (velocityXPxPerSec < 0f) 1 else -1
        }
        sign
    } else {
        0
    }

    return (startPage + pageDelta).coerceIn(0, maxIndex)
}

/**
 * Enables continuous single-swipe multi-tab scrubbing directly on the panoramic Zune header
 * (`music  new  artists  albums  songs  playlists  settings`). Short drags flick 1 tab;
 * a longer horizontal sweep across the header smoothly glides across all tabs and back in one go.
 */
fun Modifier.zuneHeaderHorizontalDrag(
    pagerState: PagerState,
    maxPagesPerFlick: Int = 2,
    onMultiTabScrubStateChanged: ((Boolean) -> Unit)? = null
): Modifier = composed {
    val coroutineScope = rememberCoroutineScope()
    val latestOnScrubChanged by androidx.compose.runtime.rememberUpdatedState(onMultiTabScrubStateChanged)

    this.pointerInput(pagerState, maxPagesPerFlick) {
        var activeSettleJob: kotlinx.coroutines.Job? = null

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val startX = down.position.x
            val startY = down.position.y
            var anchorX = startX
            var lastX = startX
            val maxIndex = (pagerState.pageCount - 1).coerceAtLeast(0)
            var anchorContinuousPage = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                .coerceIn(0f, maxIndex.toFloat())
            val startPage = anchorContinuousPage.roundToInt().coerceIn(0, maxIndex)
            var isDraggingHeader = false
            var isMultiTabScrubbing = false
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)

            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: event.changes.firstOrNull()
                    if (change == null || !change.pressed) {
                        break
                    }

                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    val dx = change.position.x - startX
                    val dy = change.position.y - startY
                    lastX = change.position.x

                    if (!isDraggingHeader) {
                        val axis = classifyZuneGestureAxis(
                            dx = dx,
                            dy = dy,
                            touchSlopPx = viewConfiguration.touchSlop
                        )
                        if (axis == ZuneSwipeAxisLock.HORIZONTAL) {
                            isDraggingHeader = true
                            activeSettleJob?.cancel()
                            anchorX = change.position.x
                            anchorContinuousPage = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                .coerceIn(0f, maxIndex.toFloat())
                        }
                    }

                    if (isDraggingHeader) {
                        change.consume()
                        val viewportWidth = size.width.coerceAtLeast(1).toFloat()
                        val desiredOffset = computeContinuousMultiTabPageOffset(
                            displacementPx = change.position.x - anchorX,
                            viewportWidthPx = viewportWidth,
                            pageCount = pagerState.pageCount,
                            isHeaderScrub = true
                        )
                        val rawDesiredPage = anchorContinuousPage + desiredOffset
                        val clampedDesiredPage = rawDesiredPage.coerceIn(0f, maxIndex.toFloat())
                        val currentContinuous = pagerState.currentPage + pagerState.currentPageOffsetFraction
                        val deltaPx = (clampedDesiredPage - currentContinuous) * viewportWidth
                        if (deltaPx.absoluteValue > 0.05f) {
                            pagerState.dispatchRawDelta(deltaPx)
                        }

                        // Re-anchor smoothly at ends so reversing direction immediately moves back without dead-zone lag
                        if (rawDesiredPage < -0.02f || rawDesiredPage > maxIndex.toFloat() + 0.02f) {
                            anchorX = change.position.x
                            anchorContinuousPage = clampedDesiredPage
                        }

                        val nowMultiScrub = (clampedDesiredPage - startPage.toFloat()).absoluteValue >= 0.65f ||
                            (change.position.x - startX).absoluteValue >= viewportWidth * 0.20f
                        if (nowMultiScrub != isMultiTabScrubbing) {
                            isMultiTabScrubbing = nowMultiScrub
                            latestOnScrubChanged?.invoke(isMultiTabScrubbing)
                        }
                    }
                }
            } finally {
                if (isMultiTabScrubbing) {
                    latestOnScrubChanged?.invoke(false)
                }
            }

            if (isDraggingHeader) {
                val totalDx = lastX - startX
                val effectiveDx = lastX - anchorX
                val vx = velocityTracker.calculateVelocity().x
                val viewportWidth = size.width.coerceAtLeast(1).toFloat()
                val currentContinuous = pagerState.currentPage + pagerState.currentPageOffsetFraction

                val targetPage = resolveMultiTabScrubTargetPage(
                    startPage = startPage,
                    currentContinuousPage = currentContinuous,
                    totalDxPx = totalDx,
                    effectiveDxPx = effectiveDx,
                    velocityXPxPerSec = vx,
                    viewportWidthPx = viewportWidth,
                    pageCount = pagerState.pageCount,
                    isHeaderScrub = true,
                    wasMultiTabScrubbing = isMultiTabScrubbing
                )
                activeSettleJob?.cancel()
                activeSettleJob = coroutineScope.launch {
                    pagerState.animateScrollToPage(
                        page = targetPage,
                        animationSpec = spring(
                            dampingRatio = 0.88f,
                            stiffness = Spring.StiffnessMedium
                        )
                    )
                }
            }
        }
    }
}

/**
 * Intelligent directional gesture coordinator (`PointerEventPass.Initial`) for `HorizontalPager` tabs:
 * - Hit-tests touch-down against [LocalZuneHorizontalContentRegistry] and evaluates
 *   [resolveZuneHorizontalGestureIntent] on every pointer move.
 * - Preserves child horizontal carousels, filter strips, and sliders cleanly.
 * - Supports both crisp 1-tab flicks (short swipes < 24% screen width) AND continuous single-swipe
 *   multi-tab scrubbing across all 7 tabs (`music` ↔ `settings`) and back in one uninterrupted drag.
 */
fun Modifier.zuneDirectionalPagerInterceptor(
    pagerState: PagerState,
    maxPagesPerFlick: Int = 1,
    onGestureIntentChanged: ((ZuneHorizontalGestureIntent) -> Unit)? = null,
    onMultiTabScrubStateChanged: ((Boolean) -> Unit)? = null
): Modifier = composed {
    val coroutineScope = rememberCoroutineScope()
    val contentRegistry = LocalZuneHorizontalContentRegistry.current
    var pagerCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestOnScrubChanged by androidx.compose.runtime.rememberUpdatedState(onMultiTabScrubStateChanged)

    this
        .onGloballyPositioned { coords ->
            pagerCoordinates = coords
        }
        .pointerInput(pagerState, maxPagesPerFlick, contentRegistry) {
            var activeSettleJob: kotlinx.coroutines.Job? = null
            val edgeBezelPx = 10.dp.toPx()

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val startX = down.position.x
                val startY = down.position.y
                var pivotAnchorX = startX
                var lastX = startX
                val maxIndex = (pagerState.pageCount - 1).coerceAtLeast(0)
                var anchorContinuousPage = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                    .coerceIn(0f, maxIndex.toFloat())
                val startPage = anchorContinuousPage.roundToInt().coerceIn(0, maxIndex)

                val downRootPos = pagerCoordinates?.takeIf { it.isAttached }?.localToRoot(down.position)
                    ?: down.position
                var hitZone = contentRegistry?.findZoneAt(downRootPos, startPage)
                var initialCanScrollBackward = hitZone?.canScrollBackward?.invoke() ?: false
                var initialCanScrollForward = hitZone?.canScrollForward?.invoke() ?: false

                var gestureIntent = ZuneHorizontalGestureIntent.UNDECIDED
                var wasScrollingContent = false
                var isMultiTabScrubbing = false
                val velocityTracker = VelocityTracker()
                velocityTracker.addPosition(down.uptimeMillis, down.position)

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (change == null || !change.pressed) {
                            break
                        }

                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        val dx = change.position.x - startX
                        val dy = change.position.y - startY
                        lastX = change.position.x

                        if (gestureIntent == ZuneHorizontalGestureIntent.UNDECIDED) {
                            val touchedZone = contentRegistry?.findTouchedZone(down.id.value, startPage)
                            if (touchedZone != null && touchedZone.id != hitZone?.id) {
                                hitZone = touchedZone
                                initialCanScrollBackward = touchedZone.canScrollBackward()
                                initialCanScrollForward = touchedZone.canScrollForward()
                            } else if (hitZone == null) {
                                val liveHit = contentRegistry?.findZoneAt(downRootPos, startPage)
                                if (liveHit != null) {
                                    hitZone = liveHit
                                    initialCanScrollBackward = liveHit.canScrollBackward()
                                    initialCanScrollForward = liveHit.canScrollForward()
                                }
                            }
                            val liveCanBackward = initialCanScrollBackward || (hitZone?.canScrollBackward?.invoke() == true)
                            val liveCanForward = initialCanScrollForward || (hitZone?.canScrollForward?.invoke() == true)
                            gestureIntent = resolveZuneHorizontalGestureIntent(
                                dx = dx,
                                dy = dy,
                                touchSlopPx = viewConfiguration.touchSlop,
                                startXInViewport = startX,
                                viewportWidthPx = size.width.toFloat(),
                                edgeBezelWidthPx = edgeBezelPx,
                                hitZoneKind = hitZone?.kind,
                                canContentScrollBackward = liveCanBackward,
                                canContentScrollForward = liveCanForward,
                                wasAlreadyScrollingContent = wasScrollingContent
                            )
                            if (gestureIntent != ZuneHorizontalGestureIntent.UNDECIDED) {
                                onGestureIntentChanged?.invoke(gestureIntent)
                            }
                            if (gestureIntent == ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL) {
                                wasScrollingContent = true
                            } else if (gestureIntent == ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH) {
                                activeSettleJob?.cancel()
                                pivotAnchorX = change.position.x
                                anchorContinuousPage = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                    .coerceIn(0f, maxIndex.toFloat())
                            }
                        }

                        if (gestureIntent == ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH) {
                            change.consume()
                            val viewportWidth = size.width.coerceAtLeast(1).toFloat()
                            val desiredOffset = computeContinuousMultiTabPageOffset(
                                displacementPx = change.position.x - pivotAnchorX,
                                viewportWidthPx = viewportWidth,
                                pageCount = pagerState.pageCount,
                                isHeaderScrub = false
                            )
                            val rawDesiredPage = anchorContinuousPage + desiredOffset
                            val clampedDesiredPage = rawDesiredPage.coerceIn(0f, maxIndex.toFloat())
                            val currentContinuous = pagerState.currentPage + pagerState.currentPageOffsetFraction
                            val deltaPx = (clampedDesiredPage - currentContinuous) * viewportWidth
                            if (deltaPx.absoluteValue > 0.05f) {
                                pagerState.dispatchRawDelta(deltaPx)
                            }

                            // Re-anchor smoothly at ends so reversing direction immediately scrubs back
                            if (rawDesiredPage < -0.02f || rawDesiredPage > maxIndex.toFloat() + 0.02f) {
                                pivotAnchorX = change.position.x
                                anchorContinuousPage = clampedDesiredPage
                            }

                            val nowMultiScrub = (clampedDesiredPage - startPage.toFloat()).absoluteValue >= 0.78f ||
                                (change.position.x - pivotAnchorX).absoluteValue >= viewportWidth * 0.30f
                            if (nowMultiScrub != isMultiTabScrubbing) {
                                isMultiTabScrubbing = nowMultiScrub
                                latestOnScrubChanged?.invoke(isMultiTabScrubbing)
                            }
                        }
                    }
                } finally {
                    if (isMultiTabScrubbing) {
                        latestOnScrubChanged?.invoke(false)
                    }
                    if (gestureIntent != ZuneHorizontalGestureIntent.UNDECIDED) {
                        onGestureIntentChanged?.invoke(ZuneHorizontalGestureIntent.UNDECIDED)
                    }
                }

                if (gestureIntent == ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH) {
                    val effectiveDx = lastX - pivotAnchorX
                    val totalDx = lastX - startX
                    val vx = velocityTracker.calculateVelocity().x
                    val viewportWidth = size.width.coerceAtLeast(1).toFloat()
                    val currentContinuous = pagerState.currentPage + pagerState.currentPageOffsetFraction

                    val targetPage = resolveMultiTabScrubTargetPage(
                        startPage = startPage,
                        currentContinuousPage = currentContinuous,
                        totalDxPx = totalDx,
                        effectiveDxPx = effectiveDx,
                        velocityXPxPerSec = vx,
                        viewportWidthPx = viewportWidth,
                        pageCount = pagerState.pageCount,
                        isHeaderScrub = false,
                        wasMultiTabScrubbing = isMultiTabScrubbing
                    )
                    activeSettleJob?.cancel()
                    activeSettleJob = coroutineScope.launch {
                        pagerState.animateScrollToPage(
                            page = targetPage,
                            animationSpec = spring(
                                dampingRatio = 0.88f,
                                stiffness = Spring.StiffnessMedium
                            )
                        )
                    }
                }
            }
        }
}



