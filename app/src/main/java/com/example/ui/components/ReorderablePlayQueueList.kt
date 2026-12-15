package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.model.Track
import com.example.model.TrackBufferVisualState
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

/**
 * Smooth drag-to-reorder Play Queue list shared across portrait Now Playing,
 * landscape Dock Mode, and expanded Tablet/DAP inline queues.
 *
 * Dragging is initiated from each row's dedicated [Icons.Default.DragHandle] so vertical
 * scrolling and sheet swipe-to-dismiss gestures never collide with queue reordering.
 */
@Composable
fun ReorderablePlayQueueList(
    queue: List<Track>,
    activeIndex: Int,
    queueBufferStates: Map<String, TrackBufferVisualState> = emptyMap(),
    onSelectQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemoveQueueItem: (index: Int) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    scrollToActiveOnLaunch: Boolean = true
) {
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rowStepPx = remember(density) { with(density) { 64.dp.toPx() } }

    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }

    val latestQueue by rememberUpdatedState(queue)
    val latestOnMove by rememberUpdatedState(onMoveQueueItem)

    LaunchedEffect(scrollToActiveOnLaunch) {
        if (scrollToActiveOnLaunch && activeIndex in queue.indices) {
            listState.scrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.testTag("reorderable_play_queue_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        itemsIndexed(
            items = queue,
            key = { index, item -> "${item.ratingKey.ifBlank { item.id }}_$index" }
        ) { idx, qTrack ->
            val isCurrent = idx == activeIndex
            val isDragging = idx == draggingIndex
            val qKey = qTrack.ratingKey.ifBlank { qTrack.id }
            val bufState = queueBufferStates[qKey] ?: TrackBufferVisualState.NONE
            val dotColor = when (bufState) {
                TrackBufferVisualState.ORIGINAL_OR_OFFLINE -> ZuneGreen
                TrackBufferVisualState.HIGH_READY -> ZuneCyan
                TrackBufferVisualState.SURVIVAL_READY -> PlexGold
                TrackBufferVisualState.BUFFERING -> ZunePink
                TrackBufferVisualState.NONE -> Color.Transparent
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(if (isDragging) 12f else 0f)
                    .graphicsLayer {
                        if (isDragging) {
                            translationY = dragOffsetPx
                            scaleX = 1.02f
                            scaleY = 1.02f
                            shadowElevation = 18f
                        }
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        when {
                            isDragging -> ZunePink.copy(alpha = 0.24f)
                            isCurrent -> ZunePink.copy(alpha = 0.16f)
                            else -> Color.White.copy(alpha = 0.03f)
                        }
                    )
                    .border(
                        width = if (isDragging || isCurrent) 1.dp else 0.5.dp,
                        color = when {
                            isDragging -> ZunePink.copy(alpha = 0.78f)
                            isCurrent -> ZunePink.copy(alpha = 0.42f)
                            else -> Color.White.copy(alpha = 0.06f)
                        },
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelectQueueIndex(idx) }
                    .padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                    .testTag("queue_item_row_$idx"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Dedicated Drag Handle (consumes vertical drag so list/sheet gestures stay smooth)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pointerInput(idx, queue.size) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    draggingIndex = idx
                                    dragOffsetPx = 0f
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    if (draggingIndex < 0) return@detectVerticalDragGestures
                                    dragOffsetPx += dragAmount
                                    val maxIdx = latestQueue.lastIndex
                                    while (dragOffsetPx > rowStepPx * 0.62f && draggingIndex < maxIdx) {
                                        val nextIdx = draggingIndex + 1
                                        latestOnMove(draggingIndex, nextIdx)
                                        draggingIndex = nextIdx
                                        dragOffsetPx -= rowStepPx
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    while (dragOffsetPx < -rowStepPx * 0.62f && draggingIndex > 0) {
                                        val prevIdx = draggingIndex - 1
                                        latestOnMove(draggingIndex, prevIdx)
                                        draggingIndex = prevIdx
                                        dragOffsetPx += rowStepPx
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                onDragEnd = {
                                    draggingIndex = -1
                                    dragOffsetPx = 0f
                                },
                                onDragCancel = {
                                    draggingIndex = -1
                                    dragOffsetPx = 0f
                                }
                            )
                        }
                        .testTag("queue_drag_handle_$idx"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DragHandle,
                        contentDescription = stringResource(R.string.queue_drag_handle_cd),
                        tint = if (isDragging) ZuneWhite else ZuneTextTertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ZuneDarkBackground)
                ) {
                    ZuneArtworkImage(
                        primaryUrl = qTrack.thumbUrl,
                        contentDescription = qTrack.album,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        artworkType = ZuneArtworkType.TRACK,
                        ratingKey = qKey,
                        title = qTrack.title,
                        artistName = qTrack.artist,
                        albumTitle = qTrack.album
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(ZuneSurfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = qTrack.title.take(1).uppercase(),
                                color = ZuneTextSecondary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                    if (dotColor != Color.Transparent) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(3.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = qTrack.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isCurrent) ZunePink else ZuneWhite,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(qTrack.artist)
                            if (qTrack.album.isNotBlank()) append(" • ${qTrack.album}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (qTrack.smartShuffleReason.isNotBlank()) {
                        val isDjTag = qTrack.smartShuffleReason.startsWith("DJ ")
                        val chipColor = if (isDjTag) ZuneCyan else PlexGold
                        Spacer(modifier = Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(chipColor.copy(alpha = 0.14f))
                                .border(
                                    width = 0.5.dp,
                                    color = chipColor.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(5.dp)
                                )
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                .testTag("queue_item_reason_chip_$idx")
                        ) {
                            Text(
                                text = qTrack.smartShuffleReason,
                                style = MaterialTheme.typography.labelSmall,
                                color = chipColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.4.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                if (isCurrent) {
                    Text(
                        text = "NOW",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZunePink,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                } else {
                    IconButton(
                        onClick = { onRemoveQueueItem(idx) },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("queue_remove_item_$idx")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.queue_remove_item_cd),
                            tint = ZuneTextTertiary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
