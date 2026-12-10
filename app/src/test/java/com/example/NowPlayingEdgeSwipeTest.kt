package com.example

import com.example.ui.screens.NowPlayingEdgeSwipeAction
import com.example.ui.screens.ZuneNowPlayingMode
import com.example.ui.screens.isNowPlayingBottomSwipeZone
import com.example.ui.screens.isNowPlayingTopSwipeZone
import com.example.ui.screens.resolveNowPlayingEdgeSwipeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM unit tests for Now Playing edge-swipe gesture routing:
 * - Swipe down from top minimizes Now Playing.
 * - Swipe up from bottom-left opens Sound & Atmosphere.
 * - Swipe up from bottom-mid opens Play Queue / Playlist.
 * - Swipe up from bottom-right opens Guest DJ.
 * - Horizontal drags (scrub bar) and middle-screen lyrics scroll are never hijacked.
 */
class NowPlayingEdgeSwipeTest {

    private val width = 1080f
    private val height = 2400f
    private val minSwipePx = 140f

    @Test
    fun swipeDownFromTopMinimizesNowPlaying() {
        val action = resolveNowPlayingEdgeSwipeAction(
            startX = 540f,
            startY = 180f,
            totalDx = 12f,
            totalDy = 220f,
            widthPx = width,
            heightPx = height,
            minSwipeDistancePx = minSwipePx,
            currentMode = ZuneNowPlayingMode.BACKDROP
        )
        assertEquals(NowPlayingEdgeSwipeAction.MINIMIZE_NOW_PLAYING, action)

        // In LYRICS mode, top bar still minimizes, while mid-screen scroll does NOT
        assertTrue(isNowPlayingTopSwipeZone(startY = 200f, heightPx = height, currentMode = ZuneNowPlayingMode.LYRICS))
        assertFalse(isNowPlayingTopSwipeZone(startY = 900f, heightPx = height, currentMode = ZuneNowPlayingMode.LYRICS))
    }

    @Test
    fun swipeUpFromBottomLeftMidRightOpensCorrectPanels() {
        // Bottom Left -> Sound & Atmosphere
        val leftAction = resolveNowPlayingEdgeSwipeAction(
            startX = 160f,
            startY = 2150f,
            totalDx = -10f,
            totalDy = -210f,
            widthPx = width,
            heightPx = height,
            minSwipeDistancePx = minSwipePx,
            currentMode = ZuneNowPlayingMode.BACKDROP
        )
        assertEquals(NowPlayingEdgeSwipeAction.OPEN_SOUND_AND_ATMOSPHERE, leftAction)

        // Bottom Mid -> Playlist / Play Queue
        val midAction = resolveNowPlayingEdgeSwipeAction(
            startX = 540f,
            startY = 2180f,
            totalDx = 8f,
            totalDy = -200f,
            widthPx = width,
            heightPx = height,
            minSwipeDistancePx = minSwipePx,
            currentMode = ZuneNowPlayingMode.COVER
        )
        assertEquals(NowPlayingEdgeSwipeAction.OPEN_PLAYLIST_QUEUE, midAction)

        // Bottom Right -> Guest DJ
        val rightAction = resolveNowPlayingEdgeSwipeAction(
            startX = 920f,
            startY = 2100f,
            totalDx = 14f,
            totalDy = -220f,
            widthPx = width,
            heightPx = height,
            minSwipeDistancePx = minSwipePx,
            currentMode = ZuneNowPlayingMode.LYRICS
        )
        assertEquals(NowPlayingEdgeSwipeAction.OPEN_GUEST_DJ, rightAction)

        assertTrue(isNowPlayingBottomSwipeZone(startY = 2000f, heightPx = height))
        assertFalse(isNowPlayingBottomSwipeZone(startY = 1000f, heightPx = height))
    }

    @Test
    fun horizontalScrubAndShortTapsDoNotTriggerEdgeSwipes() {
        // Horizontal scrub near bottom must NOT trigger panel open
        val horizontalScrub = resolveNowPlayingEdgeSwipeAction(
            startX = 200f,
            startY = 2050f,
            totalDx = 320f,
            totalDy = -160f,
            widthPx = width,
            heightPx = height,
            minSwipeDistancePx = minSwipePx,
            currentMode = ZuneNowPlayingMode.BACKDROP
        )
        assertEquals(NowPlayingEdgeSwipeAction.NONE, horizontalScrub)

        // Short tap jitter must NOT trigger minimize
        val shortTap = resolveNowPlayingEdgeSwipeAction(
            startX = 540f,
            startY = 120f,
            totalDx = 4f,
            totalDy = 30f,
            widthPx = width,
            heightPx = height,
            minSwipeDistancePx = minSwipePx,
            currentMode = ZuneNowPlayingMode.BACKDROP
        )
        assertEquals(NowPlayingEdgeSwipeAction.NONE, shortTap)
    }
}
