package com.example.ui.components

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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.blur
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.data.local.ArtworkResolutionStage
import com.example.model.AppSkinMode
import com.example.model.AtmosphereType
import com.example.model.PivotSection
import com.example.model.RepeatMode
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneFontFamily
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSietchBasalt
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.DuneTelemetryFontFamily
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneFontFamily
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.VisualizerMode
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.example.ui.animation.BindZunePivotHaptics
import com.example.ui.animation.LocalZuneHorizontalContentRegistry
import com.example.ui.animation.LocalZunePivotPageIndex
import com.example.ui.animation.LocalZunePivotPageOffsetProvider
import com.example.ui.animation.ZuneHorizontalContentRegistry
import com.example.ui.animation.ZuneHorizontalGestureIntent
import com.example.ui.animation.ZunePivotHapticEvent
import com.example.ui.animation.rememberZunePivotFlingBehavior
import com.example.ui.animation.rememberZunePivotHapticController
import com.example.ui.animation.zuneDirectionalPagerInterceptor
import com.example.ui.animation.zuneHeaderHorizontalDrag
import com.example.ui.animation.zunePivotPageParallax
import com.example.ui.animation.zuneTrackChangeSlideTransition
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneAmber
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import java.util.Locale
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin

/**
 * Authentic Microsoft Zune Panoramic Header Layout:
 * Arranges section titles horizontally in continuous panoramic layout with real-time sub-pixel parallax.
 * As the user swipes horizontally anywhere on the screen, the header translates synchronously
 * at ~0.36x parallax ratio. Inactive adjacent category titles visibly peek off the right edge,
 * beckoning horizontal exploration.
 */
@Composable
private fun ZunePanoramicHeader(
    pagerState: PagerState,
    sections: List<PivotSection>,
    onTitleClick: (Int) -> Unit,
    isDuneSkin: Boolean = false,
    onMultiTabScrubStateChanged: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val headerTextStyle = MaterialTheme.typography.displayLarge.copy(
        fontFamily = if (isDuneSkin) DuneFontFamily else ZuneFontFamily,
        fontSize = if (isDuneSkin) 44.sp else 50.sp,
        lineHeight = if (isDuneSkin) 48.sp else 54.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = if (isDuneSkin) 0.5.sp else (-1.8).sp,
        textAlign = TextAlign.Start
    )
    val underlineBrush = remember(isDuneSkin, ZunePink, ZuneOrange) {
        if (isDuneSkin) {
            Brush.horizontalGradient(listOf(DuneSpiceOrange, DuneErgSandstone, DunePoisonBlue))
        } else {
            Brush.horizontalGradient(listOf(ZunePink, ZuneOrange))
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .zuneHeaderHorizontalDrag(
                pagerState = pagerState,
                maxPagesPerFlick = sections.size.coerceAtLeast(2),
                onMultiTabScrubStateChanged = onMultiTabScrubStateChanged
            )
    ) {
        // DuneAmp Imperial Ornithopter Avionics HUD & Desert Topography Backdrop inside Header
        if (isDuneSkin) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            ) {
                val w = size.width
                val h = size.height
                val continuousOffset = pagerState.currentPage + pagerState.currentPageOffsetFraction

                // Subtle Spice Mélange warm glow sweep across the header
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            DuneSpiceOrange.copy(alpha = 0.14f),
                            DuneErgSandstone.copy(alpha = 0.06f),
                            DunePoisonBlue.copy(alpha = 0.11f)
                        )
                    )
                )

                // Topographic Erg sand ridge contour lines shifting with parallax
                val parallaxShift = -(continuousOffset * 38f) % 120f
                val contourPath = Path().apply {
                    moveTo(0f, h * 0.72f)
                    cubicTo(
                        w * 0.28f + parallaxShift,
                        h * 0.34f,
                        w * 0.62f - parallaxShift,
                        h * 0.92f,
                        w,
                        h * 0.48f
                    )
                }
                drawPath(
                    path = contourPath,
                    color = DuneErgSandstone.copy(alpha = 0.16f),
                    style = Stroke(width = 1.dp.toPx())
                )

                // Imperial Ornithopter Azimuth Compass Tick Marks along top edge
                val tickCount = 24
                val tickSpacing = w / tickCount
                for (i in 0..tickCount) {
                    val tx = i * tickSpacing
                    val isMajor = i % 4 == 0
                    drawLine(
                        color = if (isMajor) DunePoisonBlue.copy(alpha = 0.48f) else DuneErgSandstone.copy(alpha = 0.22f),
                        start = Offset(tx, 0f),
                        end = Offset(tx, if (isMajor) 7.dp.toPx() else 3.5.dp.toPx()),
                        strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx()
                    )
                }

                // Corner Ornithopter HUD Reticle Brackets (Water of Life Poison Blue #00D8FF)
                val bracketLen = 12.dp.toPx()
                val strokeW = 1.6.dp.toPx()
                // Top-left reticle
                drawLine(DunePoisonBlue.copy(alpha = 0.75f), Offset(0f, 0f), Offset(bracketLen, 0f), strokeW)
                drawLine(DunePoisonBlue.copy(alpha = 0.75f), Offset(0f, 0f), Offset(0f, bracketLen), strokeW)
                // Top-right reticle
                drawLine(DunePoisonBlue.copy(alpha = 0.75f), Offset(w - bracketLen, 0f), Offset(w, 0f), strokeW)
                drawLine(DunePoisonBlue.copy(alpha = 0.75f), Offset(w, 0f), Offset(w, bracketLen), strokeW)
                // Bottom-left Spice reticle
                drawLine(DuneSpiceOrange.copy(alpha = 0.75f), Offset(0f, h), Offset(bracketLen, h), strokeW)
                drawLine(DuneSpiceOrange.copy(alpha = 0.75f), Offset(0f, h - bracketLen), Offset(0f, h), strokeW)
            }
        }

        // Background Layer 0 inside Header: Ghosted oversized section watermark moving at 0.22x counter-parallax
        val settledSection = sections.getOrElse(pagerState.currentPage) { sections.first() }
        Text(
            text = if (isDuneSkin) settledSection.duneTitle else settledSection.title,
            style = headerTextStyle.copy(
                fontSize = if (isDuneSkin) 82.sp else 96.sp,
                lineHeight = if (isDuneSkin) 84.sp else 96.sp,
                letterSpacing = if (isDuneSkin) 2.sp else (-3.2).sp
            ),
            color = if (isDuneSkin) DuneErgSandstone.copy(alpha = 0.08f) else ZuneWhite.copy(alpha = 0.035f),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 6.dp)
                .graphicsLayer {
                    this.translationX = -pagerState.currentPageOffsetFraction * size.width * 0.22f
                }
        )

        // Foreground Layer 1: Panoramic Section Titles with 0.38x Sub-Pixel Parallax & Edge Peek
        Layout(
            content = {
                sections.forEachIndexed { index, section ->
                    Column(
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                onTitleClick(index)
                            }
                            .testTag("pivot_${section.name.lowercase()}"),
                        horizontalAlignment = Alignment.Start
                    ) {
                        if (isDuneSkin) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .padding(bottom = 1.dp)
                                    .graphicsLayer {
                                        val continuousPage = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                        val pageOffset = (index - continuousPage).absoluteValue
                                        val activeFraction = (1f - pageOffset).coerceIn(0f, 1f)
                                        this.alpha = (0.35f + 0.65f * activeFraction).coerceIn(0.35f, 1f)
                                    }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .background(
                                            color = DunePoisonBlue,
                                            shape = CutCornerShape(2.dp)
                                        )
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "${section.duneCode} // ${section.duneTitle}",
                                    fontFamily = DuneTelemetryFontFamily,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.4.sp,
                                    color = DunePoisonBlue
                                )
                            }
                        }

                        Text(
                            text = section.title,
                            style = headerTextStyle,
                            color = if (isDuneSkin) DuneErgSandstone else ZuneWhite,
                            modifier = Modifier.graphicsLayer {
                                val continuousPage = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                val signedDelta = index - continuousPage
                                val pageOffset = signedDelta.absoluteValue
                                val activeFraction = (1f - pageOffset).coerceIn(0f, 1f)
                                val scale = 0.84f + (0.16f * activeFraction)
                                this.transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.85f)
                                this.scaleX = scale
                                this.scaleY = scale
                                this.alpha = (0.30f + 0.70f * activeFraction).coerceIn(0.30f, 1f)
                                this.translationY = -2f * activeFraction
                                // Subtle differential parallax lead on adjacent peeking titles
                                this.translationX = signedDelta * 8f * density * (1f - activeFraction)
                            }
                        )

                        // Signature gradient underline (or DuneAmp chamfered Spice + Poison Blue laser bar)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .graphicsLayer {
                                    val continuousPage = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                    val pageOffset = (continuousPage - index).absoluteValue
                                    val activeFraction = (1f - pageOffset).coerceIn(0f, 1f)
                                    this.transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                                    this.scaleX = activeFraction.coerceIn(0.02f, 1f)
                                    this.alpha = if (activeFraction > 0.05f) activeFraction else 0f
                                }
                        ) {
                            Box(
                                modifier = Modifier
                                    .height(if (isDuneSkin) 3.dp else 4.dp)
                                    .width(if (isDuneSkin) 58.dp else 46.dp)
                                    .clip(if (isDuneSkin) CutCornerShape(2.dp) else RoundedCornerShape(2.dp))
                                    .background(underlineBrush)
                            )
                            if (isDuneSkin) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .background(
                                            color = DunePoisonBlue,
                                            shape = CutCornerShape(3.dp)
                                        )
                                )
                            }
                        }
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        ) { measurables, constraints ->
            val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
            val startPaddingPx = 20.dp.roundToPx()
            val gapPx = 30.dp.roundToPx()

            var currentX = startPaddingPx
            val titleXs = IntArray(placeables.size)
            for (i in placeables.indices) {
                titleXs[i] = currentX
                currentX += placeables[i].width + gapPx
            }

            val maxHeight = placeables.maxOfOrNull { it.height } ?: 0

            layout(constraints.maxWidth, maxHeight) {
                val continuousPage = pagerState.currentPage + pagerState.currentPageOffsetFraction
                val clampedPage = continuousPage.coerceIn(0f, (placeables.size - 1).toFloat())
                val basePage = clampedPage.toInt().coerceIn(0, placeables.size - 1)
                val frac = (clampedPage - basePage).coerceIn(0f, 1f)
                val nextPage = (basePage + 1).coerceAtMost(placeables.size - 1)

                val baseOffset = titleXs[basePage] - startPaddingPx
                val nextOffset = titleXs[nextPage] - startPaddingPx
                val scrollOffsetPx = (baseOffset * (1f - frac) + nextOffset * frac).roundToInt()

                for (i in placeables.indices) {
                    val placedX = titleXs[i] - scrollOffsetPx
                    placeables[i].placeRelative(
                        x = placedX,
                        y = maxHeight - placeables[i].height
                    )
                }
            }
        }
    }
}

