package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.remote.YouTubeVideoSearchClient
import com.example.data.remote.YouTubeVideoSearchState
import com.example.model.PlexRating
import com.example.model.Track
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Ultra-minimal TikTok / YouTube Shorts-inspired overlay rendered over [YouTubeImmersiveVideoBackground]
 * so the music video remains almost completely unobstructed in both portrait and landscape orientations.
 *
 * Layout:
 * - Full-screen touch surface: tap to toggle play/pause & wake controls; swipe left/up for Next, right/down for Previous.
 * - Top-left: subtle auto-fading Collapse chevron.
 * - Right-edge vertical rail: translucent icon-only actions (Exit Immersive, Favorite/5★, Switch Video, Sync, Audio).
 * - Bottom-left: compact 2-line track title & artist with dark shadow (no background box).
 * - Bottom edge: razor-thin interactive scrubber bar that thickens smoothly while dragging.
 */
@Composable
fun YouTubeImmersiveShortsOverlay(
    track: Track,
    videoState: YouTubeVideoSearchState,
    accentColor: Color,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    trackPositionMs: Long,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSearchVideo: (query: String?, forceRefresh: Boolean) -> Unit,
    onSelectVideo: (videoId: String, saveAsDefault: Boolean) -> Unit,
    onRequestSyncVideoToTrack: () -> Unit,
    onVideoPlaybackStarted: () -> Unit,
    onReturnToAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var showVideoPicker by remember(track.id) { mutableStateOf(false) }
    var wakeNonce by remember { mutableIntStateOf(1) }
    var controlsAwake by remember { mutableStateOf(true) }
    var centerPlayPulseNonce by remember { mutableIntStateOf(0) }
    var showCenterPlayPulse by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableLongStateOf(positionMs) }

    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestOnTogglePlayPause by rememberUpdatedState(onTogglePlayPause)
    val latestOnNext by rememberUpdatedState(onNext)
    val latestOnPrevious by rememberUpdatedState(onPrevious)

    // System back closes picker first, otherwise seamlessly returns to Audio mode preserving progress
    BackHandler(enabled = true) {
        if (showVideoPicker) {
            keyboardController?.hide()
            showVideoPicker = false
        } else {
            onReturnToAudio()
        }
    }

    LaunchedEffect(wakeNonce, isScrubbing, showVideoPicker) {
        if (isScrubbing || showVideoPicker) {
            controlsAwake = true
        } else {
            controlsAwake = true
            delay(3200L)
            controlsAwake = false
        }
    }

    LaunchedEffect(centerPlayPulseNonce) {
        if (centerPlayPulseNonce > 0) {
            showCenterPlayPulse = true
            delay(650L)
            showCenterPlayPulse = false
        }
    }

    val railAlpha by animateFloatAsState(
        targetValue = when {
            showVideoPicker -> 0f
            controlsAwake -> 0.94f
            else -> 0.38f
        },
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "shorts_rail_alpha"
    )
    val topBarAlpha by animateFloatAsState(
        targetValue = when {
            showVideoPicker -> 0f
            controlsAwake -> 0.90f
            else -> 0.24f
        },
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "shorts_top_alpha"
    )
    val metaAlpha by animateFloatAsState(
        targetValue = when {
            showVideoPicker -> 0f
            controlsAwake -> 0.96f
            else -> 0.56f
        },
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "shorts_meta_alpha"
    )

    val isEffectivelyFavorited = track.isFavorite || PlexRating.isFavoriteRating(track.userRating)
    val safeDurationMs = durationMs.coerceAtLeast(1L)
    val displayedPosMs = if (isScrubbing) scrubPreviewMs else positionMs.coerceIn(0L, safeDurationMs)
    val progressFraction = (displayedPosMs.toFloat() / safeDurationMs.toFloat()).coerceIn(0f, 1f)

    val swipeThresholdPx = with(density) { 64.dp.toPx() }
    val textShadow = remember {
        Shadow(
            color = Color.Black.copy(alpha = 0.85f),
            offset = Offset(0f, 2f),
            blurRadius = 8f
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("youtube_immersive_shorts_overlay")
    ) {
        val isLandscape = maxWidth > maxHeight
        val isShortLandscape = isLandscape && maxHeight < 460.dp
        // 1. Full-screen unobstructed Shorts gesture canvas (tap = Play/Pause + wake, swipe = Next/Prev)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(track.id) {
                    val tapSlopPx = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startX = down.position.x
                        val startY = down.position.y
                        var lastX = startX
                        var lastY = startY
                        var movedPastSlop = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            lastX = change.position.x
                            lastY = change.position.y
                            val dx = lastX - startX
                            val dy = lastY - startY
                            if (!movedPastSlop && (abs(dx) > tapSlopPx || abs(dy) > tapSlopPx)) {
                                movedPastSlop = true
                            }
                            if (!change.pressed) break
                        }

                        val totalDx = lastX - startX
                        val totalDy = lastY - startY
                        val absDx = abs(totalDx)
                        val absDy = abs(totalDy)

                        if (!movedPastSlop) {
                            wakeNonce += 1
                            centerPlayPulseNonce += 1
                            latestOnTogglePlayPause()
                        } else if (absDx >= swipeThresholdPx && absDx >= absDy) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            wakeNonce += 1
                            if (totalDx < 0f) latestOnNext() else latestOnPrevious()
                        } else if (absDy >= swipeThresholdPx * 1.15f && absDy > absDx) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            wakeNonce += 1
                            if (totalDy < 0f) latestOnNext() else latestOnPrevious()
                        }
                    }
                }
                .testTag("immersive_shorts_gesture_canvas")
        )

        // Subtle bottom-only readability gradient so white title & hairline scrubber stay legible
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(148.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.62f)
                        )
                    )
                )
        )

        // 2. Brief animated center play/pause pulse icon when tapping canvas
        AnimatedVisibility(
            visible = showCenterPlayPulse,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.78f, animationSpec = tween(140)),
            exit = fadeOut(tween(260)) + scaleOut(targetScale = 1.15f, animationSpec = tween(260)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.48f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (latestIsPlaying) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = stringResource(
                        if (latestIsPlaying) R.string.immersive_video_tap_play_cd else R.string.immersive_video_tap_pause_cd
                    ),
                    tint = ZuneWhite,
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        // 2B. Subtle floating search / retry pill only while searching or when no video was found
        if (!showVideoPicker && (videoState.isSearching || (videoState.results.isEmpty() && !videoState.errorMessage.isNullOrBlank()))) {
            Surface(
                color = Color.Black.copy(alpha = 0.62f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .testTag("immersive_video_status_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (videoState.isSearching) {
                        CircularProgressIndicator(
                            color = accentColor,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.youtube_searching),
                            style = MaterialTheme.typography.labelMedium,
                            color = ZuneWhite
                        )
                    } else {
                        Text(
                            text = videoState.errorMessage ?: stringResource(R.string.youtube_no_results),
                            style = MaterialTheme.typography.labelMedium,
                            color = ZuneWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = stringResource(R.string.youtube_retry_search),
                            style = MaterialTheme.typography.labelMedium,
                            color = ZuneCyan,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable { onSearchVideo(null, true) }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("immersive_video_retry_button")
                        )
                    }
                }
            }
        }

        // 3. Minimal Top-Left Collapse Chevron
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(start = 10.dp, top = if (isShortLandscape) 4.dp else 8.dp)
                .graphicsLayer { alpha = topBarAlpha }
        ) {
            ShortsRailIconButton(
                icon = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(R.string.immersive_video_collapse_cd),
                tint = ZuneWhite,
                onClick = onCollapse,
                testTag = "collapse_now_playing_button",
                iconSize = 26.dp
            )
        }

        // 4. Right-Edge TikTok / Shorts Vertical Icon Rail (Audio, Favorite, Switch Video, Sync)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(
                    end = if (isLandscape) 14.dp else 10.dp,
                    bottom = if (isShortLandscape) 18.dp else 28.dp
                )
                .graphicsLayer { alpha = railAlpha }
                .testTag("immersive_shorts_action_rail"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (isShortLandscape) 4.dp else 8.dp)
        ) {
            // Seamlessly switch back to Plex Audio keeping current progress
            ShortsRailIconButton(
                icon = Icons.Default.Headphones,
                contentDescription = stringResource(R.string.youtube_switch_to_audio),
                tint = PlexGold,
                onClick = onReturnToAudio,
                testTag = "youtube_resume_song_button"
            )

            // Quick Favorite / 5★ unified toggle
            ShortsRailIconButton(
                icon = if (isEffectivelyFavorited) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = stringResource(R.string.immersive_video_favorite_cd),
                tint = if (isEffectivelyFavorited) ZunePink else ZuneWhite,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    wakeNonce += 1
                    onToggleFavorite()
                },
                testTag = "immersive_shorts_favorite_button"
            )

            // Switch alternate music video (persists chosen default)
            ShortsRailIconButton(
                icon = Icons.Default.VideoLibrary,
                contentDescription = stringResource(R.string.youtube_switch_video),
                tint = ZuneWhite,
                onClick = {
                    wakeNonce += 1
                    showVideoPicker = true
                },
                testTag = "youtube_open_picker_button"
            )

            // Sync video playback to song position
            ShortsRailIconButton(
                icon = Icons.Default.Sync,
                contentDescription = stringResource(
                    R.string.youtube_sync_to_song,
                    formatVideoTimestamp(trackPositionMs)
                ),
                tint = ZuneCyan,
                onClick = {
                    wakeNonce += 1
                    onRequestSyncVideoToTrack()
                    onVideoPlaybackStarted()
                },
                testTag = "youtube_sync_to_song_button"
            )
        }

        // 5. Bottom-Left Compact Metadata (Title + Artist + subtle time while awake/scrubbing)
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(
                    start = 16.dp,
                    end = 74.dp,
                    bottom = if (isShortLandscape) 18.dp else 26.dp
                )
                .graphicsLayer { alpha = metaAlpha }
                .testTag("immersive_shorts_metadata"),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    shadow = textShadow,
                    fontWeight = FontWeight.Bold
                ),
                color = ZuneWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall.copy(
                        shadow = textShadow,
                        fontWeight = FontWeight.Medium
                    ),
                    color = ZuneWhite.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (controlsAwake || isScrubbing) {
                    Text(
                        text = "${formatVideoTimestamp(displayedPosMs)} / ${formatVideoTimestamp(safeDurationMs)}",
                        style = MaterialTheme.typography.labelSmall.copy(shadow = textShadow),
                        color = ZuneWhite.copy(alpha = 0.76f),
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }
            }
        }

        // 6. Bottom-Edge Razor-Thin Interactive Hairline Scrubber
        ShortsHairlineScrubber(
            progressFraction = progressFraction,
            accentColor = accentColor,
            isScrubbing = isScrubbing,
            onScrubStart = { fraction ->
                isScrubbing = true
                wakeNonce += 1
                scrubPreviewMs = (fraction * safeDurationMs).toLong().coerceIn(0L, safeDurationMs)
            },
            onScrubMove = { fraction ->
                scrubPreviewMs = (fraction * safeDurationMs).toLong().coerceIn(0L, safeDurationMs)
            },
            onScrubEnd = { fraction ->
                val targetMs = (fraction * safeDurationMs).toLong().coerceIn(0L, safeDurationMs)
                scrubPreviewMs = targetMs
                isScrubbing = false
                wakeNonce += 1
                onSeekTo(targetMs)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
        )

        // 7. On-Demand Video Switcher Overlay (when user taps Switch Video from right rail)
        AnimatedVisibility(
            visible = showVideoPicker,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxSize()
        ) {
            ShortsVideoPickerModal(
                track = track,
                videoState = videoState,
                accentColor = accentColor,
                onDismiss = {
                    keyboardController?.hide()
                    showVideoPicker = false
                },
                onSearch = onSearchVideo,
                onSelectVideo = { videoId ->
                    onSelectVideo(videoId, true)
                    showVideoPicker = false
                }
            )
        }
    }
}

