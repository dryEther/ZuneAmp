package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.remote.SyncedLyricLine
import com.example.model.AppSkinMode
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.Track
import com.example.ui.animation.zuneTilt
import com.example.ui.animation.zuneTrackChangeSlideTransition
import com.example.ui.components.ZuneArtworkImage
import com.example.ui.components.ZuneArtworkType
import com.example.ui.components.formatTime
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneFontFamily
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.DuneTelemetryFontFamily
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlin.math.abs

/**
 * Minimalist yet glamorous Car Mode experience for ZuneAmp.
 *
 * Designed like a luxury OLED automotive cockpit: deep velvet obsidian backdrop washed in
 * slow-breathing album-color silk light, a subtle cabin ambient light hairline along the top edge,
 * oversized glanceable typography, eyes-free swipe-to-skip artwork gestures, sculptural 76dp–100dp
 * transport medallions, and a clean distraction-free glowing progress ribbon. Adapts seamlessly
 * between horizontal dashboard mounts and vertical portrait car mounts.
 */
@Composable
internal fun NowPlayingCarModeOverlay(
    track: Track,
    playbackState: PlaybackState,
    playbackSettings: PlaybackSettings,
    animatedDominantColor: Color,
    animatedSecondaryColor: Color,
    animatedTertiaryGlow: Color,
    preParsedSyncedLyrics: List<SyncedLyricLine>,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleDjMode: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onExitCarMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDuneSkin = playbackSettings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    val clockText = rememberLiveClockText()
    val liveLyric = remember(preParsedSyncedLyrics, playbackState.positionMs / 400L) {
        resolveCurrentSyncedLyric(preParsedSyncedLyrics, playbackState.positionMs)
    }
    var showCarQueue by remember { mutableStateOf(false) }

    BackHandler(enabled = showCarQueue) {
        showCarQueue = false
    }

    val ambientTransition = rememberInfiniteTransition(label = "carModeAmbient")
    val ambientBreath by ambientTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(4200, easing = FastOutSlowInEasing),
            repeatMode = AnimRepeatMode.Reverse
        ),
        label = "carModeBreath"
    )

    val obsidianBase = if (isDuneSkin) Color(0xFF070403) else Color(0xFF050408)
    val accentPrimary = if (isDuneSkin) DuneSpiceOrange else ZunePink
    val accentSecondary = if (isDuneSkin) DuneErgSandstone else ZuneOrange
    val accentHighlight = if (isDuneSkin) DunePoisonBlue else ZunePinkGlow

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(obsidianBase)
            .drawBehind {
                // Slow-breathing volumetric silk aura pulled from the current album's palette
                val maxDim = size.maxDimension.coerceAtLeast(1f)
                val primaryAlpha = if (playbackState.isPlaying) 0.28f * ambientBreath else 0.16f
                val secondaryAlpha = if (playbackState.isPlaying) 0.20f * (2f - ambientBreath) else 0.11f

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            animatedDominantColor.copy(alpha = primaryAlpha.coerceIn(0f, 0.42f)),
                            animatedTertiaryGlow.copy(alpha = (primaryAlpha * 0.45f).coerceIn(0f, 0.24f)),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.24f, size.height * 0.46f),
                        radius = maxDim * 0.65f
                    ),
                    radius = maxDim * 0.65f,
                    center = Offset(size.width * 0.24f, size.height * 0.46f)
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            animatedSecondaryColor.copy(alpha = secondaryAlpha.coerceIn(0f, 0.34f)),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.82f, size.height * 0.68f),
                        radius = maxDim * 0.58f
                    ),
                    radius = maxDim * 0.58f,
                    center = Offset(size.width * 0.82f, size.height * 0.68f)
                )
            }
            .testTag("now_playing_car_mode_root")
    ) {
        val isLandscape = maxWidth > maxHeight
        val compactLandscape = isLandscape && maxHeight < 420.dp

        // Luxury Cabin Top Ambient Light Strip (subtle hairline glow across the top edge)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color.Transparent,
                        0.20f to animatedDominantColor.copy(alpha = 0.75f),
                        0.50f to accentHighlight.copy(alpha = 0.95f),
                        0.80f to accentSecondary.copy(alpha = 0.75f),
                        1.0f to Color.Transparent
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(
                    horizontal = if (isLandscape) 26.dp else 22.dp,
                    vertical = if (compactLandscape) 8.dp else 14.dp
                ),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // =====================================================================
            // MINIMAL LUXURY TOP BAR: Tabular Clock + Ambient Pill + Effortless Exit
            // =====================================================================
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = clockText,
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                        fontSize = if (compactLandscape) 24.sp else 28.sp,
                        fontWeight = FontWeight.ExtraLight,
                        letterSpacing = (-0.5).sp,
                        color = ZuneWhite,
                        modifier = Modifier.testTag("car_mode_clock")
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(
                                width = 0.8.dp,
                                color = accentHighlight.copy(alpha = 0.38f),
                                shape = RoundedCornerShape(50)
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(accentHighlight)
                        )
                        Text(
                            text = if (isDuneSkin) "COCKPIT" else stringResource(R.string.now_playing_car_mode_label),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.6.sp,
                            color = ZuneWhite.copy(alpha = 0.86f)
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(ZuneCyan.copy(alpha = 0.12f))
                            .border(
                                width = 0.8.dp,
                                color = ZuneCyan.copy(alpha = 0.42f),
                                shape = RoundedCornerShape(50)
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("car_mode_android_auto_badge")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(ZuneCyan)
                        )
                        Text(
                            text = stringResource(R.string.android_auto_ready_badge),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                            color = ZuneCyan
                        )
                    }
                }

                // High-contrast, generous Exit Car Mode button
                Surface(
                    color = Color.White.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onExitCarMode)
                        .testTag("car_mode_exit_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.now_playing_car_mode_exit_cd),
                            tint = ZuneWhite,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.now_playing_car_mode_exit),
                            style = MaterialTheme.typography.labelLarge,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp
                        )
                    }
                }
            }

            // =====================================================================
            // MAIN COCKPIT STAGE (ADAPTIVE LANDSCAPE DASHBOARD vs PORTRAIT MOUNT)
            // =====================================================================
            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = if (compactLandscape) 4.dp else 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left: Floating Sculptural Artwork with Swipe-to-Skip
                    CarModeArtworkMedallion(
                        track = track,
                        isPlaying = playbackState.isPlaying,
                        isBuffering = playbackState.isBuffering,
                        isDuneSkin = isDuneSkin,
                        dominantColor = animatedDominantColor,
                        accentGlow = accentHighlight,
                        breathFactor = ambientBreath,
                        onSwipeNext = onNext,
                        onSwipePrevious = onPrevious,
                        modifier = Modifier
                            .weight(0.38f)
                            .fillMaxHeight()
                    )

                    // Right: Hero Title + Minimal Progress + Giant Transport + 4 Utility Pills
                    Column(
                        modifier = Modifier
                            .weight(0.62f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceEvenly
                    ) {
                        CarModeTrackTypography(
                            track = track,
                            liveLyric = liveLyric,
                            isDuneSkin = isDuneSkin,
                            accentColor = accentHighlight,
                            centered = false,
                            compact = compactLandscape
                        )

                        CarModeLuminousProgressBar(
                            positionMs = playbackState.positionMs,
                            durationMs = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs,
                            accentStart = accentPrimary,
                            accentEnd = accentSecondary,
                            onSeekTo = onSeekTo
                        )

                        CarModeTransportRow(
                            isPlaying = playbackState.isPlaying,
                            isDuneSkin = isDuneSkin,
                            accentStart = accentPrimary,
                            accentEnd = accentSecondary,
                            skipButtonSize = if (compactLandscape) 68.dp else 76.dp,
                            playButtonSize = if (compactLandscape) 82.dp else 94.dp,
                            onPrevious = onPrevious,
                            onTogglePlayPause = onTogglePlayPause,
                            onNext = onNext
                        )

                        CarModeUtilityPillRow(
                            isFavorite = track.isFavorite,
                            shuffle = playbackState.shuffle,
                            djMode = playbackState.djMode,
                            isGuestDjEnabled = playbackState.isGuestDjEnabled,
                            skinMode = playbackSettings.activeSkinMode,
                            accentPrimary = accentPrimary,
                            onToggleFavorite = { onToggleFavorite(track) },
                            onToggleShuffle = onToggleShuffle,
                            onCycleDjMode = onCycleDjMode,
                            onOpenQueue = { showCarQueue = true }
                        )
                    }
                }
            } else {
                // Portrait Car Mount Layout
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = 12.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CarModeArtworkMedallion(
                        track = track,
                        isPlaying = playbackState.isPlaying,
                        isBuffering = playbackState.isBuffering,
                        isDuneSkin = isDuneSkin,
                        dominantColor = animatedDominantColor,
                        accentGlow = accentHighlight,
                        breathFactor = ambientBreath,
                        onSwipeNext = onNext,
                        onSwipePrevious = onPrevious,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(vertical = 8.dp)
                    )

                    CarModeTrackTypography(
                        track = track,
                        liveLyric = liveLyric,
                        isDuneSkin = isDuneSkin,
                        accentColor = accentHighlight,
                        centered = true,
                        compact = false
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    CarModeLuminousProgressBar(
                        positionMs = playbackState.positionMs,
                        durationMs = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs,
                        accentStart = accentPrimary,
                        accentEnd = accentSecondary,
                        onSeekTo = onSeekTo
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    CarModeTransportRow(
                        isPlaying = playbackState.isPlaying,
                        isDuneSkin = isDuneSkin,
                        accentStart = accentPrimary,
                        accentEnd = accentSecondary,
                        skipButtonSize = 76.dp,
                        playButtonSize = 100.dp,
                        onPrevious = onPrevious,
                        onTogglePlayPause = onTogglePlayPause,
                        onNext = onNext
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    CarModeUtilityPillRow(
                        isFavorite = track.isFavorite,
                        shuffle = playbackState.shuffle,
                        djMode = playbackState.djMode,
                        isGuestDjEnabled = playbackState.isGuestDjEnabled,
                        skinMode = playbackSettings.activeSkinMode,
                        accentPrimary = accentPrimary,
                        onToggleFavorite = { onToggleFavorite(track) },
                        onToggleShuffle = onToggleShuffle,
                        onCycleDjMode = onCycleDjMode,
                        onOpenQueue = { showCarQueue = true }
                    )
                }
            }
        }

        // =========================================================================
        // HIGH-CONTRAST OVERSIZED CAR QUEUE OVERLAY (64dp TAPPABLE ROWS)
        // =========================================================================
        AnimatedVisibility(
            visible = showCarQueue,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { it / 2 }
            ) + fadeIn(tween(200)),
            exit = slideOutVertically(
                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                targetOffsetY = { it / 2 }
            ) + fadeOut(tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(obsidianBase.copy(alpha = 0.96f))
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 22.dp, vertical = 14.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.now_playing_car_queue_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )

                        Surface(
                            color = Color.White.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(50))
                                .clickable { showCarQueue = false }
                                .testTag("car_mode_queue_close_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close queue",
                                    tint = ZuneWhite,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Close",
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        itemsIndexed(
                            items = playbackState.queue,
                            key = { index, item -> "${item.id}_car_$index" }
                        ) { index, item ->
                            val isCurrent = index == playbackState.queueIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(68.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (isCurrent) accentPrimary.copy(alpha = 0.22f)
                                        else Color.White.copy(alpha = 0.05f)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isCurrent) accentHighlight.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.08f),
                                        shape = RoundedCornerShape(16.dp)
                                    )
                                    .clickable {
                                        onSelectQueueIndex(index)
                                        showCarQueue = false
                                    }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ZuneDarkBackground)
                                ) {
                                    ZuneArtworkImage(
                                        primaryUrl = item.thumbUrl,
                                        contentDescription = item.album,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                        artworkType = ZuneArtworkType.TRACK,
                                        ratingKey = item.ratingKey.ifBlank { item.id },
                                        title = item.title,
                                        artistName = item.artist,
                                        albumTitle = item.album
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Brush.linearGradient(listOf(accentPrimary, accentSecondary))),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = item.title.take(1).uppercase(),
                                                color = ZuneWhite,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isCurrent) accentHighlight else ZuneWhite,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = item.artist,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ZuneTextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (isCurrent) {
                                    Text(
                                        text = "PLAYING",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accentHighlight,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp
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

@Composable
private fun CarModeArtworkMedallion(
    track: Track,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isDuneSkin: Boolean,
    dominantColor: Color,
    accentGlow: Color,
    breathFactor: Float,
    onSwipeNext: () -> Unit,
    onSwipePrevious: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val animatedOffset by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "carArtworkSwipeOffset"
    )
    val artShape = if (isDuneSkin) CutCornerShape(26.dp) else RoundedCornerShape(28.dp)

    Box(
        modifier = modifier
            .pointerInput(track.id) {
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        totalDrag += dragAmount
                        dragOffsetPx = (totalDrag * 0.35f).coerceIn(-90f, 90f)
                    },
                    onDragEnd = {
                        if (abs(totalDrag) > 110f) {
                            if (totalDrag < 0f) onSwipeNext() else onSwipePrevious()
                        }
                        dragOffsetPx = 0f
                    },
                    onDragCancel = { dragOffsetPx = 0f }
                )
            }
            .drawBehind {
                val haloRadius = (size.minDimension * 0.62f * if (isPlaying) breathFactor else 0.92f).coerceAtLeast(1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            dominantColor.copy(alpha = if (isPlaying) 0.44f else 0.22f),
                            accentGlow.copy(alpha = if (isPlaying) 0.16f else 0.06f),
                            Color.Transparent
                        ),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = haloRadius
                    ),
                    radius = haloRadius,
                    center = Offset(size.width / 2f, size.height / 2f)
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight(0.88f)
                .aspectRatio(1f, matchHeightConstraintsFirst = true)
                .graphicsLayer {
                    translationX = animatedOffset
                    rotationZ = (animatedOffset / 90f) * 3.5f
                }
                .clip(artShape)
                .border(
                    width = 1.5.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.30f),
                            accentGlow.copy(alpha = 0.45f),
                            Color.White.copy(alpha = 0.10f)
                        )
                    ),
                    shape = artShape
                )
                .background(ZuneSurfaceVariant)
                .testTag("car_mode_artwork")
        ) {
            ZuneArtworkImage(
                primaryUrl = track.thumbUrl,
                contentDescription = stringResource(R.string.now_playing_car_mode_swipe_hint),
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                artworkType = ZuneArtworkType.TRACK,
                ratingKey = track.ratingKey.ifBlank { track.id },
                title = track.title,
                artistName = track.artist,
                albumTitle = track.album
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Brush.linearGradient(listOf(ZunePinkGlow, ZuneOrange))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = track.title.take(1).uppercase(),
                        color = ZuneWhite,
                        fontSize = 68.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (isBuffering) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = accentGlow)
                }
            }
        }
    }
}