/**
 * Ambient Zune Panoramic Light Sweep & Parallax Horizon Ribbon:
 * Renders a subtle horizontal parallax light-bar and atmospheric glow beneath the Pivot header
 * that shifts at 0.22x speed across all sections.
 */
@Composable
private fun ZunePanoramicParallaxHorizon(
    pagerState: PagerState,
    sectionCount: Int,
    activeGestureIntent: ZuneHorizontalGestureIntent,
    isMultiTabScrubbing: Boolean = false,
    isDuneSkin: Boolean = false,
    modifier: Modifier = Modifier
) {
    val safeCount = sectionCount.coerceAtLeast(1)
    val barHeight = when {
        isMultiTabScrubbing -> if (isDuneSkin) 6.dp else 5.dp
        isDuneSkin -> 4.dp
        else -> 3.dp
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .padding(horizontal = 20.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val continuousPage = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                .coerceIn(0f, (safeCount - 1).toFloat())
            val progress = if (safeCount > 1) continuousPage / (safeCount - 1).toFloat() else 0f

            // Subtle base track
            drawRoundRect(
                color = when {
                    isDuneSkin -> DuneSpiceOrange.copy(alpha = if (isMultiTabScrubbing) 0.30f else 0.18f)
                    isMultiTabScrubbing -> Color.White.copy(alpha = 0.14f)
                    else -> Color.White.copy(alpha = 0.06f)
                },
                cornerRadius = CornerRadius(4f, 4f)
            )

            // Subtle discrete tab stop notches so users visually sense every tab during a single-swipe scrub
            if (safeCount > 1 && isMultiTabScrubbing) {
                val dotRadius = (size.height * 0.34f).coerceAtLeast(1.8f)
                val activeRounded = continuousPage.roundToInt().coerceIn(0, safeCount - 1)
                for (i in 0 until safeCount) {
                    val stopX = (i.toFloat() / (safeCount - 1).toFloat()) * size.width
                    val isCurrentStop = i == activeRounded
                    drawCircle(
                        color = when {
                            isCurrentStop && isDuneSkin -> DunePoisonBlue
                            isCurrentStop -> ZuneWhite
                            else -> Color.White.copy(alpha = 0.32f)
                        },
                        radius = if (isCurrentStop) dotRadius * 1.35f else dotRadius,
                        center = Offset(stopX.coerceIn(dotRadius, size.width - dotRadius), size.height / 2f)
                    )
                }
            }

            // Active panoramic indicator thumb with parallax stretch during swipe
            val offsetMag = pagerState.currentPageOffsetFraction.absoluteValue
            val segmentWidth = (size.width / safeCount.toFloat()).coerceAtLeast(24f)
            val stretchedWidth = (segmentWidth * (1f + offsetMag * (if (isMultiTabScrubbing) 0.35f else 0.65f)))
                .coerceAtMost(size.width)
            val maxStart = (size.width - stretchedWidth).coerceAtLeast(0f)
            val startX = (progress * maxStart).coerceIn(0f, maxStart)

            val indicatorColors = when {
                isDuneSkin -> listOf(DuneSpiceOrange, DuneErgSandstone, DunePoisonBlue)
                isMultiTabScrubbing -> listOf(ZuneCyan, ZunePink, ZuneOrange)
                activeGestureIntent == ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL -> listOf(PlexGold, ZuneOrange)
                else -> listOf(ZunePink, ZuneOrange)
            }

            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = indicatorColors,
                    startX = startX,
                    endX = startX + stretchedWidth
                ),
                topLeft = Offset(startX, 0f),
                size = Size(stretchedWidth, size.height),
                cornerRadius = CornerRadius(4f, 4f)
            )
            if (isDuneSkin) {
                // High-contrast Water of Life Poison Blue laser reticle dot at indicator tip
                drawCircle(
                    color = DunePoisonBlue,
                    radius = size.height * 0.75f,
                    center = Offset((startX + stretchedWidth - 2f).coerceAtLeast(2f), size.height / 2f)
                )
            }
        }
    }
}

/**
 * Legacy button-driven pivot bar stub preserved for backward compatibility.
 */
@Deprecated("Use ZuneSwipeablePivot for authentic Zune panoramic swipe navigation.")
@Composable
fun ZunePivotBar(
    currentSection: PivotSection,
    onSectionSelected: (PivotSection) -> Unit,
    modifier: Modifier = Modifier
) {
    // Forward directly to section click
    Row(modifier = modifier) {
        PivotSection.entries.forEach { section ->
            Box(
                modifier = Modifier
                    .clickable { onSectionSelected(section) }
                    .testTag("pivot_${section.name.lowercase()}")
            ) {
                Text(text = section.title)
            }
        }
    }
}

/**
 * Virtualization lifecycle states for pages inside the horizontal Zune Pivot container:
 * - [ACTIVE]: The currently visible tab or the incoming tab actively entering the viewport during a swipe.
 *   Renders immediately with full interactive fidelity and full progressive window limits.
 * - [ADJACENT_PREWARMED]: Immediate neighbor (`|page - settledPage| == 1`) pre-rendered in the background
 *   on idle frames after the active tab settles, using a compact first-screenful item window so swiping
 *   into the tab is instantaneous without overloading the UI thread.
 * - [DEFERRED_PREWARM]: Immediate neighbor within the window radius waiting for the active tab's initial
 *   frame to finish before background pre-rendering starts.
 * - [VIRTUALIZED_OUT]: Tab outside the `[active - windowRadius, active + windowRadius]` window; its heavy
 *   composable view tree is unmounted to minimize memory and UI-thread observation while preserving scroll state.
 */
enum class ZunePivotPageLifecycleState {
    ACTIVE,
    ADJACENT_PREWARMED,
    DEFERRED_PREWARM,
    VIRTUALIZED_OUT
}

/**
 * Snapshot of the windowed virtualization state across all pages in [ZuneSwipeablePivot].
 */
data class ZunePivotVirtualWindowSnapshot(
    val activePage: Int,
    val windowStartPage: Int,
    val windowEndPage: Int,
    val prewarmedNeighborPages: Set<Int>,
    val pageStates: Map<Int, ZunePivotPageLifecycleState>
) {
    fun stateForPage(page: Int): ZunePivotPageLifecycleState {
        return pageStates[page] ?: ZunePivotPageLifecycleState.VIRTUALIZED_OUT
    }

    fun shouldComposePageContent(page: Int): Boolean {
        return when (stateForPage(page)) {
            ZunePivotPageLifecycleState.ACTIVE,
            ZunePivotPageLifecycleState.ADJACENT_PREWARMED -> true
            ZunePivotPageLifecycleState.DEFERRED_PREWARM,
            ZunePivotPageLifecycleState.VIRTUALIZED_OUT -> false
        }
    }
}

/**
 * Resolves the [ZunePivotPageLifecycleState] for a single [page] inside the horizontal Pivot pager.
 */
fun resolveZunePivotPageLifecycleState(
    page: Int,
    currentPage: Int,
    settledPage: Int,
    targetPage: Int = currentPage,
    currentPageOffsetFraction: Float = 0f,
    isScrollInProgress: Boolean = false,
    prewarmedPages: Set<Int> = emptySet(),
    windowRadius: Int = 1,
    isFastScrubbing: Boolean = false
): ZunePivotPageLifecycleState {
    // During fast multi-tab scrubbing or rapid flights across unwarmed heavy lists, keep already-mounted
    // pages stable and defer inflating brand-new heavy pages until the pager settles so 3D motion stays 60/120fps.
    if (isFastScrubbing) {
        return when {
            page == settledPage -> ZunePivotPageLifecycleState.ACTIVE
            prewarmedPages.contains(page) -> ZunePivotPageLifecycleState.ADJACENT_PREWARMED
            else -> ZunePivotPageLifecycleState.DEFERRED_PREWARM
        }
    }

    if (page == currentPage || page == settledPage || page == targetPage) {
        return ZunePivotPageLifecycleState.ACTIVE
    }

    val continuousPage = currentPage + currentPageOffsetFraction
    if ((isScrollInProgress || currentPageOffsetFraction.absoluteValue > 0.01f) &&
        (page - continuousPage).absoluteValue <= 1.05f
    ) {
        return ZunePivotPageLifecycleState.ACTIVE
    }

    val minAnchor = minOf(currentPage, settledPage, targetPage)
    val maxAnchor = maxOf(currentPage, settledPage, targetPage)
    val distanceFromAnchorRange = when {
        page < minAnchor -> minAnchor - page
        page > maxAnchor -> page - maxAnchor
        else -> 0
    }

    if (distanceFromAnchorRange <= windowRadius) {
        return if (prewarmedPages.contains(page)) {
            ZunePivotPageLifecycleState.ADJACENT_PREWARMED
        } else {
            ZunePivotPageLifecycleState.DEFERRED_PREWARM
        }
    }

    return ZunePivotPageLifecycleState.VIRTUALIZED_OUT
}

