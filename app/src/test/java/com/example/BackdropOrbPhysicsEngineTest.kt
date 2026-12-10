package com.example

import com.example.ui.screens.BackdropOrbPhysicsEngine
import com.example.ui.screens.ZuneNowPlayingMode
import com.example.ui.screens.computeDynamicArtistGradientFrame
import com.example.ui.theme.ArtistDynamicGradientPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM unit tests for [BackdropOrbPhysicsEngine]:
 * - Verifies zero idle work when untouched.
 * - Verifies spring attraction (primary/tertiary), fluid parting (secondary), bloom, and ripples on touch.
 * - Verifies drag swirl momentum, release fling inertia, and clean automatic settling back to rest.
 */
class BackdropOrbPhysicsEngineTest {

    private val baseFrame = computeDynamicArtistGradientFrame(
        palette = ArtistDynamicGradientPalette(),
        elapsedMs = 0L,
        mode = ZuneNowPlayingMode.BACKDROP
    )

    @Test
    fun idleStateStaysInactiveAtExactRestCoordinates() {
        val engine = BackdropOrbPhysicsEngine()
        assertFalse("Untouched physics engine must be inactive at idle", engine.isActive)

        val frame = engine.step(16L, baseFrame)
        assertEquals(baseFrame.primaryOrbCenterX, frame.primary.centerX, 0.0001f)
        assertEquals(baseFrame.primaryOrbCenterY, frame.primary.centerY, 0.0001f)
        assertEquals(baseFrame.secondaryOrbCenterX, frame.secondary.centerX, 0.0001f)
        assertEquals(baseFrame.secondaryOrbCenterY, frame.secondary.centerY, 0.0001f)
        assertEquals(1.0f, frame.primary.radiusMultiplier, 0.0001f)
        assertEquals(0.0f, frame.touchGlowAlpha, 0.0001f)
        assertEquals(0.0f, frame.parallaxX, 0.0001f)
        assertTrue(frame.ripples.none { it.active })
    }

    @Test
    fun touchDownActivatesOrbsSpawnsRippleAndCreatesLayeredSpringResponse() {
        val engine = BackdropOrbPhysicsEngine()
        // Touch upper-right corner (0.85, 0.20)
        engine.onTouchDown(0.85f, 0.20f)
        assertTrue("Engine must activate on touch down", engine.isActive)

        var frame = engine.step(16L, baseFrame)
        repeat(18) {
            frame = engine.step(16L, baseFrame)
        }

        // Primary & tertiary orbs should be pulled right (+X) toward touch at 0.85
        assertTrue(
            "Primary orb should magnetically glide toward touch X (${frame.primary.centerX} vs ${baseFrame.primaryOrbCenterX})",
            frame.primary.centerX > baseFrame.primaryOrbCenterX + 0.03f
        )
        assertTrue(
            "Tertiary orb should chase touch X responsively (${frame.tertiary.centerX} vs ${baseFrame.tertiaryOrbCenterX})",
            frame.tertiary.centerX > baseFrame.tertiaryOrbCenterX + 0.06f
        )
        // Orbs should bloom in radius & luminous boost when energized
        assertTrue("Primary orb should bloom on touch", frame.primary.radiusMultiplier > 1.03f)
        assertTrue("Tertiary orb should glow brighter on touch", frame.tertiary.intensityBoost > 0.08f)
        // Touch halo & ripple should be active
        assertTrue("Touch glow halo must be visible while pressed", frame.touchGlowAlpha > 0.35f)
        assertTrue("Tap must spawn an active expanding ripple", frame.ripples.any { it.active && it.alpha > 0f })
        // Parallax should lean positively in X (touch > 0.5) and negatively in Y (touch < 0.5)
        assertTrue("Parallax X should tilt positively toward right touch", frame.parallaxX > 0.2f)
        assertTrue("Parallax Y should tilt negatively toward upper touch", frame.parallaxY < -0.2f)
    }

    @Test
    fun dragAndReleaseGlidesWithSpringMomentumAndSettlesCleanlyToIdle() {
        val engine = BackdropOrbPhysicsEngine()
        engine.onTouchDown(0.20f, 0.70f)
        engine.step(16L, baseFrame)

        // Smooth drag across the backdrop
        val steps = 12
        for (i in 1..steps) {
            val t = i.toFloat() / steps.toFloat()
            engine.onTouchMove(0.20f + 0.60f * t, 0.70f - 0.45f * t, dtSec = 0.016f)
            engine.step(16L, baseFrame)
        }
        val activeRipplesAfterDrag = engine.step(16L, baseFrame).ripples.count { it.active }
        assertTrue("Dragging across backdrop should spawn at least 2 ripples", activeRipplesAfterDrag >= 2)

        // Release finger -> springs remain active during fling & return
        engine.onTouchUp()
        assertTrue("Engine should remain active while springs settle after release", engine.isActive)

        // Simulate 4.5 seconds of 60fps frames -> all springs & ripples must converge cleanly back to idle
        var settledFrame = engine.step(16L, baseFrame)
        repeat(280) {
            settledFrame = engine.step(16L, baseFrame)
        }

        assertFalse("All springs and ripples must settle back to idle after release", engine.isActive)
        assertEquals(baseFrame.primaryOrbCenterX, settledFrame.primary.centerX, 0.001f)
        assertEquals(baseFrame.secondaryOrbCenterX, settledFrame.secondary.centerX, 0.001f)
        assertEquals(baseFrame.tertiaryOrbCenterX, settledFrame.tertiary.centerX, 0.001f)
        assertEquals(0.0f, settledFrame.touchGlowAlpha, 0.001f)
        assertEquals(0.0f, settledFrame.parallaxX, 0.001f)
    }

    @Test
    fun ambientBloomPulseActivatesAndSettlesCleanly() {
        val engine = BackdropOrbPhysicsEngine()
        engine.triggerAmbientBloomPulse(0.5f, 0.45f)
        assertTrue(engine.isActive)

        val peak = engine.step(32L, baseFrame)
        assertTrue("Ambient pulse should spawn a subtle ripple", peak.ripples.any { it.active })
        assertTrue("Ambient pulse should energize tertiary orb", peak.tertiary.radiusMultiplier > 1.0f)

        repeat(240) {
            engine.step(16L, baseFrame)
        }
        assertFalse("Ambient pulse should settle cleanly back to idle", engine.isActive)
    }
}
