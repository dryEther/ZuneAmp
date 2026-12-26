package com.example.ui.screens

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.animation.zuneTilt
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import com.example.ui.components.ALL_ZUNE_LETTERS
import com.example.ui.components.ZuneAlphabetJumpGridOverlay
import com.example.ui.components.ZuneFilterPillRow
import com.example.ui.components.ZuneLetterHeaderTile
import com.example.ui.components.ZunePendingLetterGridJumpEffect
import com.example.ui.components.ZuneProgressiveLoadingFooter
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.ZuneQuickJumpButton
import com.example.ui.components.ZuneSearchBar
import com.example.ui.components.ZuneStickyLetterHeaderOverlay
import com.example.ui.components.normalizeZuneGroupChar
import com.example.ui.components.normalizeZuneSortKey
import com.example.ui.components.rememberProgressiveLazyGridLimit
import com.example.ui.components.rememberZuneStickyLetterGridState
import com.example.ui.components.sortedByZuneKey
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AlbumsCatalogSnapshot(
    val filteredAlbums: List<Album>,
    val allGroupedAlbums: Map<Char, List<Album>>,
    val availableLetters: Set<Char>,
    val letterCounts: Map<Char, Int>,
    val fullLetterGridIndicesAndLimits: Pair<Map<Char, Int>, Map<Char, Int>>
)

private fun foldSearchDiacritics(input: String): String {
    if (input.isEmpty()) return ""
    return java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        .lowercase()
}

private fun buildAlbumsCatalogSnapshot(
    albums: List<Album>,
    recentlyAddedAlbums: List<Album>,
    searchQuery: String,
    sortMode: String
): AlbumsCatalogSnapshot {
    val sourceList = if (sortMode == "recent_added" && recentlyAddedAlbums.isNotEmpty() && searchQuery.isBlank()) {
        (recentlyAddedAlbums + albums).distinctBy { it.id }
    } else {
        albums
    }

    val searched = if (searchQuery.isBlank()) {
        sourceList
    } else {
        val foldedQuery = foldSearchDiacritics(searchQuery.trim())
        sourceList.filter {
            it.title.contains(searchQuery, ignoreCase = true) ||
                it.artist.contains(searchQuery, ignoreCase = true) ||
                it.genre.contains(searchQuery, ignoreCase = true) ||
                (it.year > 0 && it.year.toString().contains(searchQuery)) ||
                foldSearchDiacritics(it.title).contains(foldedQuery) ||
                foldSearchDiacritics(it.artist).contains(foldedQuery)
        }
    }

    val filtered = when (sortMode) {
        "recent_added" -> searched.sortedByDescending { it.addedAt }
        "artist" -> searched.sortedWith(
            compareBy<Album> { normalizeZuneSortKey(it.artist) }
                .thenBy { it.year }
        )
        "year" -> searched.sortedByDescending { it.year }
        else -> searched.sortedByZuneKey { it.title }
    }

    val isLetterGrouped = sortMode == "az" || sortMode == "artist"
    val allGrouped = if (!isLetterGrouped) {
        emptyMap()
    } else {
        val rawGroups = filtered.groupBy { alb ->
            if (sortMode == "artist") normalizeZuneGroupChar(alb.artist)
            else normalizeZuneGroupChar(alb.title)
        }
        buildMap {
            ALL_ZUNE_LETTERS.forEach { letter ->
                val list = rawGroups[letter]
                if (!list.isNullOrEmpty()) {
                    put(letter, list)
                }
            }
        }
    }

    val indexMap = HashMap<Char, Int>(32)
    val cumulativeCountMap = HashMap<Char, Int>(32)
    var runningIndex = 3
    var runningAlbums = 0
    allGrouped.forEach { (letter, groupList) ->
        indexMap[letter] = runningIndex
        runningIndex += 1 + groupList.size
        runningAlbums += groupList.size
        cumulativeCountMap[letter] = runningAlbums
    }

    return AlbumsCatalogSnapshot(
        filteredAlbums = filtered,
        allGroupedAlbums = allGrouped,
        availableLetters = allGrouped.keys,
        letterCounts = allGrouped.mapValues { it.value.size },
        fullLetterGridIndicesAndLimits = indexMap to cumulativeCountMap
    )
}