/**
 * Computes the complete [ZunePivotVirtualWindowSnapshot] for [pageCount] tabs.
 */
fun computeZunePivotVirtualWindow(
    pageCount: Int,
    currentPage: Int,
    settledPage: Int,
    targetPage: Int = currentPage,
    currentPageOffsetFraction: Float = 0f,
    isScrollInProgress: Boolean = false,
    prewarmedPages: Set<Int> = emptySet(),
    windowRadius: Int = 1,
    isFastScrubbing: Boolean = false
): ZunePivotVirtualWindowSnapshot {
    val safeCount = pageCount.coerceAtLeast(1)
    val clampedCurrent = currentPage.coerceIn(0, safeCount - 1)
    val clampedSettled = settledPage.coerceIn(0, safeCount - 1)
    val clampedTarget = targetPage.coerceIn(0, safeCount - 1)
    val minAnchor = minOf(clampedCurrent, clampedSettled, clampedTarget)
    val maxAnchor = maxOf(clampedCurrent, clampedSettled, clampedTarget)
    val windowStart = (minAnchor - windowRadius).coerceAtLeast(0)
    val windowEnd = (maxAnchor + windowRadius).coerceAtMost(safeCount - 1)

    val states = HashMap<Int, ZunePivotPageLifecycleState>(safeCount)
    for (page in 0 until safeCount) {
        states[page] = resolveZunePivotPageLifecycleState(
            page = page,
            currentPage = clampedCurrent,
            settledPage = clampedSettled,
            targetPage = clampedTarget,
            currentPageOffsetFraction = currentPageOffsetFraction,
            isScrollInProgress = isScrollInProgress,
            prewarmedPages = prewarmedPages,
            windowRadius = windowRadius,
            isFastScrubbing = isFastScrubbing
        )
    }

    return ZunePivotVirtualWindowSnapshot(
        activePage = clampedCurrent,
        windowStartPage = windowStart,
        windowEndPage = windowEnd,
        prewarmedNeighborPages = prewarmedPages.filterTo(HashSet()) { it in windowStart..windowEnd && it != clampedSettled },
        pageStates = states
    )
}

/**
 * Provides the active [ZunePivotPageLifecycleState] to child screens (`ArtistsScreen`, `AlbumsScreen`, `SongsScreen`, etc.)
 * so adjacent background-prewarmed tabs can mount a compact initial viewport slice and expand to full capacity on activation.
 */
val LocalZunePivotPageLifecycleState = compositionLocalOf { ZunePivotPageLifecycleState.ACTIVE }

/**
 * Iconic Zune Pivot navigation component in Jetpack Compose:
 * Replaces standard button/tab navigation with full-screen horizontal swipe gestures
 * across top-level categories ('music', 'new', 'artists', 'albums', 'songs', 'playlists', 'settings').
 * Features real-time multi-layer parallax header tracking, authentic bleeding Metro typography,
 * intelligent horizontal content vs tab swipe disambiguation, Zune momentum snap fling behavior,
 * and a windowed lazy-loading virtualization strategy.
 */
