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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.FavoriteTrackEntity
import com.example.data.local.PinnedItemEntity
import com.example.data.local.PlayHistoryEntity
import com.example.model.Album
import com.example.model.AppSkinMode
import com.example.model.Artist
import com.example.model.AtmosphereType
import com.example.model.PivotSection
import com.example.model.Playlist
import com.example.model.PlexServerConfig
import com.example.model.QuickMix
import com.example.model.Track
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneHorizontalCarousel
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.animation.zuneParallaxLayer
import com.example.ui.animation.zuneTilt
import com.example.ui.components.ZuneCollectionPivot
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.ZuneSearchBar
import com.example.ui.components.formatTime
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneFontFamily
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.DuneTelemetryFontFamily
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneAmber
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneThemeColorController
import com.example.ui.theme.ZuneWhite

@Composable
fun MusicHomeScreen(
    serverConfig: PlexServerConfig,
    pinnedItems: List<PinnedItemEntity>,
    quickMixes: List<QuickMix>,
    allTracks: List<Track>,
    allAlbums: List<Album>,
    allArtists: List<Artist>,
    playlists: List<Playlist> = emptyList(),
    favoriteTracks: List<FavoriteTrackEntity> = emptyList(),
    recentlyAddedAlbums: List<Album> = emptyList(),
    recentlyAddedTracks: List<Track> = emptyList(),
    recentlyPlayedTracks: List<Track> = emptyList(),
    history: List<PlayHistoryEntity>,
    cachedMetadataCount: Int = 0,
    isOfflineBrowseMode: Boolean = false,
    isRestoringSession: Boolean = false,
    cachedRecentlyPlayedAlbums: List<Album> = emptyList(),
    cachedRecentlyPlayedArtists: List<Artist> = emptyList(),
    onToggleOfflineBrowse: () -> Unit = {},
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit = {},
    onAddToQueue: (Track) -> Unit = {},
    onNavigateSection: (PivotSection) -> Unit,
    onSelectAlbum: (Album) -> Unit,
    onSelectArtist: (Artist) -> Unit,
    onUnpin: (String) -> Unit,
    activeDjMode: com.example.model.DjMode = com.example.model.DjMode.OFF,
    isGuestDjEnabled: Boolean = false,
    onSelectDjMode: ((com.example.model.DjMode) -> Unit)? = null,
    selectedAtmosphere: AtmosphereType = AtmosphereType.NONE,
    onSelectAtmosphere: ((AtmosphereType) -> Unit)? = null,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    appUpdateState: com.example.model.AppUpdateUiState? = null,
    onOpenAppUpdateChangelog: () -> Unit = {},
    onDismissAppUpdateBanner: () -> Unit = {},
    smartPlaylists: List<com.example.model.SmartPlaylistBundle> = emptyList(),
    isRefreshingSmartPlaylists: Boolean = false,
    onRefreshSmartPlaylists: () -> Unit = {},
    onSaveSmartPlaylist: (com.example.model.SmartPlaylistBundle) -> Unit = {},
    librarySourceFilter: com.example.model.LibrarySourceFilter = com.example.model.LibrarySourceFilter.ALL,
    hasMultipleLibrarySources: Boolean = false,
    onSelectLibrarySourceFilter: ((com.example.model.LibrarySourceFilter) -> Unit)? = null,
    onAddLocalMusicFolder: (() -> Unit)? = null,
    predictiveCacheState: com.example.model.PredictiveCacheUiState = com.example.model.PredictiveCacheUiState(),
    queueRunway: List<com.example.model.QueueRunwayItem> = emptyList(),
    playbackSettings: com.example.model.PlaybackSettings = com.example.model.PlaybackSettings(),
    onUpdatePlaybackSettings: ((com.example.model.PlaybackSettings) -> Unit)? = null,
    onWarmRadioMix: ((QuickMix) -> Unit)? = null,
    onPlayRadioMix: ((QuickMix) -> Unit)? = null,
    onWarmAllTopMixes: (() -> Unit)? = null,
    onCancelPredictiveWarming: (() -> Unit)? = null,
    onPrefetchQueueLyrics: (() -> Unit)? = null,
    onJumpToQueueIndex: ((Int) -> Unit)? = null,
    onOpenSonicAdventure: (() -> Unit)? = null,
    offlineReadyTracks: List<Track> = emptyList(),
    onWarmOfflineQuickPlay: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isDuneSkin = ZuneThemeColorController.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    var universalQuery by rememberSaveable { mutableStateOf("") }
    var activeSmartPlaylist by remember { mutableStateOf<com.example.model.SmartPlaylistBundle?>(null) }
    var showPredictiveSheet by remember { mutableStateOf(false) }
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)

    // Merge local play history with Room-cached and Plex server recently played tracks so both local and remote plays appear offline
    val combinedRecentlyPlayed = remember(history, recentlyPlayedTracks) {
        val localTracks = history.take(40).map { entry -> entry.toModel() }
        (recentlyPlayedTracks + localTracks).distinctBy { it.ratingKey.ifBlank { it.id } }.take(40)
    }

    val effectiveRecentPlayedAlbums = remember(cachedRecentlyPlayedAlbums, combinedRecentlyPlayed, allAlbums) {
        if (cachedRecentlyPlayedAlbums.isNotEmpty()) {
            cachedRecentlyPlayedAlbums.distinctBy { it.id.ifBlank { it.ratingKey } }
        } else {
            val albumNames = combinedRecentlyPlayed.map { it.album.trim().lowercase() }.toSet()
            allAlbums.asSequence()
                .filter { it.title.trim().lowercase() in albumNames }
                .distinctBy { it.id.ifBlank { it.ratingKey } }
                .take(15)
                .toList()
        }
    }

    val effectiveRecentPlayedArtists = remember(cachedRecentlyPlayedArtists, combinedRecentlyPlayed, allArtists) {
        if (cachedRecentlyPlayedArtists.isNotEmpty()) {
            cachedRecentlyPlayedArtists.distinctBy { it.id.ifBlank { it.ratingKey } }
        } else {
            val artistNames = combinedRecentlyPlayed.map { it.artist.trim().lowercase() }.toSet()
            allArtists.asSequence()
                .filter { it.name.trim().lowercase() in artistNames }
                .distinctBy { it.id.ifBlank { it.ratingKey } }
                .take(15)
                .toList()
        }
    }

    val effectiveNewAlbums = remember(recentlyAddedAlbums, allAlbums) {
        recentlyAddedAlbums.ifEmpty { allAlbums.take(15) }.distinctBy { it.id.ifBlank { it.ratingKey } }
    }

    val effectiveNewTracks = remember(recentlyAddedTracks, allTracks) {
        recentlyAddedTracks.ifEmpty { allTracks.take(15) }.distinctBy { it.ratingKey.ifBlank { it.id } }
    }

    val effectiveQuickMixes = remember(
        quickMixes,
        allTracks,
        recentlyAddedTracks,
        combinedRecentlyPlayed,
        favoriteTracks,
        effectiveNewAlbums
    ) {
        if (quickMixes.isNotEmpty()) {
            quickMixes
        } else {
            val favModels = favoriteTracks.map { fav ->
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
            com.example.viewmodel.ZuneViewModel.buildSonicMixes(
                allTracks = allTracks,
                recentAdded = recentlyAddedTracks,
                recentPlayed = combinedRecentlyPlayed,
                favoriteTracks = favModels,
                fallbackAlbums = effectiveNewAlbums
            )
        }
    }

    // Universal search matches across Artists, Albums, and Tracks — debounced and computed off the main thread for 25k+ track smoothness
    val universalMatches by produceState(
        initialValue = Triple(emptyList<Artist>(), emptyList<Album>(), emptyList<Track>()),
        universalQuery,
        allArtists,
        allAlbums,
        allTracks,
        effectiveRecentPlayedArtists,
        effectiveRecentPlayedAlbums,
        combinedRecentlyPlayed
    ) {
        val q = universalQuery.trim()
        if (q.isBlank()) {
            value = Triple(emptyList(), emptyList(), emptyList())
        } else {
            delay(110L)
            value = withContext(Dispatchers.Default) {
                val artistsResult = (allArtists.asSequence() + effectiveRecentPlayedArtists.asSequence())
                    .filter { it.name.contains(q, ignoreCase = true) }
                    .distinctBy { it.name.lowercase() }
                    .take(8)
                    .toList()
                val albumsResult = (allAlbums.asSequence() + effectiveRecentPlayedAlbums.asSequence())
                    .filter {
                        it.title.contains(q, ignoreCase = true) ||
                            it.artist.contains(q, ignoreCase = true)
                    }
                    .distinctBy { "${it.title.lowercase()}_${it.artist.lowercase()}" }
                    .take(10)
                    .toList()
                val tracksResult = (allTracks.asSequence() + combinedRecentlyPlayed.asSequence())
                    .filter {
                        it.title.contains(q, ignoreCase = true) ||
                            it.artist.contains(q, ignoreCase = true) ||
                            it.album.contains(q, ignoreCase = true)
                    }
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                    .take(20)
                    .toList()
                Triple(artistsResult, albumsResult, tracksResult)
            }
        }
    }
    val matchedArtists = universalMatches.first
    val matchedAlbums = universalMatches.second
    val matchedTracks = universalMatches.third

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        testTag = "music_home_pull_to_refresh",
        modifier = modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
        LazyColumn(
            flingBehavior = kineticFling,
            modifier = Modifier
                .fillMaxSize()
                .background(ZuneDarkBackground)
                .zuneKineticScrollContainer(kineticState)
                .testTag("music_home_kinetic_list"),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
        // Subtle Server Connection Indicator (no 'connect to plex' banner on Music tab)
        item(key = "home_subtle_server_indicator") {
            SubtleServerConnectionIndicator(
                config = serverConfig,
                cachedMetadataCount = if (isOfflineBrowseMode) {
                    offlineReadyTracks.size
                } else {
                    maxOf(cachedMetadataCount, combinedRecentlyPlayed.size, allTracks.size)
                },
                isOfflineBrowseMode = isOfflineBrowseMode,
                onToggleOfflineBrowse = onToggleOfflineBrowse
            )
        }

        // Source filter bar when both on-device and server libraries are active
        if (hasMultipleLibrarySources && onSelectLibrarySourceFilter != null) {
            item(key = "home_source_filter_bar") {
                com.example.ui.components.LibrarySourceFilterBar(
                    selectedFilter = librarySourceFilter,
                    onSelectFilter = onSelectLibrarySourceFilter,
                    visible = true
                )
            }
        }

        // Empty-state notice when the user enables Offline Mode with no offline-ready songs yet
        if (isOfflineBrowseMode && allTracks.isEmpty() && allAlbums.isEmpty() && allArtists.isEmpty()) {
            item(key = "home_offline_empty_state_card") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("home_offline_empty_state_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = ZuneSurfaceVariant
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.offline_mode_icon_cd_offline),
                            style = MaterialTheme.typography.titleSmall,
                            color = PlexGold,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.offline_mode_enabled_empty_toast),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .zuneTilt(scaleDown = 0.94f, onClick = onToggleOfflineBrowse)
                                .testTag("home_offline_empty_go_online_button"),
                            shape = RoundedCornerShape(10.dp),
                            color = ZuneSurfaceHighlight
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.offline_mode_icon_cd_online),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlexGold,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // Whisper-quiet Plex connect row ONLY when no server has ever been configured and no cached library exists
        if (!isRestoringSession &&
            !isOfflineBrowseMode &&
            !serverConfig.hasSavedSession &&
            allTracks.isEmpty() &&
            allAlbums.isEmpty() &&
            allArtists.isEmpty() &&
            cachedMetadataCount == 0
        ) {
            item(key = "home_subtle_connect_row") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onNavigateSection(PivotSection.SETTINGS) }
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .testTag("home_connect_server_button"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(PlexGold)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.home_connect_plex_subtle),
                            style = MaterialTheme.typography.labelLarge,
                            color = PlexGold,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = stringResource(R.string.home_connect_plex_subtle),
                        tint = ZuneTextTertiary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Clear empty-state notice when connected to a Plex server that has no Music libraries
        if (serverConfig.isConnected && !serverConfig.hasMusicLibraries && !isOfflineBrowseMode && allTracks.isEmpty() && allAlbums.isEmpty()) {
            item(key = "home_no_music_library_card") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("home_no_music_library_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = ZuneSurfaceVariant
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = "No Music library found on ${serverConfig.serverName.ifBlank { "your Plex server" }}",
                            style = MaterialTheme.typography.titleSmall,
                            color = PlexGold,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Only non-music libraries (such as Movies or TV Shows) are available on this server. Add or share a Music library in Plex, or switch servers in Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            modifier = Modifier
                                .zuneTilt(scaleDown = 0.94f, onClick = { onNavigateSection(PivotSection.SETTINGS) })
                                .testTag("home_no_music_open_settings_button"),
                            shape = RoundedCornerShape(10.dp),
                            color = ZuneSurfaceHighlight
                        ) {
                            Text(
                                text = "OPEN SETTINGS",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexGold,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }

        // Subtle Play-Compliant App Update Banner (dismissible per release tag)
        if (appUpdateState != null && appUpdateState.shouldShowHomeBanner) {
            item(key = "home_subtle_app_update_banner") {
                com.example.ui.components.SubtleAppUpdateBanner(
                    updateState = appUpdateState,
                    onOpenChangelog = onOpenAppUpdateChangelog,
                    onDismissBanner = onDismissAppUpdateBanner
                )
            }
        }

        // DuneAmp: Arrakis Field Deck & Ornithopter HUD Console Banner
        if (isDuneSkin) {
            item(key = "home_dune_arrakis_field_deck_hud") {
                DuneArrakisFieldDeckHudCard(
                    waterSealedTrackCount = cachedMetadataCount.coerceAtLeast(combinedRecentlyPlayed.size),
                    isOfflineBrowseMode = isOfflineBrowseMode,
                    selectedAtmosphere = selectedAtmosphere,
                    activeDjMode = activeDjMode,
                    onToggleOfflineBrowse = onToggleOfflineBrowse,
                    onSelectAtmosphere = onSelectAtmosphere,
                    onLaunchSandwalk = {
                        if (isGuestDjEnabled) {
                            onSelectDjMode?.invoke(com.example.model.DjMode.DJ_STRETCH)
                        }
                        val pool = allTracks.ifEmpty { combinedRecentlyPlayed }
                        if (pool.isNotEmpty()) {
                            onPlayTrack(pool.first(), pool.shuffled())
                        }
                    }
                )
            }
        }

        // Universal Zune Quickplay Search Bar
        item(key = "home_universal_search") {
            ZuneSearchBar(
                query = universalQuery,
                onQueryChange = { universalQuery = it },
                placeholder = if (isDuneSkin) {
                    "Scan Sietch archives: Fedaykin, albums, signals..."
                } else {
                    "Universal search: artists, albums, songs..."
                },
                testTag = "universal_search_field"
            )
        }

        if (universalQuery.isNotBlank()) {
            // Instant Universal Search Results (Zune Metro Grouped View)
            item(key = "universal_search_results") {
                UniversalSearchResultsSection(
                    query = universalQuery,
                    artists = matchedArtists,
                    albums = matchedAlbums,
                    tracks = matchedTracks,
                    onSelectArtist = onSelectArtist,
                    onSelectAlbum = onSelectAlbum,
                    onPlayTrack = onPlayTrack,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue
                )
            }
        } else {
            // Compact Home Quickplay DJ & Predictive Zero-Wait Command Deck
            if (allTracks.isNotEmpty() || effectiveQuickMixes.isNotEmpty() || smartPlaylists.isNotEmpty() || combinedRecentlyPlayed.isNotEmpty()) {
                item(key = "home_quickplay_command_deck") {
                    com.example.ui.components.HomeQuickplayCommandDeck(
                        predictiveState = predictiveCacheState,
                        activeDjMode = activeDjMode,
                        isGuestDjEnabled = isGuestDjEnabled,
                        onOpenPredictiveSheet = { showPredictiveSheet = true },
                        onToggleWarmAll = {
                            if (predictiveCacheState.isWarming) {
                                onCancelPredictiveWarming?.invoke()
                            } else {
                                onWarmAllTopMixes?.invoke()
                            }
                        },
                        onSelectDjMode = { mode -> onSelectDjMode?.invoke(mode) },
                        onLaunchSmartShuffle = {
                            val pool = allTracks.ifEmpty { combinedRecentlyPlayed }
                            if (pool.isNotEmpty()) {
                                val shuffled = pool.shuffled()
                                onPlayTrack(shuffled.first(), shuffled)
                            }
                        },
                        onOpenSonicAdventure = onOpenSonicAdventure
                    )
                }
            }

            // 0. Living "MADE FOR NOW" Auto-Updating Smart Playlists Carousel with Generative Art
            if (smartPlaylists.isNotEmpty() || isRefreshingSmartPlaylists) {
                item(key = "home_smart_playlists_carousel") {
                    com.example.ui.components.SmartPlaylistsCarousel(
                        bundles = smartPlaylists,
                        isRefreshing = isRefreshingSmartPlaylists,
                        skinMode = ZuneThemeColorController.activeSkinMode,
                        onOpenBundle = { activeSmartPlaylist = it },
                        onPlayBundle = { bundle ->
                            bundle.tracks.firstOrNull()?.let { first ->
                                onPlayTrack(first, bundle.tracks)
                            }
                        },
                        onRefreshBundles = onRefreshSmartPlaylists,
                        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp)
                    )
                }
            }

            // 1. Zune "RECENTLY PLAYED" Filmstrip (Plexamp + Local Spins)
            item(key = "home_recently_played") {
                val recentPlayedListState = rememberLazyListState()
                val recentPlayedOfflineState = rememberLazyListState()
                Column(modifier = Modifier.padding(top = 14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zuneParallaxLayer(depthFactor = 0.55f)
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = PlexGold,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "recently played",
                                style = MaterialTheme.typography.headlineMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Light,
                                letterSpacing = (-0.5).sp
                            )
                        }

                        if (combinedRecentlyPlayed.isNotEmpty()) {
                            Surface(
                                modifier = Modifier
                                    .zuneTilt(
                                        scaleDown = 0.93f,
                                        onClick = {
                                            onPlayTrack(combinedRecentlyPlayed.first(), combinedRecentlyPlayed)
                                        }
                                    )
                                    .testTag("play_recently_played_button"),
                                shape = RoundedCornerShape(10.dp),
                                color = ZuneSurfaceHighlight
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = PlexGold,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "RESUME FLOW",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexGold,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp
                                    )
                                }
                            }
                        }
                    }

                    if (combinedRecentlyPlayed.isNotEmpty()) {
                        Text(
                            text = "${combinedRecentlyPlayed.size} songs • ${effectiveRecentPlayedAlbums.size} albums",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOfflineBrowseMode) ZuneAmber else ZuneTextTertiary,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier
                                .zuneParallaxLayer(depthFactor = 0.65f)
                                .padding(horizontal = 20.dp, vertical = 2.dp)
                        )
                        LazyRow(
                            state = recentPlayedListState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .zuneHorizontalCarousel(
                                    state = recentPlayedListState,
                                    id = "home_recently_played_tracks"
                                )
                                .zuneParallaxLayer(depthFactor = 0.95f)
                                .testTag("recently_played_tracks_row")
                        ) {
                            items(
                                items = combinedRecentlyPlayed,
                                key = { "recent_played_${it.ratingKey.ifBlank { it.id }}" }
                            ) { trackMatch ->
                                ZuneTrackTile(
                                    track = trackMatch,
                                    badgeText = if (trackMatch.viewCount > 0) "${trackMatch.viewCount}×" else "CACHED",
                                    badgeColor = PlexGold,
                                    onClick = { onPlayTrack(trackMatch, combinedRecentlyPlayed) },
                                    onPlayNext = { onPlayNext(trackMatch) },
                                    onAddToQueue = { onAddToQueue(trackMatch) }
                                )
                            }
                        }

                        // Offline-Browsable Recently Played Albums & Artists strip
                        if (effectiveRecentPlayedAlbums.isNotEmpty() || effectiveRecentPlayedArtists.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "RECENT ALBUMS & ARTISTS",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextTertiary,
                                letterSpacing = 1.2.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .zuneParallaxLayer(depthFactor = 0.70f)
                                    .padding(horizontal = 20.dp, vertical = 4.dp)
                            )
                            LazyRow(
                                state = recentPlayedOfflineState,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .zuneHorizontalCarousel(
                                        state = recentPlayedOfflineState,
                                        id = "home_recently_played_offline"
                                    )
                                    .zuneParallaxLayer(depthFactor = 1.05f)
                                    .testTag("recently_played_offline_row")
                            ) {
                                items(
                                    items = effectiveRecentPlayedAlbums.take(10),
                                    key = { "cached_recent_alb_${it.id}" }
                                ) { alb ->
                                    Surface(
                                        modifier = Modifier
                                            .width(168.dp)
                                            .zuneTilt(scaleDown = 0.94f, onClick = { onSelectAlbum(alb) })
                                            .testTag("cached_recent_album_${alb.id}"),
                                        shape = RoundedCornerShape(12.dp),
                                        color = ZuneSurfaceVariant
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                com.example.ui.components.ZuneArtworkImage(
                                                    primaryUrl = alb.thumbUrl,
                                                    contentDescription = alb.title,
                                                    modifier = Modifier.matchParentSize(),
                                                    contentScale = ContentScale.Crop,
                                                    artworkType = com.example.ui.components.ZuneArtworkType.ALBUM,
                                                    ratingKey = alb.ratingKey.ifBlank { alb.id },
                                                    title = alb.title,
                                                    artistName = alb.artist,
                                                    albumTitle = alb.title
                                                ) {
                                                    Box(
                                                        modifier = Modifier.matchParentSize(),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Album,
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
                                                    text = alb.title,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = ZuneWhite,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${alb.artist} • ${alb.trackCount} trk",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = PlexGold,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }

                                items(
                                    items = effectiveRecentPlayedArtists.take(10),
                                    key = { "cached_recent_art_${it.id}" }
                                ) { art ->
                                    Surface(
                                        modifier = Modifier
                                            .width(156.dp)
                                            .zuneTilt(scaleDown = 0.94f, onClick = { onSelectArtist(art) })
                                            .testTag("cached_recent_artist_${art.id}"),
                                        shape = RoundedCornerShape(12.dp),
                                        color = ZuneSurfaceVariant
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(CircleShape)
                                                    .background(Brush.linearGradient(listOf(PlexGold, ZunePink))),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                com.example.ui.components.ZuneArtworkImage(
                                                    primaryUrl = art.thumbUrl,
                                                    contentDescription = art.name,
                                                    modifier = Modifier.matchParentSize(),
                                                    contentScale = ContentScale.Crop,
                                                    artworkType = com.example.ui.components.ZuneArtworkType.ARTIST,
                                                    ratingKey = art.ratingKey.ifBlank { art.id },
                                                    title = art.name,
                                                    artistName = art.name
                                                ) {
                                                    Box(
                                                        modifier = Modifier.matchParentSize(),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Person,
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
                                                    text = art.name,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = ZuneWhite,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${art.trackCount} cached songs",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZunePink,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.home_recently_played_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // 2. Zune "RECENTLY ADDED" Hub (New Albums & Fresh Tracks — shown once library has items)
            if (effectiveNewAlbums.isNotEmpty() || effectiveNewTracks.isNotEmpty()) {
                item(key = "home_recently_added") {
                val recentAddedAlbumsState = rememberLazyListState()
                val freshTracksState = rememberLazyListState()
                Column(modifier = Modifier.padding(top = 20.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zuneParallaxLayer(depthFactor = 0.60f)
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable { onNavigateSection(PivotSection.RECENTLY_ADDED) }
                                .testTag("navigate_recently_added_section")
                        ) {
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

                        if (effectiveNewTracks.isNotEmpty()) {
                            Surface(
                                modifier = Modifier
                                    .zuneTilt(
                                        scaleDown = 0.93f,
                                        onClick = {
                                            onPlayTrack(effectiveNewTracks.first(), effectiveNewTracks)
                                        }
                                    )
                                    .testTag("play_recently_added_button"),
                                shape = RoundedCornerShape(10.dp),
                                color = ZunePink.copy(alpha = 0.22f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = ZunePink,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "PLAY NEW",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZunePink,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp
                                    )
                                }
                            }
                        }
                    }

                    // Recently Added Albums Carousel
                    if (effectiveNewAlbums.isNotEmpty()) {
                        LazyRow(
                            state = recentAddedAlbumsState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .zuneHorizontalCarousel(
                                    state = recentAddedAlbumsState,
                                    id = "home_recently_added_albums"
                                )
                                .zuneParallaxLayer(depthFactor = 1.0f)
                                .testTag("recently_added_albums_row")
                        ) {
                            items(
                                items = effectiveNewAlbums,
                                key = { "recent_album_${it.id}" }
                            ) { album ->
                                ZuneRecentAlbumCard(
                                    album = album,
                                    onClick = { onSelectAlbum(album) }
                                )
                            }
                        }
                    }

                    // Freshly Added Tracks Quick Strip
                    if (effectiveNewTracks.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "FRESH TRACK IMPORTS",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            letterSpacing = 1.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .zuneParallaxLayer(depthFactor = 0.72f)
                                .padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                        LazyRow(
                            state = freshTracksState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .zuneHorizontalCarousel(
                                    state = freshTracksState,
                                    id = "home_fresh_track_imports"
                                )
                                .zuneParallaxLayer(depthFactor = 1.12f)
                                .testTag("fresh_track_imports_row")
                        ) {
                            items(
                                items = effectiveNewTracks.take(15),
                                key = { "recent_added_trk_${it.ratingKey.ifBlank { it.id }}" }
                            ) { trk ->
                                ZuneTrackTile(
                                    track = trk,
                                    badgeText = "NEW",
                                    badgeColor = ZunePink,
                                    onClick = { onPlayTrack(trk, effectiveNewTracks) },
                                    onPlayNext = { onPlayNext(trk) },
                                    onAddToQueue = { onAddToQueue(trk) }
                                )
                            }
                        }
                    }
                }
            }
            }

            // 3. Radio Stations (Instant Plexamp-Style Radio Mixes)
            item(key = "home_sonic_mixes") {
                val sonicMixesListState = rememberLazyListState()
                Column(modifier = Modifier.padding(top = 20.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zuneParallaxLayer(depthFactor = 0.65f)
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.radio_stations_section_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = stringResource(R.string.radio_stations_section_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZunePink,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }

                    if (effectiveQuickMixes.isNotEmpty()) {
                        LazyRow(
                            state = sonicMixesListState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .zuneHorizontalCarousel(
                                    state = sonicMixesListState,
                                    id = "home_sonic_mixes_row"
                                )
                                .zuneParallaxLayer(depthFactor = 1.08f)
                                .testTag("sonic_mixes_row")
                        ) {
                            items(effectiveQuickMixes, key = { it.id }) { mix ->
                                QuickMixCard(
                                    mix = mix,
                                    readiness = predictiveCacheState.readinessByMixId[mix.id],
                                    onWarmMix = onWarmRadioMix?.let { callback -> { callback(mix) } },
                                    onPlay = {
                                        if (onPlayRadioMix != null) {
                                            onPlayRadioMix(mix)
                                        } else if (mix.tracks.isNotEmpty()) {
                                            onPlayTrack(mix.tracks.first(), mix.tracks)
                                        }
                                    }
                                )
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.radio_stations_empty_message),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // 4. Zune "PINS" Hub Section
            item(key = "home_pins") {
                Column(modifier = Modifier.padding(top = 20.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = null,
                                tint = ZunePink,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "pins",
                                style = MaterialTheme.typography.headlineMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Light,
                                letterSpacing = (-0.5).sp
                            )
                        }

                        Text(
                            text = "${pinnedItems.size} PINNED TILES",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            letterSpacing = 1.sp
                        )
                    }

                    if (pinnedItems.isNotEmpty()) {
                        val chunked = pinnedItems.chunked(2)
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            chunked.forEach { rowPins ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowPins.forEach { pin ->
                                        ZunePinTile(
                                            pin = pin,
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                when (pin.itemType) {
                                                    "ALBUM" -> {
                                                        val rawId = pin.itemId.removePrefix("album:")
                                                        val match = allAlbums.firstOrNull { it.id == rawId }
                                                        if (match != null) {
                                                            onSelectAlbum(match)
                                                        } else {
                                                            val trks = allTracks.filter { it.album.contains(pin.title, true) }
                                                            if (trks.isNotEmpty()) onPlayTrack(trks.first(), trks)
                                                        }
                                                    }
                                                    "ARTIST" -> {
                                                        val rawId = pin.itemId.removePrefix("artist:")
                                                        val match = allArtists.firstOrNull { it.id == rawId }
                                                        if (match != null) {
                                                            onSelectArtist(match)
                                                        } else {
                                                            val trks = allTracks.filter { it.artist.contains(pin.title, true) }
                                                            if (trks.isNotEmpty()) onPlayTrack(trks.first(), trks)
                                                        }
                                                    }
                                                    "MIX" -> {
                                                        val rawId = pin.itemId.removePrefix("mix:")
                                                        val match = effectiveQuickMixes.firstOrNull { it.id == rawId } ?: effectiveQuickMixes.firstOrNull()
                                                        if (match != null) {
                                                            if (onPlayRadioMix != null) {
                                                                onPlayRadioMix(match)
                                                            } else if (match.tracks.isNotEmpty()) {
                                                                onPlayTrack(match.tracks.first(), match.tracks)
                                                            }
                                                        }
                                                    }
                                                    "PLAYLIST" -> {
                                                        onNavigateSection(PivotSection.PLAYLISTS)
                                                    }
                                                    else -> {
                                                        if (allTracks.isNotEmpty()) onPlayTrack(allTracks.first(), allTracks)
                                                    }
                                                }
                                            },
                                            onUnpin = { onUnpin(pin.itemId) }
                                        )
                                    }
                                    if (rowPins.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.home_pins_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Zune Panoramic Navigation & Playback Controls
            item(key = "home_quick_actions") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                if (allTracks.isNotEmpty()) {
                                    val shuffled = allTracks.shuffled()
                                    onPlayTrack(shuffled.first(), shuffled)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("shuffle_all_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = ZunePink),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = "Shuffle",
                                tint = ZuneWhite,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("shuffle all", color = ZuneWhite, fontWeight = FontWeight.Bold)
                        }

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .zuneTilt(
                                    scaleDown = 0.94f,
                                    onClick = { onNavigateSection(PivotSection.SONGS) }
                                )
                                .testTag("browse_songs_button"),
                            shape = RoundedCornerShape(12.dp),
                            color = ZuneSurfaceVariant
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "${allTracks.size} songs",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "swipe →",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZunePink,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }

    val openedSmartBundle = activeSmartPlaylist
    if (openedSmartBundle != null) {
        val freshVersion = smartPlaylists.firstOrNull { it.id == openedSmartBundle.id } ?: openedSmartBundle
        com.example.ui.components.SmartPlaylistDetailDialog(
            bundle = freshVersion,
            skinMode = ZuneThemeColorController.activeSkinMode,
            onDismiss = { activeSmartPlaylist = null },
            onPlayTrack = onPlayTrack,
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onSaveAsPlaylist = {
                onSaveSmartPlaylist(it)
            },
            onRefresh = onRefreshSmartPlaylists
        )
    }

    if (showPredictiveSheet) {
        com.example.ui.components.PredictiveCacheControlSheet(
            predictiveState = predictiveCacheState,
            queueRunway = queueRunway,
            radioMixes = effectiveQuickMixes,
            playbackSettings = playbackSettings,
            onDismiss = { showPredictiveSheet = false },
            onUpdateSettings = { updated -> onUpdatePlaybackSettings?.invoke(updated) },
            onWarmAllTopMixes = { onWarmAllTopMixes?.invoke() },
            onCancelWarming = { onCancelPredictiveWarming?.invoke() },
            onWarmMix = { mix -> onWarmRadioMix?.invoke(mix) },
            onPrefetchQueueLyrics = { onPrefetchQueueLyrics?.invoke() },
            onJumpToQueueIndex = { index ->
                onJumpToQueueIndex?.invoke(index)
                showPredictiveSheet = false
            }
        )
    }
}

@Composable
private fun UniversalSearchResultsSection(
    query: String,
    artists: List<Artist>,
    albums: List<Album>,
    tracks: List<Track>,
    onSelectArtist: (Artist) -> Unit,
    onSelectAlbum: (Album) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit = {},
    onAddToQueue: (Track) -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "SEARCH RESULTS FOR \"${query.uppercase()}\"",
            style = MaterialTheme.typography.labelSmall,
            color = PlexGold,
            letterSpacing = 1.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp)
        )

        if (artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(12.dp),
                color = ZuneSurfaceVariant
            ) {
                Text(
                    text = "No matching artists, albums, or tracks found for \"$query\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZuneTextSecondary,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }

        // Matching Artists
        if (artists.isNotEmpty()) {
            val searchArtistsState = rememberLazyListState()
            Column {
                Text(
                    text = "artists (${artists.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Light,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
                LazyRow(
                    state = searchArtistsState,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.zuneHorizontalCarousel(
                        state = searchArtistsState,
                        id = "home_search_artists_row"
                    )
                ) {
                    items(artists, key = { "search_art_${it.id}" }) { artist ->
                        Surface(
                            modifier = Modifier
                                .width(150.dp)
                                .zuneTilt(scaleDown = 0.94f, onClick = { onSelectArtist(artist) }),
                            shape = RoundedCornerShape(12.dp),
                            color = ZuneSurfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    com.example.ui.components.ZuneArtworkImage(
                                        primaryUrl = artist.thumbUrl,
                                        contentDescription = artist.name,
                                        modifier = Modifier.matchParentSize(),
                                        contentScale = ContentScale.Crop,
                                        artworkType = com.example.ui.components.ZuneArtworkType.ARTIST,
                                        ratingKey = artist.ratingKey.ifBlank { artist.id },
                                        title = artist.name,
                                        artistName = artist.name
                                    ) {
                                        Box(
                                            modifier = Modifier.matchParentSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = artist.name.take(1).uppercase(),
                                                color = ZuneWhite,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = artist.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${artist.albumCount} albums",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZunePink
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Matching Albums
        if (albums.isNotEmpty()) {
            val searchAlbumsState = rememberLazyListState()
            Column {
                Text(
                    text = "albums (${albums.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Light,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
                LazyRow(
                    state = searchAlbumsState,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.zuneHorizontalCarousel(
                        state = searchAlbumsState,
                        id = "home_search_albums_row"
                    )
                ) {
                    items(albums, key = { "search_alb_${it.id}" }) { album ->
                        ZuneRecentAlbumCard(
                            album = album,
                            onClick = { onSelectAlbum(album) }
                        )
                    }
                }
            }
        }

        // Matching Tracks
        if (tracks.isNotEmpty()) {
            Column {
                Text(
                    text = "songs (${tracks.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Light,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
                tracks.forEach { track ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zuneTilt(scaleDown = 0.97f, onClick = { onPlayTrack(track, tracks) })
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(ZuneSurfaceVariant),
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
                                        tint = ZunePink
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Medium,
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
                        Text(
                            text = formatTime(track.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary
                        )
                        com.example.ui.components.TrackQueueActionMenuButton(
                            track = track,
                            onPlayNext = onPlayNext,
                            onAddToQueue = onAddToQueue,
                            buttonSize = 36.dp,
                            testTagPrefix = "search_track_queue_menu"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZuneTrackTile(
    track: Track,
    badgeText: String,
    badgeColor: Color,
    onClick: () -> Unit,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .width(122.dp)
            .zuneTilt(scaleDown = 0.94f, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(122.dp)
                .clip(RoundedCornerShape(10.dp))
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
                    modifier = Modifier
                        .matchParentSize()
                        .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = track.title.take(1).uppercase(),
                        color = ZuneWhite,
                        fontWeight = FontWeight.Bold,
                        fontSize = 28.sp
                    )
                }
            }

            Surface(
                color = ZuneDarkBackground.copy(alpha = 0.8f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }

            if (onPlayNext != null && onAddToQueue != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(ZuneDarkBackground.copy(alpha = 0.72f))
                ) {
                    com.example.ui.components.TrackQueueActionMenuButton(
                        track = track,
                        onPlayNext = { onPlayNext() },
                        onAddToQueue = { onAddToQueue() },
                        iconTint = ZuneWhite,
                        buttonSize = 30.dp,
                        testTagPrefix = "home_tile_queue_menu"
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = track.title,
            style = MaterialTheme.typography.titleSmall,
            color = ZuneWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.artist,
            style = MaterialTheme.typography.bodySmall,
            color = ZuneTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun ZuneRecentAlbumCard(
    album: Album,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(136.dp)
            .zuneTilt(scaleDown = 0.94f, onClick = onClick)
            .testTag("recent_album_${album.id}")
    ) {
        Box(
            modifier = Modifier
                .size(136.dp)
                .clip(RoundedCornerShape(12.dp))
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
                        fontWeight = FontWeight.Bold,
                        fontSize = 30.sp
                    )
                }
            }

            Surface(
                color = ZuneDarkBackground.copy(alpha = 0.82f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
            ) {
                Text(
                    text = if (album.year > 0) album.year.toString() else "NEW",
                    style = MaterialTheme.typography.labelSmall,
                    color = ZunePink,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.titleSmall,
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
            fontSize = 11.sp
        )
    }
}

@Composable
fun ZunePinTile(
    pin: PinnedItemEntity,
    onClick: () -> Unit,
    onUnpin: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .height(115.dp)
            .zuneTilt(scaleDown = 0.95f, onClick = onClick)
            .testTag("pin_tile_${pin.itemId}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = ZuneSurfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    if (pin.thumbUrl.isNotEmpty()) {
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                        )
                    } else {
                        Brush.linearGradient(
                            listOf(Color(pin.colorHex), Color(pin.colorHex).copy(alpha = 0.45f), ZuneSurfaceVariant)
                        )
                    }
                )
        ) {
            val pinArtType = when (pin.itemType.uppercase()) {
                "ARTIST" -> com.example.ui.components.ZuneArtworkType.ARTIST
                "ALBUM" -> com.example.ui.components.ZuneArtworkType.ALBUM
                else -> com.example.ui.components.ZuneArtworkType.TRACK
            }
            com.example.ui.components.ZuneArtworkImage(
                primaryUrl = pin.thumbUrl,
                contentDescription = pin.title,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                artworkType = pinArtType,
                ratingKey = pin.itemId.substringAfter(":", pin.itemId),
                title = pin.title,
                artistName = if (pinArtType == com.example.ui.components.ZuneArtworkType.ARTIST) pin.title else pin.subtitle,
                albumTitle = if (pinArtType == com.example.ui.components.ZuneArtworkType.ALBUM) pin.title else ""
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xCC000000))
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = when (pin.itemType) {
                                "ALBUM" -> Icons.Default.Album
                                "ARTIST" -> Icons.Default.Person
                                "MIX" -> Icons.Default.Radio
                                else -> Icons.Default.PlaylistPlay
                            },
                            contentDescription = null,
                            tint = PlexGold,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = pin.itemType,
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexGold,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(ZuneWhite.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play Pin",
                            tint = ZuneWhite,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Column {
                    Text(
                        text = pin.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = pin.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneWhite.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun SubtleServerConnectionIndicator(
    config: PlexServerConfig,
    cachedMetadataCount: Int = 0,
    isOfflineBrowseMode: Boolean = false,
    onToggleOfflineBrowse: () -> Unit = {}
) {
    // Only display a whisper-quiet Zune status line when connected, saved offline, or browsing cache;
    // never show a "connect to plex" banner on the Music tab.
    if (!config.hasSavedSession && !isOfflineBrowseMode && cachedMetadataCount == 0) {
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .testTag("music_subtle_server_indicator"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f, fill = false)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isOfflineBrowseMode -> ZuneAmber.copy(alpha = 0.85f)
                            config.isConnected && !config.hasMusicLibraries -> PlexGold.copy(alpha = 0.9f)
                            config.isConnected -> ZuneGreen.copy(alpha = 0.85f)
                            config.hasSavedSession -> ZuneAmber.copy(alpha = 0.85f)
                            else -> ZuneTextTertiary.copy(alpha = 0.6f)
                        }
                    )
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = when {
                    isOfflineBrowseMode -> {
                        "offline mode • $cachedMetadataCount offline-ready songs"
                    }
                    config.isConnected && !config.hasMusicLibraries -> {
                        val serverLabel = config.serverName.ifBlank { "plex" }.lowercase()
                        "connected • $serverLabel • no music library"
                    }
                    config.isConnected -> {
                        val serverLabel = config.serverName.ifBlank { "plex" }.lowercase()
                        val libLabel = config.selectedSectionNames.takeIf { it.isNotBlank() }?.let { " • ${it.lowercase()}" }.orEmpty()
                        "connected • $serverLabel$libLabel"
                    }
                    config.hasSavedSession -> {
                        val serverLabel = config.serverName.ifBlank { "plex" }.lowercase()
                        "cached • $serverLabel • $cachedMetadataCount songs"
                    }
                    else -> "cached • $cachedMetadataCount songs"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isOfflineBrowseMode) ZuneAmber else ZuneTextTertiary,
                fontSize = 10.sp,
                letterSpacing = 0.6.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DuneArrakisFieldDeckHudCard(
    waterSealedTrackCount: Int,
    isOfflineBrowseMode: Boolean,
    selectedAtmosphere: AtmosphereType,
    activeDjMode: com.example.model.DjMode,
    onToggleOfflineBrowse: () -> Unit,
    onSelectAtmosphere: ((AtmosphereType) -> Unit)?,
    onLaunchSandwalk: () -> Unit
) {
    val hudShape = CutCornerShape(topStart = 18.dp, bottomEnd = 18.dp, topEnd = 4.dp, bottomStart = 4.dp)
    val duneAtmospheres = remember {
        AtmosphereType.entriesForSkin(AppSkinMode.DUNE_ARRAKIS)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(hudShape)
            .border(
                width = 1.2.dp,
                brush = Brush.horizontalGradient(
                    listOf(DuneSpiceOrange, DunePoisonBlue, DuneErgSandstone)
                ),
                shape = hudShape
            )
            .testTag("dune_arrakis_field_deck_hud_card"),
        shape = hudShape,
        color = Color(0xFF1A0D06)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            DuneSpiceOrange.copy(alpha = 0.20f),
                            Color(0xFF160B05),
                            DunePoisonBlue.copy(alpha = 0.14f)
                        )
                    )
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(DunePoisonBlue, CutCornerShape(2.dp))
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "ARRAKIS FIELD DECK // ORNITHOPTER HUD",
                        fontFamily = DuneTelemetryFontFamily,
                        color = DunePoisonBlue,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.3.sp
                    )
                }

                Surface(
                    shape = CutCornerShape(6.dp),
                    color = DunePoisonBlue.copy(alpha = if (isOfflineBrowseMode) 0.25f else 0.12f),
                    modifier = Modifier
                        .border(1.dp, DunePoisonBlue.copy(alpha = 0.65f), CutCornerShape(6.dp))
                        .clickable { onToggleOfflineBrowse() }
                ) {
                    Text(
                        text = "WATER SEALED: $waterSealedTrackCount",
                        fontFamily = DuneTelemetryFontFamily,
                        color = DunePoisonBlue,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SIETCH TABR ACOUSTIC TRANSCEIVER",
                        fontFamily = DuneFontFamily,
                        color = ZuneWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        text = "Spice Mélange resonance locked • Non-rhythmic Sandwalk ready",
                        fontFamily = DuneTelemetryFontFamily,
                        color = DuneErgSandstone,
                        fontSize = 10.sp
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                val sandwalkShape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp, topEnd = 2.dp, bottomStart = 2.dp)
                Surface(
                    shape = sandwalkShape,
                    color = DuneSpiceOrange,
                    modifier = Modifier
                        .border(1.dp, DunePoisonBlue, sandwalkShape)
                        .clickable { onLaunchSandwalk() }
                        .testTag("dune_launch_sandwalk_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = "Launch Sandwalk Cadence",
                            tint = ZuneWhite,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (activeDjMode != com.example.model.DjMode.OFF) {
                                activeDjMode.displayShortLabel(AppSkinMode.DUNE_ARRAKIS)
                            } else {
                                "SANDWALK"
                            },
                            fontFamily = DuneTelemetryFontFamily,
                            color = ZuneWhite,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                }
            }

            if (onSelectAtmosphere != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "3D BINAURAL ARRAKIS SOUNDSCAPES (TAP TO ENGAGE):",
                    fontFamily = DuneTelemetryFontFamily,
                    color = DuneErgSandstone.copy(alpha = 0.85f),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp
                )
                Spacer(modifier = Modifier.height(5.dp))
                val duneAtmospheresState = rememberLazyListState()
                LazyRow(
                    state = duneAtmospheresState,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .zuneHorizontalCarousel(
                            state = duneAtmospheresState,
                            id = "home_dune_atmospheres_row"
                        )
                ) {
                    items(
                        items = duneAtmospheres,
                        key = { "dune_home_atm_${it.name}" }
                    ) { atm ->
                        val isSelected = selectedAtmosphere == atm
                        val chipShape = CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp, topEnd = 2.dp, bottomStart = 2.dp)
                        Surface(
                            shape = chipShape,
                            color = if (isSelected) DunePoisonBlue.copy(alpha = 0.22f) else Color(0xFF231309),
                            modifier = Modifier
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) DunePoisonBlue else DuneSpiceOrange.copy(alpha = 0.45f),
                                    shape = chipShape
                                )
                                .clickable {
                                    onSelectAtmosphere(if (isSelected) AtmosphereType.NONE else atm)
                                }
                                .testTag("dune_home_atmosphere_chip_${atm.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${atm.iconEmoji} ${atm.tag.uppercase()}",
                                    fontFamily = DuneTelemetryFontFamily,
                                    color = if (isSelected) DunePoisonBlue else DuneErgSandstone,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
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
fun QuickMixCard(
    mix: QuickMix,
    onPlay: () -> Unit,
    readiness: com.example.model.MixCacheReadiness? = null,
    onWarmMix: (() -> Unit)? = null
) {
    val isDuneSkin = ZuneThemeColorController.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    val cardShape = if (isDuneSkin) {
        CutCornerShape(topStart = 18.dp, bottomEnd = 18.dp, topEnd = 4.dp, bottomStart = 4.dp)
    } else {
        RoundedCornerShape(16.dp)
    }
    val accentInstant = if (isDuneSkin) DunePoisonBlue else ZuneCyan
    Card(
        modifier = Modifier
            .width(220.dp)
            .height(145.dp)
            .then(
                if (isDuneSkin) {
                    Modifier.border(
                        width = 1.dp,
                        brush = Brush.horizontalGradient(listOf(DuneSpiceOrange, DunePoisonBlue)),
                        shape = cardShape
                    )
                } else {
                    Modifier
                }
            )
            .zuneTilt(scaleDown = 0.95f, onClick = onPlay)
            .testTag("quick_mix_${mix.id}"),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = ZuneSurfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = if (isDuneSkin) {
                            listOf(
                                DuneSpiceOrange.copy(alpha = 0.85f),
                                Color(0xFF281308),
                                Color(0xFF140A05)
                            )
                        } else {
                            listOf(
                                Color(mix.colorPrimary).copy(alpha = 0.85f),
                                Color(mix.colorSecondary).copy(alpha = 0.5f),
                                ZuneSurfaceVariant
                            )
                        }
                    )
                )
                .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 14.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = 4.dp, end = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (isDuneSkin) "SPICE MELANGE FLOW" else stringResource(R.string.radio_stations_card_badge),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = if (isDuneSkin) DuneTelemetryFontFamily else null,
                            color = if (isDuneSkin) DunePoisonBlue else ZuneWhite.copy(alpha = 0.8f),
                            letterSpacing = 1.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (readiness != null && (readiness.isWarming || readiness.allLocal || readiness.leadTrackReady)) {
                            val badgeLabel = when {
                                readiness.isWarming -> stringResource(R.string.radio_station_warming_badge)
                                readiness.allLocal -> stringResource(R.string.radio_station_local_badge)
                                else -> stringResource(R.string.radio_station_ready_badge, readiness.readyCount)
                            }
                            val badgeColor = when {
                                readiness.isWarming -> PlexGold
                                readiness.allLocal -> ZuneGreen
                                else -> accentInstant
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ZuneDarkBackground.copy(alpha = 0.55f),
                                modifier = Modifier.testTag("quick_mix_ready_badge_${mix.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (readiness.allLocal) Icons.Default.CheckCircle else Icons.Default.Bolt,
                                        contentDescription = null,
                                        tint = badgeColor,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = badgeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = badgeColor,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.6.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onWarmMix != null && readiness?.allLocal != true) {
                            IconButton(
                                onClick = onWarmMix,
                                modifier = Modifier.testTag("quick_mix_warm_${mix.id}")
                            ) {
                                if (readiness?.isWarming == true) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = PlexGold
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (readiness?.leadTrackReady == true && (readiness.readyCount >= 3)) {
                                            Icons.Default.CheckCircle
                                        } else {
                                            Icons.Default.Bolt
                                        },
                                        contentDescription = stringResource(R.string.radio_station_warm_cd, mix.title),
                                        tint = if (readiness?.leadTrackReady == true) accentInstant else ZuneWhite.copy(alpha = 0.85f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        val playIconShape = if (isDuneSkin) CutCornerShape(8.dp) else CircleShape
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(playIconShape)
                                .background(
                                    if (isDuneSkin) DunePoisonBlue.copy(alpha = 0.25f) else ZuneWhite.copy(alpha = 0.25f)
                                )
                                .then(
                                    if (isDuneSkin) {
                                        Modifier.border(1.dp, DunePoisonBlue, playIconShape)
                                    } else {
                                        Modifier
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = stringResource(R.string.radio_stations_play_cd),
                                tint = if (isDuneSkin) DunePoisonBlue else ZuneWhite,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Column {
                    Text(
                        text = mix.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = if (isDuneSkin) DuneFontFamily else null,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = mix.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isDuneSkin) DuneErgSandstone else ZuneWhite.copy(alpha = 0.75f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 11.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }
    }
}