@Composable
private fun ShortsRailIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    testTag: String,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.34f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun ShortsHairlineScrubber(
    progressFraction: Float,
    accentColor: Color,
    isScrubbing: Boolean,
    onScrubStart: (Float) -> Unit,
    onScrubMove: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnMove by rememberUpdatedState(onScrubMove)
    val latestOnEnd by rememberUpdatedState(onScrubEnd)

    val trackHeight by animateDpAsState(
        targetValue = if (isScrubbing) 6.dp else 2.5.dp,
        animationSpec = tween(durationMillis = 150),
        label = "shorts_scrubber_height"
    )
    val scrubberCd = stringResource(R.string.immersive_video_scrubber_cd)

    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .height(28.dp)
            .semantics { contentDescription = scrubberCd }
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var lastFraction = (down.position.x / widthPx.toFloat()).coerceIn(0f, 1f)
                    down.consume()
                    latestOnStart(lastFraction)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                            ?: break
                        lastFraction = (change.position.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        change.consume()
                        if (!change.pressed) {
                            latestOnEnd(lastFraction)
                            break
                        } else {
                            latestOnMove(lastFraction)
                        }
                    }
                }
            }
            .testTag("immersive_shorts_scrubber")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp)
                .height(trackHeight)
                .background(Color.White.copy(alpha = 0.24f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                    .height(trackHeight)
                    .background(accentColor)
            )
        }
    }
}

