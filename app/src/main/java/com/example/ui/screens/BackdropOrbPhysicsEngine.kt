package com.example.ui.screens

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Snapshot of a single floating color orb's resolved physics state for GPU rendering.
 */
data class OrbRenderState(
    val centerX: Float,          // Normalized [0f..1f] viewport X
    val centerY: Float,          // Normalized [0f..1f] viewport Y
    val radiusMultiplier: Float, // Dynamic spring-driven bloom scale (1.0f at rest)
    val intensityBoost: Float    // Extra luminosity [0f..0.45f] when energized by touch
)

/**
 * Expanding soft atmospheric ripple spawned by tapping or swirling across the backdrop.
 */
data class TouchRippleRenderState(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val radiusFraction: Float = 0f,
    val alpha: Float = 0f,
    val active: Boolean = false
)

/**
 * Complete frame output produced by [BackdropOrbPhysicsEngine] on each 60fps tick.
 */
data class BackdropOrbPhysicsFrame(
    val primary: OrbRenderState,
    val secondary: OrbRenderState,
    val tertiary: OrbRenderState,
    val touchGlowX: Float,
    val touchGlowY: Float,
    val touchGlowAlpha: Float,
    val touchGlowRadiusFraction: Float,
    val parallaxX: Float, // Normalized [-1f..1f] spring-damped parallax tilt for backdrop depth
    val parallaxY: Float,
    val ripples: List<TouchRippleRenderState>
)

/**
 * 2D damped harmonic spring physics engine for the Now Playing floating color orbs.
 *
 * Models three physically distinct orbs layered in depth:
 * - Primary orb (heavy anchor): glides with lush magnetic attraction toward the user's touch.
 * - Secondary orb (fluid counter-weight): gently parts and swirls tangentially around the touch point.
 * - Tertiary orb (nimble luminous highlight): chases touch position and drag velocity with subtle overshoot.
 *
 * All springs automatically snap to rest and report [isActive] == false once displacement and velocity
 * decay below epsilon, allowing the GPU surface to drop to 0% CPU/GPU usage at idle.
 */
class BackdropOrbPhysicsEngine {

    companion object {
        private const val MAX_DT_SECONDS = 0.032f
        private const val SUBSTEP_MAX_DT = 0.016f
        private const val POSITION_EPSILON = 0.0006f
        private const val VELOCITY_EPSILON = 0.0012f
        private const val ENERGY_EPSILON = 0.004f
        private const val MAX_RIPPLES = 4
        private const val RIPPLE_DURATION_SEC = 0.95f
        private const val DRAG_RIPPLE_MIN_DISTANCE = 0.20f
    }

    private class SpringOrb(
        val stiffness: Float,
        val damping: Float,
        val mass: Float,
        val energyStiffness: Float,
        val energyDamping: Float
    ) {
        // Displacement offset relative to rest equilibrium (normalized viewport coordinates)
        var offsetX: Float = 0f
        var offsetY: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f

        // Dynamic luminous bloom energy [0f..1.35f]
        var energy: Float = 0f
        var energyVelocity: Float = 0f

        fun applyImpulse(impulseVx: Float, impulseVy: Float, impulseEnergy: Float) {
            vx = (vx + impulseVx).coerceIn(-2.8f, 2.8f)
            vy = (vy + impulseVy).coerceIn(-2.8f, 2.8f)
            energyVelocity = (energyVelocity + impulseEnergy).coerceIn(-4.5f, 6.0f)
        }

        fun step(targetOffsetX: Float, targetOffsetY: Float, targetEnergy: Float, dt: Float) {
            val invMass = 1f / mass
            val ax = (stiffness * (targetOffsetX - offsetX) - damping * vx) * invMass
            val ay = (stiffness * (targetOffsetY - offsetY) - damping * vy) * invMass
            vx += ax * dt
            vy += ay * dt
            offsetX = (offsetX + vx * dt).coerceIn(-0.48f, 0.48f)
            offsetY = (offsetY + vy * dt).coerceIn(-0.48f, 0.48f)

            val ae = energyStiffness * (targetEnergy - energy) - energyDamping * energyVelocity
            energyVelocity += ae * dt
            energy = (energy + energyVelocity * dt).coerceIn(0f, 1.45f)
        }

        fun isMoving(targetOffsetX: Float, targetOffsetY: Float, targetEnergy: Float): Boolean {
            return abs(offsetX - targetOffsetX) > POSITION_EPSILON ||
                abs(offsetY - targetOffsetY) > POSITION_EPSILON ||
                abs(vx) > VELOCITY_EPSILON ||
                abs(vy) > VELOCITY_EPSILON ||
                abs(energy - targetEnergy) > ENERGY_EPSILON ||
                abs(energyVelocity) > ENERGY_EPSILON
        }

        fun settleToRest() {
            offsetX = 0f
            offsetY = 0f
            vx = 0f
            vy = 0f
            energy = 0f
            energyVelocity = 0f
        }
    }

