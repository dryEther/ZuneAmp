package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.FavoriteTrackEntity
import com.example.model.Album
import com.example.model.Artist
import com.example.model.PivotSection
import com.example.model.Playlist
import com.example.model.Track
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.example.ui.animation.BindZunePivotHaptics
import com.example.ui.animation.ZunePivotHapticEvent
import com.example.ui.animation.rememberZunePivotFlingBehavior
import com.example.ui.animation.rememberZunePivotHapticController
import com.example.ui.animation.zuneDirectionalPagerInterceptor
import com.example.ui.animation.zunePivotPageParallax
import com.example.ui.animation.zuneTilt
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneFontFamily
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlin.math.absoluteValue
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Defines the three core Zune collection pivot categories ('Albums', 'Artists', 'Playlists')
 * for horizontal swipeable Pivot navigation.
 */
enum class ZuneCollectionTab(
    val title: String,
    val displayLabel: String,
    val subtitle: String,
    val targetSection: PivotSection
) {
    ALBUMS(
        title = "albums",
        displayLabel = "Albums",
        subtitle = "by release",
        targetSection = PivotSection.ALBUMS
    ),
    ARTISTS(
        title = "artists",
        displayLabel = "Artists",
        subtitle = "by name",
        targetSection = PivotSection.ARTISTS
    ),
    PLAYLISTS(
        title = "playlists",
        displayLabel = "Playlists",
        subtitle = "collections",
        targetSection = PivotSection.PLAYLISTS
    );

    companion object {
        fun fromPivotSection(section: PivotSection): ZuneCollectionTab? {
            return entries.firstOrNull { it.targetSection == section }
        }
    }
}

/**
 * Compact Zune Pivot Switcher Bar integrated into the top-level panoramic header.
 * Allows users to either tap or horizontally swipe across 'Albums', 'Artists', and 'Playlists'
 * to immediately pivot between collection views with Zune spring physics.
 */