private data class AlbumsCatalogCacheKey(
    val size: Int,
    val firstId: String,
    val lastId: String,
    val recentAddedSize: Int,
    val searchQuery: String,
    val sortMode: String
)

@Volatile
private var cachedAlbumsSnapshotEntry: Pair<AlbumsCatalogCacheKey, AlbumsCatalogSnapshot>? = null

private fun resolveOrBuildAlbumsCatalogSnapshot(
    albums: List<Album>,
    recentlyAddedAlbums: List<Album>,
    searchQuery: String,
    sortMode: String
): AlbumsCatalogSnapshot {
    val key = AlbumsCatalogCacheKey(
        size = albums.size,
        firstId = albums.firstOrNull()?.id.orEmpty(),
        lastId = albums.lastOrNull()?.id.orEmpty(),
        recentAddedSize = recentlyAddedAlbums.size,
        searchQuery = searchQuery,
        sortMode = sortMode
    )
    cachedAlbumsSnapshotEntry?.let { (cachedKey, snapshot) ->
        if (cachedKey == key) return snapshot
    }
    val built = buildAlbumsCatalogSnapshot(
        albums = albums,
        recentlyAddedAlbums = recentlyAddedAlbums,
        searchQuery = searchQuery,
        sortMode = sortMode
    )
    cachedAlbumsSnapshotEntry = key to built
    return built
}