    private class MutableRipple {
        var centerX: Float = 0.5f
        var centerY: Float = 0.5f
        var ageSec: Float = 0f
        var maxRadiusFraction: Float = 0.42f
        var peakAlpha: Float = 0.30f
        var active: Boolean = false

        fun spawn(x: Float, y: Float, maxRadius: Float, alpha: Float) {
            centerX = x.coerceIn(0f, 1f)
            centerY = y.coerceIn(0f, 1f)
            ageSec = 0f
            maxRadiusFraction = maxRadius
            peakAlpha = alpha
            active = true
        }

        fun step(dt: Float) {
            if (!active) return
            ageSec += dt
            if (ageSec >= RIPPLE_DURATION_SEC) {
                active = false
                ageSec = 0f
            }
        }

        fun toRenderState(): TouchRippleRenderState {
            if (!active) return TouchRippleRenderState(active = false)
            val t = (ageSec / RIPPLE_DURATION_SEC).coerceIn(0f, 1f)
            // Smooth cubic ease-out expansion with gentle quadratic fade
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            val radius = 0.04f + eased * (maxRadiusFraction - 0.04f)
            val fade = (1f - t) * (1f - t)
            return TouchRippleRenderState(
                centerX = centerX,
                centerY = centerY,
                radiusFraction = radius,
                alpha = (peakAlpha * fade).coerceIn(0f, 1f),
                active = true
            )
        }
    }

    // Three layered orbs with distinct spring physics personalities
    private val primaryOrb = SpringOrb(
        stiffness = 32f,
        damping = 7.0f,
        mass = 1.28f,
        energyStiffness = 46f,
        energyDamping = 9.0f
    )
    private val secondaryOrb = SpringOrb(
        stiffness = 44f,
        damping = 7.6f,
        mass = 1.0f,
        energyStiffness = 52f,
        energyDamping = 9.5f
    )
    private val tertiaryOrb = SpringOrb(
        stiffness = 68f,
        damping = 8.4f,
        mass = 0.72f,
        energyStiffness = 64f,
        energyDamping = 10.5f
    )

    // Spring-damped touch glow & depth parallax
    private var touchGlowX: Float = 0.5f
    private var touchGlowY: Float = 0.5f
    private var touchGlowAlpha: Float = 0f
    private var touchGlowAlphaVel: Float = 0f

    private var parallaxX: Float = 0f
    private var parallaxY: Float = 0f
    private var parallaxVx: Float = 0f
    private var parallaxVy: Float = 0f

    // Active pointer tracking
    private var isTouchPressed: Boolean = false
    private var touchNormX: Float = 0.5f
    private var touchNormY: Float = 0.5f
    private var lastTouchNormX: Float = 0.5f
    private var lastTouchNormY: Float = 0.5f
    private var touchVelNormX: Float = 0f
    private var touchVelNormY: Float = 0f
    private var dragDistanceSinceLastRipple: Float = 0f

    // Pre-allocated ripple pool (zero GC pressure on animation frames)
    private val ripples = Array(MAX_RIPPLES) { MutableRipple() }
    private var nextRippleSlot = 0

    // Cached rest anchor from the last frame so impulses know real proximity
    private var lastRestPrimaryX = 0.50f
    private var lastRestPrimaryY = 0.34f
    private var lastRestSecondaryX = 0.48f
    private var lastRestSecondaryY = 0.66f
    private var lastRestTertiaryX = 0.52f
    private var lastRestTertiaryY = 0.48f