@Composable
private fun ShortsVideoPickerModal(
    track: Track,
    videoState: YouTubeVideoSearchState,
    accentColor: Color,
    onDismiss: () -> Unit,
    onSearch: (query: String?, forceRefresh: Boolean) -> Unit,
    onSelectVideo: (videoId: String) -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    var queryDraft by remember(track.id) {
        mutableStateOf(
            videoState.query.ifBlank {
                YouTubeVideoSearchClient.buildSmartSearchQuery(track.title, track.artist)
            }
        )
    }
    val selectedVideo = remember(videoState.results, videoState.selectedVideoId) {
        videoState.results.firstOrNull { it.videoId == videoState.selectedVideoId }
            ?: videoState.results.firstOrNull()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(Color(0xFF0A0A0E).copy(alpha = 0.97f))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("youtube_picker_overlay"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.youtube_picker_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("youtube_close_picker_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.youtube_close_picker),
                        tint = ZuneWhite,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.youtube_search_action),
                    tint = ZuneTextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (queryDraft.isBlank()) {
                        Text(
                            text = stringResource(R.string.youtube_search_placeholder),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = queryDraft,
                        onValueChange = { queryDraft = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = ZuneWhite,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        cursorBrush = SolidColor(accentColor),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                keyboardController?.hide()
                                onSearch(queryDraft.trim(), true)
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("youtube_search_input")
                    )
                }
                IconButton(
                    onClick = {
                        keyboardController?.hide()
                        onSearch(queryDraft.trim().ifBlank { null }, true)
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("youtube_search_submit_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.youtube_search_action),
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            val cleanBaseQuery = remember(track.id) {
                YouTubeVideoSearchClient.cleanMusicMetadata(track.title) + " " +
                    YouTubeVideoSearchClient.cleanMusicMetadata(track.artist)
                        .split(",", "&", ";")
                        .firstOrNull()
                        .orEmpty()
                        .trim()
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val quickVariants = listOf(
                    stringResource(R.string.youtube_filter_official) to "official music video",
                    stringResource(R.string.youtube_filter_lyric) to "lyric video",
                    stringResource(R.string.youtube_filter_live) to "live performance",
                    stringResource(R.string.youtube_filter_acoustic) to "acoustic"
                )
                quickVariants.forEach { (label, suffix) ->
                    val active = queryDraft.contains(suffix, ignoreCase = true)
                    Surface(
                        color = if (active) accentColor.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (active) accentColor.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.12f)
                        ),
                        modifier = Modifier.clickable {
                            keyboardController?.hide()
                            val refined = "${cleanBaseQuery.trim()} $suffix".trim()
                            queryDraft = refined
                            onSearch(refined, true)
                        }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) ZuneWhite else ZuneTextSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .testTag("youtube_results_list"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                items(
                    items = videoState.results,
                    key = { it.videoId }
                ) { item ->
                    YouTubeVideoResultRow(
                        result = item,
                        isSelected = item.videoId == selectedVideo?.videoId,
                        isSavedDefault = item.videoId == videoState.savedDefaultVideoId,
                        isKnownBlocked = !item.isEmbeddable,
                        accentColor = accentColor,
                        onClick = { onSelectVideo(item.videoId) }
                    )
                }
            }
        }
    }
}
