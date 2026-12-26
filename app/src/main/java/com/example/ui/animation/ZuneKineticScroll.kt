package com.example.ui.animation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sign

/**
 * Classifies the velocity tier of a Zune list flick gesture to apply adaptive flywheel inertia.
 */
enum class ZuneKineticVelocityTier {
    /** Fine, controlled adjustment (< 1,800 px/s) */
    PRECISION_GLIDE,
    /** Everyday browse flick (1,800 .. 4,800 px/s) with sustained momentum */
    CRUISING_MOMENTUM,
    /** High-speed library flick (>= 4,800 px/s) with low-drag flywheel coasting */
    FLYWHEEL_FREE_SPIN
}

/**
 * Pure physics parameters for the Zune kinetic scrolling engine.
 */
object ZuneKineticPhysics {
    const val PRECISION_VELOCITY_THRESHOLD = 1800f
    const val FLYWHEEL_VELOCITY_THRESHOLD = 4800f
    const val MAX_CLAMPED_FLING_VELOCITY = 18500f

    const val PRECISION_FRICTION = 0.62f
    const val CRUISING_FRICTION = 0.46f
    const val FLYWHEEL_FRICTION = 0.35f

    const val PRECISION_VELOCITY_SCALE = 1.04f
    const val CRUISING_VELOCITY_SCALE = 1.18f
    const val FLYWHEEL_VELOCITY_SCALE = 1.32f

    const val MAX_OVERSCROLL_PX = 140f
    const val DRAG_OVERSCROLL_RESISTANCE = 0.42f

    /**
     * Resolves the [ZuneKineticVelocityTier] for a given raw gesture velocity (in px/s).
     */
    fun resolveVelocityTier(velocityPxPerSec: Float): ZuneKineticVelocityTier {
        val speed = abs(velocityPxPerSec)
        return when {
            speed >= FLYWHEEL_VELOCITY_THRESHOLD -> ZuneKineticVelocityTier.FLYWHEEL_FREE_SPIN
            speed >= PRECISION_VELOCITY_THRESHOLD -> ZuneKineticVelocityTier.CRUISING_MOMENTUM
            else -> ZuneKineticVelocityTier.PRECISION_GLIDE
        }
    }

    /**
     * Computes the exponential decay friction multiplier for a given gesture velocity.
     * Lower friction values produce longer, heavier momentum coasting like the original Zune HD.
     */
    fun computeFrictionMultiplier(velocityPxPerSec: Float): Float {
        return when (resolveVelocityTier(velocityPxPerSec)) {
            ZuneKineticVelocityTier.PRECISION_GLIDE -> PRECISION_FRICTION
            ZuneKineticVelocityTier.CRUISING_MOMENTUM -> CRUISING_FRICTION
            ZuneKineticVelocityTier.FLYWHEEL_FREE_SPIN -> FLYWHEEL_FRICTION
        }
    }

    /**
     * Computes the initial flywheel velocity multiplier applied when a user releases a flick.
     */
    fun computeFlywheelVelocityScale(velocityPxPerSec: Float): Float {
        return when (resolveVelocityTier(velocityPxPerSec)) {
            ZuneKineticVelocityTier.PRECISION_GLIDE -> PRECISION_VELOCITY_SCALE
            ZuneKineticVelocityTier.CRUISING_MOMENTUM -> CRUISING_VELOCITY_SCALE
            ZuneKineticVelocityTier.FLYWHEEL_FREE_SPIN -> FLYWHEEL_VELOCITY_SCALE
        }
    }

    /**
     * Computes the effective initial kinetic velocity (in px/s) after applying the Zune
     * flywheel boost and safety velocity ceiling.
     */
    fun computeEffectiveInitialVelocity(rawVelocityPxPerSec: Float): Float {
        if (abs(rawVelocityPxPerSec) < 20f) return 0f
        val scale = computeFlywheelVelocityScale(rawVelocityPxPerSec)
        val boosted = rawVelocityPxPerSec * scale
        return boosted.coerceIn(-MAX_CLAMPED_FLING_VELOCITY, MAX_CLAMPED_FLING_VELOCITY)
    }

