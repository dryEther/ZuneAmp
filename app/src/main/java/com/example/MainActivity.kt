package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.PivotSection
import com.example.model.PlaybackSettings
import com.example.model.Track
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import android.os.Build
import androidx.compose.runtime.mutableFloatStateOf
import com.example.ui.animation.ZuneLaunchIntroOverlay
import com.example.ui.animation.ZuneScreenDestination
import com.example.ui.animation.resolveZuneScreenDestination
import com.example.ui.animation.zuneScreenNavigationTransition
import com.example.ui.components.AtmosphereVisualOverlay
import com.example.ui.components.PlaybackSettingsSheet
import com.example.ui.components.ZuneMiniPlayer
import com.example.ui.components.ZuneSwipeablePivot
import com.example.ui.screens.AlbumDetailScreen
import com.example.ui.screens.AlbumsScreen
import com.example.ui.screens.ArtistDetailScreen
import com.example.ui.screens.ArtistsScreen
import com.example.ui.screens.MusicHomeScreen
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.screens.PlaylistsScreen
import com.example.ui.screens.PlexServerScreen
import com.example.ui.screens.RecentlyAddedScreen
import com.example.ui.screens.SongsScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.ZuneDarkBackground
import com.example.viewmodel.ZuneViewModel

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import java.util.WeakHashMap

/**
 * Hardware-accelerated composition strategy configuration for the root Compose UI host.
 */
enum class ComposeUiCompositionStrategy {
    Default,
    Optimized
}

private val activityCompositionStrategies = WeakHashMap<ComponentActivity, ComposeUiCompositionStrategy>()

/**
 * Configures the [ComponentActivity] window and underlying [AbstractComposeView] hierarchy
 * for hardware-accelerated GPU rendering and lifecycle-tied composition disposal.
 */
fun ComponentActivity.setComposeUiCompositionStrategy(strategy: ComposeUiCompositionStrategy) {
    activityCompositionStrategies[this] = strategy
    if (strategy == ComposeUiCompositionStrategy.Optimized) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        window?.decorView?.let { decor ->
            decor.setLayerType(View.LAYER_TYPE_NONE, null)
            applyOptimizedCompositionStrategyRecursively(decor)
        }
    }
}

fun ComponentActivity.getComposeUiCompositionStrategy(): ComposeUiCompositionStrategy {
    return activityCompositionStrategies[this] ?: ComposeUiCompositionStrategy.Default
}

private fun applyOptimizedCompositionStrategyRecursively(view: View) {
    if (view is AbstractComposeView) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setLayerType(View.LAYER_TYPE_NONE, null)
    }
    if (view is ViewGroup) {
        view.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) {
                if (child != null) {
                    applyOptimizedCompositionStrategyRecursively(child)
                }
            }

            override fun onChildViewRemoved(parent: View?, child: View?) {}
        })
        for (i in 0 until view.childCount) {
            applyOptimizedCompositionStrategyRecursively(view.getChildAt(i))
        }
    }
}

class MainActivity : ComponentActivity() {
    companion object {
        @Volatile
        private var hasPlayedLaunchIntro: Boolean = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                splashScreen.setOnExitAnimationListener { splashView ->
                    splashView.remove()
                }
            } catch (_: Exception) {}
        }
        setComposeUiCompositionStrategy(ComposeUiCompositionStrategy.Optimized)
        enableEdgeToEdge()
        val shouldPlayIntro = !hasPlayedLaunchIntro
        setContent {
            MyApplicationTheme {
                ZuneApp(
                    showLaunchIntro = shouldPlayIntro,
                    onLaunchIntroFinished = { hasPlayedLaunchIntro = true }
                )
            }
        }
        window?.decorView?.let { applyOptimizedCompositionStrategyRecursively(it) }
    }
}

private data class RootPlaybackSummary(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val isTransitioning: Boolean = false,
    val crossfadeProgress: Float = 0f,
    val transitionVariant: com.example.model.AtmosphereTransitionVariant = com.example.model.AtmosphereTransitionVariant.NONE,
    val transitionVariationNonce: Int = 0
)

