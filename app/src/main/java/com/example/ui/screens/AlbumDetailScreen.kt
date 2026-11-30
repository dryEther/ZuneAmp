package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.remote.LrcParser
import com.example.model.Album
import com.example.model.Track
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.remember
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneCascadedSlideIn
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.components.ZuneProgressiveLoadingFooter
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.formatTime
import com.example.ui.components.rememberProgressiveLazyListLimit
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

@Composable
fun AlbumDetailScreen(
    album: Album,
    allTracks: List<Track>,
    onBack: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onTogglePin: () -> Unit,
    onToggleFavoriteAlbum: () -> Unit = {},
    onPrefetchAlbumLyrics: () -> Unit = {},
    isPrefetchingLyrics: Boolean = false,
    lyricsPrefetchStatusMessage: String? = null,
    downloadedTrackIds: Set<String> = emptySet(),
    activeDownloadIds: Set<String> = emptySet(),
    onDownloadTrack: (Track) -> Unit = {},
    onDownloadAlbum: (Album, List<Track>) -> Unit = { _, _ -> },
    onRemoveDownload: (String) -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }
    val listState = rememberLazyListState()
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)

    val albumTracks = remember(allTracks, album.id, album.ratingKey, album.title, album.artist) {
        allTracks.filter {
            it.album.equals(album.title, ignoreCase = true) ||
                (it.parentRatingKey.isNotEmpty() && it.parentRatingKey == album.ratingKey)
        }.ifEmpty {
            allTracks.filter { it.artist.equals(album.artist, ignoreCase = true) }
        }
    }

    val progressiveState = rememberProgressiveLazyListLimit(
        listState = listState,
        totalCount = albumTracks.size,
        initialLimit = 50,
        pageSize = 50,
        prefetchThreshold = 12
    )

    val progressiveAlbumTracks = remember(albumTracks, progressiveState.visibleCount) {
        albumTracks.take(progressiveState.visibleCount)
    }

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        testTag = "album_detail_pull_to_refresh",
        modifier = modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = kineticFling,
            modifier = Modifier
                .fillMaxSize()
                .background(ZuneDarkBackground)
                .zuneKineticScrollContainer(kineticState)
                .testTag("album_detail_kinetic_list"),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
        // Top Back Button & Pin Status
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .zuneCascadedSlideIn(delayMs = 0, initialOffsetDp = 16f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("album_detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = ZuneWhite
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "album",
                        style = MaterialTheme.typography.titleMedium,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-0.5).sp
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleFavoriteAlbum,
                        modifier = Modifier.testTag("album_favorite_button")
                    ) {
                        Icon(
                            imageVector = if (album.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (album.isFavorite) "Remove Favorite Album" else "Favorite Album & Pre-fetch Lyrics",
                            tint = if (album.isFavorite) ZunePink else ZuneTextTertiary
                        )
                    }
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier.testTag("album_pin_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = if (album.isPinned) "Unpin" else "Pin to Quickplay",
                            tint = if (album.isPinned) ZunePink else ZuneTextTertiary
                        )
                    }
                }
            }
        }

        // Album Hero Art & Info
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .zuneCascadedSlideIn(delayMs = 25, initialOffsetDp = 22f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(210.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ZuneSurfaceVariant)
                ) {
                    val effectiveAlbumThumb = album.thumbUrl.ifBlank {
                        albumTracks.firstOrNull { it.thumbUrl.isNotBlank() }?.thumbUrl.orEmpty()
                    }
                    com.example.ui.components.ZuneArtworkImage(
                        primaryUrl = effectiveAlbumThumb,
                        contentDescription = album.title,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                        artworkType = com.example.ui.components.ZuneArtworkType.ALBUM,
                        ratingKey = album.ratingKey.ifBlank { album.id },
                        title = album.title,
                        artistName = album.artist,
                        albumTitle = album.title
                    ) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = album.title.take(1).uppercase(),
                                color = ZuneWhite,
                                fontSize = 48.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = album.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = album.artist,
                    style = MaterialTheme.typography.titleMedium,
                    color = ZunePink,
                    fontWeight = FontWeight.Normal
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "${if (album.year > 0) "${album.year}  •  " else ""}${albumTracks.size} tracks",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextSecondary
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (albumTracks.isNotEmpty()) {
                        Button(
                            onClick = { onPlayTrack(albumTracks.first(), albumTracks) },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("play_album_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = ZunePink),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = ZuneWhite,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("play album", color = ZuneWhite, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = {
                                val shuffled = albumTracks.shuffled()
                                onPlayTrack(shuffled.first(), shuffled)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ZuneSurfaceHighlight),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = null,
                                tint = ZuneWhite,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("shuffle", color = ZuneWhite)
                        }
                    }
                }

                // Download Album Offline Button
                if (albumTracks.isNotEmpty()) {
                    val allAlbumDownloaded = albumTracks.isNotEmpty() && albumTracks.all { trk ->
                        val key = trk.ratingKey.ifBlank { trk.id }
                        downloadedTrackIds.contains(key)
                    }
                    val isAnyAlbumDownloading = albumTracks.any { trk ->
                        val key = trk.ratingKey.ifBlank { trk.id }
                        activeDownloadIds.contains(key)
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = {
                            if (allAlbumDownloaded) {
                                albumTracks.forEach { trk ->
                                    val key = trk.ratingKey.ifBlank { trk.id }
                                    onRemoveDownload(key)
                                }
                            } else {
                                onDownloadAlbum(album, albumTracks)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("download_album_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isAnyAlbumDownloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = PlexGold,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("downloading album…", color = PlexGold, style = MaterialTheme.typography.labelMedium)
                        } else if (allAlbumDownloaded) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = ZuneGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("album downloaded (offline)", color = ZuneGreen, style = MaterialTheme.typography.labelMedium)
                        } else {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                tint = ZuneWhite,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("download album offline", color = ZuneWhite, style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    // Synced Lyrics Pre-fetch Button & Cache Status
                    val syncedTracksCount = albumTracks.count { LrcParser.containsLrcTimestamps(it.lyrics) }
                    val cachedAnyLyricsCount = albumTracks.count { it.lyrics.isNotBlank() }
                    val allAlbumLyricsSynced = albumTracks.isNotEmpty() && syncedTracksCount == albumTracks.size

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = onPrefetchAlbumLyrics,
                        enabled = !isPrefetchingLyrics,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .testTag("prefetch_album_lyrics_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isPrefetchingLyrics) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                color = ZunePink,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = lyricsPrefetchStatusMessage ?: "pre-fetching synced lyrics…",
                                color = ZunePink,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (allAlbumLyricsSynced) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = ZuneGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "synced lyrics cached ($syncedTracksCount/${albumTracks.size} ready)",
                                color = ZuneGreen,
                                style = MaterialTheme.typography.labelMedium
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = if (cachedAnyLyricsCount > 0) PlexGold else ZuneWhite,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            val labelText = when {
                                syncedTracksCount > 0 -> "pre-fetch synced lyrics ($syncedTracksCount/${albumTracks.size} synced)"
                                cachedAnyLyricsCount > 0 -> "upgrade to synced lyrics ($cachedAnyLyricsCount/${albumTracks.size} cached)"
                                else -> "pre-fetch synced lyrics"
                            }
                            Text(
                                text = labelText,
                                color = if (cachedAnyLyricsCount > 0) PlexGold else ZuneWhite,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }

        // Tracklist Header
        item {
            Spacer(modifier = Modifier.height(24.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .zuneCascadedSlideIn(delayMs = 45, initialOffsetDp = 26f)
            ) {
                Text(
                    text = "tracks",
                    style = MaterialTheme.typography.headlineSmall,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Light
                )
            }
        }

        itemsIndexed(
            items = progressiveAlbumTracks,
            key = { index, trk -> "album_trk_${index}_${trk.id}" }
        ) { index, track ->
            val trackKey = track.ratingKey.ifBlank { track.id }
            val isTrackDownloaded = downloadedTrackIds.contains(trackKey)
            val isTrackDownloading = activeDownloadIds.contains(trackKey)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlayTrack(track, albumTracks) }
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .testTag("album_track_row_${track.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZuneTextTertiary,
                    modifier = Modifier.width(28.dp)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = ZuneWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = formatTime(track.durationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextTertiary,
                    modifier = Modifier.padding(end = 6.dp)
                )

                IconButton(
                    onClick = {
                        if (isTrackDownloaded) {
                            onRemoveDownload(trackKey)
                        } else {
                            onDownloadTrack(track)
                        }
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("download_track_button_${track.id}")
                ) {
                    if (isTrackDownloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = PlexGold,
                            strokeWidth = 2.dp
                        )
                    } else if (isTrackDownloaded) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Downloaded for offline",
                            tint = ZuneGreen,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download track offline",
                            tint = ZuneTextTertiary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        if (progressiveState.hasMore) {
            item(key = "album_detail_progressive_footer") {
                ZuneProgressiveLoadingFooter(
                    loadedCount = progressiveAlbumTracks.size,
                    totalCount = albumTracks.size,
                    onLoadMoreClick = { progressiveState.loadMore(50) }
                )
            }
        }
        }
    }
}