    /**
     * Returns true while the user is actively touching or any spring / ripple has not settled yet.
     * Automatically becomes false once motion settles so idle frames consume zero resources.
     */
    val isActive: Boolean
        get() {
            if (isTouchPressed) return true
            if (ripples.any { it.active }) return true
            if (touchGlowAlpha > ENERGY_EPSILON || abs(touchGlowAlphaVel) > ENERGY_EPSILON) return true
            if (abs(parallaxX) > POSITION_EPSILON || abs(parallaxY) > POSITION_EPSILON ||
                abs(parallaxVx) > VELOCITY_EPSILON || abs(parallaxVy) > VELOCITY_EPSILON
            ) return true
            return primaryOrb.isMoving(0f, 0f, 0f) ||
                secondaryOrb.isMoving(0f, 0f, 0f) ||
                tertiaryOrb.isMoving(0f, 0f, 0f)
        }

    /**
     * Triggered when a finger touches down on the backdrop canvas.
     * Spawns a soft radial light wave and imparts an organic spring pulse across all three orbs.
     */
    fun onTouchDown(normX: Float, normY: Float) {
        val x = normX.coerceIn(0f, 1f)
        val y = normY.coerceIn(0f, 1f)
        isTouchPressed = true
        touchNormX = x
        touchNormY = y
        lastTouchNormX = x
        lastTouchNormY = y
        touchVelNormX = 0f
        touchVelNormY = 0f
        dragDistanceSinceLastRipple = 0f

        if (touchGlowAlpha < 0.05f) {
            touchGlowX = x
            touchGlowY = y
        }
        touchGlowAlphaVel = (touchGlowAlphaVel + 2.8f).coerceAtMost(4.5f)

        // Spawn soft atmospheric tap ripple
        spawnRipple(x = x, y = y, maxRadius = 0.44f, alpha = 0.30f)

        // Impart distinct proximity-weighted spring impulses to each orb:
        // Primary leans softly toward touch; secondary parts slightly outward; tertiary sparks warmly.
        val pDx = x - (lastRestPrimaryX + primaryOrb.offsetX)
        val pDy = y - (lastRestPrimaryY + primaryOrb.offsetY)
        val pProx = proximityWeight(pDx, pDy)
        primaryOrb.applyImpulse(
            impulseVx = pDx * (0.48f + 0.32f * pProx),
            impulseVy = pDy * (0.48f + 0.32f * pProx),
            impulseEnergy = 1.85f + 0.9f * pProx
        )

        val sDx = (lastRestSecondaryX + secondaryOrb.offsetX) - x
        val sDy = (lastRestSecondaryY + secondaryOrb.offsetY) - y
        val sDist = hypot(sDx, sDy).coerceAtLeast(0.06f)
        val sProx = proximityWeight(sDx, sDy)
        // Radial repulsion + subtle tangential swirl
        val repulseX = (sDx / sDist) * (0.34f * sProx) + (-sDy / sDist) * (0.24f * sProx)
        val repulseY = (sDy / sDist) * (0.34f * sProx) + (sDx / sDist) * (0.24f * sProx)
        secondaryOrb.applyImpulse(
            impulseVx = repulseX,
            impulseVy = repulseY,
            impulseEnergy = 1.65f + 0.8f * sProx
        )

        val tDx = x - (lastRestTertiaryX + tertiaryOrb.offsetX)
        val tDy = y - (lastRestTertiaryY + tertiaryOrb.offsetY)
        val tProx = proximityWeight(tDx, tDy)
        tertiaryOrb.applyImpulse(
            impulseVx = tDx * (0.85f + 0.45f * tProx),
            impulseVy = tDy * (0.85f + 0.45f * tProx),
            impulseEnergy = 2.65f + 1.15f * tProx
        )
    }