@Composable
fun ZuneApp(
    viewModel: ZuneViewModel = viewModel(),
    showLaunchIntro: Boolean = false,
    onLaunchIntroFinished: () -> Unit = {}
) {
    val rootPlaybackFlow = remember(viewModel) {
        viewModel.playbackState
            .map {
                RootPlaybackSummary(
                    currentTrack = it.currentTrack,
                    isPlaying = it.isPlaying,
                    isTransitioning = it.isTransitioning,
                    crossfadeProgress = if (it.isTransitioning) (it.crossfadeProgress * 10f).toInt() / 10f else 0f,
                    transitionVariant = it.transitionVariant,
                    transitionVariationNonce = it.transitionVariationNonce
                )
            }
            .distinctUntilChanged()
    }
    val rootPlayback by rootPlaybackFlow.collectAsStateWithLifecycle(
        initialValue = RootPlaybackSummary(
            currentTrack = viewModel.playbackState.value.currentTrack,
            isPlaying = viewModel.playbackState.value.isPlaying,
            isTransitioning = viewModel.playbackState.value.isTransitioning,
            crossfadeProgress = viewModel.playbackState.value.crossfadeProgress,
            transitionVariant = viewModel.playbackState.value.transitionVariant,
            transitionVariationNonce = viewModel.playbackState.value.transitionVariationNonce
        )
    )
    val currentSection by viewModel.currentSection.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val activeAccount by viewModel.activeAccount.collectAsStateWithLifecycle()
    val serverConfig by viewModel.serverConfig.collectAsStateWithLifecycle()
    val artists by viewModel.artists.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val wholeLibraryIndex by viewModel.wholeLibraryIndex.collectAsStateWithLifecycle()
    val recentlyAddedAlbums by viewModel.recentlyAddedAlbums.collectAsStateWithLifecycle()
    val recentlyAddedTracks by viewModel.recentlyAddedTracks.collectAsStateWithLifecycle()
    val recentlyPlayedTracks by viewModel.recentlyPlayedTracks.collectAsStateWithLifecycle()
    val quickMixes by viewModel.quickMixes.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val libraryDistributionDigest by viewModel.libraryDistributionDigest.collectAsStateWithLifecycle()
    val lastGeneratedAiPlaylist by viewModel.lastGeneratedAiPlaylist.collectAsStateWithLifecycle()
    val isGeneratingAiPlaylist by viewModel.isGeneratingAiPlaylist.collectAsStateWithLifecycle()
    val isTestingAiProvider by viewModel.isTestingAiProvider.collectAsStateWithLifecycle()
    val aiProviderTestStatus by viewModel.aiProviderTestStatus.collectAsStateWithLifecycle()
    val favoriteTracks by viewModel.favoriteTracksFlow.collectAsStateWithLifecycle()
    val playHistory by viewModel.playHistoryFlow.collectAsStateWithLifecycle()
    val pinnedItems by viewModel.pinnedItemsFlow.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedArtist by viewModel.selectedArtist.collectAsStateWithLifecycle()
    val selectedAlbum by viewModel.selectedAlbum.collectAsStateWithLifecycle()
    val isNowPlayingExpanded by viewModel.isNowPlayingExpanded.collectAsStateWithLifecycle()
    val isConnecting by viewModel.isConnecting.collectAsStateWithLifecycle()
    val isIndexing by viewModel.isIndexing.collectAsStateWithLifecycle()
    val indexedCount by viewModel.indexedCount.collectAsStateWithLifecycle()
    val estimatedTotalTracks by viewModel.estimatedTotalTracks.collectAsStateWithLifecycle()
    val hasMoreTracks by viewModel.hasMoreTracks.collectAsStateWithLifecycle()
    val isLoadingDelta by viewModel.isLoadingDelta.collectAsStateWithLifecycle()
    val connectionStatusMessage by viewModel.connectionStatusMessage.collectAsStateWithLifecycle()
    val plexPinCode by viewModel.plexPinCode.collectAsStateWithLifecycle()
    val availableMusicSections by viewModel.availableMusicSections.collectAsStateWithLifecycle()
    val playbackSettings by viewModel.playbackSettings.collectAsStateWithLifecycle()
    val mediaSessionSnapshot by viewModel.mediaSessionSnapshot.collectAsStateWithLifecycle()
    val usbDacSnapshot by viewModel.usbDacSnapshot.collectAsStateWithLifecycle()
    val atmosphereSnapshot by viewModel.atmosphereSnapshot.collectAsStateWithLifecycle()
    val cachedMetadataCount by viewModel.cachedMetadataCount.collectAsStateWithLifecycle()
    val isOfflineBrowseMode by viewModel.isOfflineBrowseMode.collectAsStateWithLifecycle()
    val cachedRecentlyPlayedAlbums by viewModel.cachedRecentlyPlayedAlbums.collectAsStateWithLifecycle()
    val cachedRecentlyPlayedArtists by viewModel.cachedRecentlyPlayedArtists.collectAsStateWithLifecycle()
    val currentArtistBackdropUrl by viewModel.currentArtistBackdropUrl.collectAsStateWithLifecycle()
    val storageMetrics by viewModel.storageMetrics.collectAsStateWithLifecycle()
    val downloadedTracks by viewModel.downloadedTracks.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val isPrefetchingLyrics by viewModel.isPrefetchingLyrics.collectAsStateWithLifecycle()
    val lyricsPrefetchStatusMessage by viewModel.lyricsPrefetchStatusMessage.collectAsStateWithLifecycle()
    val isRefreshingPage by viewModel.isRefreshingPage.collectAsStateWithLifecycle()
    val requestedSettingsCategory by viewModel.requestedSettingsCategory.collectAsStateWithLifecycle()
    val customizationPacksSnapshot by viewModel.customizationPacksSnapshot.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    var showPlaybackSettings by remember { mutableStateOf(false) }

    val pagerState = rememberPagerState(
        initialPage = PivotSection.entries.indexOf(currentSection).coerceAtLeast(0),
        pageCount = { PivotSection.entries.size }
    )

    // Synchronize programmatic section changes with the swipeable pager using Zune momentum spring
    LaunchedEffect(currentSection) {
        val targetIndex = PivotSection.entries.indexOf(currentSection)
        if (
            targetIndex >= 0 &&
            targetIndex != pagerState.settledPage &&
            targetIndex != pagerState.currentPage &&
            !pagerState.isScrollInProgress &&
            kotlin.math.abs(pagerState.currentPageOffsetFraction) < 0.001f
        ) {
            pagerState.animateScrollToPage(
                page = targetIndex,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    // Synchronize and validate server connection on app resume (Plexamp instant start experience)
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Synchronize Zune dynamic theme accent color with the currently displayed album, artist, or track artwork
    val activeArtworkThemeTarget = remember(
        isNowPlayingExpanded,
        selectedAlbum,
        selectedArtist,
        rootPlayback.currentTrack,
        currentArtistBackdropUrl,
        currentSection,
        recentlyAddedAlbums,
        albums,
        artists
    ) {
        val currentTrack = rootPlayback.currentTrack
        val selectedAlb = selectedAlbum
        val selectedArt = selectedArtist
        when {
            isNowPlayingExpanded && currentTrack != null -> {
                val key = com.example.data.remote.OnlineArtworkClient.trackCacheKey(
                    currentTrack.artist,
                    currentTrack.album,
                    currentTrack.title
                )
                val url = currentArtistBackdropUrl?.takeIf { it.isNotBlank() }
                    ?: currentTrack.artistThumbUrl.ifBlank { currentTrack.thumbUrl }
                key to url
            }
            selectedAlb != null -> {
                val key = com.example.data.remote.OnlineArtworkClient.albumCacheKey(selectedAlb.artist, selectedAlb.title)
                key to selectedAlb.thumbUrl
            }
            selectedArt != null -> {
                val key = com.example.data.remote.OnlineArtworkClient.artistCacheKey(selectedArt.name)
                key to selectedArt.thumbUrl
            }
            currentTrack != null -> {
                val key = com.example.data.remote.OnlineArtworkClient.trackCacheKey(
                    currentTrack.artist,
                    currentTrack.album,
                    currentTrack.title
                )
                val url = currentTrack.thumbUrl.ifBlank { currentTrack.artistThumbUrl }
                key to url
            }
            currentSection == PivotSection.ARTISTS && artists.isNotEmpty() -> {
                val leadArtist = artists.first()
                val key = com.example.data.remote.OnlineArtworkClient.artistCacheKey(leadArtist.name)
                key to leadArtist.thumbUrl
            }
            else -> {
                val leadAlbum = recentlyAddedAlbums.firstOrNull() ?: albums.firstOrNull()
                if (leadAlbum != null) {
                    val key = com.example.data.remote.OnlineArtworkClient.albumCacheKey(leadAlbum.artist, leadAlbum.title)
                    key to leadAlbum.thumbUrl
                } else {
                    "" to ""
                }
            }
        }
    }

    LaunchedEffect(activeArtworkThemeTarget) {
        val (sourceKey, artworkUrl) = activeArtworkThemeTarget
        if (sourceKey.isNotEmpty() || artworkUrl.isNotEmpty()) {
            com.example.ui.theme.ZuneThemeColorController.setActiveSourceKey(sourceKey)
            com.example.ui.theme.ZuneThemeColorController.updateFromDisplayedArtwork(
                context = context,
                sourceKey = sourceKey,
                artworkUrl = artworkUrl
            )
        }
    }

    // Handle system back gestures
    if (isNowPlayingExpanded) {
        BackHandler { viewModel.setNowPlayingExpanded(false) }
    } else if (selectedAlbum != null) {
        BackHandler { viewModel.selectAlbum(null) }
    } else if (selectedArtist != null) {
        BackHandler { viewModel.selectArtist(null) }
    }

    val effectiveAllTracks = remember(wholeLibraryIndex, tracks) {
        if (wholeLibraryIndex.size >= tracks.size && wholeLibraryIndex.isNotEmpty()) {
            wholeLibraryIndex
        } else {
            tracks
        }
    }

    var introVisible by remember { mutableStateOf(showLaunchIntro) }
    var introZoomReveal by remember { mutableFloatStateOf(if (showLaunchIntro) 0f else 1f) }

    MyApplicationTheme(skinMode = playbackSettings.activeSkinMode) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
            .graphicsLayer {
                if (introVisible) {
                    val revealScale = 0.92f + 0.08f * introZoomReveal
                    scaleX = revealScale
                    scaleY = revealScale
                }
            },
        containerColor = ZuneDarkBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val activeDestination = remember(
                isNowPlayingExpanded,
                rootPlayback.currentTrack?.id,
                selectedAlbum?.id,
                selectedArtist?.id
            ) {
                resolveZuneScreenDestination(
                    isNowPlayingExpanded = isNowPlayingExpanded,
                    currentTrack = rootPlayback.currentTrack,
                    selectedAlbum = selectedAlbum,
                    selectedArtist = selectedArtist
                )
            }

            AnimatedContent(
                targetState = activeDestination,
                contentKey = { it.screenKey },
                transitionSpec = { zuneScreenNavigationTransition(this) },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(),
                label = "zune_screen_navigation"
            ) { destination ->
                when (destination) {
                    is ZuneScreenDestination.NowPlaying -> {
                        IsolatedNowPlayingDestination(
                            fallbackTrack = destination.track,
                            viewModel = viewModel,
                            playlists = playlists,
                            currentArtistBackdropUrl = currentArtistBackdropUrl,
                            playbackSettings = playbackSettings,
                            usbDacSnapshot = usbDacSnapshot,
                            atmosphereSnapshot = atmosphereSnapshot,
                            activeDownloads = activeDownloads
                        )
                    }

                    is ZuneScreenDestination.AlbumDetail -> {
                        val activeAlbum = selectedAlbum?.takeIf { it.id == destination.album.id } ?: destination.album
                        AlbumDetailScreen(
                            album = activeAlbum,
                            allTracks = effectiveAllTracks,
                            onBack = { viewModel.selectAlbum(null) },
                            onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                            onTogglePin = {
                                viewModel.togglePin(
                                    itemId = "album:${activeAlbum.id}",
                                    type = "ALBUM",
                                    title = activeAlbum.title,
                                    subtitle = activeAlbum.artist,
                                    thumbUrl = activeAlbum.thumbUrl,
                                    colorHex = 0xFFEC008C
                                )
                            },
                            onToggleFavoriteAlbum = {
                                viewModel.toggleFavoriteAlbum(activeAlbum)
                            },
                            onPrefetchAlbumLyrics = {
                                viewModel.prefetchLyricsForAlbum(activeAlbum)
                            },
                            isPrefetchingLyrics = isPrefetchingLyrics,
                            lyricsPrefetchStatusMessage = lyricsPrefetchStatusMessage,
                            downloadedTrackIds = downloadedTracks.keys,
                            activeDownloadIds = activeDownloads.keys,
                            onDownloadTrack = { viewModel.downloadTrack(it) },
                            onDownloadAlbum = { alb, trks -> viewModel.downloadAlbum(alb, trks) },
                            onRemoveDownload = { viewModel.removeDownload(it) },
                            isRefreshing = isRefreshingPage,
                            onRefresh = { viewModel.refreshPageContent() },
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                        )
                    }

                    is ZuneScreenDestination.ArtistDetail -> {
                        val activeArtist = selectedArtist?.takeIf { it.id == destination.artist.id } ?: destination.artist
                        ArtistDetailScreen(
                            artist = activeArtist,
                            allAlbums = albums,
                            allTracks = effectiveAllTracks,
                            onBack = { viewModel.selectArtist(null) },
                            onAlbumSelected = { viewModel.selectAlbum(it) },
                            onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                            onTogglePin = {
                                viewModel.togglePin(
                                    itemId = "artist:${activeArtist.id}",
                                    type = "ARTIST",
                                    title = activeArtist.name,
                                    subtitle = "${activeArtist.albumCount} albums",
                                    thumbUrl = activeArtist.thumbUrl,
                                    colorHex = 0xFF00C7FF
                                )
                            },
                            playbackSettings = playbackSettings,
                            isTransitioning = rootPlayback.isTransitioning,
                            isRefreshing = isRefreshingPage,
                            onRefresh = { viewModel.refreshPageContent() },
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                        )
                    }

                    ZuneScreenDestination.PivotHub -> {
                        ZuneSwipeablePivot(
                            pagerState = pagerState,
                            onSectionSelected = { viewModel.setSection(it) },
                            playbackSettings = playbackSettings,
                            onOpenPlaybackSettings = { showPlaybackSettings = true },
                            onToggleSkinMode = { viewModel.toggleSkinMode() },
                            headerModifier = Modifier.statusBarsPadding()
                        ) { section ->
                            when (section) {
                                PivotSection.MUSIC -> {
                                    MusicHomeScreen(
                                        serverConfig = serverConfig,
                                        pinnedItems = pinnedItems,
                                        quickMixes = quickMixes,
                                        allTracks = effectiveAllTracks,
                                        allAlbums = albums,
                                        allArtists = artists,
                                        playlists = playlists,
                                        favoriteTracks = favoriteTracks,
                                        recentlyAddedAlbums = recentlyAddedAlbums,
                                        recentlyAddedTracks = recentlyAddedTracks,
                                        recentlyPlayedTracks = recentlyPlayedTracks,
                                        history = playHistory,
                                        cachedMetadataCount = cachedMetadataCount,
                                        isOfflineBrowseMode = isOfflineBrowseMode,
                                        cachedRecentlyPlayedAlbums = cachedRecentlyPlayedAlbums,
                                        cachedRecentlyPlayedArtists = cachedRecentlyPlayedArtists,
                                        onToggleOfflineBrowse = { viewModel.toggleOfflineBrowseMode() },
                                        onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                                        onNavigateSection = { viewModel.setSection(it) },
                                        onSelectAlbum = { viewModel.selectAlbum(it) },
                                        onSelectArtist = { viewModel.selectArtist(it) },
                                        onUnpin = {
                                            viewModel.togglePin(it, "", "", "", "", 0L)
                                        },
                                        activeDjMode = playbackSettings.djMode,
                                        onSelectDjMode = { mode ->
                                            viewModel.setDjMode(mode)
                                            if (viewModel.playbackState.value.currentTrack == null && effectiveAllTracks.isNotEmpty() && mode != com.example.model.DjMode.OFF) {
                                                viewModel.playTrack(effectiveAllTracks.first(), effectiveAllTracks)
                                            }
                                        },
                                        selectedAtmosphere = playbackSettings.selectedAtmosphere,
                                        onSelectAtmosphere = { atm ->
                                            viewModel.updatePlaybackSettings(
                                                playbackSettings.copy(selectedAtmosphere = atm)
                                            )
                                        },
                                        isRefreshing = isRefreshingPage,
                                        onRefresh = { viewModel.refreshPageContent(PivotSection.MUSIC) },
                                        appUpdateState = appUpdateState,
                                        onOpenAppUpdateChangelog = { viewModel.openAppUpdateChangelog() },
                                        onDismissAppUpdateBanner = { viewModel.dismissAppUpdateBannerForCurrentVersion() }
                                    )
                                }
                                PivotSection.RECENTLY_ADDED -> {
                                    RecentlyAddedScreen(
                                        recentlyAddedAlbums = recentlyAddedAlbums,
                                        allAlbums = albums,
                                        recentlyAddedTracks = recentlyAddedTracks,
                                        isOfflineBrowseMode = isOfflineBrowseMode,
                                        onAlbumSelected = { viewModel.selectAlbum(it) },
                                        onPlayAlbum = { viewModel.playAlbum(it) },
                                        onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                                        onRescanLibrary = if (serverConfig.isConnected || activeAccount != null) {
                                            { viewModel.triggerQuickDeltaSync(manualUserRequest = true) }
                                        } else null,
                                        isRefreshing = isRefreshingPage,
                                        onRefresh = { viewModel.refreshPageContent(PivotSection.RECENTLY_ADDED) }
                                    )
                                }
                                PivotSection.ARTISTS -> {
                                    ArtistsScreen(
                                        artists = artists,
                                        albums = albums,
                                        tracks = effectiveAllTracks,
                                        onArtistSelected = { viewModel.selectArtist(it) },
                                        onStartArtistRadio = { artist ->
                                            val artistTracks = effectiveAllTracks.filter {
                                                it.artist.contains(artist.name, ignoreCase = true)
                                            }.shuffled().ifEmpty { effectiveAllTracks.shuffled().take(20) }
                                            if (artistTracks.isNotEmpty()) {
                                                viewModel.playTrack(artistTracks.first(), artistTracks)
                                            }
                                        },
                                        isRefreshing = isRefreshingPage,
                                        onRefresh = { viewModel.refreshPageContent(PivotSection.ARTISTS) }
                                    )
                                }
                                PivotSection.ALBUMS -> {
                                    AlbumsScreen(
                                        albums = albums,
                                        recentlyAddedAlbums = recentlyAddedAlbums,
                                        onAlbumSelected = { viewModel.selectAlbum(it) },
                                        isRefreshing = isRefreshingPage,
                                        onRefresh = { viewModel.refreshPageContent(PivotSection.ALBUMS) }
                                    )
                                }
                                PivotSection.SONGS -> {
                                    SongsScreen(
                                        tracks = effectiveAllTracks,
                                        recentlyAddedTracks = recentlyAddedTracks,
                                        recentlyPlayedTracks = recentlyPlayedTracks,
                                        searchQuery = searchQuery,
                                        currentTrackId = rootPlayback.currentTrack?.id,
                                        isPlaying = rootPlayback.isPlaying,
                                        isIndexing = isIndexing,
                                        indexedCount = indexedCount,
                                        estimatedTotalTracks = estimatedTotalTracks,
                                        hasMoreTracks = hasMoreTracks,
                                        isLoadingDelta = isLoadingDelta,
                                        statusMessage = connectionStatusMessage,
                                        onLoadMoreDelta = { viewModel.loadMoreTracksDelta() },
                                        onJumpToLetter = { viewModel.jumpToLetter(it) },
                                        onRescanLibrary = if (serverConfig.isConnected || activeAccount != null) {
                                            { viewModel.triggerQuickDeltaSync(manualUserRequest = true) }
                                        } else null,
                                        onSearchQueryChange = { viewModel.setSearchQuery(it) },
                                        onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                                        onSmartShuffle = { viewModel.playSmartShuffle(it) },
                                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                                        activeDjMode = playbackSettings.djMode,
                                        onSelectDjMode = { mode ->
                                            viewModel.setDjMode(mode)
                                            if (viewModel.playbackState.value.currentTrack == null && effectiveAllTracks.isNotEmpty() && mode != com.example.model.DjMode.OFF) {
                                                viewModel.playTrack(effectiveAllTracks.first(), effectiveAllTracks)
                                            }
                                        },
                                        playlists = playlists,
                                        onAddTrackToPlaylist = { plId, trk ->
                                            viewModel.addTrackToPlaylist(plId, trk)
                                        },
                                        onRemoveTrackFromPlaylist = { plId, trkKey ->
                                            viewModel.removeTrackFromPlaylist(plId, trkKey)
                                        },
                                        onCreatePlaylistWithTrack = { title, trk ->
                                            viewModel.createCustomPlaylist(title, "", listOf(trk))
                                        },
                                        isRefreshing = isRefreshingPage,
                                        onRefresh = { viewModel.refreshPageContent(PivotSection.SONGS) }
                                    )
                                }
                                PivotSection.PLAYLISTS -> {
                                    PlaylistsScreen(
                                        playlists = playlists,
                                        favoriteTracks = favoriteTracks,
                                        allTracks = effectiveAllTracks,
                                        onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                                        libraryDistributionDigest = libraryDistributionDigest,
                                        lastGeneratedAiPlaylist = lastGeneratedAiPlaylist,
                                        onGenerateAiPlaylist = { query, autoPlay ->
                                            viewModel.generateDynamicAiPlaylist(query, autoPlay)
                                        },
                                        onEvolvePromptDigest = { query ->
                                            viewModel.evolveLibraryPromptDigest(query)
                                        },
                                        openAiProviderConfig = playbackSettings.openAiProvider,
                                        isGeneratingAiPlaylist = isGeneratingAiPlaylist,
                                        onEditPlaylist = { playlistId, title, description, updatedTracks ->
                                            viewModel.updatePlaylist(playlistId, title, description, updatedTracks)
                                        },
                                        onDeletePlaylist = { playlistId ->
                                            viewModel.deletePlaylist(playlistId)
                                        },
                                        onCreatePlaylist = { title, description, selectedTracks ->
                                            viewModel.createCustomPlaylist(title, description, selectedTracks)
                                        },
                                        onAddTrackToPlaylist = { playlistId, track ->
                                            viewModel.addTrackToPlaylist(playlistId, track)
                                        },
                                        onRemoveTrackFromPlaylist = { playlistId, trackKey ->
                                            viewModel.removeTrackFromPlaylist(playlistId, trackKey)
                                        },
                                        onOpenAiSettings = {
                                            viewModel.setSection(PivotSection.SETTINGS)
                                        },
                                        isRefreshing = isRefreshingPage,
                                        onRefresh = { viewModel.refreshPageContent(PivotSection.PLAYLISTS) }
                                    )
                                }
                                PivotSection.SETTINGS -> {
                                    PlexServerScreen(
                                        accounts = accounts,
                                        activeAccount = activeAccount,
                                        serverConfig = serverConfig,
                                        isConnecting = isConnecting,
                                        isIndexing = isIndexing,
                                        indexedCount = indexedCount.coerceAtLeast(effectiveAllTracks.size),
                                        estimatedTotalTracks = estimatedTotalTracks,
                                        statusMessage = connectionStatusMessage,
                                        plexPinCode = plexPinCode,
                                        onSwitchAccount = { viewModel.switchActiveAccount(it) },
                                        onRemoveAccount = { viewModel.removeAccount(it) },
                                        onToggleLibrarySection = { serverId, secId ->
                                            viewModel.toggleLibrarySection(serverId, secId)
                                        },
                                        onConnectNewServer = { url, token, secId ->
                                            viewModel.connectNewServer(url, token, secId)
                                        },
                                        onRescanLibrary = if (serverConfig.isConnected || activeAccount != null) {
                                            {
                                                viewModel.rescanAndIndexActiveServer(
                                                    clearPreviousIndex = false,
                                                    deltaOnly = false,
                                                    forceFullScan = true,
                                                    manualUserRequest = true
                                                )
                                            }
                                        } else null,
                                        onDeltaSyncLibrary = if (serverConfig.isConnected || activeAccount != null) {
                                            { viewModel.triggerQuickDeltaSync(manualUserRequest = true) }
                                        } else null,
                                        onToggleBackgroundSync = { viewModel.toggleBackgroundSync(it) },
                                        onOpenPlaybackSettings = { showPlaybackSettings = true },
                                        playbackSettings = playbackSettings,
                                        mediaSessionSnapshot = mediaSessionSnapshot,
                                        usbDacSnapshot = usbDacSnapshot,
                                        onUpdatePlaybackSettings = {
                                            viewModel.clearAiProviderTestStatus()
                                            viewModel.updatePlaybackSettings(it)
                                        },
                                        onRescanUsbDacOutputs = { viewModel.rescanUsbDacOutputs() },
                                        onSelectPreferredOutputDevice = { viewModel.selectPreferredOutputDevice(it) },
                                        onDispatchWatchCommand = { viewModel.dispatchWatchOrLockCommand(it) },
                                        onStartPinFlow = { viewModel.startPlexTvPinFlow() },
                                        onCancelPinFlow = { viewModel.cancelPlexPin() },
                                        storageMetrics = storageMetrics,
                                        onSelectStorageVolume = { viewModel.selectStorageVolume(it) },
                                        onSetSmartCacheLimitMb = { viewModel.setSmartCacheLimitMb(it) },
                                        onSetOfflineDownloadLimitMb = { viewModel.setOfflineDownloadLimitMb(it) },
                                        onToggleAggressiveSmartCache = { viewModel.setAggressiveSmartCacheEnabled(it) },
                                        onToggleDownloadOverWifiOnly = { viewModel.setDownloadOverWifiOnly(it) },
                                        onClearSmartCache = { viewModel.clearSmartCache() },
                                        onClearAllDownloads = { viewModel.clearAllDownloads() },
                                        isTestingAiProvider = isTestingAiProvider,
                                        aiProviderTestStatus = aiProviderTestStatus,
                                        onTestAiProviderConnection = { config ->
                                            viewModel.testOpenAiProviderConnection(config)
                                        },
                                        customizationPacksSnapshot = customizationPacksSnapshot,
                                        onCheckCustomizationPacks = { viewModel.checkProjectRepoCustomizationPacks() },
                                        onDownloadCustomizationPack = { viewModel.downloadCustomizationPack(it, autoEnable = false) },
                                        onSelectSkinMode = { viewModel.setSkinMode(it) },
                                        onRemoveCustomizationPack = { viewModel.removeCustomizationPack(it) },
                                        isRefreshing = isRefreshingPage,
                                        onRefresh = { viewModel.refreshPageContent(PivotSection.SETTINGS) },
                                        requestedCategory = requestedSettingsCategory,
                                        onConsumeRequestedCategory = { viewModel.consumeRequestedSettingsCategory() },
                                        appUpdateState = appUpdateState,
                                        onCheckForAppUpdates = { viewModel.checkForAppUpdates(force = true) },
                                        onOpenAppUpdateChangelog = { viewModel.openAppUpdateChangelog() }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Ambient Atmosphere & Transition Visual Overlay across browse screens
            if (!isNowPlayingExpanded) {
                AtmosphereVisualOverlay(
                    atmosphere = playbackSettings.selectedAtmosphere,
                    isTransitioning = rootPlayback.isTransitioning,
                    dynamicEffectsEnabled = playbackSettings.dynamicEffectsEnabled,
                    crossfadeEnabled = playbackSettings.crossfadeEnabled,
                    crossfadeDurationSeconds = playbackSettings.crossfadeDurationSeconds,
                    crossfadeProgress = rootPlayback.crossfadeProgress,
                    atmosphereVolume = playbackSettings.atmosphereVolume,
                    transitionVariant = rootPlayback.transitionVariant,
                    transitionVariationNonce = rootPlayback.transitionVariationNonce
                )
            }

            // Docked Mini Player with fluid slide-in and slide-out transitions (isolated in its own RecomposeScope)
            val isMiniPlayerVisible = rootPlayback.currentTrack != null && !isNowPlayingExpanded
            if (isMiniPlayerVisible || rootPlayback.currentTrack != null) {
                IsolatedZuneMiniPlayer(
                    viewModel = viewModel,
                    visible = isMiniPlayerVisible,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                )
            }

            if (showPlaybackSettings) {
                PlaybackSettingsSheet(
                    settings = playbackSettings,
                    usbDacSnapshot = usbDacSnapshot,
                    atmosphereSnapshot = atmosphereSnapshot,
                    onUpdateSettings = { viewModel.updatePlaybackSettings(it) },
                    onRescanUsbDac = { viewModel.rescanUsbDacOutputs() },
                    onTestTransition = { viewModel.triggerTransitionPreview(useSecondaryVariant = false) },
                    onPreviewSecondaryEffect = { viewModel.triggerTransitionPreview(useSecondaryVariant = true) },
                    onCollectAtmospherePacks = { viewModel.collectAtmosphereSoundPacks(forceRefresh = true) },
                    onDownloadAndEnableSkinPack = { packId -> viewModel.downloadCustomizationPack(packId, autoEnable = true) },
                    onDismiss = { showPlaybackSettings = false }
                )
            }

            val changelogRelease = appUpdateState.availableRelease
            if (appUpdateState.isChangelogSheetVisible && changelogRelease != null) {
                com.example.ui.components.AppUpdateChangelogSheet(
                    installedVersion = appUpdateState.installedVersion,
                    release = changelogRelease,
                    onDismiss = { viewModel.dismissAppUpdateChangelog() },
                    onSkipVersion = { viewModel.dismissAppUpdateBannerForCurrentVersion() }
                )
            }
        }
    }

    if (introVisible) {
        ZuneLaunchIntroOverlay(
            skinMode = playbackSettings.activeSkinMode,
            onZoomRevealProgress = { introZoomReveal = it },
            onFinished = {
                introZoomReveal = 1f
                introVisible = false
                onLaunchIntroFinished()
            }
        )
    }
    }
    }
}

@Composable
private fun IsolatedNowPlayingDestination(
    fallbackTrack: Track,
    viewModel: ZuneViewModel,
    playlists: List<com.example.model.Playlist>,
    currentArtistBackdropUrl: String?,
    playbackSettings: PlaybackSettings,
    usbDacSnapshot: com.example.data.player.UsbDacSignalSnapshot,
    atmosphereSnapshot: com.example.data.player.AtmosphereEngineSnapshot,
    activeDownloads: Map<String, com.example.data.storage.ActiveDownloadTask>
) {
    val livePlaybackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val lyricsTranslationState by viewModel.lyricsTranslationState.collectAsStateWithLifecycle()
    val currentArtistBio by viewModel.currentArtistBio.collectAsStateWithLifecycle()
    val isCarModeActive by viewModel.isCarModeActive.collectAsStateWithLifecycle()
    val effectivePlaybackState = if (livePlaybackState.currentTrack != null) {
        livePlaybackState
    } else {
        livePlaybackState.copy(currentTrack = fallbackTrack)
    }
    NowPlayingScreen(
        playbackState = effectivePlaybackState,
        artistBackdropUrl = currentArtistBackdropUrl,
        artistBioState = currentArtistBio,
        onRefreshArtistBio = { viewModel.refreshCurrentArtistBio() },
        onCollapse = { viewModel.setNowPlayingExpanded(false) },
        onTogglePlayPause = { viewModel.togglePlayPause() },
        onNext = { viewModel.playNext() },
        onPrevious = { viewModel.playPrevious() },
        onSeekTo = { viewModel.seekTo(it) },
        onToggleShuffle = { viewModel.toggleShuffle() },
        onToggleRepeat = { viewModel.toggleRepeat() },
        onToggleFavorite = { viewModel.toggleFavorite(it) },
        onCycleVisualizerMode = { viewModel.cycleVisualizerMode() },
        onSelectQueueIndex = { viewModel.playTrackAtQueueIndex(it) },
        playbackSettings = playbackSettings,
        usbDacSnapshot = usbDacSnapshot,
        atmosphereSnapshot = atmosphereSnapshot,
        onUpdatePlaybackSettings = { viewModel.updatePlaybackSettings(it) },
        onRescanUsbDacOutputs = { viewModel.rescanUsbDacOutputs() },
        onTestTransition = { viewModel.triggerTransitionPreview(useSecondaryVariant = false) },
        onPreviewSecondaryEffect = { viewModel.triggerTransitionPreview(useSecondaryVariant = true) },
        onCollectAtmospherePacks = { viewModel.collectAtmosphereSoundPacks(forceRefresh = true) },
        onRefreshLyrics = { viewModel.refreshCurrentTrackLyrics() },
        onToggleSmartShuffle = { viewModel.toggleSmartShuffleEnabled() },
        onCycleDjMode = { viewModel.cycleDjMode() },
        onNavigateToArtist = { viewModel.navigateToArtistForTrack(it) },
        onNavigateToAlbum = { viewModel.navigateToAlbumForTrack(it) },
        isCurrentTrackDownloaded = effectivePlaybackState.currentTrack?.let {
            viewModel.isTrackDownloaded(it.ratingKey.ifBlank { it.id })
        } ?: false,
        isCurrentTrackDownloading = effectivePlaybackState.currentTrack?.let {
            activeDownloads.containsKey(it.ratingKey.ifBlank { it.id })
        } ?: false,
        onDownloadTrack = { viewModel.downloadTrack(it) },
        onRemoveDownload = { viewModel.removeDownload(it) },
        lyricsTranslationState = lyricsTranslationState,
        onTranslateLyrics = { viewModel.translateCurrentTrackLyricsToEnglish() },
        onSelectTranslationMode = { viewModel.setLyricsTranslationDisplayMode(it) },
        onOpenAiSettings = { viewModel.navigateToAiProviderSettings() },
        onDismissTranslationNotice = { viewModel.dismissLyricsTranslationNotice() },
        playlists = playlists,
        onAddTrackToPlaylist = { plId, trk ->
            viewModel.addTrackToPlaylist(plId, trk)
        },
        onRemoveTrackFromPlaylist = { plId, trkKey ->
            viewModel.removeTrackFromPlaylist(plId, trkKey)
        },
        onCreatePlaylistWithTrack = { title, trk ->
            viewModel.createCustomPlaylist(title, "", listOf(trk))
        },
        isCarModeActive = isCarModeActive,
        onToggleCarMode = { viewModel.setCarModeActive(it) }
    )
}

@Composable
private fun IsolatedZuneMiniPlayer(
    viewModel: ZuneViewModel,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    val miniPlaybackState by viewModel.playbackState.collectAsStateWithLifecycle()
    ZuneMiniPlayer(
        playbackState = miniPlaybackState,
        onExpandNowPlaying = { viewModel.setNowPlayingExpanded(true) },
        onTogglePlayPause = { viewModel.togglePlayPause() },
        onNext = { viewModel.playNext() },
        onToggleShuffle = { viewModel.toggleShuffle() },
        onToggleRepeat = { viewModel.toggleRepeat() },
        visible = visible,
        modifier = modifier
    )
}


