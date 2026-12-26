package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.Album
import com.example.model.Artist
import com.example.model.LibrarySourceFilter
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
import com.example.ui.components.ZuneAdaptiveLayoutInfo
import com.example.ui.components.ZuneAdaptiveNavigationRail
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
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneWhite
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
    if (view is android.webkit.WebView) return
    if (view is AbstractComposeView) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setLayerType(View.LAYER_TYPE_NONE, null)
        // Do not recurse into Compose's internal AndroidComposeView / AndroidViewHolder / WebView hierarchy
        return
    }
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            val child = view.getChildAt(i) ?: continue
            applyOptimizedCompositionStrategyRecursively(child)
        }
    }
}

private data class WidgetLaunchRequest(
    val launchMode: String,
    val autoPlay: Boolean,
    val nonce: Long
)

class MainActivity : ComponentActivity() {
    companion object {
        @Volatile
        private var hasPlayedLaunchIntro: Boolean = false
    }

    private var pendingWidgetLaunchRequest by mutableStateOf<WidgetLaunchRequest?>(null)

    private fun captureWidgetLaunchIntent(intent: android.content.Intent?) {
        val mode = intent?.getStringExtra(com.example.widget.ZuneWidgetStateStore.EXTRA_WIDGET_LAUNCH_MODE)
            ?.takeIf { it.isNotBlank() }
            ?: return
        val autoPlay = intent.getBooleanExtra(
            com.example.widget.ZuneWidgetStateStore.EXTRA_WIDGET_AUTO_PLAY,
            false
        )
        pendingWidgetLaunchRequest = WidgetLaunchRequest(
            launchMode = mode,
            autoPlay = autoPlay,
            nonce = System.nanoTime()
        )
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureWidgetLaunchIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(applicationContext)
        com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(applicationContext)
        captureWidgetLaunchIntent(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                splashScreen.setOnExitAnimationListener { splashView ->
                    splashView.remove()
                }
            } catch (_: Exception) {}
        }
        setComposeUiCompositionStrategy(ComposeUiCompositionStrategy.Optimized)
        enableEdgeToEdge()
        val shouldPlayIntro = !hasPlayedLaunchIntro && pendingWidgetLaunchRequest == null
        setContent {
            MyApplicationTheme {
                ZuneApp(
                    showLaunchIntro = shouldPlayIntro,
                    onLaunchIntroFinished = { hasPlayedLaunchIntro = true },
                    widgetLaunchRequest = pendingWidgetLaunchRequest,
                    onConsumeWidgetLaunchRequest = { pendingWidgetLaunchRequest = null }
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
private fun ZuneApp(
    viewModel: ZuneViewModel = viewModel(),
    showLaunchIntro: Boolean = false,
    onLaunchIntroFinished: () -> Unit = {},
    widgetLaunchRequest: WidgetLaunchRequest? = null,
    onConsumeWidgetLaunchRequest: () -> Unit = {}
) {
    LaunchedEffect(widgetLaunchRequest?.nonce) {
        val request = widgetLaunchRequest ?: return@LaunchedEffect
        viewModel.handleWidgetLaunchRequest(
            launchMode = request.launchMode,
            autoPlay = request.autoPlay
        )
        onConsumeWidgetLaunchRequest()
    }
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
    val isSyncingPlaylists by viewModel.isSyncingPlaylists.collectAsStateWithLifecycle()
    val pendingPlaylistSyncCount by viewModel.pendingPlaylistSyncCount.collectAsStateWithLifecycle()
    val failedPlaylistSyncCount by viewModel.failedPlaylistSyncCount.collectAsStateWithLifecycle()
    val libraryDistributionDigest by viewModel.libraryDistributionDigest.collectAsStateWithLifecycle()
    val lastGeneratedAiPlaylist by viewModel.lastGeneratedAiPlaylist.collectAsStateWithLifecycle()
    val lastSonicSageBundle by viewModel.lastSonicSageBundle.collectAsStateWithLifecycle()
    val smartPlaylists by viewModel.smartPlaylists.collectAsStateWithLifecycle()
    val isRefreshingSmartPlaylists by viewModel.isRefreshingSmartPlaylists.collectAsStateWithLifecycle()
    val sonicAdventureResult by viewModel.sonicAdventureResult.collectAsStateWithLifecycle()
    val isBuildingSonicAdventure by viewModel.isBuildingSonicAdventure.collectAsStateWithLifecycle()
    val sonicAdventurePickerState by viewModel.sonicAdventurePickerState.collectAsStateWithLifecycle()
    val playlistEditorPickerState by viewModel.playlistEditorPickerState.collectAsStateWithLifecycle()
    val plexDeviceName by viewModel.plexDeviceName.collectAsStateWithLifecycle()
    val sonicCapabilityState by viewModel.sonicCapabilityState.collectAsStateWithLifecycle()
    val isGeneratingAiPlaylist by viewModel.isGeneratingAiPlaylist.collectAsStateWithLifecycle()
    val isTestingAiProvider by viewModel.isTestingAiProvider.collectAsStateWithLifecycle()
    val aiProviderTestStatus by viewModel.aiProviderTestStatus.collectAsStateWithLifecycle()
    val favoriteTracks by viewModel.favoriteTracksFlow.collectAsStateWithLifecycle()
    val playHistory by viewModel.playHistoryFlow.collectAsStateWithLifecycle()
    val pinnedItems by viewModel.pinnedItemsFlow.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val albumSearchQuery by viewModel.albumSearchQuery.collectAsStateWithLifecycle()
    val artistSearchQuery by viewModel.artistSearchQuery.collectAsStateWithLifecycle()
    val isSearchingRemoteLibrary by viewModel.isSearchingRemoteLibrary.collectAsStateWithLifecycle()
    val isRestoringSession by viewModel.isRestoringSession.collectAsStateWithLifecycle()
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
    val savedDeviceAudioProfiles by viewModel.savedDeviceAudioProfiles.collectAsStateWithLifecycle()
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
    val offlineReadyTracks by viewModel.offlineReadyTracks.collectAsStateWithLifecycle()
    val offlinePlayableTrackKeys by viewModel.offlinePlayableTrackKeys.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val isPrefetchingLyrics by viewModel.isPrefetchingLyrics.collectAsStateWithLifecycle()
    val lyricsPrefetchStatusMessage by viewModel.lyricsPrefetchStatusMessage.collectAsStateWithLifecycle()
    val isRefreshingPage by viewModel.isRefreshingPage.collectAsStateWithLifecycle()
    val requestedSettingsCategory by viewModel.requestedSettingsCategory.collectAsStateWithLifecycle()
    val customizationPacksSnapshot by viewModel.customizationPacksSnapshot.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val queueActionFeedback by viewModel.queueActionFeedback.collectAsStateWithLifecycle()
    val playbackDiagnostics by viewModel.playbackDiagnostics.collectAsStateWithLifecycle()
    val isHealingServerRoute by viewModel.isHealingServerRoute.collectAsStateWithLifecycle()
    val localMusicFolders by viewModel.localMusicFolders.collectAsStateWithLifecycle()
    val localSonicIndexStatus by viewModel.localSonicIndexStatus.collectAsStateWithLifecycle()
    val librarySourceFilter by viewModel.librarySourceFilter.collectAsStateWithLifecycle()
    val hasMultipleLibrarySources by viewModel.hasMultipleLibrarySources.collectAsStateWithLifecycle()
    val jellyfinAccounts by viewModel.jellyfinAccounts.collectAsStateWithLifecycle()
    val jellyfinSyncState by viewModel.jellyfinSyncState.collectAsStateWithLifecycle()
    val jellyfinQuickConnectState by viewModel.jellyfinQuickConnectState.collectAsStateWithLifecycle()
    val predictiveCacheState by viewModel.predictiveCacheState.collectAsStateWithLifecycle()
    val queueRunway by viewModel.queueRunway.collectAsStateWithLifecycle()
    val localFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addLocalMusicFolder(treeUri)
        }
    }
    var showPlaybackSettings by remember { mutableStateOf(false) }
    var showHomeSonicAdventure by remember { mutableStateOf(false) }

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

    // Synchronize and validate server connection on app resume, and checkpoint warm-start
    // library state on background suspension so restarts restore immediately without reconnecting.
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> viewModel.onAppResume()
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                else -> Unit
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

    val effectiveAllTracks = remember(wholeLibraryIndex, tracks, librarySourceFilter, searchQuery, isOfflineBrowseMode) {
        if (isOfflineBrowseMode || searchQuery.isNotBlank()) {
            tracks
        } else {
            when (librarySourceFilter) {
                LibrarySourceFilter.ALL -> {
                    if (wholeLibraryIndex.size > tracks.size && wholeLibraryIndex.isNotEmpty()) {
                        wholeLibraryIndex
                    } else {
                        tracks
                    }
                }
                LibrarySourceFilter.DEVICE -> tracks
                LibrarySourceFilter.SERVER -> {
                    val wholeServer = wholeLibraryIndex.filterNot { it.isLocalDevice }
                    if (wholeServer.size > tracks.size && wholeServer.isNotEmpty()) {
                        wholeServer
                    } else {
                        tracks
                    }
                }
            }
        }
    }

    val effectiveFavoriteTracks = remember(favoriteTracks, isOfflineBrowseMode, offlinePlayableTrackKeys) {
        if (!isOfflineBrowseMode) favoriteTracks
        else favoriteTracks.filter {
            it.ratingKey in offlinePlayableTrackKeys ||
                it.streamUrl.startsWith("content://", ignoreCase = true) ||
                it.streamUrl.startsWith("file://", ignoreCase = true)
        }
    }

    val effectivePlayHistory = remember(playHistory, isOfflineBrowseMode, offlinePlayableTrackKeys) {
        if (!isOfflineBrowseMode) playHistory
        else playHistory.filter {
            it.ratingKey in offlinePlayableTrackKeys ||
                it.streamUrl.startsWith("content://", ignoreCase = true) ||
                it.streamUrl.startsWith("file://", ignoreCase = true)
        }
    }

    val effectiveCachedRecentAlbums = remember(cachedRecentlyPlayedAlbums, isOfflineBrowseMode, offlineReadyTracks) {
        if (!isOfflineBrowseMode) cachedRecentlyPlayedAlbums
        else com.example.data.player.OfflineCatalogFilter.filterAlbums(cachedRecentlyPlayedAlbums, offlineReadyTracks)
    }

    val effectiveCachedRecentArtists = remember(cachedRecentlyPlayedArtists, isOfflineBrowseMode, offlineReadyTracks) {
        if (!isOfflineBrowseMode) cachedRecentlyPlayedArtists
        else com.example.data.player.OfflineCatalogFilter.filterArtists(cachedRecentlyPlayedArtists, offlineReadyTracks)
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
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val adaptiveLayout = remember(maxWidth, maxHeight) {
                ZuneAdaptiveLayoutInfo.fromConstraints(maxWidth, maxHeight)
            }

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

            val renderAlbumDetail: @Composable (Album) -> Unit = { activeAlbum ->
                AlbumDetailScreen(
                    album = activeAlbum,
                    allTracks = effectiveAllTracks,
                    onBack = { viewModel.selectAlbum(null) },
                    onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                    onPlayNext = { viewModel.enqueuePlayNext(it) },
                    onAddToQueue = { viewModel.addToQueue(it) },
                    onArtistClick = { artistName ->
                        viewModel.navigateToArtistByName(artistName, activeAlbum.thumbUrl)
                    },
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
                    onRateAlbum = { alb, rating ->
                        viewModel.rateAlbum(alb, rating)
                    },
                    onRateTrack = { trk, rating ->
                        viewModel.rateTrack(trk, rating)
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

            val renderArtistDetail: @Composable (Artist) -> Unit = { activeArtist ->
                ArtistDetailScreen(
                    artist = activeArtist,
                    allAlbums = albums,
                    allTracks = effectiveAllTracks,
                    onBack = { viewModel.selectArtist(null) },
                    onAlbumSelected = { viewModel.selectAlbum(it) },
                    onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                    onPlayNext = { viewModel.enqueuePlayNext(it) },
                    onAddToQueue = { viewModel.addToQueue(it) },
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
                    onRateArtist = { art, rating ->
                        viewModel.rateArtist(art, rating)
                    },
                    onRateTrack = { trk, rating ->
                        viewModel.rateTrack(trk, rating)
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

            val renderPivotHub: @Composable () -> Unit = {
                ZuneSwipeablePivot(
                    pagerState = pagerState,
                    onSectionSelected = { viewModel.setSection(it) },
                    playbackSettings = playbackSettings,
                    onOpenPlaybackSettings = { showPlaybackSettings = true },
                    onToggleSkinMode = { viewModel.toggleSkinMode() },
                    isOfflineMode = isOfflineBrowseMode,
                    offlineTrackCount = offlineReadyTracks.size,
                    onToggleOfflineMode = { viewModel.toggleOfflineBrowseMode() },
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
                                favoriteTracks = effectiveFavoriteTracks,
                                recentlyAddedAlbums = recentlyAddedAlbums,
                                recentlyAddedTracks = recentlyAddedTracks,
                                recentlyPlayedTracks = recentlyPlayedTracks,
                                history = effectivePlayHistory,
                                cachedMetadataCount = cachedMetadataCount,
                                isOfflineBrowseMode = isOfflineBrowseMode,
                                isRestoringSession = isRestoringSession || isIndexing,
                                cachedRecentlyPlayedAlbums = effectiveCachedRecentAlbums,
                                cachedRecentlyPlayedArtists = effectiveCachedRecentArtists,
                                onToggleOfflineBrowse = { viewModel.toggleOfflineBrowseMode() },
                                onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                                onPlayNext = { viewModel.enqueuePlayNext(it) },
                                onAddToQueue = { viewModel.addToQueue(it) },
                                onNavigateSection = { viewModel.setSection(it) },
                                onSelectAlbum = { viewModel.selectAlbum(it) },
                                onSelectArtist = { viewModel.selectArtist(it) },
                                onUnpin = {
                                    viewModel.togglePin(it, "", "", "", "", 0L)
                                },
                                activeDjMode = playbackSettings.djMode,
                                isGuestDjEnabled = sonicCapabilityState.isGuestDjEnabled,
                                onSelectDjMode = { mode ->
                                    viewModel.setDjMode(mode)
                                    if (sonicCapabilityState.isGuestDjEnabled && viewModel.playbackState.value.currentTrack == null && effectiveAllTracks.isNotEmpty() && mode != com.example.model.DjMode.OFF) {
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
                                onDismissAppUpdateBanner = { viewModel.dismissAppUpdateBannerForCurrentVersion() },
                                smartPlaylists = smartPlaylists,
                                isRefreshingSmartPlaylists = isRefreshingSmartPlaylists,
                                onRefreshSmartPlaylists = { viewModel.refreshSmartPlaylists(forceRefresh = true) },
                                onSaveSmartPlaylist = { viewModel.saveSmartPlaylistAsPermanent(it) },
                                librarySourceFilter = librarySourceFilter,
                                hasMultipleLibrarySources = hasMultipleLibrarySources,
                                onSelectLibrarySourceFilter = { viewModel.setLibrarySourceFilter(it) },
                                onAddLocalMusicFolder = { localFolderPickerLauncher.launch(null) },
                                predictiveCacheState = predictiveCacheState,
                                queueRunway = queueRunway,
                                playbackSettings = playbackSettings,
                                onUpdatePlaybackSettings = { viewModel.updatePlaybackSettings(it) },
                                onWarmRadioMix = { mix ->
                                    viewModel.warmRadioMixNow(mix.id, mix.title, mix.tracks)
                                },
                                onPlayRadioMix = { mix ->
                                    viewModel.playRadioMix(mix)
                                },
                                onWarmAllTopMixes = {
                                    viewModel.warmAllTopHomeMixesNow(forceOnCellular = true)
                                },
                                onCancelPredictiveWarming = {
                                    viewModel.cancelPredictiveWarming()
                                },
                                onPrefetchQueueLyrics = {
                                    viewModel.prefetchUpcomingQueueLyricsNow()
                                },
                                onJumpToQueueIndex = { index ->
                                    viewModel.playTrackAtQueueIndex(index)
                                },
                                onOpenSonicAdventure = {
                                    viewModel.openSonicAdventurePicker()
                                    showHomeSonicAdventure = true
                                },
                                offlineReadyTracks = offlineReadyTracks,
                                onWarmOfflineQuickPlay = {
                                    viewModel.warmOfflineQuickPlayNow()
                                }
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
                                onPlayNext = { viewModel.enqueuePlayNext(it) },
                                onAddToQueue = { viewModel.addToQueue(it) },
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
                                searchQuery = artistSearchQuery,
                                onSearchQueryChange = { viewModel.setArtistSearchQuery(it) },
                                isSearchingRemoteLibrary = isSearchingRemoteLibrary,
                                onArtistSelected = { viewModel.selectArtist(it) },
                                onStartArtistRadio = { artist ->
                                    viewModel.startArtistRadio(artist)
                                },
                                isRefreshing = isRefreshingPage,
                                onRefresh = { viewModel.refreshPageContent(PivotSection.ARTISTS) },
                                librarySourceFilter = librarySourceFilter,
                                hasMultipleLibrarySources = hasMultipleLibrarySources,
                                onSelectLibrarySourceFilter = { viewModel.setLibrarySourceFilter(it) }
                            )
                        }
                        PivotSection.ALBUMS -> {
                            AlbumsScreen(
                                albums = albums,
                                recentlyAddedAlbums = recentlyAddedAlbums,
                                searchQuery = albumSearchQuery,
                                onSearchQueryChange = { viewModel.setAlbumSearchQuery(it) },
                                isSearchingRemoteLibrary = isSearchingRemoteLibrary,
                                onAlbumSelected = { viewModel.selectAlbum(it) },
                                onArtistSelected = { alb ->
                                    viewModel.navigateToArtistByName(alb.artist, alb.thumbUrl)
                                },
                                isRefreshing = isRefreshingPage,
                                onRefresh = { viewModel.refreshPageContent(PivotSection.ALBUMS) },
                                librarySourceFilter = librarySourceFilter,
                                hasMultipleLibrarySources = hasMultipleLibrarySources,
                                onSelectLibrarySourceFilter = { viewModel.setLibrarySourceFilter(it) }
                            )
                        }
                        PivotSection.SONGS -> {
                            SongsScreen(
                                tracks = effectiveAllTracks,
                                recentlyAddedTracks = recentlyAddedTracks,
                                recentlyPlayedTracks = recentlyPlayedTracks,
                                offlineReadyTracks = offlineReadyTracks,
                                offlinePlayableTrackKeys = offlinePlayableTrackKeys,
                                searchQuery = searchQuery,
                                isSearchingRemoteLibrary = isSearchingRemoteLibrary,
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
                                onPlayNext = { viewModel.enqueuePlayNext(it) },
                                onAddToQueue = { viewModel.addToQueue(it) },
                                onOpenAlbumForTrack = { viewModel.navigateToAlbumForTrack(it) },
                                onSmartShuffle = { viewModel.playSmartShuffle(it) },
                                onToggleFavorite = { viewModel.toggleFavorite(it) },
                                onRateTrack = { trk, rating -> viewModel.rateTrack(trk, rating) },
                                activeDjMode = playbackSettings.djMode,
                                sonicCapabilityState = sonicCapabilityState,
                                onRecheckSonicAnalysis = { viewModel.recheckServerSonicAnalysis() },
                                onSelectDjMode = { mode ->
                                    viewModel.setDjMode(mode)
                                    if (sonicCapabilityState.isGuestDjEnabled && viewModel.playbackState.value.currentTrack == null && effectiveAllTracks.isNotEmpty() && mode != com.example.model.DjMode.OFF) {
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
                                onRefresh = { viewModel.refreshPageContent(PivotSection.SONGS) },
                                librarySourceFilter = librarySourceFilter,
                                hasMultipleLibrarySources = hasMultipleLibrarySources,
                                onSelectLibrarySourceFilter = { viewModel.setLibrarySourceFilter(it) }
                            )
                        }
                        PivotSection.PLAYLISTS -> {
                            PlaylistsScreen(
                                playlists = playlists,
                                favoriteTracks = effectiveFavoriteTracks,
                                allTracks = effectiveAllTracks,
                                onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                                onPlayNext = { viewModel.enqueuePlayNext(it) },
                                onAddToQueue = { viewModel.addToQueue(it) },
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
                                onRefresh = {
                                    viewModel.refreshPageContent(PivotSection.PLAYLISTS)
                                    viewModel.refreshSmartPlaylists(forceRefresh = true)
                                },
                                smartPlaylists = smartPlaylists,
                                isRefreshingSmartPlaylists = isRefreshingSmartPlaylists,
                                onRefreshSmartPlaylists = { viewModel.refreshSmartPlaylists(forceRefresh = true) },
                                onSaveSmartPlaylist = { viewModel.saveSmartPlaylistAsPermanent(it) },
                                sonicAdventureResult = sonicAdventureResult,
                                isBuildingSonicAdventure = isBuildingSonicAdventure,
                                onBuildSonicAdventure = { viewModel.buildSonicAdventure(it) },
                                onClearSonicAdventureResult = { viewModel.clearSonicAdventureResult() },
                                sonicAdventurePickerState = sonicAdventurePickerState,
                                onOpenSonicAdventurePicker = { viewModel.openSonicAdventurePicker() },
                                onSonicAdventureSearchQueryChange = { viewModel.onSonicAdventureSearchQueryChanged(it) },
                                onLoadMoreSonicAdventureCandidates = { viewModel.loadMoreSonicAdventureCandidates() },
                                playlistEditorPickerState = playlistEditorPickerState,
                                onOpenPlaylistEditorPicker = { viewModel.openPlaylistEditorPicker() },
                                onPlaylistEditorSearchQueryChange = { viewModel.onPlaylistEditorSearchQueryChanged(it) },
                                onLoadMorePlaylistEditorCandidates = { viewModel.loadMorePlaylistEditorCandidates() },
                                sonicCapabilityState = sonicCapabilityState,
                                onRecheckSonicAnalysis = { viewModel.recheckServerSonicAnalysis() },
                                lastSonicSageBundle = lastSonicSageBundle,
                                currentTrack = rootPlayback.currentTrack,
                                isSyncingPlaylists = isSyncingPlaylists,
                                pendingPlaylistSyncCount = pendingPlaylistSyncCount,
                                failedPlaylistSyncCount = failedPlaylistSyncCount,
                                onSyncPlaylistsWithPlex = if (activeAccount != null) {
                                    { viewModel.syncPlaylistsWithPlex(manualUserRequest = true) }
                                } else {
                                    null
                                },
                                onRetryPlaylistSync = { playlistId ->
                                    viewModel.retryFailedPlaylistSync(playlistId)
                                },
                                onDiscardPlaylistSyncError = { playlistId ->
                                    viewModel.discardFailedPlaylistChanges(playlistId)
                                }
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
                                onOpenAppUpdateChangelog = { viewModel.openAppUpdateChangelog() },
                                savedDeviceAudioProfiles = savedDeviceAudioProfiles,
                                onDeleteDeviceAudioProfile = { viewModel.deleteSavedDeviceAudioProfile(it) },
                                onClearAllDeviceAudioProfiles = { viewModel.clearAllSavedDeviceAudioProfiles() },
                                plexDeviceName = plexDeviceName,
                                onUpdatePlexDeviceName = { viewModel.updatePlexDeviceName(it) },
                                onRegeneratePlexDeviceName = { viewModel.regeneratePlexDeviceName() },
                                localMusicFolders = localMusicFolders,
                                localSonicIndexStatus = localSonicIndexStatus,
                                onAddLocalMusicFolder = { localFolderPickerLauncher.launch(null) },
                                onRescanLocalMusicFolders = { viewModel.rescanLocalMusicFolders() },
                                onRemoveLocalMusicFolder = { viewModel.removeLocalMusicFolder(it) },
                                onStartLocalSonicAnalysis = { viewModel.startLocalSonicAnalysis() },
                                onPauseLocalSonicAnalysis = { viewModel.pauseLocalSonicAnalysis() },
                                jellyfinAccounts = jellyfinAccounts,
                                jellyfinSyncState = jellyfinSyncState,
                                jellyfinQuickConnectState = jellyfinQuickConnectState,
                                onStartJellyfinQuickConnect = { viewModel.startJellyfinQuickConnect(it) },
                                onCancelJellyfinQuickConnect = { viewModel.cancelJellyfinQuickConnect() },
                                onConnectJellyfinWithPassword = { url, user, pass, onDone ->
                                    viewModel.connectJellyfinWithPassword(url, user, pass, onDone)
                                },
                                onSyncJellyfinAccount = { viewModel.syncJellyfinAccount(it) },
                                onRemoveJellyfinAccount = { viewModel.removeJellyfinAccount(it) }
                            )
                        }
                    }
                }
            }

            val showTwoPaneListDetail =
                adaptiveLayout.useTwoPaneListDetail &&
                    !isNowPlayingExpanded &&
                    (selectedAlbum != null || selectedArtist != null)

            val showPersistentSidePane = adaptiveLayout.shouldShowPersistentNowPlayingPane(
                isNowPlayingExpanded = isNowPlayingExpanded,
                isTwoPaneListDetailVisible = showTwoPaneListDetail,
                settingEnabled = playbackSettings.tabletPersistentNowPlayingPaneEnabled
            )

            Row(modifier = Modifier.fillMaxSize()) {
                if (adaptiveLayout.useNavigationRail && !isNowPlayingExpanded) {
                    ZuneAdaptiveNavigationRail(
                        selectedSection = currentSection,
                        skinMode = playbackSettings.activeSkinMode,
                        onSelectSection = { targetSection ->
                            viewModel.selectAlbum(null)
                            viewModel.selectArtist(null)
                            viewModel.setSection(targetSection)
                        },
                        modifier = Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(ZuneWhite.copy(alpha = 0.08f))
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    if (showTwoPaneListDetail) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("adaptive_two_pane_list_detail")
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(adaptiveLayout.listPaneWeight)
                                    .fillMaxHeight()
                            ) {
                                renderPivotHub()
                            }
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(ZuneWhite.copy(alpha = 0.09f))
                            )
                            Box(
                                modifier = Modifier
                                    .weight(adaptiveLayout.detailPaneWeight)
                                    .fillMaxHeight()
                            ) {
                                val detailAlbum = selectedAlbum
                                val detailArtist = selectedArtist
                                when {
                                    detailAlbum != null -> renderAlbumDetail(detailAlbum)
                                    detailArtist != null -> renderArtistDetail(detailArtist)
                                }
                            }
                        }
                    } else {
                        AnimatedContent(
                            targetState = activeDestination,
                            contentKey = { it.screenKey },
                            transitionSpec = { zuneScreenNavigationTransition(this) },
                            modifier = Modifier.fillMaxSize(),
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
                                    renderAlbumDetail(activeAlbum)
                                }

                                is ZuneScreenDestination.ArtistDetail -> {
                                    val activeArtist = selectedArtist?.takeIf { it.id == destination.artist.id } ?: destination.artist
                                    renderArtistDetail(activeArtist)
                                }

                                ZuneScreenDestination.PivotHub -> {
                                    renderPivotHub()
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
                            transitionVariationNonce = rootPlayback.transitionVariationNonce,
                            liveWeatherIntensity = atmosphereSnapshot.activeWeatherIntensity,
                            liveLightningFlashNonce = atmosphereSnapshot.liveLightningFlashNonce,
                            liveLightningFlashStrength = atmosphereSnapshot.liveLightningFlashStrength,
                            liveWaveCrestEnergy = atmosphereSnapshot.liveWaveCrestEnergy
                        )
                    }

                    // Docked Mini Player with fluid slide-in and slide-out transitions (hidden when tablet persistent side pane is active)
                    val isMiniPlayerVisible = rootPlayback.currentTrack != null && !isNowPlayingExpanded && !showPersistentSidePane
                    if (isMiniPlayerVisible || (rootPlayback.currentTrack != null && !showPersistentSidePane)) {
                        IsolatedZuneMiniPlayer(
                            viewModel = viewModel,
                            visible = isMiniPlayerVisible,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                        )
                    }

                    // Floating confirmation toast for Play Next / Add to Queue / Queue reorder feedback
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !queueActionFeedback.isNullOrBlank(),
                        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
                        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = if (isMiniPlayerVisible) 88.dp else 20.dp, start = 20.dp, end = 20.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = ZuneSurface.copy(alpha = 0.96f),
                            shadowElevation = 8.dp,
                            modifier = Modifier
                                .border(
                                    width = 1.dp,
                                    color = ZunePink.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(999.dp)
                                )
                                .testTag("queue_action_feedback_toast")
                        ) {
                            Text(
                                text = queueActionFeedback.orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                            )
                        }
                    }
                }

                if (showPersistentSidePane) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(ZuneWhite.copy(alpha = 0.08f))
                    )
                    IsolatedTabletNowPlayingSidePane(
                        viewModel = viewModel,
                        playbackSettings = playbackSettings,
                        isUsbDacConnected = usbDacSnapshot.isUsbDacConnected,
                        hasLibraryTracks = effectiveAllTracks.isNotEmpty(),
                        onShuffleLibrary = {
                            if (effectiveAllTracks.isNotEmpty()) {
                                val shuffled = effectiveAllTracks.shuffled()
                                viewModel.playTrack(shuffled.first(), shuffled)
                            }
                        },
                        modifier = Modifier
                            .width(adaptiveLayout.persistentSidePaneWidthDp.dp)
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    )
                }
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
                    playbackDiagnostics = playbackDiagnostics,
                    isHealingServerRoute = isHealingServerRoute,
                    onHealServerRoute = { viewModel.healServerRouteNow() },
                    onClearDiagnostics = { viewModel.clearPlaybackDiagnostics() },
                    savedDeviceAudioProfiles = savedDeviceAudioProfiles,
                    onDeleteDeviceAudioProfile = { viewModel.deleteSavedDeviceAudioProfile(it) },
                    onClearAllDeviceAudioProfiles = { viewModel.clearAllSavedDeviceAudioProfiles() },
                    onDismiss = { showPlaybackSettings = false }
                )
            }

            if (showHomeSonicAdventure) {
                com.example.ui.components.SonicAdventureBuilderDialog(
                    allTracks = effectiveAllTracks,
                    initialAnchor = rootPlayback.currentTrack,
                    isBuilding = isBuildingSonicAdventure,
                    resultBundle = sonicAdventureResult,
                    skinMode = playbackSettings.activeSkinMode,
                    onBuildAdventure = { anchors -> viewModel.buildSonicAdventure(anchors) },
                    onClearResult = { viewModel.clearSonicAdventureResult() },
                    onPlayTrack = { trk, queue -> viewModel.playTrack(trk, queue) },
                    onPlayNext = { viewModel.enqueuePlayNext(it) },
                    onAddToQueue = { viewModel.addToQueue(it) },
                    onSaveAsPlaylist = { viewModel.saveSmartPlaylistAsPermanent(it) },
                    onDismiss = {
                        viewModel.clearSonicAdventureResult()
                        showHomeSonicAdventure = false
                    },
                    pickerState = sonicAdventurePickerState,
                    onOpenPicker = { viewModel.openSonicAdventurePicker() },
                    onSearchQueryChange = { viewModel.onSonicAdventureSearchQueryChanged(it) },
                    onLoadMoreCandidates = { viewModel.loadMoreSonicAdventureCandidates() },
                    sonicCapabilityState = sonicCapabilityState,
                    onRecheckSonicAnalysis = { viewModel.recheckServerSonicAnalysis() }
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
private fun IsolatedTabletNowPlayingSidePane(
    viewModel: ZuneViewModel,
    playbackSettings: PlaybackSettings,
    isUsbDacConnected: Boolean,
    hasLibraryTracks: Boolean,
    onShuffleLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    com.example.ui.components.TabletNowPlayingSidePane(
        playbackState = playbackState,
        playbackSettings = playbackSettings,
        isUsbDacConnected = isUsbDacConnected,
        hasLibraryTracks = hasLibraryTracks,
        onTogglePlayPause = { viewModel.togglePlayPause() },
        onSkipPrevious = { viewModel.playPrevious() },
        onSkipNext = { viewModel.playNext() },
        onSeekTo = { viewModel.seekTo(it) },
        onToggleFavorite = {
            playbackState.currentTrack?.let { viewModel.toggleFavorite(it) }
        },
        onToggleShuffle = { viewModel.toggleShuffle() },
        onSkipToQueueIndex = { viewModel.playTrackAtQueueIndex(it) },
        onExpandNowPlaying = { viewModel.setNowPlayingExpanded(true) },
        onLaunchCarMode = {
            viewModel.handleWidgetLaunchRequest(
                launchMode = com.example.widget.ZuneWidgetStateStore.LAUNCH_MODE_CAR_MODE,
                autoPlay = false
            )
        },
        onShuffleLibrary = onShuffleLibrary,
        modifier = modifier
    )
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
    val playbackDiagnostics by viewModel.playbackDiagnostics.collectAsStateWithLifecycle()
    val isHealingServerRoute by viewModel.isHealingServerRoute.collectAsStateWithLifecycle()
    val youtubeVideoState by viewModel.youtubeVideoState.collectAsStateWithLifecycle()
    val nowPlayingMode by viewModel.nowPlayingMode.collectAsStateWithLifecycle()
    val savedDeviceAudioProfiles by viewModel.savedDeviceAudioProfiles.collectAsStateWithLifecycle()
    val sonicCapabilityState by viewModel.sonicCapabilityState.collectAsStateWithLifecycle()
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
        onRateTrack = { trk, rating -> viewModel.rateTrack(trk, rating) },
        onCycleVisualizerMode = { viewModel.cycleVisualizerMode() },
        onSelectQueueIndex = { viewModel.playTrackAtQueueIndex(it) },
        onMoveQueueItem = { from, to -> viewModel.moveQueueItem(from, to) },
        onRemoveQueueItem = { index -> viewModel.removeQueueItem(index) },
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
        sonicCapabilityState = sonicCapabilityState,
        onRecheckSonicAnalysis = { viewModel.recheckServerSonicAnalysis() },
        onRefreshMix = { viewModel.refreshActiveMix() },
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
        onToggleCarMode = { viewModel.setCarModeActive(it) },
        playbackDiagnostics = playbackDiagnostics,
        isHealingServerRoute = isHealingServerRoute,
        onHealServerRoute = { viewModel.healServerRouteNow() },
        onClearDiagnostics = { viewModel.clearPlaybackDiagnostics() },
        onDismissPlaybackError = { viewModel.dismissPlaybackErrorBanner() },
        youtubeVideoState = youtubeVideoState,
        onSearchYouTubeVideo = { query, forceRefresh ->
            viewModel.searchYouTubeForCurrentTrack(customQuery = query, forceRefresh = forceRefresh)
        },
        onSelectYouTubeVideo = { videoId, saveAsDefault ->
            viewModel.selectYouTubeVideo(videoId = videoId, saveAsDefault = saveAsDefault)
        },
        onPausePlexForVideo = { viewModel.pausePlexAudioForVideo() },
        onVideoPositionSync = { viewModel.syncPlaybackPositionFromVideo(it) },
        onResumePlexAfterVideo = { resumePositionMs, shouldPlay ->
            viewModel.resumePlexAudioAfterVideo(
                resumePositionMs = resumePositionMs,
                autoPlay = shouldPlay
            )
        },
        selectedMode = nowPlayingMode,
        onSelectedModeChange = { viewModel.setNowPlayingMode(it) },
        savedDeviceAudioProfiles = savedDeviceAudioProfiles,
        onDeleteDeviceAudioProfile = { viewModel.deleteSavedDeviceAudioProfile(it) },
        onClearAllDeviceAudioProfiles = { viewModel.clearAllSavedDeviceAudioProfiles() }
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


