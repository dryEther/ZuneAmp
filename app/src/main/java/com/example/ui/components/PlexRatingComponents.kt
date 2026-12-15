package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.model.PlexRating
import com.example.ui.animation.zuneHorizontalControl
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Interactive 5-star Plex rating slide control supporting 0.5-star precision (Plex 0..10 scale).
 * - Slide horizontally across the 5 stars to smoothly increase or decrease the rating in 0.5★ steps
 *   (slide all the way left to clear back to Unrated), with subtle haptic ticks on each step.
 * - Tap any star for quick full / half / clear stepping.
 */
@Composable
fun PlexStarRatingBar(
    userRating: Float,
    onRate: (Float) -> Unit,
    modifier: Modifier = Modifier,
    starSize: Dp = 22.dp,
    starSpacing: Dp = 4.dp,
    touchTargetSize: Dp = 48.dp,
    activeColor: Color = PlexGold,
    favoriteColor: Color? = null,
    inactiveColor: Color = ZuneTextTertiary.copy(alpha = 0.62f),
    allowHalfStars: Boolean = true,
    showNumericLabel: Boolean = true,
    compactSlider: Boolean = false,
    testTagPrefix: String = "plex_star_rating"
) {
    val normalizedRating = PlexRating.normalizePlexRating(userRating)
    val latestNormalizedRating by rememberUpdatedState(normalizedRating)
    val latestOnRate by rememberUpdatedState(onRate)
    val latestAllowHalfStars by rememberUpdatedState(allowHalfStars)

    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var isDragging by remember { mutableStateOf(false) }
    var dragPreviewRating by remember { mutableFloatStateOf(normalizedRating) }
    var trackWidthPx by remember { mutableIntStateOf(0) }

    val displayedRating = if (isDragging) dragPreviewRating else normalizedRating
    val resolvedActiveColor = if (favoriteColor != null && PlexRating.isFavoriteRating(displayedRating)) {
        favoriteColor
    } else {
        activeColor
    }
    val animatedFillFraction by animateFloatAsState(
        targetValue = (displayedRating / PlexRating.MAX_PLEX_RATING).coerceIn(0f, 1f),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = if (isDragging) Spring.StiffnessHigh else Spring.StiffnessMedium
        ),
        label = "plexRatingSliderFill"
    )
    val horizontalInsetDp = if (compactSlider) 6.dp else 8.dp
    val capsuleHeightDp = if (compactSlider) 34.dp else 40.dp
    val horizontalInsetPx = with(density) { horizontalInsetDp.toPx() }
    val activeThumbStarIndex = if (isDragging && displayedRating > 0f) {
        ceil(displayedRating / 2f).toInt().coerceIn(1, 5)
    } else {
        -1
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .heightIn(min = touchTargetSize.coerceAtLeast(48.dp))
                .zuneHorizontalControl("plex_star_slider_$testTagPrefix")
                .onSizeChanged { trackWidthPx = it.width }
                .pointerInput(testTagPrefix, horizontalInsetPx) {
                    val dragSlopPx = (viewConfiguration.touchSlop * 0.35f).coerceAtLeast(4f)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startX = down.position.x
                        val startY = down.position.y
                        val startRating = latestNormalizedRating

                        fun xToFraction(x: Float): Float {
                            val innerWidth = (trackWidthPx.toFloat() - horizontalInsetPx * 2f).coerceAtLeast(1f)
                            return ((x - horizontalInsetPx) / innerWidth).coerceIn(0f, 1f)
                        }

                        var didSlide = false
                        var lastSteppedRating = startRating
                        var abortedForVerticalScroll = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break

                            if (!change.pressed) {
                                break
                            }

                            val dx = change.position.x - startX
                            val dy = change.position.y - startY

                            if (!didSlide) {
                                if (abs(dy) > viewConfiguration.touchSlop && abs(dy) > abs(dx) * 1.4f) {
                                    abortedForVerticalScroll = true
                                    break
                                }
                                if (abs(dx) >= dragSlopPx && abs(dx) >= abs(dy) * 0.75f) {
                                    didSlide = true
                                    isDragging = true
                                    val stepped = PlexRating.ratingFromDragFraction(
                                        fraction = xToFraction(change.position.x),
                                        allowHalfStars = latestAllowHalfStars
                                    )
                                    dragPreviewRating = stepped
                                    if (stepped != lastSteppedRating) {
                                        lastSteppedRating = stepped
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    change.consume()
                                }
                            } else {
                                change.consume()
                                val stepped = PlexRating.ratingFromDragFraction(
                                    fraction = xToFraction(change.position.x),
                                    allowHalfStars = latestAllowHalfStars
                                )
                                dragPreviewRating = stepped
                                if (stepped != lastSteppedRating) {
                                    lastSteppedRating = stepped
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }

                        if (didSlide) {
                            isDragging = false
                            val finalRating = dragPreviewRating
                            if (finalRating != startRating) {
                                latestOnRate(finalRating)
                            }
                        } else if (!abortedForVerticalScroll && trackWidthPx > 0) {
                            val tapFraction = xToFraction(startX)
                            val tappedStar = (tapFraction * 5f).toInt().plus(1).coerceIn(1, 5)
                            val nextRating = PlexRating.nextRatingOnStarTap(
                                currentPlexRating = startRating,
                                starIndex1To5 = tappedStar,
                                allowHalfStars = latestAllowHalfStars
                            )
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            latestOnRate(nextRating)
                        }
                    }
                }
                .testTag("${testTagPrefix}_bar")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(starSpacing, Alignment.CenterHorizontally),
                modifier = Modifier
                    .height(capsuleHeightDp)
                    .clip(RoundedCornerShape(999.dp))
                    .drawBehind {
                        if (isDragging && animatedFillFraction > 0.005f) {
                            val fillWidth = (size.width * animatedFillFraction).coerceIn(0f, size.width)
                            val radius = size.height / 2f
                            drawRoundRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        resolvedActiveColor.copy(alpha = 0.24f),
                                        resolvedActiveColor.copy(alpha = 0.08f)
                                    ),
                                    startX = 0f,
                                    endX = fillWidth.coerceAtLeast(1f)
                                ),
                                topLeft = Offset.Zero,
                                size = Size(width = fillWidth, height = size.height),
                                cornerRadius = CornerRadius(radius, radius)
                            )
                        }
                    }
                    .padding(horizontal = horizontalInsetDp)
            ) {
                for (starIndex in 1..5) {
                    val fillState = PlexRating.starFillState(displayedRating, starIndex)
                    val iconVector = when (fillState) {
                        PlexRating.StarFillState.FULL -> Icons.Default.Star
                        PlexRating.StarFillState.HALF -> Icons.AutoMirrored.Filled.StarHalf
                        PlexRating.StarFillState.EMPTY -> Icons.Default.StarOutline
                    }
                    val tint by animateColorAsState(
                        targetValue = if (fillState != PlexRating.StarFillState.EMPTY) resolvedActiveColor else inactiveColor,
                        label = "plexStarTint_$starIndex"
                    )
                    val targetScale = when {
                        isDragging && starIndex == activeThumbStarIndex -> 1.24f
                        fillState != PlexRating.StarFillState.EMPTY -> 1.04f
                        else -> 0.94f
                    }
                    val scale by animateFloatAsState(
                        targetValue = targetScale,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "plexStarScale_$starIndex"
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(starSize + 2.dp)
                            .testTag("${testTagPrefix}_star_$starIndex")
                    ) {
                        Icon(
                            imageVector = iconVector,
                            contentDescription = stringResource(R.string.plex_rating_star_cd, starIndex),
                            tint = tint,
                            modifier = Modifier
                                .size(starSize)
                                .scale(scale)
                        )
                    }
                }
            }
        }

        if (showNumericLabel) {
            Spacer(modifier = Modifier.width(8.dp))
            val labelText = if (displayedRating > 0f) {
                PlexRating.formatStarsNumber(displayedRating)
            } else {
                "—"
            }
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelMedium,
                color = if (displayedRating > 0f) resolvedActiveColor else ZuneTextTertiary,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                modifier = Modifier.testTag("${testTagPrefix}_label")
            )
        }
    }
}

