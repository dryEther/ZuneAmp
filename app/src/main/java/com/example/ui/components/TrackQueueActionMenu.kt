package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.PlexRating
import com.example.model.Track
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

/**
 * Consistent track overflow action menu providing one-tap **Play Next** and **Add to Queue**
 * across every track list in ZuneAmp, with optional Playlist, Album, and Artist shortcuts.
 */
@Composable
fun TrackQueueActionMenuButton(
    track: Track,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: ((Track) -> Unit)? = null,
    onGoToAlbum: ((Track) -> Unit)? = null,
    onGoToArtist: ((Track) -> Unit)? = null,
    onRateTrack: ((Track) -> Unit)? = null,
    iconTint: Color = ZuneTextTertiary,
    buttonSize: Dp = 44.dp,
    testTagPrefix: String = "track_menu"
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier
                .size(buttonSize)
                .testTag("${testTagPrefix}_${track.id}")
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.queue_more_options_cd),
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(ZuneSurface)
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.queue_action_play_next),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Medium
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                        contentDescription = null,
                        tint = ZunePink
                    )
                },
                onClick = {
                    expanded = false
                    onPlayNext(track)
                },
                modifier = Modifier.testTag("menu_play_next_${track.id}")
            )

            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.queue_action_add_to_queue),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Medium
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = null,
                        tint = ZuneCyan
                    )
                },
                onClick = {
                    expanded = false
                    onAddToQueue(track)
                },
                modifier = Modifier.testTag("menu_add_to_queue_${track.id}")
            )

            if (onRateTrack != null || onAddToPlaylist != null || onGoToAlbum != null || onGoToArtist != null) {
                HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.6f))
            }

            if (onRateTrack != null) {
                val normalizedRating = PlexRating.normalizePlexRating(track.userRating)
                val ratingMenuLabel = if (normalizedRating > 0f) {
                    "${stringResource(R.string.plex_rating_menu_action)} • ${PlexRating.formatStarsLabel(normalizedRating)}"
                } else {
                    stringResource(R.string.plex_rating_menu_action)
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = ratingMenuLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (normalizedRating > 0f) PlexGold else ZuneWhite,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = PlexGold
                        )
                    },
                    onClick = {
                        expanded = false
                        onRateTrack(track)
                    },
                    modifier = Modifier.testTag("menu_rate_track_${track.id}")
                )
            }

            if (onAddToPlaylist != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.queue_action_add_to_playlist),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZuneTextSecondary
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = ZuneTextSecondary
                        )
                    },
                    onClick = {
                        expanded = false
                        onAddToPlaylist(track)
                    }
                )
            }

            if (onGoToAlbum != null && track.album.isNotBlank()) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.queue_action_go_to_album),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZuneTextSecondary
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Album,
                            contentDescription = null,
                            tint = ZuneTextSecondary
                        )
                    },
                    onClick = {
                        expanded = false
                        onGoToAlbum(track)
                    }
                )
            }

            if (onGoToArtist != null && track.artist.isNotBlank()) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.queue_action_go_to_artist),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZuneTextSecondary
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = ZuneTextSecondary
                        )
                    },
                    onClick = {
                        expanded = false
                        onGoToArtist(track)
                    }
                )
            }
        }
    }
}
