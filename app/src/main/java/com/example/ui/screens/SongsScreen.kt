package com.example.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.player.SmartShuffleEngine
import com.example.model.DjMode
import com.example.model.Playlist
import com.example.model.Track
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneHorizontalCarousel
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.animation.zuneTilt
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import com.example.ui.components.ALL_ZUNE_LETTERS
import com.example.ui.components.ZuneAlphabetJumpGridOverlay
import com.example.ui.components.ZuneFilterPillRow
import com.example.ui.components.ZuneLetterHeaderTile
import com.example.ui.components.ZunePendingLetterListJumpEffect
import com.example.ui.components.ZuneProgressiveLoadingFooter
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.ZuneQuickJumpButton
import com.example.ui.components.ZuneSearchBar
import com.example.ui.components.ZuneStickyLetterHeaderOverlay
import com.example.ui.components.formatTime
import com.example.ui.components.normalizeZuneGroupChar
import com.example.ui.components.normalizeZuneSortKey
import com.example.ui.components.rememberProgressiveLazyListLimit
import com.example.ui.components.rememberZuneStickyLetterListState
import com.example.ui.components.sortedByZuneKey
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SongsCatalogSnapshot(
    val activeTracks: List<Track>,
    val allGroupedTracks: Map<Char, List<Track>>,
    val availableLetters: Set<Char>,
    val letterCounts: Map<Char, Int>,
    val fullLetterHeaderIndicesAndLimits: Pair<Map<Char, Int>, Map<Char, Int>>
)

