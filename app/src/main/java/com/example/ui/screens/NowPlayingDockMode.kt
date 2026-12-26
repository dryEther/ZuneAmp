package com.example.ui.screens

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.player.UsbDacSignalSnapshot
import com.example.data.remote.LyricsDisplayMode
import com.example.data.remote.LyricsTranslationState
import com.example.data.remote.SyncedLyricLine
import com.example.model.AppSkinMode
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.Track
import com.example.ui.animation.zuneSubScreenSlideTransition
import com.example.ui.animation.zuneTilt
import com.example.ui.animation.zuneTrackChangeSlideTransition
import com.example.ui.components.NowPlayingAudioModeGroup
import com.example.ui.components.RotatingVinylRecordArtwork
import com.example.ui.components.ZuneArtworkImage
import com.example.ui.components.ZuneArtworkType
import com.example.ui.components.ZuneAudioBadge
import com.example.ui.components.ZuneSmoothProgressBar
import com.example.ui.components.ZuneSyncedLyricsViewer
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneFontFamily
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.DuneTelemetryFontFamily
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun isHorizontalDockViewport(maxWidth: Dp, maxHeight: Dp): Boolean {
    return (maxWidth > maxHeight && maxWidth >= 520.dp) || maxWidth >= 720.dp
}

@Composable
internal fun rememberLiveClockText(): String {
    val context = LocalContext.current
    val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }
    val formatter = remember(is24Hour) {
        SimpleDateFormat(if (is24Hour) "HH:mm" else "h:mm", Locale.getDefault())
    }
    var clockText by remember(formatter) { mutableStateOf(formatter.format(Date())) }
    LaunchedEffect(formatter) {
        while (true) {
            clockText = formatter.format(Date())
            delay(15_000L)
        }
    }
    return clockText
}

internal fun resolveCurrentSyncedLyric(
    syncedLines: List<SyncedLyricLine>,
    positionMs: Long
): String? {
    if (syncedLines.isEmpty()) return null
    var active: SyncedLyricLine? = null
    for (line in syncedLines) {
        if (line.timestampMs <= positionMs + 180L) {
            active = line
        } else {
            break
        }
    }
    return active?.text?.takeIf { it.isNotBlank() }
}

/**
 * Purpose-built horizontal Zune HD Dock Mode layout for landscape stands, desk docks, and tablets.
 *
 * Splits the viewport cleanly into a left gallery/lyrics showcase with a subtle desk clock and
 * a right hi-fi transport console with full scrubbing, mode controls, Car Mode entry, and a
 * side-sliding Play Queue drawer that never clips vertically.
 */
