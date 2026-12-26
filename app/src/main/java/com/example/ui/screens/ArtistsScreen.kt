package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.animation.zuneTilt
import com.example.ui.components.ALL_ZUNE_LETTERS
import com.example.ui.components.ZuneAlphabetJumpGridOverlay
import com.example.ui.components.ZuneArtworkImage
import com.example.ui.components.ZuneArtworkType
import com.example.ui.components.ZuneLetterHeaderTile
import com.example.ui.components.ZunePendingLetterListJumpEffect
import com.example.ui.components.ZuneProgressiveLoadingFooter
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.ZuneQuickJumpButton
import com.example.ui.components.ZuneSearchBar
import com.example.ui.components.ZuneStickyLetterHeaderOverlay
import com.example.ui.components.normalizeZuneGroupChar
import com.example.ui.components.normalizeZuneSortKey
import com.example.ui.components.rememberProgressiveLazyListLimit
import com.example.ui.components.rememberZuneStickyLetterListState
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
import kotlin.math.abs

/**
 * Represents an album artwork layer used in the Zune panoramic parallax background
 * behind an artist row card or the ambient artist list backdrop.
 */
data class ArtistAlbumBackdropItem(
    val ratingKey: String,
    val albumTitle: String,
    val artistName: String,
    val thumbUrl: String
)

/**
 * Holds computed 2D panoramic parallax translation and overscan scale values for an
 * artist row's album artwork background layer.
 */
data class ArtistParallaxTransform(
    /** Normalized vertical position in viewport [-1f = top edge, 0f = center, +1f = bottom edge] */
    val normalizedViewportPosition: Float,
    /** Vertical counter-scroll parallax offset in pixels */
    val translationY: Float,
    /** Subtle horizontal panoramic drift in pixels */
    val translationX: Float,
    /** Overscan scale factor (> 1.0f) so parallax translation never exposes clipped borders */
    val scale: Float
)

/**
 * Computes the Zune panoramic parallax transformation for an artist row card's album
 * artwork background based on the card's vertical center relative to the list viewport.
 *
 * As the user scrolls vertically:
 * - [translationY] moves in the opposite/recessed direction (`-normalized * maxParallaxPx`)
 *   so the album artwork appears suspended at a deeper Z-plane behind the artist row window.
 * - [translationX] applies a subtle horizontal panoramic glide (`normalized * maxParallaxPx * 0.35f`)
 *   reminiscent of the Zune HD / Windows Phone 7 panoramic canvas.
 * - [scale] applies sufficient overscan (`>= 1.24f`) plus a subtle kinetic velocity boost so
 *   edges never clip during maximum parallax displacement.
 */
fun computeArtistAlbumParallaxOffset(
    itemCenterY: Float,
    viewportHeight: Float,
    maxParallaxPx: Float,
    scrollVelocityPxPerSec: Float = 0f
): ArtistParallaxTransform {
    val safeViewportHeight = viewportHeight.coerceAtLeast(1f)
    val halfViewport = safeViewportHeight * 0.5f
    val normalized = ((itemCenterY - halfViewport) / halfViewport).coerceIn(-1f, 1f)
    val clampedMaxPx = maxParallaxPx.coerceAtLeast(0f)

    // Counter-scroll vertical parallax + subtle horizontal panoramic drift
    val translationY = -normalized * clampedMaxPx
    val translationX = normalized * (clampedMaxPx * 0.35f)

    // Velocity-responsive overscan scale so background artwork never exposes gaps at the edges
    val velocityFactor = (abs(scrollVelocityPxPerSec) / 18000f).coerceIn(0f, 0.04f)
    val baseOverscan = 1.24f + (abs(normalized) * 0.04f) + velocityFactor

    return ArtistParallaxTransform(
        normalizedViewportPosition = normalized,
        translationY = translationY,
        translationX = translationX,
        scale = baseOverscan
    )
}