/**
 * Compact golden Plex star pill (e.g. `★ 4.5`) displayed on rated tracks, albums, and artists.
 * Renders nothing when [userRating] <= 0f to keep unrated rows uncluttered.
 */
@Composable
fun PlexRatingCompactBadge(
    userRating: Float,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val normalized = PlexRating.normalizePlexRating(userRating)
    if (normalized <= 0f) return

    val numeric = PlexRating.formatStarsNumber(normalized)
    val badgeCd = stringResource(R.string.plex_rating_badge_cd, PlexRating.formatStarsLabel(normalized))
    val baseModifier = modifier
        .clip(RoundedCornerShape(999.dp))
        .background(PlexGold.copy(alpha = 0.16f))
        .border(0.75.dp, PlexGold.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
        .then(
            if (onClick != null) {
                Modifier.clickable(onClick = onClick)
            } else {
                Modifier
            }
        )
        .padding(horizontal = 6.dp, vertical = 2.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = baseModifier
    ) {
        Icon(
            imageVector = Icons.Default.Star,
            contentDescription = badgeCd,
            tint = PlexGold,
            modifier = Modifier.size(11.dp)
        )
        Text(
            text = numeric,
            style = MaterialTheme.typography.labelSmall,
            color = PlexGold,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp
        )
    }
}

/**
 * Compact interactive pill button showing current Plex star rating (or "Rate" when unrated),
 * ideal for tight surfaces like Dock Mode or Now Playing action strips.
 */
@Composable
fun PlexRatingPillButton(
    userRating: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "plex_rating_pill_button"
) {
    val normalized = PlexRating.normalizePlexRating(userRating)
    val isRated = normalized > 0f
    val label = if (isRated) PlexRating.formatStarsNumber(normalized) else "Rate"

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (isRated) PlexGold.copy(alpha = 0.18f) else ZuneSurfaceVariant.copy(alpha = 0.72f),
        modifier = modifier
            .height(34.dp)
            .border(
                width = 1.dp,
                color = if (isRated) PlexGold.copy(alpha = 0.55f) else ZuneWhite.copy(alpha = 0.16f),
                shape = RoundedCornerShape(999.dp)
            )
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 11.dp)
        ) {
            Icon(
                imageVector = if (isRated) Icons.Default.Star else Icons.Default.StarOutline,
                contentDescription = stringResource(R.string.plex_rating_open_picker_cd),
                tint = if (isRated) PlexGold else ZuneTextSecondary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (isRated) PlexGold else ZuneTextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}

/**
 * Full-precision Plex rating modal dialog with 0.5-star interactive bar, quick presets,
 * Clear Rating button, and Plex Media Server sync indicator.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlexRatingPickerDialog(
    title: String,
    subtitle: String,
    currentRating: Float,
    onRate: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val normalized = PlexRating.normalizePlexRating(currentRating)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler(onBack = onDismiss)

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ZuneSurface,
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .widthIn(max = 420.dp)
                .border(1.dp, PlexGold.copy(alpha = 0.30f), RoundedCornerShape(24.dp))
                .testTag("plex_rating_picker_dialog")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.plex_rating_title).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = PlexGold,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("plex_rating_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.plex_rating_close_cd),
                            tint = ZuneTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneTextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = if (normalized > 0f) {
                        PlexRating.formatStarsLabel(normalized)
                    } else {
                        stringResource(R.string.plex_rating_unrated)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (normalized > 0f) PlexGold else ZuneTextTertiary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("plex_rating_dialog_value")
                )

                Spacer(modifier = Modifier.height(8.dp))

                PlexStarRatingBar(
                    userRating = normalized,
                    onRate = { selected ->
                        onRate(selected)
                    },
                    starSize = 34.dp,
                    touchTargetSize = 48.dp,
                    showNumericLabel = false,
                    testTagPrefix = "plex_rating_dialog"
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = stringResource(R.string.plex_rating_tap_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = ZuneTextTertiary
                )

                Spacer(modifier = Modifier.height(16.dp))

                val presets = listOf(2f, 4f, 6f, 8f, 9f, 10f)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    presets.forEach { presetValue ->
                        val isSelected = normalized == presetValue
                        Surface(
                            onClick = { onRate(presetValue) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (isSelected) PlexGold else ZuneSurfaceHighlight,
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("plex_rating_preset_${presetValue.toInt()}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            ) {
                                Text(
                                    text = PlexRating.formatStarsLabel(presetValue),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) Color.Black else ZuneTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(ZuneSurfaceVariant)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = null,
                        tint = PlexGold,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = stringResource(R.string.plex_rating_sync_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextSecondary
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = {
                            onRate(PlexRating.UNRATED)
                            onDismiss()
                        },
                        enabled = normalized > 0f,
                        modifier = Modifier.testTag("plex_rating_clear_button")
                    ) {
                        Text(
                            text = stringResource(R.string.plex_rating_clear),
                            color = if (normalized > 0f) ZuneTextSecondary else ZuneTextTertiary
                        )
                    }

                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("plex_rating_done_button")
                    ) {
                        Text(
                            text = stringResource(R.string.plex_rating_done),
                            color = PlexGold,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
