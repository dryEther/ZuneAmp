package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import com.example.widget.ZuneWidgetStateStore

/**
 * Persistent Zune-styled Now Playing & Up Next side pane docked on the right edge of Expanded
 * tablet and widescreen layouts so listeners can control playback, launch Car Mode, or jump
 * through their queue without leaving library browsing.
 */
@Composable
fun TabletNowPlayingSidePane(
    playbackState: PlaybackState,
    playbackSettings: PlaybackSettings,
    isUsbDacConnected: Boolean = false,
    hasLibraryTracks: Boolean = false,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleShuffle: () -> Unit,
    onSkipToQueueIndex: (Int) -> Unit,
    onExpandNowPlaying: () -> Unit,
    onLaunchCarMode: () -> Unit,
    onShuffleLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDune = playbackSettings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    val primaryAccent = if (isDune) DuneSpiceOrange else ZunePink
    val secondaryAccent = if (isDune) DunePoisonBlue else ZuneOrange
    val track = playbackState.currentTrack
    val audioModeBadge = remember(playbackSettings, isUsbDacConnected) {
        ZuneWidgetStateStore.resolveAudioModeBadge(playbackSettings, isUsbDacConnected)
    }
    val upcomingEntries = remember(playbackState.queue, playbackState.queueIndex) {
        if (playbackState.queue.isEmpty()) {
            emptyList()
        } else {
            val start = (playbackState.queueIndex + 1).coerceAtLeast(0)
            playbackState.queue.mapIndexed { idx, item -> idx to item }
                .drop(start)
                .take(12)
        }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(
                Brush.verticalGradient(
                    listOf(
                        ZuneSurface.copy(alpha = 0.96f),
                        ZuneDarkBackground.copy(alpha = 0.98f)
                    )
                )
            )
            .testTag("tablet_now_playing_side_pane")
    ) {
        // Signature Zune gradient accent hairline across top edge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(Brush.horizontalGradient(listOf(primaryAccent, secondaryAccent)))
        )

        // Header with lowercase Zune title + Car Mode & Expand full-screen actions (48dp touch targets)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.tablet_side_pane_heading),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Light,
                    color = ZuneWhite,
                    letterSpacing = (-0.5).sp
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = primaryAccent.copy(alpha = 0.16f),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = audioModeBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = primaryAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("tablet_side_pane_audio_badge")
                    )
                }
            }

            IconButton(
                onClick = onLaunchCarMode,
                modifier = Modifier.testTag("tablet_side_pane_car_mode_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.DirectionsCar,
                    contentDescription = stringResource(R.string.tablet_side_pane_car_mode_cd),
                    tint = ZuneCyan,
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(
                onClick = onExpandNowPlaying,
                enabled = track != null,
                modifier = Modifier.testTag("tablet_side_pane_expand_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.OpenInFull,
                    contentDescription = stringResource(R.string.tablet_side_pane_expand_cd),
                    tint = if (track != null) ZuneWhite else ZuneTextTertiary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (track == null) {
            // Empty deck state
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp)
                    .testTag("tablet_side_pane_empty_state"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(primaryAccent.copy(alpha = 0.14f))
                        .border(1.dp, primaryAccent.copy(alpha = 0.35f), RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = primaryAccent,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.tablet_side_pane_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.tablet_side_pane_empty_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextSecondary
                )
                if (hasLibraryTracks) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Button(
                        onClick = onShuffleLibrary,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryAccent,
                            contentColor = ZuneWhite
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("tablet_side_pane_shuffle_library_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.tablet_side_pane_shuffle_library),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        } else {
            val effectiveDuration = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs.coerceAtLeast(1L)
            val progressFraction = (playbackState.positionMs.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Spacer(modifier = Modifier.height(6.dp))

                // Square album artwork card (or rotating vinyl record when Vinyl Effects are active)
                val isTabletVinylActive = playbackSettings.vinylFilter.enabled &&
                    !(playbackState.isBitPerfectActive ||
                        playbackSettings.isEffectiveBitPerfect(playbackState.isUsbDacConnected))
                Box(
                    modifier = Modifier
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    if (isTabletVinylActive) {
                        RotatingVinylRecordArtwork(
                            isPlaying = playbackState.isPlaying,
                            isDuneSkin = playbackSettings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS,
                            showTonearm = true,
                            recordTestTag = "tablet_side_pane_vinyl_record",
                            modifier = Modifier
                                .size(196.dp)
                                .clickable(onClick = onExpandNowPlaying)
                        ) {
                            ZuneArtworkImage(
                                primaryUrl = track.thumbUrl,
                                contentDescription = track.title,
                                artworkType = ZuneArtworkType.ALBUM,
                                ratingKey = track.ratingKey,
                                title = track.title,
                                artistName = track.artist,
                                albumTitle = track.album,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(188.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, ZuneWhite.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                                .clickable(onClick = onExpandNowPlaying)
                                .testTag("tablet_side_pane_artwork")
                        ) {
                            ZuneArtworkImage(
                                primaryUrl = track.thumbUrl,
                                contentDescription = track.title,
                                artworkType = ZuneArtworkType.ALBUM,
                                ratingKey = track.ratingKey,
                                title = track.title,
                                artistName = track.artist,
                                albumTitle = track.album,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("tablet_side_pane_track_title")
                )
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = primaryAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("tablet_side_pane_track_artist")
                )
                if (track.album.isNotBlank()) {
                    Text(
                        text = track.album,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Slider(
                    value = progressFraction,
                    onValueChange = { fraction ->
                        onSeekTo((fraction * effectiveDuration).toLong().coerceIn(0L, effectiveDuration))
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = primaryAccent,
                        activeTrackColor = primaryAccent,
                        inactiveTrackColor = ZuneSurfaceHighlight
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tablet_side_pane_scrubber")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatSidePaneDuration(playbackState.positionMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextTertiary
                    )
                    Text(
                        text = formatSidePaneDuration(effectiveDuration),
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextTertiary
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Tactile transport row (all >= 48dp touch targets)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.testTag("tablet_side_pane_favorite_btn")
                    ) {
                        Icon(
                            imageVector = if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = stringResource(R.string.widget_favorite_cd),
                            tint = if (track.isFavorite) primaryAccent else ZuneTextSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    IconButton(
                        onClick = onSkipPrevious,
                        modifier = Modifier.testTag("tablet_side_pane_prev_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = stringResource(R.string.widget_previous_cd),
                            tint = ZuneWhite,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    Surface(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        color = primaryAccent,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("tablet_side_pane_play_pause_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = stringResource(R.string.widget_play_pause_cd),
                                tint = ZuneWhite,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier.testTag("tablet_side_pane_next_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = stringResource(R.string.widget_next_cd),
                            tint = ZuneWhite,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    IconButton(
                        onClick = onToggleShuffle,
                        modifier = Modifier.testTag("tablet_side_pane_shuffle_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = stringResource(R.string.now_playing_car_shuffle_label),
                            tint = if (playbackState.shuffle) primaryAccent else ZuneTextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = ZuneWhite.copy(alpha = 0.08f)
            )

            // Up Next mini-queue
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.tablet_side_pane_up_next),
                    style = MaterialTheme.typography.titleSmall,
                    color = ZuneTextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.4.sp
                )
                if (playbackState.queue.size > 1) {
                    Text(
                        text = "${(playbackState.queueIndex + 1).coerceAtLeast(1)} / ${playbackState.queue.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextTertiary
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("tablet_side_pane_up_next_list"),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(
                    items = upcomingEntries,
                    key = { _, (queueIdx, item) -> "${queueIdx}_${item.ratingKey.ifBlank { item.id }}" }
                ) { _, (queueIdx, upcomingTrack) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSkipToQueueIndex(queueIdx) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("tablet_side_pane_queue_item_$queueIdx"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ZuneArtworkImage(
                            primaryUrl = upcomingTrack.thumbUrl,
                            contentDescription = upcomingTrack.title,
                            artworkType = ZuneArtworkType.ALBUM,
                            ratingKey = upcomingTrack.ratingKey,
                            title = upcomingTrack.title,
                            artistName = upcomingTrack.artist,
                            albumTitle = upcomingTrack.album,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(6.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = upcomingTrack.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = upcomingTrack.artist,
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatSidePaneDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "$mins:${secs.toString().padStart(2, '0')}"
}