    /**
     * Computes the logarithmic rubber-band overscroll displacement (in pixels) from raw
     * accumulated overscroll pull so boundary tension feels progressively firmer.
     */
    fun computeRubberBandOverscrollPx(
        rawOverscrollPx: Float,
        maxDisplacementPx: Float = MAX_OVERSCROLL_PX
    ): Float {
        if (abs(rawOverscrollPx) < 0.5f) return 0f
        val direction = rawOverscrollPx.sign
        val normalized = abs(rawOverscrollPx) / maxDisplacementPx.coerceAtLeast(1f)
        val damped = maxDisplacementPx * ln(1f + normalized * 1.6f) * 0.58f
        return (direction * damped).coerceIn(-maxDisplacementPx, maxDisplacementPx)
    }
}

/**
 * Holds observable real-time kinetic scroll telemetry (instantaneous coast velocity and
 * boundary spring overscroll offset) for a Zune music library list.
 */
@Stable
class ZuneKineticScrollState(
    private val coroutineScope: CoroutineScope
) {
    /** Instantaneous scroll velocity in px/s during drag or inertial coasting. */
    var currentVelocityPxPerSec by mutableFloatStateOf(0f)
        internal set

    /** Raw accumulated overscroll pull in px before rubber-band logarithmic damping. */
    private var rawOverscrollPullPx by mutableFloatStateOf(0f)

    private val overscrollAnimatable = Animatable(0f)

    /** Current elastic overscroll translation in pixels (positive = pulled down/right, negative = pulled up/left). */
    val overscrollOffsetPx: Float
        get() = overscrollAnimatable.value

    /** Normalized speed in [0f, 1f] used for subtle Zune kinetic stretch and perspective tilt. */
    val normalizedSpeed: Float
        get() = (abs(currentVelocityPxPerSec) / 9000f).coerceIn(0f, 1f)

    internal fun onDragOverscroll(unconsumedDeltaPx: Float) {
        if (abs(unconsumedDeltaPx) < 0.1f) return
        rawOverscrollPullPx = (rawOverscrollPullPx + unconsumedDeltaPx * ZuneKineticPhysics.DRAG_OVERSCROLL_RESISTANCE)
            .coerceIn(-ZuneKineticPhysics.MAX_OVERSCROLL_PX * 2.4f, ZuneKineticPhysics.MAX_OVERSCROLL_PX * 2.4f)
        val targetRubberBand = ZuneKineticPhysics.computeRubberBandOverscrollPx(rawOverscrollPullPx)
        coroutineScope.launch {
            overscrollAnimatable.snapTo(targetRubberBand)
        }
    }

    internal fun consumeOverscrollOnPreScroll(availableDeltaPx: Float): Float {
        val current = overscrollAnimatable.value
        if (abs(current) < 0.5f) return 0f
        // If user reverses scroll direction while stretched in overscroll, release overscroll first
        if (current * availableDeltaPx < 0f) {
            val consumed = if (abs(availableDeltaPx) >= abs(current)) {
                rawOverscrollPullPx = 0f
                -current
            } else {
                rawOverscrollPullPx += availableDeltaPx
                availableDeltaPx
            }
            val nextTarget = (current + consumed).let {
                if (abs(it) < 0.5f) 0f else it
            }
            coroutineScope.launch {
                overscrollAnimatable.snapTo(nextTarget)
            }
            return consumed
        }
        return 0f
    }

    internal fun onBoundaryImpactAndSpringBack(unconsumedVelocityPxPerSec: Float) {
        coroutineScope.launch {
            rawOverscrollPullPx = 0f
            val currentOffset = overscrollAnimatable.value
            // If a fast fling hits the top or bottom boundary with remaining velocity,
            // impart a brief elastic Zune cushion impulse before settling back to 0f.
            if (abs(currentOffset) < 4f && abs(unconsumedVelocityPxPerSec) > 350f) {
                val impulseTarget = (unconsumedVelocityPxPerSec * 0.012f)
                    .coerceIn(-ZuneKineticPhysics.MAX_OVERSCROLL_PX * 0.65f, ZuneKineticPhysics.MAX_OVERSCROLL_PX * 0.65f)
                overscrollAnimatable.animateTo(
                    targetValue = impulseTarget,
                    animationSpec = spring(
                        dampingRatio = 0.85f,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
            overscrollAnimatable.animateTo(
                targetValue = 0f,
                initialVelocity = unconsumedVelocityPxPerSec * 0.18f,
                animationSpec = spring(
                    dampingRatio = 0.76f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            currentVelocityPxPerSec = 0f
        }
    }
}

/**
 * Physics-based Zune `FlingBehavior` that replicates the smooth, heavy-flywheel momentum
 * of the original Zune HD & Windows Phone 7 Metro music lists.
 *
 * - Scales initial fling velocity using [ZuneKineticPhysics.computeEffectiveInitialVelocity].
 * - Selects an adaptive low-drag exponential decay curve via [ZuneKineticPhysics.computeFrictionMultiplier]
 *   so fast flicks coast effortlessly through long track/artist/album catalogs.
 * - Immediately halts decay if a list boundary is reached and hands remaining velocity to the
 *   nested-scroll boundary spring for a soft magnetic cushion.
 */
class ZuneKineticFlingBehavior(
    private val kineticState: ZuneKineticScrollState? = null
) : FlingBehavior {

    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) < 20f) {
            kineticState?.currentVelocityPxPerSec = 0f
            return 0f
        }

        val effectiveInitialVelocity = ZuneKineticPhysics.computeEffectiveInitialVelocity(initialVelocity)
        val frictionMultiplier = ZuneKineticPhysics.computeFrictionMultiplier(initialVelocity)
        val decaySpec = exponentialDecay<Float>(
            frictionMultiplier = frictionMultiplier,
            absVelocityThreshold = 0.65f
        )

        var lastValue = 0f
        var velocityLeft = effectiveInitialVelocity
        kineticState?.currentVelocityPxPerSec = effectiveInitialVelocity

        AnimationState(
            initialValue = 0f,
            initialVelocity = effectiveInitialVelocity
        ).animateDecay(decaySpec) {
            val delta = value - lastValue
            val consumed = scrollBy(delta)
            lastValue = value
            velocityLeft = this.velocity
            kineticState?.currentVelocityPxPerSec = velocityLeft

            // Stop coasting immediately if the list hits its top or bottom boundary
            if (abs(delta - consumed) > 0.5f) {
                this.cancelAnimation()
            }
        }

        kineticState?.currentVelocityPxPerSec = 0f
        return velocityLeft
    }
}

/**
 * Remembers a [ZuneKineticScrollState] to track momentum velocity and boundary spring overscroll.
 */
@Composable
fun rememberZuneKineticScrollState(): ZuneKineticScrollState {
    val scope = rememberCoroutineScope()
    return remember(scope) { ZuneKineticScrollState(scope) }
}

/**
 * Remembers a [ZuneKineticFlingBehavior] wired to [kineticState] for `LazyColumn`,
 * `LazyVerticalGrid`, or `LazyRow` music library lists.
 */
@Composable
fun rememberZuneKineticFlingBehavior(
    kineticState: ZuneKineticScrollState = rememberZuneKineticScrollState()
): FlingBehavior {
    return remember(kineticState) {
        ZuneKineticFlingBehavior(kineticState = kineticState)
    }
}

/**
 * Attaches Zune physics-based kinetic overscroll spring dynamics, directional gesture
 * disambiguation (preventing horizontal swipes from triggering vertical scroll), and
 * top pull-to-refresh passthrough to any vertical or horizontal music library list container.
 */
fun Modifier.zuneKineticScrollContainer(
    kineticState: ZuneKineticScrollState,
    isVertical: Boolean = true,
    allowTopPullToRefresh: Boolean = true
): Modifier = composed {
    var isHorizontalSwipeDominant by remember { mutableStateOf(false) }

    val nestedConnection = remember(kineticState, isVertical, allowTopPullToRefresh) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // If user is performing a predominantly horizontal swipe over a vertical media list,
                // absorb any accidental vertical scroll delta so the list never scrolls vertically.
                if (isVertical && source == NestedScrollSource.UserInput && isHorizontalSwipeDominant) {
                    return Offset(0f, available.y)
                }
                val delta = if (isVertical) available.y else available.x
                val consumed = kineticState.consumeOverscrollOnPreScroll(delta)
                return if (isVertical) Offset(0f, consumed) else Offset(consumed, 0f)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                val scrolled = if (isVertical) consumed.y else consumed.x
                if (source == NestedScrollSource.UserInput) {
                    kineticState.currentVelocityPxPerSec = scrolled * 28f
                    val unconsumed = if (isVertical) available.y else available.x
                    // When at the top of a vertical list and pulling down (unconsumed > 0f),
                    // let PullToRefreshBox consume the downward drag instead of rubber-band overscroll.
                    if (isVertical && allowTopPullToRefresh && unconsumed > 0f) {
                        return Offset.Zero
                    }
                    if (abs(unconsumed) > 0.5f) {
                        kineticState.onDragOverscroll(unconsumed)
                        return if (isVertical) Offset(0f, unconsumed) else Offset(unconsumed, 0f)
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val remainingVel = if (isVertical) available.y else available.x
                if (isVertical && allowTopPullToRefresh && remainingVel > 0f) {
                    kineticState.onBoundaryImpactAndSpringBack(0f)
                    return Velocity.Zero
                }
                kineticState.onBoundaryImpactAndSpringBack(remainingVel)
                return Velocity.Zero
            }
        }
    }

    val animatedSpeed by animateFloatAsState(
        targetValue = kineticState.normalizedSpeed,
        animationSpec = spring(
            dampingRatio = 0.84f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "zune_kinetic_speed"
    )

    val directionSign = kineticState.currentVelocityPxPerSec.sign

    this
        .pointerInput(isVertical) {
            if (!isVertical) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val startX = down.position.x
                val startY = down.position.y
                isHorizontalSwipeDominant = false
                var decided = false

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val activeChange = event.changes.firstOrNull { it.id == down.id }
                        ?: event.changes.firstOrNull()
                    if (activeChange == null || !activeChange.pressed) {
                        break
                    }
                    val dx = abs(activeChange.position.x - startX)
                    val dy = abs(activeChange.position.y - startY)
                    if (!decided && (dx > 6f || dy > 6f)) {
                        val lockThreshold = viewConfiguration.touchSlop * 0.8f
                        if (dx > dy * 1.2f && dx > lockThreshold) {
                            isHorizontalSwipeDominant = true
                            decided = true
                        } else if (dy > dx * 1.1f && dy > lockThreshold) {
                            isHorizontalSwipeDominant = false
                            decided = true
                        } else if (dy >= dx) {
                            isHorizontalSwipeDominant = false
                        }
                    }
                }
                isHorizontalSwipeDominant = false
            }
        }
        .nestedScroll(nestedConnection)
        .graphicsLayer {
            val overscroll = kineticState.overscrollOffsetPx
            if (isVertical) {
                this.translationY = overscroll
                // Subtle kinetic stretch along the vertical scroll axis during high-momentum coasting
                val kineticStretch = 1f + (animatedSpeed * 0.012f) + (abs(overscroll) / 2800f)
                this.scaleY = kineticStretch.coerceIn(1f, 1.035f)
                this.rotationX = (directionSign * animatedSpeed * 1.15f).coerceIn(-1.5f, 1.5f)
                this.cameraDistance = 24f * density
            } else {
                this.translationX = overscroll
                val kineticStretch = 1f + (animatedSpeed * 0.012f) + (abs(overscroll) / 2800f)
                this.scaleX = kineticStretch.coerceIn(1f, 1.035f)
            }
        }
}

