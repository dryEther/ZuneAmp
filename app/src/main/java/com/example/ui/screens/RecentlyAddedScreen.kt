package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.model.Album
import com.example.model.Track
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.animation.zuneTilt
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import com.example.ui.animation.zuneHorizontalCarousel
import com.example.ui.animation.zuneParallaxLayer
import com.example.ui.components.ALL_ZUNE_LETTERS
import com.example.ui.components.ZuneAlphabetJumpGridOverlay
import com.example.ui.components.ZuneFilterPillRow
import com.example.ui.components.ZuneLetterHeaderTile
import com.example.ui.components.ZunePendingLetterGridJumpEffect
import com.example.ui.components.ZuneProgressiveLoadingFooter
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.ZuneSearchBar
import com.example.ui.components.ZuneStickyLetterHeaderOverlay
import com.example.ui.components.normalizeZuneGroupChar
import com.example.ui.components.normalizeZuneSortKey
import com.example.ui.components.rememberProgressiveLazyGridLimit
import com.example.ui.components.rememberZuneStickyLetterGridState
import kotlinx.coroutines.launch
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneAmber
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

/**
 * Zune "Recently Added" Pivot Section:
 * Pulls the latest albums from the cached Room database (`indexed_albums` ordered by `addedAt DESC`,
 * merged with offline `cached_recently_played_metadata` albums) to keep the interface fresh.
 */