@Composable
private fun CarModeTrackTypography(
    track: Track,
    liveLyric: String?,
    isDuneSkin: Boolean,
    accentColor: Color,
    centered: Boolean,
    compact: Boolean
) {
    val alignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    val textAlign = if (centered) TextAlign.Center else TextAlign.Start

    AnimatedContent(
        targetState = track,
        contentKey = { it.id },
        transitionSpec = { zuneTrackChangeSlideTransition(isForward = true) },
        modifier = Modifier.fillMaxWidth(),
        label = "car_mode_typography"
    ) { activeTrack ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = alignment,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // In Car Mode, Track Title is the primary glanceable headline
            Text(
                text = activeTrack.title,
                style = MaterialTheme.typography.headlineLarge,
                fontFamily = if (isDuneSkin) DuneFontFamily else null,
                fontSize = if (compact) 26.sp else 32.sp,
                lineHeight = if (compact) 30.sp else 36.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                color = ZuneWhite,
                textAlign = textAlign,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("car_mode_track_title")
            )

            Text(
                text = if (isDuneSkin) activeTrack.artist.uppercase() else activeTrack.artist.lowercase(),
                style = MaterialTheme.typography.titleLarge,
                fontFamily = if (isDuneSkin) DuneFontFamily else null,
                fontSize = if (compact) 19.sp else 22.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = if (isDuneSkin) 1.sp else (-0.4).sp,
                color = accentColor,
                textAlign = textAlign,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("car_mode_artist_name")
            )

            val subline = liveLyric?.takeIf { it.isNotBlank() } ?: activeTrack.album
            Text(
                text = subline,
                style = MaterialTheme.typography.bodyMedium,
                color = ZuneWhite.copy(alpha = if (!liveLyric.isNullOrBlank()) 0.72f else 0.48f),
                fontSize = if (compact) 13.sp else 14.sp,
                fontWeight = if (!liveLyric.isNullOrBlank()) FontWeight.Medium else FontWeight.Normal,
                textAlign = textAlign,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun CarModeLuminousProgressBar(
    positionMs: Long,
    durationMs: Long,
    accentStart: Color,
    accentEnd: Color,
    onSeekTo: (Long) -> Unit
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val progress = if (isScrubbing) {
        scrubFraction
    } else {
        (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    }
    val displayedPositionMs = if (isScrubbing) {
        (scrubFraction * safeDuration).toLong()
    } else {
        positionMs
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .pointerInput(safeDuration) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        isScrubbing = true
                        scrubFraction = (down.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (!change.pressed) {
                                onSeekTo((scrubFraction * safeDuration).toLong())
                                isScrubbing = false
                                break
                            }
                            scrubFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        }
                    }
                }
                .testTag("car_mode_progress_bar")
        ) {
            val pad = 8.dp.toPx()
            val trackW = (size.width - pad * 2f).coerceAtLeast(1f)
            val cy = size.height / 2f
            val trackH = 6.dp.toPx()
            val fillW = trackW * progress

            // Unplayed frosted rail
            drawRoundRect(
                color = Color.White.copy(alpha = 0.14f),
                topLeft = Offset(pad, cy - trackH / 2f),
                size = Size(trackW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
            )

            // Soft luminous under-glow
            if (fillW > 1f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(accentStart.copy(alpha = 0.34f), accentEnd.copy(alpha = 0.34f)),
                        startX = pad,
                        endX = pad + trackW
                    ),
                    topLeft = Offset(pad, cy - trackH * 1.15f),
                    size = Size(fillW, trackH * 2.3f),
                    cornerRadius = CornerRadius(trackH, trackH)
                )

                // Active gradient beam
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(accentStart, accentEnd),
                        startX = pad,
                        endX = pad + trackW
                    ),
                    topLeft = Offset(pad, cy - trackH / 2f),
                    size = Size(fillW, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                )
            }

            // Crisp glowing playhead orb
            val thumbRadius = if (isScrubbing) 9.dp.toPx() else 6.5.dp.toPx()
            drawCircle(
                color = ZuneWhite,
                radius = thumbRadius,
                center = Offset(pad + fillW, cy)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTime(displayedPositionMs),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = ZuneWhite.copy(alpha = 0.78f)
            )
            Text(
                text = formatTime(durationMs),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = ZuneTextTertiary
            )
        }
    }
}