    /**
     * Triggered continuously as the user drags/glides across the backdrop.
     * Injects smooth fluid drag velocity into the orbs and trails subtle ripples on longer glides.
     */
    fun onTouchMove(normX: Float, normY: Float, dtSec: Float = 0.016f) {
        val x = normX.coerceIn(0f, 1f)
        val y = normY.coerceIn(0f, 1f)
        if (!isTouchPressed) {
            onTouchDown(x, y)
            return
        }
        val safeDt = dtSec.coerceIn(0.004f, 0.08f)
        val dx = x - lastTouchNormX
        val dy = y - lastTouchNormY
        val instantVx = (dx / safeDt).coerceIn(-3.5f, 3.5f)
        val instantVy = (dy / safeDt).coerceAtLeast(-3.5f).coerceAtMost(3.5f)
        touchVelNormX = touchVelNormX * 0.55f + instantVx * 0.45f
        touchVelNormY = touchVelNormY * 0.55f + instantVy * 0.45f

        val stepDist = hypot(dx, dy)
        dragDistanceSinceLastRipple += stepDist
        if (dragDistanceSinceLastRipple >= DRAG_RIPPLE_MIN_DISTANCE) {
            dragDistanceSinceLastRipple = 0f
            spawnRipple(x = x, y = y, maxRadius = 0.34f, alpha = 0.22f)
        }

        // Fluid drag impulse proportional to swipe speed
        val dragSpeed = hypot(touchVelNormX, touchVelNormY)
        if (dragSpeed > 0.08f) {
            val energyKick = (dragSpeed * 0.35f).coerceAtMost(1.2f)
            primaryOrb.applyImpulse(dx * 0.85f, dy * 0.85f, energyKick * 0.55f)
            // Secondary swirls slightly perpendicular to drag direction
            secondaryOrb.applyImpulse(dx * 0.40f - dy * 0.35f, dy * 0.40f + dx * 0.35f, energyKick * 0.65f)
            tertiaryOrb.applyImpulse(dx * 1.45f, dy * 1.45f, energyKick * 0.90f)
        }

        lastTouchNormX = x
        lastTouchNormY = y
        touchNormX = x
        touchNormY = y
    }

    /**
     * Triggered when the finger lifts or the gesture cancels.
     * Transfers release momentum (fling inertia) so orbs coast gracefully before springing home.
     */
    fun onTouchUp() {
        if (!isTouchPressed) return
        isTouchPressed = false
        val flingVx = (touchVelNormX * 0.26f).coerceIn(-1.4f, 1.4f)
        val flingVy = (touchVelNormY * 0.26f).coerceIn(-1.4f, 1.4f)
        primaryOrb.applyImpulse(flingVx * 0.65f, flingVy * 0.65f, 0.20f)
        secondaryOrb.applyImpulse(-flingVx * 0.45f + flingVy * 0.25f, -flingVy * 0.45f - flingVx * 0.25f, 0.25f)
        tertiaryOrb.applyImpulse(flingVx * 1.05f, flingVy * 1.05f, 0.35f)
        touchVelNormX = 0f
        touchVelNormY = 0f
    }

    /**
     * Triggers an atmospheric spring ripple (e.g. when changing presentation mode or track palette)
     * without requiring a touch gesture.
     */
    fun triggerAmbientBloomPulse(centerX: Float = 0.5f, centerY: Float = 0.45f) {
        primaryOrb.applyImpulse(0.08f, -0.06f, 1.2f)
        secondaryOrb.applyImpulse(-0.10f, 0.08f, 1.1f)
        tertiaryOrb.applyImpulse(0.12f, 0.06f, 1.5f)
        spawnRipple(x = centerX, y = centerY, maxRadius = 0.48f, alpha = 0.20f)
    }

