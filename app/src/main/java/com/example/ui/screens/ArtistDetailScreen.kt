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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.example.model.Album
import com.example.model.Artist
import com.example.model.AtmosphereType
import com.example.model.PlaybackSettings
import com.example.model.Track
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.remember
import com.example.ui.animation.rememberAtmosphereBackdropBlurDp
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneAtmosphereBackdropBlur
import com.example.ui.animation.zuneCascadedSlideIn
import com.example.ui.animation.zuneKenBurns
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.components.ZuneProgressiveLoadingFooter
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.formatTime
import com.example.ui.components.rememberProgressiveLazyListLimit
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

@Composable
fun ArtistDetailScreen(
    artist: Artist,
    allAlbums: List<Album>,
    allTracks: List<Track>,
    onBack: () -> Unit,
    onAlbumSelected: (Album) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit = {},
    onAddToQueue: (Track) -> Unit = {},
    onTogglePin: () -> Unit,
    onRateArtist: (Artist, Float) -> Unit = { _, _ -> },
    onRateTrack: (Track, Float) -> Unit = { _, _ -> },
    playbackSettings: PlaybackSettings = PlaybackSettings(),
    isTransitioning: Boolean = false,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }
    var trackForRatingDialog by remember { mutableStateOf<Track?>(null) }
    val listState = rememberLazyListState()
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)

    val artistAlbums = remember(allAlbums, artist.name) {
        allAlbums.filter { it.artist.contains(artist.name, ignoreCase = true) }
    }
    val artistTracks = remember(allTracks, artist.name) {
        allTracks.filter {
            it.artist.contains(artist.name, ignoreCase = true) ||
                com.example.data.player.LibraryDistributionPromptEngine.matchesArtistCredit(it, artist.name)
        }
    }

    val progressiveState = rememberProgressiveLazyListLimit(
        listState = listState,
        totalCount = artistTracks.size,
        initialLimit = 50,
        pageSize = 50,
        prefetchThreshold = 12
    )

    val progressiveArtistTracks = remember(artistTracks, progressiveState.visibleCount) {
        artistTracks.take(progressiveState.visibleCount)
    }

    val backdropBlurDp by rememberAtmosphereBackdropBlurDp(
        playbackSettings = playbackSettings,
        isTransitioning = isTransitioning,
        modeBlurBonusDp = 0f
    )

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        testTag = "artist_detail_pull_to_refresh",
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
                .testTag("artist_detail_kinetic_list"),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
        // Hero Header with artist photo + Dynamic Atmosphere Gaussian Blur
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(0.dp))
                    .zuneCascadedSlideIn(delayMs = 0, initialOffsetDp = 16f)
            ) {
                val effectiveArtistThumb = artist.thumbUrl.ifBlank {
                    artistTracks.firstOrNull { it.artistThumbUrl.isNotBlank() }?.artistThumbUrl
                        ?: artistAlbums.firstOrNull { it.thumbUrl.isNotBlank() }?.thumbUrl
                        ?: ""
                }
                com.example.ui.components.ZuneArtworkImage(
                    primaryUrl = effectiveArtistThumb,
                    contentDescription = artist.name,
                    modifier = Modifier
                        .matchParentSize()
                        .zuneKenBurns()
                        .zuneAtmosphereBackdropBlur(backdropBlurDp),
                    contentScale = ContentScale.Crop,
                    artworkType = com.example.ui.components.ZuneArtworkType.ARTIST,
                    ratingKey = artist.ratingKey.ifBlank { artist.id },
                    title = artist.name,
                    artistName = artist.name
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .zuneAtmosphereBackdropBlur(backdropBlurDp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(ZunePink, ZuneOrange, ZuneDarkBackground)
                                )
                            )
                    )
                }

                // Atmosphere-responsive color wash over artist hero backdrop
                if (playbackSettings.selectedAtmosphere != AtmosphereType.NONE) {
                    val atmosphereTint = when (playbackSettings.selectedAtmosphere) {
                        AtmosphereType.RAINING -> Color(0xFF38BDF8).copy(alpha = 0.22f)
                        AtmosphereType.BEACH_SIDE -> Color(0xFF06B6D4).copy(alpha = 0.20f)
                        AtmosphereType.MIDNIGHT_VINYL -> Color(0xFFF59E0B).copy(alpha = 0.22f)
                        AtmosphereType.FIREPLACE -> Color(0xFFF97316).copy(alpha = 0.24f)
                        AtmosphereType.NIGHT_FOREST -> Color(0xFF10B981).copy(alpha = 0.20f)
                        AtmosphereType.CORIOLIS_SPICE_STORM -> Color(0xFFE05A1B).copy(alpha = 0.26f)
                        AtmosphereType.SIETCH_WATER_CAVERN -> Color(0xFF00D8FF).copy(alpha = 0.24f)
                        AtmosphereType.THUMPER_SHAI_HULUD -> Color(0xFFDFA858).copy(alpha = 0.24f)
                        AtmosphereType.ORNITHOPTER_COCKPIT -> Color(0xFF00D8FF).copy(alpha = 0.20f)
                        AtmosphereType.NONE -> Color.Transparent
                    }
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        atmosphereTint,
                                        Color.Transparent,
                                        ZuneDarkBackground.copy(alpha = 0.6f)
                                    )
                                )
                            )
                    )
                }

                // Vignette gradient
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    ZuneDarkBackground.copy(alpha = 0.4f),
                                    ZuneDarkBackground.copy(alpha = 0.8f),
                                    ZuneDarkBackground
                                )
                            )
                        )
                )

                // Top row with Back Button, Atmosphere Blur Pill, and Pin Button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ZuneDarkBackground.copy(alpha = 0.6f))
                            .testTag("artist_detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = ZuneWhite
                        )
                    }

                    if (playbackSettings.selectedAtmosphere != AtmosphereType.NONE &&
                        playbackSettings.dynamicBackdropBlurEnabled &&
                        backdropBlurDp > 0.5f
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(ZuneDarkBackground.copy(alpha = 0.68f))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("artist_detail_atmosphere_blur_badge")
                        ) {
                            Text(
                                text = "${playbackSettings.selectedAtmosphere.blurProfileLabel.uppercase()} • ${backdropBlurDp.roundToInt()}DP",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexGold,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }

                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ZuneDarkBackground.copy(alpha = 0.6f))
                            .testTag("artist_pin_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = if (artist.isPinned) "Unpin" else "Pin to Quickplay",
                            tint = if (artist.isPinned) ZunePink else ZuneWhite
                        )
                    }
                }

                // Artist Name
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(20.dp)
                ) {
                    Text(
                        text = "artist",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexGold,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )
                    Text(
                        text = artist.name.lowercase(),
                        style = MaterialTheme.typography.displayMedium,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-1).sp
                    )
                }
            }
        }

        // Artist Plex Rating Bar
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp)
            ) {
                com.example.ui.components.PlexStarRatingBar(
                    userRating = artist.userRating,
                    onRate = { newRating -> onRateArtist(artist, newRating) },
                    starSize = 22.dp,
                    touchTargetSize = 48.dp,
                    showNumericLabel = true,
                    testTagPrefix = "artist_detail_rating"
                )
            }
        }

        // Bio snippet
        if (artist.bio.isNotEmpty()) {
            item {
                Text(
                    text = artist.bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZuneTextSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    lineHeight = 20.sp
                )
            }
        }

        // Quick Actions
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .zuneCascadedSlideIn(delayMs = 25, initialOffsetDp = 22f),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (artistTracks.isNotEmpty()) {
                    Button(
                        onClick = { onPlayTrack(artistTracks.first(), artistTracks) },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .testTag("play_artist_button"),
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
                        Text("play artist", color = ZuneWhite, fontWeight = FontWeight.Bold)
                    }

                    Button(
                        onClick = {
                            val shuffled = artistTracks.shuffled()
                            onPlayTrack(shuffled.first(), shuffled)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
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
        }

        // Albums Carousel
        if (artistAlbums.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .zuneCascadedSlideIn(delayMs = 45, initialOffsetDp = 26f)
                ) {
                    Text(
                        text = "albums",
                        style = MaterialTheme.typography.headlineSmall,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Light,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(artistAlbums) { album ->
                            Column(
                                modifier = Modifier
                                    .width(130.dp)
                                    .clickable { onAlbumSelected(album) }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(130.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ZuneSurfaceVariant)
                                ) {
                                    com.example.ui.components.ZuneArtworkImage(
                                        primaryUrl = album.thumbUrl,
                                        contentDescription = album.title,
                                        modifier = Modifier.matchParentSize(),
                                        contentScale = ContentScale.Crop,
                                        artworkType = com.example.ui.components.ZuneArtworkType.ALBUM,
                                        ratingKey = album.ratingKey.ifBlank { album.id },
                                        title = album.title,
                                        artistName = album.artist.ifBlank { artist.name },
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
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 26.sp
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = album.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ZuneWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = album.year.toString(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextTertiary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Tracks List
        item {
            Column(
                modifier = Modifier
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp)
                    .zuneCascadedSlideIn(delayMs = 60, initialOffsetDp = 28f)
            ) {
                Text(
                    text = "songs",
                    style = MaterialTheme.typography.headlineSmall,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Light
                )
            }
        }

        items(
            items = progressiveArtistTracks,
            key = { "artist_detail_trk_${it.id}" }
        ) { track ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlayTrack(track, artistTracks) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ZuneSurfaceVariant)
                ) {
                    com.example.ui.components.ZuneArtworkImage(
                        primaryUrl = track.thumbUrl,
                        contentDescription = track.album,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                        artworkType = com.example.ui.components.ZuneArtworkType.TRACK,
                        ratingKey = track.ratingKey.ifBlank { track.id },
                        title = track.title,
                        artistName = track.artist.ifBlank { artist.name },
                        albumTitle = track.album
                    ) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Brush.linearGradient(listOf(ZunePink.copy(alpha = 0.6f), ZuneOrange.copy(alpha = 0.6f)))),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = track.title.take(1).uppercase(),
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = ZuneWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.album,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (track.userRating > 0f) {
                    com.example.ui.components.PlexRatingCompactBadge(
                        userRating = track.userRating,
                        onClick = { trackForRatingDialog = track },
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }

                Text(
                    text = formatTime(track.durationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextTertiary
                )

                com.example.ui.components.TrackQueueActionMenuButton(
                    track = track,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onRateTrack = { trackForRatingDialog = it },
                    buttonSize = 36.dp,
                    testTagPrefix = "artist_track_queue_menu"
                )
            }
        }

        if (progressiveState.hasMore) {
            item(key = "artist_detail_progressive_footer") {
                ZuneProgressiveLoadingFooter(
                    loadedCount = progressiveArtistTracks.size,
                    totalCount = artistTracks.size,
                    onLoadMoreClick = { progressiveState.loadMore(50) }
                )
            }
        }
        }

        val targetRateTrack = trackForRatingDialog
        if (targetRateTrack != null) {
            val liveTrack = artistTracks.firstOrNull {
                it.ratingKey == targetRateTrack.ratingKey || it.id == targetRateTrack.id
            } ?: targetRateTrack
            com.example.ui.components.PlexRatingPickerDialog(
                title = liveTrack.title,
                subtitle = "${liveTrack.artist} • ${liveTrack.album}",
                currentRating = liveTrack.userRating,
                onRate = { newRating -> onRateTrack(liveTrack, newRating) },
                onDismiss = { trackForRatingDialog = null }
            )
        }
    }
}
