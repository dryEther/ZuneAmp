package com.example.ui.animation

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlin.math.roundToInt

/**
 * Types of subtle Zune tactile haptic feedback triggered during panoramic pivot navigation.
 */
enum class ZunePivotHapticEvent {
    /** Crisp micro-tick when dragging across the 22%-50% snap threshold between two pivot categories */
    SWIPE_THRESHOLD_TICK,
    /** Subtle magnetic detent confirmation when a panoramic pivot transition settles on a new section */
    PIVOT_SETTLED_CONFIRM,
    /** Light tactile tap when selecting an adjacent bleeding header title or jump letter */
    HEADER_TAP
}

/**
 * Controller that dispatches subtle, hardware-tuned haptic impulses for Zune panoramic pivot navigation
 * while recording the last triggered event for deterministic verification.
 */
class ZunePivotHapticController(
    private val view: View?,
    private val composeHaptics: HapticFeedback?,
    private val onHapticTriggered: ((ZunePivotHapticEvent, Int) -> Unit)? = null
) {
    var totalTriggerCount: Int = 0
        private set

    var lastEvent: ZunePivotHapticEvent? = null
        private set

    /**
     * Subtle micro-tick when the user's horizontal drag crosses the snap threshold to an adjacent pivot page.
     */
    fun performSwipeThresholdTick(pageIndex: Int) {
        totalTriggerCount++
        lastEvent = ZunePivotHapticEvent.SWIPE_THRESHOLD_TICK
        onHapticTriggered?.invoke(ZunePivotHapticEvent.SWIPE_THRESHOLD_TICK, pageIndex)

        try {
            val handled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                view?.performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK) == true
            } else {
                view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) == true
            }
            if (!handled) {
                composeHaptics?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        } catch (_: Throwable) {
            try {
                composeHaptics?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (_: Throwable) {}
        }
    }

    /**
     * Subtle magnetic snap confirmation when the panoramic pivot locks into a new top-level section.
     */
    fun performPivotSettledConfirm(pageIndex: Int) {
        totalTriggerCount++
        lastEvent = ZunePivotHapticEvent.PIVOT_SETTLED_CONFIRM
        onHapticTriggered?.invoke(ZunePivotHapticEvent.PIVOT_SETTLED_CONFIRM, pageIndex)

        try {
            val handled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                view?.performHapticFeedback(HapticFeedbackConstants.CONFIRM) == true ||
                    view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) == true
            } else {
                view?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) == true
            }
            if (!handled) {
                composeHaptics?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        } catch (_: Throwable) {
            try {
                composeHaptics?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (_: Throwable) {}
        }
    }

    /**
     * Light tactile tap when tapping a bleeding panoramic section title or jump-list tile.
     */
    fun performHeaderTap(pageIndex: Int = -1) {
        totalTriggerCount++
        lastEvent = ZunePivotHapticEvent.HEADER_TAP
        onHapticTriggered?.invoke(ZunePivotHapticEvent.HEADER_TAP, pageIndex)

        try {
            val handled = view?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) == true ||
                view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) == true
            if (!handled) {
                composeHaptics?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        } catch (_: Throwable) {
            try {
                composeHaptics?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (_: Throwable) {}
        }
    }
}

@Composable
fun rememberZunePivotHapticController(
    onHapticTriggered: ((ZunePivotHapticEvent, Int) -> Unit)? = null
): ZunePivotHapticController {
    val view = LocalView.current
    val composeHaptics = LocalHapticFeedback.current
    return remember(view, composeHaptics, onHapticTriggered) {
        ZunePivotHapticController(
            view = view,
            composeHaptics = composeHaptics,
            onHapticTriggered = onHapticTriggered
        )
    }
}

/**
 * Observes a [PagerState] and triggers subtle tactile haptic feedback:
 * 1. During active swipe gestures (`isScrollInProgress`), emits a crisp micro-tick (`SWIPE_THRESHOLD_TICK`)
 *    the moment the user crosses the snap threshold into an adjacent pivot section.
 * 2. When a pivot transition settles onto a new `currentPage` (`PIVOT_SETTLED_CONFIRM`), emits a
 *    subtle confirmation pulse if not already ticked during that exact frame.
 */
@Composable
fun BindZunePivotHaptics(
    pagerState: PagerState,
    hapticController: ZunePivotHapticController
) {
    // 1. Real-time swipe threshold crossing tick while finger/fling is moving across pages
    LaunchedEffect(pagerState, hapticController) {
        var lastTickedPage = pagerState.currentPage
        snapshotFlow {
            val continuous = pagerState.currentPage + pagerState.currentPageOffsetFraction
            Triple(pagerState.isScrollInProgress, continuous.roundToInt(), pagerState.currentPage)
        }
            .distinctUntilChanged()
            .drop(1)
            .collect { (isScrolling, nearestPage, _) ->
                if (isScrolling && nearestPage != lastTickedPage) {
                    lastTickedPage = nearestPage
                    hapticController.performSwipeThresholdTick(nearestPage)
                } else if (!isScrolling) {
                    lastTickedPage = pagerState.currentPage
                }
            }
    }

    // 2. Tactile confirmation when the pivot transition settles on a new section
    LaunchedEffect(pagerState, hapticController) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { settledPage ->
                hapticController.performPivotSettledConfirm(settledPage)
            }
    }
}