@Composable
fun ZuneSwipeablePivot(
    pagerState: PagerState,
    modifier: Modifier = Modifier,
    sections: List<PivotSection> = PivotSection.entries,
    onSectionSelected: ((PivotSection) -> Unit)? = null,
    onHapticTriggered: ((ZunePivotHapticEvent, Int) -> Unit)? = null,
    playbackSettings: PlaybackSettings = PlaybackSettings(),
    onOpenPlaybackSettings: (() -> Unit)? = null,
    onToggleSkinMode: (() -> Unit)? = null,
    isOfflineMode: Boolean = false,
    offlineTrackCount: Int = 0,
    onToggleOfflineMode: (() -> Unit)? = null,
    headerModifier: Modifier = Modifier,
    windowRadius: Int = 1,
    pageContent: @Composable (PivotSection) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val hapticController = rememberZunePivotHapticController(onHapticTriggered = onHapticTriggered)
    val saveableStateHolder = rememberSaveableStateHolder()
    val horizontalContentRegistry = remember { ZuneHorizontalContentRegistry() }
    var activeGestureIntent by remember { mutableStateOf(ZuneHorizontalGestureIntent.UNDECIDED) }
    var isHeaderMultiTabScrubbing by remember { mutableStateOf(false) }
    var isMainMultiTabScrubbing by remember { mutableStateOf(false) }
    val isMultiTabScrubbing = isHeaderMultiTabScrubbing || isMainMultiTabScrubbing

    // Bind subtle tactile haptic feedback for swipe threshold ticks and pivot settled confirmation
    BindZunePivotHaptics(
        pagerState = pagerState,
        hapticController = hapticController
    )

    // Synchronize settled page changes with external section selection so root recomposition and
    // palette extraction never occur mid-swipe when crossing the 50% drag mark.
    LaunchedEffect(pagerState.settledPage) {
        onSectionSelected?.invoke(sections[pagerState.settledPage])
    }

    // Track which adjacent pages within [settledPage - windowRadius, settledPage + windowRadius]
    // have been pre-rendered in the background after the active page settles.
    var prewarmedNeighborPages by remember { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(pagerState.settledPage, pagerState.isScrollInProgress, isMultiTabScrubbing, sections.size, windowRadius) {
        val settled = pagerState.settledPage.coerceIn(0, (sections.size - 1).coerceAtLeast(0))
        // Immediately evict any previously prewarmed pages that fell outside the active window
        val retained = prewarmedNeighborPages.filterTo(LinkedHashSet()) { page ->
            (page - settled).absoluteValue in 1..windowRadius
        }
        if (retained.size != prewarmedNeighborPages.size) {
            prewarmedNeighborPages = retained
        }

        // Only pre-render missing adjacent tabs when the pager is completely idle after settling
        if (!pagerState.isScrollInProgress && !isMultiTabScrubbing) {
            // Give the settled page a brief idle frame to render smoothly before warming neighbors
            withFrameNanos { }
            for (distance in 1..windowRadius) {
                val nextNeighbor = settled + distance
                if (nextNeighbor in sections.indices && !prewarmedNeighborPages.contains(nextNeighbor)) {
                    withFrameNanos { }
                    prewarmedNeighborPages = prewarmedNeighborPages + nextNeighbor
                }
                val prevNeighbor = settled - distance
                if (prevNeighbor in sections.indices && !prewarmedNeighborPages.contains(prevNeighbor)) {
                    withFrameNanos { }
                    prewarmedNeighborPages = prewarmedNeighborPages + prevNeighbor
                }
            }
        }
    }

    // Read ONLY discrete page states (never per-frame currentPageOffsetFraction!) so HorizontalPager
    // and its slots do not recompose at 60–120Hz while the user swipes.
    val virtualWindow by remember(sections.size, windowRadius) {
        derivedStateOf {
            val isFlyingAcrossTabs = isMultiTabScrubbing ||
                (pagerState.isScrollInProgress && (pagerState.currentPage - pagerState.settledPage).absoluteValue >= 2)
            computeZunePivotVirtualWindow(
                pageCount = sections.size,
                currentPage = pagerState.currentPage,
                settledPage = pagerState.settledPage,
                targetPage = pagerState.targetPage,
                currentPageOffsetFraction = 0f,
                isScrollInProgress = pagerState.isScrollInProgress,
                prewarmedPages = prewarmedNeighborPages,
                windowRadius = windowRadius,
                isFastScrubbing = isFlyingAcrossTabs
            )
        }
    }

    CompositionLocalProvider(LocalZuneHorizontalContentRegistry provides horizontalContentRegistry) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(ZuneDarkBackground)
        ) {
            val activeSection = sections.getOrElse(pagerState.settledPage) { sections.first() }
            val isDuneSkin = playbackSettings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
            // Zune / DuneAmp Pivot Header with branding and bleeding panoramic typography
            Column(
                modifier = headerModifier
                    .fillMaxWidth()
                    .background(
                        if (isDuneSkin) {
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF1F1007),
                                    DuneSietchBasalt
                                )
                            )
                        } else {
                            Brush.verticalGradient(listOf(ZuneDarkBackground, ZuneDarkBackground))
                        }
                    )
                    .padding(top = 10.dp, bottom = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .graphicsLayer {
                                // Subtle 0.25x parallax drift on the top metadata strip during swipe
                                this.translationX = -pagerState.currentPageOffsetFraction * 18f * density
                            }
                            .then(
                                if (onToggleSkinMode != null) {
                                    Modifier.clickable {
                                        hapticController.performHeaderTap()
                                        onToggleSkinMode()
                                    }
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(if (isDuneSkin) CutCornerShape(3.dp) else CircleShape)
                                .background(if (isDuneSkin) DuneSpiceOrange else ZunePink)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(if (isDuneSkin) CutCornerShape(3.dp) else CircleShape)
                                .background(if (isDuneSkin) DunePoisonBlue else ZuneOrange)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = playbackSettings.activeSkinMode.brandHeader,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                            color = if (isDuneSkin) DuneErgSandstone else ZuneTextTertiary,
                            letterSpacing = if (isDuneSkin) 1.5.sp else 2.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("pivot_skin_brand_header")
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val subtitleCue = when (activeGestureIntent) {
                            ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL -> "// SCROLLING CONTENT"
                            ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH -> "// PIVOTING SECTION"
                            else -> if (isDuneSkin) {
                                "// ${activeSection.duneCode}"
                            } else {
                                "// ${activeSection.subtitle.uppercase()}"
                            }
                        }
                        Text(
                            text = subtitleCue,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                            color = when {
                                isDuneSkin -> DunePoisonBlue.copy(alpha = 0.92f)
                                activeGestureIntent == ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL -> PlexGold.copy(alpha = 0.9f)
                                else -> ZuneTextSecondary.copy(alpha = 0.7f)
                            },
                            fontSize = 8.sp,
                            letterSpacing = 1.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (onToggleOfflineMode != null) {
                            val offlineAccent = if (isDuneSkin) DuneSpiceOrange else Color(0xFFFFB300)
                            val onlineTint = if (isDuneSkin) DunePoisonBlue.copy(alpha = 0.85f) else ZuneTextSecondary
                            val iconBgColor by animateColorAsState(
                                targetValue = if (isOfflineMode) offlineAccent.copy(alpha = 0.22f) else Color.Transparent,
                                animationSpec = tween(220),
                                label = "offline_mode_bg"
                            )
                            val iconTintColor by animateColorAsState(
                                targetValue = if (isOfflineMode) offlineAccent else onlineTint,
                                animationSpec = tween(220),
                                label = "offline_mode_tint"
                            )
                            val offlineCd = androidx.compose.ui.res.stringResource(
                                if (isOfflineMode) com.example.R.string.offline_mode_icon_cd_offline
                                else com.example.R.string.offline_mode_icon_cd_online
                            )
                            IconButton(
                                onClick = {
                                    hapticController.performHeaderTap()
                                    onToggleOfflineMode()
                                },
                                modifier = Modifier.testTag("pivot_offline_mode_toggle_button")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(iconBgColor)
                                        .then(
                                            if (isOfflineMode) {
                                                Modifier.border(
                                                    width = 1.dp,
                                                    color = offlineAccent.copy(alpha = 0.85f),
                                                    shape = CircleShape
                                                )
                                            } else {
                                                Modifier.border(
                                                    width = 1.dp,
                                                    color = ZuneSurfaceHighlight.copy(alpha = 0.7f),
                                                    shape = CircleShape
                                                )
                                            }
                                        )
                                ) {
                                    Icon(
                                        imageVector = if (isOfflineMode) Icons.Default.CloudOff else Icons.Default.CloudDone,
                                        contentDescription = offlineCd,
                                        tint = iconTintColor,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }

                        val badgeShape = if (isDuneSkin) {
                            CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp, topEnd = 2.dp, bottomStart = 2.dp)
                        } else {
                            RoundedCornerShape(8.dp)
                        }
                        Surface(
                            color = if (isDuneSkin) Color(0xFF211209) else ZuneSurfaceHighlight.copy(alpha = 0.6f),
                            shape = badgeShape,
                            modifier = Modifier
                                .clip(badgeShape)
                                .then(
                                    if (isDuneSkin) {
                                        Modifier.border(
                                            width = 1.dp,
                                            brush = Brush.horizontalGradient(listOf(DuneSpiceOrange, DunePoisonBlue)),
                                            shape = badgeShape
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable(enabled = onOpenPlaybackSettings != null) {
                                    hapticController.performHeaderTap()
                                    onOpenPlaybackSettings?.invoke()
                                }
                                .testTag("pivot_playback_settings_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(if (isDuneSkin) CutCornerShape(2.dp) else CircleShape)
                                        .background(
                                            when {
                                                isDuneSkin -> DunePoisonBlue
                                                playbackSettings.selectedAtmosphere != AtmosphereType.NONE -> ZunePink
                                                else -> PlexGold
                                            }
                                        )
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                val badgeLabel = buildString {
                                    if (playbackSettings.bitPerfectStreamingEnabled) {
                                        append(if (isDuneSkin) "HOLTZMAN PURE" else "BIT-PERFECT")
                                    } else if (playbackSettings.selectedAtmosphere != AtmosphereType.NONE) {
                                        append(playbackSettings.selectedAtmosphere.tag.uppercase())
                                        if (playbackSettings.crossfadeEnabled) {
                                            append(" • ${playbackSettings.crossfadeDurationSeconds}S")
                                        }
                                    } else if (playbackSettings.crossfadeEnabled) {
                                        append("XFADE ${playbackSettings.crossfadeDurationSeconds}S")
                                    } else {
                                        append(if (isDuneSkin) "SPICE STREAM" else "DIRECT PLAY")
                                    }
                                }
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                                    color = if (isDuneSkin) DunePoisonBlue else PlexGold,
                                    fontSize = 9.sp,
                                    letterSpacing = 1.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Horizontal Panoramic Section Titles with Parallax Tracking, Bleed & Continuous Multi-Tab Scrub
                ZunePanoramicHeader(
                    pagerState = pagerState,
                    sections = sections,
                    isDuneSkin = isDuneSkin,
                    onMultiTabScrubStateChanged = { scrubbing -> isHeaderMultiTabScrubbing = scrubbing },
                    onTitleClick = { targetIndex ->
                        if (targetIndex != pagerState.currentPage) {
                            hapticController.performHeaderTap(targetIndex)
                        }
                        coroutineScope.launch {
                            pagerState.animateScrollToPage(
                                page = targetIndex,
                                animationSpec = spring(
                                    dampingRatio = 0.88f,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                        }
                    }
                )

                // Continuous Zune Panoramic Parallax Horizon Progress Track with Multi-Tab Scrub Stops
                ZunePanoramicParallaxHorizon(
                    pagerState = pagerState,
                    sectionCount = sections.size,
                    activeGestureIntent = activeGestureIntent,
                    isMultiTabScrubbing = isMultiTabScrubbing,
                    isDuneSkin = isDuneSkin
                )
            }

            // Custom Zune momentum-based snapping fling behavior
            val zuneFlingBehavior = rememberZunePivotFlingBehavior(pagerState = pagerState, maxPagesPerFlick = 2)

            // Windowed Virtualized Horizontal Pager with GPU-only 3D Back-to-Front Card Depth Swing:
            // - Zero per-frame recomposition via draw-phase LocalZunePivotPageOffsetProvider
            // - Deferred heavy-list hydration during rapid/multi-tab scrubs with instant Zune preview shell
            // - Idle-frame background prewarm of immediate neighbors for instant 1-tab swipes
            HorizontalPager(
                state = pagerState,
                flingBehavior = zuneFlingBehavior,
                userScrollEnabled = false,
                beyondViewportPageCount = windowRadius.coerceAtLeast(0),
                key = { page -> sections.getOrNull(page)?.name ?: "page_$page" },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .zuneDirectionalPagerInterceptor(
                        pagerState = pagerState,
                        maxPagesPerFlick = sections.size.coerceAtLeast(2),
                        onGestureIntentChanged = { intent -> activeGestureIntent = intent },
                        onMultiTabScrubStateChanged = { scrubbing -> isMainMultiTabScrubbing = scrubbing }
                    )
                    .testTag("pivot_horizontal_pager")
            ) { page ->
                val section = sections[page]
                val lifecycleState = virtualWindow.stateForPage(page)
                val shouldRenderContent = virtualWindow.shouldComposePageContent(page)
                // Stable lambda read ONLY inside Modifier.graphicsLayer so child composables NEVER recompose per frame!
                val pageOffsetProvider = remember(page, pagerState) {
                    { (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zunePivotPageParallax(page = page, pagerState = pagerState)
                            .testTag("pivot_page_slot_${section.name.lowercase()}")
                    ) {
                        if (shouldRenderContent) {
                            saveableStateHolder.SaveableStateProvider(key = section.name) {
                                CompositionLocalProvider(
                                    LocalZunePivotPageLifecycleState provides lifecycleState,
                                    LocalZunePivotPageIndex provides page,
                                    LocalZunePivotPageOffsetProvider provides pageOffsetProvider
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("pivot_active_or_prewarmed_${section.name.lowercase()}")
                                    ) {
                                        pageContent(section)
                                    }
                                }
                            }
                        } else {
                            ZuneDeferredTabPreviewShell(
                                section = section,
                                isDuneSkin = isDuneSkin,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("pivot_virtualized_placeholder_${section.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Ultra-lightweight (< 0.15ms) Zune Metro transition card rendered for unwarmed tabs while the user
 * glides rapidly across all tabs in 3D. Eliminates heavy LazyColumn/Coil frame drops mid-flight,
 * then hands off cleanly to the hydrated tab the instant the pager settles.
 */
@Composable
private fun ZuneDeferredTabPreviewShell(
    section: PivotSection,
    isDuneSkin: Boolean,
    modifier: Modifier = Modifier
) {
    val barColor = if (isDuneSkin) DuneErgSandstone.copy(alpha = 0.06f) else ZuneSurfaceHighlight.copy(alpha = 0.35f)
    val barSubtle = if (isDuneSkin) DuneSpiceOrange.copy(alpha = 0.04f) else ZuneSurface.copy(alpha = 0.55f)
    Column(
        modifier = modifier
            .background(ZuneDarkBackground)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = section.subtitle.lowercase(Locale.ROOT),
            style = MaterialTheme.typography.labelSmall,
            color = if (isDuneSkin) DunePoisonBlue.copy(alpha = 0.45f) else ZuneTextTertiary.copy(alpha = 0.55f),
            letterSpacing = 1.4.sp
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.72f)
                .height(14.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(barColor)
        )
        repeat(4) { idx ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(if (isDuneSkin) 4.dp else 8.dp))
                        .background(barSubtle)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (idx % 2 == 0) 0.62f else 0.48f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(barColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.34f)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(barSubtle)
                    )
                }
            }
        }
    }
}

@Composable
fun ZuneMultiModeVisualizer(
    mode: VisualizerMode,
    bands: List<Float>,
    onCycleMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onCycleMode() },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Visualizer Canvas (isolated in a hardware layer to avoid parent invalidations)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                },
            contentAlignment = Alignment.Center
        ) {
            when (mode) {
                VisualizerMode.SPECTRUM -> {
                    ZuneSpectrumVisualizer(
                        bands = bands,
                        modifier = Modifier.fillMaxWidth(0.92f),
                        barWidth = 6.dp,
                        barSpacing = 4.dp,
                        maxHeight = 44.dp
                    )
                }
                VisualizerMode.VU_METERS -> {
                    PlexampStereoVUMeter(
                        leftLevel = (bands.take(8).average().toFloat() * 1.2f).coerceIn(0.1f, 1f),
                        rightLevel = (bands.drop(8).average().toFloat() * 1.2f).coerceIn(0.1f, 1f),
                        modifier = Modifier.fillMaxWidth(0.88f)
                    )
                }
                VisualizerMode.OSCILLOSCOPE -> {
                    ZuneWaveformOscilloscope(
                        bands = bands,
                        modifier = Modifier.fillMaxWidth(0.92f)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Visualizer Mode Badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(ZuneSurfaceHighlight.copy(alpha = 0.5f))
                .padding(horizontal = 8.dp, vertical = 2.dp)
                .testTag("cycle_visualizer_button")
        ) {
            Icon(
                imageVector = when (mode) {
                    VisualizerMode.SPECTRUM -> Icons.Default.Equalizer
                    VisualizerMode.VU_METERS -> Icons.Default.Speed
                    VisualizerMode.OSCILLOSCOPE -> Icons.Default.GraphicEq
                },
                contentDescription = null,
                tint = PlexGold,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = mode.label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = ZuneTextSecondary,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "• TAP TO CYCLE",
                style = MaterialTheme.typography.labelSmall,
                color = ZuneTextTertiary,
                fontSize = 8.sp,
                letterSpacing = 0.5.sp
            )
        }
    }
}

@Composable
fun ZuneSpectrumVisualizer(
    bands: List<Float>,
    modifier: Modifier = Modifier,
    barWidth: Dp = 5.dp,
    barSpacing: Dp = 3.dp,
    maxHeight: Dp = 44.dp
) {
    val isDuneSkin = com.example.ui.theme.ZuneThemeColorController.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    Canvas(modifier = modifier.height(maxHeight)) {
        val totalWidth = bands.size * (barWidth.toPx() + barSpacing.toPx()) - barSpacing.toPx()
        val startX = (size.width - totalWidth) / 2f

        val gradient = Brush.verticalGradient(
            colors = if (isDuneSkin) {
                listOf(DunePoisonBlue, DuneErgSandstone, DuneSpiceOrange)
            } else {
                listOf(ZuneAmber, ZuneOrange, ZunePink)
            },
            startY = 0f,
            endY = size.height
        )

        bands.forEachIndexed { i, rawAmp ->
            val animatedAmp = rawAmp.coerceIn(0.08f, 1.0f)
            val barHeight = size.height * animatedAmp
            val x = startX + i * (barWidth.toPx() + barSpacing.toPx())
            val y = size.height - barHeight

            drawRoundRect(
                brush = gradient,
                topLeft = Offset(x, y),
                size = Size(barWidth.toPx(), barHeight),
                cornerRadius = CornerRadius(barWidth.toPx() / 2f, barWidth.toPx() / 2f)
            )
            if (isDuneSkin) {
                // High-contrast Water of Life Poison Blue peak cap
                drawRect(
                    color = DunePoisonBlue,
                    topLeft = Offset(x, (y - 3.dp.toPx()).coerceAtLeast(0f)),
                    size = Size(barWidth.toPx(), 2.dp.toPx())
                )
            }
        }
    }
}

@Composable
fun PlexampStereoVUMeter(
    leftLevel: Float,
    rightLevel: Float,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.height(44.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SingleVUDial(
            channelLabel = "L",
            level = leftLevel,
            modifier = Modifier.weight(1f)
        )
        SingleVUDial(
            channelLabel = "R",
            level = rightLevel,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun SingleVUDial(
    channelLabel: String,
    level: Float,
    modifier: Modifier = Modifier
) {
    val isDuneSkin = com.example.ui.theme.ZuneThemeColorController.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    Canvas(modifier = modifier.height(44.dp)) {
        // Dial container background
        drawRoundRect(
            color = if (isDuneSkin) Color(0xFF1A100A) else Color(0xFF16141D),
            topLeft = Offset(0f, 0f),
            size = size,
            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
        )

        // Subtle dial scale arc
        val arcCenter = Offset(size.width / 2f, size.height * 1.05f)
        val arcRadius = size.width * 0.7f

        // Draw meter scale ticks
        for (i in -4..4) {
            val angle = -90f + i * 15f
            val rad = angle * (PI / 180.0)
            val startR = arcRadius * 0.75f
            val endR = arcRadius * 0.95f
            val p1 = Offset(arcCenter.x + (startR * cos(rad)).toFloat(), arcCenter.y + (startR * sin(rad)).toFloat())
            val p2 = Offset(arcCenter.x + (endR * cos(rad)).toFloat(), arcCenter.y + (endR * sin(rad)).toFloat())
            val tickColor = when {
                isDuneSkin && i >= 2 -> DunePoisonBlue
                isDuneSkin -> DuneErgSandstone.copy(alpha = 0.65f)
                i >= 2 -> Color(0xFFFF4444)
                else -> Color(0xFF7A7585)
            }
            drawLine(
                color = tickColor,
                start = p1,
                end = p2,
                strokeWidth = 1.5.dp.toPx()
            )
        }

        // Needle deflector angle based on level (from -60 deg to +60 deg)
        val needleAngle = -60f + (level.coerceIn(0f, 1f) * 120f)
        val needleRad = (-90f + needleAngle) * (PI / 180.0)
        val needleLength = arcRadius * 0.88f
        val needleEnd = Offset(
            arcCenter.x + (needleLength * cos(needleRad)).toFloat(),
            arcCenter.y + (needleLength * sin(needleRad)).toFloat()
        )

        // Needle line
        drawLine(
            color = when {
                isDuneSkin && level > 0.75f -> DunePoisonBlue
                isDuneSkin -> DuneSpiceOrange
                level > 0.85f -> Color(0xFFFF5500)
                else -> Color(0xFFEC008C)
            },
            start = arcCenter,
            end = needleEnd,
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )

        // Pivot center cap
        drawCircle(
            color = if (isDuneSkin) DunePoisonBlue else Color(0xFF2B2636),
            radius = 4.dp.toPx(),
            center = arcCenter
        )
    }
}

@Composable
fun ZuneWaveformOscilloscope(
    bands: List<Float>,
    modifier: Modifier = Modifier
) {
    val isDuneSkin = com.example.ui.theme.ZuneThemeColorController.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    Canvas(modifier = modifier.height(44.dp)) {
        val midY = size.height / 2f
        val path = Path()
        val stepX = size.width / (bands.size + 1)

        path.moveTo(0f, midY)
        bands.forEachIndexed { i, amp ->
            val x = (i + 1) * stepX
            val sign = if (i % 2 == 0) 1f else -1f
            val y = midY + (sign * amp * (size.height / 2.3f))
            path.lineTo(x, y)
        }
        path.lineTo(size.width, midY)

        drawPath(
            path = path,
            brush = Brush.horizontalGradient(
                if (isDuneSkin) {
                    listOf(DuneSpiceOrange, DuneErgSandstone, DunePoisonBlue)
                } else {
                    listOf(ZunePink, ZuneOrange, PlexGold)
                }
            ),
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
fun ZuneMiniPlayer(
    playbackState: PlaybackState,
    onExpandNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleShuffle: (() -> Unit)? = null,
    onToggleRepeat: (() -> Unit)? = null,
    visible: Boolean = playbackState.currentTrack != null
) {
    val lastValidTrack = remember { androidx.compose.runtime.mutableStateOf(playbackState.currentTrack) }
    if (playbackState.currentTrack != null) {
        lastValidTrack.value = playbackState.currentTrack
    }
    val track = playbackState.currentTrack ?: lastValidTrack.value

    AnimatedVisibility(
        visible = visible && track != null,
        enter = slideInVertically(
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            initialOffsetY = { it }
        ) + slideInHorizontally(
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            initialOffsetX = { -(it * 0.06f).roundToInt() }
        ) + fadeIn(animationSpec = tween(200)),
        exit = slideOutVertically(
            animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
            targetOffsetY = { it }
        ) + slideOutHorizontally(
            animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
            targetOffsetX = { (it * 0.06f).roundToInt() }
        ) + fadeOut(animationSpec = tween(160)),
        modifier = modifier
    ) {
        val displayTrack = track ?: return@AnimatedVisibility
        val isDuneSkin = com.example.ui.theme.ZuneThemeColorController.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
        val miniPalette = com.example.ui.theme.ZuneThemeColorController.activeAlbumBackdropPalette
        val animatedMiniDominant by animateColorAsState(
            targetValue = if (isDuneSkin) DuneSpiceOrange else miniPalette.dominantColor,
            animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            label = "mini_player_dominant_tint"
        )
        val animatedMiniAmbient by animateColorAsState(
            targetValue = if (isDuneSkin) Color(0xFF1F1007) else miniPalette.deepAmbientColor,
            animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            label = "mini_player_ambient_tint"
        )
        val miniShape = if (isDuneSkin) {
            CutCornerShape(topStart = 16.dp, bottomEnd = 16.dp, topEnd = 4.dp, bottomStart = 4.dp)
        } else {
            RoundedCornerShape(18.dp)
        }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(miniShape)
                .then(
                    if (isDuneSkin) {
                        Modifier.border(
                            width = 1.2.dp,
                            brush = Brush.horizontalGradient(
                                listOf(DuneSpiceOrange, DunePoisonBlue, DuneErgSandstone)
                            ),
                            shape = miniShape
                        )
                    } else {
                        Modifier
                    }
                )
                .clickable { onExpandNowPlaying() }
                .testTag("mini_player"),
            color = if (isDuneSkin) Color(0xFF1A0E07) else ZuneSurfaceVariant,
            tonalElevation = 8.dp,
            shadowElevation = 12.dp
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(
                            if (isDuneSkin) {
                                listOf(
                                    DuneSpiceOrange.copy(alpha = 0.24f),
                                    Color(0xFF1A0E07),
                                    DunePoisonBlue.copy(alpha = 0.14f)
                                )
                            } else {
                                listOf(
                                    animatedMiniDominant.copy(alpha = 0.16f),
                                    animatedMiniAmbient.copy(alpha = 0.24f),
                                    Color.Transparent
                                )
                            }
                        )
                    )
            ) {
                Column {
                    val rawProgress = if (playbackState.durationMs > 0) {
                        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val progressState = animateFloatAsState(
                        targetValue = rawProgress,
                        animationSpec = tween(
                            durationMillis = 140,
                            easing = androidx.compose.animation.core.LinearEasing
                        ),
                        label = "mini_player_progress"
                    )

                    // Hardware-accelerated mini-player progress strip
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (isDuneSkin) 3.dp else 2.dp)
                            .graphicsLayer {
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                            .drawWithCache {
                                val activeBrush = Brush.horizontalGradient(
                                    if (isDuneSkin) {
                                        listOf(DuneSpiceOrange, DuneErgSandstone, DunePoisonBlue)
                                    } else {
                                        listOf(ZunePink, ZuneOrange, ZuneAmber)
                                    }
                                )
                                onDrawBehind {
                                    drawRect(color = ZuneSurfaceHighlight)
                                    val progWidth = (size.width * progressState.value).coerceIn(0f, size.width)
                                    if (progWidth > 0.5f) {
                                        drawRect(
                                            brush = activeBrush,
                                            size = Size(progWidth, size.height)
                                        )
                                        if (isDuneSkin) {
                                            drawCircle(
                                                color = DunePoisonBlue,
                                                radius = size.height * 0.95f,
                                                center = Offset(progWidth.coerceIn(2f, size.width - 2f), size.height / 2f)
                                            )
                                        }
                                    }
                                }
                            }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AnimatedContent(
                            targetState = displayTrack,
                            contentKey = { it.id },
                            transitionSpec = { zuneTrackChangeSlideTransition(isForward = true) },
                            modifier = Modifier.weight(1f),
                            label = "mini_player_track_slide"
                        ) { activeTrack ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val thumbShape = if (isDuneSkin) CutCornerShape(8.dp) else RoundedCornerShape(8.dp)
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(thumbShape)
                                        .then(
                                            if (isDuneSkin) {
                                                Modifier.border(
                                                    width = 1.dp,
                                                    color = DunePoisonBlue.copy(alpha = 0.7f),
                                                    shape = thumbShape
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .background(ZuneSurface)
                                ) {
                                    ZuneArtworkImage(
                                        primaryUrl = activeTrack.thumbUrl,
                                        contentDescription = activeTrack.album,
                                        modifier = Modifier.matchParentSize(),
                                        contentScale = ContentScale.Crop,
                                        artworkType = ZuneArtworkType.TRACK,
                                        ratingKey = activeTrack.ratingKey.ifBlank { activeTrack.id },
                                        title = activeTrack.title,
                                        artistName = activeTrack.artist,
                                        albumTitle = activeTrack.album
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .matchParentSize()
                                                .background(
                                                    Brush.linearGradient(
                                                        if (isDuneSkin) {
                                                            listOf(DuneSpiceOrange, DunePoisonBlue)
                                                        } else {
                                                            listOf(ZunePinkGlow, ZuneOrange)
                                                        }
                                                    )
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = activeTrack.title.take(1).uppercase(),
                                                color = ZuneWhite,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 18.sp
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (isDuneSkin) {
                                        Text(
                                            text = "STILLSUIT COMMS // SPICE LINK",
                                            fontFamily = DuneTelemetryFontFamily,
                                            color = DunePoisonBlue,
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.2.sp,
                                            maxLines = 1
                                        )
                                    }
                                    Text(
                                        text = activeTrack.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontFamily = if (isDuneSkin) DuneFontFamily else null,
                                        color = ZuneWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = activeTrack.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isDuneSkin) DuneErgSandstone else ZuneTextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "•  ${activeTrack.bitrate.split("•").firstOrNull()?.trim() ?: "FLAC"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                                            color = if (isDuneSkin) DunePoisonBlue else PlexGold,
                                            fontSize = 9.sp
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        if (onToggleShuffle != null) {
                            val controlShape = if (isDuneSkin) CutCornerShape(7.dp) else CircleShape
                            IconButton(
                                onClick = onToggleShuffle,
                                modifier = Modifier.testTag("mini_player_shuffle")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(controlShape)
                                        .background(
                                            if (playbackState.shuffle) {
                                                if (isDuneSkin) DunePoisonBlue.copy(alpha = 0.22f) else ZunePink.copy(alpha = 0.20f)
                                            } else {
                                                Color.Transparent
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shuffle,
                                        contentDescription = if (playbackState.shuffle) "Shuffle On" else "Shuffle Off",
                                        tint = if (playbackState.shuffle) {
                                            if (isDuneSkin) DunePoisonBlue else ZunePink
                                        } else {
                                            ZuneTextTertiary
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        val playBtnShape = if (isDuneSkin) CutCornerShape(10.dp) else CircleShape
                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier.testTag("mini_player_play_pause")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(playBtnShape)
                                    .background(
                                        if (isDuneSkin) {
                                            Brush.linearGradient(listOf(DuneSpiceOrange, Color(0xFF9E3A0E)))
                                        } else {
                                            Brush.linearGradient(listOf(ZuneSurfaceHighlight, ZuneSurfaceHighlight))
                                        }
                                    )
                                    .then(
                                        if (isDuneSkin) {
                                            Modifier.border(1.dp, DunePoisonBlue.copy(alpha = 0.75f), playBtnShape)
                                        } else {
                                            Modifier
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                    tint = ZuneWhite,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onNext,
                            modifier = Modifier.testTag("mini_player_next")
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "Next Track",
                                tint = if (isDuneSkin) DuneErgSandstone else ZuneTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        if (onToggleRepeat != null) {
                            val repeatShape = if (isDuneSkin) CutCornerShape(7.dp) else CircleShape
                            IconButton(
                                onClick = onToggleRepeat,
                                modifier = Modifier.testTag("mini_player_repeat")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(repeatShape)
                                        .background(
                                            if (playbackState.repeatMode != RepeatMode.OFF) {
                                                if (isDuneSkin) DunePoisonBlue.copy(alpha = 0.22f) else ZunePink.copy(alpha = 0.20f)
                                            } else {
                                                Color.Transparent
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (playbackState.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                        contentDescription = "Repeat ${playbackState.repeatMode.name}",
                                        tint = if (playbackState.repeatMode != RepeatMode.OFF) ZunePink else ZuneTextTertiary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

enum class ZuneArtworkType {
    ALBUM,
    ARTIST,
    TRACK
}

/**
 * Multi-Stage Smart Artwork Composable that:
 * 1. Immediately renders a Stage 1 low-resolution placeholder (from the persistent disk-based
 *    LRU cache [com.example.data.local.ArtworkDiskLruCache] or a fast 96x96–120x120 thumbnail URL)
 *    with a progressive blur-up transition while fetching full-resolution artwork.
 * 2. Concurrently fetches Stage 2 full-resolution artwork (from persistent disk LRU cache, Plex
 *    server, or free Internet music databases via [com.example.data.remote.OnlineArtworkClient])
 *    and smoothly crossfades it over the low-resolution placeholder.
 * 3. Persists both low-res and full-res images in [com.example.data.local.ArtworkDiskLruCache]
 *    (`filesDir/zune_persistent_artwork_lru_v1`) so metadata artwork survives app restarts.
 */
@Composable
fun ZuneArtworkImage(
    primaryUrl: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alpha: Float = 1f,
    artworkType: ZuneArtworkType = ZuneArtworkType.ALBUM,
    ratingKey: String = "",
    title: String = "",
    artistName: String = "",
    albumTitle: String = "",
    fallbackContent: @Composable () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var primaryFailed by remember(primaryUrl) {
        mutableStateOf(
            primaryUrl.isBlank() || com.example.data.remote.OnlineArtworkClient.hasServerUrlFailed(primaryUrl)
        )
    }

    val cacheKey = remember(artworkType, title, artistName, albumTitle) {
        when (artworkType) {
            ZuneArtworkType.ARTIST ->
                com.example.data.remote.OnlineArtworkClient.artistCacheKey(artistName.ifBlank { title })
            ZuneArtworkType.ALBUM ->
                com.example.data.remote.OnlineArtworkClient.albumCacheKey(artistName, albumTitle.ifBlank { title })
            ZuneArtworkType.TRACK ->
                com.example.data.remote.OnlineArtworkClient.trackCacheKey(artistName, albumTitle, title)
        }
    }

    val needsOnlineFallback = primaryUrl.isBlank() || primaryFailed

    // Scoped derived lookup only when primaryUrl is missing or failed so items with valid server art never observe resolvedUrlsFlow
    val onlineFallbackUrl by remember(needsOnlineFallback, cacheKey, artworkType, title, artistName, albumTitle) {
        derivedStateOf {
            if (!needsOnlineFallback) {
                null
            } else {
                com.example.data.remote.OnlineArtworkClient.resolvedUrlsFlow.value[cacheKey]
                    ?: when (artworkType) {
                        ZuneArtworkType.ARTIST ->
                            com.example.data.remote.OnlineArtworkClient.getCachedArtistArtwork(artistName.ifBlank { title })
                        ZuneArtworkType.ALBUM ->
                            com.example.data.remote.OnlineArtworkClient.getCachedAlbumArtwork(artistName, albumTitle.ifBlank { title })
                        ZuneArtworkType.TRACK ->
                            com.example.data.remote.OnlineArtworkClient.getCachedTrackArtwork(artistName, albumTitle, title)
                    }
            }
        }
    }

    val effectiveFullUrl = if (!primaryFailed && primaryUrl.isNotBlank()) {
        primaryUrl
    } else {
        onlineFallbackUrl.orEmpty()
    }

    val effectiveLowResUrl = remember(effectiveFullUrl) {
        com.example.data.remote.OnlineArtworkClient.buildLowResArtworkUrl(effectiveFullUrl)
    }

    // Fast in-memory check without global diskCacheGen observation; skip empty/corrupt files
    val cachedFullResFile = remember(cacheKey, effectiveFullUrl) {
        (com.example.data.remote.OnlineArtworkClient.getDiskCachedFile(cacheKey, ArtworkResolutionStage.FULL_RES)
            ?: com.example.data.remote.OnlineArtworkClient.getDiskCachedFileByUrl(effectiveFullUrl, ArtworkResolutionStage.FULL_RES))
            ?.takeIf { runCatching { it.exists() && it.isFile && it.length() > 0L }.getOrDefault(false) }
    }

    val cachedLowResFile = remember(cacheKey, effectiveLowResUrl) {
        cachedFullResFile
            ?: (com.example.data.remote.OnlineArtworkClient.getDiskCachedFile(cacheKey, ArtworkResolutionStage.LOW_RES)
                ?: com.example.data.remote.OnlineArtworkClient.getDiskCachedFileByUrl(effectiveLowResUrl, ArtworkResolutionStage.LOW_RES))
                ?.takeIf { runCatching { it.exists() && it.isFile && it.length() > 0L }.getOrDefault(false) }
    }

    var lowResLoaded by remember(effectiveLowResUrl, cachedLowResFile) {
        mutableStateOf(false)
    }
    var fullResLoaded by remember(effectiveFullUrl, cachedFullResFile) {
        mutableStateOf(false)
    }

    val fullResAnimatedAlpha by animateFloatAsState(
        targetValue = if (fullResLoaded) alpha else 0f,
        animationSpec = tween(durationMillis = if (cachedFullResFile != null) 90 else 220),
        label = "artwork_full_res_alpha"
    )

    val encodedHeaderMetaKey = remember(cacheKey) {
        com.example.data.remote.OnlineArtworkClient.encodeMetaKeyForHeader(cacheKey)
    }

    // Only mount lowResRequest if a local low-res file is already on disk while full-res is not yet cached,
    // avoiding launching two concurrent HTTP downloads for every visible artwork tile.
    val lowResRequest = remember(context, cachedFullResFile, cachedLowResFile) {
        if (cachedFullResFile != null || cachedLowResFile == null) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(cachedLowResFile)
                .size(96, 96)
                .precision(Precision.INEXACT)
                .allowHardware(false)
                .crossfade(false)
                .build()
        }
    }

    val fullResRequest = remember(context, cachedFullResFile, effectiveFullUrl, encodedHeaderMetaKey, artworkType) {
        val dataModel: Any? = cachedFullResFile ?: effectiveFullUrl.takeIf { it.isNotBlank() }
        val maxDecodeDim = if (artworkType == ZuneArtworkType.ARTIST) 720 else 512
        dataModel?.let { model ->
            ImageRequest.Builder(context)
                .data(model)
                .size(maxDecodeDim, maxDecodeDim)
                .precision(Precision.INEXACT)
                // Avoid HARDWARE bitmap conflicts during backdrop RenderEffect blur and pixel extraction
                .allowHardware(false)
                .apply {
                    if (encodedHeaderMetaKey.isNotEmpty()) {
                        addHeader(com.example.data.remote.OnlineArtworkClient.HEADER_META_KEY, encodedHeaderMetaKey)
                    }
                }
                .addHeader(com.example.data.remote.OnlineArtworkClient.HEADER_STAGE, ArtworkResolutionStage.FULL_RES.suffix)
                .crossfade(false)
                .build()
        }
    }

    val pageLifecycleState = LocalZunePivotPageLifecycleState.current

    LaunchedEffect(
        pageLifecycleState,
        primaryUrl,
        primaryFailed,
        ratingKey,
        title,
        artistName,
        albumTitle,
        onlineFallbackUrl,
        cachedFullResFile
    ) {
        if (pageLifecycleState == ZunePivotPageLifecycleState.ACTIVE &&
            cachedFullResFile == null &&
            (primaryUrl.isBlank() || primaryFailed) &&
            onlineFallbackUrl.isNullOrBlank()
        ) {
            when (artworkType) {
                ZuneArtworkType.ARTIST -> {
                    val artName = artistName.ifBlank { title }
                    if (artName.isNotBlank()) {
                        com.example.data.remote.OnlineArtworkClient.enqueueArtistLookup(
                            artistRatingKey = ratingKey,
                            artistName = artName
                        )
                    }
                }
                ZuneArtworkType.ALBUM -> {
                    val albTitle = albumTitle.ifBlank { title }
                    if (albTitle.isNotBlank() || artistName.isNotBlank()) {
                        com.example.data.remote.OnlineArtworkClient.enqueueAlbumLookup(
                            albumRatingKey = ratingKey,
                            albumTitle = albTitle,
                            artistName = artistName
                        )
                    }
                }
                ZuneArtworkType.TRACK -> {
                    if (title.isNotBlank() || albumTitle.isNotBlank() || artistName.isNotBlank()) {
                        com.example.data.remote.OnlineArtworkClient.enqueueTrackLookup(
                            trackRatingKey = ratingKey,
                            trackTitle = title,
                            artistName = artistName,
                            albumTitle = albumTitle
                        )
                    }
                }
            }
        }
    }

    val coroutineScope = rememberCoroutineScope()

    Box(modifier = modifier) {
        // Stage 0: Stylized Zune monogram/gradient fallback until low-res or full-res image is ready
        if (!lowResLoaded && !fullResLoaded) {
            fallbackContent()
        }

        // Stage 1: Immediate low-resolution placeholder (remains visible until full-res crossfade completes)
        if (lowResRequest != null && !fullResLoaded) {
            AsyncImage(
                model = lowResRequest,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
                alpha = alpha,
                onSuccess = {
                    lowResLoaded = true
                }
            )
        }

        // Stage 2: Full-resolution artwork
        if (fullResRequest != null) {
            AsyncImage(
                model = fullResRequest,
                contentDescription = contentDescription,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        this.alpha = fullResAnimatedAlpha
                    },
                contentScale = contentScale,
                onSuccess = { state ->
                    fullResLoaded = true
                    // Extract theme palette if this artwork is the active theme target, album backdrop, or artist backdrop
                    val activeKey = com.example.ui.theme.ZuneThemeColorController.activeArtworkSourceKey
                    val currentGradientArtist = com.example.ui.theme.ZuneThemeColorController.activeArtistGradientPalette.artistName
                    val resolvedArtistName = artistName.ifBlank { title }
                    if ((artworkType == ZuneArtworkType.TRACK || artworkType == ZuneArtworkType.ALBUM) &&
                        com.example.ui.theme.ZuneThemeColorController.matchesActiveAlbumBackdrop(
                            artistName = artistName,
                            albumTitle = albumTitle,
                            sourceKey = cacheKey
                        )
                    ) {
                        coroutineScope.launch {
                            try {
                                com.example.ui.theme.ZuneThemeColorController.onAlbumArtworkDrawableLoaded(
                                    artistName = artistName,
                                    albumTitle = albumTitle,
                                    sourceKey = cacheKey,
                                    drawable = state.result.drawable
                                )
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    if (artworkType == ZuneArtworkType.ARTIST &&
                        resolvedArtistName.isNotBlank() &&
                        (currentGradientArtist.isBlank() || currentGradientArtist.equals(resolvedArtistName, ignoreCase = true))
                    ) {
                        coroutineScope.launch {
                            try {
                                com.example.ui.theme.ZuneThemeColorController.onArtistArtworkDrawableLoaded(
                                    artistName = resolvedArtistName,
                                    sourceKey = cacheKey,
                                    drawable = state.result.drawable
                                )
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            }
                        }
                    } else if (activeKey.isNotEmpty() && activeKey.equals(cacheKey, ignoreCase = true)) {
                        coroutineScope.launch {
                            try {
                                com.example.ui.theme.ZuneThemeColorController.onArtworkDrawableLoaded(
                                    sourceKey = cacheKey,
                                    drawable = state.result.drawable
                                )
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            }
                        }
                    }
                },
                onError = {
                    fullResLoaded = false
                    if (effectiveFullUrl == primaryUrl && primaryUrl.isNotBlank()) {
                        com.example.data.remote.OnlineArtworkClient.markServerUrlFailed(primaryUrl)
                        primaryFailed = true
                    }
                }
            )
        }
    }
}

@Composable
fun ZuneAudioBadge(
    bitrate: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = ZuneSurfaceHighlight.copy(alpha = 0.6f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(PlexGold)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = bitrate.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = ZuneTextSecondary,
                letterSpacing = 1.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
}

/**
 * Standard Material 3 Pull-to-Refresh wrapper styled with Zune / Plexamp colors.
 * Allows users to pull down from the top of any screen to reload the active library and page content.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZunePullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: (() -> Unit)?,
    modifier: Modifier = Modifier,
    testTag: String = "zune_pull_to_refresh",
    content: @Composable BoxScope.() -> Unit
) {
    if (onRefresh == null) {
        Box(
            modifier = modifier.testTag(testTag),
            content = content
        )
        return
    }

    val pullToRefreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = pullToRefreshState,
        modifier = modifier.testTag(testTag),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullToRefreshState,
                isRefreshing = isRefreshing,
                containerColor = ZuneSurfaceVariant,
                color = ZunePink,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .testTag("${testTag}_indicator")
            )
        },
        content = content
    )
}

/**
 * Holds progressive rendering window state for large lists/grids so the UI only mounts an initial
 * chunk and expands smoothly as the user scrolls near the bottom.
 */
class ProgressiveListState(
    val visibleCount: Int,
    val totalCount: Int,
    val hasMore: Boolean,
    private val onExpandWindow: (Int) -> Unit
) {
    fun loadMore(step: Int = 50) {
        onExpandWindow((visibleCount + step).coerceAtMost(totalCount))
    }

    fun ensureIndexVisible(targetIndex: Int, buffer: Int = 30) {
        val required = (targetIndex + buffer).coerceAtMost(totalCount)
        if (required > visibleCount) {
            onExpandWindow(required)
        }
    }
}

/**
 * Progressively expands the visible item count for a [LazyListState] as the user scrolls near the end
 * of the currently rendered window, preventing initial composition stalls on large media lists.
 */
@Composable
fun rememberProgressiveLazyListLimit(
    listState: LazyListState,
    totalCount: Int,
    initialLimit: Int = 50,
    pageSize: Int = 50,
    prefetchThreshold: Int = 14,
    onReachedDatasetEnd: (() -> Unit)? = null
): ProgressiveListState {
    val pageLifecycleState = LocalZunePivotPageLifecycleState.current
    var currentLimit by remember {
        mutableIntStateOf(initialLimit.coerceAtLeast(pageSize))
    }

    LaunchedEffect(totalCount) {
        if (totalCount > 0 && currentLimit < initialLimit) {
            currentLimit = initialLimit
        }
    }

    // When pre-rendering in the background as an adjacent off-screen tab, mount only the first
    // screenful of items (14 items) to minimize UI thread work, then unlock full currentLimit on activation.
    val lifecycleCap = if (pageLifecycleState == ZunePivotPageLifecycleState.ADJACENT_PREWARMED) {
        14.coerceAtMost(currentLimit)
    } else {
        currentLimit
    }
    val effectiveVisibleCount = lifecycleCap.coerceAtMost(totalCount)
    val hasMoreLocal = effectiveVisibleCount < totalCount

    LaunchedEffect(listState, totalCount, pageSize, prefetchThreshold) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val renderedTotal = layoutInfo.totalItemsCount
            val hasScrolled = listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > 0 ||
                listState.isScrollInProgress
            Triple(lastVisible, renderedTotal, hasScrolled)
        }
            .distinctUntilChanged()
            .filter { (lastVisible, renderedTotal, hasScrolled) ->
                val visibleTarget = currentLimit.coerceAtMost(totalCount)
                hasScrolled && renderedTotal > 0 && (
                    lastVisible >= (visibleTarget - prefetchThreshold).coerceAtLeast(1) ||
                        lastVisible >= (renderedTotal - prefetchThreshold).coerceAtLeast(1)
                    )
            }
            .collect {
                val visibleTarget = currentLimit.coerceAtMost(totalCount)
                if (visibleTarget < totalCount) {
                    currentLimit = (currentLimit + pageSize).coerceAtMost(totalCount)
                } else {
                    onReachedDatasetEnd?.invoke()
                }
            }
    }

    return remember(effectiveVisibleCount, totalCount, hasMoreLocal) {
        ProgressiveListState(
            visibleCount = effectiveVisibleCount,
            totalCount = totalCount,
            hasMore = hasMoreLocal,
            onExpandWindow = { requested ->
                currentLimit = requested.coerceAtLeast(currentLimit).coerceAtMost(totalCount.coerceAtLeast(initialLimit))
            }
        )
    }
}

/**
 * Progressively expands the visible item count for a [LazyGridState] as the user scrolls near the end
 * of the currently rendered grid window.
 */
@Composable
fun rememberProgressiveLazyGridLimit(
    gridState: LazyGridState,
    totalCount: Int,
    initialLimit: Int = 40,
    pageSize: Int = 40,
    prefetchThreshold: Int = 12,
    onReachedDatasetEnd: (() -> Unit)? = null
): ProgressiveListState {
    val pageLifecycleState = LocalZunePivotPageLifecycleState.current
    var currentLimit by remember {
        mutableIntStateOf(initialLimit.coerceAtLeast(pageSize))
    }

    LaunchedEffect(totalCount) {
        if (totalCount > 0 && currentLimit < initialLimit) {
            currentLimit = initialLimit
        }
    }

    val lifecycleCap = if (pageLifecycleState == ZunePivotPageLifecycleState.ADJACENT_PREWARMED) {
        12.coerceAtMost(currentLimit)
    } else {
        currentLimit
    }
    val effectiveVisibleCount = lifecycleCap.coerceAtMost(totalCount)
    val hasMoreLocal = effectiveVisibleCount < totalCount

    LaunchedEffect(gridState, totalCount, pageSize, prefetchThreshold) {
        snapshotFlow {
            val layoutInfo = gridState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val renderedTotal = layoutInfo.totalItemsCount
            val hasScrolled = gridState.firstVisibleItemIndex > 0 ||
                gridState.firstVisibleItemScrollOffset > 0 ||
                gridState.isScrollInProgress
            Triple(lastVisible, renderedTotal, hasScrolled)
        }
            .distinctUntilChanged()
            .filter { (lastVisible, renderedTotal, hasScrolled) ->
                val visibleTarget = currentLimit.coerceAtMost(totalCount)
                hasScrolled && renderedTotal > 0 && (
                    lastVisible >= (visibleTarget - prefetchThreshold).coerceAtLeast(1) ||
                        lastVisible >= (renderedTotal - prefetchThreshold).coerceAtLeast(1)
                    )
            }
            .collect {
                val visibleTarget = currentLimit.coerceAtMost(totalCount)
                if (visibleTarget < totalCount) {
                    currentLimit = (currentLimit + pageSize).coerceAtMost(totalCount)
                } else {
                    onReachedDatasetEnd?.invoke()
                }
            }
    }

    return remember(effectiveVisibleCount, totalCount, hasMoreLocal) {
        ProgressiveListState(
            visibleCount = effectiveVisibleCount,
            totalCount = totalCount,
            hasMore = hasMoreLocal,
            onExpandWindow = { requested ->
                currentLimit = requested.coerceAtLeast(currentLimit).coerceAtMost(totalCount.coerceAtLeast(initialLimit))
            }
        )
    }
}

@Composable
fun ZuneProgressiveLoadingFooter(
    loadedCount: Int,
    totalCount: Int,
    onLoadMoreClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onLoadMoreClick != null) {
                    Modifier.clickable { onLoadMoreClick() }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("progressive_loading_footer"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = ZunePink
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = "Showing $loadedCount of $totalCount • Scroll for more",
            style = MaterialTheme.typography.labelSmall,
            color = ZuneTextSecondary,
            letterSpacing = 0.8.sp
        )
    }
}