@Composable
private fun CarModeTransportRow(
    isPlaying: Boolean,
    isDuneSkin: Boolean,
    accentStart: Color,
    accentEnd: Color,
    skipButtonSize: Dp,
    playButtonSize: Dp,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val mainShape = if (isDuneSkin) CutCornerShape(26.dp) else CircleShape
    val skipShape = if (isDuneSkin) CutCornerShape(20.dp) else CircleShape

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Oversized Previous Medallion
        Box(
            modifier = Modifier
                .size(skipButtonSize)
                .clip(skipShape)
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), skipShape)
                .zuneTilt(scaleDown = 0.90f, onClick = onPrevious)
                .testTag("car_mode_previous_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.SkipPrevious,
                contentDescription = "Previous Track",
                tint = ZuneWhite,
                modifier = Modifier.size(38.dp)
            )
        }

        // Sculptural Luminous Play / Pause Medallion
        Box(
            modifier = Modifier
                .size(playButtonSize)
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentStart.copy(alpha = 0.52f),
                                accentEnd.copy(alpha = 0.16f),
                                Color.Transparent
                            ),
                            radius = size.minDimension * 0.78f
                        ),
                        radius = size.minDimension * 0.78f
                    )
                }
                .clip(mainShape)
                .background(Brush.linearGradient(listOf(accentStart, accentEnd)))
                .border(1.5.dp, Color.White.copy(alpha = 0.28f), mainShape)
                .zuneTilt(scaleDown = 0.90f, onClick = onTogglePlayPause)
                .testTag("car_mode_play_pause_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = ZuneWhite,
                modifier = Modifier.size(48.dp)
            )
        }

        // Oversized Next Medallion
        Box(
            modifier = Modifier
                .size(skipButtonSize)
                .clip(skipShape)
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), skipShape)
                .zuneTilt(scaleDown = 0.90f, onClick = onNext)
                .testTag("car_mode_next_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.SkipNext,
                contentDescription = "Next Track",
                tint = ZuneWhite,
                modifier = Modifier.size(38.dp)
            )
        }
    }
}