/**
 * Resolves up to [maxCount] representative album artwork items for a given [artist]
 * from the library's [albums] and [tracks], falling back to the artist's own thumbnail
 * so every artist row in the list has rich album artwork for its parallax background.
 */
fun resolveArtistAlbumBackdrops(
    artist: Artist,
    albums: List<Album>,
    tracks: List<Track>,
    maxCount: Int = 3
): List<ArtistAlbumBackdropItem> {
    if (maxCount <= 0) return emptyList()
    val artistNameClean = artist.name.trim()
    val results = ArrayList<ArtistAlbumBackdropItem>(maxCount)
    val seenTitles = HashSet<String>()

    // 1. Match albums by artist name (exact match first, then contains match)
    val exactAlbums = albums.filter { it.artist.trim().equals(artistNameClean, ignoreCase = true) }
    val partialAlbums = if (exactAlbums.size < maxCount && artistNameClean.isNotEmpty()) {
        albums.filter {
            !it.artist.trim().equals(artistNameClean, ignoreCase = true) &&
                it.artist.contains(artistNameClean, ignoreCase = true)
        }
    } else {
        emptyList()
    }

    for (album in (exactAlbums + partialAlbums)) {
        if (results.size >= maxCount) break
        val titleKey = album.title.trim().lowercase()
        if (titleKey.isNotEmpty() && seenTitles.add(titleKey)) {
            results.add(
                ArtistAlbumBackdropItem(
                    ratingKey = album.ratingKey.ifBlank { album.id },
                    albumTitle = album.title,
                    artistName = album.artist.ifBlank { artist.name },
                    thumbUrl = album.thumbUrl
                )
            )
        }
    }

    // 2. Supplement from tracks by this artist if fewer than maxCount albums were found
    if (results.size < maxCount && artistNameClean.isNotEmpty()) {
        for (track in tracks) {
            if (results.size >= maxCount) break
            if (track.artist.contains(artistNameClean, ignoreCase = true)) {
                val albTitle = track.album.trim().ifBlank { track.title }
                val titleKey = albTitle.lowercase()
                if (titleKey.isNotEmpty() && seenTitles.add(titleKey)) {
                    results.add(
                        ArtistAlbumBackdropItem(
                            ratingKey = track.parentRatingKey.ifBlank { track.ratingKey.ifBlank { track.id } },
                            albumTitle = albTitle,
                            artistName = artist.name,
                            thumbUrl = track.thumbUrl
                        )
                    )
                }
            }
        }
    }

    // 3. Fallback entry so ZuneArtworkImage can still resolve online album/artist artwork even when local list is empty
    if (results.isEmpty()) {
        results.add(
            ArtistAlbumBackdropItem(
                ratingKey = artist.ratingKey.ifBlank { artist.id },
                albumTitle = artist.name,
                artistName = artist.name,
                thumbUrl = artist.thumbUrl
            )
        )
    }

    return results
}

/**
 * Targeted O(Artists + matched Albums) builder for artist album backdrops so [ArtistsScreen]
 * only indexes albums belonging to the requested [artists] slice and skips scanning 25,000+ tracks
 * whenever albums already satisfy the backdrop count.
 */