    /**
     * Advances all spring simulations by [deltaMs] milliseconds against the current rest [baseFrame]
     * and returns the resolved GPU render state.
     */
    fun step(deltaMs: Long, baseFrame: DynamicArtistGradientFrame): BackdropOrbPhysicsFrame {
        lastRestPrimaryX = baseFrame.primaryOrbCenterX
        lastRestPrimaryY = baseFrame.primaryOrbCenterY
        lastRestSecondaryX = baseFrame.secondaryOrbCenterX
        lastRestSecondaryY = baseFrame.secondaryOrbCenterY
        lastRestTertiaryX = baseFrame.tertiaryOrbCenterX
        lastRestTertiaryY = baseFrame.tertiaryOrbCenterY

        var remainingSec = (deltaMs.coerceAtLeast(0L) / 1000f).coerceAtMost(MAX_DT_SECONDS)
        if (remainingSec > 0f && isActive) {
            while (remainingSec > 0.0001f) {
                val dt = min(remainingSec, SUBSTEP_MAX_DT)
                stepSingleSubstep(dt)
                remainingSec -= dt
            }
            if (!isActive) {
                primaryOrb.settleToRest()
                secondaryOrb.settleToRest()
                tertiaryOrb.settleToRest()
                touchGlowAlpha = 0f
                touchGlowAlphaVel = 0f
                parallaxX = 0f
                parallaxY = 0f
                parallaxVx = 0f
                parallaxVy = 0f
            }
        }

        val primaryState = OrbRenderState(
            centerX = (baseFrame.primaryOrbCenterX + primaryOrb.offsetX).coerceIn(0.04f, 0.96f),
            centerY = (baseFrame.primaryOrbCenterY + primaryOrb.offsetY).coerceIn(0.04f, 0.96f),
            radiusMultiplier = (1.0f + primaryOrb.energy * 0.16f).coerceIn(0.92f, 1.28f),
            intensityBoost = (primaryOrb.energy * 0.24f).coerceIn(0f, 0.36f)
        )
        val secondaryState = OrbRenderState(
            centerX = (baseFrame.secondaryOrbCenterX + secondaryOrb.offsetX).coerceIn(0.04f, 0.96f),
            centerY = (baseFrame.secondaryOrbCenterY + secondaryOrb.offsetY).coerceIn(0.04f, 0.96f),
            radiusMultiplier = (1.0f + secondaryOrb.energy * 0.14f).coerceIn(0.92f, 1.24f),
            intensityBoost = (secondaryOrb.energy * 0.22f).coerceIn(0f, 0.34f)
        )
        val tertiaryState = OrbRenderState(
            centerX = (baseFrame.tertiaryOrbCenterX + tertiaryOrb.offsetX).coerceIn(0.04f, 0.96f),
            centerY = (baseFrame.tertiaryOrbCenterY + tertiaryOrb.offsetY).coerceIn(0.04f, 0.96f),
            radiusMultiplier = (1.0f + tertiaryOrb.energy * 0.22f).coerceIn(0.92f, 1.36f),
            intensityBoost = (tertiaryOrb.energy * 0.32f).coerceIn(0f, 0.44f)
        )

        val rippleSnapshots = ripples.map { it.toRenderState() }

        return BackdropOrbPhysicsFrame(
            primary = primaryState,
            secondary = secondaryState,
            tertiary = tertiaryState,
            touchGlowX = touchGlowX,
            touchGlowY = touchGlowY,
            touchGlowAlpha = touchGlowAlpha.coerceIn(0f, 1f),
            touchGlowRadiusFraction = 0.32f + (touchGlowAlpha * 0.14f),
            parallaxX = parallaxX.coerceIn(-1f, 1f),
            parallaxY = parallaxY.coerceIn(-1f, 1f),
            ripples = rippleSnapshots
        )
    }