@Composable
private fun CarModeUtilityPillRow(
    isFavorite: Boolean,
    shuffle: Boolean,
    djMode: DjMode,
    isGuestDjEnabled: Boolean,
    skinMode: AppSkinMode,
    accentPrimary: Color,
    onToggleFavorite: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleDjMode: () -> Unit,
    onOpenQueue: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CarUtilityCapsule(
            icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            label = stringResource(R.string.now_playing_car_favorite_label),
            active = isFavorite,
            activeColor = accentPrimary,
            onClick = onToggleFavorite,
            modifier = Modifier
                .weight(1f)
                .testTag("car_mode_favorite_button")
        )
        CarUtilityCapsule(
            icon = Icons.Default.Shuffle,
            label = stringResource(R.string.now_playing_car_shuffle_label),
            active = shuffle,
            activeColor = accentPrimary,
            onClick = onToggleShuffle,
            modifier = Modifier
                .weight(1f)
                .testTag("car_mode_shuffle_button")
        )
        CarUtilityCapsule(
            icon = Icons.Default.AutoAwesome,
            label = if (isGuestDjEnabled && djMode != DjMode.OFF) {
                djMode.displayShortLabel(skinMode)
            } else {
                stringResource(R.string.now_playing_car_dj_label)
            },
            active = isGuestDjEnabled && djMode != DjMode.OFF,
            enabled = isGuestDjEnabled,
            activeColor = ZuneCyan,
            onClick = onCycleDjMode,
            modifier = Modifier
                .weight(1f)
                .testTag("car_mode_dj_button")
        )
        CarUtilityCapsule(
            icon = Icons.AutoMirrored.Filled.QueueMusic,
            label = stringResource(R.string.now_playing_car_queue_label),
            active = false,
            activeColor = PlexGold,
            onClick = onOpenQueue,
            modifier = Modifier
                .weight(1f)
                .testTag("car_mode_queue_button")
        )
    }
}

@Composable
private fun CarUtilityCapsule(
    icon: ImageVector,
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Surface(
        color = if (active && enabled) activeColor.copy(alpha = 0.20f) else Color.White.copy(alpha = if (enabled) 0.06f else 0.03f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (active && enabled) activeColor.copy(alpha = 0.68f) else Color.White.copy(alpha = if (enabled) 0.12f else 0.06f)
        ),
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = when {
                    !enabled -> ZuneTextSecondary.copy(alpha = 0.40f)
                    active -> activeColor
                    else -> ZuneWhite.copy(alpha = 0.78f)
                },
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    !enabled -> ZuneTextSecondary.copy(alpha = 0.45f)
                    active -> ZuneWhite
                    else -> ZuneTextSecondary
                },
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