private fun buildArtistAlbumBackdropsIndex(
    artists: List<Artist>,
    albums: List<Album>,
    tracks: List<Track>,
    maxCount: Int = 3
): Map<String, List<ArtistAlbumBackdropItem>> {
    if (artists.isEmpty()) return emptyMap()
    if (artists.size <= 32 && albums.size <= 128 && tracks.size <= 256) {
        return artists.associate { artist ->
            artist.id to resolveArtistAlbumBackdrops(artist, albums, tracks, maxCount)
        }
    }

    val targetArtistKeys = HashSet<String>(artists.size * 2)
    for (artist in artists) {
        val key = artist.name.trim().lowercase(java.util.Locale.ROOT)
        if (key.isNotEmpty()) {
            targetArtistKeys.add(key)
        }
    }

    val albumsByArtist = HashMap<String, MutableList<Album>>(artists.size * 2)
    for (album in albums) {
        val key = album.artist.trim().lowercase(java.util.Locale.ROOT)
        if (key.isNotEmpty() && targetArtistKeys.contains(key)) {
            val list = albumsByArtist.getOrPut(key) { ArrayList(4) }
            if (list.size < maxCount * 2) {
                list.add(album)
            }
        }
    }

    val incompleteArtistKeys = HashSet<String>()
    for (artistKey in targetArtistKeys) {
        if ((albumsByArtist[artistKey]?.size ?: 0) < maxCount) {
            incompleteArtistKeys.add(artistKey)
        }
    }

    val tracksByArtist = HashMap<String, MutableList<Track>>(incompleteArtistKeys.size.coerceAtLeast(4))
    if (incompleteArtistKeys.isNotEmpty() && tracks.isNotEmpty()) {
        val scanLimit = tracks.size.coerceAtMost(2500)
        for (i in 0 until scanLimit) {
            if (incompleteArtistKeys.isEmpty()) break
            val track = tracks[i]
            val key = track.artist.trim().lowercase(java.util.Locale.ROOT)
            if (key.isNotEmpty() && incompleteArtistKeys.contains(key)) {
                val list = tracksByArtist.getOrPut(key) { ArrayList(4) }
                list.add(track)
                if (list.size >= maxCount * 2) {
                    incompleteArtistKeys.remove(key)
                }
            }
        }
    }

    val resultMap = HashMap<String, List<ArtistAlbumBackdropItem>>(artists.size)
    for (artist in artists) {
        val artistKey = artist.name.trim().lowercase(java.util.Locale.ROOT)
        val items = ArrayList<ArtistAlbumBackdropItem>(maxCount)
        val seenTitles = HashSet<String>(maxCount * 2)

        albumsByArtist[artistKey]?.let { matchedAlbums ->
            for (album in matchedAlbums) {
                if (items.size >= maxCount) break
                val titleKey = album.title.trim().lowercase(java.util.Locale.ROOT)
                if (titleKey.isNotEmpty() && seenTitles.add(titleKey)) {
                    items.add(
                        ArtistAlbumBackdropItem(
                            ratingKey = album.ratingKey.ifBlank { album.id },
                            albumTitle = album.title,
                            artistName = album.artist.ifBlank { artist.name },
                            thumbUrl = album.thumbUrl
                        )
                    )
                }
            }
        }

        if (items.size < maxCount) {
            tracksByArtist[artistKey]?.let { matchedTracks ->
                for (track in matchedTracks) {
                    if (items.size >= maxCount) break
                    val albTitle = track.album.trim().ifBlank { track.title }
                    val titleKey = albTitle.lowercase(java.util.Locale.ROOT)
                    if (titleKey.isNotEmpty() && seenTitles.add(titleKey)) {
                        items.add(
                            ArtistAlbumBackdropItem(
                                ratingKey = track.parentRatingKey.ifBlank { track.ratingKey.ifBlank { track.id } },
                                albumTitle = albTitle,
                                artistName = artist.name,
                                thumbUrl = track.thumbUrl
                            )
                        )
                    }
                }
            }
        }

        if (items.isEmpty()) {
            items.add(
                ArtistAlbumBackdropItem(
                    ratingKey = artist.ratingKey.ifBlank { artist.id },
                    albumTitle = artist.name,
                    artistName = artist.name,
                    thumbUrl = artist.thumbUrl
                )
            )
        }
        resultMap[artist.id] = items
    }
    return resultMap
}

private data class ArtistsCatalogSnapshot(
    val filteredArtists: List<Artist>,
    val allGroupedArtists: Map<Char, List<Artist>>,
    val availableLetters: Set<Char>,
    val letterCounts: Map<Char, Int>,
    val fullLetterHeaderIndicesAndLimits: Pair<Map<Char, Int>, Map<Char, Int>>
)

