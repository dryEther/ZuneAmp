package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.model.AppSkinMode
import com.example.ui.animation.LaunchLogoGeometry
import com.example.ui.animation.ZuneLaunchIntroOverlay
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ZuneLaunchIntroTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `Plex arrow flips into lower Z while upper bar materializes welded to shoulder and color shifts`() {
        val start = LaunchLogoGeometry.computeFrame(0f)
        assertEquals(7, start.lowerPolygon.size)
        // Right-pointing Plex arrow tip at (0.76, 0.50)
        assertEquals(0.76f, start.lowerPolygon[2].x, 0.001f)
        assertEquals(0.50f, start.lowerPolygon[2].y, 0.001f)
        assertNull("Upper bar should not appear before flip crosses midpoint", start.upperBar)
        assertEquals(0f, start.colorProgress, 0.001f)

        // Mid-flip around 90 degrees should trigger the metallic edge flash and transition color
        val midFlip = LaunchLogoGeometry.computeFrame(0.44f)
        assertTrue("Edge flash should activate near 90° flip", midFlip.flipEdgeFlash > 0.5f)
        assertTrue("Color should be transitioning mid-flip", midFlip.colorProgress in 0.1f..0.9f)

        // During second half of flip, upper bar materializes welded to the top-right shoulder v0
        val materializing = LaunchLogoGeometry.computeFrame(0.75f)
        assertNotNull("Upper bar should be materializing after flip midpoint", materializing.upperBar)
        assertEquals(
            materializing.lowerPolygon[0].x,
            materializing.upperBar!!.topRight.x,
            0.001f
        )
        assertEquals(
            materializing.lowerPolygon[0].y + 0.002f,
            materializing.upperBar!!.bottomRight.y,
            0.001f
        )

        // Completed Z: lower polygon lands on exact lower-Z coordinates and upper bar spans 0.18..0.82
        val end = LaunchLogoGeometry.computeFrame(1f)
        assertNotNull("Upper bar must be fully materialized at end", end.upperBar)
        assertEquals(1f, end.upperBarReveal, 0.001f)
        assertEquals(1f, end.colorProgress, 0.001f)
        assertEquals(0f, end.flipEdgeFlash, 0.001f)
        // Lower-Z diagonal top-right shoulder at (0.82, 0.305)
        assertEquals(0.82f, end.lowerPolygon[0].x, 0.001f)
        assertEquals(0.305f, end.lowerPolygon[0].y, 0.001f)
        // Lower-Z bottom-left outer corner at x = 0.18, y = 0.695..0.84
        assertEquals(0.18f, end.lowerPolygon[2].x, 0.001f)
        assertEquals(0.695f, end.lowerPolygon[2].y, 0.001f)
        assertEquals(0.18f, end.lowerPolygon[3].x, 0.001f)
        assertEquals(0.840f, end.lowerPolygon[3].y, 0.001f)
        // Upper bar completes symmetric Z span x = 0.18..0.82, y = 0.16..0.307
        assertEquals(0.18f, end.upperBar!!.topLeft.x, 0.001f)
        assertEquals(0.82f, end.upperBar!!.topRight.x, 0.001f)
        assertEquals(0.16f, end.upperBar!!.topLeft.y, 0.001f)
    }

    @Test
    fun `launch intro overlay completes slide-in, flip-to-Z, and Netflix zoom-in`() {
        var maxReveal = 0f
        var finished = false

        composeRule.setContent {
            MyApplicationTheme {
                ZuneLaunchIntroOverlay(
                    skinMode = AppSkinMode.ZUNE_CLASSIC,
                    onZoomRevealProgress = { maxReveal = maxOf(maxReveal, it) },
                    onFinished = { finished = true }
                )
            }
        }

        composeRule.onNodeWithTag("zune_launch_intro_overlay").assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(2_000L)
        composeRule.waitForIdle()

        assertTrue("Zoom reveal progress should reach 1f", maxReveal >= 0.99f)
        assertTrue("Launch intro should finish cleanly", finished)
    }

    @Test
    fun `tapping launch intro overlay immediately skips to player`() {
        var reveal = 0f
        var finished = false

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MyApplicationTheme {
                ZuneLaunchIntroOverlay(
                    skinMode = AppSkinMode.ZUNE_CLASSIC,
                    onZoomRevealProgress = { reveal = it },
                    onFinished = { finished = true }
                )
            }
        }

        composeRule.mainClock.advanceTimeBy(120L)
        composeRule.onNodeWithTag("zune_launch_intro_overlay").performClick()

        assertEquals(1f, reveal, 0.001f)
        assertTrue("Tap should immediately complete launch intro", finished)
    }
}
