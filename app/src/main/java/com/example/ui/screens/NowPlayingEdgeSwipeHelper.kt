package com.example.ui.screens

import kotlin.math.abs

/**
 * Edge-swipe actions supported on the Now Playing screen:
 * - Swipe down from top: minimize Now Playing.
 * - Swipe up from bottom-left third: open Sound & Atmosphere.
 * - Swipe up from bottom-middle third: open Play Queue / Playlist panel.
 * - Swipe up from bottom-right third: open Guest DJ panel.
 */
enum class NowPlayingEdgeSwipeAction {
    NONE,
    MINIMIZE_NOW_PLAYING,
    OPEN_SOUND_AND_ATMOSPHERE,
    OPEN_PLAYLIST_QUEUE,
    OPEN_GUEST_DJ
}

/**
 * Pure, deterministic classifier for Now Playing vertical edge swipes.
 * Rejects predominantly horizontal drags (e.g. progress scrub bar) and protects
 * scrollable lyrics content by constraining the top minimize zone in [ZuneNowPlayingMode.LYRICS].
 */
fun resolveNowPlayingEdgeSwipeAction(
    startX: Float,
    startY: Float,
    totalDx: Float,
    totalDy: Float,
    widthPx: Float,
    heightPx: Float,
    minSwipeDistancePx: Float,
    currentMode: ZuneNowPlayingMode
): NowPlayingEdgeSwipeAction {
    if (widthPx <= 0f || heightPx <= 0f || minSwipeDistancePx <= 0f) {
        return NowPlayingEdgeSwipeAction.NONE
    }
    val absDx = abs(totalDx)
    val absDy = abs(totalDy)
    // Require predominantly vertical motion so horizontal scrub drags never trigger edge panels
    if (absDy < minSwipeDistancePx || absDy < absDx * 1.35f) {
        return NowPlayingEdgeSwipeAction.NONE
    }

    // 1. Swipe DOWN from top region -> Minimize Now Playing
    val topZoneMaxY = if (currentMode == ZuneNowPlayingMode.LYRICS || currentMode == ZuneNowPlayingMode.VIDEO) {
        heightPx * 0.24f
    } else {
        heightPx * 0.42f
    }
    if (totalDy >= minSwipeDistancePx && startY <= topZoneMaxY) {
        return NowPlayingEdgeSwipeAction.MINIMIZE_NOW_PLAYING
    }

    // 2. Swipe UP from bottom region -> Open Left / Mid / Right panel
    val bottomZoneMinY = heightPx * 0.68f
    if (totalDy <= -minSwipeDistancePx && startY >= bottomZoneMinY) {
        val leftCutoff = widthPx / 3f
        val midCutoff = (widthPx * 2f) / 3f
        return when {
            startX < leftCutoff -> NowPlayingEdgeSwipeAction.OPEN_SOUND_AND_ATMOSPHERE
            startX < midCutoff -> NowPlayingEdgeSwipeAction.OPEN_PLAYLIST_QUEUE
            else -> NowPlayingEdgeSwipeAction.OPEN_GUEST_DJ
        }
    }

    return NowPlayingEdgeSwipeAction.NONE
}

/**
 * Returns true if a downward drag starting at [startY] is eligible to interactively pull down
 * and minimize Now Playing.
 */
fun isNowPlayingTopSwipeZone(
    startY: Float,
    heightPx: Float,
    currentMode: ZuneNowPlayingMode
): Boolean {
    if (heightPx <= 0f) return false
    val maxY = if (currentMode == ZuneNowPlayingMode.LYRICS || currentMode == ZuneNowPlayingMode.VIDEO) {
        heightPx * 0.24f
    } else {
        heightPx * 0.42f
    }
    return startY in 0f..maxY
}

/**
 * Returns true if an upward drag starting at [startY] is inside the bottom 3-zone panel drawer region.
 */
fun isNowPlayingBottomSwipeZone(
    startY: Float,
    heightPx: Float
): Boolean {
    if (heightPx <= 0f) return false
    return startY >= heightPx * 0.68f
}