@Composable
fun RecentlyAddedScreen(
    recentlyAddedAlbums: List<Album>,
    allAlbums: List<Album> = emptyList(),
    recentlyAddedTracks: List<Track> = emptyList(),
    isOfflineBrowseMode: Boolean = false,
    onAlbumSelected: (Album) -> Unit,
    onPlayAlbum: (Album) -> Unit = { onAlbumSelected(it) },
    onPlayTrack: (Track, List<Track>) -> Unit = { _, _ -> },
    onPlayNext: (Track) -> Unit = {},
    onAddToQueue: (Track) -> Unit = {},
    onRescanLibrary: (() -> Unit)? = null,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortMode by rememberSaveable { mutableStateOf("latest") } // "latest", "release_year", "artist"
    var isJumpGridVisible by remember { mutableStateOf(false) }
    var pendingJumpLetter by remember { mutableStateOf<Char?>(null) }
    var pendingJumpNonce by remember { mutableIntStateOf(0) }
    val gridState = rememberLazyGridState()
    val latestTracksRowState = rememberLazyListState()
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)
    val coroutineScope = rememberCoroutineScope()

    val filterOptions = remember {
        listOf(
            "latest" to "latest additions",
            "release_year" to "release year",
            "artist" to "by artist"
        )
    }

    val effectiveAlbums = remember(recentlyAddedAlbums, allAlbums) {
        if (recentlyAddedAlbums.isNotEmpty()) {
            recentlyAddedAlbums
        } else {
            allAlbums
                .sortedWith(compareByDescending<Album> { it.addedAt }.thenByDescending { it.year })
                .take(60)
        }
    }

    val filteredAlbums = remember(effectiveAlbums, searchQuery, sortMode) {
        val searched = if (searchQuery.isBlank()) {
            effectiveAlbums
        } else {
            effectiveAlbums.filter {
                it.title.contains(searchQuery, ignoreCase = true) ||
                    it.artist.contains(searchQuery, ignoreCase = true) ||
                    it.genre.contains(searchQuery, ignoreCase = true) ||
                    (it.year > 0 && it.year.toString().contains(searchQuery))
            }
        }

        when (sortMode) {
            "release_year" -> searched.sortedWith(
                compareByDescending<Album> { it.year }
                    .thenByDescending { it.addedAt }
                    .thenBy { it.title.lowercase() }
            )
            "artist" -> searched.sortedWith(
                compareBy<Album> { normalizeZuneSortKey(it.artist) }
                    .thenByDescending { it.addedAt }
            )
            else -> searched.sortedWith(
                compareByDescending<Album> { it.addedAt }
                    .thenByDescending { it.year }
                    .thenBy { it.title.lowercase() }
            )
        }
    }

    val heroAlbum = remember(filteredAlbums, searchQuery, sortMode) {
        if (searchQuery.isBlank() && sortMode == "latest") {
            filteredAlbums.firstOrNull()
        } else {
            null
        }
    }

    val progressiveState = rememberProgressiveLazyGridLimit(
        gridState = gridState,
        totalCount = filteredAlbums.size,
        initialLimit = 30,
        pageSize = 30,
        prefetchThreshold = 8
    )

    val progressiveAlbums = remember(filteredAlbums, progressiveState.visibleCount) {
        filteredAlbums.take(progressiveState.visibleCount)
    }

    val isLetterGrouped = sortMode == "artist"
    val allGroupedAlbums = remember(filteredAlbums, isLetterGrouped) {
        if (!isLetterGrouped) {
            emptyMap()
        } else {
            val rawGroups = filteredAlbums.groupBy { normalizeZuneGroupChar(it.artist) }
            buildMap {
                ALL_ZUNE_LETTERS.forEach { letter ->
                    val list = rawGroups[letter]
                    if (!list.isNullOrEmpty()) {
                        put(letter, list)
                    }
                }
            }
        }
    }

    val groupedAlbums = remember(progressiveAlbums, isLetterGrouped) {
        if (!isLetterGrouped) {
            emptyMap()
        } else {
            val rawGroups = progressiveAlbums.groupBy { normalizeZuneGroupChar(it.artist) }
            buildMap {
                ALL_ZUNE_LETTERS.forEach { letter ->
                    val list = rawGroups[letter]
                    if (!list.isNullOrEmpty()) {
                        put(letter, list)
                    }
                }
            }
        }
    }
    val availableLetters = remember(allGroupedAlbums) { allGroupedAlbums.keys }
    val letterCounts = remember(allGroupedAlbums) { allGroupedAlbums.mapValues { it.value.size } }
    val showTracksStrip = recentlyAddedTracks.isNotEmpty() && searchQuery.isBlank()
    val topFullSpanItemsCount = 3 + (if (heroAlbum != null) 1 else 0) + (if (showTracksStrip) 1 else 0)
    val letterGridIndices = remember(groupedAlbums, topFullSpanItemsCount) {
        val map = mutableMapOf<Char, Int>()
        var runningIndex = topFullSpanItemsCount
        groupedAlbums.forEach { (letter, groupList) ->
            map[letter] = runningIndex
            runningIndex += 1 + groupList.size
        }
        map
    }

    val fullLetterGridIndicesAndLimits = remember(allGroupedAlbums, topFullSpanItemsCount) {
        val indexMap = mutableMapOf<Char, Int>()
        val cumulativeCountMap = mutableMapOf<Char, Int>()
        var runningIndex = topFullSpanItemsCount
        var runningAlbums = 0
        allGroupedAlbums.forEach { (letter, groupList) ->
            indexMap[letter] = runningIndex
            runningIndex += 1 + groupList.size
            runningAlbums += groupList.size
            cumulativeCountMap[letter] = runningAlbums
        }
        indexMap to cumulativeCountMap
    }

    val defaultHeaderHeightPx = with(LocalDensity.current) { 58.dp.roundToPx() }
    var stickyHeaderHeightPx by remember { mutableIntStateOf(defaultHeaderHeightPx) }
    val stickyLetterState by rememberZuneStickyLetterGridState(
        gridState = gridState,
        groupedCounts = letterCounts,
        letterHeaderIndices = letterGridIndices,
        stickyHeaderHeightPx = stickyHeaderHeightPx,
        enabled = isLetterGrouped
    )

    ZunePendingLetterGridJumpEffect(
        pendingLetter = pendingJumpLetter,
        jumpNonce = pendingJumpNonce,
        onClearPending = { pendingJumpLetter = null },
        isLetterGrouped = isLetterGrouped,
        letterGridIndices = letterGridIndices,
        fullLetterGridIndicesAndLimits = fullLetterGridIndicesAndLimits,
        totalItemCount = filteredAlbums.size,
        progressiveState = progressiveState,
        gridState = gridState,
        buffer = 24
    )

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh ?: onRescanLibrary,
        testTag = "recently_added_screen",
        modifier = modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(2),
            flingBehavior = kineticFling,
            modifier = Modifier
                .fillMaxSize()
                .zuneKineticScrollContainer(kineticState)
                .testTag("recently_added_kinetic_grid"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Header & Room Cache Status Row
            item(span = { GridItemSpan(maxLineSpan) }, key = "recently_added_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zuneParallaxLayer(depthFactor = 0.30f)
                        .padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.NewReleases,
                                contentDescription = null,
                                tint = ZunePink,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "recently added",
                                style = MaterialTheme.typography.headlineMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Light,
                                letterSpacing = (-0.5).sp
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${filteredAlbums.size} latest albums • ${if (isOfflineBrowseMode) "room offline cache" else "cached in room database"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isOfflineBrowseMode) ZuneAmber else ZuneTextTertiary
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (filteredAlbums.isNotEmpty() || recentlyAddedTracks.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = ZunePink.copy(alpha = 0.22f),
                                modifier = Modifier
                                    .zuneTilt(
                                        scaleDown = 0.94f,
                                        onClick = {
                                            if (recentlyAddedTracks.isNotEmpty()) {
                                                val shuffled = recentlyAddedTracks.shuffled()
                                                onPlayTrack(shuffled.first(), shuffled)
                                            } else if (filteredAlbums.isNotEmpty()) {
                                                onPlayAlbum(filteredAlbums.first())
                                            }
                                        }
                                    )
                                    .testTag("play_all_recently_added_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shuffle,
                                        contentDescription = "Shuffle Recently Added",
                                        tint = ZunePinkGlow,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "FRESH MIX",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp
                                    )
                                }
                            }
                        }

                        if (onRescanLibrary != null) {
                            Surface(
                                shape = CircleShape,
                                color = ZuneSurfaceHighlight,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable { onRescanLibrary() }
                                    .testTag("rescan_recently_added_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Refresh Library Cache",
                                        tint = PlexGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Search Bar
            item(span = { GridItemSpan(maxLineSpan) }, key = "recently_added_search") {
                ZuneSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Search recently added albums, artists, genres...",
                    modifier = Modifier.padding(horizontal = 0.dp),
                    testTag = "recently_added_search_field"
                )
            }

            // 3. Filter Pills
            item(span = { GridItemSpan(maxLineSpan) }, key = "recently_added_filters") {
                ZuneFilterPillRow(
                    options = filterOptions,
                    selectedKey = sortMode,
                    onSelect = { sortMode = it },
                    modifier = Modifier.padding(horizontal = 0.dp)
                )
            }

            // 4. Featured Hero Spotlight Card for #1 Latest Album
            if (heroAlbum != null) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "recently_added_hero_${heroAlbum.id}") {
                    RecentlyAddedHeroCard(
                        album = heroAlbum,
                        onOpenAlbum = { onAlbumSelected(heroAlbum) },
                        onPlayAlbum = { onPlayAlbum(heroAlbum) }
                    )
                }
            }

            // 5. Fresh Track Imports Strip (when available and not searching)
            if (recentlyAddedTracks.isNotEmpty() && searchQuery.isBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "recently_added_tracks_strip") {
                    Column {
                        Text(
                            text = "LATEST TRACK IMPORTS • ${recentlyAddedTracks.size} SONGS",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            letterSpacing = 1.4.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                        LazyRow(
                            state = latestTracksRowState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .zuneHorizontalCarousel(
                                    state = latestTracksRowState,
                                    id = "recently_added_latest_tracks"
                                )
                                .zuneParallaxLayer(depthFactor = 1.0f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        ) {
                            items(
                                items = recentlyAddedTracks.distinctBy { it.ratingKey.ifBlank { it.id } }.take(15),
                                key = { "recent_piv_trk_${it.ratingKey.ifBlank { it.id }}" }
                            ) { track ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = ZuneSurfaceVariant,
                                    modifier = Modifier
                                        .width(200.dp)
                                        .zuneTilt(
                                            scaleDown = 0.94f,
                                            onClick = { onPlayTrack(track, recentlyAddedTracks) }
                                        )
                                        .testTag("recently_added_track_${track.ratingKey}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            com.example.ui.components.ZuneArtworkImage(
                                                primaryUrl = track.thumbUrl,
                                                contentDescription = track.title,
                                                modifier = Modifier.matchParentSize(),
                                                contentScale = ContentScale.Crop,
                                                artworkType = com.example.ui.components.ZuneArtworkType.TRACK,
                                                ratingKey = track.ratingKey.ifBlank { track.id },
                                                title = track.title,
                                                artistName = track.artist,
                                                albumTitle = track.album
                                            ) {
                                                Box(
                                                    modifier = Modifier.matchParentSize(),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.PlayArrow,
                                                        contentDescription = null,
                                                        tint = ZuneWhite,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = track.title,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = ZuneWhite,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = track.artist,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneTextSecondary,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        com.example.ui.components.TrackQueueActionMenuButton(
                                            track = track,
                                            onPlayNext = onPlayNext,
                                            onAddToQueue = onAddToQueue,
                                            buttonSize = 32.dp,
                                            testTagPrefix = "recent_added_queue_menu"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 6. 2-Column Grid of Cached Recently Added Albums
            if (filteredAlbums.isNotEmpty()) {
                if (isLetterGrouped) {
                    groupedAlbums.forEach { (letter, albumGroup) ->
                        item(
                            span = { GridItemSpan(maxLineSpan) },
                            key = "recent_added_letter_$letter"
                        ) {
                            ZuneLetterHeaderTile(
                                letter = letter,
                                itemCount = letterCounts[letter] ?: albumGroup.size,
                                onClick = { isJumpGridVisible = true },
                                horizontalPadding = 0.dp,
                                isHiddenByStickyOverlay = stickyLetterState?.currentLetter == letter
                            )
                        }

                        items(
                            items = albumGroup,
                            key = { "recent_added_grid_${it.id}" }
                        ) { album ->
                            RecentlyAddedAlbumTile(
                                album = album,
                                onOpenAlbum = { onAlbumSelected(album) },
                                onPlayAlbum = { onPlayAlbum(album) }
                            )
                        }
                    }
                } else {
                    items(
                        items = progressiveAlbums,
                        key = { "recent_added_grid_${it.id}" }
                    ) { album ->
                        RecentlyAddedAlbumTile(
                            album = album,
                            onOpenAlbum = { onAlbumSelected(album) },
                            onPlayAlbum = { onPlayAlbum(album) }
                        )
                    }
                }

                if (progressiveState.hasMore) {
                    item(
                        span = { GridItemSpan(maxLineSpan) },
                        key = "recently_added_progressive_footer"
                    ) {
                        ZuneProgressiveLoadingFooter(
                            loadedCount = progressiveAlbums.size,
                            totalCount = filteredAlbums.size,
                            onLoadMoreClick = { progressiveState.loadMore(30) }
                        )
                    }
                }
            } else {
                item(span = { GridItemSpan(maxLineSpan) }, key = "recently_added_empty") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = ZuneSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                            .testTag("recently_added_empty_state")
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Album,
                                contentDescription = null,
                                tint = ZunePink,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    "No recently added albums match \"$searchQuery\""
                                } else {
                                    "No recently added albums cached yet"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Latest albums synced from your Plex server or cached in Room SQLite will appear here automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary
                            )
                        }
                    }
                }
            }
        }

        ZuneStickyLetterHeaderOverlay(
            stickyState = stickyLetterState,
            onHeaderHeightMeasured = { stickyHeaderHeightPx = it },
            onClick = { isJumpGridVisible = true },
            horizontalPadding = 16.dp,
            modifier = Modifier.align(Alignment.TopStart)
        )

        ZuneAlphabetJumpGridOverlay(
            visible = isJumpGridVisible,
            sectionTitle = "recently added",
            availableLetters = availableLetters,
            letterCounts = letterCounts,
            onLetterSelected = { chosenLetter ->
                isJumpGridVisible = false
                if (!isLetterGrouped) {
                    sortMode = "artist"
                }
                val (_, cumulativeCounts) = fullLetterGridIndicesAndLimits
                val requiredAlbums = cumulativeCounts[chosenLetter] ?: filteredAlbums.size
                progressiveState.ensureIndexVisible(requiredAlbums, buffer = 24)
                pendingJumpLetter = chosenLetter
                pendingJumpNonce += 1
            },
            onDismiss = { isJumpGridVisible = false }
        )
    }
}

@Composable
private fun RecentlyAddedHeroCard(
    album: Album,
    onOpenAlbum: () -> Unit,
    onPlayAlbum: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ZuneSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(listOf(ZunePink.copy(alpha = 0.55f), PlexGold.copy(alpha = 0.35f))),
                shape = RoundedCornerShape(20.dp)
            )
            .zuneParallaxLayer(depthFactor = 0.72f)
            .zuneTilt(scaleDown = 0.96f, onClick = onOpenAlbum)
            .testTag("recently_added_hero_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                contentAlignment = Alignment.Center
            ) {
                com.example.ui.components.ZuneArtworkImage(
                    primaryUrl = album.thumbUrl,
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
                        modifier = Modifier.matchParentSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = album.title.take(1).uppercase(),
                            style = MaterialTheme.typography.displaySmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = ZunePink.copy(alpha = 0.22f)
                ) {
                    Text(
                        text = "LATEST ARRIVAL",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZunePinkGlow,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = album.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = album.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZuneTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = buildString {
                        if (album.year > 0) append("${album.year} • ")
                        append("${album.trackCount.coerceAtLeast(1)} tracks")
                        if (album.genre.isNotBlank()) append(" • ${album.genre}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = PlexGold,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    shape = RoundedCornerShape(50),
                    color = ZunePink,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onPlayAlbum() }
                        .testTag("recently_added_hero_play_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play Latest Album",
                            tint = ZuneWhite,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "PLAY ALBUM",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneWhite,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentlyAddedAlbumTile(
    album: Album,
    onOpenAlbum: () -> Unit,
    onPlayAlbum: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .zuneTilt(scaleDown = 0.94f, onClick = onOpenAlbum)
            .testTag("recent_added_album_tile_${album.id}")
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurfaceVariant)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                com.example.ui.components.ZuneArtworkImage(
                    primaryUrl = album.thumbUrl,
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
                            style = MaterialTheme.typography.displaySmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Top-left NEW / Year badge
                Surface(
                    color = ZuneDarkBackground.copy(alpha = 0.80f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = if (album.year > 0) "NEW • ${album.year}" else "NEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZunePinkGlow,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Bottom-right quick-play circle button
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.72f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, ZunePink.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { onPlayAlbum() }
                        .testTag("quick_play_album_${album.id}")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play ${album.title}",
                            tint = ZuneWhite,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = album.title,
            style = MaterialTheme.typography.titleMedium,
            color = ZuneWhite,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Text(
            text = album.artist,
            style = MaterialTheme.typography.bodySmall,
            color = ZuneTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Text(
            text = "${album.trackCount.coerceAtLeast(1)} tracks • ${album.genre.ifBlank { "Music" }}",
            style = MaterialTheme.typography.labelSmall,
            color = ZuneTextTertiary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