    private fun stepSingleSubstep(dt: Float) {
        val targetPrimaryX: Float
        val targetPrimaryY: Float
        val targetPrimaryEnergy: Float

        val targetSecondaryX: Float
        val targetSecondaryY: Float
        val targetSecondaryEnergy: Float

        val targetTertiaryX: Float
        val targetTertiaryY: Float
        val targetTertiaryEnergy: Float

        val targetParallaxX: Float
        val targetParallaxY: Float
        val targetGlowAlpha: Float

        if (isTouchPressed) {
            // Primary orb magnetically glides toward touch with gentle damping
            targetPrimaryX = ((touchNormX - lastRestPrimaryX) * 0.34f).coerceIn(-0.28f, 0.28f)
            targetPrimaryY = ((touchNormY - lastRestPrimaryY) * 0.34f).coerceIn(-0.28f, 0.28f)
            targetPrimaryEnergy = 0.72f

            // Secondary orb parts radially away from touch and rotates slightly around it for fluid balance
            val sDx = lastRestSecondaryX - touchNormX
            val sDy = lastRestSecondaryY - touchNormY
            val sDist = hypot(sDx, sDy).coerceAtLeast(0.08f)
            val repelMag = (0.16f / (0.38f + sDist)).coerceAtMost(0.24f)
            targetSecondaryX = ((sDx / sDist) * repelMag + (-sDy / sDist) * (repelMag * 0.45f)).coerceIn(-0.26f, 0.26f)
            targetSecondaryY = ((sDy / sDist) * repelMag + (sDx / sDist) * (repelMag * 0.45f)).coerceIn(-0.26f, 0.26f)
            targetSecondaryEnergy = 0.62f

            // Tertiary luminous highlight chases touch closely with velocity lead
            targetTertiaryX = ((touchNormX - lastRestTertiaryX) * 0.56f + touchVelNormX * 0.045f).coerceIn(-0.36f, 0.36f)
            targetTertiaryY = ((touchNormY - lastRestTertiaryY) * 0.56f + touchVelNormY * 0.045f).coerceIn(-0.36f, 0.36f)
            targetTertiaryEnergy = 0.96f

            // Depth parallax smoothly tilts toward touch coordinate
            targetParallaxX = ((touchNormX - 0.5f) * 2f).coerceIn(-1f, 1f)
            targetParallaxY = ((touchNormY - 0.5f) * 2f).coerceIn(-1f, 1f)
            targetGlowAlpha = 0.88f

            // Smooth follow for the luminous cursor halo
            val followAlpha = (1f - kotlin.math.exp((-18f * dt).toDouble()).toFloat()).coerceIn(0f, 1f)
            touchGlowX += (touchNormX - touchGlowX) * followAlpha
            touchGlowY += (touchNormY - touchGlowY) * followAlpha
        } else {
            targetPrimaryX = 0f
            targetPrimaryY = 0f
            targetPrimaryEnergy = 0f

            targetSecondaryX = 0f
            targetSecondaryY = 0f
            targetSecondaryEnergy = 0f

            targetTertiaryX = 0f
            targetTertiaryY = 0f
            targetTertiaryEnergy = 0f

            targetParallaxX = 0f
            targetParallaxY = 0f
            targetGlowAlpha = 0f
        }

        primaryOrb.step(targetPrimaryX, targetPrimaryY, targetPrimaryEnergy, dt)
        secondaryOrb.step(targetSecondaryX, targetSecondaryY, targetSecondaryEnergy, dt)
        tertiaryOrb.step(targetTertiaryX, targetTertiaryY, targetTertiaryEnergy, dt)

        // Step touch glow alpha spring
        val glowAccel = 56f * (targetGlowAlpha - touchGlowAlpha) - 11.5f * touchGlowAlphaVel
        touchGlowAlphaVel += glowAccel * dt
        touchGlowAlpha = (touchGlowAlpha + touchGlowAlphaVel * dt).coerceIn(0f, 1f)

        // Step backdrop depth parallax spring
        val pxAccel = 48f * (targetParallaxX - parallaxX) - 9.8f * parallaxVx
        val pyAccel = 48f * (targetParallaxY - parallaxY) - 9.8f * parallaxVy
        parallaxVx += pxAccel * dt
        parallaxVy += pyAccel * dt
        parallaxX = (parallaxX + parallaxVx * dt).coerceIn(-1.2f, 1.2f)
        parallaxY = (parallaxY + parallaxVy * dt).coerceIn(-1.2f, 1.2f)

        // Decay touch drag velocity gradually while holding still
        if (isTouchPressed) {
            val decay = (1f - 9f * dt).coerceIn(0f, 1f)
            touchVelNormX *= decay
            touchVelNormY *= decay
        }

        // Advance expanding light ripples
        for (ripple in ripples) {
            ripple.step(dt)
        }
    }

    private fun proximityWeight(dx: Float, dy: Float): Float {
        val dist = hypot(dx, dy)
        return (1f / (1f + dist * 2.2f)).coerceIn(0.15f, 1f)
    }

    private fun spawnRipple(x: Float, y: Float, maxRadius: Float, alpha: Float) {
        val slot = ripples[nextRippleSlot]
        nextRippleSlot = (nextRippleSlot + 1) % MAX_RIPPLES
        slot.spawn(x = x, y = y, maxRadius = maxRadius, alpha = alpha)
    }
}
