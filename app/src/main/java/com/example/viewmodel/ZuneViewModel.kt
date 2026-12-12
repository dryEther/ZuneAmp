package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.example.data.local.AppDatabase
import com.example.data.local.FavoriteTrackEntity
import com.example.data.local.PinnedItemEntity
import com.example.data.local.PlayHistoryEntity
import com.example.data.local.PlaybackSettingsStorage
import com.example.data.local.PlaylistStorage
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.local.TrackListeningHabitEntity
import com.example.data.player.AtmosphereEngineSnapshot
import com.example.data.player.GeneratedAiPlaylistResult
import com.example.data.player.LibraryDistributionDigest
import com.example.data.player.LibraryDistributionPromptEngine
import com.example.data.player.MusicPlayerManager
import com.example.data.player.SmartShuffleEngine
import com.example.data.player.SystemMediaSessionSnapshot
import com.example.data.player.UsbDacSignalSnapshot
import com.example.data.remote.LrcParser
import com.example.data.remote.LyricsDisplayMode
import com.example.data.remote.LyricsScriptDetector
import com.example.data.remote.LyricsTranslationState
import com.example.data.remote.OnlineArtworkClient
import com.example.data.remote.OnlineLyricsClient
import com.example.data.remote.OpenAiCompatibleClient
import com.example.data.remote.OpenAiConnectionTestResult
import com.example.data.remote.PlexApiClient
import java.util.concurrent.ConcurrentHashMap
import com.example.data.storage.ActiveDownloadTask
import com.example.data.storage.DownloadedTrackInfo
import com.example.data.storage.StorageMetricsSnapshot
import com.example.data.repository.OfflineMetadataCacheRepository
import com.example.data.sync.FavoriteAlbumsLyricsPrefetchWorker
import com.example.data.sync.LyricsPrefetchScheduler
import com.example.data.sync.PlexLibrarySyncWorker
import com.example.data.sync.PlexSyncScheduler
import com.example.model.Album
import com.example.model.Artist
import com.example.model.OpenAiProviderConfig
import com.example.model.PivotSection
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.Playlist
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.model.QuickMix
import com.example.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class ZuneViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    private val dao = db.plexDao()
    val libraryCacheManager = com.example.data.local.LibraryCacheManager.getInstance(application)
    val musicLibraryRepository = com.example.data.repository.MusicLibraryRepository(dao, libraryCacheManager)
    val offlineMetadataRepository = OfflineMetadataCacheRepository(dao, libraryCacheManager)
    val offlineCacheBackupManager = com.example.data.local.OfflineCacheBackupManager(application)
    private val plexClient = PlexApiClient()
    private val onlineLyricsClient = OnlineLyricsClient()
    private val openAiClient = OpenAiCompatibleClient()
    val serverStorage = PlexServerStorage(application)
    val playbackSettingsStorage = PlaybackSettingsStorage(application)
    val playlistStorage = PlaylistStorage(application)
    val playerManager = MusicPlayerManager(application)
    val customizationPackManager = com.example.data.skins.CustomizationPackManager(application)
    private val appUpdateRepository = com.example.data.repository.AppUpdateRepository(
        installedVersion = com.example.BuildConfig.VERSION_NAME,
        client = com.example.data.remote.GitHubReleaseUpdateClient(),
        store = com.example.data.local.SharedPreferencesAppUpdateStore(application)
    )

    val playbackState: StateFlow<PlaybackState> = playerManager.playbackState
    val mediaSessionSnapshot: StateFlow<SystemMediaSessionSnapshot> = playerManager.mediaSessionSnapshot
    val usbDacSnapshot: StateFlow<UsbDacSignalSnapshot> = playerManager.usbDacSnapshot
    val atmosphereSnapshot: StateFlow<AtmosphereEngineSnapshot> = playerManager.atmosphereSnapshot
    val storageMetrics: StateFlow<StorageMetricsSnapshot> = playerManager.storageManager.storageMetrics
    val downloadedTracks: StateFlow<Map<String, DownloadedTrackInfo>> = playerManager.storageManager.downloadedTracks
    val activeDownloads: StateFlow<Map<String, ActiveDownloadTask>> = playerManager.storageManager.activeDownloads
    val customizationPacksSnapshot: StateFlow<com.example.data.skins.CustomizationPackRegistrySnapshot> =
        customizationPackManager.registrySnapshot

    private val _appUpdateState = MutableStateFlow(appUpdateRepository.loadInitialState())
    val appUpdateState: StateFlow<com.example.model.AppUpdateUiState> = _appUpdateState.asStateFlow()
    private var appUpdateCheckJob: Job? = null

    private val _currentArtistBackdropUrl = MutableStateFlow<String?>(null)
    val currentArtistBackdropUrl: StateFlow<String?> = _currentArtistBackdropUrl.asStateFlow()
    private var backdropResolveJob: Job? = null

    private val _currentArtistBio = MutableStateFlow(com.example.model.ArtistBioState())
    val currentArtistBio: StateFlow<com.example.model.ArtistBioState> = _currentArtistBio.asStateFlow()
    private var artistBioResolveJob: Job? = null
    private val artistBioCache = java.util.concurrent.ConcurrentHashMap<String, com.example.model.ArtistBioState>()

    private val _playbackSettings = MutableStateFlow(playbackSettingsStorage.getSettings())
    val playbackSettings: StateFlow<PlaybackSettings> = _playbackSettings.asStateFlow()

    val favoriteTracksFlow = dao.getFavoriteTracksFlow().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val playHistoryFlow = dao.getPlayHistoryFlow().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val pinnedItemsFlow = dao.getPinnedItemsFlow().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val favoriteAlbumPinsFlow = dao.getFavoriteAlbumPinsFlow().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _isPrefetchingLyrics = MutableStateFlow(false)
    val isPrefetchingLyrics: StateFlow<Boolean> = _isPrefetchingLyrics.asStateFlow()

    private val _lyricsPrefetchStatusMessage = MutableStateFlow<String?>(null)
    val lyricsPrefetchStatusMessage: StateFlow<String?> = _lyricsPrefetchStatusMessage.asStateFlow()

    // Reactive Room-backed Offline Metadata Cache Streams
    val cachedRecentlyPlayedTracks: StateFlow<List<Track>> =
        offlineMetadataRepository.cachedRecentlyPlayedTracksFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val cachedRecentlyPlayedAlbums: StateFlow<List<Album>> =
        offlineMetadataRepository.cachedRecentlyPlayedAlbumsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val cachedRecentlyPlayedArtists: StateFlow<List<Artist>> =
        offlineMetadataRepository.cachedRecentlyPlayedArtistsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val cachedMetadataCount: StateFlow<Int> =
        offlineMetadataRepository.cachedTrackCountFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val listeningHabits: StateFlow<List<TrackListeningHabitEntity>> =
        offlineMetadataRepository.listeningHabitsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _isNetworkAvailable = MutableStateFlow(checkCurrentNetworkAvailable(application))
    val isNetworkAvailable: StateFlow<Boolean> = _isNetworkAvailable.asStateFlow()

    private val _manualOfflineBrowse = MutableStateFlow(false)
    val isOfflineBrowseMode: StateFlow<Boolean> = combine(
        _isNetworkAvailable,
        _manualOfflineBrowse
    ) { hasNetwork, manualOffline ->
        !hasNetwork || manualOffline
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = !checkCurrentNetworkAvailable(application)
    )

    private val _currentSection = MutableStateFlow(PivotSection.MUSIC)
    val currentSection: StateFlow<PivotSection> = _currentSection.asStateFlow()

    // Multi-Server Accounts State
    private val _accounts = MutableStateFlow<List<PlexAccount>>(emptyList())
    val accounts: StateFlow<List<PlexAccount>> = _accounts.asStateFlow()

    private val _activeAccount = MutableStateFlow<PlexAccount?>(null)
    val activeAccount: StateFlow<PlexAccount?> = _activeAccount.asStateFlow()

    private val _serverConfig = MutableStateFlow(PlexServerConfig())
    val serverConfig: StateFlow<PlexServerConfig> = _serverConfig.asStateFlow()

    // Delta In-Memory Catalog State & Dedicated Whole-Library Index Snapshot
    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _wholeLibraryIndex = MutableStateFlow<List<Track>>(emptyList())
    val wholeLibraryIndex: StateFlow<List<Track>> = _wholeLibraryIndex.asStateFlow()

    private val _artists = MutableStateFlow<List<Artist>>(emptyList())
    val artists: StateFlow<List<Artist>> = _artists.asStateFlow()

    private val _albums = MutableStateFlow<List<Album>>(emptyList())
    val albums: StateFlow<List<Album>> = _albums.asStateFlow()

    private val _recentlyAddedAlbums = MutableStateFlow<List<Album>>(emptyList())
    val recentlyAddedAlbums: StateFlow<List<Album>> = _recentlyAddedAlbums.asStateFlow()

    private val _recentlyAddedTracks = MutableStateFlow<List<Track>>(emptyList())
    val recentlyAddedTracks: StateFlow<List<Track>> = _recentlyAddedTracks.asStateFlow()

    private val _recentlyPlayedTracks = MutableStateFlow<List<Track>>(emptyList())
    val recentlyPlayedTracks: StateFlow<List<Track>> = _recentlyPlayedTracks.asStateFlow()

    private val _quickMixes = MutableStateFlow<List<QuickMix>>(emptyList())
    val quickMixes: StateFlow<List<QuickMix>> = _quickMixes.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    // Library Distribution Digest (`CLDD/1`) & On-Device Evolved AI Playlist State
    private val _libraryDistributionDigest = MutableStateFlow<LibraryDistributionDigest?>(null)
    val libraryDistributionDigest: StateFlow<LibraryDistributionDigest?> = _libraryDistributionDigest.asStateFlow()

    private val _lastGeneratedAiPlaylist = MutableStateFlow<GeneratedAiPlaylistResult?>(null)
    val lastGeneratedAiPlaylist: StateFlow<GeneratedAiPlaylistResult?> = _lastGeneratedAiPlaylist.asStateFlow()

    private val _isGeneratingAiPlaylist = MutableStateFlow(false)
    val isGeneratingAiPlaylist: StateFlow<Boolean> = _isGeneratingAiPlaylist.asStateFlow()

    private val _isTestingAiProvider = MutableStateFlow(false)
    val isTestingAiProvider: StateFlow<Boolean> = _isTestingAiProvider.asStateFlow()

    private val _aiProviderTestStatus = MutableStateFlow<OpenAiConnectionTestResult?>(null)
    val aiProviderTestStatus: StateFlow<OpenAiConnectionTestResult?> = _aiProviderTestStatus.asStateFlow()

    private val translatedLyricsCache = ConcurrentHashMap<String, LyricsTranslationState>()
    private var lyricsTranslationJob: Job? = null

    private val _lyricsTranslationState = MutableStateFlow(LyricsTranslationState())
    val lyricsTranslationState: StateFlow<LyricsTranslationState> = _lyricsTranslationState.asStateFlow()

    private val _requestedSettingsCategory = MutableStateFlow<com.example.ui.screens.SettingsCategory?>(null)
    val requestedSettingsCategory: StateFlow<com.example.ui.screens.SettingsCategory?> = _requestedSettingsCategory.asStateFlow()

    // Delta Paging Metadata
    private val _hasMoreTracks = MutableStateFlow(false)
    val hasMoreTracks: StateFlow<Boolean> = _hasMoreTracks.asStateFlow()

    private val _isLoadingDelta = MutableStateFlow(false)
    val isLoadingDelta: StateFlow<Boolean> = _isLoadingDelta.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedArtist = MutableStateFlow<Artist?>(null)
    val selectedArtist: StateFlow<Artist?> = _selectedArtist.asStateFlow()

    private val _selectedAlbum = MutableStateFlow<Album?>(null)
    val selectedAlbum: StateFlow<Album?> = _selectedAlbum.asStateFlow()

    private val _isNowPlayingExpanded = MutableStateFlow(false)
    val isNowPlayingExpanded: StateFlow<Boolean> = _isNowPlayingExpanded.asStateFlow()

    private val _isCarModeActive = MutableStateFlow(false)
    val isCarModeActive: StateFlow<Boolean> = _isCarModeActive.asStateFlow()

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    private val _isIndexing = MutableStateFlow(false)
    val isIndexing: StateFlow<Boolean> = _isIndexing.asStateFlow()

    private val _indexedCount = MutableStateFlow(0)
    val indexedCount: StateFlow<Int> = _indexedCount.asStateFlow()

    private val _estimatedTotalTracks = MutableStateFlow(0)
    val estimatedTotalTracks: StateFlow<Int> = _estimatedTotalTracks.asStateFlow()

    private val _isRefreshingPage = MutableStateFlow(false)
    val isRefreshingPage: StateFlow<Boolean> = _isRefreshingPage.asStateFlow()

    private val _connectionStatusMessage = MutableStateFlow<String?>(null)
    val connectionStatusMessage: StateFlow<String?> = _connectionStatusMessage.asStateFlow()

    private val _plexPinCode = MutableStateFlow<String?>(null)
    val plexPinCode: StateFlow<String?> = _plexPinCode.asStateFlow()

    private val _availableMusicSections = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val availableMusicSections: StateFlow<List<Pair<String, String>>> = _availableMusicSections.asStateFlow()

    private var pinPollingJob: Job? = null
    private var deltaLoadJob: Job? = null
    private var activeSyncJob: Job? = null
    private var lastSyncStartedAtMs: Long = 0L
    private var hasTriggeredInitialDeltaSync: Boolean = false
    private val autoSyncedServerIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private var hasTriggeredArtworkEnrich: Boolean = false
    private var lyricsResolveJob: Job? = null
    private var lyricsPrefetchJob: Job? = null
    private var artworkEnrichJob: Job? = null
    private var snapshotSaveJob: Job? = null
    private var lastObservedActiveServerId: String? = null
    private var lastObservedSections: Set<String> = emptySet()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    companion object {
        const val DELTA_PAGE_SIZE = 2500
        const val CATALOG_ENTITY_LIMIT = 25000

        private fun checkCurrentNetworkAvailable(context: Context): Boolean {
            return try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return true
                val activeNetwork = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            } catch (_: Exception) {
                true
            }
        }

        private fun mergeServerEntities(
            storageEntity: PlexServerEntity,
            roomEntity: PlexServerEntity?
        ): PlexServerEntity {
            if (roomEntity == null) return storageEntity
            val preferRoom = roomEntity.lastSyncedAt >= storageEntity.lastSyncedAt && roomEntity.lastSyncedAt > 0L
            val mergedSectionsJson = when {
                preferRoom && roomEntity.availableSectionsJson.isNotBlank() -> roomEntity.availableSectionsJson
                roomEntity.availableSectionsJson.isNotBlank() && roomEntity.availableSectionsJson != "[]" -> roomEntity.availableSectionsJson
                storageEntity.availableSectionsJson.isNotBlank() -> storageEntity.availableSectionsJson
                else -> roomEntity.availableSectionsJson
            }
            val explicitlyNoMusicSections = mergedSectionsJson.trim() == "[]"
            val mergedSelectedSections = when {
                explicitlyNoMusicSections -> ""
                preferRoom -> roomEntity.selectedSectionIds
                roomEntity.selectedSectionIds.isNotBlank() && roomEntity.selectedSectionIds != "1" -> roomEntity.selectedSectionIds
                else -> storageEntity.selectedSectionIds.ifBlank { roomEntity.selectedSectionIds }
            }
            return storageEntity.copy(
                name = roomEntity.name.ifBlank { storageEntity.name },
                serverUrl = PlexApiClient.normalizeServerUrl(
                    storageEntity.serverUrl.ifBlank { roomEntity.serverUrl }
                ),
                token = storageEntity.token.ifBlank { roomEntity.token },
                selectedSectionIds = if (explicitlyNoMusicSections) "" else mergedSelectedSections.ifBlank { "1" },
                availableSectionsJson = mergedSectionsJson,
                lastSyncedAt = maxOf(storageEntity.lastSyncedAt, roomEntity.lastSyncedAt)
            )
        }

        internal fun resolveBestServerName(reportedName: String, fallbackName: String): String {
            val isGeneric = { value: String ->
                value.isBlank() ||
                    value.equals("Plex Library", ignoreCase = true) ||
                    value.equals("Plex Media Server", ignoreCase = true)
            }
            return when {
                !isGeneric(reportedName) -> reportedName.trim()
                !isGeneric(fallbackName) -> fallbackName.trim()
                reportedName.isNotBlank() -> reportedName.trim()
                fallbackName.isNotBlank() -> fallbackName.trim()
                else -> "Plex Media Server"
            }
        }

        internal fun buildNoMusicLibraryMessage(
            serverName: String,
            nonMusicSections: List<Pair<String, String>> = emptyList()
        ): String {
            val cleanName = serverName.ifBlank { "this Plex server" }
            val nonMusicSummary = nonMusicSections
                .map { it.second.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(4)
                .joinToString(", ")
            return if (nonMusicSummary.isNotBlank()) {
                "No Music library found on $cleanName (only non-music libraries detected: $nonMusicSummary). Add or share a Music library in Plex, or switch servers."
            } else {
                "No Music library found on $cleanName. Add a Music library in Plex to load your music."
            }
        }

        /**
         * Fast, bounded synthesis of Plexamp-style Zune Sonic Mixes from all available track and album pools.
         * Samples large catalogs to avoid O(N) full-catalog shuffles on the UI path.
         */
        fun buildSonicMixes(
            allTracks: List<Track>,
            recentAdded: List<Track> = emptyList(),
            recentPlayed: List<Track> = emptyList(),
            favoriteTracks: List<Track> = emptyList(),
            habitsMap: Map<String, TrackListeningHabitEntity> = emptyMap(),
            fallbackAlbums: List<Album> = emptyList()
        ): List<QuickMix> {
            val combinedPool = buildList {
                addAll(allTracks.take(600))
                addAll(recentAdded.take(80))
                addAll(recentPlayed.take(80))
                addAll(favoriteTracks.take(80))
            }.distinctBy { it.ratingKey.ifBlank { it.id } }

            val effectiveAllTracks = if (combinedPool.isNotEmpty()) {
                combinedPool
            } else if (fallbackAlbums.isNotEmpty()) {
                fallbackAlbums.take(35).mapIndexed { index, alb ->
                    val albKey = alb.ratingKey.ifBlank { alb.id }
                    Track(
                        id = "album_seed:$albKey",
                        ratingKey = "album_seed:$albKey",
                        parentRatingKey = albKey,
                        title = alb.title,
                        artist = alb.artist,
                        album = alb.title,
                        durationMs = 210_000L,
                        streamUrl = "",
                        thumbUrl = alb.thumbUrl,
                        year = alb.year,
                        genre = alb.genre,
                        trackIndex = index + 1,
                        addedAt = alb.addedAt,
                        lastViewedAt = alb.lastViewedAt
                    )
                }
            } else {
                emptyList()
            }

            if (effectiveAllTracks.isEmpty()) return emptyList()

            val mixes = mutableListOf<QuickMix>()

            // 1. Smart Shuffle Mix (prioritizes skipped & rarely played tracks)
            val smartCandidatePool = if (allTracks.size > 400) {
                val habitPriority = allTracks.asSequence()
                    .filter { habitsMap.containsKey(it.ratingKey.ifBlank { it.id }) || it.skipCount > 0 || it.isFavorite }
                    .take(200)
                    .toList()
                val stride = (allTracks.size / 200).coerceAtLeast(1)
                val sampled = buildList {
                    var idx = 0
                    while (idx < allTracks.size && size < 250) {
                        add(allTracks[idx])
                        idx += stride
                    }
                }
                (habitPriority + sampled).distinctBy { it.ratingKey.ifBlank { it.id } }
            } else {
                effectiveAllTracks
            }

            val smartResult = SmartShuffleEngine.buildSmartShuffleQueue(
                tracks = smartCandidatePool,
                anchorTrack = null,
                habitsByRatingKey = habitsMap
            )
            mixes.add(
                QuickMix(
                    id = "plex-smart-shuffle",
                    title = "Smart Shuffle Mix",
                    subtitle = "Room Habit AI • Prioritizes skipped & rarely played tracks",
                    colorPrimary = 0xFF9C27B0,
                    colorSecondary = 0xFFEC008C,
                    tracks = smartResult.orderedQueue.take(35).ifEmpty { effectiveAllTracks.take(30) }
                )
            )

            // 2. Library Radio (Sonic flow across the entire library)
            val libraryRadioTracks = if (allTracks.size > 120) {
                val step = (allTracks.size / 35).coerceAtLeast(1)
                val sampled = ArrayList<Track>(35)
                var i = (System.currentTimeMillis() % step).toInt().coerceAtLeast(0)
                while (i < allTracks.size && sampled.size < 35) {
                    sampled.add(allTracks[i])
                    i += step
                }
                sampled.shuffled().take(30).ifEmpty { effectiveAllTracks.take(30) }
            } else {
                effectiveAllTracks.shuffled().take(30)
            }
            mixes.add(
                QuickMix(
                    id = "plex-sonic-1",
                    title = "Library Radio",
                    subtitle = "Sonic flow across your entire library",
                    colorPrimary = 0xFFEC008C,
                    colorSecondary = 0xFFFF5500,
                    tracks = libraryRadioTracks
                )
            )

            // 3. Fresh Crates Radio (Newly added tracks & latest album imports)
            val freshTracks = recentAdded.ifEmpty {
                effectiveAllTracks.sortedByDescending { it.addedAt }.take(30)
            }
            if (freshTracks.isNotEmpty()) {
                mixes.add(
                    QuickMix(
                        id = "plex-fresh-crates",
                        title = "Fresh Crates Radio",
                        subtitle = "Newly added tracks & latest album imports",
                        colorPrimary = 0xFF1ED760,
                        colorSecondary = 0xFF0089FF,
                        tracks = freshTracks.take(30)
                    )
                )
            }

            // 4. Heavy Rotation (Recently played & most spun tracks)
            val heavyTracks = recentPlayed.ifEmpty {
                effectiveAllTracks
                    .sortedWith(
                        compareByDescending<Track> { it.viewCount }
                            .thenByDescending { it.lastViewedAt }
                    )
                    .take(30)
            }
            if (heavyTracks.isNotEmpty()) {
                mixes.add(
                    QuickMix(
                        id = "plex-heavy-rotation",
                        title = "Heavy Rotation",
                        subtitle = "Your recently played & most spun tracks",
                        colorPrimary = 0xFFFFA200,
                        colorSecondary = 0xFFE5A00D,
                        tracks = heavyTracks.take(30)
                    )
                )
            }

            // 5. Loved & Favorited Station (if user has starred tracks)
            val effectiveFavorites = (favoriteTracks + effectiveAllTracks.filter { it.isFavorite })
                .distinctBy { it.ratingKey.ifBlank { it.id } }
            if (effectiveFavorites.isNotEmpty()) {
                mixes.add(
                    QuickMix(
                        id = "plex-favorites-sonic",
                        title = "Loved & Favorited",
                        subtitle = "${effectiveFavorites.size} starred tracks from your collection",
                        colorPrimary = 0xFFE91E63,
                        colorSecondary = 0xFFFF8A00,
                        tracks = effectiveFavorites.take(35)
                    )
                )
            }

            // 6. Deep Cuts & Rediscovery (unplayed and rarely heard gems)
            val deepCuts = effectiveAllTracks
                .filter { it.viewCount <= 1 }
                .ifEmpty { effectiveAllTracks.reversed() }
                .take(30)
            if (deepCuts.size >= 3) {
                mixes.add(
                    QuickMix(
                        id = "plex-deep-cuts",
                        title = "Deep Cuts Radio",
                        subtitle = "Unplayed gems & deep album tracks ready for rediscovery",
                        colorPrimary = 0xFF00B4D8,
                        colorSecondary = 0xFF7209B7,
                        tracks = deepCuts
                    )
                )
            }

            return mixes
        }
    }

    init {
        com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(application)
        OnlineArtworkClient.initialize(application)
        OnlineArtworkClient.onArtworkPersistedListener = { type, key, coverUrl, artistUrl ->
            applyResolvedArtworkToInMemoryState(type, key, coverUrl, artistUrl)
        }

        // Immediately restore persisted user and AI playlists from SharedPreferences (0ms)
        val initialSavedPlaylists = playlistStorage.mergeWithSystemPlaylists(emptyList())
        if (initialSavedPlaylists.isNotEmpty()) {
            _playlists.value = initialSavedPlaylists
            val savedTracks = initialSavedPlaylists.flatMap { it.tracks }.distinctBy { it.ratingKey.ifBlank { it.id } }
            if (savedTracks.isNotEmpty()) {
                _wholeLibraryIndex.value = savedTracks
                playerManager.updateLibraryCatalog(savedTracks)
            }
        }

        // Run throttled once-daily GitHub release update check in the background
        checkForAppUpdates(force = false)

        // Restore saved server connection from persistent App Data and Room SQLite on Dispatchers.IO.
        // Immediately loads the last connected server's whole cached library into memory with 0ms delay.
        viewModelScope.launch(Dispatchers.IO) {
            val savedActive = serverStorage.getActiveServer()
            val roomActive = dao.getActiveServer()
            val allSaved = serverStorage.getAllServers()
            val allRoom = dao.getAllServers()

            val primaryServer = savedActive
                ?: roomActive
                ?: allSaved.firstOrNull()
                ?: allRoom.firstOrNull()

            // Synchronize servers between SharedPreferences and Room SQLite first so backup restore
            // and orphaned library adoption happen BEFORE our initial delta query.
            if (allSaved.isNotEmpty()) {
                _accounts.value = allSaved.map { it.toAccount() }
                allSaved.forEach { saved ->
                    val existing = dao.getServerById(saved.id)
                    val merged = mergeServerEntities(saved, existing)
                    dao.upsertServer(merged)
                    serverStorage.saveServer(merged)
                }
            } else if (allRoom.isNotEmpty()) {
                _accounts.value = allRoom.map { it.toAccount() }
                allRoom.forEach { serverStorage.saveServer(it) }
            }

            if (primaryServer != null) {
                dao.setActiveServer(primaryServer.id)
                serverStorage.setActiveServerId(primaryServer.id)
                offlineCacheBackupManager.restoreIfNeeded(dao, primaryServer.id)
                dao.consolidateOrphanedLibraryToServer(primaryServer.id)

                var directTrackCount = dao.getTrackCountForServer(primaryServer.id)
                val totalIndexedCount = dao.getTotalIndexedTracksCount()
                if (directTrackCount == 0 && totalIndexedCount > 0) {
                    dao.adoptAllIndexedLibraryToServer(primaryServer.id)
                    directTrackCount = dao.getTrackCountForServer(primaryServer.id)
                }

                val refreshed = dao.getServerById(primaryServer.id) ?: primaryServer
                OnlineArtworkClient.updateActivePlexCredentials(refreshed.serverUrl, refreshed.token)
                val effectiveCount = if (directTrackCount > 0) directTrackCount else totalIndexedCount
                val acc = refreshed.toAccount(effectiveCount)
                val refreshedConfig = refreshed.toConfig()
                _activeAccount.value = acc
                _serverConfig.value = refreshedConfig
                _availableMusicSections.value = acc.availableSections
                _connectionStatusMessage.value = if (!refreshedConfig.hasMusicLibraries) {
                    buildNoMusicLibraryMessage(refreshed.name)
                } else {
                    "Connected to ${refreshed.name}"
                }
                lastObservedActiveServerId = refreshed.id
                lastObservedSections = acc.selectedSectionIds

                // IMMEDIATELY load cached tracks, albums, and artists into memory from Room SQLite
                reloadActiveServerDelta(refreshed.id, acc.selectedSectionIds)

                // If this server has 0 indexed tracks in Room, check it ONCE per app session (never looping);
                // otherwise only run automatic background delta sync during night hours (12 AM - 6 AM)
                if (effectiveCount == 0 && refreshed.serverUrl.isNotBlank() && autoSyncedServerIds.add(refreshed.id)) {
                    rescanAndIndexActiveServer(clearPreviousIndex = false, deltaOnly = false, manualUserRequest = false)
                } else if (
                    effectiveCount > 0 &&
                    _isNetworkAvailable.value &&
                    PlexSyncScheduler.isWithinNightSyncWindow() &&
                    (refreshed.lastSyncedAt == 0L || System.currentTimeMillis() - refreshed.lastSyncedAt >= 15 * 60 * 1000L)
                ) {
                    triggerQuickDeltaSync(manualUserRequest = false)
                }
            } else {
                offlineCacheBackupManager.restoreIfNeeded(dao, null)
                applyOfflineCachedCatalog()
            }

            offlineMetadataRepository.syncFromHistoryAndIndexedTracks(primaryServer?.id)
            val initialHabits = offlineMetadataRepository.getListeningHabitsMap()
            withContext(Dispatchers.Main) {
                playerManager.updateListeningHabits(initialHabits)
            }
            // Warm existing Room lyrics for favorite albums into 0ms in-memory cache and schedule WorkManager pre-fetch
            FavoriteAlbumsLyricsPrefetchWorker.warmExistingRoomLyricsIntoMemory(dao)
            LyricsPrefetchScheduler.schedulePeriodicFavoriteAlbumsLyricsPrefetch(application)
        }

        playerManager.onStreamUrlResolved = { ratingKey, directUrl ->
            viewModelScope.launch(Dispatchers.IO) {
                dao.updateTrackStreamUrl(ratingKey, directUrl)
            }
        }

        playerManager.onActiveServerHealed = { healedUrl ->
            handleHealedServerUrl(healedUrl)
        }

        // Continually synchronize live server credentials and candidate URLs with MusicPlayerManager
        viewModelScope.launch {
            _activeAccount.collect { acc ->
                if (acc != null && acc.serverUrl.isNotBlank()) {
                    val candidates = PlexApiClient.buildCandidateUrls(acc.serverUrl)
                    playerManager.updateActiveServer(acc.serverUrl, acc.token, candidates)
                }
            }
        }

        playerManager.onTrackStarted = { startedTrack ->
            syncLyricsTranslationStateForTrack(startedTrack)
            resolveLyricsForTrack(startedTrack, forceOnline = false)
            resolveArtworkForTrack(startedTrack)
            resolveArtistBackdropForTrack(startedTrack)
            resolveArtistBioForTrack(startedTrack, forceRefresh = false)
            viewModelScope.launch(Dispatchers.IO) {
                val active = _activeAccount.value
                offlineMetadataRepository.cacheFrequentlyAccessedTrack(
                    track = startedTrack,
                    serverId = active?.id ?: "local",
                    sectionId = active?.selectedSectionIds?.firstOrNull() ?: "1"
                )
            }
        }

        playerManager.onTrackSkipped = { skippedTrack, listenedMs ->
            viewModelScope.launch(Dispatchers.IO) {
                offlineMetadataRepository.recordTrackSkipped(
                    track = skippedTrack,
                    listenedMs = listenedMs,
                    skippedAt = System.currentTimeMillis()
                )
            }
        }

        playerManager.onTrackCompleted = { completedTrack, listenedMs ->
            viewModelScope.launch(Dispatchers.IO) {
                offlineMetadataRepository.recordTrackCompleted(
                    track = completedTrack,
                    listenedMs = listenedMs,
                    completedAt = System.currentTimeMillis()
                )
            }
        }

        playerManager.onRemoteToggleFavorite = { track ->
            toggleFavorite(track)
        }

        playerManager.onPlaybackModesChanged = { shuffle, repeatMode ->
            val updated = _playbackSettings.value.copy(
                shuffleEnabled = shuffle,
                repeatMode = repeatMode
            )
            _playbackSettings.value = updated
            playbackSettingsStorage.saveShuffleAndRepeat(shuffle, repeatMode)
        }

        playerManager.onDjQueuePopulated = { djMode, djQueue, summary ->
            if (djMode != com.example.model.DjMode.OFF && djQueue.isNotEmpty()) {
                val djPlaylistTitle = "Guest DJ: ${djMode.title}"
                val djPlaylistDesc = summary.ifBlank { djMode.subtitle }
                updatePlaylist(
                    playlistId = "pl_guest_dj_session",
                    title = djPlaylistTitle,
                    description = djPlaylistDesc,
                    tracks = djQueue
                )
            }
        }

        viewModelScope.launch {
            playerManager.playbackState
                .map { it.currentTrack }
                .distinctUntilChangedBy { it?.id }
                .collectLatest { track ->
                    if (track == null) {
                        _currentArtistBackdropUrl.value = null
                        _currentArtistBio.value = com.example.model.ArtistBioState()
                    } else {
                        resolveArtistBackdropForTrack(track)
                        resolveArtistBioForTrack(track, forceRefresh = false)
                    }
                }
        }

        com.example.ui.theme.ZuneThemeColorController.setSkinMode(_playbackSettings.value.activeSkinMode)
        playerManager.updatePlaybackSettings(_playbackSettings.value)
        loadInstalledCustomizationPacks()

        registerNetworkConnectivityObserver(application)
        observeOfflineMetadataCacheFlow()
        observeServersFlow()
        observeWorkManagerSyncStatus()
        observeLyricsPrefetchWorkStatus()
        observeAlbumPinAndFavoriteStates()
    }

    private fun scheduleBackupSnapshot(delayMs: Long = 1500L) {
        snapshotSaveJob?.cancel()
        snapshotSaveJob = viewModelScope.launch(Dispatchers.IO) {
            if (delayMs > 0L) delay(delayMs)
            offlineCacheBackupManager.saveSnapshot(dao)
        }
    }

    private fun registerNetworkConnectivityObserver(context: Context) {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isNetworkAvailable.value = true
                }

                override fun onLost(network: Network) {
                    val available = checkCurrentNetworkAvailable(context)
                    _isNetworkAvailable.value = available
                    if (!available) {
                        applyOfflineCachedCatalog()
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (_: Exception) {}
    }

    /**
     * Toggles or sets Offline Browse Mode, allowing the user to browse Room-cached
     * recently played music, albums, and artists without network access.
     */
    fun toggleOfflineBrowseMode(enabled: Boolean? = null) {
        val next = enabled ?: !_manualOfflineBrowse.value
        _manualOfflineBrowse.value = next
        if (next) {
            applyOfflineCachedCatalog()
        } else {
            val active = _activeAccount.value
            if (active != null) {
                reloadActiveServerDelta(active.id, active.selectedSectionIds)
            } else {
                applyOfflineCachedCatalog()
            }
        }
    }

    private fun observeOfflineMetadataCacheFlow() {
        viewModelScope.launch(Dispatchers.IO) {
            offlineMetadataRepository.cachedRecentlyPlayedTracksFlow.collectLatest { cachedTracks ->
                if (cachedTracks.isNotEmpty()) {
                    // Merge cached recently played tracks into _recentlyPlayedTracks so the filmstrip
                    // and offline views are always reactively updated from Room
                    _recentlyPlayedTracks.update { current ->
                        (cachedTracks + current).distinctBy { it.ratingKey.ifBlank { it.id } }.take(100)
                    }
                    // Only fallback to offline catalog if manual offline browse is explicitly toggled,
                    // or if the user has no configured servers and Room has 0 indexed tracks.
                    if (_manualOfflineBrowse.value || (_activeAccount.value == null && serverStorage.getActiveServer() == null && dao.getTotalIndexedTracksCount() == 0)) {
                        applyOfflineCachedCatalog(cachedTracks)
                    }
                }
            }
        }

        // Reactively observe the latest albums cached in the Room database (`indexed_albums` + `cached_recently_played_metadata`)
        viewModelScope.launch(Dispatchers.IO) {
            offlineMetadataRepository.cachedRecentlyAddedAlbumsFlow.collectLatest { roomRecentAlbums ->
                if (roomRecentAlbums.isNotEmpty()) {
                    _recentlyAddedAlbums.update { current ->
                        (roomRecentAlbums + current)
                            .distinctBy { it.ratingKey.ifBlank { it.id } }
                            .sortedWith(
                                compareByDescending<Album> { it.addedAt }
                                    .thenByDescending { it.year }
                                    .thenByDescending { it.lastViewedAt }
                            )
                            .take(60)
                    }
                }
            }
        }

        // Reactively observe learned listening habits (`playCount`, `skipCount`, `lastPlayedAt`, `lastSkippedAt`) from Room
        viewModelScope.launch(Dispatchers.Default) {
            offlineMetadataRepository.listeningHabitsFlow.collectLatest { habitList ->
                val habitsMap = habitList.associateBy { it.ratingKey }
                playerManager.updateListeningHabits(habitsMap)
                if (habitsMap.isNotEmpty() && _quickMixes.value.isEmpty()) {
                    if (_tracks.value.isNotEmpty() || _recentlyAddedTracks.value.isNotEmpty() || _recentlyPlayedTracks.value.isNotEmpty()) {
                        _quickMixes.value = buildPlexampZuneMixes(
                            allTracks = _tracks.value,
                            recentAdded = _recentlyAddedTracks.value,
                            recentPlayed = _recentlyPlayedTracks.value,
                            habitsMap = habitsMap
                        )
                    }
                }
                val currentCatalog = _wholeLibraryIndex.value.ifEmpty { _tracks.value }
                if (currentCatalog.isNotEmpty() &&
                    LibraryDistributionPromptEngine.shouldEvolveDigest(
                        previous = _libraryDistributionDigest.value,
                        tracks = currentCatalog,
                        habits = habitList
                    ) != null
                ) {
                    _libraryDistributionDigest.value = LibraryDistributionPromptEngine.evolveDistributionDigest(
                        tracks = currentCatalog,
                        habits = habitList,
                        previousDigest = _libraryDistributionDigest.value
                    )
                }
            }
        }

        // Reactively guarantee _quickMixes and playerManager's whole-library index are always populated
        viewModelScope.launch(Dispatchers.Default) {
            var lastCatalogCount = -1
            var lastFavoriteCount = -1
            combine(
                _wholeLibraryIndex,
                _tracks,
                _recentlyAddedTracks,
                _recentlyPlayedTracks,
                favoriteTracksFlow
            ) { wholeIndex, allTrks, recentAdded, recentPlayed, favEntities ->
                val historyEntities = playHistoryFlow.value
                val baseFullTracks = if (wholeIndex.size >= allTrks.size) wholeIndex else (wholeIndex + allTrks).distinctBy { it.ratingKey.ifBlank { it.id } }
                val currentCatalogCount = baseFullTracks.size + recentAdded.size + recentPlayed.size
                val currentFavCount = favEntities.size
                val needsCatalogUpdate = currentCatalogCount != lastCatalogCount ||
                    currentFavCount != lastFavoriteCount ||
                    _quickMixes.value.isEmpty()
                if (!needsCatalogUpdate) {
                    return@combine emptyList<QuickMix>()
                }
                lastCatalogCount = currentCatalogCount
                lastFavoriteCount = currentFavCount

                val favTrks = favEntities.map {
                    Track(
                        id = it.ratingKey,
                        ratingKey = it.ratingKey,
                        title = it.title,
                        artist = it.artist,
                        album = it.album,
                        durationMs = it.durationMs,
                        streamUrl = it.streamUrl,
                        thumbUrl = it.thumbUrl,
                        artistThumbUrl = it.artistThumbUrl,
                        isFavorite = true
                    )
                }
                val histTrks = historyEntities.take(40).map { it.toModel() }
                val mergedRecentPlayed = (recentPlayed + histTrks).distinctBy { it.ratingKey.ifBlank { it.id } }
                val catalogPool = (baseFullTracks + recentAdded + mergedRecentPlayed + favTrks)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                if (catalogPool.isNotEmpty()) {
                    if (catalogPool.size > _wholeLibraryIndex.value.size) {
                        _wholeLibraryIndex.value = catalogPool
                    }
                    playerManager.updateLibraryCatalog(catalogPool)
                    if (LibraryDistributionPromptEngine.shouldEvolveDigest(
                            previous = _libraryDistributionDigest.value,
                            tracks = catalogPool,
                            habits = listeningHabits.value
                        ) != null
                    ) {
                        _libraryDistributionDigest.value = LibraryDistributionPromptEngine.evolveDistributionDigest(
                            tracks = catalogPool,
                            habits = listeningHabits.value,
                            previousDigest = _libraryDistributionDigest.value
                        )
                    }
                }
                buildSonicMixes(
                    allTracks = baseFullTracks,
                    recentAdded = recentAdded,
                    recentPlayed = mergedRecentPlayed,
                    favoriteTracks = favTrks,
                    habitsMap = listeningHabits.value.associateBy { it.ratingKey },
                    fallbackAlbums = _recentlyAddedAlbums.value.ifEmpty { _albums.value }
                )
            }.collectLatest { synthesizedMixes ->
                if (synthesizedMixes.isNotEmpty() &&
                    (_quickMixes.value.isEmpty() || synthesizedMixes.size > _quickMixes.value.size)
                ) {
                    _quickMixes.value = synthesizedMixes
                }
            }
        }
    }

    private fun applyOfflineCachedCatalog(cachedTracksOverride: List<Track>? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val presyncedIndexedTracks = dao.getAllIndexedTracksDelta(limit = CATALOG_ENTITY_LIMIT, offset = 0).map { it.toModel() }
            val totalIndexedCount = dao.getTotalIndexedTracksCount()
            val presyncedIndexedAlbums = dao.getAllIndexedAlbumsDelta(limit = CATALOG_ENTITY_LIMIT, offset = 0).map { it.toModel() }
            val presyncedIndexedArtists = dao.getAllIndexedArtistsDelta(limit = CATALOG_ENTITY_LIMIT, offset = 0).map { it.toModel() }

            val cachedTracks = cachedTracksOverride ?: offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
            val cachedRecentAddedAlbums = offlineMetadataRepository.getCachedRecentlyAddedAlbums(limit = 60)

            val combinedTracks = (presyncedIndexedTracks + cachedTracks)
                .distinctBy { it.ratingKey.ifBlank { it.id } }

            if (combinedTracks.isEmpty() && cachedRecentAddedAlbums.isEmpty() && presyncedIndexedAlbums.isEmpty()) {
                return@launch
            }

            if (combinedTracks.isNotEmpty()) {
                _wholeLibraryIndex.value = combinedTracks
                playerManager.updateLibraryCatalog(combinedTracks)
            }

            val derivedAlbums = OfflineMetadataCacheRepository.deriveAlbumsFromCachedTracks(combinedTracks)
            val combinedAlbums = (presyncedIndexedAlbums + cachedRecentAddedAlbums + derivedAlbums)
                .distinctBy { it.ratingKey.ifBlank { it.id } }

            val derivedArtists = OfflineMetadataCacheRepository.deriveArtistsFromCachedTracks(combinedTracks)
            val combinedArtists = (presyncedIndexedArtists + derivedArtists)
                .distinctBy { it.ratingKey.ifBlank { it.id } }

            if (cachedTracks.isNotEmpty()) {
                _recentlyPlayedTracks.value = cachedTracks
            }
            if (_manualOfflineBrowse.value || _activeAccount.value == null || _tracks.value.isEmpty()) {
                val effectiveCount = totalIndexedCount.coerceAtLeast(combinedTracks.size)
                _tracks.value = combinedTracks
                _albums.value = combinedAlbums
                _artists.value = combinedArtists
                _recentlyAddedAlbums.value = cachedRecentAddedAlbums.ifEmpty { combinedAlbums.take(30) }
                _recentlyAddedTracks.value = dao.getAllRecentlyAddedTracks(50).map { it.toModel() }
                    .ifEmpty { combinedTracks.take(30) }
                _quickMixes.value = buildPlexampZuneMixes(
                    allTracks = combinedTracks,
                    recentAdded = _recentlyAddedTracks.value,
                    recentPlayed = cachedTracks.ifEmpty { combinedTracks.take(30) }
                )
                _indexedCount.value = effectiveCount
                _estimatedTotalTracks.value = effectiveCount
                _hasMoreTracks.value = presyncedIndexedTracks.size < totalIndexedCount
                if (_playlists.value.isEmpty()) {
                    val offlineSystem = buildList {
                        if (cachedTracks.isNotEmpty()) {
                            add(
                                Playlist(
                                    id = "pl-offline-recent-cache",
                                    title = "Offline Recently Played",
                                    description = "${cachedTracks.size} recently played songs cached in Room for offline browsing",
                                    trackCount = cachedTracks.size,
                                    durationTotalMs = cachedTracks.sumOf { it.durationMs },
                                    thumbUrl = cachedTracks.firstOrNull()?.thumbUrl.orEmpty(),
                                    tracks = cachedTracks,
                                    isSystemPlaylist = true
                                )
                            )
                        }
                    }
                    _playlists.value = playlistStorage.mergeWithSystemPlaylists(offlineSystem)
                }
                if (_manualOfflineBrowse.value || !_isNetworkAvailable.value) {
                    _connectionStatusMessage.value = "Offline metadata cache active • $effectiveCount presynced songs (${combinedAlbums.size} albums, ${combinedArtists.size} artists)"
                }
            }
        }
    }

    /**
     * Observes all configured Plex server accounts.
     * Only one active server's data is loaded into memory at a time.
     * Synchronizes persistent App Data with Room SQLite.
     */
    private fun observeServersFlow() {
        viewModelScope.launch(Dispatchers.IO) {
            dao.getAllServersFlow().collectLatest { serverEntities ->
                if (serverEntities.isEmpty()) {
                    // Check if permanent App Data has saved servers
                    val persisted = serverStorage.getAllServers()
                    if (persisted.isNotEmpty()) {
                        Log.i("ZuneViewModel", "Restoring ${persisted.size} servers from persistent App Data into Room")
                        persisted.forEach { dao.upsertServer(it) }
                        serverStorage.getActiveServer()?.let { dao.setActiveServer(it.id) }
                        return@collectLatest
                    } else {
                        // User has never connected or explicitly removed all servers;
                        // check if Room has presynced or cached metadata for browsing!
                        _activeAccount.value = null
                        _serverConfig.value = PlexServerConfig()
                        _availableMusicSections.value = emptyList()
                        val cachedCount = dao.getTotalIndexedTracksCount() + dao.getCachedRecentlyPlayedCount()
                        if (cachedCount > 0) {
                            applyOfflineCachedCatalog()
                        } else {
                            _tracks.value = emptyList()
                            _albums.value = emptyList()
                            _artists.value = emptyList()
                            _recentlyAddedAlbums.value = emptyList()
                            _recentlyAddedTracks.value = emptyList()
                            _recentlyPlayedTracks.value = emptyList()
                            _quickMixes.value = emptyList()
                            _playlists.value = playlistStorage.mergeWithSystemPlaylists(emptyList())
                            _indexedCount.value = 0
                            _estimatedTotalTracks.value = 0
                            _connectionStatusMessage.value = "Connect a Plex Media Server to access your music library"
                        }
                    }
                    return@collectLatest
                }

                val totalAcrossAll = dao.getTotalIndexedTracksCount()
                val accountsList = serverEntities.map { entity ->
                    val srvCount = dao.getTrackCountForServer(entity.id)
                    val count = if (srvCount > 0 || serverEntities.size > 1) srvCount else totalAcrossAll
                    entity.toAccount(count)
                }
                _accounts.value = accountsList

                val activeEntity = serverEntities.firstOrNull { it.isActive }
                if (activeEntity != null) {
                    // Update persistent App Data with active server configuration
                    val existingInStorage = serverStorage.getAllServers().firstOrNull { it.id == activeEntity.id }
                    val mergedEntity = if (existingInStorage != null) {
                        mergeServerEntities(existingInStorage, activeEntity)
                    } else {
                        activeEntity
                    }
                    serverStorage.saveServer(mergedEntity)
                    serverStorage.setActiveServerId(mergedEntity.id)

                    var directSrvCount = dao.getTrackCountForServer(mergedEntity.id)
                    val totalIndexed = dao.getTotalIndexedTracksCount()
                    if (directSrvCount == 0 && totalIndexed > 0) {
                        dao.adoptAllIndexedLibraryToServer(mergedEntity.id)
                        directSrvCount = dao.getTrackCountForServer(mergedEntity.id)
                    }
                    val serverTrackCount = if (directSrvCount > 0) directSrvCount else totalIndexed
                    val activeAcc = mergedEntity.toAccount(serverTrackCount)
                    OnlineArtworkClient.updateActivePlexCredentials(mergedEntity.serverUrl, mergedEntity.token)
                    _activeAccount.value = activeAcc
                    _serverConfig.value = mergedEntity.toConfig()
                    _availableMusicSections.value = activeAcc.availableSections

                    val serverOrSectionsChanged =
                        mergedEntity.id != lastObservedActiveServerId ||
                            activeAcc.selectedSectionIds != lastObservedSections
                    lastObservedActiveServerId = mergedEntity.id
                    lastObservedSections = activeAcc.selectedSectionIds

                    // Avoid cancelling an in-flight or already completed deltaLoadJob unless the server/sections actually changed
                    // or Room actually has indexed tracks that are not yet loaded in memory
                    if (serverOrSectionsChanged || (serverTrackCount > 0 && _tracks.value.isEmpty() && deltaLoadJob?.isActive != true && activeSyncJob?.isActive != true)) {
                        reloadActiveServerDelta(mergedEntity.id, activeAcc.selectedSectionIds)
                    }
                } else if (serverEntities.isNotEmpty()) {
                    val savedActiveId = serverStorage.getActiveServer()?.id ?: serverEntities.first().id
                    dao.setActiveServer(savedActiveId)
                }
            }
        }
    }

    /**
     * Delta-loads initial batches of tracks, albums, and artists into memory from Room SQLite
     * for the active server and its selected library sections, with automatic fallbacks to
     * server-wide and all-indexed presynced Room tables.
     */
    private fun reloadActiveServerDelta(
        serverId: String,
        selectedSectionIds: Set<String>,
        isFromLiveSyncProgress: Boolean = false
    ) {
        if (_manualOfflineBrowse.value) {
            applyOfflineCachedCatalog()
            return
        }
        deltaLoadJob?.cancel()
        deltaLoadJob = viewModelScope.launch(Dispatchers.IO) {
            if (!isFromLiveSyncProgress && serverId.isNotBlank()) {
                val directCount = dao.getTrackCountForServer(serverId)
                if (directCount == 0 && dao.getTotalIndexedTracksCount() > 0) {
                    dao.adoptAllIndexedLibraryToServer(serverId)
                }
            }

            val requestedSections = selectedSectionIds.toList().ifEmpty {
                val acc = _activeAccount.value
                acc?.availableSections?.map { it.first } ?: listOf("1")
            }

            // If selected sections have 0 tracks in Room, check what sectionIds actually exist for this server in Room
            val sectionTracksCountInitial = dao.getTrackCountForSections(serverId, requestedSections)
            val distinctIndexedSections = if (sectionTracksCountInitial == 0) {
                dao.getDistinctTrackSectionIdsForServer(serverId)
            } else {
                emptyList()
            }
            val sectionsList = if (sectionTracksCountInitial == 0 && distinctIndexedSections.isNotEmpty()) {
                val healedStr = distinctIndexedSections.joinToString(",")
                if (!isFromLiveSyncProgress) {
                    dao.updateServerSelectedSections(serverId, healedStr)
                    serverStorage.updateSelectedSections(serverId, healedStr)
                }
                distinctIndexedSections
            } else {
                requestedSections
            }

            val sectionTracksCount = if (sectionsList == requestedSections) {
                sectionTracksCountInitial
            } else {
                dao.getTrackCountForSections(serverId, sectionsList)
            }
            val serverTracksCount = dao.getTrackCountForServer(serverId)
            val allIndexedTracksCount = dao.getTotalIndexedTracksCount()

            val totalTracks = when {
                sectionTracksCount > 0 -> sectionTracksCount
                serverTracksCount > 0 -> serverTracksCount
                else -> allIndexedTracksCount
            }

            val favoriteEntities = dao.getFavoriteTracks()
            val favoriteKeys = favoriteEntities.mapTo(HashSet()) { it.ratingKey }
            val favTracks = favoriteEntities.map {
                Track(
                    id = it.ratingKey,
                    ratingKey = it.ratingKey,
                    title = it.title,
                    artist = it.artist,
                    album = it.album,
                    durationMs = it.durationMs,
                    streamUrl = it.streamUrl,
                    thumbUrl = it.thumbUrl,
                    artistThumbUrl = it.artistThumbUrl,
                    isFavorite = true
                )
            }
            val habitsMap = offlineMetadataRepository.getListeningHabitsMap()

            // During live sync progress, only load the first page so UI updates smoothly without locking SQLite.
            // When the local index is large (> 1,000 tracks) and _tracks is currently empty (cold start),
            // emit the first fast window (500 tracks + MRU tracks from LibraryCacheManager) immediately so
            // the UI becomes responsive in milliseconds while the full catalog finishes loading.
            if (!isFromLiveSyncProgress && _searchQuery.value.isBlank() && _tracks.value.isEmpty() && totalTracks > 1000) {
                val fastInitialBatch = dao.getTracksDelta(serverId, sectionsList, limit = 500, offset = 0)
                    .ifEmpty { dao.getTracksDeltaForServer(serverId, limit = 500, offset = 0) }
                    .ifEmpty { dao.getAllIndexedTracksDelta(limit = 500, offset = 0) }
                    .map { entity ->
                        val model = entity.toModel()
                        val enriched = SmartShuffleEngine.enrichTrackWithHabit(model, habitsMap[model.ratingKey.ifBlank { model.id }])
                        if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
                    }
                val hotLruTracks = libraryCacheManager.getMostRecentlyUsedTracks(limit = 150)
                val fastWindow = (fastInitialBatch + hotLruTracks).distinctBy { it.ratingKey.ifBlank { it.id } }
                if (fastWindow.isNotEmpty()) {
                    _tracks.value = fastWindow
                    _indexedCount.value = totalTracks
                    _estimatedTotalTracks.value = maxOf(_estimatedTotalTracks.value, totalTracks)
                }
            }

            val initialTracksEntities = if (_searchQuery.value.isNotBlank()) {
                val q = _searchQuery.value.trim()
                dao.searchTracksDelta(serverId, sectionsList, q, CATALOG_ENTITY_LIMIT)
                    .ifEmpty { dao.searchTracksDeltaForServer(serverId, q, CATALOG_ENTITY_LIMIT) }
                    .ifEmpty { dao.searchAllIndexedTracksDelta(q, CATALOG_ENTITY_LIMIT) }
            } else if (isFromLiveSyncProgress) {
                dao.getTracksDelta(serverId, sectionsList, limit = 500, offset = 0)
                    .ifEmpty { dao.getTracksDeltaForServer(serverId, limit = 500, offset = 0) }
                    .ifEmpty { dao.getAllIndexedTracksDelta(limit = 500, offset = 0) }
            } else {
                loadAllCatalogTrackEntities(
                    serverId = serverId,
                    sectionsList = sectionsList,
                    sectionTracksCount = sectionTracksCount,
                    serverTracksCount = serverTracksCount
                )
            }

            val cachedRecent = offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
            val savedPlaylistTracks = playlistStorage.getSavedPlaylists()
                .flatMap { it.tracks }
                .distinctBy { it.ratingKey.ifBlank { it.id } }
            val rawInitialTracks = when {
                initialTracksEntities.isNotEmpty() -> initialTracksEntities.map { it.toModel() }
                serverTracksCount > 0 -> dao.getTracksDeltaForServer(serverId, limit = CATALOG_ENTITY_LIMIT, offset = 0).map { it.toModel() }
                dao.getTotalIndexedTracksCount() > 0 -> dao.getAllIndexedTracksDelta(limit = CATALOG_ENTITY_LIMIT, offset = 0).map { it.toModel() }
                cachedRecent.isNotEmpty() -> cachedRecent
                favTracks.isNotEmpty() -> favTracks
                savedPlaylistTracks.isNotEmpty() -> savedPlaylistTracks
                else -> playHistoryFlow.value.map { it.toModel() }
            }
            val initialTracks = rawInitialTracks.map { trk ->
                val enriched = SmartShuffleEngine.enrichTrackWithHabit(trk, habitsMap[trk.ratingKey.ifBlank { trk.id }])
                if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
            }

            // Recently added / recently played (merged with Room offline metadata cache)
            val recentAdded = dao.getRecentlyAddedTracks(serverId, sectionsList, 50)
                .ifEmpty { dao.getRecentlyAddedTracksForServer(serverId, 50) }
                .ifEmpty { dao.getAllRecentlyAddedTracks(50) }
                .map { it.toModel() }
                .ifEmpty { initialTracks.take(30) }

            val serverRecentPlayed = dao.getRecentlyPlayedTracks(serverId, sectionsList, 50)
                .ifEmpty { dao.getRecentlyPlayedTracksForServer(serverId, 50) }
                .ifEmpty { dao.getAllRecentlyPlayedIndexedTracks(50) }
                .map { it.toModel() }

            val historyTracks = playHistoryFlow.value.take(40).map { it.toModel() }
            val recentPlayed = (cachedRecent + serverRecentPlayed + historyTracks)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
                .take(100)

            val effectiveTotalCount = if (_searchQuery.value.isBlank() && initialTracks.isNotEmpty()) {
                initialTracks.size
            } else if (totalTracks > 0) {
                totalTracks
            } else {
                initialTracks.size
            }
            _indexedCount.value = effectiveTotalCount
            if (!_isIndexing.value || _estimatedTotalTracks.value < effectiveTotalCount) {
                _estimatedTotalTracks.value = effectiveTotalCount
            }

            _tracks.value = initialTracks
            if (_searchQuery.value.isBlank() && initialTracks.isNotEmpty()) {
                _wholeLibraryIndex.value = initialTracks
                playerManager.updateLibraryCatalog(initialTracks)
            }
            _hasMoreTracks.value = false
            _recentlyAddedTracks.value = recentAdded
            _recentlyPlayedTracks.value = recentPlayed

            // IMMEDIATELY build & publish Sonic Mixes before any secondary album/artist or backfill queries
            val immediateMixes = buildPlexampZuneMixes(
                allTracks = initialTracks,
                recentAdded = recentAdded,
                recentPlayed = recentPlayed,
                habitsMap = habitsMap,
                favoriteTracks = favTracks
            )
            if (immediateMixes.isNotEmpty()) {
                _quickMixes.value = immediateMixes
            }

            // Load albums & artists with full fallback to all indexed albums/artists and in-memory track derivation guarantee
            val albumsEntities = dao.getAlbumsDelta(serverId, sectionsList, limit = CATALOG_ENTITY_LIMIT, offset = 0)
                .ifEmpty { dao.getAlbumsDeltaForServer(serverId, limit = CATALOG_ENTITY_LIMIT, offset = 0) }
                .ifEmpty { dao.getAllIndexedAlbumsDelta(limit = CATALOG_ENTITY_LIMIT, offset = 0) }
            val albumsList = albumsEntities.map { it.toModel() }.ifEmpty {
                deriveAlbumsFromTracks(initialTracks)
            }
            _albums.value = albumsList

            val artistsEntities = dao.getArtistsDelta(serverId, sectionsList, limit = CATALOG_ENTITY_LIMIT, offset = 0)
                .ifEmpty { dao.getArtistsDeltaForServer(serverId, limit = CATALOG_ENTITY_LIMIT, offset = 0) }
                .ifEmpty { dao.getAllIndexedArtistsDelta(limit = CATALOG_ENTITY_LIMIT, offset = 0) }
            val artistsList = artistsEntities.map { it.toModel() }.ifEmpty {
                deriveArtistsFromTracksAndAlbums(initialTracks, albumsList)
            }
            _artists.value = artistsList

            val recentAlbums = offlineMetadataRepository.getCachedRecentlyAddedAlbums(
                serverId = serverId,
                sectionIds = sectionsList,
                limit = 60
            ).ifEmpty {
                albumsList.sortedWith(
                    compareByDescending<Album> { it.addedAt }
                        .thenByDescending { it.year }
                ).take(60)
            }
            _recentlyAddedAlbums.value = recentAlbums

            // Ensure Sonic Mixes also populate if tracks were empty but albums are already indexed
            if (_quickMixes.value.isEmpty()) {
                _quickMixes.value = buildPlexampZuneMixes(
                    allTracks = initialTracks,
                    recentAdded = recentAdded,
                    recentPlayed = recentPlayed,
                    habitsMap = habitsMap,
                    favoriteTracks = favTracks,
                    fallbackAlbums = recentAlbums.ifEmpty { albumsList }
                )
            }

            // Dynamic playlists (Favorites + Recent Crates + Offline Recently Played)
            val plList = mutableListOf<Playlist>()
            if (favTracks.isNotEmpty()) {
                plList.add(
                    Playlist(
                        id = "pl-favorites",
                        title = "Favorite Tracks",
                        description = "${favTracks.size} loved songs from your Plex library",
                        trackCount = favTracks.size,
                        durationTotalMs = favTracks.sumOf { it.durationMs },
                        thumbUrl = favTracks.firstOrNull()?.thumbUrl.orEmpty(),
                        tracks = favTracks,
                        isSystemPlaylist = true
                    )
                )
            }
            if (recentPlayed.isNotEmpty()) {
                plList.add(
                    Playlist(
                        id = "pl-offline-recent-cache",
                        title = "Offline Recently Played",
                        description = "${recentPlayed.size} recently played songs cached in Room for offline browsing",
                        trackCount = recentPlayed.size,
                        durationTotalMs = recentPlayed.sumOf { it.durationMs },
                        thumbUrl = recentPlayed.firstOrNull()?.thumbUrl.orEmpty(),
                        tracks = recentPlayed,
                        isSystemPlaylist = true
                    )
                )
            }
            if (recentAdded.isNotEmpty()) {
                plList.add(
                    Playlist(
                        id = "pl-recent",
                        title = "Recently Added",
                        description = "Latest imports added to ${_serverConfig.value.serverName.ifBlank { "your Plex library" }}",
                        trackCount = recentAdded.size,
                        durationTotalMs = recentAdded.sumOf { it.durationMs },
                        thumbUrl = recentAdded.firstOrNull()?.thumbUrl.orEmpty(),
                        tracks = recentAdded,
                        isSystemPlaylist = true
                    )
                )
            }
            val trackLookupByKey = initialTracks.associateBy { it.ratingKey.ifBlank { it.id } }
            val mergedPlaylists = playlistStorage.mergeWithSystemPlaylists(plList).map { pl ->
                val enrichedPlTracks = pl.tracks.map { t ->
                    val key = t.ratingKey.ifBlank { t.id }
                    trackLookupByKey[key] ?: t
                }
                if (enrichedPlTracks != pl.tracks) {
                    pl.copy(
                        tracks = enrichedPlTracks,
                        trackCount = enrichedPlTracks.size,
                        durationTotalMs = enrichedPlTracks.sumOf { it.durationMs }
                    )
                } else {
                    pl
                }
            }
            _playlists.value = mergedPlaylists

            // Only run SQLite backfill if albums or artists tables were empty in Room
            if (!isFromLiveSyncProgress && !_isIndexing.value && (albumsEntities.isEmpty() || artistsEntities.isEmpty()) && serverTracksCount > 0) {
                runCatching {
                    dao.backfillAlbumsFromTracks(serverId)
                    dao.backfillArtistsFromTracks(serverId)
                }
            }

            // If active server has never been synced yet and has 0 indexed tracks, trigger ONE initial full sync;
            // never re-trigger automatically after a sync already completed with 0 tracks (prevents empty-library loops).
            if (!isFromLiveSyncProgress && _serverConfig.value.isConnected && _isNetworkAvailable.value && !_isIndexing.value) {
                val lastSyncMs = _activeAccount.value?.lastSyncedAt ?: 0L
                if (totalTracks == 0) {
                    if (lastSyncMs == 0L && _serverConfig.value.hasMusicLibraries && autoSyncedServerIds.add(serverId)) {
                        hasTriggeredInitialDeltaSync = true
                        rescanAndIndexActiveServer(clearPreviousIndex = false, deltaOnly = false)
                    }
                } else if (
                    !hasTriggeredInitialDeltaSync &&
                    PlexSyncScheduler.isWithinNightSyncWindow() &&
                    (lastSyncMs == 0L || System.currentTimeMillis() - lastSyncMs >= 15 * 60 * 1000L)
                ) {
                    hasTriggeredInitialDeltaSync = true
                    triggerQuickDeltaSync()
                }
            }

            if (_isNetworkAvailable.value && !isFromLiveSyncProgress && !hasTriggeredArtworkEnrich) {
                hasTriggeredArtworkEnrich = true
                enrichCatalogMissingArtworkInBackground()
            }
        }
    }

    /**
     * Standard Pull-to-Refresh action for any page:
     * Reloads the active catalog from Room, refreshes local storage metrics, and triggers
     * an incremental Plex delta sync when connected so newly added music appears immediately.
     */
    fun refreshPageContent(section: PivotSection? = null) {
        if (_isRefreshingPage.value) return
        _isRefreshingPage.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                playerManager.storageManager.refreshStorageVolumes()
                val active = _activeAccount.value
                if (_manualOfflineBrowse.value || active == null) {
                    applyOfflineCachedCatalog()
                } else {
                    reloadActiveServerDelta(
                        serverId = active.id,
                        selectedSectionIds = active.selectedSectionIds,
                        isFromLiveSyncProgress = false
                    )
                    if (_serverConfig.value.isConnected && _isNetworkAvailable.value && !_isIndexing.value) {
                        triggerQuickDeltaSync()
                    }
                }
                delay(320L)
            } finally {
                _isRefreshingPage.value = false
            }
        }
    }

    /**
     * Delta load: appends the next page of tracks into memory as the user scrolls,
     * maintaining smooth performance and bounded memory consumption even with 50k tracks.
     */
    fun loadMoreTracksDelta() {
        if (_isLoadingDelta.value || !_hasMoreTracks.value || _searchQuery.value.isNotBlank() || _manualOfflineBrowse.value) return
        val active = _activeAccount.value

        _isLoadingDelta.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val currentOffset = _tracks.value.size
            val nextBatchEntities = if (active != null) {
                val sectionsList = active.selectedSectionIds.toList().ifEmpty {
                    active.availableSections.map { it.first }.ifEmpty { listOf("1") }
                }
                dao.getTracksDelta(active.id, sectionsList, limit = DELTA_PAGE_SIZE, offset = currentOffset)
                    .ifEmpty { dao.getTracksDeltaForServer(active.id, limit = DELTA_PAGE_SIZE, offset = currentOffset) }
                    .ifEmpty { dao.getAllIndexedTracksDelta(limit = DELTA_PAGE_SIZE, offset = currentOffset) }
            } else {
                dao.getAllIndexedTracksDelta(limit = DELTA_PAGE_SIZE, offset = currentOffset)
            }
            val nextBatch = nextBatchEntities.map { it.toModel() }

            if (nextBatch.isNotEmpty()) {
                _tracks.update { (it + nextBatch).distinctBy { trk -> trk.ratingKey.ifBlank { trk.id } } }
                _wholeLibraryIndex.update { (it + nextBatch).distinctBy { trk -> trk.ratingKey.ifBlank { trk.id } } }
                val total = if (active != null) {
                    val sectionsList = active.selectedSectionIds.toList().ifEmpty {
                        active.availableSections.map { it.first }.ifEmpty { listOf("1") }
                    }
                    dao.getTrackCountForSections(active.id, sectionsList)
                        .coerceAtLeast(dao.getTrackCountForServer(active.id))
                        .coerceAtLeast(dao.getTotalIndexedTracksCount())
                } else {
                    dao.getTotalIndexedTracksCount()
                }
                _hasMoreTracks.value = (currentOffset + nextBatch.size) < total
            } else {
                _hasMoreTracks.value = false
            }
            _isLoadingDelta.value = false
        }
    }

    private suspend fun loadAllCatalogTrackEntities(
        serverId: String,
        sectionsList: List<String>,
        sectionTracksCount: Int,
        serverTracksCount: Int
    ): List<com.example.data.local.IndexedTrackEntity> {
        val pageSize = 2500
        val accumulated = ArrayList<com.example.data.local.IndexedTrackEntity>(
            maxOf(sectionTracksCount, serverTracksCount, 128).coerceAtMost(CATALOG_ENTITY_LIMIT)
        )
        val seenKeys = HashSet<String>()
        val useSectionScope = sectionsList.isNotEmpty() && sectionTracksCount > 0 && sectionTracksCount >= serverTracksCount
        val useServerScope = serverTracksCount > 0

        var offset = 0
        while (offset < CATALOG_ENTITY_LIMIT) {
            val batch = when {
                useSectionScope -> dao.getTracksDelta(serverId, sectionsList, limit = pageSize, offset = offset)
                useServerScope -> dao.getTracksDeltaForServer(serverId, limit = pageSize, offset = offset)
                else -> dao.getAllIndexedTracksDelta(limit = pageSize, offset = offset)
            }
            if (batch.isEmpty()) break
            for (entity in batch) {
                if (seenKeys.add(entity.ratingKey)) {
                    accumulated.add(entity)
                }
            }
            if (batch.size < pageSize) break
            offset += batch.size
        }

        // If section-scoped query unexpectedly returned fewer rows than serverTracksCount, top up from server scope
        if (accumulated.size < serverTracksCount) {
            var srvOffset = accumulated.size
            while (srvOffset < CATALOG_ENTITY_LIMIT) {
                val batch = dao.getTracksDeltaForServer(serverId, limit = pageSize, offset = srvOffset)
                if (batch.isEmpty()) break
                for (entity in batch) {
                    if (seenKeys.add(entity.ratingKey)) {
                        accumulated.add(entity)
                    }
                }
                if (batch.size < pageSize) break
                srvOffset += batch.size
            }
        }

        // If still empty while indexed_tracks has rows under another serverId, fall back to all indexed tracks
        if (accumulated.isEmpty()) {
            var allOffset = 0
            while (allOffset < CATALOG_ENTITY_LIMIT) {
                val batch = dao.getAllIndexedTracksDelta(limit = pageSize, offset = allOffset)
                if (batch.isEmpty()) break
                for (entity in batch) {
                    if (seenKeys.add(entity.ratingKey)) {
                        accumulated.add(entity)
                    }
                }
                if (batch.size < pageSize) break
                allOffset += batch.size
            }
        }

        return accumulated
    }

    /**
     * Ensures the full track catalog is loaded for Alphabet Jump Grid navigation without truncating
     * the in-memory track list to a single letter window.
     */
    fun jumpToLetter(letter: Char) {
        val active = _activeAccount.value
        if (_tracks.value.isEmpty() && active != null) {
            reloadActiveServerDelta(active.id, active.selectedSectionIds)
        }
        _hasMoreTracks.value = false
        _isLoadingDelta.value = false
    }

    /**
     * Executes real-time search directly in Room SQLite (including presynced & offline cached metadata),
     * restoring the full catalog from [_wholeLibraryIndex] or Room when the search query is cleared.
     */
    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        val active = _activeAccount.value
        viewModelScope.launch(Dispatchers.IO) {
            val favoriteKeys = dao.getFavoriteRatingKeys().toHashSet()
            val habitsMap = offlineMetadataRepository.getListeningHabitsMap()

            if (active == null || isOfflineBrowseMode.value) {
                val cached = offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                val rawMatches = if (query.isBlank()) {
                    val presynced = loadAllCatalogTrackEntities(
                        serverId = "",
                        sectionsList = emptyList(),
                        sectionTracksCount = 0,
                        serverTracksCount = 0
                    ).map { it.toModel() }
                    (presynced + cached).distinctBy { it.ratingKey.ifBlank { it.id } }
                } else {
                    val q = query.trim()
                    val indexedMatches = dao.searchAllIndexedTracksDelta(q, limit = CATALOG_ENTITY_LIMIT).map { it.toModel() }
                    val cachedMatches = cached.filter {
                        it.title.contains(q, ignoreCase = true) ||
                            it.artist.contains(q, ignoreCase = true) ||
                            it.album.contains(q, ignoreCase = true) ||
                            it.genre.contains(q, ignoreCase = true)
                    }
                    (indexedMatches + cachedMatches).distinctBy { it.ratingKey.ifBlank { it.id } }
                }
                val enrichedMatches = rawMatches.map { trk ->
                    val enriched = SmartShuffleEngine.enrichTrackWithHabit(trk, habitsMap[trk.ratingKey.ifBlank { trk.id }])
                    if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
                }
                _tracks.value = enrichedMatches
                if (query.isBlank() && enrichedMatches.isNotEmpty()) {
                    _wholeLibraryIndex.value = enrichedMatches
                }
                _hasMoreTracks.value = false
                return@launch
            }

            val sectionsList = active.selectedSectionIds.toList().ifEmpty {
                active.availableSections.map { it.first }.ifEmpty { listOf("1") }
            }
            if (query.isBlank()) {
                val sectionTracksCount = dao.getTrackCountForSections(active.id, sectionsList)
                val serverTracksCount = dao.getTrackCountForServer(active.id)
                val resetBatch = loadAllCatalogTrackEntities(
                    serverId = active.id,
                    sectionsList = sectionsList,
                    sectionTracksCount = sectionTracksCount,
                    serverTracksCount = serverTracksCount
                )
                val models = resetBatch.map { it.toModel() }.ifEmpty {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                }
                val enrichedModels = models.map { trk ->
                    val enriched = SmartShuffleEngine.enrichTrackWithHabit(trk, habitsMap[trk.ratingKey.ifBlank { trk.id }])
                    if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
                }
                _tracks.value = enrichedModels
                if (enrichedModels.isNotEmpty()) {
                    _wholeLibraryIndex.value = enrichedModels
                    _indexedCount.value = enrichedModels.size
                }
                _hasMoreTracks.value = false
            } else {
                val q = query.trim()
                val results = dao.searchTracksDelta(active.id, sectionsList, q, limit = CATALOG_ENTITY_LIMIT)
                    .ifEmpty { dao.searchTracksDeltaForServer(active.id, q, limit = CATALOG_ENTITY_LIMIT) }
                    .ifEmpty { dao.searchAllIndexedTracksDelta(q, limit = CATALOG_ENTITY_LIMIT) }
                _tracks.value = results.map { it.toModel() }.map { trk ->
                    val enriched = SmartShuffleEngine.enrichTrackWithHabit(trk, habitsMap[trk.ratingKey.ifBlank { trk.id }])
                    if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
                }
                _hasMoreTracks.value = false
            }
        }
    }

    /**
     * Switches the active Plex server account.
     * Preserves all other servers' cached libraries in Room SQLite without deletion.
     * Immediately loads the newly selected server's cached tracks, albums, and artists into memory (0ms delay).
     * If the switched server has 0 cached tracks, automatically starts caching its whole library.
     */
    fun switchActiveAccount(serverId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _isConnecting.value = false
            _isIndexing.value = false
            activeSyncJob?.cancel()

            serverStorage.setActiveServerId(serverId)
            dao.setActiveServer(serverId)
            val srv = dao.getServerById(serverId)
                ?: serverStorage.getAllServers().firstOrNull { it.id == serverId }

            if (srv != null) {
                OnlineArtworkClient.updateActivePlexCredentials(srv.serverUrl, srv.token)
                val srvTrackCount = dao.getTrackCountForServer(srv.id)
                val acc = srv.toAccount(srvTrackCount)
                val srvConfig = srv.toConfig()
                _activeAccount.value = acc
                _serverConfig.value = srvConfig
                _availableMusicSections.value = acc.availableSections
                _connectionStatusMessage.value = if (!srvConfig.hasMusicLibraries) {
                    buildNoMusicLibraryMessage(srv.name)
                } else {
                    "Switched to ${srv.name}"
                }

                // 1. Immediately load the new server's cached library from Room SQLite (0ms delay)
                reloadActiveServerDelta(srv.id, acc.selectedSectionIds)

                // 2. If new server has 0 tracks cached, check it at most once automatically (never looping)
                if (srvTrackCount == 0 && srv.serverUrl.isNotBlank() && autoSyncedServerIds.add(srv.id)) {
                    rescanAndIndexActiveServer(clearPreviousIndex = false, deltaOnly = false, manualUserRequest = false)
                } else if (srvTrackCount > 0 && _isNetworkAvailable.value && PlexSyncScheduler.isWithinNightSyncWindow()) {
                    // 3. Otherwise run a quiet background delta check only during night hours
                    triggerQuickDeltaSync(manualUserRequest = false)
                }

                if (srv.backgroundSyncEnabled) {
                    try {
                        PlexSyncScheduler.schedulePeriodicBackgroundSync(getApplication())
                    } catch (_: Exception) {}
                }
            }
        }
    }

    /**
     * Toggles inclusion of a music library section for a server.
     */
    fun toggleLibrarySection(serverId: String, sectionId: String) {
        viewModelScope.launch {
            val server = dao.getServerById(serverId)
                ?: serverStorage.getAllServers().firstOrNull { it.id == serverId }
                ?: return@launch
            val currentSelected = server.selectedSectionIds.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableSet()

            if (currentSelected.contains(sectionId)) {
                if (currentSelected.size > 1) {
                    currentSelected.remove(sectionId)
                }
            } else {
                currentSelected.add(sectionId)
            }

            val newSerialized = currentSelected.joinToString(",")
            serverStorage.updateSelectedSections(serverId, newSerialized)
            dao.updateServerSelectedSections(serverId, newSerialized)

            if (server.isActive) {
                reloadActiveServerDelta(serverId, currentSelected)
                // Kick off sync for updated library selection
                rescanAndIndexActiveServer(clearPreviousIndex = false)
            }
        }
    }

    /**
     * Removes/disconnects a Plex server account permanently from App Data and Room SQLite.
     * Purges only the records associated with this specific serverId, leaving all other
     * servers' cached libraries intact.
     */
    fun removeAccount(serverId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val wasActive = _activeAccount.value?.id == serverId
            serverStorage.removeServer(serverId)
            musicLibraryRepository.deleteServer(serverId)
            _connectionStatusMessage.value = "Removed server account"

            if (wasActive) {
                val nextServer = dao.getActiveServer()
                    ?: dao.getAllServers().firstOrNull()
                    ?: serverStorage.getActiveServer()
                if (nextServer != null) {
                    switchActiveAccount(nextServer.id)
                } else {
                    _activeAccount.value = null
                    _serverConfig.value = PlexServerConfig()
                    _availableMusicSections.value = emptyList()
                    applyOfflineCachedCatalog()
                }
            }
        }
    }

    /**
     * Connects a new Plex Media Server account (via URL + Token).
     */
    fun connectNewServer(url: String, token: String, initialSectionId: String? = null) {
        viewModelScope.launch {
            _isConnecting.value = true
            _connectionStatusMessage.value = "Connecting to Plex server..."

            val (cleanUrl, cleanToken) = PlexApiClient.extractUrlAndToken(url, token)

            val result = plexClient.testConnection(cleanUrl, cleanToken)
            if (!result.success) {
                _isConnecting.value = false
                _connectionStatusMessage.value = "Connection failed: ${result.errorMessage ?: "Check URL and Token"}"
                return@launch
            }

            val resolvedUrl = result.resolvedUrl.ifBlank { cleanUrl }
            val existingServers = withContext(Dispatchers.IO) {
                (dao.getAllServers() + serverStorage.getAllServers()).distinctBy { it.id }
            }
            val matchingExisting = existingServers.firstOrNull {
                PlexApiClient.normalizeServerUrl(it.serverUrl).equals(resolvedUrl, ignoreCase = true) ||
                    (result.serverName.isNotBlank() && it.name.equals(result.serverName, ignoreCase = true))
            }

            val serverId = matchingExisting?.id
                ?: "srv_${resolvedUrl.replace(Regex("[^a-zA-Z0-9]"), "_")}"
            val sections = result.musicSections
            val hasMusicLibraries = sections.isNotEmpty()
            val validExistingSections = matchingExisting?.selectedSectionIds
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { secId -> secId.isNotEmpty() && sections.any { it.first == secId } }
                ?.joinToString(",")
                ?.takeIf { it.isNotBlank() }
            val selectedSecId = if (hasMusicLibraries) {
                initialSectionId
                    ?.takeIf { it.isNotBlank() && sections.any { s -> s.first == it } }
                    ?: validExistingSections
                    ?: sections.first().first
            } else {
                ""
            }
            val sectionsJson = PlexServerEntity.serializeSections(sections)
            val displayServerName = resolveBestServerName(result.serverName, matchingExisting?.name.orEmpty())

            val newEntity = PlexServerEntity(
                id = serverId,
                name = displayServerName,
                serverUrl = resolvedUrl,
                token = cleanToken,
                selectedSectionIds = selectedSecId,
                availableSectionsJson = sectionsJson,
                isActive = true,
                backgroundSyncEnabled = matchingExisting?.backgroundSyncEnabled ?: true,
                lastSyncedAt = if (hasMusicLibraries) (matchingExisting?.lastSyncedAt ?: 0L) else System.currentTimeMillis()
            )

            // Save immediately in persistent App Data (SharedPreferences) and Room
            serverStorage.saveServer(newEntity)
            serverStorage.setActiveServerId(serverId)

            withContext(Dispatchers.IO) {
                dao.deactivateAllServers()
                dao.upsertServer(newEntity)
                dao.consolidateOrphanedLibraryToServer(serverId)
            }

            val existingCount = withContext(Dispatchers.IO) { dao.getTrackCountForServer(serverId) }
            val newAcc = newEntity.toAccount(existingCount)
            _activeAccount.value = newAcc
            _serverConfig.value = newEntity.toConfig()
            _availableMusicSections.value = newAcc.availableSections
            autoSyncedServerIds.add(serverId)

            _isConnecting.value = false
            if (hasMusicLibraries) {
                _connectionStatusMessage.value = "Connected to ${newEntity.name}! Syncing music library..."
                rescanAndIndexActiveServer(clearPreviousIndex = false)
                PlexSyncScheduler.schedulePeriodicBackgroundSync(getApplication())
            } else {
                _isIndexing.value = false
                _indexedCount.value = 0
                _estimatedTotalTracks.value = 0
                _connectionStatusMessage.value = buildNoMusicLibraryMessage(newEntity.name, result.nonMusicSections)
                reloadActiveServerDelta(serverId, emptySet(), isFromLiveSyncProgress = false)
            }
        }
    }

    /**
     * Triggers a fast incremental delta sync (addedAt:desc newest-first) to quickly pick up
     * newly added tracks, albums, and artists from the active Plex Media Server without rescanning the full catalog.
     */
    fun triggerQuickDeltaSync(manualUserRequest: Boolean = false) {
        rescanAndIndexActiveServer(
            clearPreviousIndex = false,
            deltaOnly = true,
            forceFullScan = false,
            manualUserRequest = manualUserRequest
        )
    }

    /**
     * Rescans and indexes the selected libraries of the active Plex Media Server.
     * Runs an immediate in-process coroutine sync with live UI progress and delta reloads,
     * while also scheduling WorkManager (with internet connectivity verification & exponential backoff)
     * for background continuity.
     */
    fun rescanAndIndexActiveServer(
        clearPreviousIndex: Boolean = false,
        deltaOnly: Boolean = false,
        forceFullScan: Boolean = false,
        manualUserRequest: Boolean = false
    ) {
        // Do not let an automatic background delta check interrupt an already-running sync job,
        // but always honor an explicit manual user Update or Full Refresh tap
        if (deltaOnly && !manualUserRequest && activeSyncJob?.isActive == true) {
            return
        }
        if (manualUserRequest || !deltaOnly) {
            _manualOfflineBrowse.value = false
        }
        lastSyncStartedAtMs = System.currentTimeMillis()
        _isIndexing.value = true

        activeSyncJob?.cancel()
        activeSyncJob = viewModelScope.launch(Dispatchers.IO) {
            val activeEntity = dao.getActiveServer()
                ?: serverStorage.getActiveServer()
                ?: dao.getAllServers().firstOrNull()

            if (activeEntity == null) {
                _isIndexing.value = false
                _connectionStatusMessage.value = "Cannot resync: no Plex Media Server connected"
                applyOfflineCachedCatalog()
                return@launch
            }

            autoSyncedServerIds.add(activeEntity.id)

            if (_activeAccount.value == null) {
                val count = dao.getTrackCountForServer(activeEntity.id)
                val acc = activeEntity.toAccount(count)
                _activeAccount.value = acc
                _serverConfig.value = activeEntity.toConfig()
                _availableMusicSections.value = acc.availableSections
            }

            val activeAcc = _activeAccount.value
            val sectionsStr = activeAcc?.selectedSectionIds?.joinToString(",")?.ifEmpty {
                activeAcc.availableSections.joinToString(",") { it.first }
            } ?: activeEntity.selectedSectionIds

            _connectionStatusMessage.value = when {
                forceFullScan -> "Full refresh: scanning all music on ${activeEntity.name}..."
                deltaOnly -> "Checking ${activeEntity.name} for newly added music..."
                else -> "Syncing music library from ${activeEntity.name}..."
            }

            var lastReloadedTracks = -1
            var lastReloadedAlbums = -1
            var lastReloadedArtists = -1
            var lastReloadedDeltaNew = -1
            var lastReloadTimeMs = 0L

            // Run direct in-process sync first so UI updates immediately without WorkManager lock contention
            val outcome = PlexLibrarySyncWorker.performServerSync(
                dao = dao,
                serverStorage = serverStorage,
                plexClient = plexClient,
                serverIdInput = activeEntity.id,
                serverUrlInput = activeEntity.serverUrl,
                tokenInput = activeEntity.token,
                sectionsInput = sectionsStr,
                clearPreviousIndex = clearPreviousIndex,
                deltaOnly = deltaOnly,
                forceFullScan = forceFullScan,
                triggerServerRefresh = manualUserRequest || forceFullScan,
                onProgress = { prog ->
                    _isIndexing.value = true
                    if (prog.indexedCount > 0) {
                        _indexedCount.value = prog.indexedCount
                    }
                    if (prog.estimatedTotal > 0) {
                        _estimatedTotalTracks.value = prog.estimatedTotal
                    }
                    if (prog.statusMessage.isNotBlank()) {
                        _connectionStatusMessage.value = prog.statusMessage
                    }
                    val nowMs = System.currentTimeMillis()
                    if (
                        nowMs - lastReloadTimeMs >= 1000L && (
                            (prog.indexedCount > 0 && prog.indexedCount != lastReloadedTracks) ||
                                (prog.albumsCount > 0 && prog.albumsCount != lastReloadedAlbums) ||
                                (prog.artistsCount > 0 && prog.artistsCount != lastReloadedArtists) ||
                                (prog.deltaNewTracksCount > 0 && prog.deltaNewTracksCount != lastReloadedDeltaNew)
                            )
                    ) {
                        lastReloadTimeMs = nowMs
                        lastReloadedTracks = prog.indexedCount
                        lastReloadedAlbums = prog.albumsCount
                        lastReloadedArtists = prog.artistsCount
                        lastReloadedDeltaNew = prog.deltaNewTracksCount
                        val updatedServer = dao.getServerById(prog.serverId) ?: activeEntity
                        val updatedAcc = updatedServer.toAccount(prog.indexedCount)
                        _activeAccount.value = updatedAcc
                        _serverConfig.value = updatedServer.toConfig()
                        _availableMusicSections.value = updatedAcc.availableSections
                        reloadActiveServerDelta(
                            serverId = updatedServer.id,
                            selectedSectionIds = updatedAcc.selectedSectionIds,
                            isFromLiveSyncProgress = true
                        )
                    }
                }
            )

            // If in-process sync failed due to network unavailability, enqueue WorkManager retry with exponential backoff
            if (!outcome.success && !outcome.skipped) {
                PlexSyncScheduler.enqueueImmediateSync(
                    context = getApplication(),
                    serverId = activeEntity.id,
                    serverUrl = activeEntity.serverUrl,
                    token = activeEntity.token,
                    sections = sectionsStr,
                    clearPreviousIndex = false,
                    deltaOnly = deltaOnly
                )
            }

            _isIndexing.value = false
            _indexedCount.value = outcome.indexedCount
            _estimatedTotalTracks.value = outcome.estimatedTotal.coerceAtLeast(outcome.indexedCount)
            if (outcome.statusMessage.isNotBlank()) {
                _connectionStatusMessage.value = outcome.statusMessage
            }

            // Refresh active account state and reload full catalog from Room
            val refreshedEntity = dao.getServerById(activeEntity.id)
                ?: dao.getActiveServer()
                ?: serverStorage.getActiveServer()
                ?: activeEntity
            val finalCount = dao.getTrackCountForServer(refreshedEntity.id)
                .coerceAtLeast(dao.getTotalIndexedTracksCount())
            val refreshedAcc = refreshedEntity.toAccount(finalCount)
            _activeAccount.value = refreshedAcc
            _serverConfig.value = refreshedEntity.toConfig()
            _availableMusicSections.value = refreshedAcc.availableSections

            val allServerEntities = dao.getAllServers()
            if (allServerEntities.isNotEmpty()) {
                _accounts.value = allServerEntities.map { srv ->
                    srv.toAccount(dao.getTrackCountForServer(srv.id).coerceAtLeast(if (srv.id == refreshedEntity.id) finalCount else 0))
                }
            }

            reloadActiveServerDelta(refreshedEntity.id, refreshedAcc.selectedSectionIds, isFromLiveSyncProgress = false)
            scheduleBackupSnapshot(delayMs = 500L)
        }
    }

    fun toggleBackgroundSync(enabled: Boolean) {
        val active = _activeAccount.value ?: return
        viewModelScope.launch {
            serverStorage.updateBackgroundSync(active.id, enabled)
            dao.updateServerBackgroundSync(active.id, enabled)
            if (enabled) {
                PlexSyncScheduler.schedulePeriodicBackgroundSync(getApplication())
            } else {
                PlexSyncScheduler.cancelPeriodicBackgroundSync(getApplication())
            }
        }
    }

    /**
     * Observes WorkManager sync status and refreshes in-memory catalog both during
     * incremental progress and upon completion.
     */
    private fun observeWorkManagerSyncStatus() {
        viewModelScope.launch {
            try {
                var lastReloadedTrackCount = -1
                var lastReloadedAlbumCount = -1
                var lastReloadedArtistCount = -1

                PlexSyncScheduler.observeSyncWorkInfos(getApplication()).collectLatest { workInfos ->
                    val runningWork = workInfos.firstOrNull { it.state == WorkInfo.State.RUNNING }
                    if (runningWork != null) {
                        val prog = runningWork.progress
                        val msg = prog.getString(PlexLibrarySyncWorker.KEY_STATUS_MESSAGE)
                        val count = prog.getInt(PlexLibrarySyncWorker.KEY_INDEXED_COUNT, _indexedCount.value)
                        val total = prog.getInt(PlexLibrarySyncWorker.KEY_ESTIMATED_TOTAL, _estimatedTotalTracks.value)
                        val artistsCount = prog.getInt(PlexLibrarySyncWorker.KEY_ARTISTS_COUNT, 0)
                        val albumsCount = prog.getInt(PlexLibrarySyncWorker.KEY_ALBUMS_COUNT, 0)
                        _isIndexing.value = true
                        if (count > 0) _indexedCount.value = count
                        if (total > 0) _estimatedTotalTracks.value = total
                        if (!msg.isNullOrBlank()) {
                            _connectionStatusMessage.value = msg
                        }

                        // Refresh catalog live as artists, albums, and song batches are indexed
                        if (
                            (count > 0 && count != lastReloadedTrackCount) ||
                            (albumsCount > 0 && albumsCount != lastReloadedAlbumCount) ||
                            (artistsCount > 0 && artistsCount != lastReloadedArtistCount)
                        ) {
                            lastReloadedTrackCount = count
                            lastReloadedAlbumCount = albumsCount
                            lastReloadedArtistCount = artistsCount
                            _activeAccount.value?.let { acc ->
                                reloadActiveServerDelta(acc.id, acc.selectedSectionIds)
                            }
                        }
                    } else if (activeSyncJob?.isActive != true) {
                        val succeededWork = workInfos
                            .filter { it.state == WorkInfo.State.SUCCEEDED }
                            .maxByOrNull { it.outputData.getLong(PlexLibrarySyncWorker.KEY_COMPLETED_AT, 0L) }
                        val failedWork = workInfos.firstOrNull { it.state == WorkInfo.State.FAILED }

                        if (succeededWork != null) {
                            val completedAt = succeededWork.outputData.getLong(PlexLibrarySyncWorker.KEY_COMPLETED_AT, 0L)
                            if (completedAt >= lastSyncStartedAtMs || lastSyncStartedAtMs == 0L) {
                                _isIndexing.value = false
                                val outMsg = succeededWork.outputData.getString(PlexLibrarySyncWorker.KEY_STATUS_MESSAGE)
                                val outCount = succeededWork.outputData.getInt(PlexLibrarySyncWorker.KEY_INDEXED_COUNT, 0)
                                if (outCount > 0) {
                                    _indexedCount.value = outCount
                                    _estimatedTotalTracks.value = outCount
                                }
                                if (!outMsg.isNullOrBlank()) {
                                    _connectionStatusMessage.value = outMsg
                                }
                                _activeAccount.value?.let { acc ->
                                    reloadActiveServerDelta(acc.id, acc.selectedSectionIds)
                                }
                            }
                        } else if (failedWork != null && workInfos.none { it.state == WorkInfo.State.ENQUEUED }) {
                            _isIndexing.value = false
                            val failMsg = failedWork.outputData.getString(PlexLibrarySyncWorker.KEY_STATUS_MESSAGE)
                            if (!failMsg.isNullOrBlank()) {
                                _connectionStatusMessage.value = failMsg
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Observes WorkManager background jobs for `FavoriteAlbumsLyricsPrefetchWorker` and
     * synchronizes newly pre-fetched lyrics from Room SQLite into in-memory track lists.
     */
    private fun observeLyricsPrefetchWorkStatus() {
        viewModelScope.launch {
            try {
                LyricsPrefetchScheduler.observeLyricsPrefetchWorkInfos(getApplication())
                    .collectLatest { workInfos ->
                        val runningWork = workInfos.firstOrNull { it.state == WorkInfo.State.RUNNING }
                        if (runningWork != null) {
                            _isPrefetchingLyrics.value = true
                            val msg = runningWork.progress.getString(FavoriteAlbumsLyricsPrefetchWorker.KEY_STATUS_MESSAGE)
                            if (!msg.isNullOrBlank()) {
                                _lyricsPrefetchStatusMessage.value = msg
                            }
                        } else {
                            _isPrefetchingLyrics.value = false
                            val succeeded = workInfos
                                .filter { it.state == WorkInfo.State.SUCCEEDED }
                                .maxByOrNull { it.outputData.getLong(FavoriteAlbumsLyricsPrefetchWorker.KEY_COMPLETED_AT, 0L) }
                            if (succeeded != null) {
                                val msg = succeeded.outputData.getString(FavoriteAlbumsLyricsPrefetchWorker.KEY_STATUS_MESSAGE)
                                val prefetchedCount = succeeded.outputData.getInt(FavoriteAlbumsLyricsPrefetchWorker.KEY_PREFETCHED_COUNT, 0)
                                if (!msg.isNullOrBlank()) {
                                    _lyricsPrefetchStatusMessage.value = msg
                                }
                                if (prefetchedCount > 0) {
                                    syncInMemoryTracksLyricsFromRoom()
                                }
                            }
                        }
                    }
            } catch (_: Exception) {}
        }
    }

    /**
     * Reactively keeps `Album.isPinned` and `Album.isFavorite` synchronized with Room
     * (`pinned_items` and `favorite_tracks`).
     */
    private fun observeAlbumPinAndFavoriteStates() {
        viewModelScope.launch(Dispatchers.Default) {
            combine(
                dao.getFavoriteAlbumPinsFlow(),
                dao.getFavoriteTracksFlow()
            ) { albumPins, favTracks ->
                albumPins to favTracks
            }.collectLatest { (albumPins, favTracks) ->
                val pinnedIds = HashSet<String>()
                val pinnedTitles = HashSet<String>()
                val favIds = HashSet<String>()
                val favTitles = HashSet<String>()

                for (pin in albumPins) {
                    val cleanKey = pin.itemId
                        .removePrefix("album:")
                        .removePrefix("fav_album:")
                        .trim()
                    val cleanTitle = pin.title.trim().lowercase()
                    if (pin.itemType.equals("ALBUM", ignoreCase = true)) {
                        if (cleanKey.isNotEmpty()) pinnedIds.add(cleanKey)
                        if (cleanTitle.isNotEmpty()) pinnedTitles.add(cleanTitle)
                        if (cleanKey.isNotEmpty()) favIds.add(cleanKey)
                        if (cleanTitle.isNotEmpty()) favTitles.add(cleanTitle)
                    } else if (pin.itemType.equals("FAVORITE_ALBUM", ignoreCase = true)) {
                        if (cleanKey.isNotEmpty()) favIds.add(cleanKey)
                        if (cleanTitle.isNotEmpty()) favTitles.add(cleanTitle)
                    }
                }
                for (ft in favTracks) {
                    val cleanAlbum = ft.album.trim().lowercase()
                    if (cleanAlbum.isNotEmpty()) favTitles.add(cleanAlbum)
                }

                fun enrichAlbumFlags(alb: Album): Album {
                    val key = alb.ratingKey.ifBlank { alb.id }
                    val titleLower = alb.title.trim().lowercase()
                    val nextPinned = pinnedIds.contains(key) || pinnedIds.contains(alb.id) || pinnedTitles.contains(titleLower)
                    val nextFav = favIds.contains(key) || favIds.contains(alb.id) || favTitles.contains(titleLower)
                    return if (alb.isPinned != nextPinned || alb.isFavorite != nextFav) {
                        alb.copy(isPinned = nextPinned, isFavorite = nextFav)
                    } else {
                        alb
                    }
                }

                _albums.update { list -> mapListIfChanged(list, ::enrichAlbumFlags) }
                _recentlyAddedAlbums.update { list -> mapListIfChanged(list, ::enrichAlbumFlags) }
                _selectedAlbum.update { sel -> sel?.let(::enrichAlbumFlags) }
            }
        }
    }

    /**
     * Refreshes in-memory track lists with any lyrics newly persisted in Room SQLite by
     * `FavoriteAlbumsLyricsPrefetchWorker`.
     */
    private suspend fun syncInMemoryTracksLyricsFromRoom() = withContext(Dispatchers.IO) {
        val favAlbumTracks = dao.getTracksForFavoriteAlbums(limit = 250)
        if (favAlbumTracks.isEmpty()) return@withContext
        val lyricsByKey = HashMap<String, String>(favAlbumTracks.size)
        for (entity in favAlbumTracks) {
            if (entity.lyrics.isNotBlank()) {
                lyricsByKey[entity.ratingKey] = entity.lyrics
                val isSynced = LrcParser.containsLrcTimestamps(entity.lyrics)
                onlineLyricsClient.putInMemoryCache(
                    entity.artist,
                    entity.title,
                    com.example.data.remote.ResolvedLyrics(
                        text = entity.lyrics,
                        syncedLrc = if (isSynced) entity.lyrics else "",
                        source = if (isSynced) "Local Cache (Synced)" else "Local Cache"
                    )
                )
            }
        }
        if (lyricsByKey.isEmpty()) return@withContext

        fun applyCachedLyrics(trk: Track): Track {
            val key = trk.ratingKey.ifBlank { trk.id }
            val updatedLyrics = lyricsByKey[key] ?: return trk
            return if (trk.lyrics != updatedLyrics && (trk.lyrics.isBlank() || LrcParser.containsLrcTimestamps(updatedLyrics))) {
                trk.copy(lyrics = updatedLyrics)
            } else {
                trk
            }
        }

        _tracks.update { list -> mapListIfChanged(list, ::applyCachedLyrics) }
        _recentlyPlayedTracks.update { list -> mapListIfChanged(list, ::applyCachedLyrics) }
        _recentlyAddedTracks.update { list -> mapListIfChanged(list, ::applyCachedLyrics) }
    }

    private fun deriveAlbumsFromTracks(tracks: List<Track>): List<Album> {
        if (tracks.isEmpty()) return emptyList()
        return tracks
            .groupBy { trk ->
                trk.parentRatingKey.trim().ifEmpty {
                    "alb_${trk.album.trim().lowercase()}_${trk.artist.trim().lowercase()}"
                }
            }
            .map { (key, group) ->
                val first = group.first()
                Album(
                    id = key,
                    ratingKey = key,
                    title = first.album.trim().ifEmpty { "Unknown Album" },
                    artist = first.artist.trim().ifEmpty { "Unknown Artist" },
                    year = group.maxOfOrNull { it.year } ?: 0,
                    thumbUrl = group.firstNotNullOfOrNull { it.thumbUrl.ifBlank { null } }
                        ?: group.firstNotNullOfOrNull { it.artistThumbUrl.ifBlank { null } }
                        .orEmpty(),
                    trackCount = group.size,
                    genre = first.genre.ifBlank { "Music" },
                    addedAt = group.maxOfOrNull { it.addedAt } ?: 0L,
                    lastViewedAt = group.maxOfOrNull { it.lastViewedAt } ?: 0L
                )
            }
            .sortedBy { it.title.lowercase() }
    }

    private fun deriveArtistsFromTracksAndAlbums(tracks: List<Track>, albums: List<Album>): List<Artist> {
        if (tracks.isEmpty() && albums.isEmpty()) return emptyList()
        val albumsByArtist = albums.groupBy { it.artist.trim().lowercase() }
        val tracksByArtist = tracks.groupBy { it.artist.trim().ifEmpty { "Unknown Artist" }.lowercase() }
        val allKeys = (albumsByArtist.keys + tracksByArtist.keys).filter { it.isNotEmpty() }.distinct()

        return allKeys.map { lowerKey ->
            val artistTracks = tracksByArtist[lowerKey].orEmpty()
            val artistAlbums = albumsByArtist[lowerKey].orEmpty()
            val displayName = artistTracks.firstOrNull()?.artist?.trim()?.ifEmpty { null }
                ?: artistAlbums.firstOrNull()?.artist?.trim()?.ifEmpty { null }
                ?: "Unknown Artist"
            val ratingKey = "art_$lowerKey"
            val thumbUrl = artistTracks.firstNotNullOfOrNull { it.artistThumbUrl.ifBlank { null } }
                ?: artistTracks.firstNotNullOfOrNull { it.thumbUrl.ifBlank { null } }
                ?: artistAlbums.firstNotNullOfOrNull { it.thumbUrl.ifBlank { null } }
                .orEmpty()
            val distinctAlbumCount = if (artistAlbums.isNotEmpty()) {
                artistAlbums.size
            } else {
                artistTracks.map { it.album.trim().lowercase() }.distinct().size.coerceAtLeast(1)
            }
            Artist(
                id = ratingKey,
                ratingKey = ratingKey,
                name = displayName,
                thumbUrl = thumbUrl,
                bio = "",
                albumCount = distinctAlbumCount,
                trackCount = artistTracks.size
            )
        }.sortedBy { it.name.lowercase() }
    }

    private fun buildPlexampZuneMixes(
        allTracks: List<Track>,
        recentAdded: List<Track>,
        recentPlayed: List<Track>,
        habitsMap: Map<String, TrackListeningHabitEntity> = listeningHabits.value.associateBy { it.ratingKey },
        favoriteTracks: List<Track> = emptyList(),
        fallbackAlbums: List<Album> = _recentlyAddedAlbums.value.ifEmpty { _albums.value }
    ): List<QuickMix> {
        return buildSonicMixes(
            allTracks = allTracks,
            recentAdded = recentAdded,
            recentPlayed = recentPlayed,
            favoriteTracks = favoriteTracks,
            habitsMap = habitsMap,
            fallbackAlbums = fallbackAlbums
        )
    }

    // Plex.tv TV PIN Flow
    fun startPlexTvPinFlow() {
        viewModelScope.launch {
            _connectionStatusMessage.value = "Requesting Plex PIN..."
            val pin = plexClient.createPlexPin()
            if (pin != null) {
                _plexPinCode.value = pin.code
                _connectionStatusMessage.value = "Visit plex.tv/link and enter code: ${pin.code}"

                pinPollingJob?.cancel()
                pinPollingJob = launch {
                    var elapsed = 0
                    while (elapsed < 300) {
                        delay(2500)
                        elapsed += 3
                        val checked = plexClient.checkPlexPin(pin.id, pin.code)
                        if (checked?.authToken != null) {
                            val token = checked.authToken
                            _plexPinCode.value = null
                            autoDiscoverAndConnectPlexServer(token)
                            break
                        }
                    }
                }
            } else {
                _connectionStatusMessage.value = "Could not generate PIN from plex.tv"
            }
        }
    }

    private suspend fun autoDiscoverAndConnectPlexServer(authToken: String) {
        _isConnecting.value = true
        _connectionStatusMessage.value = "Plex linked! Discovering your Plex Media Servers..."

        val servers = plexClient.discoverPlexServers(authToken)
        if (servers.isEmpty()) {
            _isConnecting.value = false
            _connectionStatusMessage.value = "Plex account linked! No servers discovered automatically. Enter your Server URL below."
            return
        }

        data class ProbedServerCandidate(
            val resource: PlexApiClient.PlexServerResource,
            val uri: String,
            val result: PlexApiClient.ConnectionResult
        )

        val reachableServers = coroutineScope {
            servers.map { server ->
                async(Dispatchers.IO) {
                    val probed = plexClient.probeCandidateUrls(server.candidateUris, server.accessToken)
                    if (probed != null && probed.second.success) {
                        ProbedServerCandidate(server, probed.first, probed.second)
                    } else {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }

        if (reachableServers.isEmpty()) {
            _isConnecting.value = false
            _connectionStatusMessage.value = "Could not reach discovered servers directly. Enter your Server Address below."
            return
        }

        // Prioritize servers that actually contain at least one Music library so a movie/TV-only server
        // never gets activated ahead of a music-bearing Plex server on the same account.
        val orderedReachable = reachableServers.sortedByDescending { it.result.musicSections.isNotEmpty() }
        var activeEntityResult: Pair<PlexServerEntity, PlexApiClient.ConnectionResult>? = null

        orderedReachable.forEachIndexed { index, candidate ->
            val server = candidate.resource
            val cleanCandidateUri = candidate.uri
            val result = candidate.result
            val serverId = server.clientIdentifier.ifEmpty { "srv_${cleanCandidateUri.replace(Regex("[^a-zA-Z0-9]"), "_")}" }
            val sections = result.musicSections
            val hasMusicLibraries = sections.isNotEmpty()
            val selectedSecId = if (hasMusicLibraries) sections.first().first else ""
            val sectionsJson = PlexServerEntity.serializeSections(sections)
            val becomeActive = index == 0
            val displayName = resolveBestServerName(result.serverName, server.name)

            val entity = PlexServerEntity(
                id = serverId,
                name = displayName,
                serverUrl = cleanCandidateUri,
                token = server.accessToken.trim(),
                selectedSectionIds = selectedSecId,
                availableSectionsJson = sectionsJson,
                isActive = becomeActive,
                backgroundSyncEnabled = true,
                lastSyncedAt = if (hasMusicLibraries) 0L else System.currentTimeMillis()
            )
            withContext(Dispatchers.IO) {
                if (becomeActive) {
                    dao.deactivateAllServers()
                }
                serverStorage.saveServer(entity)
                dao.upsertServer(entity)
                if (becomeActive) {
                    dao.consolidateOrphanedLibraryToServer(entity.id)
                }
            }

            if (becomeActive) {
                activeEntityResult = entity to result
                serverStorage.setActiveServerId(entity.id)
                autoSyncedServerIds.add(entity.id)
                val existingCount = withContext(Dispatchers.IO) { dao.getTrackCountForServer(entity.id) }
                val acc = entity.toAccount(existingCount)
                _activeAccount.value = acc
                _serverConfig.value = entity.toConfig()
                _availableMusicSections.value = acc.availableSections
            }
        }

        _isConnecting.value = false
        val activePair = activeEntityResult
        if (activePair != null) {
            val (activeEntity, activeResult) = activePair
            if (activeResult.musicSections.isNotEmpty()) {
                _connectionStatusMessage.value = "Discovered and connected ${activeEntity.name}! Syncing music library..."
                rescanAndIndexActiveServer(clearPreviousIndex = false)
                PlexSyncScheduler.schedulePeriodicBackgroundSync(getApplication())
            } else {
                _isIndexing.value = false
                _indexedCount.value = 0
                _estimatedTotalTracks.value = 0
                _connectionStatusMessage.value = buildNoMusicLibraryMessage(activeEntity.name, activeResult.nonMusicSections)
                reloadActiveServerDelta(activeEntity.id, emptySet(), isFromLiveSyncProgress = false)
            }
        }
    }

    fun cancelPlexPin() {
        pinPollingJob?.cancel()
        _plexPinCode.value = null
        _connectionStatusMessage.value = null
    }

    // Playback Controls
    fun playTrack(track: Track, queue: List<Track> = emptyList()) {
        val effectiveQueue = if (queue.isNotEmpty()) queue else listOf(track)

        viewModelScope.launch {
            var playableTrack = track
            var resolvedQueue = effectiveQueue
            val active = _activeAccount.value

            // If this track was synthesized from an album seed before tracks finished indexing,
            // resolve the album's actual tracks from Room or Plex API on demand.
            if (playableTrack.id.startsWith("album_seed:") && playableTrack.parentRatingKey.isNotBlank()) {
                val albumTracks = withContext(Dispatchers.IO) {
                    val dbAlbumTracks = (if (active != null) {
                        dao.getTracksForAlbum(active.id, playableTrack.parentRatingKey, playableTrack.album)
                    } else {
                        emptyList()
                    }).ifEmpty {
                        dao.getAllTracksForAlbum(playableTrack.parentRatingKey, playableTrack.album)
                    }.map { it.toModel() }

                    if (dbAlbumTracks.isNotEmpty()) {
                        dbAlbumTracks
                    } else if (_isNetworkAvailable.value && active != null && active.serverUrl.isNotBlank() && active.token.isNotBlank()) {
                        val secId = active.selectedSectionIds.firstOrNull() ?: "1"
                        plexClient.getTracks(
                            serverUrl = active.serverUrl,
                            token = active.token,
                            sectionId = secId,
                            albumRatingKey = playableTrack.parentRatingKey
                        )
                    } else {
                        emptyList()
                    }
                }
                if (albumTracks.isNotEmpty()) {
                    playableTrack = albumTracks.first()
                    resolvedQueue = albumTracks
                }
            }

            // Only resolve direct /library/parts/ URLs when Bit-Perfect Lossless is active or streamUrl is blank.
            // When Bit-Perfect is OFF, MusicPlayerManager.getPlayableUrl adapts to network speed via Plex Ogg transcoding.
            val isBitPerfect = _playbackSettings.value.isEffectiveBitPerfect(usbDacSnapshot.value.isUsbDacConnected)
            if (_isNetworkAvailable.value &&
                (playableTrack.streamUrl.isBlank() || (isBitPerfect && playableTrack.streamUrl.contains("/music/:/transcode/")))
            ) {
                val serverUrl = active?.serverUrl.orEmpty()
                val token = active?.token.orEmpty()
                if (serverUrl.isNotEmpty() && token.isNotEmpty() && playableTrack.ratingKey.isNotEmpty()) {
                    try {
                        val resolvedUrl = withTimeoutOrNull(1200L) {
                            plexClient.resolveDirectStreamUrl(serverUrl, token, playableTrack.ratingKey)
                        }
                        if (!resolvedUrl.isNullOrBlank()) {
                            playableTrack = playableTrack.copy(streamUrl = resolvedUrl)
                            withContext(Dispatchers.IO) {
                                dao.updateTrackStreamUrl(playableTrack.ratingKey, resolvedUrl)
                            }
                        }
                    } catch (_: Exception) {}
                }
            }

            // Proactively cache frequently accessed metadata and preload artwork for offline availability
            launch(Dispatchers.IO) {
                offlineMetadataRepository.cacheFrequentlyAccessedTrack(
                    track = playableTrack,
                    serverId = active?.id ?: "local",
                    sectionId = active?.selectedSectionIds?.firstOrNull() ?: "1"
                )
            }

            playerManager.playTrack(playableTrack, resolvedQueue)
        }
    }

    /**
     * Called whenever the user returns to the app from background/lockscreen.
     * Proactively validates the active Plex server connection, warms OkHttp socket pools,
     * and auto-heals stale IP/DNS routes so subsequent song playback starts instantaneously (matching Plexamp).
     */
    fun onAppResume() {
        viewModelScope.launch {
            validateAndWarmServerConnection()
            playerManager.preBufferOnAppFocus()
        }
        checkForAppUpdates(force = false)
    }

    fun checkForAppUpdates(force: Boolean = false) {
        if (!force && !appUpdateRepository.shouldRunAutomaticCheck()) {
            return
        }
        if (appUpdateCheckJob?.isActive == true && !force) {
            return
        }
        appUpdateCheckJob?.cancel()
        appUpdateCheckJob = viewModelScope.launch(Dispatchers.IO) {
            if (force) {
                _appUpdateState.update {
                    it.copy(status = com.example.model.AppUpdateStatus.Checking)
                }
            }
            val updated = appUpdateRepository.checkForUpdates(force = force)
            _appUpdateState.update { current ->
                updated.copy(isChangelogSheetVisible = current.isChangelogSheetVisible)
            }
        }
    }

    fun openAppUpdateChangelog() {
        if (_appUpdateState.value.availableRelease != null) {
            _appUpdateState.update { it.copy(isChangelogSheetVisible = true) }
        }
    }

    fun dismissAppUpdateChangelog() {
        _appUpdateState.update { it.copy(isChangelogSheetVisible = false) }
    }

    fun dismissAppUpdateBannerForCurrentVersion() {
        val tag = _appUpdateState.value.availableRelease?.tagName ?: return
        appUpdateRepository.dismissBannerForVersion(tag)
        _appUpdateState.update {
            it.copy(
                dismissedVersionTag = tag,
                isChangelogSheetVisible = false
            )
        }
    }

    private suspend fun validateAndWarmServerConnection() {
        val active = _activeAccount.value ?: return
        val serverUrl = active.serverUrl
        val token = active.token
        if (serverUrl.isBlank() || token.isBlank()) return

        withContext(Dispatchers.IO) {
            try {
                val fastResult = plexClient.testConnection(serverUrl, token)
                if (fastResult.success) {
                    val resolved = fastResult.resolvedUrl.ifBlank { serverUrl }
                    val candidates = PlexApiClient.buildCandidateUrls(resolved)
                    playerManager.updateActiveServer(resolved, token, candidates)
                    if (resolved != serverUrl) {
                        handleHealedServerUrl(resolved)
                    }
                    return@withContext
                }

                // If fast test failed, device may have switched Wi-Fi/LTE or server IP changed.
                // Concurrently probe candidate URLs to heal server connection
                Log.w("ZuneViewModel", "Active server URL ($serverUrl) unreachable on resume. Probing candidate URLs...")
                val candidates = PlexApiClient.buildCandidateUrls(serverUrl)
                val probed = plexClient.probeCandidateUrls(candidates, token)
                if (probed != null && probed.second.success) {
                    val healedUrl = probed.first
                    Log.i("ZuneViewModel", "Successfully healed server connection on resume: $healedUrl")
                    handleHealedServerUrl(healedUrl)
                }
            } catch (e: Exception) {
                Log.w("ZuneViewModel", "Server connection validation on resume encountered an issue", e)
            }
        }
    }

    fun handleHealedServerUrl(newServerUrl: String) {
        val active = _activeAccount.value ?: return
        val cleanUrl = PlexApiClient.normalizeServerUrl(newServerUrl)
        if (cleanUrl.isBlank() || active.serverUrl.equals(cleanUrl, ignoreCase = true)) return

        Log.i("ZuneViewModel", "Updating active server URL to healed address: $cleanUrl")
        val updatedAccount = active.copy(serverUrl = cleanUrl)
        _activeAccount.value = updatedAccount
        _serverConfig.update { it.copy(serverUrl = cleanUrl) }
        OnlineArtworkClient.updateActivePlexCredentials(cleanUrl, active.token)
        val candidates = PlexApiClient.buildCandidateUrls(cleanUrl)
        playerManager.updateActiveServer(cleanUrl, active.token, candidates)

        viewModelScope.launch(Dispatchers.IO) {
            val serverEntity = dao.getServerById(active.id)
            if (serverEntity != null) {
                val updated = serverEntity.copy(serverUrl = cleanUrl)
                dao.upsertServer(updated)
                serverStorage.saveServer(updated)
            }
        }
    }

    /**
     * Launches a Smart Shuffle queue ordered by learned Room listening habits,
     * prioritizing frequently skipped and rarely played tracks.
     */
    fun playSmartShuffle(tracks: List<Track> = _tracks.value, anchorTrack: Track? = null) {
        val candidatePool = tracks.ifEmpty { (_tracks.value + _recentlyPlayedTracks.value).distinctBy { it.ratingKey.ifBlank { it.id } } }
        if (candidatePool.isEmpty()) return

        viewModelScope.launch {
            val habitsMap = withContext(Dispatchers.IO) {
                offlineMetadataRepository.getListeningHabitsMap()
            }
            playerManager.updateListeningHabits(habitsMap)
            if (!_playbackSettings.value.smartShuffleEnabled) {
                updatePlaybackSettings(_playbackSettings.value.copy(smartShuffleEnabled = true))
            }
            playerManager.playSmartShuffleQueue(candidatePool, anchorTrack = anchorTrack)
        }
    }

    /**
     * Toggles Smart Shuffle habit prioritization on or off and immediately updates the active queue.
     */
    fun toggleSmartShuffleEnabled() {
        val current = _playbackSettings.value.smartShuffleEnabled
        val next = !current
        updatePlaybackSettings(_playbackSettings.value.copy(smartShuffleEnabled = next))
        if (next && !playbackState.value.shuffle) {
            playerManager.toggleShuffle()
        }
    }

    /**
     * Cycles through the Plexamp-inspired Guest DJ modes and immediately sequences the active queue.
     */
    fun cycleDjMode() {
        val modes = com.example.model.DjMode.entries
        val next = modes[(modes.indexOf(_playbackSettings.value.djMode) + 1) % modes.size]
        setDjMode(next)
    }

    fun setDjMode(mode: com.example.model.DjMode) {
        val catalog = _wholeLibraryIndex.value.ifEmpty { _tracks.value }
        if (catalog.isNotEmpty()) {
            playerManager.updateLibraryCatalog(catalog)
        }
        updatePlaybackSettings(_playbackSettings.value.copy(djMode = mode))
        if (mode != com.example.model.DjMode.OFF && playbackState.value.queue.isEmpty() && catalog.isNotEmpty()) {
            playTrack(catalog.first(), catalog.take(36))
        }
    }

    fun togglePlayPause() = playerManager.togglePlayPause()
    fun playNext() = playerManager.playNext()
    fun playPrevious() = playerManager.playPrevious()
    fun seekTo(positionMs: Long) = playerManager.seekTo(positionMs)
    fun toggleShuffle() = playerManager.toggleShuffle()
    fun toggleRepeat() = playerManager.toggleRepeat()
    fun cycleVisualizerMode() = playerManager.cycleVisualizerMode()
    fun playTrackAtQueueIndex(index: Int) = playerManager.playTrackAtQueueIndex(index)
    fun setNowPlayingExpanded(expanded: Boolean) {
        _isNowPlayingExpanded.value = expanded
        if (!expanded) {
            _isCarModeActive.value = false
        }
    }
    fun setCarModeActive(active: Boolean) { _isCarModeActive.value = active }
    fun toggleCarMode() { _isCarModeActive.value = !_isCarModeActive.value }
    fun setSection(section: PivotSection) { _currentSection.value = section }

    fun updatePlaybackSettings(newSettings: PlaybackSettings) {
        val oldSettings = _playbackSettings.value
        val skinChanged = newSettings.activeSkinMode != oldSettings.activeSkinMode
        val skinNormalized = if (skinChanged) {
            newSettings.copy(
                selectedAtmosphere = newSettings.selectedAtmosphere.mapToSkin(newSettings.activeSkinMode)
            )
        } else {
            newSettings
        }
        // Strict mutual exclusion between The Zune Effect (0..2) and Graphical PEQ:
        val clampedLevel = skinNormalized.zuneEffectLevel.coerceIn(0, 2)
        val peqJustTurnedOn = skinNormalized.parametricEq.enabled && !oldSettings.parametricEq.enabled
        val zuneJustTurnedOn = clampedLevel > 0 && oldSettings.zuneEffectLevel == 0
        val normalizedSettings = when {
            zuneJustTurnedOn -> skinNormalized.copy(
                zuneEffectLevel = clampedLevel,
                parametricEq = skinNormalized.parametricEq.copy(enabled = false)
            )
            peqJustTurnedOn -> skinNormalized.copy(
                zuneEffectLevel = 0
            )
            clampedLevel > 0 && skinNormalized.parametricEq.enabled -> {
                if (clampedLevel != oldSettings.zuneEffectLevel) {
                    skinNormalized.copy(
                        zuneEffectLevel = clampedLevel,
                        parametricEq = skinNormalized.parametricEq.copy(enabled = false)
                    )
                } else {
                    skinNormalized.copy(zuneEffectLevel = 0)
                }
            }
            else -> skinNormalized.copy(zuneEffectLevel = clampedLevel)
        }
        _playbackSettings.value = normalizedSettings
        if (skinChanged) {
            com.example.ui.theme.ZuneThemeColorController.setSkinMode(normalizedSettings.activeSkinMode)
            customizationPackManager.syncActiveSkinState(normalizedSettings.activeSkinMode)
        }
        playerManager.updatePlaybackSettings(normalizedSettings)
        viewModelScope.launch(Dispatchers.IO) {
            playbackSettingsStorage.saveSettings(normalizedSettings)
        }
    }

    private fun loadInstalledCustomizationPacks() {
        viewModelScope.launch {
            customizationPackManager.loadInstalledPacksFromDisk(
                activeSkinMode = _playbackSettings.value.activeSkinMode
            )
            val installedOnDisk = customizationPackManager.getInstalledPackIdsOnDisk()
            val current = _playbackSettings.value
            if (current.installedSkinPackIds != installedOnDisk) {
                val safeSkin = if (current.activeSkinMode.isBuiltInDefault || installedOnDisk.contains(current.activeSkinMode.id)) {
                    current.activeSkinMode
                } else {
                    com.example.model.AppSkinMode.ZUNE_CLASSIC
                }
                updatePlaybackSettings(
                    current.copy(
                        installedSkinPackIds = installedOnDisk,
                        activeSkinMode = safeSkin,
                        selectedAtmosphere = current.selectedAtmosphere.mapToSkin(safeSkin)
                    )
                )
            }
        }
    }

    fun checkProjectRepoCustomizationPacks() {
        viewModelScope.launch {
            customizationPackManager.checkProjectRepositoryForPacks(
                activeSkinMode = _playbackSettings.value.activeSkinMode
            )
        }
    }

    fun downloadCustomizationPack(packId: String, autoEnable: Boolean = false) {
        viewModelScope.launch {
            val result = customizationPackManager.downloadAndInstallPack(
                packId = packId,
                activeSkinMode = _playbackSettings.value.activeSkinMode,
                atmosphereSoundPackRepository = com.example.data.player.AtmosphereSoundPackRepository(getApplication())
            )
            if (result.isSuccess) {
                val current = _playbackSettings.value
                val updatedInstalled = current.installedSkinPackIds + packId
                val targetSkin = if (autoEnable) {
                    com.example.model.AppSkinMode.fromId(packId)
                } else {
                    current.activeSkinMode
                }
                val currentAtm = current.selectedAtmosphere
                val nextAtm = if (autoEnable && targetSkin == com.example.model.AppSkinMode.DUNE_ARRAKIS && currentAtm == com.example.model.AtmosphereType.NONE) {
                    com.example.model.AtmosphereType.CORIOLIS_SPICE_STORM
                } else {
                    currentAtm.mapToSkin(targetSkin)
                }
                updatePlaybackSettings(
                    current.copy(
                        installedSkinPackIds = updatedInstalled,
                        activeSkinMode = targetSkin,
                        selectedAtmosphere = nextAtm
                    )
                )
            }
        }
    }

    fun setSkinMode(skinMode: com.example.model.AppSkinMode) {
        val current = _playbackSettings.value
        val nextInstalled = if (skinMode.isBuiltInDefault) {
            current.installedSkinPackIds
        } else {
            current.installedSkinPackIds + skinMode.id
        }
        if (!skinMode.isBuiltInDefault && !current.installedSkinPackIds.contains(skinMode.id)) {
            downloadCustomizationPack(skinMode.id, autoEnable = true)
            return
        }
        updatePlaybackSettings(
            current.copy(
                activeSkinMode = skinMode,
                selectedAtmosphere = current.selectedAtmosphere.mapToSkin(skinMode),
                installedSkinPackIds = nextInstalled
            )
        )
    }

    fun toggleSkinMode() {
        val nextSkin = if (_playbackSettings.value.activeSkinMode == com.example.model.AppSkinMode.DUNE_ARRAKIS) {
            com.example.model.AppSkinMode.ZUNE_CLASSIC
        } else {
            com.example.model.AppSkinMode.DUNE_ARRAKIS
        }
        setSkinMode(nextSkin)
    }

    fun removeCustomizationPack(packId: String) {
        viewModelScope.launch {
            val current = _playbackSettings.value
            val fallbackSkin = if (current.activeSkinMode.id == packId) {
                com.example.model.AppSkinMode.ZUNE_CLASSIC
            } else {
                current.activeSkinMode
            }
            customizationPackManager.removeInstalledPack(
                packId = packId,
                activeSkinMode = fallbackSkin
            )
            updatePlaybackSettings(
                current.copy(
                    activeSkinMode = fallbackSkin,
                    selectedAtmosphere = current.selectedAtmosphere.mapToSkin(fallbackSkin),
                    installedSkinPackIds = current.installedSkinPackIds - packId
                )
            )
        }
    }

    fun setNotificationPlayerEnabled(enabled: Boolean) {
        updatePlaybackSettings(_playbackSettings.value.copy(notificationPlayerEnabled = enabled))
    }

    fun setLockScreenInfoEnabled(enabled: Boolean) {
        updatePlaybackSettings(_playbackSettings.value.copy(lockScreenInfoEnabled = enabled))
    }

    fun setWatchControlEnabled(enabled: Boolean) {
        updatePlaybackSettings(_playbackSettings.value.copy(watchControlEnabled = enabled))
    }

    fun setBitPerfectStreamingEnabled(enabled: Boolean) {
        updatePlaybackSettings(_playbackSettings.value.withBitPerfectStreaming(enabled))
    }

    fun setUsbDacSupportEnabled(enabled: Boolean) {
        updatePlaybackSettings(_playbackSettings.value.copy(usbDacSupportEnabled = enabled))
    }

    fun setUsbDacAutoBitPerfect(enabled: Boolean) {
        updatePlaybackSettings(_playbackSettings.value.copy(usbDacAutoBitPerfect = enabled))
    }

    fun setUsbDacUnplugAutoPause(enabled: Boolean) {
        updatePlaybackSettings(_playbackSettings.value.copy(usbDacUnplugAutoPause = enabled))
    }

    fun rescanUsbDacOutputs(): UsbDacSignalSnapshot {
        return playerManager.rescanUsbDacOutputs()
    }

    fun selectPreferredOutputDevice(deviceId: Int?) {
        playerManager.selectPreferredOutputDevice(deviceId)
    }

    fun dispatchWatchOrLockCommand(action: String) {
        playerManager.mediaSessionController.handleBroadcastOrWatchAction(action)
    }

    fun triggerTransitionPreview(useSecondaryVariant: Boolean = false) {
        playerManager.triggerTransitionPreview(useSecondaryVariant = useSecondaryVariant)
    }

    fun collectAtmosphereSoundPacks(forceRefresh: Boolean = true) {
        playerManager.collectAtmosphereSoundPacks(forceRefresh = forceRefresh)
    }

    /**
     * Manually triggers an online lyrics search for the currently playing track,
     * bypassing local cache if the user wants to fetch or upgrade to synced online lyrics.
     */
    fun refreshCurrentTrackLyrics() {
        val current = playbackState.value.currentTrack ?: return
        resolveLyricsForTrack(current, forceOnline = true)
    }

    /**
     * Ultra-Fast Parallel Lyrics Resolution Pipeline:
     * 1. 0ms In-Memory Cache (`onlineLyricsClient.getCachedInMemory`) & Track state
     * 2. Local Room SQLite Cache (`cached_recently_played_metadata`, `indexed_tracks`, `play_history`)
     *    - If plain (unsynced) lyrics are cached, displays them immediately in 0ms while attempting
     *      a fast background upgrade to synced LRC timestamps.
     * 3. Parallel Race between Active Plex Media Server (`streamType == 4`) and Concurrent Online
     *    Providers (`LRCLIB` exact + search & `Lyrics.ovh`), returning as soon as synced LRC arrives.
     * 4. Proactive Queue Prefetching for the next 2 tracks in the playback queue.
     */
    fun resolveLyricsForTrack(track: Track, forceOnline: Boolean = false) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return

        lyricsResolveJob?.cancel()
        lyricsResolveJob = viewModelScope.launch {
            var hadPlainCachedFallback = false

            // Tier 0: 0ms In-Memory Cache Check
            if (!forceOnline) {
                val memCached = onlineLyricsClient.getCachedInMemory(track.artist, track.title)
                if (memCached != null && memCached.text.isNotBlank()) {
                    playerManager.updateTrackLyrics(key, memCached.text, memCached.source)
                    updateInMemoryTrackLyrics(key, memCached.text)
                    if (LyricsScriptDetector.analyze(memCached.text).hasNonEnglishScript) {
                        translateCurrentTrackLyricsToEnglish(
                            preferredMode = LyricsDisplayMode.BILINGUAL,
                            onlineOnly = true
                        )
                    }
                    if (memCached.hasSyncedLines) {
                        prefetchUpcomingQueueLyrics()
                        return@launch
                    }
                    hadPlainCachedFallback = true
                }
            }

            // Tier 1: Local Track or Room SQLite Cache
            if (!forceOnline && !hadPlainCachedFallback) {
                val cachedLyrics = withContext(Dispatchers.IO) {
                    track.lyrics.takeIf { it.isNotBlank() }
                        ?: offlineMetadataRepository.getCachedLyrics(key)
                }
                if (!cachedLyrics.isNullOrBlank()) {
                    val isSynced = LrcParser.containsLrcTimestamps(cachedLyrics)
                    val src = if (isSynced) "Local Cache (Synced)" else "Local Cache"
                    val resolvedCached = com.example.data.remote.ResolvedLyrics(
                        text = cachedLyrics,
                        syncedLrc = if (isSynced) cachedLyrics else "",
                        source = src
                    )
                    onlineLyricsClient.putInMemoryCache(track.artist, track.title, resolvedCached)
                    playerManager.updateTrackLyrics(key, cachedLyrics, src)
                    updateInMemoryTrackLyrics(key, cachedLyrics)
                    if (LyricsScriptDetector.analyze(cachedLyrics).hasNonEnglishScript) {
                        translateCurrentTrackLyricsToEnglish(
                            preferredMode = LyricsDisplayMode.BILINGUAL,
                            onlineOnly = true
                        )
                    }
                    if (isSynced) {
                        prefetchUpcomingQueueLyrics()
                        return@launch
                    }
                    // Plain lyrics are now visible immediately; continue silently in background
                    // to check if synced LRC can upgrade them.
                    hadPlainCachedFallback = true
                }
            }

            if (!_isNetworkAvailable.value) {
                playerManager.setLyricsLoading(false)
                return@launch
            }

            if (!hadPlainCachedFallback) {
                playerManager.setLyricsLoading(true)
            }

            // Tier 2 & 3: Race Plex Media Server & Online LRCLIB/Lyrics.ovh concurrently
            val resolved = withContext(Dispatchers.IO) {
                coroutineScope {
                    val active = _activeAccount.value
                    val serverDeferred = async {
                        if (!forceOnline && active != null &&
                            active.serverUrl.isNotBlank() && active.token.isNotBlank()
                        ) {
                            withTimeoutOrNull(2200L) {
                                plexClient.fetchServerLyrics(active.serverUrl, active.token, key)
                            }
                        } else {
                            null
                        }
                    }

                    val onlineDeferred = async {
                        onlineLyricsClient.fetchOnlineLyrics(
                            title = track.title,
                            artist = track.artist,
                            album = track.album,
                            durationMs = track.durationMs
                        )
                    }

                    val serverResult = serverDeferred.await()
                    if (serverResult != null && serverResult.text.isNotBlank() && serverResult.hasSyncedLines) {
                        onlineDeferred.cancel()
                        serverResult
                    } else {
                        val onlineResult = onlineDeferred.await()
                        when {
                            onlineResult != null && onlineResult.hasSyncedLines -> onlineResult
                            serverResult != null && serverResult.text.isNotBlank() -> serverResult
                            onlineResult != null && onlineResult.text.isNotBlank() -> onlineResult
                            else -> null
                        }
                    }
                }
            }

            if (resolved != null && resolved.text.isNotBlank()) {
                // Only overwrite existing plain cached lyrics if the new result is synced or we had nothing
                if (!hadPlainCachedFallback || resolved.hasSyncedLines || forceOnline) {
                    onlineLyricsClient.putInMemoryCache(track.artist, track.title, resolved)
                    withContext(Dispatchers.IO) {
                        offlineMetadataRepository.saveTrackLyrics(key, resolved.text)
                    }
                    playerManager.updateTrackLyrics(key, resolved.text, resolved.source)
                    updateInMemoryTrackLyrics(key, resolved.text)
                    if (LyricsScriptDetector.analyze(resolved.text).hasNonEnglishScript) {
                        translateCurrentTrackLyricsToEnglish(
                            preferredMode = LyricsDisplayMode.BILINGUAL,
                            onlineOnly = true
                        )
                    }
                } else {
                    playerManager.setLyricsLoading(false)
                }
            } else {
                if (!hadPlainCachedFallback) {
                    val fallbackCached = withContext(Dispatchers.IO) {
                        track.lyrics.takeIf { it.isNotBlank() }
                            ?: offlineMetadataRepository.getCachedLyrics(key)
                    }
                    if (!fallbackCached.isNullOrBlank()) {
                        val src = if (LrcParser.containsLrcTimestamps(fallbackCached)) {
                            "Local Cache (Synced)"
                        } else {
                            "Local Cache"
                        }
                        playerManager.updateTrackLyrics(key, fallbackCached, src)
                    } else {
                        playerManager.setLyricsLoading(false)
                    }
                } else {
                    playerManager.setLyricsLoading(false)
                }
            }

            prefetchUpcomingQueueLyrics()
        }
    }

    /**
     * Proactively prefetches lyrics for the next 2 upcoming tracks in the playback queue
     * so track transitions display synchronized lyrics in 0ms.
     */
    private fun prefetchUpcomingQueueLyrics() {
        if (!_isNetworkAvailable.value) return
        val state = playbackState.value
        val currentTrack = state.currentTrack ?: return
        val queue = state.queue
        if (queue.size <= 1) return

        val currentIdx = queue.indexOfFirst {
            (it.ratingKey.isNotBlank() && it.ratingKey == currentTrack.ratingKey) || it.id == currentTrack.id
        }
        if (currentIdx < 0) return

        val upcomingTracks = listOfNotNull(
            queue.getOrNull(currentIdx + 1),
            queue.getOrNull(currentIdx + 2)
        )
        if (upcomingTracks.isEmpty()) return

        lyricsPrefetchJob?.cancel()
        lyricsPrefetchJob = viewModelScope.launch(Dispatchers.IO) {
            for (nextTrack in upcomingTracks) {
                val nextKey = nextTrack.ratingKey.ifBlank { nextTrack.id }
                if (nextKey.isBlank()) continue
                val existingMem = onlineLyricsClient.getCachedInMemory(nextTrack.artist, nextTrack.title)
                if (existingMem != null && existingMem.hasSyncedLines) continue

                val existingDb = nextTrack.lyrics.takeIf { it.isNotBlank() }
                    ?: offlineMetadataRepository.getCachedLyrics(nextKey)
                if (!existingDb.isNullOrBlank() && LrcParser.containsLrcTimestamps(existingDb)) {
                    onlineLyricsClient.putInMemoryCache(
                        nextTrack.artist,
                        nextTrack.title,
                        com.example.data.remote.ResolvedLyrics(
                            text = existingDb,
                            syncedLrc = existingDb,
                            source = "Local Cache (Synced)"
                        )
                    )
                    continue
                }

                val prefetched = onlineLyricsClient.fetchOnlineLyrics(
                    title = nextTrack.title,
                    artist = nextTrack.artist,
                    album = nextTrack.album,
                    durationMs = nextTrack.durationMs
                )
                if (prefetched != null && prefetched.text.isNotBlank()) {
                    offlineMetadataRepository.saveTrackLyrics(nextKey, prefetched.text)
                    updateInMemoryTrackLyrics(nextKey, prefetched.text)
                }
            }
        }
    }

    private fun updateInMemoryTrackLyrics(ratingKey: String, lyrics: String) {
        fun updateListIfPresent(list: List<Track>): List<Track> {
            val idx = list.indexOfFirst { (it.ratingKey == ratingKey || it.id == ratingKey) && it.lyrics != lyrics }
            if (idx < 0) return list
            val mutable = list.toMutableList()
            mutable[idx] = mutable[idx].copy(lyrics = lyrics)
            return mutable
        }
        _tracks.update(::updateListIfPresent)
        _recentlyPlayedTracks.update(::updateListIfPresent)
        _recentlyAddedTracks.update(::updateListIfPresent)
    }

    /**
     * Resolves cover and artist artwork from the Internet if missing or unreachable from the Plex server,
     * persisting it into the local Room cache and updating in-memory state.
     */
    fun resolveArtworkForTrack(track: Track) {
        if (!_isNetworkAvailable.value) return
        val needsCover = track.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(track.thumbUrl)
        val needsArtist = track.artistThumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(track.artistThumbUrl)
        if (!needsCover && !needsArtist) return

        val key = track.ratingKey.ifBlank { track.id }
        if (needsCover) {
            OnlineArtworkClient.enqueueTrackLookup(
                trackRatingKey = key,
                trackTitle = track.title,
                artistName = track.artist,
                albumTitle = track.album
            )
        }
        if (needsArtist && track.artist.isNotBlank()) {
            OnlineArtworkClient.enqueueArtistLookup(
                artistRatingKey = "",
                artistName = track.artist
            )
        }
    }

    /**
     * Resolves high-resolution artist backdrop fan art for the currently playing track:
     * 1. Checks track's existing artistThumbUrl if it contains Plex /art/ fan art.
     * 2. Checks local disk/in-memory cache for the artist.
     * 3. Queries Plex API via `plexClient.fetchArtistBackdrop(...)` for the artist's high-res fan art.
     * 4. Caches the resolved backdrop in Room and disk cache.
     * 5. Falls back to online artwork lookup or track's album artwork.
     */
    fun resolveArtistBackdropForTrack(track: Track) {
        backdropResolveJob?.cancel()
        val immediateCandidate = if (track.artistThumbUrl.isNotBlank()) {
            track.artistThumbUrl
        } else {
            OnlineArtworkClient.getCachedArtistArtwork(track.artist) ?: track.thumbUrl.ifBlank { null }
        }
        if (!immediateCandidate.isNullOrBlank() && _currentArtistBackdropUrl.value.isNullOrBlank()) {
            _currentArtistBackdropUrl.value = immediateCandidate
        }

        backdropResolveJob = viewModelScope.launch(Dispatchers.IO) {
            // Fast path: if already high-res Plex art backdrop, cache and retain
            if (track.artistThumbUrl.isNotBlank() && track.artistThumbUrl.contains("/art/")) {
                _currentArtistBackdropUrl.value = track.artistThumbUrl
                OnlineArtworkClient.cacheArtworkToDiskLocally(
                    url = track.artistThumbUrl,
                    metaKey = OnlineArtworkClient.artistCacheKey(track.artist)
                )
                return@launch
            }

            // Check if we already have a cached high-res backdrop for this artist
            val cachedArtistUrl = OnlineArtworkClient.getCachedArtistArtwork(track.artist)
            if (!cachedArtistUrl.isNullOrBlank() && cachedArtistUrl.contains("/art/")) {
                _currentArtistBackdropUrl.value = cachedArtistUrl
                return@launch
            }

            // Fetch from Plex API
            val active = _activeAccount.value
            var plexBackdropUrl: String? = null
            if (active != null && active.serverUrl.isNotBlank() && active.token.isNotBlank()) {
                val ratingKey = track.ratingKey.ifBlank { track.id }
                val sectionId = active.selectedSectionIds.firstOrNull() ?: ""
                plexBackdropUrl = plexClient.fetchArtistBackdrop(
                    serverUrl = active.serverUrl,
                    token = active.token,
                    artistName = track.artist,
                    trackRatingKey = ratingKey,
                    sectionId = sectionId
                )
            }

            if (!plexBackdropUrl.isNullOrBlank()) {
                _currentArtistBackdropUrl.value = plexBackdropUrl
                try {
                    dao.saveResolvedArtistArtworkEverywhere(
                        artistRatingKey = "",
                        artistName = track.artist,
                        thumbUrl = plexBackdropUrl
                    )
                } catch (e: Exception) {
                    Log.w("ZuneViewModel", "Failed to cache artist backdrop in Room: ${e.message}")
                }
                OnlineArtworkClient.cacheArtworkToDiskLocally(
                    url = plexBackdropUrl,
                    metaKey = OnlineArtworkClient.artistCacheKey(track.artist)
                )
                return@launch
            }

            // If Plex didn't have a backdrop, check cached artist URL or fetch from online providers
            if (!cachedArtistUrl.isNullOrBlank()) {
                _currentArtistBackdropUrl.value = cachedArtistUrl
                return@launch
            }

            val webArtistArt = OnlineArtworkClient.fetchArtistArtwork(track.artist)
            if (!webArtistArt.isNullOrBlank()) {
                _currentArtistBackdropUrl.value = webArtistArt
                try {
                    dao.saveResolvedArtistArtworkEverywhere(
                        artistRatingKey = "",
                        artistName = track.artist,
                        thumbUrl = webArtistArt
                    )
                } catch (_: Exception) {}
                OnlineArtworkClient.cacheArtworkToDiskLocally(
                    url = webArtistArt,
                    metaKey = OnlineArtworkClient.artistCacheKey(track.artist)
                )
                return@launch
            }

            // Fallback to track thumbnail or artist thumb
            val fallback = track.artistThumbUrl.ifBlank { track.thumbUrl }
            if (fallback.isNotBlank()) {
                _currentArtistBackdropUrl.value = fallback
            }
        }
    }

    fun refreshCurrentArtistBio() {
        val current = playbackState.value.currentTrack ?: return
        resolveArtistBioForTrack(current, forceRefresh = true)
    }

    /**
     * Resolves the biography and editorial metadata for the artist of [track]:
     * 1. Checks in-memory artist cache (unless [forceRefresh] is true).
     * 2. Checks loaded library artists in memory for an already-populated biography.
     * 3. Fetches from Plex Media Server artist metadata (`summary`, `Genre`, `Country`) with
     *    automatic Wikipedia REST API fallback when Plex has no bio summary.
     */
    fun resolveArtistBioForTrack(track: Track, forceRefresh: Boolean = false) {
        val artistName = track.artist.trim()
        if (artistName.isEmpty()) {
            _currentArtistBio.value = com.example.model.ArtistBioState(hasAttempted = true)
            return
        }
        val cacheKey = artistName.lowercase()

        if (!forceRefresh) {
            val cached = artistBioCache[cacheKey]
            if (cached != null && (cached.hasBio || cached.hasAttempted)) {
                _currentArtistBio.value = cached
                return
            }
            val current = _currentArtistBio.value
            if (current.artistName.equals(artistName, ignoreCase = true) && current.isLoading) {
                return
            }
        }

        val matchingLocalArtist = _artists.value.firstOrNull {
            it.name.equals(artistName, ignoreCase = true) && it.bio.isNotBlank()
        }
        if (!forceRefresh && matchingLocalArtist != null) {
            val localState = com.example.model.ArtistBioState(
                artistName = artistName,
                bio = matchingLocalArtist.bio.trim(),
                source = "Plex Server",
                isLoading = false,
                hasAttempted = true
            )
            artistBioCache[cacheKey] = localState
            _currentArtistBio.value = localState
            return
        }

        artistBioResolveJob?.cancel()
        _currentArtistBio.value = com.example.model.ArtistBioState(
            artistName = artistName,
            isLoading = true,
            hasAttempted = false
        )

        artistBioResolveJob = viewModelScope.launch(Dispatchers.IO) {
            val active = _activeAccount.value
            val ratingKey = track.ratingKey.ifBlank { track.id }
            val sectionId = active?.selectedSectionIds?.firstOrNull() ?: ""
            val fetched = try {
                plexClient.fetchArtistBio(
                    serverUrl = active?.serverUrl.orEmpty(),
                    token = active?.token.orEmpty(),
                    artistName = artistName,
                    trackRatingKey = ratingKey,
                    sectionId = sectionId
                )
            } catch (e: Exception) {
                Log.w("ZuneViewModel", "Failed to fetch artist bio for $artistName: ${e.message}")
                null
            }

            val resolved = if (fetched != null) {
                com.example.model.ArtistBioState(
                    artistName = artistName,
                    bio = fetched.bio.trim(),
                    tagline = fetched.tagline.trim(),
                    genres = fetched.genres,
                    country = fetched.country.trim(),
                    source = fetched.source,
                    isLoading = false,
                    hasAttempted = true
                )
            } else {
                com.example.model.ArtistBioState(
                    artistName = artistName,
                    isLoading = false,
                    hasAttempted = true
                )
            }
            artistBioCache[cacheKey] = resolved
            if (playbackState.value.currentTrack?.artist?.trim().equals(artistName, ignoreCase = true)) {
                _currentArtistBio.value = resolved
            }
        }
    }

    private fun enrichCatalogMissingArtworkInBackground() {
        if (artworkEnrichJob?.isActive == true) return
        artworkEnrichJob = viewModelScope.launch(Dispatchers.IO) {
            PlexLibrarySyncWorker.enrichMissingArtworkFromInternet(
                dao = dao,
                maxArtists = 6,
                maxAlbums = 8,
                maxTracks = 8
            )
        }
    }

    private inline fun <T> mapListIfChanged(list: List<T>, transform: (T) -> T): List<T> {
        var changed = false
        val mapped = list.map { item ->
            val next = transform(item)
            if (next !== item && next != item) changed = true
            next
        }
        return if (changed) mapped else list
    }

    private fun applyResolvedArtworkToInMemoryState(
        type: String,
        key: String,
        coverUrl: String,
        artistUrl: String
    ) {
        if (coverUrl.isBlank() && artistUrl.isBlank()) return
        viewModelScope.launch(Dispatchers.Default) {
            when (type) {
                "artist" -> {
                    if (_artists.value.size <= 500) {
                        _artists.update { list ->
                            mapListIfChanged(list) { art ->
                                if ((art.ratingKey == key || art.name.equals(key, ignoreCase = true)) &&
                                    (art.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(art.thumbUrl))
                                ) {
                                    art.copy(thumbUrl = coverUrl)
                                } else {
                                    art
                                }
                            }
                        }
                    }
                    _selectedArtist.update { sel ->
                        if (sel != null && (sel.ratingKey == key || sel.name.equals(key, ignoreCase = true)) &&
                            (sel.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(sel.thumbUrl))
                        ) {
                            sel.copy(thumbUrl = coverUrl)
                        } else {
                            sel
                        }
                    }
                    val artistName = _artists.value.firstOrNull { it.ratingKey == key }?.name ?: key
                    fun enrichArtistOnTrack(trk: Track): Track {
                        if (!trk.artist.equals(artistName, ignoreCase = true)) return trk
                        val nextCover = if (trk.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(trk.thumbUrl)) coverUrl else trk.thumbUrl
                        val nextArtist = if (trk.artistThumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(trk.artistThumbUrl)) coverUrl else trk.artistThumbUrl
                        return if (nextCover != trk.thumbUrl || nextArtist != trk.artistThumbUrl) {
                            trk.copy(thumbUrl = nextCover, artistThumbUrl = nextArtist)
                        } else {
                            trk
                        }
                    }
                    if (_tracks.value.size <= 500) {
                        _tracks.update { list -> mapListIfChanged(list, ::enrichArtistOnTrack) }
                    }
                    _recentlyAddedTracks.update { list -> mapListIfChanged(list, ::enrichArtistOnTrack) }
                    _recentlyPlayedTracks.update { list -> mapListIfChanged(list, ::enrichArtistOnTrack) }
                    playerManager.updateTrackArtwork(artistName = artistName, coverUrl = coverUrl, artistUrl = coverUrl)
                }
                "album" -> {
                    val parts = key.split("|")
                    val keyPartArtist = if (parts.size >= 2) parts[0] else ""
                    val keyPartAlbum = if (parts.size >= 2) parts[1] else ""
                    var matchedAlbumTitle = keyPartAlbum
                    var matchedArtistName = keyPartArtist

                    if (_albums.value.size <= 500) {
                        _albums.update { list ->
                            mapListIfChanged(list) { alb ->
                                val matches = alb.ratingKey == key ||
                                    (keyPartAlbum.isNotBlank() && alb.title.equals(keyPartAlbum, ignoreCase = true) &&
                                        (keyPartArtist.isBlank() || alb.artist.equals(keyPartArtist, ignoreCase = true)))
                                if (matches) {
                                    matchedAlbumTitle = alb.title
                                    matchedArtistName = alb.artist
                                    if (alb.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(alb.thumbUrl)) {
                                        alb.copy(thumbUrl = coverUrl)
                                    } else {
                                        alb
                                    }
                                } else {
                                    alb
                                }
                            }
                        }
                    }
                    _recentlyAddedAlbums.update { list ->
                        mapListIfChanged(list) { alb ->
                            val matches = alb.ratingKey == key ||
                                (matchedAlbumTitle.isNotBlank() && alb.title.equals(matchedAlbumTitle, ignoreCase = true))
                            if (matches && (alb.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(alb.thumbUrl))) {
                                alb.copy(thumbUrl = coverUrl)
                            } else {
                                alb
                            }
                        }
                    }
                    _selectedAlbum.update { sel ->
                        if (sel != null && (sel.ratingKey == key || (matchedAlbumTitle.isNotBlank() && sel.title.equals(matchedAlbumTitle, ignoreCase = true))) &&
                            (sel.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(sel.thumbUrl))
                        ) {
                            sel.copy(thumbUrl = coverUrl)
                        } else {
                            sel
                        }
                    }
                    fun enrichAlbumOnTrack(trk: Track): Track {
                        val matches = trk.parentRatingKey == key ||
                            (matchedAlbumTitle.isNotBlank() && trk.album.equals(matchedAlbumTitle, ignoreCase = true) &&
                                (matchedArtistName.isBlank() || trk.artist.equals(matchedArtistName, ignoreCase = true)))
                        if (!matches) return trk
                        val nextCover = if (trk.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(trk.thumbUrl)) coverUrl else trk.thumbUrl
                        val nextArtist = when {
                            artistUrl.isNotBlank() && (trk.artistThumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(trk.artistThumbUrl)) -> artistUrl
                            trk.artistThumbUrl.isBlank() -> nextCover
                            else -> trk.artistThumbUrl
                        }
                        return if (nextCover != trk.thumbUrl || nextArtist != trk.artistThumbUrl) {
                            trk.copy(thumbUrl = nextCover, artistThumbUrl = nextArtist)
                        } else {
                            trk
                        }
                    }
                    if (_tracks.value.size <= 500) {
                        _tracks.update { list -> mapListIfChanged(list, ::enrichAlbumOnTrack) }
                    }
                    _recentlyAddedTracks.update { list -> mapListIfChanged(list, ::enrichAlbumOnTrack) }
                    _recentlyPlayedTracks.update { list -> mapListIfChanged(list, ::enrichAlbumOnTrack) }
                    playerManager.updateTrackArtwork(
                        albumTitle = matchedAlbumTitle,
                        artistName = matchedArtistName,
                        coverUrl = coverUrl,
                        artistUrl = artistUrl
                    )
                }
                "track" -> {
                    var matchedAlbumTitle = ""
                    var matchedArtistName = ""
                    fun enrichTrack(trk: Track): Track {
                        val matches = trk.ratingKey == key || trk.id == key
                        if (!matches) return trk
                        matchedAlbumTitle = trk.album
                        matchedArtistName = trk.artist
                        val nextCover = if (trk.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(trk.thumbUrl)) coverUrl else trk.thumbUrl
                        val nextArtist = when {
                            artistUrl.isNotBlank() && (trk.artistThumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(trk.artistThumbUrl)) -> artistUrl
                            trk.artistThumbUrl.isBlank() -> nextCover
                            else -> trk.artistThumbUrl
                        }
                        return if (nextCover != trk.thumbUrl || nextArtist != trk.artistThumbUrl) {
                            trk.copy(thumbUrl = nextCover, artistThumbUrl = nextArtist)
                        } else {
                            trk
                        }
                    }
                    if (_tracks.value.size <= 500) {
                        _tracks.update { list -> mapListIfChanged(list, ::enrichTrack) }
                    }
                    _recentlyAddedTracks.update { list -> mapListIfChanged(list, ::enrichTrack) }
                    _recentlyPlayedTracks.update { list -> mapListIfChanged(list, ::enrichTrack) }
                    playerManager.updateTrackArtwork(
                        ratingKey = key,
                        albumTitle = matchedAlbumTitle,
                        artistName = matchedArtistName,
                        coverUrl = coverUrl,
                        artistUrl = artistUrl
                    )
                }
            }
        }
    }

    fun selectArtist(artist: Artist?) {
        _selectedArtist.value = artist
        if (artist != null) {
            if (artist.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(artist.thumbUrl)) {
                OnlineArtworkClient.enqueueArtistLookup(artist.ratingKey, artist.name)
            }
            viewModelScope.launch(Dispatchers.IO) {
                val active = _activeAccount.value
                val dbTracks = (if (active != null) {
                    dao.getTracksForArtist(active.id, artist.name)
                } else {
                    emptyList()
                }).ifEmpty {
                    dao.getAllTracksForArtist(artist.name)
                }.map { it.toModel() }

                val cachedTracks = offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                    .filter {
                        it.artist.contains(artist.name, ignoreCase = true) ||
                            LibraryDistributionPromptEngine.matchesArtistCredit(it, artist.name)
                    }
                val inMemoryCollabMatches = _tracks.value.filter {
                    LibraryDistributionPromptEngine.matchesArtistCredit(it, artist.name)
                }
                val mergedTracks = (dbTracks + cachedTracks + inMemoryCollabMatches).distinctBy { it.ratingKey.ifBlank { it.id } }

                val dbAlbums = (if (active != null) {
                    dao.getAlbumsForArtist(active.id, artist.name)
                } else {
                    emptyList()
                }).ifEmpty {
                    dao.getAllAlbumsForArtist(artist.name)
                }.map { it.toModel() }

                val cachedAlbums = OfflineMetadataCacheRepository.deriveAlbumsFromCachedTracks(cachedTracks)
                val mergedAlbums = (dbAlbums + cachedAlbums).distinctBy { it.ratingKey.ifBlank { it.id } }

                if (mergedTracks.isNotEmpty()) {
                    _tracks.update { current -> (mergedTracks + current).distinctBy { it.ratingKey.ifBlank { it.id } } }
                }
                if (mergedAlbums.isNotEmpty()) {
                    _albums.update { current -> (mergedAlbums + current).distinctBy { it.ratingKey.ifBlank { it.id } } }
                }
            }
        }
    }

    fun selectAlbum(album: Album?) {
        _selectedAlbum.value = album
        if (album != null) {
            if (album.thumbUrl.isBlank() || OnlineArtworkClient.hasServerUrlFailed(album.thumbUrl)) {
                OnlineArtworkClient.enqueueAlbumLookup(album.ratingKey, album.title, album.artist)
            }
            viewModelScope.launch(Dispatchers.IO) {
                val active = _activeAccount.value
                val dbAlbumTracks = (if (active != null) {
                    dao.getTracksForAlbum(active.id, album.ratingKey, album.title)
                } else {
                    emptyList()
                }).ifEmpty {
                    dao.getAllTracksForAlbum(album.ratingKey, album.title)
                }.map { it.toModel() }

                val cachedAlbumTracks = offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                    .filter {
                        it.parentRatingKey == album.ratingKey ||
                            it.album.equals(album.title, ignoreCase = true)
                    }
                val mergedAlbumTracks = (dbAlbumTracks + cachedAlbumTracks).distinctBy { it.ratingKey.ifBlank { it.id } }
                if (mergedAlbumTracks.isNotEmpty()) {
                    _tracks.update { current -> (mergedAlbumTracks + current).distinctBy { it.ratingKey.ifBlank { it.id } } }
                }
                // Cache frequently accessed album and its tracks into Room & disk LRU for offline browsing
                offlineMetadataRepository.cacheFrequentlyAccessedAlbum(
                    album = album,
                    tracks = mergedAlbumTracks,
                    serverId = active?.id ?: "local",
                    sectionId = active?.selectedSectionIds?.firstOrNull() ?: "1"
                )
            }
        }
    }

    /**
     * Navigates directly from the Now Playing screen to the [track]'s artist detail view.
     */
    fun navigateToArtistForTrack(track: Track) {
        val artistName = track.artist.trim()
        if (artistName.isEmpty()) return
        val existingArtist = _artists.value.firstOrNull {
            it.name.equals(artistName, ignoreCase = true)
        } ?: Artist(
            id = "artist_${artistName.lowercase().replace(" ", "_")}",
            ratingKey = "artist_${artistName.lowercase().replace(" ", "_")}",
            name = artistName,
            thumbUrl = track.artistThumbUrl.ifBlank { track.thumbUrl },
            bio = "",
            albumCount = 1,
            trackCount = 1,
            isPinned = false
        )
        _selectedAlbum.value = null
        selectArtist(existingArtist)
        setNowPlayingExpanded(false)
    }

    /**
     * Navigates directly from the Now Playing screen to the [track]'s album detail view.
     */
    fun navigateToAlbumForTrack(track: Track) {
        val albumTitle = track.album.trim()
        if (albumTitle.isEmpty()) return
        val existingAlbum = _albums.value.firstOrNull {
            (track.parentRatingKey.isNotBlank() && it.ratingKey == track.parentRatingKey) ||
                (it.title.equals(albumTitle, ignoreCase = true) && it.artist.equals(track.artist, ignoreCase = true))
        } ?: Album(
            id = track.parentRatingKey.ifBlank { "album_${albumTitle.lowercase().replace(" ", "_")}" },
            ratingKey = track.parentRatingKey.ifBlank { "album_${albumTitle.lowercase().replace(" ", "_")}" },
            title = albumTitle,
            artist = track.artist,
            year = track.year,
            thumbUrl = track.thumbUrl,
            trackCount = 1,
            genre = track.genre,
            isPinned = false
        )
        _selectedArtist.value = null
        selectAlbum(existingAlbum)
        setNowPlayingExpanded(false)
    }

    // =========================================================================
    // SMART CACHE & OFFLINE STORAGE CONTROLS
    // =========================================================================

    fun selectStorageVolume(volumeId: String) {
        playerManager.storageManager.selectStorageVolume(volumeId)
    }

    fun setSmartCacheLimitMb(limitMb: Int) {
        playerManager.storageManager.setSmartCacheLimitMb(limitMb)
    }

    fun setOfflineDownloadLimitMb(limitMb: Int) {
        playerManager.storageManager.setOfflineDownloadLimitMb(limitMb)
    }

    fun setAggressiveSmartCacheEnabled(enabled: Boolean) {
        playerManager.storageManager.setAggressiveSmartCacheEnabled(enabled)
    }

    fun setDownloadOverWifiOnly(enabled: Boolean) {
        playerManager.storageManager.setDownloadOverWifiOnly(enabled)
    }

    fun clearSmartCache() {
        playerManager.storageManager.clearSmartCache()
    }

    fun clearAllDownloads() {
        playerManager.storageManager.clearAllDownloads()
    }

    fun downloadTrack(track: Track) {
        playerManager.downloadTrack(track)
    }

    fun downloadAlbum(album: Album, specificTracks: List<Track>? = null) {
        val currentTracks = specificTracks ?: _tracks.value
        playerManager.downloadAlbum(album, currentTracks)
    }

    fun removeDownload(ratingKey: String) {
        playerManager.removeDownload(ratingKey)
    }

    fun isTrackDownloaded(ratingKey: String): Boolean {
        return playerManager.storageManager.isDownloaded(ratingKey)
    }

    /**
     * Resolves all cached/indexed tracks for [album] from Room SQLite (`indexed_tracks` and
     * `cached_recently_played_metadata`) and starts playback immediately.
     */
    fun playAlbum(album: Album, shuffle: Boolean = false) {
        viewModelScope.launch {
            val albumTracks = withContext(Dispatchers.IO) {
                val active = _activeAccount.value
                val dbAlbumTracks = (if (active != null) {
                    dao.getTracksForAlbum(active.id, album.ratingKey, album.title)
                } else {
                    emptyList()
                }).ifEmpty {
                    dao.getAllTracksForAlbum(album.ratingKey, album.title)
                }.map { it.toModel() }

                val cachedAlbumTracks = offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                    .filter {
                        it.parentRatingKey == album.ratingKey ||
                            it.album.equals(album.title, ignoreCase = true)
                    }
                val inMemoryMatches = (_tracks.value + _recentlyAddedTracks.value)
                    .filter {
                        it.parentRatingKey == album.ratingKey ||
                            it.album.equals(album.title, ignoreCase = true)
                    }
                val resolved = (dbAlbumTracks + cachedAlbumTracks + inMemoryMatches)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                    .sortedWith(compareBy<Track> { it.trackIndex }.thenBy { it.title })

                if (resolved.isNotEmpty()) {
                    offlineMetadataRepository.cacheFrequentlyAccessedAlbum(
                        album = album,
                        tracks = resolved,
                        serverId = active?.id ?: "local",
                        sectionId = active?.selectedSectionIds?.firstOrNull() ?: "1"
                    )
                }
                resolved
            }
            if (albumTracks.isNotEmpty()) {
                val queueToPlay = if (shuffle) albumTracks.shuffled() else albumTracks
                playTrack(queueToPlay.first(), queueToPlay)
            } else {
                // Open album details if no tracks are immediately resolved
                selectAlbum(album)
            }
        }
    }

    fun toggleFavorite(track: Track) {
        val targetKey = track.ratingKey.trim().ifBlank { track.id.trim() }
        val targetId = track.id.trim().ifBlank { targetKey }
        if (targetKey.isBlank() && track.title.isBlank()) return

        fun matchesTrack(candidate: Track): Boolean {
            val cKey = candidate.ratingKey.trim()
            val cId = candidate.id.trim()
            if (targetKey.isNotEmpty() && (cKey == targetKey || cId == targetKey)) return true
            if (targetId.isNotEmpty() && (cKey == targetId || cId == targetId)) return true
            if (track.title.isNotBlank() &&
                candidate.title.trim().equals(track.title.trim(), ignoreCase = true) &&
                (track.artist.isBlank() || candidate.artist.trim().equals(track.artist.trim(), ignoreCase = true))
            ) {
                return true
            }
            return false
        }

        // Resolve authoritative current favorite status from live playback state or catalog
        val liveCurrent = playbackState.value.currentTrack
        val currentIsFav = when {
            liveCurrent != null && matchesTrack(liveCurrent) -> liveCurrent.isFavorite
            else -> _wholeLibraryIndex.value.firstOrNull(::matchesTrack)?.isFavorite
                ?: _tracks.value.firstOrNull(::matchesTrack)?.isFavorite
                ?: track.isFavorite
        }
        val isFav = !currentIsFav

        // 1. Update Now Playing & queue immediately in 0ms on the calling thread
        playerManager.updateTrackFavoriteState(
            ratingKey = targetKey,
            isFavorite = isFav,
            trackId = targetId,
            title = track.title,
            artist = track.artist
        )

        // 2. Update all in-memory catalog lists immediately
        _tracks.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(isFavorite = isFav) else it }
        }
        _wholeLibraryIndex.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(isFavorite = isFav) else it }
        }
        _recentlyPlayedTracks.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(isFavorite = isFav) else it }
        }
        _recentlyAddedTracks.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(isFavorite = isFav) else it }
        }

        // 2b. Immediately add/remove the track in the Favorites playlist ("pl-favorites") in _playlists and PlaylistStorage
        val persistKey = targetKey.ifBlank { "fav_${track.title.lowercase().replace(" ", "_")}" }
        val resolvedFavTrack = (_wholeLibraryIndex.value.firstOrNull(::matchesTrack)
            ?: _tracks.value.firstOrNull(::matchesTrack)
            ?: track).copy(
            id = targetId.ifBlank { persistKey },
            ratingKey = persistKey,
            isFavorite = isFav
        )
        val existingFavPlaylist = _playlists.value.firstOrNull { it.id == "pl-favorites" }
            ?: playlistStorage.getSavedPlaylists().firstOrNull { it.id == "pl-favorites" }
            ?: Playlist(
                id = "pl-favorites",
                title = "Favorite Tracks",
                description = "Loved songs from your Plex library",
                trackCount = 0,
                durationTotalMs = 0L,
                thumbUrl = resolvedFavTrack.thumbUrl,
                tracks = emptyList(),
                isSystemPlaylist = true
            )
        val updatedFavTracks = if (isFav) {
            (listOf(resolvedFavTrack) + existingFavPlaylist.tracks.filterNot(::matchesTrack))
                .distinctBy { it.ratingKey.ifBlank { it.id } }
        } else {
            existingFavPlaylist.tracks.filterNot(::matchesTrack)
        }
        val updatedFavPlaylist = existingFavPlaylist.copy(
            tracks = updatedFavTracks,
            trackCount = updatedFavTracks.size,
            durationTotalMs = updatedFavTracks.sumOf { it.durationMs },
            description = "${updatedFavTracks.size} loved songs from your Plex library",
            thumbUrl = updatedFavTracks.firstOrNull()?.thumbUrl?.takeIf { it.isNotBlank() }
                ?: existingFavPlaylist.thumbUrl,
            updatedAtMs = System.currentTimeMillis()
        )
        playlistStorage.saveOrUpdatePlaylist(updatedFavPlaylist)
        _playlists.update { current ->
            if (current.any { it.id == "pl-favorites" }) {
                current.map { if (it.id == "pl-favorites") updatedFavPlaylist else it }
            } else if (isFav) {
                listOf(updatedFavPlaylist) + current
            } else {
                current
            }
        }

        // 3. Persist asynchronously to Room SQLite
        viewModelScope.launch(Dispatchers.IO) {
            dao.updateIndexedTrackFavorite(persistKey, isFav)
            offlineMetadataRepository.updateFavoriteStatus(persistKey, isFav)
            if (isFav) {
                dao.addFavorite(
                    FavoriteTrackEntity(
                        ratingKey = persistKey,
                        title = resolvedFavTrack.title,
                        artist = resolvedFavTrack.artist,
                        album = resolvedFavTrack.album,
                        durationMs = resolvedFavTrack.durationMs,
                        streamUrl = resolvedFavTrack.streamUrl,
                        thumbUrl = resolvedFavTrack.thumbUrl,
                        artistThumbUrl = resolvedFavTrack.artistThumbUrl
                    )
                )
            } else {
                dao.removeFavorite(persistKey)
            }
            if (isFav) {
                // Enqueue WorkManager background lyrics pre-fetch for the favorited track's album
                LyricsPrefetchScheduler.enqueueFavoriteAlbumsLyricsPrefetch(
                    context = getApplication(),
                    albumRatingKey = resolvedFavTrack.parentRatingKey,
                    albumTitle = resolvedFavTrack.album,
                    artistName = resolvedFavTrack.artist
                )
            }
            scheduleBackupSnapshot()
        }
    }

    /**
     * Toggles favorite status for [album] and automatically triggers WorkManager background
     * synced-lyrics pre-fetching for all tracks on the album when favorited.
     */
    fun toggleFavoriteAlbum(album: Album) {
        val key = album.ratingKey.ifBlank { album.id }
        if (key.isBlank()) return
        val favItemId = "fav_album:$key"
        val pinItemId = "album:$key"

        viewModelScope.launch {
            val currentlyFav = withContext(Dispatchers.IO) {
                dao.isPinned(favItemId) || album.isFavorite
            }
            if (currentlyFav) {
                withContext(Dispatchers.IO) {
                    dao.removePin(favItemId)
                }
                _albums.update { list ->
                    mapListIfChanged(list) { if (it.id == album.id || it.ratingKey == key) it.copy(isFavorite = false) else it }
                }
                _selectedAlbum.update { sel ->
                    if (sel != null && (sel.id == album.id || sel.ratingKey == key)) sel.copy(isFavorite = false) else sel
                }
            } else {
                withContext(Dispatchers.IO) {
                    dao.addPin(
                        PinnedItemEntity(
                            itemId = favItemId,
                            itemType = "FAVORITE_ALBUM",
                            title = album.title,
                            subtitle = album.artist,
                            thumbUrl = album.thumbUrl,
                            colorHex = 0xFFEC008C
                        )
                    )
                }
                _albums.update { list ->
                    mapListIfChanged(list) { if (it.id == album.id || it.ratingKey == key) it.copy(isFavorite = true) else it }
                }
                _selectedAlbum.update { sel ->
                    if (sel != null && (sel.id == album.id || sel.ratingKey == key)) sel.copy(isFavorite = true) else sel
                }
                prefetchLyricsForAlbum(album)
            }
            scheduleBackupSnapshot()
        }
    }

    /**
     * Enqueues a WorkManager background pre-fetch job for [album]'s synced lyrics and
     * runs an immediate background pre-fetch pass so tracks are cached for instant display.
     */
    fun prefetchLyricsForAlbum(album: Album) {
        val key = album.ratingKey.ifBlank { album.id }
        LyricsPrefetchScheduler.enqueueFavoriteAlbumsLyricsPrefetch(
            context = getApplication(),
            albumRatingKey = key,
            albumTitle = album.title,
            artistName = album.artist,
            upgradePlainToSynced = true
        )
        viewModelScope.launch(Dispatchers.IO) {
            _isPrefetchingLyrics.value = true
            _lyricsPrefetchStatusMessage.value = "Pre-fetching synced lyrics for \"${album.title}\"..."
            try {
                val outcome = FavoriteAlbumsLyricsPrefetchWorker.performFavoriteAlbumsLyricsPrefetch(
                    dao = dao,
                    serverStorage = serverStorage,
                    plexClient = plexClient,
                    onlineLyricsClient = onlineLyricsClient,
                    targetAlbumRatingKey = key,
                    targetAlbumTitle = album.title,
                    targetArtistName = album.artist,
                    upgradePlainToSynced = true,
                    onProgress = { prog ->
                        _lyricsPrefetchStatusMessage.value = prog.statusMessage
                    }
                )
                _lyricsPrefetchStatusMessage.value = outcome.statusMessage
                syncInMemoryTracksLyricsFromRoom()
                scheduleBackupSnapshot(delayMs = 800L)
            } catch (e: Exception) {
                Log.w("ZuneViewModel", "Error pre-fetching lyrics for album ${album.title}", e)
            } finally {
                _isPrefetchingLyrics.value = false
            }
        }
    }

    fun togglePin(
        itemId: String,
        type: String,
        title: String,
        subtitle: String,
        thumbUrl: String,
        colorHex: Long
    ) {
        viewModelScope.launch {
            if (dao.isPinned(itemId)) {
                dao.removePin(itemId)
            } else {
                dao.addPin(
                    PinnedItemEntity(
                        itemId = itemId,
                        itemType = type,
                        title = title,
                        subtitle = subtitle,
                        thumbUrl = thumbUrl,
                        colorHex = colorHex
                    )
                )
                if (type.equals("ALBUM", ignoreCase = true)) {
                    val cleanKey = itemId.removePrefix("album:").trim()
                    LyricsPrefetchScheduler.enqueueFavoriteAlbumsLyricsPrefetch(
                        context = getApplication(),
                        albumRatingKey = cleanKey,
                        albumTitle = title,
                        artistName = subtitle
                    )
                }
            }
            scheduleBackupSnapshot()
        }
    }

    /**
     * Evolves the compressed library distribution digest (`CLDD/1`) for the given [userQuery]
     * using the complete local whole-library index so playlist design adapts to the entire catalog.
     */
    fun evolveLibraryPromptDigest(userQuery: String = "") {
        viewModelScope.launch(Dispatchers.Default) {
            val pool = (_wholeLibraryIndex.value + _tracks.value + _recentlyAddedTracks.value + _recentlyPlayedTracks.value)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
            val evolved = LibraryDistributionPromptEngine.evolveDistributionDigest(
                tracks = pool,
                habits = listeningHabits.value,
                userQuery = userQuery,
                previousDigest = _libraryDistributionDigest.value
            )
            _libraryDistributionDigest.value = evolved
        }
    }

    /**
     * Generates an on-demand dynamic playlist from [userQuery] using the evolved `CLDD/1`
     * library distribution digest and the complete local whole-library index.
     */
    fun generateDynamicAiPlaylist(userQuery: String, playImmediately: Boolean = true) {
        viewModelScope.launch(Dispatchers.Default) {
            val pool = (_wholeLibraryIndex.value + _tracks.value + _recentlyAddedTracks.value + _recentlyPlayedTracks.value)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
            if (pool.isEmpty()) return@launch

            _isGeneratingAiPlaylist.value = true
            try {
                val habitsList = listeningHabits.value
                val evolvedDigest = LibraryDistributionPromptEngine.evolveDistributionDigest(
                    tracks = pool,
                    habits = habitsList,
                    userQuery = userQuery,
                    previousDigest = _libraryDistributionDigest.value
                )
                _libraryDistributionDigest.value = evolvedDigest

                val providerConfig = _playbackSettings.value.openAiProvider
                val generated = if (providerConfig.isReadyForRequests()) {
                    val planResult = openAiClient.requestPlaylistFilterPlan(
                        config = providerConfig,
                        userQuery = userQuery,
                        digest = evolvedDigest
                    )
                    planResult.fold(
                        onSuccess = { aiPlan ->
                            val label = buildString {
                                append(providerConfig.providerLabel.ifBlank { "OpenAI-Compatible" })
                                if (providerConfig.model.isNotBlank()) {
                                    append(" (").append(providerConfig.model).append(")")
                                }
                            }
                            LibraryDistributionPromptEngine.generateDynamicPlaylistFromAiPlan(
                                userQuery = userQuery,
                                aiPlan = aiPlan,
                                providerLabel = label,
                                tracks = pool,
                                habits = habitsList,
                                previousDigest = evolvedDigest
                            )
                        },
                        onFailure = { error ->
                            Log.w("ZuneViewModel", "OpenAI-compatible provider fallback to local CLDD/1: ${error.message}")
                            LibraryDistributionPromptEngine.generateDynamicPlaylistFromPrompt(
                                userQuery = userQuery,
                                tracks = pool,
                                habits = habitsList,
                                previousDigest = evolvedDigest
                            )
                        }
                    )
                } else {
                    LibraryDistributionPromptEngine.generateDynamicPlaylistFromPrompt(
                        userQuery = userQuery,
                        tracks = pool,
                        habits = habitsList,
                        previousDigest = evolvedDigest
                    )
                }

                withContext(Dispatchers.IO) {
                    playlistStorage.saveOrUpdatePlaylist(generated.playlist)
                }

                _libraryDistributionDigest.value = generated.digest
                _lastGeneratedAiPlaylist.value = generated
                _playlists.update { existing ->
                    listOf(generated.playlist) + existing.filterNot { it.id == generated.playlist.id }
                }
                if (playImmediately && generated.playlist.tracks.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playTrack(generated.playlist.tracks.first(), generated.playlist.tracks)
                    }
                }
            } finally {
                _isGeneratingAiPlaylist.value = false
            }
        }
    }

    /**
     * Edits any playlist (including AI-generated lists and system/custom playlists)
     * and persists changes across catalog refreshes and app restarts.
     */
    fun updatePlaylist(
        playlistId: String,
        title: String,
        description: String,
        tracks: List<Track>
    ) {
        val cleanTitle = title.trim().ifBlank { "Untitled Playlist" }
        val cleanDesc = description.trim()
        val dedupedTracks = tracks.distinctBy { it.ratingKey.ifBlank { it.id } }
        val existing = _playlists.value.firstOrNull { it.id == playlistId }
            ?: playlistStorage.getSavedPlaylists().firstOrNull { it.id == playlistId }
            ?: Playlist(
                id = playlistId,
                title = cleanTitle,
                description = cleanDesc,
                trackCount = dedupedTracks.size,
                durationTotalMs = dedupedTracks.sumOf { it.durationMs },
                thumbUrl = dedupedTracks.firstOrNull()?.thumbUrl.orEmpty(),
                tracks = dedupedTracks
            )
        val updated = existing.copy(
            title = cleanTitle,
            description = cleanDesc,
            tracks = dedupedTracks,
            trackCount = dedupedTracks.size,
            durationTotalMs = dedupedTracks.sumOf { it.durationMs },
            thumbUrl = dedupedTracks.firstOrNull()?.thumbUrl?.takeIf { it.isNotBlank() } ?: existing.thumbUrl,
            updatedAtMs = System.currentTimeMillis()
        )
        playlistStorage.saveOrUpdatePlaylist(updated)
        _playlists.update { current ->
            if (current.any { it.id == playlistId }) {
                current.map { if (it.id == playlistId) updated else it }
            } else {
                listOf(updated) + current
            }
        }
        _lastGeneratedAiPlaylist.update { current ->
            if (current != null && current.playlist.id == playlistId) {
                current.copy(playlist = updated)
            } else {
                current
            }
        }
    }

    /**
     * Adds [track] directly to the playlist identified by [playlistId] (or creates/updates it)
     * and synchronously persists the change to [PlaylistStorage].
     */
    fun addTrackToPlaylist(playlistId: String, track: Track) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return
        val enrichedTrack = _wholeLibraryIndex.value.firstOrNull { it.ratingKey.ifBlank { it.id } == key }
            ?: _tracks.value.firstOrNull { it.ratingKey.ifBlank { it.id } == key }
            ?: track

        if (playlistId == "pl-favorites" && !enrichedTrack.isFavorite) {
            toggleFavorite(enrichedTrack)
        }

        val existing = _playlists.value.firstOrNull { it.id == playlistId }
            ?: playlistStorage.getSavedPlaylists().firstOrNull { it.id == playlistId }
            ?: if (playlistId == "pl-favorites") {
                Playlist(
                    id = "pl-favorites",
                    title = "Favorite Tracks",
                    description = "Loved songs from your Plex library",
                    trackCount = 0,
                    durationTotalMs = 0L,
                    thumbUrl = enrichedTrack.thumbUrl,
                    tracks = emptyList(),
                    isSystemPlaylist = true
                )
            } else {
                return
            }

        val updatedTracks = (existing.tracks + enrichedTrack).distinctBy { it.ratingKey.ifBlank { it.id } }
        val updated = existing.copy(
            tracks = updatedTracks,
            trackCount = updatedTracks.size,
            durationTotalMs = updatedTracks.sumOf { it.durationMs },
            thumbUrl = existing.thumbUrl.ifBlank { updatedTracks.firstOrNull()?.thumbUrl.orEmpty() },
            updatedAtMs = System.currentTimeMillis()
        )
        playlistStorage.saveOrUpdatePlaylist(updated)
        _playlists.update { current ->
            if (current.any { it.id == playlistId }) {
                current.map { if (it.id == playlistId) updated else it }
            } else {
                listOf(updated) + current
            }
        }
        _lastGeneratedAiPlaylist.update { current ->
            if (current != null && current.playlist.id == playlistId) {
                current.copy(playlist = updated)
            } else {
                current
            }
        }
    }

    /**
     * Removes the track matching [trackKey] directly from the playlist identified by [playlistId]
     * and synchronously persists the updated tracklist to [PlaylistStorage].
     */
    fun removeTrackFromPlaylist(playlistId: String, trackKey: String) {
        val cleanKey = trackKey.trim()
        if (cleanKey.isBlank()) return
        val existing = _playlists.value.firstOrNull { it.id == playlistId }
            ?: playlistStorage.getSavedPlaylists().firstOrNull { it.id == playlistId }
            ?: return

        val removedTrack = existing.tracks.firstOrNull {
            it.ratingKey.ifBlank { it.id } == cleanKey || it.id == cleanKey || it.ratingKey == cleanKey
        }
        if (playlistId == "pl-favorites" && removedTrack != null && removedTrack.isFavorite) {
            toggleFavorite(removedTrack)
        }

        val updatedTracks = existing.tracks.filterNot {
            it.ratingKey.ifBlank { it.id } == cleanKey || it.id == cleanKey || it.ratingKey == cleanKey
        }
        val updated = existing.copy(
            tracks = updatedTracks,
            trackCount = updatedTracks.size,
            durationTotalMs = updatedTracks.sumOf { it.durationMs },
            thumbUrl = updatedTracks.firstOrNull()?.thumbUrl?.takeIf { it.isNotBlank() } ?: existing.thumbUrl,
            updatedAtMs = System.currentTimeMillis()
        )
        playlistStorage.saveOrUpdatePlaylist(updated)
        _playlists.update { current ->
            current.map { if (it.id == playlistId) updated else it }
        }
        _lastGeneratedAiPlaylist.update { current ->
            if (current != null && current.playlist.id == playlistId) {
                current.copy(playlist = updated)
            } else {
                current
            }
        }
    }

    /**
     * Deletes any playlist (including AI-generated lists) and persists deletion across
     * Room catalog refreshes and app restarts.
     */
    fun deletePlaylist(playlistId: String) {
        playlistStorage.deletePlaylist(playlistId)
        _playlists.update { current -> current.filterNot { it.id == playlistId } }
        _lastGeneratedAiPlaylist.update { current ->
            if (current != null && current.playlist.id == playlistId) null else current
        }
    }

    /**
     * Creates and persists a brand-new user playlist from selected library tracks.
     */
    fun createCustomPlaylist(
        title: String,
        description: String,
        tracks: List<Track>
    ): Playlist {
        val cleanTitle = title.trim().ifBlank { "Custom Playlist" }
        val cleanDesc = description.trim()
        val dedupedTracks = tracks.distinctBy { it.ratingKey.ifBlank { it.id } }
        val newPlaylist = Playlist(
            id = "pl_custom_${System.currentTimeMillis()}",
            title = cleanTitle,
            description = cleanDesc.ifBlank { "${dedupedTracks.size} hand-picked tracks" },
            trackCount = dedupedTracks.size,
            durationTotalMs = dedupedTracks.sumOf { it.durationMs },
            thumbUrl = dedupedTracks.firstOrNull()?.thumbUrl.orEmpty(),
            tracks = dedupedTracks,
            isAiGenerated = false,
            isSystemPlaylist = false,
            updatedAtMs = System.currentTimeMillis()
        )
        playlistStorage.saveOrUpdatePlaylist(newPlaylist)
        _playlists.update { current -> listOf(newPlaylist) + current.filterNot { it.id == newPlaylist.id } }
        return newPlaylist
    }

    /**
     * Saves and verifies an OpenAI-compatible AI provider configuration against its endpoint.
     */
    fun testOpenAiProviderConnection(config: OpenAiProviderConfig) {
        updatePlaybackSettings(_playbackSettings.value.copy(openAiProvider = config))
        viewModelScope.launch {
            _isTestingAiProvider.value = true
            _aiProviderTestStatus.value = null
            try {
                val result = openAiClient.testConnection(config)
                _aiProviderTestStatus.value = result
            } finally {
                _isTestingAiProvider.value = false
            }
        }
    }

    fun clearAiProviderTestStatus() {
        _aiProviderTestStatus.value = null
    }

    fun consumeRequestedSettingsCategory() {
        _requestedSettingsCategory.value = null
    }

    fun navigateToAiProviderSettings() {
        _requestedSettingsCategory.value = com.example.ui.screens.SettingsCategory.AI_PROVIDER
        _currentSection.value = PivotSection.SETTINGS
        setNowPlayingExpanded(false)
    }

    private fun syncLyricsTranslationStateForTrack(track: Track) {
        lyricsTranslationJob?.cancel()
        val trackKey = track.ratingKey.ifBlank { track.id }
        val sig = LyricsScriptDetector.buildTrackLyricsSignature(trackKey, track.lyrics)
        val cached = translatedLyricsCache[sig]
        _lyricsTranslationState.value = cached ?: LyricsTranslationState(
            trackKey = trackKey,
            lyricsSignature = sig
        )
    }

    /**
     * Searches online providers (`LRCLIB`, `Lyrics.ovh`, `ChartLyrics`) for **English-font
     * (Romanized / Latin-script)** lyrics when the active track's lyrics are not in English script.
     *
     * If no online English-font lyrics are found and [onlineOnly] is `false`:
     * - Uses the user's configured OpenAI-compatible AI provider (if enabled in Settings) to
     *   romanize/transliterate the lyrics into English font, or
     * - Falls back to the built-in deterministic phonetic English-font transliterator.
     */
    fun translateCurrentTrackLyricsToEnglish(
        preferredMode: LyricsDisplayMode = LyricsDisplayMode.BILINGUAL,
        onlineOnly: Boolean = false
    ) {
        val current = playbackState.value.currentTrack ?: return
        val trackKey = current.ratingKey.ifBlank { current.id }
        val rawLyrics = current.lyrics
        if (rawLyrics.isBlank()) return

        val synced = LrcParser.parseSyncedLines(rawLyrics)
        val plain = LrcParser.stripTimestamps(rawLyrics)
        val scriptAnalysis = LyricsScriptDetector.analyzeLines(synced, plain)
        if (!scriptAnalysis.hasNonEnglishScript) {
            return
        }

        val signature = LyricsScriptDetector.buildTrackLyricsSignature(trackKey, rawLyrics)
        val cached = translatedLyricsCache[signature]
        if (cached != null && cached.hasTranslation) {
            val updated = cached.copy(
                displayMode = preferredMode,
                errorMessage = null,
                needsAiProviderConfig = false
            )
            translatedLyricsCache[signature] = updated
            _lyricsTranslationState.value = updated
            return
        }

        val sourceLines = if (synced.isNotEmpty()) {
            synced.map { it.text }
        } else {
            plain.lines()
        }

        lyricsTranslationJob?.cancel()
        lyricsTranslationJob = viewModelScope.launch {
            _lyricsTranslationState.value = LyricsTranslationState(
                trackKey = trackKey,
                lyricsSignature = signature,
                isTranslating = true,
                detectedScript = scriptAnalysis.detectedScriptLabel,
                displayMode = LyricsDisplayMode.ORIGINAL
            )

            // Tier 1: Search online lyrics providers (LRCLIB, Lyrics.ovh, ChartLyrics) for English-font lyrics
            val onlineEnglish = if (_isNetworkAvailable.value) {
                runCatching {
                    onlineLyricsClient.fetchEnglishFontLyrics(
                        title = current.title,
                        artist = current.artist,
                        album = current.album,
                        durationMs = current.durationMs
                    )
                }.getOrNull()
            } else {
                null
            }

            if (onlineEnglish != null && onlineEnglish.text.isNotBlank()) {
                val englishSynced = LrcParser.parseSyncedLines(onlineEnglish.text)
                val englishPlain = LrcParser.stripTimestamps(onlineEnglish.text)
                val alignedLines = if (synced.isNotEmpty()) {
                    LyricsScriptDetector.alignEnglishFontLinesToSynced(synced, onlineEnglish.text)
                } else {
                    LyricsScriptDetector.alignEnglishFontLinesToPlain(plain.lines(), onlineEnglish.text)
                }
                val completedOnline = LyricsTranslationState(
                    trackKey = trackKey,
                    lyricsSignature = signature,
                    isTranslating = false,
                    translatedLines = alignedLines,
                    translatedPlainText = englishPlain,
                    englishSyncedLines = englishSynced,
                    detectedScript = scriptAnalysis.detectedScriptLabel,
                    displayMode = preferredMode,
                    providerLabel = onlineEnglish.source,
                    errorMessage = null,
                    needsAiProviderConfig = false
                )
                cacheAndPublishLyricsTranslation(signature, trackKey, completedOnline)
                return@launch
            }

            if (onlineOnly) {
                // Reset loading state quietly after background auto-search if no online English-font match exists yet
                val activeKeyNow = playbackState.value.currentTrack?.let { it.ratingKey.ifBlank { it.id } }
                if (activeKeyNow == trackKey) {
                    _lyricsTranslationState.value = LyricsTranslationState(
                        trackKey = trackKey,
                        lyricsSignature = signature,
                        isTranslating = false,
                        detectedScript = scriptAnalysis.detectedScriptLabel,
                        displayMode = LyricsDisplayMode.ORIGINAL
                    )
                }
                return@launch
            }

            // Tier 2: Optional user-configured OpenAI-compatible AI provider romanization
            val providerConfig = _playbackSettings.value.openAiProvider
            if (providerConfig.isReadyForRequests()) {
                val aiResult = openAiClient.translateLyricsToEnglish(
                    config = providerConfig,
                    trackTitle = current.title,
                    artistName = current.artist,
                    detectedScript = scriptAnalysis.detectedScriptLabel,
                    lines = sourceLines
                )
                val parsed = aiResult.getOrNull()
                if (parsed != null && parsed.translatedLines.any { it.isNotBlank() }) {
                    val providerName = buildString {
                        append(providerConfig.providerLabel.ifBlank { "OpenAI-Compatible" })
                        if (providerConfig.model.isNotBlank()) {
                            append(" • ").append(providerConfig.model)
                        }
                    }
                    val translatedPlain = if (synced.isNotEmpty()) {
                        parsed.translatedLines.filter { it.isNotBlank() }.joinToString("\n")
                    } else {
                        parsed.translatedLines.joinToString("\n")
                    }
                    val completedAi = LyricsTranslationState(
                        trackKey = trackKey,
                        lyricsSignature = signature,
                        isTranslating = false,
                        translatedLines = parsed.translatedLines,
                        translatedPlainText = translatedPlain,
                        detectedScript = parsed.detectedLanguage.ifBlank { scriptAnalysis.detectedScriptLabel },
                        displayMode = preferredMode,
                        providerLabel = providerName,
                        errorMessage = null,
                        needsAiProviderConfig = false
                    )
                    cacheAndPublishLyricsTranslation(signature, trackKey, completedAi)
                    return@launch
                }
            }

            // Tier 3: Deterministic local phonetic English-font transliteration heuristic
            val phoneticLines = withContext(Dispatchers.Default) {
                LyricsScriptDetector.transliterateLinesToEnglishFont(sourceLines)
            }
            val phoneticPlain = if (synced.isNotEmpty()) {
                phoneticLines.filter { it.isNotBlank() }.joinToString("\n")
            } else {
                phoneticLines.joinToString("\n")
            }
            val completedPhonetic = LyricsTranslationState(
                trackKey = trackKey,
                lyricsSignature = signature,
                isTranslating = false,
                translatedLines = phoneticLines,
                translatedPlainText = phoneticPlain,
                detectedScript = scriptAnalysis.detectedScriptLabel,
                displayMode = preferredMode,
                providerLabel = "Phonetic EN Font",
                errorMessage = null,
                needsAiProviderConfig = false
            )
            cacheAndPublishLyricsTranslation(signature, trackKey, completedPhonetic)
        }
    }

    private fun cacheAndPublishLyricsTranslation(
        signature: String,
        trackKey: String,
        completed: LyricsTranslationState
    ) {
        if (translatedLyricsCache.size >= 64) {
            val dropKeys = translatedLyricsCache.keys.filter { it != signature }.take(16)
            dropKeys.forEach { translatedLyricsCache.remove(it) }
        }
        translatedLyricsCache[signature] = completed
        val activeKeyNow = playbackState.value.currentTrack?.let { it.ratingKey.ifBlank { it.id } }
        if (activeKeyNow == trackKey) {
            _lyricsTranslationState.value = completed
        }
    }

    fun setLyricsTranslationDisplayMode(mode: LyricsDisplayMode) {
        val currentState = _lyricsTranslationState.value
        val updated = currentState.copy(displayMode = mode)
        if (updated.lyricsSignature.isNotBlank() && updated.hasTranslation) {
            translatedLyricsCache[updated.lyricsSignature] = updated
        }
        _lyricsTranslationState.value = updated
    }

    fun dismissLyricsTranslationNotice() {
        _lyricsTranslationState.update {
            it.copy(errorMessage = null, needsAiProviderConfig = false)
        }
    }

    override fun onCleared() {
        super.onCleared()
        pinPollingJob?.cancel()
        deltaLoadJob?.cancel()
        activeSyncJob?.cancel()
        lyricsResolveJob?.cancel()
        lyricsTranslationJob?.cancel()
        artworkEnrichJob?.cancel()
        snapshotSaveJob?.cancel()
        backdropResolveJob?.cancel()
        artistBioResolveJob?.cancel()
        OnlineArtworkClient.onArtworkPersistedListener = null
        try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            networkCallback?.let { cm?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {}
        playerManager.release()
        com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
            this,
            "ZuneViewModel cleared"
        )
    }
}