private fun foldArtistSearchDiacritics(input: String): String {
    if (input.isEmpty()) return ""
    return java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        .lowercase()
}

private fun buildArtistsCatalogSnapshot(
    artists: List<Artist>,
    searchQuery: String
): ArtistsCatalogSnapshot {
    val base = if (searchQuery.isBlank()) {
        artists
    } else {
        val foldedQuery = foldArtistSearchDiacritics(searchQuery.trim())
        artists.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.bio.contains(searchQuery, ignoreCase = true) ||
                foldArtistSearchDiacritics(it.name).contains(foldedQuery)
        }
    }
    val filtered = base.sortedByZuneKey { it.name }
    val rawGroups = filtered.groupBy { normalizeZuneGroupChar(it.name) }
    val allGrouped = buildMap {
        ALL_ZUNE_LETTERS.forEach { letter ->
            val list = rawGroups[letter]
            if (!list.isNullOrEmpty()) {
                put(letter, list)
            }
        }
    }

    val indexMap = HashMap<Char, Int>(32)
    val cumulativeCountMap = HashMap<Char, Int>(32)
    var runningIndex = 2
    var runningArtists = 0
    allGrouped.forEach { (letter, groupList) ->
        indexMap[letter] = runningIndex
        runningIndex += 1 + groupList.size
        runningArtists += groupList.size
        cumulativeCountMap[letter] = runningArtists
    }

    return ArtistsCatalogSnapshot(
        filteredArtists = filtered,
        allGroupedArtists = allGrouped,
        availableLetters = allGrouped.keys,
        letterCounts = allGrouped.mapValues { it.value.size },
        fullLetterHeaderIndicesAndLimits = indexMap to cumulativeCountMap
    )
}

private data class ArtistsCatalogCacheKey(
    val size: Int,
    val firstId: String,
    val lastId: String,
    val searchQuery: String
)

@Volatile
private var cachedArtistsSnapshotEntry: Pair<ArtistsCatalogCacheKey, ArtistsCatalogSnapshot>? = null

private fun resolveOrBuildArtistsCatalogSnapshot(
    artists: List<Artist>,
    searchQuery: String
): ArtistsCatalogSnapshot {
    val key = ArtistsCatalogCacheKey(
        size = artists.size,
        firstId = artists.firstOrNull()?.id.orEmpty(),
        lastId = artists.lastOrNull()?.id.orEmpty(),
        searchQuery = searchQuery
    )
    cachedArtistsSnapshotEntry?.let { (cachedKey, snapshot) ->
        if (cachedKey == key) return snapshot
    }
    val built = buildArtistsCatalogSnapshot(artists, searchQuery)
    cachedArtistsSnapshotEntry = key to built
    return built
}

