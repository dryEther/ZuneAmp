package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.SmartPlaylistBundle
import com.example.model.Track
import com.example.ui.animation.zuneHorizontalCarousel
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

/**
 * Editorial "made for now" horizontal carousel showcasing auto-updating Smart Playlists with
 * procedural album-palette generative covers.
 */
@Composable
fun SmartPlaylistsCarousel(
    bundles: List<SmartPlaylistBundle>,
    isRefreshing: Boolean,
    skinMode: AppSkinMode,
    onOpenBundle: (SmartPlaylistBundle) -> Unit,
    onPlayBundle: (SmartPlaylistBundle) -> Unit,
    onRefreshBundles: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (bundles.isEmpty() && !isRefreshing) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_playlists_carousel_section")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.smart_playlists_section_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Light,
                    letterSpacing = (-0.8).sp
                )
                Text(
                    text = if (isRefreshing) {
                        stringResource(R.string.smart_playlists_refreshing)
                    } else {
                        stringResource(R.string.smart_playlists_section_subtitle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onRefreshBundles,
                enabled = !isRefreshing,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("smart_playlists_refresh_button")
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = ZunePink,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.smart_playlists_refresh_cd),
                        tint = ZuneTextSecondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val carouselListState = rememberLazyListState()
        LazyRow(
            state = carouselListState,
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .zuneHorizontalCarousel(
                    state = carouselListState,
                    id = "smart_playlists_carousel_row"
                )
                .testTag("smart_playlists_lazy_row")
        ) {
            items(items = bundles, key = { it.id }) { bundle ->
                SmartPlaylistEditorialCard(
                    bundle = bundle,
                    skinMode = skinMode,
                    onClick = { onOpenBundle(bundle) },
                    onQuickPlay = { onPlayBundle(bundle) }
                )
            }
        }
    }
}

@Composable
fun SmartPlaylistEditorialCard(
    bundle: SmartPlaylistBundle,
    skinMode: AppSkinMode,
    onClick: () -> Unit,
    onQuickPlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(178.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("smart_playlist_card_${bundle.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        ) {
            GenerativePlaylistCover(
                spec = bundle.coverSpec,
                skinMode = skinMode,
                compact = true,
                modifier = Modifier.fillMaxSize()
            )

            // Quick Play floating action pill in bottom-right corner
            Surface(
                shape = CircleShape,
                color = ZunePink,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onQuickPlay)
                    .testTag("smart_playlist_quick_play_${bundle.id}")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.smart_playlists_play_all),
                        tint = ZuneWhite,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = bundle.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = ZuneTextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 16.sp
        )

        Spacer(modifier = Modifier.height(3.dp))

        Text(
            text = "${bundle.tracks.size} tracks • ${bundle.sourceBadge}",
            style = MaterialTheme.typography.labelSmall,
            color = ZuneTextTertiary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Full-screen editorial detail dialog for any auto-updating Smart Playlist or Sonic Adventure.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartPlaylistDetailDialog(
    bundle: SmartPlaylistBundle,
    skinMode: AppSkinMode,
    onDismiss: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onSaveAsPlaylist: (SmartPlaylistBundle) -> Unit,
    onRefresh: (() -> Unit)? = null
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler(onBack = onDismiss)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ZuneDarkBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .testTag("smart_playlist_detail_dialog"),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "header_controls") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = ZunePink,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = bundle.sourceBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = ZunePink,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                        Row {
                            if (onRefresh != null) {
                                IconButton(
                                    onClick = onRefresh,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("smart_playlist_detail_refresh")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = stringResource(R.string.smart_playlists_refresh_cd),
                                        tint = ZuneTextSecondary
                                    )
                                }
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("smart_playlist_detail_close")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.smart_playlists_close_cd),
                                    tint = ZuneWhite
                                )
                            }
                        }
                    }
                }

                item(key = "hero_cover") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GenerativePlaylistCover(
                            spec = bundle.coverSpec,
                            skinMode = skinMode,
                            compact = false,
                            modifier = Modifier
                                .size(152.dp)
                                .testTag("smart_playlist_detail_cover")
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bundle.title,
                                style = MaterialTheme.typography.headlineMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.7).sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = bundle.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            val totalMin = (bundle.tracks.sumOf { it.durationMs } / 60_000L).coerceAtLeast(1L)
                            Text(
                                text = "${bundle.tracks.size} tracks • $totalMin min",
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneTextTertiary
                            )
                        }
                    }
                }

                item(key = "intelligence_reason_card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ZuneSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, ZuneSurfaceHighlight.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.smart_playlists_why_header),
                                style = MaterialTheme.typography.labelSmall,
                                color = ZunePink,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = bundle.reasonLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextPrimary
                            )
                            if (bundle.freshReleaseHighlights.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.smart_playlists_fresh_releases_header),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneGreen,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.9.sp
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    bundle.freshReleaseHighlights.forEach { release ->
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = ZuneSurfaceVariant
                                        ) {
                                            Text(
                                                text = release,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneWhite,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "action_buttons") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                bundle.tracks.firstOrNull()?.let { first ->
                                    onPlayTrack(first, bundle.tracks)
                                }
                            },
                            enabled = bundle.tracks.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ZunePink,
                                contentColor = ZuneWhite
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("smart_playlist_play_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.smart_playlists_play_all),
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val shuffled = bundle.tracks.shuffled()
                                shuffled.firstOrNull()?.let { first ->
                                    onPlayTrack(first, shuffled)
                                }
                            },
                            enabled = bundle.tracks.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("smart_playlist_shuffle_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = stringResource(R.string.smart_playlists_shuffle_all),
                                tint = ZuneWhite,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        OutlinedButton(
                            onClick = { onSaveAsPlaylist(bundle) },
                            enabled = bundle.tracks.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("smart_playlist_save_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.BookmarkAdd,
                                contentDescription = stringResource(R.string.smart_playlists_save_playlist),
                                tint = ZuneWhite,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                itemsIndexed(
                    items = bundle.tracks,
                    key = { index, track -> "${track.ratingKey.ifBlank { track.id }}_$index" }
                ) { index, track ->
                    val isAnchor = bundle.anchorTrackIndices.contains(index)
                    val anchorOrder = if (isAnchor) {
                        bundle.anchorTrackIndices.sorted().indexOf(index) + 1
                    } else 0

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isAnchor) ZunePink.copy(alpha = 0.14f) else ZuneSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .border(
                                width = 1.dp,
                                color = if (isAnchor) ZunePink.copy(alpha = 0.50f) else Color.Transparent,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable { onPlayTrack(track, bundle.tracks) }
                            .testTag("smart_playlist_track_row_$index")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ZuneSurfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                AsyncImage(
                                    model = track.thumbUrl.ifBlank { track.artistThumbUrl },
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                if (bundle.anchorTrackIndices.isNotEmpty()) {
                                    Text(
                                        text = if (isAnchor) {
                                            stringResource(R.string.sonic_adventure_anchor_badge, anchorOrder)
                                        } else {
                                            stringResource(R.string.sonic_adventure_bridge_badge)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isAnchor) ZunePink else ZuneTextTertiary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 9.5.sp,
                                        letterSpacing = 0.8.sp
                                    )
                                }
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${track.artist} • ${track.album}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            TrackQueueActionMenuButton(
                                track = track,
                                onPlayNext = onPlayNext,
                                onAddToQueue = onAddToQueue,
                                buttonSize = 48.dp,
                                testTagPrefix = "smart_playlist_track_menu"
                            )
                        }
                    }
                }
            }
        }
    }
}