@Composable
fun ZuneCollectionQuickPivotBar(
    activeSection: PivotSection,
    onSelectSection: (PivotSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTab = ZuneCollectionTab.fromPivotSection(activeSection)
    var cumulativeDrag by remember { mutableFloatStateOf(0f) }

    Surface(
        color = ZuneSurface.copy(alpha = 0.72f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .pointerInput(activeTab) {
                detectHorizontalDragGestures(
                    onDragStart = { cumulativeDrag = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        cumulativeDrag += dragAmount
                    },
                    onDragEnd = {
                        val thresholdPx = 42.dp.toPx()
                        val tabs = ZuneCollectionTab.entries
                        val currentIndex = activeTab?.ordinal ?: 0
                        if (cumulativeDrag < -thresholdPx) {
                            val nextTab = tabs[(currentIndex + 1).coerceAtMost(tabs.lastIndex)]
                            onSelectSection(nextTab.targetSection)
                        } else if (cumulativeDrag > thresholdPx) {
                            val prevTab = tabs[(currentIndex - 1).coerceAtLeast(0)]
                            onSelectSection(prevTab.targetSection)
                        }
                        cumulativeDrag = 0f
                    }
                )
            }
            .testTag("quick_pivot_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ZuneCollectionTab.entries.forEach { tab ->
                    val isSelected = activeSection == tab.targetSection
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isSelected) {
                                    Brush.horizontalGradient(
                                        listOf(
                                            ZunePink.copy(alpha = 0.25f),
                                            ZuneOrange.copy(alpha = 0.18f)
                                        )
                                    )
                                } else {
                                    Brush.horizontalGradient(
                                        listOf(Color.Transparent, Color.Transparent)
                                    )
                                }
                            )
                            .clickable { onSelectSection(tab.targetSection) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("quick_pivot_${tab.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = tab.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = ZuneFontFamily,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Light,
                                    fontSize = if (isSelected) 17.sp else 15.sp,
                                    letterSpacing = (-0.5).sp
                                ),
                                color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .height(3.dp)
                                    .width(if (isSelected) 28.dp else 0.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        if (isSelected) {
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
        }
    }
}

/**
 * Panoramic Zune Pivot Header specifically tailored for the 3-way Collection Pivot
 * ('albums', 'artists', 'playlists'). Tracks continuous horizontal pager offset at 60fps
 * with bleeding Metro typography and count badges.
 */
@Composable
fun ZuneCollectionPanoramicHeader(
    pagerState: PagerState,
    tabs: List<ZuneCollectionTab> = ZuneCollectionTab.entries,
    counts: Map<ZuneCollectionTab, Int> = emptyMap(),
    onTabClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val continuousPage by remember {
        derivedStateOf {
            pagerState.currentPage + pagerState.currentPageOffsetFraction
        }
    }

    Layout(
        content = {
            tabs.forEachIndexed { index, tab ->
                val pageOffset = (continuousPage - index).absoluteValue
                val activeFraction = (1f - pageOffset).coerceIn(0f, 1f)
                val itemCount = counts[tab] ?: 0

                Column(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onTabClick(index)
                        }
                        .testTag("collection_pivot_tab_${tab.name.lowercase()}"),
                    horizontalAlignment = Alignment.Start
                ) {
                    val titleColor = if (activeFraction > 0.40f) {
                        ZuneWhite.copy(alpha = (0.55f + 0.45f * activeFraction).coerceIn(0.55f, 1f))
                    } else {
                        ZuneTextTertiary.copy(alpha = (0.32f + 0.40f * activeFraction).coerceIn(0.30f, 0.70f))
                    }

                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.displayMedium.copy(
                                fontFamily = ZuneFontFamily,
                                fontSize = if (activeFraction > 0.40f) 38.sp else 32.sp,
                                lineHeight = if (activeFraction > 0.40f) 42.sp else 36.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-1.4).sp,
                                textAlign = TextAlign.Start
                            ),
                            color = titleColor,
                            modifier = Modifier.graphicsLayer {
                                val scale = 0.92f + (0.08f * activeFraction)
                                scaleX = scale
                                scaleY = scale
                            }
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        Text(
                            text = itemCount.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = ZuneFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            ),
                            color = if (activeFraction > 0.5f) ZunePink else ZuneTextTertiary.copy(alpha = 0.5f),
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .height(3.dp)
                            .width((40 * activeFraction).dp.coerceAtLeast(1.dp))
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                if (activeFraction > 0.05f) {
                                    Brush.horizontalGradient(listOf(ZunePink, ZuneOrange))
                                } else {
                                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                }
                            )
                    )
                }
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val startPaddingPx = 20.dp.roundToPx()
        val gapPx = 26.dp.roundToPx()

        var currentX = startPaddingPx
        val titleXs = IntArray(placeables.size)
        for (i in placeables.indices) {
            titleXs[i] = currentX
            currentX += placeables[i].width + gapPx
        }

        val clampedPage = continuousPage.coerceIn(0f, (placeables.size - 1).toFloat())
        val basePage = clampedPage.toInt().coerceIn(0, placeables.size - 1)
        val frac = (clampedPage - basePage).coerceIn(0f, 1f)
        val nextPage = (basePage + 1).coerceAtMost(placeables.size - 1)

        val baseOffset = titleXs[basePage] - startPaddingPx
        val nextOffset = titleXs[nextPage] - startPaddingPx
        val scrollOffsetPx = (baseOffset * (1f - frac) + nextOffset * frac).roundToInt()

        val maxHeight = placeables.maxOfOrNull { it.height } ?: 0

        layout(constraints.maxWidth, maxHeight) {
            for (i in placeables.indices) {
                val placedX = titleXs[i] - scrollOffsetPx
                placeables[i].placeRelative(
                    x = placedX,
                    y = maxHeight - placeables[i].height
                )
            }
        }
    }
}

/**
 * Horizontally Swipeable Zune 'Pivot' Navigation Component for switching between
 * 'Albums', 'Artists', and 'Playlists' views.
 *
 * Implements the authentic Zune HD / Windows Phone 7 Pivot pattern:
 * - Oversized bleeding lowercase panoramic headers ('albums', 'artists', 'playlists')
 * - Synchronous parallax header tracking & momentum-based snapping fling physics
 * - Interactive quick-switch pills + full-screen section jump
 * - Tactile haptic ticks on swipe threshold crossings
 */
@Composable
fun ZuneCollectionPivot(
    albums: List<Album>,
    artists: List<Artist>,
    playlists: List<Playlist>,
    favoriteTracks: List<FavoriteTrackEntity> = emptyList(),
    allTracks: List<Track> = emptyList(),
    initialTab: ZuneCollectionTab = ZuneCollectionTab.ALBUMS,
    onTabChanged: ((ZuneCollectionTab) -> Unit)? = null,
    onSelectAlbum: (Album) -> Unit,
    onSelectArtist: (Artist) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onNavigateFullSection: ((PivotSection) -> Unit)? = null,
    onHapticTriggered: ((ZunePivotHapticEvent, Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tabs = ZuneCollectionTab.entries
    val pagerState = rememberPagerState(
        initialPage = tabs.indexOf(initialTab).coerceAtLeast(0),
        pageCount = { tabs.size }
    )
    val coroutineScope = rememberCoroutineScope()
    val hapticController = rememberZunePivotHapticController(onHapticTriggered = onHapticTriggered)

    BindZunePivotHaptics(
        pagerState = pagerState,
        hapticController = hapticController
    )

    LaunchedEffect(pagerState.currentPage) {
        onTabChanged?.invoke(tabs[pagerState.currentPage])
    }

    val counts = remember(albums.size, artists.size, playlists.size, favoriteTracks.size) {
        mapOf(
            ZuneCollectionTab.ALBUMS to albums.size,
            ZuneCollectionTab.ARTISTS to artists.size,
            ZuneCollectionTab.PLAYLISTS to (playlists.size + if (favoriteTracks.isNotEmpty()) 1 else 0)
        )
    }

    val activeTab = tabs.getOrElse(pagerState.currentPage) { ZuneCollectionTab.ALBUMS }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("zune_collection_pivot"),
        shape = RoundedCornerShape(18.dp),
        color = ZuneSurface.copy(alpha = 0.88f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp)
        ) {
            // Top Meta Row: Zune Collection Pivot indicator + Open Full View action
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(ZunePink)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "COLLECTION PIVOT // ${activeTab.subtitle.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexGold,
                        letterSpacing = 1.4.sp,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }

                if (onNavigateFullSection != null) {
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                hapticController.performHeaderTap(pagerState.currentPage)
                                onNavigateFullSection(activeTab.targetSection)
                            }
                            .testTag("collection_pivot_expand_button"),
                        color = ZuneSurfaceHighlight.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ALL ${activeTab.title.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                fontSize = 10.sp
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Open full ${activeTab.displayLabel} view",
                                tint = ZunePink,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            // Bleeding Zune Panoramic Header ('albums'   'artists'   'playlists')
            ZuneCollectionPanoramicHeader(
                pagerState = pagerState,
                tabs = tabs,
                counts = counts,
                onTabClick = { targetIndex ->
                    if (targetIndex != pagerState.currentPage) {
                        hapticController.performHeaderTap(targetIndex)
                    }
                    coroutineScope.launch {
                        pagerState.animateScrollToPage(
                            page = targetIndex,
                            animationSpec = spring(
                                dampingRatio = 0.80f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                    }
                }
            )

            // Segmented Pivot Indicator Pills for instant tactile switching
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { index, tab ->
                    val isSelected = pagerState.currentPage == index
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (index != pagerState.currentPage) {
                                    hapticController.performHeaderTap(index)
                                }
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(
                                        page = index,
                                        animationSpec = spring(
                                            dampingRatio = 0.80f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                }
                            }
                            .testTag("collection_pivot_pill_${tab.name.lowercase()}"),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) ZunePink.copy(alpha = 0.22f) else ZuneSurfaceVariant
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = when (tab) {
                                    ZuneCollectionTab.ALBUMS -> Icons.Default.Album
                                    ZuneCollectionTab.ARTISTS -> Icons.Default.Person
                                    ZuneCollectionTab.PLAYLISTS -> Icons.Default.PlaylistPlay
                                },
                                contentDescription = tab.displayLabel,
                                tint = if (isSelected) ZunePink else ZuneTextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = tab.displayLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            val zuneFlingBehavior = rememberZunePivotFlingBehavior(
                pagerState = pagerState,
                maxPagesPerFlick = 1
            )

            // Horizontally Swipeable Pager across 'Albums', 'Artists', and 'Playlists'
            HorizontalPager(
                state = pagerState,
                flingBehavior = zuneFlingBehavior,
                beyondViewportPageCount = 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .zuneDirectionalPagerInterceptor(
                        pagerState = pagerState,
                        maxPagesPerFlick = 1
                    )
                    .testTag("collection_pivot_pager")
            ) { page ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zunePivotPageParallax(page = page, pagerState = pagerState)
                    ) {
                        when (tabs[page]) {
                            ZuneCollectionTab.ALBUMS -> {
                                CollectionPivotAlbumsPage(
                                    albums = albums,
                                    onSelectAlbum = onSelectAlbum
                                )
                            }
                            ZuneCollectionTab.ARTISTS -> {
                                CollectionPivotArtistsPage(
                                    artists = artists,
                                    allTracks = allTracks,
                                    onSelectArtist = onSelectArtist,
                                    onPlayTrack = onPlayTrack
                                )
                            }
                            ZuneCollectionTab.PLAYLISTS -> {
                                CollectionPivotPlaylistsPage(
                                    playlists = playlists,
                                    favoriteTracks = favoriteTracks,
                                    allTracks = allTracks,
                                    onPlayTrack = onPlayTrack
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionPivotAlbumsPage(
    albums: List<Album>,
    onSelectAlbum: (Album) -> Unit
) {
    if (albums.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .testTag("collection_pivot_albums_page"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No albums indexed yet. Connect or sync your Plex library to browse releases.",
                style = MaterialTheme.typography.bodyMedium,
                color = ZuneTextSecondary,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    val gridState = rememberLazyGridState()
    val progressiveState = rememberProgressiveLazyGridLimit(
        gridState = gridState,
        totalCount = albums.size,
        initialLimit = 12,
        pageSize = 12,
        prefetchThreshold = 4
    )
    val visibleAlbums = remember(albums, progressiveState.visibleCount) {
        albums.take(progressiveState.visibleCount)
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("collection_pivot_albums_page")
    ) {
        items(
            items = visibleAlbums,
            key = { "pivot_alb_${it.id}" }
        ) { album ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .zuneTilt(scaleDown = 0.95f, onClick = { onSelectAlbum(album) })
                    .testTag("collection_pivot_album_${album.id}"),
                shape = RoundedCornerShape(12.dp),
                color = ZuneSurfaceVariant
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                        contentAlignment = Alignment.Center
                    ) {
                        ZuneArtworkImage(
                            primaryUrl = album.thumbUrl,
                            contentDescription = album.title,
                            modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop,
                            artworkType = ZuneArtworkType.ALBUM,
                            ratingKey = album.ratingKey.ifBlank { album.id },
                            title = album.title,
                            artistName = album.artist,
                            albumTitle = album.title
                        ) {
                            Icon(
                                imageVector = Icons.Default.Album,
                                contentDescription = null,
                                tint = ZuneWhite,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = album.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = album.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (album.year > 0 || album.trackCount > 0) {
                            Text(
                                text = buildString {
                                    if (album.year > 0) append("${album.year}")
                                    if (album.year > 0 && album.trackCount > 0) append(" • ")
                                    if (album.trackCount > 0) append("${album.trackCount} trk")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexGold,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionPivotArtistsPage(
    artists: List<Artist>,
    allTracks: List<Track>,
    onSelectArtist: (Artist) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit
) {
    if (artists.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .testTag("collection_pivot_artists_page"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No artists indexed yet. Swipe or sync your library to explore artists.",
                style = MaterialTheme.typography.bodyMedium,
                color = ZuneTextSecondary,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    val gridState = rememberLazyGridState()
    val progressiveState = rememberProgressiveLazyGridLimit(
        gridState = gridState,
        totalCount = artists.size,
        initialLimit = 10,
        pageSize = 12,
        prefetchThreshold = 4
    )
    val visibleArtists = remember(artists, progressiveState.visibleCount) {
        artists.take(progressiveState.visibleCount)
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(1),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("collection_pivot_artists_page")
    ) {
        items(
            items = visibleArtists,
            key = { "pivot_art_${it.id}" }
        ) { artist ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .zuneTilt(scaleDown = 0.96f, onClick = { onSelectArtist(artist) })
                    .testTag("collection_pivot_artist_${artist.id}"),
                shape = RoundedCornerShape(12.dp),
                color = ZuneSurfaceVariant
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(PlexGold, ZunePink))),
                        contentAlignment = Alignment.Center
                    ) {
                        ZuneArtworkImage(
                            primaryUrl = artist.thumbUrl,
                            contentDescription = artist.name,
                            modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop,
                            artworkType = ZuneArtworkType.ARTIST,
                            ratingKey = artist.ratingKey.ifBlank { artist.id },
                            title = artist.name,
                            artistName = artist.name
                        ) {
                            Text(
                                text = artist.name.take(1).uppercase(),
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = artist.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${artist.albumCount} albums • ${artist.trackCount} tracks",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }

                    IconButton(
                        onClick = {
                            val artistTracks = allTracks.filter {
                                it.artist.contains(artist.name, ignoreCase = true)
                            }.shuffled().ifEmpty { allTracks.shuffled().take(20) }
                            if (artistTracks.isNotEmpty()) {
                                onPlayTrack(artistTracks.first(), artistTracks)
                            } else {
                                onSelectArtist(artist)
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("collection_pivot_artist_radio_${artist.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Radio,
                            contentDescription = "Start ${artist.name} Radio",
                            tint = ZunePink,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionPivotPlaylistsPage(
    playlists: List<Playlist>,
    favoriteTracks: List<FavoriteTrackEntity>,
    allTracks: List<Track>,
    onPlayTrack: (Track, List<Track>) -> Unit
) {
    val favTracksMapped = remember(favoriteTracks) {
        favoriteTracks.map { fav ->
            Track(
                id = fav.ratingKey,
                ratingKey = fav.ratingKey,
                title = fav.title,
                artist = fav.artist,
                album = fav.album,
                durationMs = fav.durationMs,
                streamUrl = fav.streamUrl,
                thumbUrl = fav.thumbUrl,
                artistThumbUrl = fav.artistThumbUrl,
                isFavorite = true
            )
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(1),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("collection_pivot_playlists_page")
    ) {
        // Favorites & Starred card
        item(key = "pivot_playlist_favorites") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .zuneTilt(
                        scaleDown = 0.96f,
                        onClick = {
                            val targetQueue = favTracksMapped.ifEmpty { allTracks.filter { it.isFavorite } }
                            if (targetQueue.isNotEmpty()) {
                                onPlayTrack(targetQueue.first(), targetQueue)
                            }
                        }
                    )
                    .testTag("collection_pivot_favorites_card"),
                shape = RoundedCornerShape(14.dp),
                color = ZuneSurfaceVariant
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(ZunePink.copy(alpha = 0.32f), ZuneSurfaceVariant)
                            )
                        )
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = ZuneWhite,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Favorites & Starred",
                            style = MaterialTheme.typography.bodyLarge,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = "${favTracksMapped.size} starred tracks",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            fontSize = 11.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(ZunePink),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play Favorites",
                            tint = ZuneWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        items(
            items = playlists,
            key = { "pivot_pl_${it.id}" }
        ) { playlist ->
            val firstTrack = playlist.tracks.firstOrNull()
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .zuneTilt(
                        scaleDown = 0.96f,
                        onClick = {
                            if (playlist.tracks.isNotEmpty()) {
                                onPlayTrack(playlist.tracks.first(), playlist.tracks)
                            }
                        }
                    )
                    .testTag("collection_pivot_playlist_${playlist.id}"),
                shape = RoundedCornerShape(14.dp),
                color = ZuneSurfaceVariant
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ZuneSurfaceHighlight),
                        contentAlignment = Alignment.Center
                    ) {
                        ZuneArtworkImage(
                            primaryUrl = playlist.thumbUrl.ifBlank { firstTrack?.thumbUrl.orEmpty() },
                            contentDescription = playlist.title,
                            modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop,
                            artworkType = ZuneArtworkType.TRACK,
                            ratingKey = firstTrack?.ratingKey.orEmpty(),
                            title = firstTrack?.title.orEmpty(),
                            artistName = firstTrack?.artist.orEmpty(),
                            albumTitle = firstTrack?.album.orEmpty()
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlaylistPlay,
                                contentDescription = null,
                                tint = PlexGold,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playlist.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${playlist.trackCount} tracks • ${formatTime(playlist.durationTotalMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }

                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play ${playlist.title}",
                        tint = PlexGold,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}