@Composable
fun ArtistsScreen(
    artists: List<Artist>,
    albums: List<Album> = emptyList(),
    tracks: List<Track> = emptyList(),
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    isSearchingRemoteLibrary: Boolean = false,
    onArtistSelected: (Artist) -> Unit,
    onStartArtistRadio: ((Artist) -> Unit)? = null,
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
    var isJumpGridVisible by remember { mutableStateOf(false) }
    var pendingJumpLetter by remember { mutableStateOf<Char?>(null) }
    var pendingJumpNonce by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxCardParallaxPx = with(density) { 28.dp.toPx() }
    val maxAmbientParallaxPx = with(density) { 54.dp.toPx() }

    val isLargeCatalog = artists.size > 200 || albums.size > 300 || tracks.size > 300
    val fullCacheKey = remember(artists.size, artists.firstOrNull()?.id, artists.lastOrNull()?.id, activeSearchQuery) {
        ArtistsCatalogCacheKey(
            size = artists.size,
            firstId = artists.firstOrNull()?.id.orEmpty(),
            lastId = artists.lastOrNull()?.id.orEmpty(),
            searchQuery = activeSearchQuery
        )
    }

    val initialSnapshot = remember(
        if (isLargeCatalog) artists.take(35) else artists,
        activeSearchQuery,
        isLargeCatalog,
        fullCacheKey
    ) {
        cachedArtistsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second
            ?: run {
                val seedArtists = if (isLargeCatalog) artists.take(35) else artists
                resolveOrBuildArtistsCatalogSnapshot(seedArtists, activeSearchQuery)
            }
    }

    var asyncSnapshot by remember {
        mutableStateOf(cachedArtistsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second)
    }

    LaunchedEffect(artists, activeSearchQuery, isLargeCatalog, fullCacheKey) {
        if (!isLargeCatalog) {
            asyncSnapshot = null
        } else {
            val cached = cachedArtistsSnapshotEntry?.takeIf { it.first == fullCacheKey }?.second
            if (cached != null) {
                asyncSnapshot = cached
            } else {
                val full = withContext(Dispatchers.Default) {
                    resolveOrBuildArtistsCatalogSnapshot(artists, activeSearchQuery)
                }
                asyncSnapshot = full
            }
        }
    }

    val activeSnapshot = if (isLargeCatalog) (asyncSnapshot ?: initialSnapshot) else initialSnapshot
    val filteredArtists = activeSnapshot.filteredArtists

    val progressiveState = rememberProgressiveLazyListLimit(
        listState = listState,
        totalCount = filteredArtists.size.coerceAtLeast(if (isLargeCatalog && activeSearchQuery.isBlank()) artists.size else filteredArtists.size),
        initialLimit = 35,
        pageSize = 45,
        prefetchThreshold = 12
    )

    val progressiveArtists = remember(filteredArtists, progressiveState.visibleCount) {
        filteredArtists.take(progressiveState.visibleCount)
    }

    val initialBackdropsMap = remember(
        progressiveArtists,
        if (isLargeCatalog) emptyList() else albums,
        if (isLargeCatalog) emptyList() else tracks,
        isLargeCatalog
    ) {
        if (isLargeCatalog) {
            emptyMap()
        } else {
            buildArtistAlbumBackdropsIndex(
                artists = progressiveArtists,
                albums = albums,
                tracks = tracks,
                maxCount = 3
            )
        }
    }

    var asyncBackdropsMap by remember { mutableStateOf<Map<String, List<ArtistAlbumBackdropItem>>>(emptyMap()) }

    LaunchedEffect(progressiveArtists, albums, tracks, isLargeCatalog) {
        if (!isLargeCatalog) {
            asyncBackdropsMap = emptyMap()
        } else {
            val computed = withContext(Dispatchers.Default) {
                buildArtistAlbumBackdropsIndex(
                    artists = progressiveArtists,
                    albums = albums,
                    tracks = tracks,
                    maxCount = 3
                )
            }
            asyncBackdropsMap = computed
        }
    }

    val artistAlbumBackdropsMap = if (isLargeCatalog) asyncBackdropsMap else initialBackdropsMap

    val groupedArtists = remember(progressiveArtists) {
        val rawGroups = progressiveArtists.groupBy { normalizeZuneGroupChar(it.name) }
        buildMap {
            ALL_ZUNE_LETTERS.forEach { letter ->
                val list = rawGroups[letter]
                if (!list.isNullOrEmpty()) {
                    put(letter, list)
                }
            }
        }
    }

    val availableLetters = activeSnapshot.availableLetters
    val letterCounts = activeSnapshot.letterCounts

    // Precompute exact LazyColumn item index for each letter header (2 top header items: Title + SearchBar)
    val letterHeaderIndices = remember(groupedArtists) {
        val map = mutableMapOf<Char, Int>()
        var runningIndex = 2 // 0 = header row, 1 = search bar
        groupedArtists.forEach { (letter, groupList) ->
            map[letter] = runningIndex
            runningIndex += 1 + groupList.size
        }
        map
    }

    val fullLetterHeaderIndicesAndLimits = activeSnapshot.fullLetterHeaderIndicesAndLimits

    val defaultHeaderHeightPx = with(density) { 58.dp.roundToPx() }
    var stickyHeaderHeightPx by remember { mutableIntStateOf(defaultHeaderHeightPx) }
    val stickyLetterState by rememberZuneStickyLetterListState(
        listState = listState,
        groupedCounts = letterCounts,
        letterHeaderIndices = letterHeaderIndices,
        stickyHeaderHeightPx = stickyHeaderHeightPx,
        enabled = true
    )

    ZunePendingLetterListJumpEffect(
        pendingLetter = pendingJumpLetter,
        jumpNonce = pendingJumpNonce,
        onClearPending = { pendingJumpLetter = null },
        isLetterGrouped = true,
        letterHeaderIndices = letterHeaderIndices,
        fullLetterHeaderIndicesAndLimits = fullLetterHeaderIndicesAndLimits,
        totalItemCount = filteredArtists.size,
        progressiveState = progressiveState,
        listState = listState,
        buffer = 36
    )

    // Determine the lead visible artist in the viewport for the ambient full-screen panoramic background
    val activeAmbientArtistBackdrop by remember(progressiveArtists, artistAlbumBackdropsMap) {
        derivedStateOf {
            val firstArtist = progressiveArtists.firstOrNull()
            firstArtist?.let { artist ->
                artistAlbumBackdropsMap[artist.id]?.firstOrNull()
                    ?: ArtistAlbumBackdropItem(
                        ratingKey = artist.ratingKey.ifBlank { artist.id },
                        albumTitle = artist.name,
                        artistName = artist.name,
                        thumbUrl = artist.thumbUrl
                    )
            }
        }
    }

    val ambientParallaxOffset by remember {
        derivedStateOf {
            val indexFactor = (listState.firstVisibleItemIndex % 12) / 12f
            val subItemFactor = (listState.firstVisibleItemScrollOffset.coerceIn(0, 600)) / 600f
            val combined = ((indexFactor + subItemFactor * 0.15f) - 0.5f) * 2f
            -combined.coerceIn(-1f, 1f) * maxAmbientParallaxPx
        }
    }

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        testTag = "artists_pull_to_refresh",
        modifier = modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
        // Ambient Panoramic Zune Album Backdrop Layer (scrolls at a deep background parallax ratio)
        activeAmbientArtistBackdrop?.let { ambientAlbum ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("artists_ambient_parallax_backdrop")
            ) {
                ZuneArtworkImage(
                    primaryUrl = ambientAlbum.thumbUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            this.translationY = ambientParallaxOffset
                            this.translationX = -ambientParallaxOffset * 0.25f
                            this.scaleX = 1.28f
                            this.scaleY = 1.28f
                        }
                        .blur(26.dp),
                    contentScale = ContentScale.Crop,
                    alpha = 0.18f,
                    artworkType = ZuneArtworkType.ALBUM,
                    ratingKey = ambientAlbum.ratingKey,
                    title = ambientAlbum.albumTitle,
                    artistName = ambientAlbum.artistName,
                    albumTitle = ambientAlbum.albumTitle
                )

                // Panoramic vignette scrim to preserve deep Zune OLED contrast
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    ZuneDarkBackground.copy(alpha = 0.86f),
                                    ZuneDarkBackground.copy(alpha = 0.68f),
                                    ZuneDarkBackground.copy(alpha = 0.92f)
                                )
                            )
                        )
                )
            }
        }

        LazyColumn(
            state = listState,
            flingBehavior = kineticFling,
            modifier = Modifier
                .fillMaxSize()
                .zuneKineticScrollContainer(kineticState)
                .testTag("artists_kinetic_list"),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
            item(key = "artists_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "artists",
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = "${filteredArtists.size} artists in library • tap letter to jump",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary
                        )
                    }

                    if (availableLetters.isNotEmpty()) {
                        ZuneQuickJumpButton(
                            onClick = { isJumpGridVisible = true }
                        )
                    }
                }
            }

            item(key = "artists_search") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ZuneSearchBar(
                        query = activeSearchQuery,
                        onQueryChange = updateSearchQuery,
                        placeholder = "Search all artists...",
                        testTag = "artists_search_field"
                    )
                    if (isSearchingRemoteLibrary && activeSearchQuery.isNotBlank()) {
                        Text(
                            text = "Searching full Plex library...",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            modifier = Modifier
                                .padding(horizontal = 20.dp, vertical = 2.dp)
                                .testTag("artists_remote_search_indicator")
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

            groupedArtists.forEach { (letter, artistGroup) ->
                item(key = "artist_letter_$letter") {
                    ZuneLetterHeaderTile(
                        letter = letter,
                        itemCount = letterCounts[letter] ?: artistGroup.size,
                        onClick = { isJumpGridVisible = true },
                        isHiddenByStickyOverlay = stickyLetterState?.currentLetter == letter
                    )
                }

                items(
                    items = artistGroup,
                    key = { "artist_${it.id}" }
                ) { artist ->
                    val itemKey = "artist_${artist.id}"
                    val albumBackdrops = artistAlbumBackdropsMap[artist.id].orEmpty()
                    ArtistRowCard(
                        artist = artist,
                        albumBackdrops = albumBackdrops,
                        itemKey = itemKey,
                        listState = listState,
                        maxParallaxPx = maxCardParallaxPx,
                        onClick = { onArtistSelected(artist) },
                        onStartRadio = onStartArtistRadio?.let { callback -> { callback(artist) } }
                    )
                }
            }

            if (progressiveState.hasMore) {
                item(key = "artists_progressive_footer") {
                    ZuneProgressiveLoadingFooter(
                        loadedCount = progressiveArtists.size,
                        totalCount = filteredArtists.size,
                        onLoadMoreClick = { progressiveState.loadMore(50) }
                    )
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
            sectionTitle = "artists",
            availableLetters = availableLetters,
            letterCounts = letterCounts,
            onLetterSelected = { chosenLetter ->
                isJumpGridVisible = false
                val (_, cumulativeCounts) = fullLetterHeaderIndicesAndLimits
                val requiredArtists = cumulativeCounts[chosenLetter] ?: filteredArtists.size
                progressiveState.ensureIndexVisible(requiredArtists, buffer = 36)
                pendingJumpLetter = chosenLetter
                pendingJumpNonce += 1
            },
            onDismiss = { isJumpGridVisible = false }
        )
    }
}

@Composable
fun ArtistRowCard(
    artist: Artist,
    onClick: () -> Unit,
    onStartRadio: (() -> Unit)? = null,
    albumBackdrops: List<ArtistAlbumBackdropItem> = emptyList(),
    itemKey: String = "artist_${artist.id}",
    listState: LazyListState? = null,
    maxParallaxPx: Float = 48f,
    scrollVelocityPxPerSec: Float = 0f
) {
    val effectiveBackdrops = remember(artist, albumBackdrops) {
        if (albumBackdrops.isNotEmpty()) {
            albumBackdrops
        } else {
            listOf(
                ArtistAlbumBackdropItem(
                    ratingKey = artist.ratingKey.ifBlank { artist.id },
                    albumTitle = artist.name,
                    artistName = artist.name,
                    thumbUrl = artist.thumbUrl
                )
            )
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .zuneTilt(scaleDown = 0.96f, onClick = onClick)
            .testTag("artist_card_${artist.id}"),
        shape = RoundedCornerShape(14.dp),
        color = ZuneSurfaceVariant
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
        ) {
            // Layer 1: Panoramic Parallax Album Artwork Background Strip (evaluated in draw phase)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .testTag("artist_parallax_bg_${artist.id}")
                    .graphicsLayer {
                        val layoutInfo = listState?.layoutInfo
                        val itemInfo = layoutInfo?.visibleItemsInfo?.firstOrNull { it.key == itemKey }
                        val parallaxTransform = if (layoutInfo != null && itemInfo != null) {
                            val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset)
                                .coerceAtLeast(1)
                                .toFloat()
                            val itemCenterY = itemInfo.offset + (itemInfo.size * 0.5f)
                            computeArtistAlbumParallaxOffset(
                                itemCenterY = itemCenterY,
                                viewportHeight = viewportHeight,
                                maxParallaxPx = maxParallaxPx,
                                scrollVelocityPxPerSec = scrollVelocityPxPerSec
                            )
                        } else {
                            ArtistParallaxTransform(
                                normalizedViewportPosition = 0f,
                                translationY = 0f,
                                translationX = 0f,
                                scale = 1.24f
                            )
                        }
                        this.translationY = parallaxTransform.translationY
                        this.translationX = parallaxTransform.translationX
                        this.scaleX = parallaxTransform.scale
                        this.scaleY = parallaxTransform.scale
                    }
            ) {
                if (effectiveBackdrops.size == 1) {
                    val primaryAlbum = effectiveBackdrops.first()
                    ZuneArtworkImage(
                        primaryUrl = primaryAlbum.thumbUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alpha = 0.42f,
                        artworkType = ZuneArtworkType.ALBUM,
                        ratingKey = primaryAlbum.ratingKey,
                        title = primaryAlbum.albumTitle,
                        artistName = primaryAlbum.artistName,
                        albumTitle = primaryAlbum.albumTitle
                    )
                } else {
                    // Panoramic multi-album strip for artists with multiple albums
                    Row(modifier = Modifier.fillMaxSize()) {
                        effectiveBackdrops.forEach { backdrop ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                ZuneArtworkImage(
                                    primaryUrl = backdrop.thumbUrl,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                    alpha = 0.44f,
                                    artworkType = ZuneArtworkType.ALBUM,
                                    ratingKey = backdrop.ratingKey,
                                    title = backdrop.albumTitle,
                                    artistName = backdrop.artistName,
                                    albumTitle = backdrop.albumTitle
                                )
                            }
                        }
                    }
                }
            }

            // Layer 2: Zune Directional Readability Scrim (deep anchor on left, panoramic window on right)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                ZuneDarkBackground.copy(alpha = 0.90f),
                                ZuneSurfaceVariant.copy(alpha = 0.76f),
                                ZuneDarkBackground.copy(alpha = 0.48f),
                                ZuneDarkBackground.copy(alpha = 0.78f)
                            )
                        )
                    )
            )

            // Layer 3: Foreground Artist Avatar, Typography & Actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(ZuneDarkBackground)
                ) {
                    ZuneArtworkImage(
                        primaryUrl = artist.thumbUrl.ifBlank { effectiveBackdrops.first().thumbUrl },
                        contentDescription = artist.name,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                        artworkType = ZuneArtworkType.ARTIST,
                        ratingKey = artist.ratingKey.ifBlank { artist.id },
                        title = artist.name,
                        artistName = artist.name
                    ) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = artist.name.take(1).uppercase(),
                                style = MaterialTheme.typography.headlineSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = artist.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    val albumSummaryText = remember(artist.albumCount, effectiveBackdrops) {
                        val leadAlbumTitle = effectiveBackdrops.firstOrNull()?.albumTitle.orEmpty()
                        if (leadAlbumTitle.isNotBlank() && !leadAlbumTitle.equals(artist.name, ignoreCase = true)) {
                            "${artist.albumCount} albums • $leadAlbumTitle"
                        } else {
                            "${artist.albumCount} albums"
                        }
                    }

                    Text(
                        text = albumSummaryText,
                        style = MaterialTheme.typography.labelMedium,
                        color = ZunePink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (artist.bio.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = artist.bio,
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (onStartRadio != null) {
                    IconButton(
                        onClick = onStartRadio,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("artist_radio_${artist.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Radio,
                            contentDescription = "Start Artist Radio",
                            tint = PlexGold,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Open Artist",
                    tint = ZuneTextTertiary
                )
            }
        }
    }
}