private fun buildSongsCatalogSnapshot(
    tracks: List<Track>,
    recentlyAddedTracks: List<Track>,
    recentlyPlayedTracks: List<Track>,
    offlineReadyTracks: List<Track>,
    offlinePlayableKeys: Set<String>,
    searchQuery: String,
    filterMode: String,
    topItemsCount: Int
): SongsCatalogSnapshot {
    val base = when (filterMode) {
        "smart_shuffle" -> {
            tracks
                .map { SmartShuffleEngine.enrichTrackWithHabit(it, null) }
                .sortedByDescending { SmartShuffleEngine.computePriorityScore(it, null) }
        }
        "recent_added" -> {
            if (recentlyAddedTracks.isNotEmpty() && searchQuery.isBlank()) {
                recentlyAddedTracks
            } else {
                tracks.sortedByDescending { it.addedAt }
            }
        }
        "recent_played" -> {
            if (recentlyPlayedTracks.isNotEmpty() && searchQuery.isBlank()) {
                recentlyPlayedTracks
            } else {
                tracks
                    .filter { it.lastViewedAt > 0L && it.viewCount > 0 }
                    .sortedByDescending { it.lastViewedAt }
            }
        }
        "favorites" -> tracks.filter { it.isFavorite }
        "top_rated" -> tracks
            .filter { it.userRating >= 6f }
            .sortedWith(compareByDescending<Track> { it.userRating }.thenBy { it.title.lowercase() })
        else -> tracks.sortedByZuneKey { it.title }
    }

    val active = if (searchQuery.isBlank()) {
        base
    } else {
        val foldedQuery = java.text.Normalizer.normalize(searchQuery.trim(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase()
        base.filter {
            it.title.contains(searchQuery, ignoreCase = true) ||
                it.artist.contains(searchQuery, ignoreCase = true) ||
                it.album.contains(searchQuery, ignoreCase = true) ||
                it.genre.contains(searchQuery, ignoreCase = true) ||
                java.text.Normalizer.normalize("${it.title} ${it.artist} ${it.album}", java.text.Normalizer.Form.NFD)
                    .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
                    .lowercase()
                    .contains(foldedQuery)
        }
    }

    val isLetterGrouped = filterMode == "az"
    val allGrouped = if (!isLetterGrouped) {
        emptyMap()
    } else {
        val rawGroups = active.groupBy { normalizeZuneGroupChar(it.title) }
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
    val cumulativeTrackCountMap = HashMap<Char, Int>(32)
    var runningIndex = topItemsCount
    var runningTracks = 0
    allGrouped.forEach { (letter, groupList) ->
        indexMap[letter] = runningIndex
        runningIndex += 1 + groupList.size
        runningTracks += groupList.size
        cumulativeTrackCountMap[letter] = runningTracks
    }

    return SongsCatalogSnapshot(
        activeTracks = active,
        allGroupedTracks = allGrouped,
        availableLetters = allGrouped.keys,
        letterCounts = allGrouped.mapValues { it.value.size },
        fullLetterHeaderIndicesAndLimits = indexMap to cumulativeTrackCountMap
    )
}

private data class SongsCatalogCacheKey(
    val size: Int,
    val firstId: String,
    val lastId: String,
    val recentAddedSize: Int,
    val recentPlayedSize: Int,
    val offlineReadySize: Int,
    val searchQuery: String,
    val filterMode: String,
    val topItemsCount: Int,
    val topRatedStamp: Int = 0
)

@Volatile
private var cachedSongsSnapshotEntry: Pair<SongsCatalogCacheKey, SongsCatalogSnapshot>? = null

private fun resolveOrBuildSongsCatalogSnapshot(
    tracks: List<Track>,
    recentlyAddedTracks: List<Track>,
    recentlyPlayedTracks: List<Track>,
    offlineReadyTracks: List<Track>,
    offlinePlayableKeys: Set<String>,
    searchQuery: String,
    filterMode: String,
    topItemsCount: Int
): SongsCatalogSnapshot {
    val topRatedStamp = if (filterMode == "top_rated") {
        tracks.sumOf { (it.userRating * 2f).toInt() }
    } else 0
    val key = SongsCatalogCacheKey(
        size = tracks.size,
        firstId = tracks.firstOrNull()?.id.orEmpty(),
        lastId = tracks.lastOrNull()?.id.orEmpty(),
        recentAddedSize = recentlyAddedTracks.size,
        recentPlayedSize = recentlyPlayedTracks.size,
        offlineReadySize = offlineReadyTracks.size,
        searchQuery = searchQuery,
        filterMode = filterMode,
        topItemsCount = topItemsCount,
        topRatedStamp = topRatedStamp
    )
    cachedSongsSnapshotEntry?.let { (cachedKey, snapshot) ->
        if (cachedKey == key) return snapshot
    }
    val built = buildSongsCatalogSnapshot(
        tracks = tracks,
        recentlyAddedTracks = recentlyAddedTracks,
        recentlyPlayedTracks = recentlyPlayedTracks,
        offlineReadyTracks = offlineReadyTracks,
        offlinePlayableKeys = offlinePlayableKeys,
        searchQuery = searchQuery,
        filterMode = filterMode,
        topItemsCount = topItemsCount
    )
    cachedSongsSnapshotEntry = key to built
    return built
}

@Composable
fun SongsScreen(
    tracks: List<Track>,
    recentlyAddedTracks: List<Track> = emptyList(),
    recentlyPlayedTracks: List<Track> = emptyList(),
    offlineReadyTracks: List<Track> = emptyList(),
    offlinePlayableTrackKeys: Set<String> = emptySet(),
    searchQuery: String,
    isSearchingRemoteLibrary: Boolean = false,
    currentTrackId: String?,
    isPlaying: Boolean,
    isIndexing: Boolean = false,
    indexedCount: Int = 0,
    estimatedTotalTracks: Int = 0,
    hasMoreTracks: Boolean = false,
    isLoadingDelta: Boolean = false,
    statusMessage: String? = null,
    onLoadMoreDelta: (() -> Unit)? = null,
    onJumpToLetter: ((Char) -> Unit)? = null,
    onRescanLibrary: (() -> Unit)? = null,
    onSearchQueryChange: (String) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit = {},
    onAddToQueue: (Track) -> Unit = {},
    onOpenAlbumForTrack: ((Track) -> Unit)? = null,
    onSmartShuffle: ((List<Track>) -> Unit)? = null,
    onToggleFavorite: (Track) -> Unit,
    onRateTrack: ((Track, Float) -> Unit)? = null,
    activeDjMode: DjMode = DjMode.OFF,
    onSelectDjMode: ((DjMode) -> Unit)? = null,
    sonicCapabilityState: com.example.model.PlexSonicCapabilityState = com.example.model.PlexSonicCapabilityState(),
    onRecheckSonicAnalysis: (() -> Unit)? = null,
    playlists: List<Playlist> = emptyList(),
    onAddTrackToPlaylist: ((String, Track) -> Unit)? = null,
    onRemoveTrackFromPlaylist: ((String, String) -> Unit)? = null,
    onCreatePlaylistWithTrack: ((String, Track) -> Unit)? = null,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    librarySourceFilter: com.example.model.LibrarySourceFilter = com.example.model.LibrarySourceFilter.ALL,
    hasMultipleLibrarySources: Boolean = false,
    onSelectLibrarySourceFilter: ((com.example.model.LibrarySourceFilter) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var filterMode by rememberSaveable { mutableStateOf("az") } // "az", "smart_shuffle", "top_rated", "recent_added", "recent_played", "favorites"
    var isJumpGridVisible by remember { mutableStateOf(false) }
    var pendingJumpLetter by remember { mutableStateOf<Char?>(null) }
    var pendingJumpNonce by remember { mutableIntStateOf(0) }
    var trackForAddToPlaylistDialog by remember { mutableStateOf<Track?>(null) }
    var trackForRatingDialog by remember { mutableStateOf<Track?>(null) }
    val listState = rememberLazyListState()
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)
    val coroutineScope = rememberCoroutineScope()

    val filterOptions = remember {
        listOf(
            "az" to "a–z",
            "smart_shuffle" to "smart shuffle ★",
            "top_rated" to "top rated ★",
            "recent_added" to "recently added",
            "recent_played" to "recently played",
            "favorites" to "loved ♥"
        )
    }

    val topItemsCount = if (isIndexing) 5 else 4
    val isLargeCatalog = tracks.size > 250
    val topRatedStamp = if (filterMode == "top_rated") {
        tracks.sumOf { (it.userRating * 2f).toInt() }
    } else 0
    val fullCacheKey = remember(
        tracks.size,
        tracks.firstOrNull()?.id,
        tracks.lastOrNull()?.id,
        recentlyAddedTracks.size,
        recentlyPlayedTracks.size,
        offlineReadyTracks.size,
        searchQuery,
        filterMode,
        topItemsCount,
        topRatedStamp
    ) {
        SongsCatalogCacheKey(
            size = tracks.size,
            firstId = tracks.firstOrNull()?.id.orEmpty(),
            lastId = tracks.lastOrNull()?.id.orEmpty(),
            recentAddedSize = recentlyAddedTracks.size,
            recentPlayedSize = recentlyPlayedTracks.size,
            offlineReadySize = offlineReadyTracks.size,
            searchQuery = searchQuery,
            filterMode = filterMode,
            topItemsCount = topItemsCount,
            topRatedStamp = topRatedStamp
        )
    }

    val initialSnapshot = remember(
        if (isLargeCatalog) tracks.take(40) else tracks,
        recentlyAddedTracks,
        recentlyPlayedTracks,
        offlineReadyTracks,
        offlinePlayableTrackKeys,
        searchQuery,
        filterMode,
        topItemsCount,
        isLargeCatalog,
        fullCacheKey
    ) {
        // Fast O(1) cache hit when re-entering the virtualized Pivot window
        cachedSongsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second
            ?: run {
                val seedTracks = if (isLargeCatalog) tracks.take(40) else tracks
                resolveOrBuildSongsCatalogSnapshot(
                    tracks = seedTracks,
                    recentlyAddedTracks = recentlyAddedTracks,
                    recentlyPlayedTracks = recentlyPlayedTracks,
                    offlineReadyTracks = offlineReadyTracks,
                    offlinePlayableKeys = offlinePlayableTrackKeys,
                    searchQuery = searchQuery,
                    filterMode = filterMode,
                    topItemsCount = topItemsCount
                )
            }
    }

    var asyncSnapshot by remember {
        mutableStateOf(cachedSongsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second)
    }

    LaunchedEffect(
        tracks,
        recentlyAddedTracks,
        recentlyPlayedTracks,
        offlineReadyTracks,
        offlinePlayableTrackKeys,
        searchQuery,
        filterMode,
        topItemsCount,
        isLargeCatalog,
        fullCacheKey
    ) {
        if (!isLargeCatalog) {
            asyncSnapshot = null
        } else {
            val cached = cachedSongsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second
            if (cached != null) {
                asyncSnapshot = cached
            } else {
                val full = withContext(Dispatchers.Default) {
                    resolveOrBuildSongsCatalogSnapshot(
                        tracks = tracks,
                        recentlyAddedTracks = recentlyAddedTracks,
                        recentlyPlayedTracks = recentlyPlayedTracks,
                        offlineReadyTracks = offlineReadyTracks,
                        offlinePlayableKeys = offlinePlayableTrackKeys,
                        searchQuery = searchQuery,
                        filterMode = filterMode,
                        topItemsCount = topItemsCount
                    )
                }
                asyncSnapshot = full
            }
        }
    }

    val activeSnapshot = if (isLargeCatalog) (asyncSnapshot ?: initialSnapshot) else initialSnapshot
    val activeTracks = activeSnapshot.activeTracks
    val isLetterGrouped = filterMode == "az"

    val progressiveState = rememberProgressiveLazyListLimit(
        listState = listState,
        totalCount = activeTracks.size.coerceAtLeast(if (isLargeCatalog && searchQuery.isBlank() && filterMode == "az") tracks.size else activeTracks.size),
        initialLimit = 45,
        pageSize = 50,
        prefetchThreshold = 15,
        onReachedDatasetEnd = {
            if (hasMoreTracks) {
                onLoadMoreDelta?.invoke()
            }
        }
    )

    val progressiveTracks = remember(activeTracks, progressiveState.visibleCount) {
        activeTracks.take(progressiveState.visibleCount)
    }

    val groupedTracks = remember(progressiveTracks, isLetterGrouped) {
        if (!isLetterGrouped) {
            emptyMap()
        } else {
            val rawGroups = progressiveTracks.groupBy { normalizeZuneGroupChar(it.title) }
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

    // Precompute LazyColumn item indices for the currently rendered progressive letter sections
    val letterHeaderIndices = remember(groupedTracks, topItemsCount) {
        val map = mutableMapOf<Char, Int>()
        var runningIndex = topItemsCount
        groupedTracks.forEach { (letter, groupList) ->
            map[letter] = runningIndex
            runningIndex += 1 + groupList.size
        }
        map
    }

    val fullLetterHeaderIndicesAndLimits = activeSnapshot.fullLetterHeaderIndicesAndLimits

    val defaultHeaderHeightPx = with(LocalDensity.current) { 58.dp.roundToPx() }
    var stickyHeaderHeightPx by remember { mutableIntStateOf(defaultHeaderHeightPx) }
    val stickyLetterState by rememberZuneStickyLetterListState(
        listState = listState,
        groupedCounts = letterCounts,
        letterHeaderIndices = letterHeaderIndices,
        stickyHeaderHeightPx = stickyHeaderHeightPx,
        enabled = isLetterGrouped
    )

    ZunePendingLetterListJumpEffect(
        pendingLetter = pendingJumpLetter,
        jumpNonce = pendingJumpNonce,
        onClearPending = { pendingJumpLetter = null },
        isLetterGrouped = isLetterGrouped,
        letterHeaderIndices = letterHeaderIndices,
        fullLetterHeaderIndicesAndLimits = fullLetterHeaderIndicesAndLimits,
        totalItemCount = activeTracks.size,
        progressiveState = progressiveState,
        listState = listState,
        buffer = 50
    )

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh ?: onRescanLibrary,
        testTag = "songs_pull_to_refresh",
        modifier = modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = kineticFling,
            modifier = Modifier
                .fillMaxSize()
                .zuneKineticScrollContainer(kineticState)
                .testTag("songs_kinetic_list"),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
            item(key = "songs_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "songs",
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = "${activeTracks.size} tracks indexed • ${if (isLetterGrouped) "tap letter to jump" else filterMode.replace('_', ' ')}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onRescanLibrary != null) {
                            IconButton(
                                onClick = onRescanLibrary,
                                enabled = !isIndexing,
                                modifier = Modifier.testTag("rescan_songs_button")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(ZuneSurfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isIndexing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            color = ZunePink,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Sync,
                                            contentDescription = "Scan & Index All Songs",
                                            tint = PlexGold,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (isLetterGrouped && availableLetters.isNotEmpty()) {
                            ZuneQuickJumpButton(
                                onClick = { isJumpGridVisible = true }
                            )
                        }
                    }
                }
            }

            if (isIndexing) {
                item(key = "songs_indexing_banner") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = ZuneSurfaceVariant
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = statusMessage ?: "Scanning & indexing all songs from Plex...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                if (estimatedTotalTracks > 0) {
                                    val pct = ((indexedCount.toFloat() / estimatedTotalTracks.toFloat()) * 100).toInt().coerceIn(0, 100)
                                    Text(
                                        text = "$pct%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexGold,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            if (estimatedTotalTracks > 0 && indexedCount > 0) {
                                LinearProgressIndicator(
                                    progress = { (indexedCount.toFloat() / estimatedTotalTracks.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = ZunePink,
                                    trackColor = ZuneSurfaceHighlight
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = ZunePink,
                                    trackColor = ZuneSurfaceHighlight
                                )
                            }
                        }
                    }
                }
            }

            // Search Bar + Blended Source Filter Bar (when both Device and Server sources exist)
            item(key = "songs_search") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ZuneSearchBar(
                        query = searchQuery,
                        onQueryChange = onSearchQueryChange,
                        placeholder = "Search all songs, artists, albums...",
                        testTag = "search_text_field"
                    )
                    if (isSearchingRemoteLibrary && searchQuery.isNotBlank()) {
                        Text(
                            text = "Searching full Plex library...",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            modifier = Modifier
                                .padding(horizontal = 20.dp, vertical = 2.dp)
                                .testTag("songs_remote_search_indicator")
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

            // Filter Pills (A-Z, Recently Added, Recently Played, Favorites)
            item(key = "songs_filter_pills") {
                ZuneFilterPillRow(
                    options = filterOptions,
                    selectedKey = filterMode,
                    onSelect = { filterMode = it }
                )
            }

            // Action Buttons: Play All, Smart Shuffle & Guest DJ Console Strip
            item(key = "songs_actions") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                if (activeTracks.isNotEmpty()) {
                                    onPlayTrack(activeTracks.first(), activeTracks)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("play_all_songs_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = ZuneSurfaceHighlight),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = ZuneWhite,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("play all", color = ZuneWhite)
                        }

                        Button(
                            onClick = {
                                if (activeTracks.isNotEmpty()) {
                                    if (onSmartShuffle != null) {
                                        onSmartShuffle(activeTracks)
                                    } else {
                                        val result = SmartShuffleEngine.buildSmartShuffleQueue(
                                            tracks = activeTracks,
                                            habitsByRatingKey = emptyMap()
                                        )
                                        if (result.orderedQueue.isNotEmpty()) {
                                            onPlayTrack(result.orderedQueue.first(), result.orderedQueue)
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("shuffle_all_songs_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = ZunePink),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = null,
                                tint = ZuneWhite,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("smart shuffle", color = ZuneWhite)
                        }
                    }
                }
            }

            if (isLetterGrouped) {
                groupedTracks.forEach { (letter, groupList) ->
                    item(key = "song_letter_$letter") {
                        ZuneLetterHeaderTile(
                            letter = letter,
                            itemCount = letterCounts[letter] ?: groupList.size,
                            onClick = { isJumpGridVisible = true },
                            isHiddenByStickyOverlay = stickyLetterState?.currentLetter == letter
                        )
                    }

                    itemsIndexed(
                        items = groupList,
                        key = { _, trk -> "song_${letter}_${trk.id}" }
                    ) { index, track ->
                        val isCurrent = track.id == currentTrackId
                        val trackKey = track.ratingKey.ifBlank { track.id }
                        SongItemRow(
                            index = index + 1,
                            track = track,
                            isCurrent = isCurrent,
                            isPlaying = isPlaying && isCurrent,
                            isOfflineReady = track.isLocalDevice || trackKey in offlinePlayableTrackKeys,
                            showSourceBadge = hasMultipleLibrarySources && librarySourceFilter == com.example.model.LibrarySourceFilter.ALL,
                            onClick = { onPlayTrack(track, activeTracks) },
                            onLongClick = onOpenAlbumForTrack?.let { openAlbum -> { openAlbum(track) } },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = if (onAddTrackToPlaylist != null) {
                                { trackForAddToPlaylistDialog = track }
                            } else null,
                            onRateTrack = if (onRateTrack != null) {
                                { trackForRatingDialog = track }
                            } else null,
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) }
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = progressiveTracks,
                    key = { index, trk -> "song_flat_${filterMode}_${index}_${trk.id}" }
                ) { index, track ->
                    val isCurrent = track.id == currentTrackId
                    val trackKey = track.ratingKey.ifBlank { track.id }
                    SongItemRow(
                        index = index + 1,
                        track = track,
                        isCurrent = isCurrent,
                        isPlaying = isPlaying && isCurrent,
                        isOfflineReady = track.isLocalDevice || trackKey in offlinePlayableTrackKeys,
                        showSourceBadge = hasMultipleLibrarySources && librarySourceFilter == com.example.model.LibrarySourceFilter.ALL,
                        onClick = { onPlayTrack(track, activeTracks) },
                        onLongClick = onOpenAlbumForTrack?.let { openAlbum -> { openAlbum(track) } },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = if (onAddTrackToPlaylist != null) {
                            { trackForAddToPlaylistDialog = track }
                        } else null,
                        onRateTrack = if (onRateTrack != null) {
                            { trackForRatingDialog = track }
                        } else null,
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) }
                    )
                }
            }

            if (progressiveState.hasMore) {
                item(key = "songs_progressive_footer") {
                    ZuneProgressiveLoadingFooter(
                        loadedCount = progressiveTracks.size,
                        totalCount = activeTracks.size,
                        onLoadMoreClick = { progressiveState.loadMore(60) }
                    )
                }
            }

            // Delta load more items when reaching the end of the loaded list
            if (hasMoreTracks) {
                item(key = "delta_load_more_footer") {
                    LaunchedEffect(Unit) {
                        onLoadMoreDelta?.invoke()
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isLoadingDelta) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = ZunePink,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Delta loading more songs...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextSecondary
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onLoadMoreDelta?.invoke() },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Load more songs (delta)", color = ZuneTextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Sticky alphabet group header that remains visible and gets pushed out by the next letter section
        ZuneStickyLetterHeaderOverlay(
            stickyState = stickyLetterState,
            onHeaderHeightMeasured = { stickyHeaderHeightPx = it },
            onClick = { isJumpGridVisible = true },
            modifier = Modifier.align(Alignment.TopStart)
        )

        // Windows Phone 7 / Zune Full-Screen Alphabet Jump Grid Overlay
        ZuneAlphabetJumpGridOverlay(
            visible = isJumpGridVisible,
            sectionTitle = "songs",
            availableLetters = availableLetters,
            letterCounts = letterCounts,
            onLetterSelected = { chosenLetter ->
                isJumpGridVisible = false
                if (!isLetterGrouped) {
                    filterMode = "az"
                }
                onJumpToLetter?.invoke(chosenLetter)
                val (_, cumulativeTrackCounts) = fullLetterHeaderIndicesAndLimits
                val requiredTracks = cumulativeTrackCounts[chosenLetter] ?: activeTracks.size
                progressiveState.ensureIndexVisible(requiredTracks, buffer = 50)
                pendingJumpLetter = chosenLetter
                pendingJumpNonce += 1
            },
            onDismiss = { isJumpGridVisible = false }
        )

        val dialogTrack = trackForAddToPlaylistDialog
        if (dialogTrack != null && onAddTrackToPlaylist != null && onRemoveTrackFromPlaylist != null) {
            ZuneAddTrackToPlaylistDialog(
                track = dialogTrack,
                playlists = playlists,
                onAddTrackToPlaylist = { plId, trk ->
                    onAddTrackToPlaylist(plId, trk)
                },
                onRemoveTrackFromPlaylist = { plId, trkKey ->
                    onRemoveTrackFromPlaylist(plId, trkKey)
                },
                onCreatePlaylistWithTrack = { title, trk ->
                    onCreatePlaylistWithTrack?.invoke(title, trk)
                    trackForAddToPlaylistDialog = null
                },
                onDismiss = { trackForAddToPlaylistDialog = null }
            )
        }

        val targetRateTrack = trackForRatingDialog
        if (targetRateTrack != null && onRateTrack != null) {
            val liveTrack = tracks.firstOrNull {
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

@Composable
fun ZuneGuestDjConsoleStrip(
    activeDjMode: DjMode,
    onSelectDjMode: (DjMode) -> Unit,
    sonicCapabilityState: com.example.model.PlexSonicCapabilityState = com.example.model.PlexSonicCapabilityState(
        status = com.example.model.PlexSonicAnalysisStatus.ENABLED
    ),
    onRecheckSonicAnalysis: (() -> Unit)? = null,
    testTag: String = "guest_dj_console_strip",
    modifier: Modifier = Modifier
) {
    val isSonicEnabled = sonicCapabilityState.isGuestDjEnabled
    val isChecking = sonicCapabilityState.status == com.example.model.PlexSonicAnalysisStatus.CHECKING
    val effectiveActiveMode = if (isSonicEnabled) activeDjMode else DjMode.OFF

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        color = if (effectiveActiveMode != DjMode.OFF) {
            ZunePink.copy(alpha = 0.14f)
        } else {
            ZuneSurfaceVariant.copy(alpha = 0.72f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (effectiveActiveMode != DjMode.OFF) {
                ZunePink.copy(alpha = 0.55f)
            } else {
                ZuneTextTertiary.copy(alpha = 0.22f)
            }
        )
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Radio,
                        contentDescription = null,
                        tint = when {
                            effectiveActiveMode != DjMode.OFF -> ZunePink
                            isSonicEnabled -> PlexGold
                            else -> ZuneTextTertiary
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            isChecking -> androidx.compose.ui.res.stringResource(com.example.R.string.guest_dj_strip_checking_header)
                            !isSonicEnabled -> androidx.compose.ui.res.stringResource(com.example.R.string.guest_dj_strip_disabled_header)
                            effectiveActiveMode == DjMode.OFF -> androidx.compose.ui.res.stringResource(com.example.R.string.guest_dj_strip_ready_header)
                            else -> "${effectiveActiveMode.shortLabel} • ${effectiveActiveMode.subtitle}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            effectiveActiveMode != DjMode.OFF -> ZunePink
                            isSonicEnabled -> ZuneWhite
                            else -> ZuneTextSecondary
                        },
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!isSonicEnabled && !isChecking && onRecheckSonicAnalysis != null) {
                    Surface(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onRecheckSonicAnalysis() }
                            .testTag("${testTag}_recheck"),
                        shape = RoundedCornerShape(6.dp),
                        color = ZuneSurfaceHighlight
                    ) {
                        Text(
                            text = androidx.compose.ui.res.stringResource(com.example.R.string.guest_dj_recheck_server),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneCyan,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                } else if (effectiveActiveMode != DjMode.OFF) {
                    Surface(
                        modifier = Modifier
                            .clickable { onSelectDjMode(DjMode.OFF) }
                            .testTag("${testTag}_disable"),
                        shape = RoundedCornerShape(6.dp),
                        color = ZuneSurfaceHighlight
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Turn off Guest DJ",
                                tint = ZuneTextSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "OFF",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextSecondary,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            val djModeListState = rememberLazyListState()
            LazyRow(
                state = djModeListState,
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .zuneHorizontalCarousel(
                        state = djModeListState,
                        id = "songs_dj_modes_row"
                    )
            ) {
                items(DjMode.entries, key = { it.id }) { mode ->
                    val isOptionEnabled = mode == DjMode.OFF || isSonicEnabled
                    val isSelected = mode == effectiveActiveMode && isOptionEnabled
                    Surface(
                        modifier = Modifier
                            .clickable(enabled = isOptionEnabled) {
                                val nextMode = if (isSelected && mode != DjMode.OFF) DjMode.OFF else mode
                                onSelectDjMode(nextMode)
                            }
                            .testTag("${testTag}_option_${mode.id}"),
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            isSelected && mode != DjMode.OFF -> ZunePink
                            isSelected -> ZuneSurfaceHighlight
                            !isOptionEnabled -> ZuneDarkBackground.copy(alpha = 0.35f)
                            else -> ZuneDarkBackground.copy(alpha = 0.65f)
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = when {
                                isSelected && mode != DjMode.OFF -> ZunePink
                                isSelected -> PlexGold.copy(alpha = 0.6f)
                                !isOptionEnabled -> ZuneTextTertiary.copy(alpha = 0.12f)
                                else -> ZuneTextTertiary.copy(alpha = 0.25f)
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = mode.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    !isOptionEnabled -> ZuneTextTertiary.copy(alpha = 0.55f)
                                    isSelected -> ZuneWhite
                                    else -> ZuneTextSecondary
                                },
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SongItemRow(
    index: Int,
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isOfflineReady: Boolean = false,
    showSourceBadge: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: (() -> Unit)? = null,
    onRateTrack: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zuneTilt(scaleDown = 0.97f, onClick = onClick, onLongClick = onLongClick)
            .background(if (isCurrent) ZuneSurfaceHighlight.copy(alpha = 0.5f) else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("song_item_${track.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Track number or mini thumbnail
        Box(
            modifier = Modifier
                .size(44.dp)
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
                artistName = track.artist,
                albumTitle = track.album
            ) {
                Box(
                    modifier = Modifier.matchParentSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = index.toString(),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isCurrent) ZunePink else ZuneTextTertiary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isCurrent) ZunePink else ZuneWhite,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isOfflineReady) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(ZuneGreen.copy(alpha = 0.18f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                            .testTag("song_offline_badge_${track.id}")
                    ) {
                        Text(
                            text = androidx.compose.ui.res.stringResource(com.example.R.string.offline_ready_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneGreen,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (track.smartShuffleReason.isNotBlank()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (track.skipCount > 0) ZunePink.copy(alpha = 0.20f) else ZuneCyan.copy(alpha = 0.16f)
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = track.smartShuffleReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (track.skipCount > 0) ZunePink else ZuneCyan,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${track.artist}  •  ${track.album}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (showSourceBadge) {
                    Spacer(modifier = Modifier.width(6.dp))
                    com.example.ui.components.TrackSourceBadge(sourceType = track.sourceType)
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = track.bitrate.split("•").firstOrNull()?.trim() ?: "HQ",
                    style = MaterialTheme.typography.labelSmall,
                    color = PlexGold,
                    fontSize = 9.sp
                )
            }
        }

        if (track.userRating > 0f) {
            com.example.ui.components.PlexRatingCompactBadge(
                userRating = track.userRating,
                onClick = onRateTrack,
                modifier = Modifier.padding(end = 4.dp)
            )
        }

        if (onAddToPlaylist != null) {
            IconButton(
                onClick = onAddToPlaylist,
                modifier = Modifier.testTag("song_add_to_playlist_${track.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.PlaylistAdd,
                    contentDescription = "Add to Playlist",
                    tint = PlexGold,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Favorite button
        IconButton(
            onClick = onToggleFavorite,
            modifier = Modifier.testTag("song_favorite_${track.id}")
        ) {
            Icon(
                imageVector = if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = if (track.isFavorite) "Unfavorite" else "Favorite",
                tint = if (track.isFavorite) ZunePink else ZuneTextTertiary,
                modifier = Modifier.size(18.dp)
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        Text(
            text = formatTime(track.durationMs),
            style = MaterialTheme.typography.bodySmall,
            color = ZuneTextTertiary
        )

        if (onPlayNext != null && onAddToQueue != null) {
            com.example.ui.components.TrackQueueActionMenuButton(
                track = track,
                onPlayNext = { onPlayNext() },
                onAddToQueue = { onAddToQueue() },
                onAddToPlaylist = onAddToPlaylist?.let { add -> { add() } },
                onGoToAlbum = onLongClick?.let { openAlb -> { openAlb() } },
                onRateTrack = onRateTrack?.let { rate -> { rate() } },
                buttonSize = 36.dp,
                testTagPrefix = "song_queue_menu"
            )
        }
    }
}