@Composable
fun AlbumsScreen(
    albums: List<Album>,
    recentlyAddedAlbums: List<Album> = emptyList(),
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    isSearchingRemoteLibrary: Boolean = false,
    onAlbumSelected: (Album) -> Unit,
    onArtistSelected: ((Album) -> Unit)? = null,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    librarySourceFilter: com.example.model.LibrarySourceFilter = com.example.model.LibrarySourceFilter.ALL,
    hasMultipleLibrarySources: Boolean = false,
    onSelectLibrarySourceFilter: ((com.example.model.LibrarySourceFilter) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var localSearchQuery by rememberSaveable { mutableStateOf("") }
    val activeSearchQuery = searchQuery ?: localSearchQuery
    val updateSearchQuery: (String) -> Unit = { next ->
        if (onSearchQueryChange != null) {
            onSearchQueryChange(next)
        } else {
            localSearchQuery = next
        }
    }
    var sortMode by rememberSaveable { mutableStateOf("az") } // "az", "recent_added", "artist", "year"
    var isJumpGridVisible by remember { mutableStateOf(false) }
    var pendingJumpLetter by remember { mutableStateOf<Char?>(null) }
    var pendingJumpNonce by remember { mutableIntStateOf(0) }
    val gridState = rememberLazyGridState()
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)
    val coroutineScope = rememberCoroutineScope()

    val filterOptions = remember {
        listOf(
            "az" to "a–z",
            "recent_added" to "recently added",
            "artist" to "by artist",
            "year" to "release year"
        )
    }

    val isLargeCatalog = albums.size > 250
    val fullCacheKey = remember(albums.size, albums.firstOrNull()?.id, albums.lastOrNull()?.id, recentlyAddedAlbums.size, activeSearchQuery, sortMode) {
        AlbumsCatalogCacheKey(
            size = albums.size,
            firstId = albums.firstOrNull()?.id.orEmpty(),
            lastId = albums.lastOrNull()?.id.orEmpty(),
            recentAddedSize = recentlyAddedAlbums.size,
            searchQuery = activeSearchQuery,
            sortMode = sortMode
        )
    }

    val initialSnapshot = remember(
        if (isLargeCatalog) albums.take(32) else albums,
        recentlyAddedAlbums,
        activeSearchQuery,
        sortMode,
        isLargeCatalog,
        fullCacheKey
    ) {
        cachedAlbumsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second
            ?: run {
                val seedAlbums = if (isLargeCatalog) albums.take(32) else albums
                resolveOrBuildAlbumsCatalogSnapshot(
                    albums = seedAlbums,
                    recentlyAddedAlbums = recentlyAddedAlbums,
                    searchQuery = activeSearchQuery,
                    sortMode = sortMode
                )
            }
    }

    var asyncSnapshot by remember {
        mutableStateOf(cachedAlbumsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second)
    }

    LaunchedEffect(albums, recentlyAddedAlbums, activeSearchQuery, sortMode, isLargeCatalog, fullCacheKey) {
        if (!isLargeCatalog) {
            asyncSnapshot = null
        } else {
            val cached = cachedAlbumsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second
            if (cached != null) {
                asyncSnapshot = cached
            } else {
                val full = withContext(Dispatchers.Default) {
                    resolveOrBuildAlbumsCatalogSnapshot(
                        albums = albums,
                        recentlyAddedAlbums = recentlyAddedAlbums,
                        searchQuery = activeSearchQuery,
                        sortMode = sortMode
                    )
                }
                asyncSnapshot = full
            }
        }
    }

    val activeSnapshot = if (isLargeCatalog) (asyncSnapshot ?: initialSnapshot) else initialSnapshot
    val filteredAlbums = activeSnapshot.filteredAlbums
    val isLetterGrouped = sortMode == "az" || sortMode == "artist"

    val progressiveState = rememberProgressiveLazyGridLimit(
        gridState = gridState,
        totalCount = filteredAlbums.size.coerceAtLeast(if (isLargeCatalog && activeSearchQuery.isBlank()) albums.size else filteredAlbums.size),
        initialLimit = 28,
        pageSize = 36,
        prefetchThreshold = 10
    )

    val progressiveAlbums = remember(filteredAlbums, progressiveState.visibleCount) {
        filteredAlbums.take(progressiveState.visibleCount)
    }

    val groupedAlbums = remember(progressiveAlbums, sortMode, isLetterGrouped) {
        if (!isLetterGrouped) {
            emptyMap()
        } else {
            val rawGroups = progressiveAlbums.groupBy { alb ->
                if (sortMode == "artist") normalizeZuneGroupChar(alb.artist)
                else normalizeZuneGroupChar(alb.title)
            }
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

    val availableLetters = activeSnapshot.availableLetters
    val letterCounts = activeSnapshot.letterCounts

    // Precompute exact LazyVerticalGrid item index for each letter header (3 top full-span items: header, search, pills)
    val letterGridIndices = remember(groupedAlbums) {
        val map = mutableMapOf<Char, Int>()
        var runningIndex = 3
        groupedAlbums.forEach { (letter, groupList) ->
            map[letter] = runningIndex
            runningIndex += 1 + groupList.size
        }
        map
    }

    val fullLetterGridIndicesAndLimits = activeSnapshot.fullLetterGridIndicesAndLimits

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
        buffer = 32
    )

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        testTag = "albums_pull_to_refresh",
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
                .testTag("albums_kinetic_grid"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "albums_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "albums",
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = "${filteredAlbums.size} releases • ${if (isLetterGrouped) "tap letter to jump" else sortMode.replace('_', ' ')}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary
                        )
                    }

                    if (isLetterGrouped && availableLetters.isNotEmpty()) {
                        ZuneQuickJumpButton(
                            onClick = { isJumpGridVisible = true }
                        )
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }, key = "albums_search") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ZuneSearchBar(
                        query = activeSearchQuery,
                        onQueryChange = updateSearchQuery,
                        placeholder = "Search all albums, artists, genres, years...",
                        modifier = Modifier.padding(horizontal = 0.dp),
                        testTag = "albums_search_field"
                    )
                    if (isSearchingRemoteLibrary && activeSearchQuery.isNotBlank()) {
                        Text(
                            text = "Searching full Plex library...",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            modifier = Modifier
                                .padding(start = 4.dp, top = 4.dp, bottom = 2.dp)
                                .testTag("albums_remote_search_indicator")
                        )
                    }
                    if (onSelectLibrarySourceFilter != null) {
                        com.example.ui.components.LibrarySourceFilterBar(
                            selectedFilter = librarySourceFilter,
                            onSelectFilter = onSelectLibrarySourceFilter,
                            visible = hasMultipleLibrarySources
                        )
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }, key = "albums_filter_pills") {
                ZuneFilterPillRow(
                    options = filterOptions,
                    selectedKey = sortMode,
                    onSelect = { sortMode = it },
                    modifier = Modifier.padding(horizontal = 0.dp)
                )
            }

            if (isLetterGrouped) {
                groupedAlbums.forEach { (letter, albumGroup) ->
                    item(
                        span = { GridItemSpan(maxLineSpan) },
                        key = "album_letter_$letter"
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
                        key = { "album_${it.id}" }
                    ) { album ->
                        AlbumGridTile(
                            album = album,
                            showAddedBadge = false,
                            onClick = { onAlbumSelected(album) },
                            onArtistClick = onArtistSelected?.let { openArtist -> { openArtist(album) } }
                        )
                    }
                }
            } else {
                items(
                    items = progressiveAlbums,
                    key = { "album_flat_${it.id}" }
                ) { album ->
                    AlbumGridTile(
                        album = album,
                        showAddedBadge = sortMode == "recent_added",
                        onClick = { onAlbumSelected(album) },
                        onArtistClick = onArtistSelected?.let { openArtist -> { openArtist(album) } }
                    )
                }
            }

            if (progressiveState.hasMore) {
                item(
                    span = { GridItemSpan(maxLineSpan) },
                    key = "albums_progressive_footer"
                ) {
                    ZuneProgressiveLoadingFooter(
                        loadedCount = progressiveAlbums.size,
                        totalCount = filteredAlbums.size,
                        onLoadMoreClick = { progressiveState.loadMore(40) }
                    )
                }
            }
        }

        // Sticky alphabet group header that remains visible and gets pushed out by the next letter section
        ZuneStickyLetterHeaderOverlay(
            stickyState = stickyLetterState,
            onHeaderHeightMeasured = { stickyHeaderHeightPx = it },
            onClick = { isJumpGridVisible = true },
            horizontalPadding = 16.dp,
            modifier = Modifier.align(Alignment.TopStart)
        )

        // Windows Phone 7 / Zune Full-Screen Alphabet Jump Grid Overlay
        ZuneAlphabetJumpGridOverlay(
            visible = isJumpGridVisible,
            sectionTitle = "albums",
            availableLetters = availableLetters,
            letterCounts = letterCounts,
            onLetterSelected = { chosenLetter ->
                isJumpGridVisible = false
                if (!isLetterGrouped) {
                    sortMode = "az"
                }
                val (_, cumulativeCounts) = fullLetterGridIndicesAndLimits
                val requiredAlbums = cumulativeCounts[chosenLetter] ?: filteredAlbums.size
                progressiveState.ensureIndexVisible(requiredAlbums, buffer = 32)
                pendingJumpLetter = chosenLetter
                pendingJumpNonce += 1
            },
            onDismiss = { isJumpGridVisible = false }
        )
    }
}

@Composable
fun AlbumGridTile(
    album: Album,
    showAddedBadge: Boolean = false,
    onClick: () -> Unit,
    onArtistClick: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .zuneTilt(scaleDown = 0.94f, onClick = onClick)
            .testTag("album_tile_${album.id}")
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

                // Year or New Addition badge
                Surface(
                    color = ZuneDarkBackground.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = if (showAddedBadge) "NEW" else if (album.year > 0) album.year.toString() else "LP",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (showAddedBadge) ZunePink else PlexGold,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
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
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .then(
                    if (onArtistClick != null && album.artist.isNotBlank()) {
                        Modifier.clickable { onArtistClick() }
                    } else {
                        Modifier
                    }
                )
                .padding(vertical = 2.dp)
                .testTag("album_tile_artist_${album.id}")
        )

        Text(
            text = "${album.trackCount} tracks • ${album.genre}",
            style = MaterialTheme.typography.labelSmall,
            color = ZuneTextTertiary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