@Composable
internal fun NowPlayingDockLayout(
    track: Track,
    playbackState: PlaybackState,
    playbackSettings: PlaybackSettings,
    usbDacSnapshot: UsbDacSignalSnapshot,
    currentMode: ZuneNowPlayingMode,
    onSelectMode: (ZuneNowPlayingMode) -> Unit,
    animatedDominantColor: Color,
    animatedSecondaryColor: Color,
    preParsedSyncedLyrics: List<SyncedLyricLine>,
    preParsedPlainLyrics: String,
    lyricsTranslationState: LyricsTranslationState,
    artistBackdropUrl: String? = null,
    artistBioState: com.example.model.ArtistBioState = com.example.model.ArtistBioState(),
    onRefreshArtistBio: () -> Unit = {},
    isCurrentTrackDownloaded: Boolean,
    isCurrentTrackDownloading: Boolean,
    showQueue: Boolean,
    onToggleQueue: (Boolean) -> Unit,
    onOpenPlaybackSettings: () -> Unit,
    onOpenGraphicalPeq: () -> Unit = {},
    onOpenGuestDj: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onEnterCarMode: () -> Unit,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onRateTrack: (Track, Float) -> Unit = { _, _ -> },
    onOpenRatingDialog: () -> Unit = {},
    onDownloadTrack: (Track) -> Unit,
    onRemoveDownload: (String) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onRemoveQueueItem: (Int) -> Unit = {},
    onNavigateToArtist: (Track) -> Unit,
    onNavigateToAlbum: (Track) -> Unit,
    onUpdatePlaybackSettings: (PlaybackSettings) -> Unit,
    onRefreshLyrics: () -> Unit,
    onTranslateLyrics: () -> Unit,
    onSelectTranslationMode: (LyricsDisplayMode) -> Unit,
    onOpenAiSettings: () -> Unit,
    onDismissTranslationNotice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDuneSkin = playbackSettings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    val clockText = rememberLiveClockText()
    val liveLyricLine = remember(preParsedSyncedLyrics, playbackState.positionMs / 400L) {
        resolveCurrentSyncedLyric(preParsedSyncedLyrics, playbackState.positionMs)
    }
    val bitPerfectTelemetry = remember(
        track,
        playbackState.isBitPerfectActive,
        playbackState.isUsbDacConnected,
        playbackState.effectiveAudioBitrateKbps,
        playbackSettings.bitPerfectStreamingEnabled,
        playbackSettings.usbDacSupportEnabled,
        playbackSettings.usbDacAutoBitPerfect,
        usbDacSnapshot
    ) {
        resolveBitPerfectBackdropTelemetry(
            track = track,
            playbackState = playbackState,
            playbackSettings = playbackSettings,
            usbDacSnapshot = usbDacSnapshot
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("now_playing_dock_mode_root")
    ) {
        val compactHeight = maxHeight < 410.dp
        val isWideTablet = maxWidth >= 900.dp
        val showInlineTabletQueue = maxWidth >= 960.dp && showQueue
        val leftWeight = when {
            showInlineTabletQueue -> 0.30f
            currentMode == ZuneNowPlayingMode.LYRICS || currentMode == ZuneNowPlayingMode.VIDEO -> 0.48f
            isWideTablet -> 0.44f
            else -> 0.40f
        }
        val centerWeight = if (showInlineTabletQueue) 0.42f else (1f - leftWeight)

        // Subtle horizontal readability veil
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color.Black.copy(alpha = 0.22f),
                        0.42f to Color.Black.copy(alpha = 0.36f),
                        1.0f to Color.Black.copy(alpha = 0.62f)
                    )
                )
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(
                    horizontal = if (isWideTablet) 28.dp else 18.dp,
                    vertical = if (compactHeight) 8.dp else 14.dp
                ),
            horizontalArrangement = Arrangement.spacedBy(if (isWideTablet) 28.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // =====================================================================
            // LEFT DOCK STAGE: Live Desk Clock + Jewel Cover / Backdrop / Lyrics
            // =====================================================================
            Column(
                modifier = Modifier
                    .weight(leftWeight)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Subtle Dock Clock & Telemetry Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = clockText,
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                            fontSize = if (compactHeight) 20.sp else 24.sp,
                            fontWeight = FontWeight.ExtraLight,
                            letterSpacing = (-0.5).sp,
                            color = if (isDuneSkin) DuneErgSandstone else ZuneWhite.copy(alpha = 0.92f),
                            modifier = Modifier.testTag("dock_mode_clock")
                        )
                        Surface(
                            color = Color.White.copy(alpha = 0.08f),
                            shape = if (isDuneSkin) CutCornerShape(6.dp) else RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                0.75.dp,
                                if (isDuneSkin) DunePoisonBlue.copy(alpha = 0.45f)
                                else Color.White.copy(alpha = 0.14f)
                            )
                        ) {
                            Text(
                                text = stringResource(R.string.now_playing_dock_mode_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp,
                                color = if (isDuneSkin) DunePoisonBlue else ZuneTextSecondary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (bitPerfectTelemetry.isBitPerfectActive) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, ZuneCyan.copy(alpha = 0.4f)),
                            modifier = Modifier.clickable { onOpenPlaybackSettings() }
                        ) {
                            Text(
                                text = "${bitPerfectTelemetry.bitDepthLabel.removeSuffix(" PCM")} • ${bitPerfectTelemetry.sampleRateLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneCyan,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    } else {
                        ZuneAudioBadge(bitrate = track.bitrate)
                    }
                }

                // Main Visual Pane (Album Jewel / Backdrop Art / Synced Lyrics)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = if (compactHeight) 6.dp else 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = currentMode,
                        transitionSpec = {
                            zuneSubScreenSlideTransition(
                                isForward = targetState.ordinal >= initialState.ordinal
                            )
                        },
                        label = "dock_left_stage"
                    ) { mode ->
                        when (mode) {
                            ZuneNowPlayingMode.LYRICS -> {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.34f),
                                    shape = if (isDuneSkin) CutCornerShape(18.dp) else RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    ZuneSyncedLyricsViewer(
                                        track = track,
                                        syncedLines = preParsedSyncedLyrics,
                                        plainLyrics = preParsedPlainLyrics,
                                        positionMs = playbackState.positionMs,
                                        durationMs = track.durationMs,
                                        isPlaying = playbackState.isPlaying,
                                        isBuffering = playbackState.isBuffering,
                                        isLoadingLyrics = playbackState.isLoadingLyrics,
                                        lyricsSource = playbackState.lyricsSource,
                                        audioSignalPathLabel = playbackState.audioSignalPathLabel,
                                        isBitPerfectActive = bitPerfectTelemetry.isBitPerfectActive,
                                        onSeekTo = onSeekTo,
                                        onRefreshLyrics = onRefreshLyrics,
                                        translationState = lyricsTranslationState,
                                        onTranslateLyrics = onTranslateLyrics,
                                        onSelectTranslationMode = onSelectTranslationMode,
                                        onOpenAiSettings = onOpenAiSettings,
                                        onDismissTranslationNotice = onDismissTranslationNotice,
                                        artistBioState = artistBioState,
                                        artistBackdropUrl = artistBackdropUrl,
                                        onRefreshArtistBio = onRefreshArtistBio
                                    )
                                }
                            }

                            ZuneNowPlayingMode.BACKDROP,
                            ZuneNowPlayingMode.COVER,
                            ZuneNowPlayingMode.VIDEO -> {
                                val isDockVinylActive = playbackSettings.vinylFilter.enabled &&
                                    !(playbackState.isBitPerfectActive ||
                                        playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected))
                                DockAlbumJewelCase(
                                    track = track,
                                    isPlaying = playbackState.isPlaying,
                                    isBuffering = playbackState.isBuffering,
                                    isDuneSkin = isDuneSkin,
                                    isVinylActive = isDockVinylActive,
                                    dominantColor = animatedDominantColor,
                                    secondaryColor = animatedSecondaryColor,
                                    onTapArtwork = {
                                        val nextMode = when (currentMode) {
                                            ZuneNowPlayingMode.BACKDROP -> ZuneNowPlayingMode.COVER
                                            ZuneNowPlayingMode.COVER -> ZuneNowPlayingMode.LYRICS
                                            ZuneNowPlayingMode.LYRICS -> ZuneNowPlayingMode.VIDEO
                                            ZuneNowPlayingMode.VIDEO -> ZuneNowPlayingMode.BACKDROP
                                        }
                                        onSelectMode(nextMode)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // RIGHT DOCK CONSOLE: Controls, Mode Switcher, Typography, Progress, Deck
            // =====================================================================
            Column(
                modifier = Modifier
                    .weight(centerWeight)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top Bar: Collapse + Mode Switcher + Car Mode / Tune / Queue / DJ
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = onCollapse,
                            modifier = Modifier.testTag("collapse_now_playing_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Collapse",
                                tint = ZuneWhite,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        // Compact mode tabs
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ZuneNowPlayingMode.entries.forEach { mode ->
                                val selected = currentMode == mode
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { onSelectMode(mode) }
                                        .padding(vertical = 4.dp)
                                ) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) ZuneWhite else ZuneTextTertiary,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        letterSpacing = 0.8.sp,
                                        maxLines = 1
                                    )
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .height(2.dp)
                                            .width(20.dp)
                                            .clip(RoundedCornerShape(1.dp))
                                            .background(
                                                if (selected) {
                                                    Brush.horizontalGradient(listOf(ZunePink, ZuneOrange))
                                                } else {
                                                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                                }
                                            )
                                    )
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onEnterCarMode,
                            modifier = Modifier.testTag("now_playing_car_mode_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DirectionsCar,
                                contentDescription = stringResource(R.string.now_playing_car_mode_cd),
                                tint = if (isDuneSkin) DuneErgSandstone else PlexGold,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        IconButton(
                            onClick = onOpenPlaybackSettings,
                            modifier = Modifier.testTag("open_playback_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Playback Settings & Atmospheres",
                                tint = if (playbackSettings.selectedAtmosphere != com.example.model.AtmosphereType.NONE || playbackSettings.crossfadeEnabled) ZunePink else ZuneTextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = { onToggleQueue(!showQueue) },
                            modifier = Modifier.testTag("toggle_queue_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = "Queue",
                                tint = if (showQueue) ZunePink else ZuneTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        val isDjActive = playbackState.djMode != DjMode.OFF
                        IconButton(
                            onClick = onOpenGuestDj,
                            modifier = Modifier.testTag("now_playing_guest_dj_button")
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = "Guest DJ",
                                    tint = if (isDjActive) ZuneCyan else ZuneTextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                if (isDjActive) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(ZuneCyan)
                                    )
                                }
                            }
                        }
                    }
                }

                // Hero Typography Block
                AnimatedContent(
                    targetState = track,
                    contentKey = { it.id },
                    transitionSpec = { zuneTrackChangeSlideTransition(isForward = true) },
                    modifier = Modifier.fillMaxWidth(),
                    label = "dock_track_typography"
                ) { activeTrack ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (isDuneSkin) activeTrack.artist.uppercase() else activeTrack.artist.lowercase(),
                            style = MaterialTheme.typography.displayMedium,
                            fontFamily = if (isDuneSkin) DuneFontFamily else null,
                            fontSize = if (compactHeight) 25.sp else 33.sp,
                            lineHeight = if (compactHeight) 28.sp else 36.sp,
                            color = if (isDuneSkin) DuneErgSandstone else ZuneWhite,
                            fontWeight = if (isDuneSkin) FontWeight.Bold else FontWeight.Light,
                            letterSpacing = if (isDuneSkin) 0.8.sp else (-1.4).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onNavigateToArtist(activeTrack) }
                                .testTag("now_playing_artist_name")
                        )

                        Text(
                            text = activeTrack.title,
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = if (isDuneSkin) DuneFontFamily else null,
                            fontSize = if (compactHeight) 19.sp else 23.sp,
                            lineHeight = if (compactHeight) 23.sp else 27.sp,
                            color = if (isDuneSkin) DunePoisonBlue else ZunePinkGlow,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = if (isDuneSkin) 0.3.sp else (-0.4).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = buildString {
                                    append(activeTrack.album)
                                    if (activeTrack.year > 0) append("  •  ${activeTrack.year}")
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = if (isDuneSkin) DuneFontFamily else null,
                                color = ZuneTextSecondary,
                                fontSize = if (compactHeight) 12.sp else 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { onNavigateToAlbum(activeTrack) }
                                    .testTag("now_playing_album_name")
                            )

                            val badgeColor = when {
                                isCurrentTrackDownloaded -> ZuneGreen
                                bitPerfectTelemetry.isBitPerfectActive -> if (isDuneSkin) DunePoisonBlue else PlexGold
                                else -> ZuneCyan
                            }
                            val badgeLabel = when {
                                isCurrentTrackDownloaded -> "OFFLINE • ORIG"
                                bitPerfectTelemetry.isBitPerfectActive -> "BIT-PERFECT FLAC"
                                playbackState.activeQualityTier.isOriginal -> "ORIGINAL"
                                else -> playbackState.activeQualityTier.badgeLabel
                            }
                            Surface(
                                color = ZuneSurfaceHighlight.copy(alpha = 0.72f),
                                shape = RoundedCornerShape(5.dp)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }

                            if (!bitPerfectTelemetry.isBitPerfectActive &&
                                playbackState.replayGainLabel.startsWith("RG ")
                            ) {
                                Surface(
                                    color = ZuneCyan.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(5.dp)
                                ) {
                                    Text(
                                        text = playbackState.replayGainLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneCyan,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        // Subtle Live Synced Lyric Ticker when not already in LYRICS mode
                        if (currentMode != ZuneNowPlayingMode.LYRICS && !liveLyricLine.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black.copy(alpha = 0.34f))
                                    .clickable { onSelectMode(ZuneNowPlayingMode.LYRICS) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(ZuneGreen)
                                )
                                Text(
                                    text = liveLyricLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneWhite.copy(alpha = 0.88f),
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Full-width Smooth Progress Bar (SIMPLE / WAVY / PITCH)
                val dockFallbackDurMs = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs
                ZuneSmoothProgressBar(
                    positionMs = playbackState.positionMs,
                    durationMs = dockFallbackDurMs,
                    isPlaying = playbackState.isPlaying,
                    isBuffering = playbackState.isBuffering,
                    style = playbackSettings.progressBarStyle,
                    trackKey = track.ratingKey.ifBlank { track.id },
                    visualizerBands = playbackState.visualizerBands,
                    onSeekTo = onSeekTo,
                    onStyleChange = { newStyle ->
                        onUpdatePlaybackSettings(playbackSettings.copy(progressBarStyle = newStyle))
                    }
                )

                // Bottom Unified Transport Deck + Quick Metadata Actions
                val playButtonSize = if (compactHeight) 56.dp else 64.dp
                val mainPlayShape = if (isDuneSkin) CutCornerShape(18.dp) else CircleShape
                val sideBtnShape = if (isDuneSkin) CutCornerShape(10.dp) else CircleShape
                val activeAccent = if (isDuneSkin) DunePoisonBlue else ZunePink

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left quick actions: Playlist, Unified 5-Star Rating/Favorite, Offline
                    val effectiveDockRating = when {
                        track.userRating > 0f -> track.userRating
                        track.isFavorite -> com.example.model.PlexRating.QUICK_FAVORITE_PLEX_RATING
                        else -> com.example.model.PlexRating.UNRATED
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onOpenAddToPlaylist,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("now_playing_add_to_playlist_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add to Playlist",
                                tint = ZuneCyan,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        com.example.ui.components.PlexStarRatingBar(
                            userRating = effectiveDockRating,
                            onRate = { newRating -> onRateTrack(track, newRating) },
                            starSize = 18.dp,
                            starSpacing = 2.dp,
                            touchTargetSize = 48.dp,
                            favoriteColor = ZunePink,
                            compactSlider = true,
                            showNumericLabel = false,
                            modifier = Modifier.padding(horizontal = 4.dp),
                            testTagPrefix = "dock_mode_plex_rating"
                        )
                        IconButton(
                            onClick = {
                                val trackId = track.ratingKey.ifBlank { track.id }
                                if (isCurrentTrackDownloaded) onRemoveDownload(trackId) else onDownloadTrack(track)
                            },
                            modifier = Modifier.testTag("now_playing_download_button")
                        ) {
                            if (isCurrentTrackDownloading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = PlexGold,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = if (isCurrentTrackDownloaded) Icons.Default.CheckCircle else Icons.Default.Download,
                                    contentDescription = if (isCurrentTrackDownloaded) "Downloaded for Offline" else "Download Track for Offline",
                                    tint = if (isCurrentTrackDownloaded) ZuneGreen else ZuneTextSecondary,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                        val isEffectiveBitPerfect = playbackState.isBitPerfectActive ||
                            playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected)
                        NowPlayingAudioModeGroup(
                            isPeqEnabled = playbackSettings.parametricEq.enabled,
                            zuneEffectLevel = playbackSettings.zuneEffectLevel,
                            isBitPerfectActive = isEffectiveBitPerfect,
                            skinMode = playbackSettings.activeSkinMode,
                            onOpenPeq = onOpenGraphicalPeq,
                            onCycleZuneEffect = {
                                onUpdatePlaybackSettings(
                                    playbackSettings.cycleActiveSpecialFilter(
                                        disableAutoBitPerfect = playbackState.isUsbDacConnected
                                    )
                                )
                            },
                            onToggleBitPerfect = {
                                onUpdatePlaybackSettings(
                                    playbackSettings.withBitPerfectStreaming(
                                        enabled = !isEffectiveBitPerfect,
                                        disableAutoBitPerfectWhenOff = playbackState.isUsbDacConnected
                                    )
                                )
                            },
                            vinylFilter = playbackSettings.vinylFilter,
                            onDoubleTapVinylShift = {
                                onUpdatePlaybackSettings(
                                    playbackSettings.toggleSpecialFilterFamily(
                                        disableAutoBitPerfect = playbackState.isUsbDacConnected
                                    )
                                )
                            },
                            onLongPressSpecialFilterSettings = onOpenPlaybackSettings,
                            buttonSize = 48.dp,
                            iconSize = 20.dp
                        )
                    }

                    // Center 5-button Transport Cluster
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compactHeight) 4.dp else 8.dp)
                    ) {
                        IconButton(
                            onClick = onToggleShuffle,
                            modifier = Modifier.testTag("shuffle_toggle_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(sideBtnShape)
                                    .background(if (playbackState.shuffle) activeAccent.copy(alpha = 0.22f) else Color.Transparent),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shuffle,
                                    contentDescription = if (playbackState.shuffle) "Shuffle On" else "Shuffle Off",
                                    tint = if (playbackState.shuffle) activeAccent else ZuneTextTertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onPrevious,
                            modifier = Modifier.testTag("previous_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipPrevious,
                                contentDescription = "Previous Track",
                                tint = if (isDuneSkin) DuneErgSandstone else ZuneWhite,
                                modifier = Modifier.size(32.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(playButtonSize)
                                .clip(mainPlayShape)
                                .background(
                                    if (isDuneSkin) {
                                        Brush.linearGradient(listOf(DuneSpiceOrange, Color(0xFF8F330B)))
                                    } else {
                                        Brush.linearGradient(listOf(ZunePink, ZuneOrange))
                                    }
                                )
                                .zuneTilt(scaleDown = 0.91f, onClick = onTogglePlayPause)
                                .testTag("now_playing_play_pause_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = ZuneWhite,
                                modifier = Modifier.size(if (compactHeight) 30.dp else 34.dp)
                            )
                        }

                        IconButton(
                            onClick = onNext,
                            modifier = Modifier.testTag("next_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "Next Track",
                                tint = if (isDuneSkin) DuneErgSandstone else ZuneWhite,
                                modifier = Modifier.size(32.dp)
                            )
                        }

                        val isRepeatActive = playbackState.repeatMode != RepeatMode.OFF
                        IconButton(
                            onClick = onToggleRepeat,
                            modifier = Modifier.testTag("repeat_toggle_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(sideBtnShape)
                                    .background(if (isRepeatActive) activeAccent.copy(alpha = 0.22f) else Color.Transparent),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (playbackState.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                    contentDescription = "Repeat",
                                    tint = if (isRepeatActive) activeAccent else ZuneTextTertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // Right Track Counter
                    Text(
                        text = "${playbackState.queueIndex + 1} / ${playbackState.queue.size.coerceAtLeast(1)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextTertiary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Optional 3rd Inline Column on Wide Tablets (>= 960.dp)
            if (showInlineTabletQueue) {
                Surface(
                    modifier = Modifier
                        .weight(0.28f)
                        .fillMaxHeight()
                        .testTag("widescreen_inline_play_queue"),
                    color = Color(0xFF14121A).copy(alpha = 0.86f),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "play queue",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.Light
                                )
                                Text(
                                    text = "${playbackState.queue.size} tracks • drag to reorder",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneTextTertiary,
                                    fontSize = 10.sp
                                )
                            }
                            IconButton(
                                onClick = { onToggleQueue(false) },
                                modifier = Modifier.testTag("close_inline_queue_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close queue",
                                    tint = ZuneTextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        com.example.ui.components.ReorderablePlayQueueList(
                            queue = playbackState.queue,
                            activeIndex = playbackState.queueIndex,
                            queueBufferStates = playbackState.queueBufferStates,
                            onSelectQueueIndex = onSelectQueueIndex,
                            onMoveQueueItem = onMoveQueueItem,
                            onRemoveQueueItem = onRemoveQueueItem,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // =========================================================================
        // RIGHT-EDGE SLIDE-IN QUEUE PANEL FOR LANDSCAPE PHONES / FOLDABLES / DAPS
        // =========================================================================
        AnimatedVisibility(
            visible = showQueue && !showInlineTabletQueue,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onToggleQueue(false) }
            )
        }

        AnimatedVisibility(
            visible = showQueue && !showInlineTabletQueue,
            enter = slideInHorizontally(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                initialOffsetX = { it }
            ) + fadeIn(tween(200)),
            exit = slideOutHorizontally(
                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                targetOffsetX = { it }
            ) + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            val drawerWidth = (maxWidth * 0.45f).coerceIn(300.dp, 420.dp)
            Surface(
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)),
                color = Color(0xFF14121A).copy(alpha = 0.96f),
                tonalElevation = 16.dp,
                shadowElevation = 24.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                var dragAccumulator = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { dragAccumulator = 0f },
                                    onVerticalDrag = { _, dragAmount ->
                                        if (dragAmount > 0f) dragAccumulator += dragAmount
                                    },
                                    onDragEnd = {
                                        if (dragAccumulator >= 56.dp.toPx()) {
                                            onToggleQueue(false)
                                        }
                                        dragAccumulator = 0f
                                    },
                                    onDragCancel = { dragAccumulator = 0f }
                                )
                            },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "play queue",
                                style = MaterialTheme.typography.headlineSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Light
                            )
                            Text(
                                text = "${playbackState.queue.size} tracks • drag handle to reorder",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextTertiary
                            )
                        }
                        IconButton(onClick = { onToggleQueue(false) }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close queue",
                                tint = ZuneTextSecondary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    com.example.ui.components.ReorderablePlayQueueList(
                        queue = playbackState.queue,
                        activeIndex = playbackState.queueIndex,
                        queueBufferStates = playbackState.queueBufferStates,
                        onSelectQueueIndex = { index ->
                            onSelectQueueIndex(index)
                            onToggleQueue(false)
                        },
                        onMoveQueueItem = onMoveQueueItem,
                        onRemoveQueueItem = onRemoveQueueItem,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(bottom = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DockAlbumJewelCase(
    track: Track,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isDuneSkin: Boolean,
    isVinylActive: Boolean = false,
    dominantColor: Color,
    secondaryColor: Color,
    onTapArtwork: () -> Unit
) {
    val coverShape = if (isDuneSkin) CutCornerShape(22.dp) else RoundedCornerShape(22.dp)
    val glowPulse = if (isPlaying) {
        val transition = rememberInfiniteTransition(label = "dockArtGlow")
        transition.animateFloat(
            initialValue = 0.24f,
            targetValue = 0.44f,
            animationSpec = infiniteRepeatable(
                animation = tween(2800, easing = FastOutSlowInEasing),
                repeatMode = AnimRepeatMode.Reverse
            ),
            label = "dockArtGlowAlpha"
        ).value
    } else {
        0.18f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val radius = size.minDimension * 0.66f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            (if (isVinylActive) PlexGold else dominantColor).copy(alpha = glowPulse),
                            secondaryColor.copy(alpha = glowPulse * 0.45f),
                            Color.Transparent
                        ),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = radius.coerceAtLeast(1f)
                    ),
                    radius = radius,
                    center = Offset(size.width / 2f, size.height / 2f)
                )
            },
        contentAlignment = Alignment.Center
    ) {
        if (isVinylActive) {
            Box(
                modifier = Modifier
                    .fillMaxHeight(0.95f)
                    .aspectRatio(1f, matchHeightConstraintsFirst = true)
                    .zuneTilt(scaleDown = 0.96f, onClick = onTapArtwork)
                    .testTag("dock_album_artwork_card"),
                contentAlignment = Alignment.Center
            ) {
                RotatingVinylRecordArtwork(
                    isPlaying = isPlaying,
                    isDuneSkin = isDuneSkin,
                    showTonearm = true,
                    recordTestTag = "dock_vinyl_record",
                    modifier = Modifier.fillMaxSize()
                ) {
                    ZuneArtworkImage(
                        primaryUrl = track.thumbUrl,
                        contentDescription = track.album,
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
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (isBuffering) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = PlexGold)
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxHeight(0.92f)
                    .aspectRatio(1f, matchHeightConstraintsFirst = true)
                    .clip(coverShape)
                    .border(
                        width = 1.5.dp,
                        brush = if (isDuneSkin) {
                            Brush.linearGradient(listOf(DuneSpiceOrange, DunePoisonBlue, DuneErgSandstone))
                        } else {
                            Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.28f),
                                    dominantColor.copy(alpha = 0.42f),
                                    Color.White.copy(alpha = 0.14f)
                                )
                            )
                        },
                        shape = coverShape
                    )
                    .zuneTilt(scaleDown = 0.96f, onClick = onTapArtwork)
                    .background(ZuneSurfaceVariant)
                    .testTag("dock_album_artwork_card")
            ) {
                ZuneArtworkImage(
                    primaryUrl = track.thumbUrl,
                    contentDescription = track.album,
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
                            fontSize = 54.sp,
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
                        CircularProgressIndicator(color = if (isDuneSkin) DunePoisonBlue else ZunePink)
                    }
                }
            }
        }
    }
}
