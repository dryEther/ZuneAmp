package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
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
import com.example.data.local.toIndexedEntity
import com.example.data.player.AtmosphereEngineSnapshot
import com.example.data.player.AutoBrowseSnapshot
import com.example.data.player.DiagnosticCategory
import com.example.data.player.GeneratedAiPlaylistResult
import com.example.data.player.LibraryDistributionDigest
import com.example.data.player.LibraryDistributionPromptEngine
import com.example.data.player.MusicPlayerManager
import com.example.data.player.PlaybackDiagnosticsLog
import com.example.data.player.PlaybackDiagnosticsSnapshot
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
import com.example.data.local.device.LocalDeviceLibraryProvider
import com.example.data.player.sonic.HybridSonicDataSource
import com.example.data.player.sonic.OnDeviceSonicDataSource
import com.example.data.sync.LocalSonicAnalysisWorker
import com.example.model.Album
import com.example.model.Artist
import com.example.model.LibrarySourceConstants
import com.example.model.LibrarySourceFilter
import com.example.model.LocalMusicFolder
import com.example.model.LocalSonicIndexStatus
import com.example.model.OpenAiProviderConfig
import com.example.model.PivotSection
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.Playlist
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.model.PlexSonicAnalysisStatus
import com.example.model.QuickMix
import com.example.model.SonicEngineMode
import com.example.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class ZuneViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    private val dao = db.plexDao()
    private val localLibraryDao = db.localLibraryDao()
    val localDeviceLibraryProvider = LocalDeviceLibraryProvider(application, dao, localLibraryDao)
    val jellyfinLibraryProvider = com.example.data.remote.JellyfinLibraryProvider(application, dao, localLibraryDao)
    val libraryCacheManager = com.example.data.local.LibraryCacheManager.getInstance(application)
    val musicLibraryRepository = com.example.data.repository.MusicLibraryRepository(dao, libraryCacheManager)
    val offlineMetadataRepository = OfflineMetadataCacheRepository(dao, libraryCacheManager)
    val offlineCacheBackupManager = com.example.data.local.OfflineCacheBackupManager(application)
    val smartWarmStartCache = com.example.data.local.SmartLibraryWarmStartCache(application)
    private val initialWarmStartSnapshot = runCatching { smartWarmStartCache.readSnapshotFast() }.getOrNull()
    private val plexClient = PlexApiClient()
    private val onlineLyricsClient = OnlineLyricsClient()
    private val openAiClient = OpenAiCompatibleClient()
    private val openMusicIntelligenceClient = com.example.data.remote.OpenMusicIntelligenceClient(application)
    val serverStorage = PlexServerStorage(application)
    val playbackSettingsStorage = PlaybackSettingsStorage(application)
    val deviceAudioProfileStore = com.example.data.local.DeviceAudioProfileStore(application)
    val playlistStorage = PlaylistStorage(application)
    val playlistSyncRepository = com.example.data.repository.PlaylistSyncRepository(
        dao = dao,
        plexClient = plexClient,
        offlineMetadataRepository = offlineMetadataRepository,
        legacyPlaylistStorage = playlistStorage
    )
    val playerManager = MusicPlayerManager(application).apply {
        setJellyfinStreamUrlResolver { track, maxBitrate ->
            jellyfinLibraryProvider.buildStreamUrl(track, maxBitrate)
        }
    }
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
    val playbackDiagnostics: StateFlow<PlaybackDiagnosticsSnapshot> = PlaybackDiagnosticsLog.snapshot
    val storageMetrics: StateFlow<StorageMetricsSnapshot> = playerManager.storageManager.storageMetrics
    val downloadedTracks: StateFlow<Map<String, DownloadedTrackInfo>> = playerManager.storageManager.downloadedTracks
    val activeDownloads: StateFlow<Map<String, ActiveDownloadTask>> = playerManager.storageManager.activeDownloads
    val customizationPacksSnapshot: StateFlow<com.example.data.skins.CustomizationPackRegistrySnapshot> =
        customizationPackManager.registrySnapshot

    private val appUpdateController = AppUpdateController(
        scope = viewModelScope,
        repository = appUpdateRepository
    )
    val appUpdateState: StateFlow<com.example.model.AppUpdateUiState> = appUpdateController.state

    private val deviceAudioProfileController = DeviceAudioProfileController(
        scope = viewModelScope,
        store = deviceAudioProfileStore,
        usbDacSnapshot = usbDacSnapshot,
        getCurrentPlaybackSettings = { _playbackSettings.value },
        onApplyRestoredSettings = { restored ->
            _playbackSettings.value = restored
            playerManager.updatePlaybackSettings(restored)
            withContext(Dispatchers.IO) {
                playbackSettingsStorage.saveSettings(restored)
            }
        },
        onFeedback = { message -> postQueueFeedback(message) }
    )
    val savedDeviceAudioProfiles: StateFlow<List<com.example.model.DeviceAudioProfile>> =
        deviceAudioProfileController.savedProfiles

    private val _currentArtistBackdropUrl = MutableStateFlow<String?>(null)
    val currentArtistBackdropUrl: StateFlow<String?> = _currentArtistBackdropUrl.asStateFlow()
    private var backdropResolveJob: Job? = null

    private val _currentArtistBio = MutableStateFlow(com.example.model.ArtistBioState())
    val currentArtistBio: StateFlow<com.example.model.ArtistBioState> = _currentArtistBio.asStateFlow()
    private var artistBioResolveJob: Job? = null
    private val artistBioCache = java.util.concurrent.ConcurrentHashMap<String, com.example.model.ArtistBioState>()

    private val youtubeVideoSearchClient = com.example.data.remote.YouTubeVideoSearchClient()
    private val youtubeVideoOverrideStore = com.example.data.local.YouTubeVideoOverrideStore(application)
    private val _youtubeVideoState = MutableStateFlow(com.example.data.remote.YouTubeVideoSearchState())
    val youtubeVideoState: StateFlow<com.example.data.remote.YouTubeVideoSearchState> = _youtubeVideoState.asStateFlow()
    private var youtubeSearchJob: Job? = null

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

    // Multi-Server Accounts State
    private val _accounts = MutableStateFlow<List<PlexAccount>>(emptyList())
    val accounts: StateFlow<List<PlexAccount>> = _accounts.asStateFlow()

    private val _activeAccount = MutableStateFlow<PlexAccount?>(null)
    val activeAccount: StateFlow<PlexAccount?> = _activeAccount.asStateFlow()

    private val _serverConfig = MutableStateFlow(PlexServerConfig())
    val serverConfig: StateFlow<PlexServerConfig> = _serverConfig.asStateFlow()

    // Reactive Room-backed Offline Metadata Cache Streams (scoped to active server when connected)
    val cachedRecentlyPlayedTracks: StateFlow<List<Track>> =
        _activeAccount
            .map { it?.id }
            .distinctUntilChanged()
            .flatMapLatest { serverId ->
                if (!serverId.isNullOrBlank()) {
                    offlineMetadataRepository.observeCachedRecentlyPlayedTracksForServer(serverId)
                } else {
                    offlineMetadataRepository.cachedRecentlyPlayedTracksFlow
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    val cachedRecentlyPlayedAlbums: StateFlow<List<Album>> =
        cachedRecentlyPlayedTracks
            .map { OfflineMetadataCacheRepository.deriveAlbumsFromCachedTracks(it) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    val cachedRecentlyPlayedArtists: StateFlow<List<Artist>> =
        cachedRecentlyPlayedTracks
            .map { OfflineMetadataCacheRepository.deriveArtistsFromCachedTracks(it) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    val cachedMetadataCount: StateFlow<Int> =
        _activeAccount
            .map { it?.id }
            .distinctUntilChanged()
            .flatMapLatest { serverId ->
                if (!serverId.isNullOrBlank()) {
                    offlineMetadataRepository.observeCachedRecentlyPlayedCountForServer(serverId)
                } else {
                    offlineMetadataRepository.cachedTrackCountFlow
                }
            }
            .stateIn(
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
    private val _userOverrideOnline = MutableStateFlow(false)
    val isOfflineBrowseMode: StateFlow<Boolean> = combine(
        _isNetworkAvailable,
        _manualOfflineBrowse,
        _userOverrideOnline
    ) { hasNetwork, manualOffline, forceOnline ->
        when {
            manualOffline -> true
            forceOnline -> false
            else -> !hasNetwork
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = !checkCurrentNetworkAvailable(application)
    )

    private val _currentSection = MutableStateFlow(PivotSection.MUSIC)
    val currentSection: StateFlow<PivotSection> = _currentSection.asStateFlow()

    // On-Device SAF Music Library + Source Filter State
    val localMusicFolders: StateFlow<List<LocalMusicFolder>> = localDeviceLibraryProvider.foldersFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _localTracks: StateFlow<List<Track>> = localDeviceLibraryProvider.tracksFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _localAlbums: StateFlow<List<Album>> = localDeviceLibraryProvider.albumsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _localArtists: StateFlow<List<Artist>> = localDeviceLibraryProvider.artistsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _librarySourceFilter = MutableStateFlow(LibrarySourceFilter.ALL)
    val librarySourceFilter: StateFlow<LibrarySourceFilter> = _librarySourceFilter.asStateFlow()

    // Jellyfin Server Accounts & Offline Indexed Catalog Flows
    val jellyfinAccounts: StateFlow<List<com.example.model.JellyfinAccount>> = jellyfinLibraryProvider.accountsFlow
    val jellyfinSyncState: StateFlow<com.example.model.JellyfinSyncState> = jellyfinLibraryProvider.syncState
    private val _jellyfinQuickConnectState = MutableStateFlow(com.example.model.JellyfinQuickConnectState())
    val jellyfinQuickConnectState: StateFlow<com.example.model.JellyfinQuickConnectState> =
        _jellyfinQuickConnectState.asStateFlow()
    private var jellyfinQuickConnectJob: Job? = null

    private val _jellyfinTracks: StateFlow<List<Track>> = jellyfinLibraryProvider.tracksFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _jellyfinAlbums: StateFlow<List<Album>> = jellyfinLibraryProvider.albumsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _jellyfinArtists: StateFlow<List<Artist>> = jellyfinLibraryProvider.artistsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _jellyfinPlaylists: StateFlow<List<Playlist>> = jellyfinLibraryProvider.playlists

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _albumSearchQuery = MutableStateFlow("")
    val albumSearchQuery: StateFlow<String> = _albumSearchQuery.asStateFlow()

    private val _artistSearchQuery = MutableStateFlow("")
    val artistSearchQuery: StateFlow<String> = _artistSearchQuery.asStateFlow()

    private val _isSearchingRemoteLibrary = MutableStateFlow(false)
    val isSearchingRemoteLibrary: StateFlow<Boolean> = _isSearchingRemoteLibrary.asStateFlow()

    private val _remoteSearchedTracks = MutableStateFlow<List<Track>>(emptyList())
    private val _remoteSearchedAlbums = MutableStateFlow<List<Album>>(emptyList())
    private val _remoteSearchedArtists = MutableStateFlow<List<Artist>>(emptyList())

    // Server-Backed Delta In-Memory Catalog State & Dedicated Whole-Library Index Snapshot
    // Pre-seeded synchronously from SmartLibraryWarmStartCache so Frame 1 renders cached library immediately.
    private val initialWarmTracks: List<Track> = initialWarmStartSnapshot?.tracks.orEmpty()
    private val initialWarmAlbums: List<Album> = initialWarmStartSnapshot?.albums.orEmpty()
    private val initialWarmArtists: List<Artist> = initialWarmStartSnapshot?.artists.orEmpty()
    private val initialWarmRecentAlbums: List<Album> = initialWarmStartSnapshot?.recentlyAddedAlbums.orEmpty()
    private val initialWarmRecentTracks: List<Track> = initialWarmStartSnapshot?.recentlyAddedTracks.orEmpty()
    private val initialWarmRecentPlayed: List<Track> = initialWarmStartSnapshot?.recentlyPlayedTracks.orEmpty()

    private val _tracks = MutableStateFlow(initialWarmTracks)
    private val _wholeLibraryIndex = MutableStateFlow(initialWarmTracks)
    private val _artists = MutableStateFlow(initialWarmArtists)
    private val _albums = MutableStateFlow(initialWarmAlbums)
    private val _recentlyAddedAlbums = MutableStateFlow(initialWarmRecentAlbums)
    private val _recentlyAddedTracks = MutableStateFlow(initialWarmRecentTracks)
    private val _recentlyPlayedTracks = MutableStateFlow(initialWarmRecentPlayed)

    private val _offlinePlayableTrackKeys = MutableStateFlow<Set<String>>(emptySet())
    val offlinePlayableTrackKeys: StateFlow<Set<String>> = _offlinePlayableTrackKeys.asStateFlow()

    val offlineReadyTracks: StateFlow<List<Track>> = combine(
        downloadedTracks,
        playerManager.audioCacheVersion,
        _wholeLibraryIndex,
        _tracks,
        _localTracks
    ) { downloadedMap, _, wholeCatalog, currentTracks, localTracks ->
        val cachedKeys = runCatching { playerManager.listOfflineReadyTrackKeys() }.getOrDefault(emptySet())
        val allOfflineKeys = LinkedHashSet<String>(downloadedMap.size + cachedKeys.size + localTracks.size)
        allOfflineKeys.addAll(downloadedMap.keys)
        allOfflineKeys.addAll(cachedKeys)
        localTracks.forEach { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            if (key.isNotBlank()) allOfflineKeys.add(key)
        }
        if (_offlinePlayableTrackKeys.value != allOfflineKeys) {
            _offlinePlayableTrackKeys.value = allOfflineKeys
        }

        val catalogByKey = LinkedHashMap<String, Track>(wholeCatalog.size + currentTracks.size + localTracks.size)
        fun indexTracks(source: List<Track>) {
            for (trk in source) {
                val key = trk.ratingKey.ifBlank { trk.id }
                if (key.isNotBlank() && !catalogByKey.containsKey(key)) {
                    catalogByKey[key] = trk
                }
            }
        }
        indexTracks(wholeCatalog)
        indexTracks(currentTracks)
        indexTracks(_recentlyPlayedTracks.value)
        indexTracks(_recentlyAddedTracks.value)
        indexTracks(localTracks)

        val resolved = LinkedHashMap<String, Track>(allOfflineKeys.size.coerceAtLeast(16))
        // 1. Permanent offline downloads first
        downloadedMap.values.sortedByDescending { it.downloadedAt }.forEach { info ->
            val key = info.ratingKey
            if (key.isNotBlank()) {
                val fromCatalog = catalogByKey[key]
                resolved[key] = fromCatalog ?: Track(
                    id = key,
                    ratingKey = key,
                    title = info.title.ifBlank { "Saved Track" },
                    artist = info.artist,
                    album = info.album,
                    durationMs = info.durationMs,
                    thumbUrl = info.thumbUrl,
                    streamUrl = ""
                )
            }
        }
        // 2. Complete smart-cached tracks on disk
        cachedKeys.forEach { key ->
            if (!resolved.containsKey(key)) {
                catalogByKey[key]?.let { resolved[key] = it }
            }
        }
        // 3. On-device local music tracks
        localTracks.forEach { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            if (key.isNotBlank() && !resolved.containsKey(key)) {
                resolved[key] = trk
            }
        }
        resolved.values.toList()
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Short-circuit offline-ready dependencies while in Online Mode so background prefetching
    // and smart-cache updates NEVER cascade recomputations across all 10 catalog StateFlows.
    private val offlineReadyTracksWhenOfflineMode: Flow<List<Track>> = isOfflineBrowseMode
        .flatMapLatest { offline ->
            if (offline) offlineReadyTracks else flowOf(emptyList())
        }

    private val offlinePlayableKeysWhenOfflineMode: Flow<Set<String>> = isOfflineBrowseMode
        .flatMapLatest { offline ->
            if (offline) offlinePlayableTrackKeys else flowOf(emptySet())
        }

    val hasLocalDeviceTracks: StateFlow<Boolean> = _localTracks
        .map { it.isNotEmpty() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val hasServerLibraryTracks: StateFlow<Boolean> = combine(_tracks, _wholeLibraryIndex, _jellyfinTracks) { t, w, jf ->
        t.any { !it.isLocalDevice } || w.any { !it.isLocalDevice } || jf.isNotEmpty()
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val hasMultipleLibrarySources: StateFlow<Boolean> = combine(
        hasLocalDeviceTracks,
        hasServerLibraryTracks
    ) { hasLocal, hasServer ->
        hasLocal && hasServer
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _effectivePlexTracks = combine(_tracks, _remoteSearchedTracks, _searchQuery) { base, remote, query ->
        val basePlex = base.filterNot { it.isLocalDevice || it.isJellyfin }
        if (query.isBlank() || remote.isEmpty()) {
            basePlex
        } else {
            (basePlex + remote.filterNot { it.isLocalDevice || it.isJellyfin })
                .distinctBy { it.ratingKey.ifBlank { it.id } }
        }
    }

    // Unified & Source-Filtered Public Catalog Flows (Plex + Jellyfin + On-Device blended cleanly)
    private val _allBlendedTracks: Flow<List<Track>> = combine(
        _effectivePlexTracks,
        _jellyfinTracks,
        _localTracks,
        _librarySourceFilter,
        _searchQuery
    ) { filteredPlex, jfTracks, localTracks, filter, query ->
        val filteredLocal = filterLocalTracksByQuery(localTracks, query)
        val filteredJf = filterLocalTracksByQuery(jfTracks, query)
        val filteredServer = if (filteredJf.isEmpty()) {
            filteredPlex
        } else if (filteredPlex.isEmpty()) {
            filteredJf
        } else {
            (filteredPlex + filteredJf).distinctBy { it.ratingKey.ifBlank { it.id } }
        }
        when (filter) {
            LibrarySourceFilter.DEVICE -> filteredLocal
            LibrarySourceFilter.SERVER -> filteredServer
            LibrarySourceFilter.ALL -> {
                if (filteredLocal.isEmpty()) {
                    filteredServer
                } else if (filteredServer.isEmpty()) {
                    filteredLocal
                } else {
                    (filteredServer + filteredLocal)
                        .distinctBy { it.ratingKey.ifBlank { it.id } }
                }
            }
        }
    }

    val tracks: StateFlow<List<Track>> = combine(
        _allBlendedTracks,
        isOfflineBrowseMode,
        offlineReadyTracksWhenOfflineMode,
        _librarySourceFilter,
        _searchQuery
    ) { allTracks, offlineMode, offlineTracks, filter, query ->
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterTracks(
                offlineReadyTracks = offlineTracks,
                sourceFilter = filter,
                query = query
            )
        } else {
            allTracks
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialWarmTracks)

    val wholeLibraryIndex: StateFlow<List<Track>> = combine(
        _wholeLibraryIndex,
        _tracks,
        _jellyfinTracks,
        _localTracks,
        isOfflineBrowseMode
    ) { serverWhole, serverDelta, jfTracks, localTracks, offlineMode ->
        if (offlineMode) {
            offlineReadyTracks.value
        } else {
            val plexBase = serverWhole.ifEmpty { serverDelta }.filterNot { it.isLocalDevice || it.isJellyfin }
            val combined = buildList(plexBase.size + jfTracks.size + localTracks.size) {
                addAll(plexBase)
                addAll(jfTracks)
                addAll(localTracks)
            }
            if (combined.size == plexBase.size || combined.size == jfTracks.size || combined.size == localTracks.size) {
                combined
            } else {
                combined.distinctBy { it.ratingKey.ifBlank { it.id } }
            }
        }
    }.combine(offlineReadyTracksWhenOfflineMode) { base, offlineTracks ->
        if (isOfflineBrowseMode.value) offlineTracks else base
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialWarmTracks)

    private val _effectivePlexArtists = combine(_artists, _remoteSearchedArtists, _artistSearchQuery) { base, remote, query ->
        val basePlex = base.filterNot { it.isLocalDevice || it.isJellyfin }
        if (query.isBlank() || remote.isEmpty()) {
            basePlex
        } else {
            mergeBlendedArtists(basePlex, remote.filterNot { it.isLocalDevice || it.isJellyfin })
        }
    }

    private val _allBlendedArtists: Flow<List<Artist>> = combine(
        _effectivePlexArtists,
        _jellyfinArtists,
        _localArtists,
        _librarySourceFilter,
        _artistSearchQuery
    ) { filteredPlex, jfArtists, localArtists, filter, query ->
        val q = query.trim()
        val filteredLocal = if (q.isBlank()) {
            localArtists
        } else {
            localArtists.filter { it.name.contains(q, ignoreCase = true) }
        }
        val filteredJf = if (q.isBlank()) {
            jfArtists
        } else {
            jfArtists.filter { it.name.contains(q, ignoreCase = true) }
        }
        val filteredServer = mergeBlendedArtists(filteredPlex, filteredJf)
        when (filter) {
            LibrarySourceFilter.DEVICE -> filteredLocal
            LibrarySourceFilter.SERVER -> filteredServer
            LibrarySourceFilter.ALL -> mergeBlendedArtists(filteredServer, filteredLocal)
        }
    }

    val artists: StateFlow<List<Artist>> = combine(
        _allBlendedArtists,
        isOfflineBrowseMode,
        offlineReadyTracksWhenOfflineMode,
        _librarySourceFilter,
        _artistSearchQuery
    ) { allArtists, offlineMode, offlineTracks, filter, query ->
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterArtists(
                fullArtists = allArtists,
                offlineReadyTracks = offlineTracks,
                sourceFilter = filter,
                query = query
            )
        } else {
            allArtists
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialWarmArtists)

    private val _effectivePlexAlbums = combine(_albums, _remoteSearchedAlbums, _albumSearchQuery) { base, remote, query ->
        val basePlex = base.filterNot { it.isLocalDevice || it.isJellyfin }
        if (query.isBlank() || remote.isEmpty()) {
            basePlex
        } else {
            (basePlex + remote.filterNot { it.isLocalDevice || it.isJellyfin })
                .distinctBy { it.ratingKey.ifBlank { it.id } }
        }
    }

    private val _allBlendedAlbums: Flow<List<Album>> = combine(
        _effectivePlexAlbums,
        _jellyfinAlbums,
        _localAlbums,
        _librarySourceFilter,
        _albumSearchQuery
    ) { filteredPlex, jfAlbums, localAlbums, filter, query ->
        val q = query.trim()
        val filteredLocal = if (q.isBlank()) {
            localAlbums
        } else {
            localAlbums.filter {
                it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true)
            }
        }
        val filteredJf = if (q.isBlank()) {
            jfAlbums
        } else {
            jfAlbums.filter {
                it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true)
            }
        }
        val filteredServer = if (filteredJf.isEmpty()) {
            filteredPlex
        } else if (filteredPlex.isEmpty()) {
            filteredJf
        } else {
            (filteredPlex + filteredJf)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
                .sortedBy { it.title.lowercase() }
        }
        when (filter) {
            LibrarySourceFilter.DEVICE -> filteredLocal
            LibrarySourceFilter.SERVER -> filteredServer
            LibrarySourceFilter.ALL -> {
                if (filteredLocal.isEmpty()) {
                    filteredServer
                } else if (filteredServer.isEmpty()) {
                    filteredLocal
                } else {
                    (filteredServer + filteredLocal)
                        .distinctBy { it.ratingKey.ifBlank { it.id } }
                        .sortedBy { it.title.lowercase() }
                }
            }
        }
    }

    val albums: StateFlow<List<Album>> = combine(
        _allBlendedAlbums,
        isOfflineBrowseMode,
        offlineReadyTracksWhenOfflineMode,
        _librarySourceFilter,
        _albumSearchQuery
    ) { allAlbums, offlineMode, offlineTracks, filter, query ->
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterAlbums(
                fullAlbums = allAlbums,
                offlineReadyTracks = offlineTracks,
                sourceFilter = filter,
                query = query
            )
        } else {
            allAlbums
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialWarmAlbums)

    private val _allBlendedRecentAlbums: Flow<List<Album>> = combine(
        _recentlyAddedAlbums,
        _jellyfinAlbums,
        _localAlbums,
        _librarySourceFilter
    ) { serverRecent, jfAlbums, localAlbums, filter ->
        val localRecent = localAlbums.sortedByDescending { it.addedAt }.take(24)
        val jfRecent = jfAlbums.sortedByDescending { it.addedAt }.take(24)
        val mergedServer = if (jfRecent.isEmpty()) {
            serverRecent.filterNot { it.isLocalDevice || it.isJellyfin }
        } else if (serverRecent.isEmpty()) {
            jfRecent
        } else {
            (serverRecent.filterNot { it.isLocalDevice || it.isJellyfin } + jfRecent)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
                .sortedByDescending { it.addedAt }
                .take(36)
        }
        when (filter) {
            LibrarySourceFilter.DEVICE -> localRecent
            LibrarySourceFilter.SERVER -> mergedServer
            LibrarySourceFilter.ALL -> {
                if (localRecent.isEmpty()) mergedServer
                else if (mergedServer.isEmpty()) localRecent
                else (mergedServer + localRecent)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                    .sortedByDescending { it.addedAt }
                    .take(36)
            }
        }
    }

    val recentlyAddedAlbums: StateFlow<List<Album>> = combine(
        _allBlendedRecentAlbums,
        isOfflineBrowseMode,
        offlineReadyTracksWhenOfflineMode,
        _librarySourceFilter
    ) { recentAlbums, offlineMode, offlineTracks, filter ->
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterAlbums(
                fullAlbums = recentAlbums,
                offlineReadyTracks = offlineTracks,
                sourceFilter = filter
            ).sortedByDescending { it.addedAt }
        } else {
            recentAlbums
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialWarmRecentAlbums)

    private val _allBlendedRecentTracks: Flow<List<Track>> = combine(
        _recentlyAddedTracks,
        _jellyfinTracks,
        _localTracks,
        _librarySourceFilter
    ) { serverRecent, jfTracks, localTracks, filter ->
        val localRecent = localTracks.sortedByDescending { it.addedAt }.take(40)
        val jfRecent = jfTracks.sortedByDescending { it.addedAt }.take(40)
        val mergedServer = if (jfRecent.isEmpty()) {
            serverRecent.filterNot { it.isLocalDevice || it.isJellyfin }
        } else if (serverRecent.isEmpty()) {
            jfRecent
        } else {
            (serverRecent.filterNot { it.isLocalDevice || it.isJellyfin } + jfRecent)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
                .sortedByDescending { it.addedAt }
                .take(60)
        }
        when (filter) {
            LibrarySourceFilter.DEVICE -> localRecent
            LibrarySourceFilter.SERVER -> mergedServer
            LibrarySourceFilter.ALL -> {
                if (localRecent.isEmpty()) mergedServer
                else if (mergedServer.isEmpty()) localRecent
                else (mergedServer + localRecent)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                    .sortedByDescending { it.addedAt }
                    .take(60)
            }
        }
    }

    val recentlyAddedTracks: StateFlow<List<Track>> = combine(
        _allBlendedRecentTracks,
        isOfflineBrowseMode,
        offlineReadyTracksWhenOfflineMode,
        _librarySourceFilter
    ) { recentTracks, offlineMode, offlineTracks, filter ->
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterTracks(
                offlineReadyTracks = offlineTracks,
                sourceFilter = filter
            ).sortedByDescending { it.addedAt }
        } else {
            recentTracks
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialWarmRecentTracks)

    val recentlyPlayedTracks: StateFlow<List<Track>> = combine(
        _recentlyPlayedTracks,
        isOfflineBrowseMode,
        offlinePlayableKeysWhenOfflineMode
    ) { recent, offlineMode, offlineKeys ->
        if (offlineMode) {
            recent.filter { com.example.data.player.OfflineCatalogFilter.isTrackOfflineReady(it, offlineKeys) }
        } else {
            recent
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialWarmRecentPlayed)

    private val _quickMixes = MutableStateFlow<List<QuickMix>>(emptyList())
    val quickMixes: StateFlow<List<QuickMix>> = combine(
        _quickMixes,
        isOfflineBrowseMode,
        offlinePlayableKeysWhenOfflineMode
    ) { mixes, offlineMode, offlineKeys ->
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterQuickMixes(mixes, offlineKeys)
        } else {
            mixes
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val playlistSyncController = PlaylistSyncController(
        scope = viewModelScope,
        repository = playlistSyncRepository,
        activeAccountProvider = { _activeAccount.value },
        isNetworkAvailableProvider = { _isNetworkAvailable.value },
        catalogLookupProvider = {
            wholeLibraryIndex.value
                .ifEmpty { tracks.value }
                .associateBy { it.ratingKey.ifBlank { it.id } }
        },
        postFeedback = { message -> postQueueFeedback(message) },
        scheduleBackupSnapshot = { scheduleBackupSnapshot() }
    )
    val playlists: StateFlow<List<Playlist>> = combine(
        playlistSyncController.playlists,
        _jellyfinPlaylists,
        isOfflineBrowseMode,
        offlinePlayableKeysWhenOfflineMode
    ) { basePlaylists, jfPlaylists, offlineMode, offlineKeys ->
        val merged = (if (jfPlaylists.isEmpty()) basePlaylists else (basePlaylists + jfPlaylists).distinctBy { it.id })
            .filterNot { it.id == com.example.data.player.AndroidAutoBrowseTree.OFFLINE_PLAYLIST_ID }
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterPlaylists(merged, offlineKeys)
        } else {
            merged
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val isSyncingPlaylists: StateFlow<Boolean> = playlistSyncController.isSyncingPlaylists
    val pendingPlaylistSyncCount: StateFlow<Int> = playlistSyncController.pendingPlaylistSyncCount
    val failedPlaylistSyncCount: StateFlow<Int> = playlistSyncController.failedPlaylistSyncCount

    // Library Distribution Digest (`CLDD/1`) & On-Device Evolved AI Playlist State
    private val _libraryDistributionDigest = MutableStateFlow<LibraryDistributionDigest?>(null)
    val libraryDistributionDigest: StateFlow<LibraryDistributionDigest?> = _libraryDistributionDigest.asStateFlow()

    private val _lastGeneratedAiPlaylist = MutableStateFlow<GeneratedAiPlaylistResult?>(null)
    val lastGeneratedAiPlaylist: StateFlow<GeneratedAiPlaylistResult?> = _lastGeneratedAiPlaylist.asStateFlow()

    private val _lastSonicSageBundle = MutableStateFlow<com.example.model.SmartPlaylistBundle?>(null)
    val lastSonicSageBundle: StateFlow<com.example.model.SmartPlaylistBundle?> = _lastSonicSageBundle.asStateFlow()

    private val _smartPlaylists = MutableStateFlow<List<com.example.model.SmartPlaylistBundle>>(emptyList())
    val smartPlaylists: StateFlow<List<com.example.model.SmartPlaylistBundle>> = combine(
        _smartPlaylists,
        isOfflineBrowseMode,
        offlinePlayableKeysWhenOfflineMode
    ) { bundles, offlineMode, offlineKeys ->
        if (offlineMode) {
            com.example.data.player.OfflineCatalogFilter.filterSmartPlaylists(bundles, offlineKeys)
        } else {
            bundles
        }
    }
        .conflate()
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isRefreshingSmartPlaylists = MutableStateFlow(false)
    val isRefreshingSmartPlaylists: StateFlow<Boolean> = _isRefreshingSmartPlaylists.asStateFlow()

    private val _sonicAdventureResult = MutableStateFlow<com.example.model.SmartPlaylistBundle?>(null)
    val sonicAdventureResult: StateFlow<com.example.model.SmartPlaylistBundle?> = _sonicAdventureResult.asStateFlow()

    private val _isBuildingSonicAdventure = MutableStateFlow(false)
    val isBuildingSonicAdventure: StateFlow<Boolean> = _isBuildingSonicAdventure.asStateFlow()

    private val predictiveCacheController = PredictiveCacheController(
        scope = viewModelScope,
        playerManager = playerManager,
        onlineLyricsClient = onlineLyricsClient,
        offlineMetadataRepository = offlineMetadataRepository,
        playbackSettingsFlow = _playbackSettings,
        quickMixesFlow = _quickMixes,
        smartPlaylistsFlow = _smartPlaylists,
        recentlyPlayedFlow = _recentlyPlayedTracks,
        isNetworkAvailableFlow = _isNetworkAvailable,
        onLyricsResolved = { ratingKey, lyricsText ->
            updateInMemoryTrackLyrics(ratingKey, lyricsText)
        }
    )

    val predictiveCacheState: StateFlow<com.example.model.PredictiveCacheUiState> =
        predictiveCacheController.state
    val queueRunway: StateFlow<List<com.example.model.QueueRunwayItem>> =
        predictiveCacheController.queueRunway

    fun warmRadioMixNow(mixId: String, mixTitle: String, tracks: List<Track>, maxTracks: Int = 10) {
        predictiveCacheController.warmMixNow(mixId, mixTitle, tracks, maxTracks)
        postQueueFeedback("Warming \"$mixTitle\" for instant playback")
    }

    fun warmAllTopHomeMixesNow(forceOnCellular: Boolean = true) {
        predictiveCacheController.warmAllTopMixesNow(forceOnCellular = forceOnCellular)
    }

    fun cancelPredictiveWarming() {
        predictiveCacheController.cancelWarming()
    }

    fun prefetchUpcomingQueueLyricsNow() {
        predictiveCacheController.prefetchQueueLyricsNow(
            maxTracks = _playbackSettings.value.predictiveQueueLookaheadTracks.coerceIn(3, 10)
        )
    }

    /**
     * Plays a curated Home Radio Station, replacing any unplayable placeholder stubs with real
     * library tracks and optionally weaving in live Plex/Local Sonic `/nearest` neighbors so the
     * station flows cohesively instead of shuffling random unrelated songs.
     */
    fun playRadioMix(mix: QuickMix) {
        viewModelScope.launch(Dispatchers.IO) {
            val habitsMap = listeningHabits.value.associateBy { it.ratingKey }
            val fullCatalog = (
                _wholeLibraryIndex.value +
                    _tracks.value +
                    _localTracks.value +
                    _jellyfinTracks.value +
                    _recentlyAddedTracks.value +
                    _recentlyPlayedTracks.value
                ).distinctBy { it.ratingKey.ifBlank { it.id } }

            val cleanMixTracks = com.example.data.player.RadioStationEngine
                .filterAndDeduplicateMusicPool(mix.tracks, habitsMap)

            val baseQueue = if (cleanMixTracks.size >= 5) {
                cleanMixTracks
            } else {
                val roomTracks = if (fullCatalog.size < 20) {
                    runCatching { dao.getAllSourcesIndexedTracksDelta(limit = 400, offset = 0).map { it.toModel() } }
                        .getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val mergedPool = (fullCatalog + roomTracks).distinctBy { it.ratingKey.ifBlank { it.id } }
                val rebuilt = com.example.data.player.RadioStationEngine.buildRadioStations(
                    allTracks = mergedPool,
                    recentAdded = _recentlyAddedTracks.value,
                    recentPlayed = _recentlyPlayedTracks.value,
                    habitsMap = habitsMap
                )
                rebuilt.firstOrNull { it.id == mix.id }?.tracks
                    ?: rebuilt.firstOrNull()?.tracks
                    ?: cleanMixTracks
            }

            if (baseQueue.isEmpty()) {
                postQueueFeedback("No playable songs available yet for ${mix.title}")
                return@launch
            }

            val seedTrack = baseQueue.first()
            val shouldEnrichWithSonic = _sonicCapabilityState.value.isGuestDjEnabled &&
                mix.id in setOf("plex-sonic-1", "plex-smart-shuffle", "plex-deep-cuts")

            val finalQueue = if (shouldEnrichWithSonic) {
                val seedKey = seedTrack.ratingKey.ifBlank { seedTrack.id }
                val sonicNeighbors = runCatching {
                    withTimeoutOrNull(2_400L) {
                        resolveHybridSonicDataSource().fetchNearestTracks(
                            ratingKey = seedKey,
                            limit = 28
                        )
                    }
                }.getOrNull().orEmpty()
                val cleanSonic = com.example.data.player.RadioStationEngine
                    .filterAndDeduplicateMusicPool(sonicNeighbors, habitsMap)
                    .filterNot { it.ratingKey.ifBlank { it.id } == seedKey }
                if (cleanSonic.size >= 4) {
                    // Weave Sonic neighbors directly after the opener alongside curated station tracks
                    val blended = (cleanSonic + baseQueue.drop(1))
                    listOf(seedTrack) + com.example.data.player.RadioStationEngine.sequenceWithSpacing(
                        candidates = blended,
                        targetSize = 40,
                        minArtistGap = 4,
                        minAlbumGap = 3,
                        maxPerAlbum = 2,
                        initialArtists = listOf(seedTrack.artist.trim().lowercase()),
                        initialAlbums = listOf(seedTrack.album.trim().lowercase())
                    )
                } else {
                    baseQueue
                }
            } else {
                baseQueue
            }

            withContext(Dispatchers.Main) {
                playTrack(finalQueue.first(), finalQueue)
            }
        }
    }

    /**
     * Starts an authentic Plexamp-style Artist Radio for [artist], loading all of the artist's
     * tracks across Plex, Jellyfin, Local Device, and Room SQLite and blending them with Plex/Local
     * Sonic `/nearest` neighbors and genre/era-matched peers.
     */
    fun startArtistRadio(artist: Artist) {
        viewModelScope.launch(Dispatchers.IO) {
            val habitsMap = listeningHabits.value.associateBy { it.ratingKey }
            val fullCatalog = (
                _wholeLibraryIndex.value +
                    _tracks.value +
                    _localTracks.value +
                    _jellyfinTracks.value +
                    _recentlyAddedTracks.value +
                    _recentlyPlayedTracks.value
                ).distinctBy { it.ratingKey.ifBlank { it.id } }

            val memoryArtistTracks = fullCatalog.filter {
                it.artist.equals(artist.name, ignoreCase = true) ||
                    it.artist.contains(artist.name, ignoreCase = true)
            }
            val dbArtistTracks = runCatching {
                val activeId = _activeAccount.value?.id
                val scoped = if (!activeId.isNullOrBlank()) {
                    dao.getTracksForArtist(activeId, artist.name)
                } else {
                    emptyList()
                }
                scoped.ifEmpty { dao.getAllTracksForArtist(artist.name) }.map { it.toModel() }
            }.getOrDefault(emptyList())

            val combinedArtistTracks = (memoryArtistTracks + dbArtistTracks)
                .distinctBy { it.ratingKey.ifBlank { it.id } }

            if (combinedArtistTracks.isEmpty()) {
                postQueueFeedback("No tracks found for ${artist.name}")
                return@launch
            }

            val seedTrack = combinedArtistTracks
                .sortedByDescending { (if (it.isFavorite) 50 else 0) + it.viewCount - (it.skipCount * 4) }
                .first()
            val sonicNeighbors = if (_sonicCapabilityState.value.isGuestDjEnabled) {
                runCatching {
                    withTimeoutOrNull(2_400L) {
                        resolveHybridSonicDataSource().fetchNearestTracks(
                            ratingKey = seedTrack.ratingKey.ifBlank { seedTrack.id },
                            limit = 30
                        )
                    }
                }.getOrNull().orEmpty()
            } else {
                emptyList()
            }

            val radioQueue = com.example.data.player.RadioStationEngine.buildArtistRadioQueue(
                artistName = artist.name,
                artistTracks = combinedArtistTracks,
                sonicNeighbors = sonicNeighbors,
                fullCatalog = fullCatalog,
                habitsMap = habitsMap,
                targetSize = 36
            )

            if (radioQueue.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    playTrack(radioQueue.first(), radioQueue)
                }
            }
        }
    }

    private val _plexDeviceName = MutableStateFlow(
        PlexServerStorage.getOrCreatePersistentDeviceName(application)
    )
    val plexDeviceName: StateFlow<String> = _plexDeviceName.asStateFlow()

    private fun createTrackPickerController(): PlexLibraryTrackPickerController =
        PlexLibraryTrackPickerController(
            scope = viewModelScope,
            plexClient = plexClient,
            dao = dao,
            serverConfigProvider = { _serverConfig.value },
            activeAccountProvider = { _activeAccount.value },
            isOfflineProvider = { isOfflineBrowseMode.value },
            inMemoryFallbackProvider = {
                wholeLibraryIndex.value +
                    tracks.value +
                    _localTracks.value +
                    _jellyfinTracks.value +
                    recentlyAddedTracks.value +
                    _recentlyPlayedTracks.value
            }
        )

    private val sonicAdventurePickerController = createTrackPickerController()
    val sonicAdventurePickerState: StateFlow<com.example.model.SonicAdventurePickerState> =
        sonicAdventurePickerController.state

    private val playlistEditorPickerController = createTrackPickerController()
    val playlistEditorPickerState: StateFlow<com.example.model.SonicAdventurePickerState> =
        playlistEditorPickerController.state

    private val _sonicCapabilityState = MutableStateFlow(com.example.model.PlexSonicCapabilityState())
    val sonicCapabilityState: StateFlow<com.example.model.PlexSonicCapabilityState> = _sonicCapabilityState.asStateFlow()
    private var sonicProbeJob: Job? = null
    private var lastPlexSonicProbeResult: com.example.model.PlexSonicCapabilityState? = null

    val localSonicIndexStatus: StateFlow<LocalSonicIndexStatus> = combine(
        localDeviceLibraryProvider.indexStatus,
        LocalSonicAnalysisWorker.progress,
        _localTracks.map { it.size }.distinctUntilChanged(),
        localLibraryDao.getAnalyzedCountForSourceFlow(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID),
        _sonicCapabilityState.map { it.engineMode }.distinctUntilChanged()
    ) { scannerStatus, workerProgress, totalLocal, analyzedLocal, engineMode ->
        scannerStatus.copy(
            isAnalyzingSonic = workerProgress.isRunning,
            isPaused = workerProgress.isPaused,
            totalLocalTracks = totalLocal,
            analyzedLocalTracks = analyzedLocal.coerceAtMost(totalLocal),
            currentTrackLabel = when {
                scannerStatus.isScanningFolders -> scannerStatus.currentTrackLabel
                workerProgress.isRunning -> workerProgress.currentTrackTitle
                else -> ""
            },
            activeEngineMode = engineMode,
            scanStatusMessage = when {
                scannerStatus.isScanningFolders -> scannerStatus.scanStatusMessage
                workerProgress.isRunning -> "Analyzing audio (${workerProgress.processedInBatch}/${workerProgress.totalPendingInBatch.coerceAtLeast(1)})"
                totalLocal == 0 -> "Add a music folder to index on-device songs"
                analyzedLocal >= totalLocal -> "On-device Sonic Engine ready ($analyzedLocal/$totalLocal tracks)"
                analyzedLocal > 0 -> "$analyzedLocal of $totalLocal tracks analyzed for DJ Shuffle"
                else -> "$totalLocal device tracks ready • Tap Analyze for acoustic DJ Shuffle"
            }
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LocalSonicIndexStatus())

    private var smartPlaylistRefreshJob: Job? = null
    private var lastSmartPlaylistLibraryCount: Int = 0

    // Plex Rating System (0..10 half-star scale, bidirectional server sync + offline retry queue)
    private val ratingSyncQueue = com.example.data.local.PlexRatingSyncQueue(application)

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

    private val _selectedArtist = MutableStateFlow<Artist?>(null)
    val selectedArtist: StateFlow<Artist?> = _selectedArtist.asStateFlow()

    private val _selectedAlbum = MutableStateFlow<Album?>(null)
    val selectedAlbum: StateFlow<Album?> = _selectedAlbum.asStateFlow()

    private val plexRatingController = PlexRatingController(
        application = application,
        scope = viewModelScope,
        dao = dao,
        plexClient = plexClient,
        offlineMetadataRepository = offlineMetadataRepository,
        playlistStorage = playlistStorage,
        playerManager = playerManager,
        ratingSyncQueue = ratingSyncQueue,
        tracksFlow = _tracks,
        wholeLibraryIndexFlow = _wholeLibraryIndex,
        recentlyPlayedTracksFlow = _recentlyPlayedTracks,
        recentlyAddedTracksFlow = _recentlyAddedTracks,
        playlistsFlow = playlistSyncController.playlistsStateFlow,
        smartPlaylistsFlow = _smartPlaylists,
        albumsFlow = _albums,
        recentlyAddedAlbumsFlow = _recentlyAddedAlbums,
        selectedAlbumFlow = _selectedAlbum,
        artistsFlow = _artists,
        selectedArtistFlow = _selectedArtist,
        activeAccountFlow = _activeAccount,
        isNetworkAvailableFlow = _isNetworkAvailable,
        scheduleBackupSnapshot = { scheduleBackupSnapshot() },
        postQueueFeedback = { message -> postQueueFeedback(message) },
        onPersistFavoritesPlaylist = { favPlaylist ->
            playlistSyncRepository.upsertLocalOnlyPlaylist(favPlaylist)
        }
    )
    val pendingRatingSyncCount: StateFlow<Int> = plexRatingController.pendingRatingSyncCount

    private val _isNowPlayingExpanded = MutableStateFlow(false)
    val isNowPlayingExpanded: StateFlow<Boolean> = _isNowPlayingExpanded.asStateFlow()

    private val _isCarModeActive = MutableStateFlow(false)
    val isCarModeActive: StateFlow<Boolean> = _isCarModeActive.asStateFlow()

    private val _nowPlayingMode = MutableStateFlow(com.example.ui.screens.ZuneNowPlayingMode.BACKDROP)
    val nowPlayingMode: StateFlow<com.example.ui.screens.ZuneNowPlayingMode> = _nowPlayingMode.asStateFlow()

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

    private val _isRestoringSession = MutableStateFlow(true)
    val isRestoringSession: StateFlow<Boolean> = _isRestoringSession.asStateFlow()

    private val _connectionStatusMessage = MutableStateFlow<String?>(null)
    val connectionStatusMessage: StateFlow<String?> = _connectionStatusMessage.asStateFlow()

    private val _plexPinCode = MutableStateFlow<String?>(null)
    val plexPinCode: StateFlow<String?> = _plexPinCode.asStateFlow()

    private val _availableMusicSections = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val availableMusicSections: StateFlow<List<Pair<String, String>>> = _availableMusicSections.asStateFlow()

    @Volatile
    private var hasCompletedInitialBootstrap: Boolean = false
    private var pinPollingJob: Job? = null
    private var deltaLoadJob: Job? = null
    private var activeSyncJob: Job? = null
    private var songSearchJob: Job? = null
    private var albumSearchJob: Job? = null
    private var artistSearchJob: Job? = null
    private val syncRunCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val viewModelCreatedAtMs: Long = System.currentTimeMillis()
    private var lastSyncStartedAtMs: Long = 0L
    private var hasTriggeredInitialDeltaSync: Boolean = false
    private val autoSyncedServerIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private val removedServerIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val removingServerIds = MutableStateFlow<Set<String>>(emptySet())
    private var hasTriggeredArtworkEnrich: Boolean = false
    private var lyricsResolveJob: Job? = null
    private var lyricsPrefetchJob: Job? = null
    private var artworkEnrichJob: Job? = null
    private var snapshotSaveJob: Job? = null
    private val _isHealingServerRoute = MutableStateFlow(false)
    val isHealingServerRoute: StateFlow<Boolean> = _isHealingServerRoute.asStateFlow()

    private var routeHealJob: Job? = null
    private var lastObservedActiveServerId: String? = null
    private var lastObservedSections: Set<String> = emptySet()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private fun updateBoundedWholeLibraryIndex(
        candidates: List<Track>,
        onlyIfLarger: Boolean = false
    ) {
        if (candidates.isEmpty()) return
        val bounded = candidates
            .distinctBy { it.ratingKey.ifBlank { it.id } }
            .take(MAX_IN_MEMORY_LIBRARY_INDEX_TRACKS)
        if (!onlyIfLarger || bounded.size > _wholeLibraryIndex.value.size) {
            _wholeLibraryIndex.value = bounded
        }
    }

    companion object {
        const val DELTA_PAGE_SIZE = 400
        const val CATALOG_ENTITY_LIMIT = 25000
        const val SEARCH_RESULT_LIMIT = 1500
        const val MAX_IN_MEMORY_LIBRARY_INDEX_TRACKS = 2500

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
            roomEntity: PlexServerEntity?,
            preferRoomSettings: Boolean = false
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
                backgroundSyncEnabled = if (preferRoomSettings) {
                    roomEntity.backgroundSyncEnabled
                } else {
                    storageEntity.backgroundSyncEnabled
                },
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
         * Curated, whole-library synthesis of Plexamp-style Zune Radio Stations.
         * Delegates to [com.example.data.player.RadioStationEngine] so every station is
         * quality-filtered, deduplicated, musically cohesive, and unbiased across the entire library.
         */
        fun buildSonicMixes(
            allTracks: List<Track>,
            recentAdded: List<Track> = emptyList(),
            recentPlayed: List<Track> = emptyList(),
            favoriteTracks: List<Track> = emptyList(),
            habitsMap: Map<String, TrackListeningHabitEntity> = emptyMap(),
            fallbackAlbums: List<Album> = emptyList()
        ): List<QuickMix> {
            return com.example.data.player.RadioStationEngine.buildRadioStations(
                allTracks = allTracks,
                recentAdded = recentAdded,
                recentPlayed = recentPlayed,
                favoriteTracks = favoriteTracks,
                habitsMap = habitsMap,
                fallbackAlbums = fallbackAlbums
            )
        }
    }

    init {
        com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(application)
        com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName(application)
        OnlineArtworkClient.initialize(application)
        OnlineArtworkClient.onArtworkPersistedListener = { type, key, coverUrl, artistUrl ->
            applyResolvedArtworkToInMemoryState(type, key, coverUrl, artistUrl)
        }
        playerManager.onOfflinePlaybackBlocked = {
            postQueueFeedback(application.getString(com.example.R.string.offline_mode_track_unavailable))
        }
        viewModelScope.launch {
            isOfflineBrowseMode.collect { offline ->
                playerManager.setOfflineModeForced(offline)
            }
        }

        // Synchronously seed saved server connection state AND fast binary warm-start library cache
        // before Frame 1 so cold starts and OS process restarts after suspension immediately display
        // the cached library without flashing empty screens or "Connect to Plex".
        runCatching {
            val fastSavedAll = serverStorage.getAllServers()
            val fastSavedActive = serverStorage.getActiveServer() ?: fastSavedAll.firstOrNull()
            if (fastSavedAll.isNotEmpty()) {
                _accounts.value = fastSavedAll.map { it.toAccount() }
            }
            if (fastSavedActive != null && fastSavedActive.serverUrl.isNotBlank()) {
                val seededAcc = fastSavedActive.toAccount()
                _activeAccount.value = seededAcc
                _serverConfig.value = fastSavedActive.toConfig()
                _availableMusicSections.value = seededAcc.availableSections
                lastObservedActiveServerId = fastSavedActive.id
                lastObservedSections = seededAcc.selectedSectionIds
                if (fastSavedActive.token.isNotBlank()) {
                    OnlineArtworkClient.updateActivePlexCredentials(fastSavedActive.serverUrl, fastSavedActive.token)
                    _connectionStatusMessage.value = "Connected to ${fastSavedActive.name}"
                } else {
                    _connectionStatusMessage.value = "Offline cache ready • ${fastSavedActive.name}"
                }
            }

            // Immediately hydrate Frame-1 library catalog from binary warm-start checkpoint (~2–8ms)
            val warmSnapshot = initialWarmStartSnapshot
            if (warmSnapshot != null) {
                val warmServer = warmSnapshot.server
                if (_serverConfig.value.serverUrl.isBlank() && warmServer != null && warmServer.serverUrl.isNotBlank()) {
                    val warmEntity = PlexServerEntity(
                        id = warmServer.serverId.ifBlank { "srv_cached" },
                        name = warmServer.serverName.ifBlank { "Plex Media Server" },
                        serverUrl = warmServer.serverUrl,
                        token = "",
                        selectedSectionIds = warmServer.selectedSectionIds,
                        availableSectionsJson = warmServer.availableSectionsJson,
                        isActive = true,
                        backgroundSyncEnabled = warmServer.backgroundSyncEnabled,
                        lastSyncedAt = warmServer.lastSyncedAt
                    )
                    val warmAcc = warmEntity.toAccount(warmSnapshot.totalIndexedTracks)
                    _activeAccount.value = warmAcc
                    _serverConfig.value = warmEntity.toConfig()
                    _availableMusicSections.value = warmAcc.availableSections
                    lastObservedActiveServerId = warmEntity.id
                    lastObservedSections = warmAcc.selectedSectionIds
                }
                if (warmSnapshot.hasContent) {
                    if (warmSnapshot.tracks.isNotEmpty()) {
                        _tracks.value = warmSnapshot.tracks
                        updateBoundedWholeLibraryIndex(warmSnapshot.tracks, onlyIfLarger = false)
                        playerManager.updateLibraryCatalog(_wholeLibraryIndex.value, forceReplace = true)
                    }
                    if (warmSnapshot.albums.isNotEmpty()) {
                        _albums.value = warmSnapshot.albums
                    } else if (warmSnapshot.tracks.isNotEmpty()) {
                        _albums.value = deriveAlbumsFromTracks(warmSnapshot.tracks)
                    }
                    if (warmSnapshot.artists.isNotEmpty()) {
                        _artists.value = warmSnapshot.artists
                    } else if (warmSnapshot.tracks.isNotEmpty()) {
                        _artists.value = deriveArtistsFromTracksAndAlbums(warmSnapshot.tracks, _albums.value)
                    }
                    if (warmSnapshot.recentlyAddedAlbums.isNotEmpty()) {
                        _recentlyAddedAlbums.value = warmSnapshot.recentlyAddedAlbums
                    }
                    if (warmSnapshot.recentlyAddedTracks.isNotEmpty()) {
                        _recentlyAddedTracks.value = warmSnapshot.recentlyAddedTracks
                    }
                    if (warmSnapshot.recentlyPlayedTracks.isNotEmpty()) {
                        _recentlyPlayedTracks.value = warmSnapshot.recentlyPlayedTracks
                    }
                    val restoredTotal = warmSnapshot.totalIndexedTracks.coerceAtLeast(warmSnapshot.tracks.size)
                    _indexedCount.value = restoredTotal
                    _estimatedTotalTracks.value = restoredTotal
                    if (warmSnapshot.tracks.isNotEmpty() || warmSnapshot.recentlyAddedAlbums.isNotEmpty()) {
                        _quickMixes.value = buildPlexampZuneMixes(
                            allTracks = warmSnapshot.tracks,
                            recentAdded = warmSnapshot.recentlyAddedTracks.ifEmpty { warmSnapshot.tracks.take(30) },
                            recentPlayed = warmSnapshot.recentlyPlayedTracks,
                            fallbackAlbums = warmSnapshot.recentlyAddedAlbums.ifEmpty { _albums.value }
                        )
                    }
                    if (!_isNetworkAvailable.value) {
                        val srvLabel = _serverConfig.value.serverName.ifBlank { "cached library" }
                        _connectionStatusMessage.value = "Offline cache ready • $restoredTotal songs ($srvLabel)"
                    }
                }
            }
        }

        // Asynchronously migrate any legacy SharedPreferences playlists and hydrate Room cache on Dispatchers.IO
        playlistSyncController.bootstrapFromRoomAsync { savedTracks ->
            updateBoundedWholeLibraryIndex(savedTracks, onlyIfLarger = true)
            playerManager.updateLibraryCatalog(_wholeLibraryIndex.value)
        }

        // Run throttled once-daily GitHub release update check in the background
        checkForAppUpdates(force = false)

        // Observe connected audio output device changes for automatic per-device EQ/DSP restore
        deviceAudioProfileController.startObservingOutputDevices()

        // Automatically refresh living Smart Playlists whenever the active server or library changes
        viewModelScope.launch {
            var lastSmartServerId: String? = null
            combine(
                _activeAccount.map { it?.id }.distinctUntilChanged(),
                _wholeLibraryIndex,
                _tracks
            ) { serverId, whole, page ->
                serverId to (if (whole.isNotEmpty()) whole.size else page.size)
            }
                .distinctUntilChanged()
                .collect { (serverId, count) ->
                    if (count == 0) {
                        _smartPlaylists.value = emptyList()
                        lastSmartPlaylistLibraryCount = 0
                        smartPlaylistRefreshJob?.cancel()
                    } else {
                        val serverChanged = serverId != lastSmartServerId
                        refreshSmartPlaylists(forceRefresh = serverChanged)
                    }
                    lastSmartServerId = serverId
                }
        }

        // Restore saved server connection from persistent App Data and Room SQLite on Dispatchers.IO.
        // Immediately loads the last connected server's whole cached library into memory with 0ms delay.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Self-heal any local device or Jellyfin rows that may have been misbound to a Plex serverId
                runCatching { dao.repairMisboundLocalLibrary() }
                jellyfinLibraryProvider.accountStore.getAccounts().firstOrNull()?.let { primaryJf ->
                    runCatching { dao.repairMisboundJellyfinLibrary(primaryJf.sourceId) }
                }

                val restoredServer = restoreSavedServerAndHydrateIfNeeded(
                    triggerSyncIfIncomplete = true,
                    reason = "cold_start"
                )

                offlineMetadataRepository.syncFromHistoryAndIndexedTracks(restoredServer?.id)
                val initialHabits = offlineMetadataRepository.getListeningHabitsMap()
                withContext(Dispatchers.Main) {
                    playerManager.updateListeningHabits(initialHabits)
                }
                // Warm existing Room lyrics for favorite albums into 0ms in-memory cache and schedule WorkManager pre-fetch
                FavoriteAlbumsLyricsPrefetchWorker.warmExistingRoomLyricsIntoMemory(dao)
                LyricsPrefetchScheduler.schedulePeriodicFavoriteAlbumsLyricsPrefetch(application)
            } finally {
                hasCompletedInitialBootstrap = true
                _isRestoringSession.value = false
            }
        }

        playerManager.onStreamUrlResolved = { ratingKey, directUrl ->
            viewModelScope.launch(Dispatchers.IO) {
                dao.updateTrackStreamUrl(ratingKey, directUrl)
            }
        }

        playerManager.onActiveServerHealed = { healedUrl ->
            handleHealedServerUrl(healedUrl)
        }

        playerManager.onRequestServerRouteDiscovery = { reason ->
            triggerServerRouteHeal(reason = reason, autoRetryTrack = true)
        }

        // Continually synchronize live server credentials and persisted/derived candidate URLs with MusicPlayerManager
        viewModelScope.launch {
            _activeAccount.collect { acc ->
                if (acc != null && acc.serverUrl.isNotBlank()) {
                    val savedCandidates = withContext(Dispatchers.IO) {
                        serverStorage.getCandidateUrls(acc.id)
                    }
                    val candidates = (savedCandidates + PlexApiClient.buildCandidateUrls(acc.serverUrl))
                        .map { PlexApiClient.normalizeServerUrl(it) }
                        .filter { it.isNotBlank() }
                        .distinct()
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

        playerManager.configureSonicGuestDj(
            sectionId = _serverConfig.value.selectedSectionIds.firstOrNull().orEmpty(),
            dataSourceProvider = { resolveHybridSonicDataSource() }
        )

        // Keep playerManager's unified catalog index fresh whenever local device tracks load/change
        viewModelScope.launch {
            _localTracks
                .collectLatest { localList ->
                    val unified = wholeLibraryIndex.value
                    if (unified.isNotEmpty()) {
                        playerManager.updateLibraryCatalog(unified, forceReplace = false)
                    }
                    if (localList.isNotEmpty() && _activeAccount.value == null) {
                        refreshSmartPlaylists(forceRefresh = false)
                    }
                    if (localList.isEmpty() && _librarySourceFilter.value == LibrarySourceFilter.DEVICE) {
                        _librarySourceFilter.value = LibrarySourceFilter.ALL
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
        observeSonicAnalysisCapability()
    }

    private fun resolveHybridSonicDataSource(): com.example.data.player.PlexSonicDataSource {
        val localSource = OnDeviceSonicDataSource(
            localLibraryDao = localLibraryDao,
            catalogProvider = { wholeLibraryIndex.value.ifEmpty { tracks.value } },
            restrictToLocalTracksOnly = true
        )
        val serverFallbackSource = OnDeviceSonicDataSource(
            localLibraryDao = localLibraryDao,
            catalogProvider = { wholeLibraryIndex.value.ifEmpty { tracks.value } },
            restrictToLocalTracksOnly = false
        )
        return HybridSonicDataSource(
            localSonicDataSource = localSource,
            fallbackSonicDataSource = serverFallbackSource,
            plexSonicDataSourceProvider = {
                val cfg = _serverConfig.value
                val sectionId = cfg.selectedSectionIds.firstOrNull()
                    ?: _activeAccount.value?.selectedSectionIds?.firstOrNull()
                    ?: ""
                val hasOnlinePlex = !isOfflineBrowseMode.value && cfg.serverUrl.isNotBlank() && cfg.token.isNotBlank()
                if (hasOnlinePlex && lastPlexSonicProbeResult?.status == PlexSonicAnalysisStatus.ENABLED) {
                    com.example.data.player.PlexApiSonicDataSource(
                        plexApiClient = plexClient,
                        serverUrl = cfg.serverUrl,
                        token = cfg.token,
                        sectionId = sectionId
                    )
                } else {
                    null
                }
            },
            isNativePlexSonicAvailable = {
                val cfg = _serverConfig.value
                !isOfflineBrowseMode.value &&
                    cfg.serverUrl.isNotBlank() &&
                    cfg.token.isNotBlank() &&
                    lastPlexSonicProbeResult?.status == PlexSonicAnalysisStatus.ENABLED
            },
            trackLookup = { key ->
                wholeLibraryIndex.value.firstOrNull { it.ratingKey == key || it.id == key }
                    ?: tracks.value.firstOrNull { it.ratingKey == key || it.id == key }
            }
        )
    }

    private fun filterLocalTracksByQuery(localTracks: List<Track>, query: String): List<Track> {
        val q = query.trim()
        if (q.isBlank()) return localTracks
        return localTracks.filter { trk ->
            trk.title.contains(q, ignoreCase = true) ||
                trk.artist.contains(q, ignoreCase = true) ||
                trk.album.contains(q, ignoreCase = true)
        }
    }

    private fun mergeBlendedArtists(serverArtists: List<Artist>, localArtists: List<Artist>): List<Artist> {
        if (localArtists.isEmpty()) return serverArtists
        if (serverArtists.isEmpty()) return localArtists
        val merged = LinkedHashMap<String, Artist>(serverArtists.size + localArtists.size)
        for (artist in serverArtists) {
            val key = artist.name.trim().lowercase()
            merged[key] = artist
        }
        for (localArtist in localArtists) {
            val key = localArtist.name.trim().lowercase()
            val existing = merged[key]
            if (existing == null) {
                merged[key] = localArtist
            } else {
                merged[key] = existing.copy(
                    albumCount = existing.albumCount + localArtist.albumCount,
                    trackCount = existing.trackCount + localArtist.trackCount,
                    thumbUrl = existing.thumbUrl.ifBlank { localArtist.thumbUrl }
                )
            }
        }
        return merged.values.sortedBy { it.name.lowercase() }
    }

    fun setLibrarySourceFilter(filter: LibrarySourceFilter) {
        _librarySourceFilter.value = filter
    }

    fun addLocalMusicFolder(treeUri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            postQueueFeedback("Scanning music folder…")
            val result = withContext(Dispatchers.IO) {
                localDeviceLibraryProvider.addAndScanFolder(treeUri)
            }
            if (result.totalTracks > 0) {
                LocalSonicAnalysisWorker.enqueue(app)
                postQueueFeedback(
                    "Added folder (${result.totalTracks} tracks) • Analyzing sonic profiles"
                )
            } else {
                postQueueFeedback("No supported audio files found in selected folder")
            }
        }
    }

    fun removeLocalMusicFolder(treeUri: String) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                localDeviceLibraryProvider.removeFolder(treeUri)
            }
            postQueueFeedback("Removed device music folder")
            if (localMusicFolders.value.isEmpty()) {
                LocalSonicAnalysisWorker.pause(app)
            }
        }
    }

    fun rescanLocalMusicFolders() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            postQueueFeedback("Rescanning device music folders…")
            val result = withContext(Dispatchers.IO) {
                localDeviceLibraryProvider.rescanAllFolders()
            }
            if (result.totalTracks > 0) {
                LocalSonicAnalysisWorker.enqueue(app)
                postQueueFeedback("Rescanned ${result.totalTracks} device tracks (${result.addedOrUpdatedTracks} updated)")
            } else {
                postQueueFeedback("Device music folders are empty")
            }
        }
    }

    fun startLocalSonicAnalysis() {
        val app = getApplication<Application>()
        LocalSonicAnalysisWorker.enqueue(app)
        postQueueFeedback("Started on-device Sonic Engine analysis")
    }

    fun pauseLocalSonicAnalysis() {
        val app = getApplication<Application>()
        LocalSonicAnalysisWorker.pause(app)
        postQueueFeedback("Paused on-device Sonic Engine analysis")
    }

    // =========================================================================
    // Jellyfin Server Authentication (Quick Connect & Credentials) + Sync
    // =========================================================================

    fun startJellyfinQuickConnect(rawUrl: String) {
        val normalized = com.example.data.remote.JellyfinApiClient.normalizeServerUrl(rawUrl)
        if (normalized.isBlank()) {
            _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState(
                errorMessage = "Enter your Jellyfin server URL"
            )
            return
        }
        jellyfinQuickConnectJob?.cancel()
        _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState(
            serverUrl = normalized,
            isAuthenticating = true
        )
        jellyfinQuickConnectJob = viewModelScope.launch {
            val infoResult = jellyfinLibraryProvider.probeServer(normalized)
            val info = infoResult.getOrNull()
            if (info == null) {
                _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState(
                    serverUrl = normalized,
                    errorMessage = infoResult.exceptionOrNull()?.message ?: "Could not reach Jellyfin server"
                )
                return@launch
            }
            val sessionResult = jellyfinLibraryProvider.initiateQuickConnect(normalized)
            val session = sessionResult.getOrNull()
            if (session == null) {
                _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState(
                    serverUrl = normalized,
                    serverName = info.serverName,
                    errorMessage = sessionResult.exceptionOrNull()?.message
                        ?: "Quick Connect unavailable — sign in with password instead"
                )
                return@launch
            }
            _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState(
                serverUrl = normalized,
                serverName = info.serverName,
                secret = session.secret,
                code = session.code,
                isPolling = true
            )

            // Poll Quick Connect every 2 seconds for up to 5 minutes until user authorizes in Jellyfin
            val deadline = System.currentTimeMillis() + 300_000L
            while (System.currentTimeMillis() < deadline) {
                delay(2_000L)
                val approved = jellyfinLibraryProvider.pollQuickConnect(normalized, session.secret)
                    .getOrDefault(false)
                if (approved) {
                    _jellyfinQuickConnectState.update { it.copy(isPolling = false, isAuthenticating = true) }
                    val auth = jellyfinLibraryProvider.completeQuickConnect(
                        rawUrl = normalized,
                        secret = session.secret,
                        serverName = info.serverName
                    )
                    auth.onSuccess { account ->
                        _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState()
                        postQueueFeedback("Connected to ${account.serverName}")
                        syncJellyfinAccount(account.sourceId)
                    }.onFailure { err ->
                        _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState(
                            serverUrl = normalized,
                            serverName = info.serverName,
                            errorMessage = err.message ?: "Quick Connect sign-in failed"
                        )
                    }
                    return@launch
                }
            }
            _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState(
                serverUrl = normalized,
                serverName = info.serverName,
                errorMessage = "Quick Connect timed out — try again"
            )
        }
    }

    fun cancelJellyfinQuickConnect() {
        jellyfinQuickConnectJob?.cancel()
        jellyfinQuickConnectJob = null
        _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState()
    }

    fun connectJellyfinWithPassword(
        rawUrl: String,
        username: String,
        password: String,
        onComplete: ((Boolean, String?) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val result = jellyfinLibraryProvider.signInWithPassword(rawUrl, username, password)
            result.onSuccess { account ->
                _jellyfinQuickConnectState.value = com.example.model.JellyfinQuickConnectState()
                postQueueFeedback("Connected to ${account.serverName}")
                onComplete?.invoke(true, null)
                syncJellyfinAccount(account.sourceId)
            }.onFailure { err ->
                val message = err.message ?: "Could not sign in to Jellyfin"
                onComplete?.invoke(false, message)
            }
        }
    }

    fun syncJellyfinAccount(sourceId: String) {
        viewModelScope.launch {
            val account = jellyfinLibraryProvider.accountStore.findBySourceId(sourceId) ?: return@launch
            val result = jellyfinLibraryProvider.syncAccount(account)
            result.onSuccess { count ->
                postQueueFeedback("Synced $count songs from ${account.serverName}")
            }.onFailure { err ->
                postQueueFeedback(err.message ?: "Jellyfin sync failed")
            }
        }
    }

    fun removeJellyfinAccount(sourceId: String) {
        viewModelScope.launch {
            jellyfinLibraryProvider.removeAccount(sourceId)
            postQueueFeedback("Disconnected Jellyfin server")
        }
    }

    private fun observeSonicAnalysisCapability() {
        viewModelScope.launch {
            combine(
                _serverConfig,
                isOfflineBrowseMode,
                hasLocalDeviceTracks,
                hasServerLibraryTracks,
                localLibraryDao.getAnalyzedCountForSourceFlow(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
            ) { cfg, offline, hasLocal, hasServer, analyzedLocalCount ->
                arrayOf<Any?>(cfg, offline, hasLocal, hasServer, analyzedLocalCount)
            }
                .distinctUntilChangedBy { arr ->
                    val cfg = arr[0] as PlexServerConfig
                    val offline = arr[1] as Boolean
                    val hasLocal = arr[2] as Boolean
                    val hasServer = arr[3] as Boolean
                    val analyzedLocalCount = arr[4] as Int
                    "${com.example.data.remote.PlexApiClient.normalizeServerUrl(cfg.serverUrl)}|${cfg.token.take(8)}|${cfg.selectedSectionIds.firstOrNull().orEmpty()}|$offline|$hasLocal|$hasServer|$analyzedLocalCount"
                }
                .collectLatest { arr ->
                    val cfg = arr[0] as PlexServerConfig
                    val offline = arr[1] as Boolean
                    val hasLocal = arr[2] as Boolean
                    val hasServer = arr[3] as Boolean
                    val analyzedLocalCount = arr[4] as Int
                    val sectionId = cfg.selectedSectionIds.firstOrNull()
                        ?: _activeAccount.value?.selectedSectionIds?.firstOrNull()
                        ?: ""
                    playerManager.configureSonicGuestDj(
                        sectionId = sectionId,
                        dataSourceProvider = { resolveHybridSonicDataSource() }
                    )
                    if (offline || cfg.serverUrl.isBlank() || cfg.token.isBlank()) {
                        lastPlexSonicProbeResult = null
                        applyMergedSonicCapability(
                            plexResult = null,
                            hasLocal = hasLocal,
                            hasServer = hasServer,
                            analyzedLocalCount = analyzedLocalCount,
                            checkedServerUrl = com.example.data.remote.PlexApiClient.normalizeServerUrl(cfg.serverUrl)
                        )
                    } else {
                        probeServerSonicAnalysis(forceRefresh = false)
                    }
                }
        }
    }

    fun recheckServerSonicAnalysis() {
        probeServerSonicAnalysis(forceRefresh = true)
    }

    private fun probeServerSonicAnalysis(forceRefresh: Boolean) {
        sonicProbeJob?.cancel()
        val cfg = _serverConfig.value
        val offline = isOfflineBrowseMode.value
        val cleanUrl = com.example.data.remote.PlexApiClient.normalizeServerUrl(cfg.serverUrl)
        val hasLocal = hasLocalDeviceTracks.value
        val hasServer = hasServerLibraryTracks.value
        val analyzedLocal = localSonicIndexStatus.value.analyzedLocalTracks
        if (offline || cleanUrl.isBlank() || cfg.token.isBlank()) {
            lastPlexSonicProbeResult = null
            applyMergedSonicCapability(
                plexResult = null,
                hasLocal = hasLocal,
                hasServer = hasServer,
                analyzedLocalCount = analyzedLocal,
                checkedServerUrl = cleanUrl
            )
            return
        }

        val sectionId = cfg.selectedSectionIds.firstOrNull()
            ?: _activeAccount.value?.selectedSectionIds?.firstOrNull()
            ?: ""
        playerManager.configureSonicGuestDj(
            sectionId = sectionId,
            dataSourceProvider = { resolveHybridSonicDataSource() }
        )

        val prevPlex = lastPlexSonicProbeResult
        if (!forceRefresh &&
            prevPlex != null &&
            prevPlex.status == PlexSonicAnalysisStatus.ENABLED &&
            prevPlex.checkedServerUrl == cleanUrl
        ) {
            applyMergedSonicCapability(
                plexResult = prevPlex,
                hasLocal = hasLocal,
                hasServer = hasServer,
                analyzedLocalCount = analyzedLocal,
                checkedServerUrl = cleanUrl
            )
            return
        }

        if (!hasLocal) {
            val checkingState = com.example.model.PlexSonicCapabilityState(
                status = PlexSonicAnalysisStatus.CHECKING,
                detailMessage = "Checking Plex server for Sonic Analysis…",
                checkedServerUrl = cleanUrl,
                engineMode = SonicEngineMode.UNAVAILABLE,
                localAnalyzedTrackCount = analyzedLocal
            )
            _sonicCapabilityState.value = checkingState
            playerManager.updateSonicCapability(checkingState)
        }

        sonicProbeJob = viewModelScope.launch(Dispatchers.IO) {
            val catalog = _wholeLibraryIndex.value.ifEmpty { _tracks.value }.filterNot { it.isLocalDevice }
            val currentTrackKey = playbackState.value.currentTrack
                ?.takeUnless { it.isLocalDevice }
                ?.let { it.ratingKey.ifBlank { it.id } }
            val sampleKeys = buildList {
                if (!currentTrackKey.isNullOrBlank()) add(currentTrackKey)
                if (catalog.isNotEmpty()) {
                    add(catalog.first().let { it.ratingKey.ifBlank { it.id } })
                    if (catalog.size > 2) {
                        add(catalog[catalog.size / 2].let { it.ratingKey.ifBlank { it.id } })
                    }
                    if (catalog.size > 5) {
                        add(catalog.last().let { it.ratingKey.ifBlank { it.id } })
                    }
                }
            }.filter { it.isNotBlank() }.distinct().take(3)

            val result = plexClient.probeSonicAnalysisEnabled(
                serverUrl = cleanUrl,
                token = cfg.token,
                sectionId = sectionId,
                sampleRatingKeys = sampleKeys,
                forceRefresh = forceRefresh
            )
            val freshAnalyzedLocal = localLibraryDao.getAnalyzedCountForSource(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
            withContext(Dispatchers.Main.immediate) {
                lastPlexSonicProbeResult = result
                applyMergedSonicCapability(
                    plexResult = result,
                    hasLocal = hasLocalDeviceTracks.value,
                    hasServer = hasServerLibraryTracks.value,
                    analyzedLocalCount = freshAnalyzedLocal,
                    checkedServerUrl = cleanUrl
                )
            }
        }
    }

    private fun applyMergedSonicCapability(
        plexResult: com.example.model.PlexSonicCapabilityState?,
        hasLocal: Boolean,
        hasServer: Boolean,
        analyzedLocalCount: Int,
        checkedServerUrl: String
    ) {
        val plexEnabled = plexResult?.status == PlexSonicAnalysisStatus.ENABLED
        val totalLocal = _localTracks.value.size
        val mergedState = when {
            plexEnabled && hasLocal -> com.example.model.PlexSonicCapabilityState(
                status = PlexSonicAnalysisStatus.ENABLED,
                detailMessage = "Hybrid Sonic Engine active (Plex Sonic + On-Device $analyzedLocalCount/$totalLocal)",
                checkedServerUrl = checkedServerUrl,
                engineMode = SonicEngineMode.HYBRID_PLEX_AND_DEVICE,
                localAnalyzedTrackCount = analyzedLocalCount
            )
            plexEnabled -> plexResult.copy(
                engineMode = SonicEngineMode.PLEX_NATIVE,
                localAnalyzedTrackCount = analyzedLocalCount
            )
            hasLocal -> com.example.model.PlexSonicCapabilityState(
                status = PlexSonicAnalysisStatus.ENABLED,
                detailMessage = if (analyzedLocalCount > 0) {
                    "On-Device Sonic Engine active ($analyzedLocalCount/$totalLocal tracks analyzed)"
                } else {
                    "On-Device Sonic Engine ready (analyzing $totalLocal device tracks)"
                },
                checkedServerUrl = checkedServerUrl,
                engineMode = SonicEngineMode.ON_DEVICE,
                localAnalyzedTrackCount = analyzedLocalCount
            )
            hasServer -> com.example.model.PlexSonicCapabilityState(
                status = PlexSonicAnalysisStatus.ENABLED,
                detailMessage = "Local Sonic fallback active (Plex Sonic unavailable on server)",
                checkedServerUrl = checkedServerUrl,
                engineMode = SonicEngineMode.LOCAL_FALLBACK,
                localAnalyzedTrackCount = analyzedLocalCount
            )
            else -> com.example.model.PlexSonicCapabilityState(
                status = PlexSonicAnalysisStatus.DISABLED,
                detailMessage = "Add a device music folder or connect a Plex server to enable Guest DJ.",
                checkedServerUrl = checkedServerUrl,
                engineMode = SonicEngineMode.UNAVAILABLE,
                localAnalyzedTrackCount = analyzedLocalCount
            )
        }
        applySonicCapabilityState(mergedState)
    }

    private fun applySonicCapabilityState(state: com.example.model.PlexSonicCapabilityState) {
        _sonicCapabilityState.value = state
        playerManager.updateSonicCapability(state)
        if (!state.isGuestDjEnabled && _playbackSettings.value.djMode != com.example.model.DjMode.OFF) {
            val cleared = _playbackSettings.value.copy(djMode = com.example.model.DjMode.OFF)
            _playbackSettings.value = cleared
            viewModelScope.launch(Dispatchers.IO) {
                playbackSettingsStorage.saveSettings(cleared)
            }
        }
    }

    private fun scheduleBackupSnapshot(delayMs: Long = 1500L) {
        snapshotSaveJob?.cancel()
        snapshotSaveJob = viewModelScope.launch(Dispatchers.IO) {
            if (delayMs > 0L) delay(delayMs)
            persistSmartWarmStartCheckpoint()
            offlineCacheBackupManager.saveSnapshot(dao)
        }
    }

    /**
     * Writes the compact binary warm-start checkpoint for the currently loaded library state so
     * future cold restarts after OS suspension immediately restore full cached library UI on Frame 1.
     */
    internal fun persistSmartWarmStartCheckpoint() {
        runCatching {
            val acc = _activeAccount.value
            val cfg = _serverConfig.value
            val serverMeta = when {
                acc != null && acc.serverUrl.isNotBlank() -> com.example.data.local.SmartLibraryWarmStartCache.ServerMetaSnapshot(
                    serverId = acc.id,
                    serverName = acc.name,
                    serverUrl = acc.serverUrl,
                    selectedSectionIds = acc.selectedSectionIds.joinToString(","),
                    availableSectionsJson = PlexServerEntity.serializeSections(acc.availableSections),
                    lastSyncedAt = acc.lastSyncedAt,
                    backgroundSyncEnabled = acc.backgroundSyncEnabled,
                    hasMusicLibraries = cfg.hasMusicLibraries
                )
                cfg.serverUrl.isNotBlank() -> com.example.data.local.SmartLibraryWarmStartCache.ServerMetaSnapshot(
                    serverId = cfg.serverId,
                    serverName = cfg.serverName,
                    serverUrl = cfg.serverUrl,
                    selectedSectionIds = cfg.selectedSectionIds.joinToString(","),
                    availableSectionsJson = "[]",
                    lastSyncedAt = cfg.lastSyncedAt,
                    backgroundSyncEnabled = cfg.backgroundSyncEnabled,
                    hasMusicLibraries = cfg.hasMusicLibraries
                )
                else -> null
            }
            val tracksPool = _wholeLibraryIndex.value.ifEmpty { _tracks.value }
            val albumsPool = _albums.value
            val artistsPool = _artists.value
            val recentAlbumsPool = _recentlyAddedAlbums.value
            val recentTracksPool = _recentlyAddedTracks.value
            val recentPlayedPool = _recentlyPlayedTracks.value
            val hasCatalog = tracksPool.isNotEmpty() || albumsPool.isNotEmpty() || artistsPool.isNotEmpty() || recentAlbumsPool.isNotEmpty()
            if (!hasCatalog && serverMeta == null) return@runCatching

            smartWarmStartCache.saveSnapshot(
                server = serverMeta,
                totalIndexedTracks = _indexedCount.value.coerceAtLeast(tracksPool.size),
                totalIndexedAlbums = albumsPool.size,
                totalIndexedArtists = artistsPool.size,
                tracks = tracksPool,
                albums = albumsPool,
                artists = artistsPool,
                recentlyAddedAlbums = recentAlbumsPool,
                recentlyAddedTracks = recentTracksPool,
                recentlyPlayedTracks = recentPlayedPool
            )
            if (tracksPool.isNotEmpty()) {
                libraryCacheManager.putTrackMetadataBatch(tracksPool, maxBatchToPersist = 350)
            }
        }
    }

    /**
     * Called when the activity enters the background (`ON_STOP`) prior to potential OS suspension or
     * process death. Flushes the fast binary warm-start checkpoint and full offline Room backup so
     * the next cold launch restores immediately with zero reconnection prompts.
     */
    fun onAppBackgrounded() {
        viewModelScope.launch(Dispatchers.IO) {
            persistSmartWarmStartCheckpoint()
            offlineCacheBackupManager.saveSnapshot(dao)
        }
    }

    private fun registerNetworkConnectivityObserver(context: Context) {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isNetworkAvailable.value = true
                    _userOverrideOnline.value = false
                    if (!isOfflineBrowseMode.value) {
                        flushPendingPlexRatings()
                        syncPlaylistsWithPlex(manualUserRequest = false)
                        val active = _activeAccount.value
                        if (active != null &&
                            playerManager.networkMonitor.isOnMobileData() &&
                            PlaybackDiagnosticsLog.isPrivateOrLanUrl(active.serverUrl)
                        ) {
                            triggerServerRouteHeal(reason = "cellular_network_available", autoRetryTrack = true)
                        }
                    }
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
     * Toggles or sets Offline Mode:
     * - **Offline Mode ON**: filters Songs, Albums, Artists, Playlists, and Mixes strictly to
     *   offline-ready tracks and enforces offline-only local playback with zero network calls.
     * - **Online Mode ON**: restores the full online + offline library so both streamed and
     *   offline-saved songs play seamlessly.
     */
    fun toggleOfflineBrowseMode(enabled: Boolean? = null) {
        val nextOffline = enabled ?: !isOfflineBrowseMode.value
        if (nextOffline) {
            _manualOfflineBrowse.value = true
            _userOverrideOnline.value = false
            playerManager.setOfflineModeForced(true)
            predictiveCacheController.cancelWarming()
            val offlineCount = offlineReadyTracks.value.size
            val msg = if (offlineCount > 0) {
                getApplication<Application>().getString(com.example.R.string.offline_mode_enabled_toast, offlineCount)
            } else {
                getApplication<Application>().getString(com.example.R.string.offline_mode_enabled_empty_toast)
            }
            postQueueFeedback(msg)
        } else {
            _manualOfflineBrowse.value = false
            _userOverrideOnline.value = true
            val networkNow = checkCurrentNetworkAvailable(getApplication())
            _isNetworkAvailable.value = networkNow
            if (networkNow) {
                _userOverrideOnline.value = false
            }
            playerManager.setOfflineModeForced(false)
            postQueueFeedback(getApplication<Application>().getString(com.example.R.string.offline_mode_disabled_toast))
            val active = _activeAccount.value
            if (active != null) {
                reloadActiveServerDelta(active.id, active.selectedSectionIds)
                if (networkNow) {
                    triggerQuickDeltaSync(manualUserRequest = false)
                }
            } else {
                applyOfflineCachedCatalog()
            }
        }
    }

    private fun normalizePlayTimestampMs(ts: Long): Long =
        if (ts in 946_684_800L..99_999_999_999L) ts * 1000L else ts

    private fun buildCleanRecentlyPlayedList(
        cachedRecent: List<Track>,
        serverRecentPlayed: List<Track>,
        historyTracks: List<Track>,
        limit: Int = 100
    ): List<Track> {
        val historyKeys = historyTracks.mapTo(HashSet()) { it.ratingKey.ifBlank { it.id } }
        val byKey = LinkedHashMap<String, Track>()
        for (track in historyTracks + cachedRecent + serverRecentPlayed) {
            val key = track.ratingKey.ifBlank { track.id }
            if (key.isBlank()) continue
            val isVerifiedPlay = key in historyKeys || (track.lastViewedAt > 0L && track.viewCount > 0)
            if (!isVerifiedPlay) continue
            val normalizedTs = normalizePlayTimestampMs(track.lastViewedAt)
            val normalizedTrack = if (normalizedTs != track.lastViewedAt) {
                track.copy(lastViewedAt = normalizedTs)
            } else {
                track
            }
            val existing = byKey[key]
            if (existing == null || normalizedTs > existing.lastViewedAt) {
                byKey[key] = normalizedTrack
            }
        }
        return byKey.values
            .sortedByDescending { it.lastViewedAt }
            .take(limit)
    }

    private fun observeOfflineMetadataCacheFlow() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { offlineMetadataRepository.pruneUnplayedVisitedTracks() }
            _activeAccount
                .map { it?.id }
                .distinctUntilChanged()
                .flatMapLatest { serverId ->
                    if (!serverId.isNullOrBlank()) {
                        offlineMetadataRepository.observeCachedRecentlyPlayedTracksForServer(serverId)
                    } else {
                        offlineMetadataRepository.cachedRecentlyPlayedTracksFlow
                    }
                }
                .collectLatest { cachedTracks ->
                    val localHistoryTracks = playHistoryFlow.value.take(40).map { it.toModel() }
                    val cleanRecent = buildCleanRecentlyPlayedList(
                        cachedRecent = cachedTracks,
                        serverRecentPlayed = emptyList(),
                        historyTracks = localHistoryTracks
                    )
                    val activeId = _activeAccount.value?.id
                    val warmServerId = initialWarmStartSnapshot?.server?.serverId
                    val isDifferentServer = !activeId.isNullOrBlank() && !warmServerId.isNullOrBlank() && activeId != warmServerId
                    if (cleanRecent.isNotEmpty() || _recentlyPlayedTracks.value.isEmpty() || isDifferentServer || removedServerIds.isNotEmpty()) {
                        _recentlyPlayedTracks.value = cleanRecent
                    }
                    if (cachedTracks.isNotEmpty()) {
                        // Only fallback to offline catalog if manual offline browse is explicitly toggled,
                        // or if the user has no configured servers and Room has 0 indexed tracks.
                        if (_manualOfflineBrowse.value || (_activeAccount.value == null && serverStorage.getActiveServer() == null && dao.getTotalIndexedTracksCount() == 0)) {
                            applyOfflineCachedCatalog(cachedTracks)
                        }
                    }
                }
        }

        // Reactively observe the latest albums cached in the Room database scoped to the active server
        viewModelScope.launch(Dispatchers.IO) {
            _activeAccount
                .map { it?.id }
                .distinctUntilChanged()
                .flatMapLatest { serverId ->
                    if (!serverId.isNullOrBlank()) {
                        offlineMetadataRepository.observeCachedRecentlyAddedAlbumsForServer(serverId, limit = 60)
                    } else {
                        offlineMetadataRepository.cachedRecentlyAddedAlbumsFlow
                    }
                }
                .collectLatest { roomRecentAlbums ->
                    val activeId = _activeAccount.value?.id
                    val warmServerId = initialWarmStartSnapshot?.server?.serverId
                    val isDifferentServer = !activeId.isNullOrBlank() && !warmServerId.isNullOrBlank() && activeId != warmServerId
                    if (roomRecentAlbums.isNotEmpty() || _recentlyAddedAlbums.value.isEmpty() || isDifferentServer || removedServerIds.isNotEmpty()) {
                        _recentlyAddedAlbums.value = roomRecentAlbums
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

        // Reactively guarantee _quickMixes and playerManager's whole-library index stay synchronized with the active server
        viewModelScope.launch(Dispatchers.Default) {
            var lastServerId: String? = null
            var lastCatalogCount = -1
            var lastFavoriteCount = -1
            val catalogFlow = combine(
                _wholeLibraryIndex,
                _tracks,
                _recentlyAddedTracks,
                _recentlyPlayedTracks,
                dao.getFavoriteTracksFlow()
            ) { wholeIndex, allTrks, recentAdded, recentPlayed, favEntities ->
                val histTrks = playHistoryFlow.value.take(40).map { it.toModel() }
                Tuple5(wholeIndex, allTrks, recentAdded, (recentPlayed + histTrks).distinctBy { it.ratingKey.ifBlank { it.id } }, favEntities)
            }
            combine(
                _activeAccount.map { it?.id }.distinctUntilChanged(),
                removingServerIds,
                catalogFlow
            ) { serverId, removingIds, (wholeIndex, allTrks, recentAdded, mergedRecentPlayed, favEntities) ->
                if (removingIds.isNotEmpty()) {
                    return@combine emptyList<QuickMix>() to false
                }
                val baseFullTracks = if (wholeIndex.size >= allTrks.size) {
                    wholeIndex
                } else {
                    (wholeIndex + allTrks).distinctBy { it.ratingKey.ifBlank { it.id } }
                }
                val validServerKeys = (baseFullTracks + recentAdded + mergedRecentPlayed)
                    .mapTo(HashSet()) { it.ratingKey.ifBlank { it.id } }
                val scopedFavEntities = if (serverId != null && validServerKeys.isNotEmpty()) {
                    favEntities.filter { it.ratingKey in validServerKeys }
                } else if (serverId != null) {
                    emptyList()
                } else {
                    favEntities
                }
                val scopedRecentPlayed = if (serverId != null && validServerKeys.isNotEmpty()) {
                    mergedRecentPlayed.filter { it.ratingKey.ifBlank { it.id } in validServerKeys }
                } else {
                    mergedRecentPlayed
                }

                val serverChanged = serverId != lastServerId
                val currentCatalogCount = baseFullTracks.size + recentAdded.size + scopedRecentPlayed.size
                val currentFavCount = scopedFavEntities.size

                if (currentCatalogCount == 0 && currentFavCount == 0 && _recentlyAddedAlbums.value.isEmpty() && _albums.value.isEmpty()) {
                    lastServerId = serverId
                    lastCatalogCount = 0
                    lastFavoriteCount = 0
                    return@combine emptyList<QuickMix>() to true
                }

                val needsCatalogUpdate = serverChanged ||
                    currentCatalogCount != lastCatalogCount ||
                    currentFavCount != lastFavoriteCount ||
                    _quickMixes.value.isEmpty()
                if (!needsCatalogUpdate) {
                    return@combine emptyList<QuickMix>() to false
                }
                lastServerId = serverId
                lastCatalogCount = currentCatalogCount
                lastFavoriteCount = currentFavCount

                val favTrks = scopedFavEntities.map {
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
                val catalogPool = (baseFullTracks + recentAdded + scopedRecentPlayed + favTrks)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                if (serverId != null && serverId !in removedServerIds && catalogPool.isNotEmpty()) {
                    updateBoundedWholeLibraryIndex(catalogPool, onlyIfLarger = !serverChanged)
                    playerManager.updateLibraryCatalog(_wholeLibraryIndex.value, forceReplace = serverChanged)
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
                    recentPlayed = scopedRecentPlayed,
                    favoriteTracks = favTrks,
                    habitsMap = listeningHabits.value.associateBy { it.ratingKey },
                    fallbackAlbums = _recentlyAddedAlbums.value.ifEmpty { _albums.value }
                ) to true
            }.collectLatest { (synthesizedMixes, shouldApply) ->
                if (shouldApply) {
                    _quickMixes.value = synthesizedMixes
                }
            }
        }

        // Keep Android Auto's native MediaBrowser hierarchy synchronized with live library collections
        viewModelScope.launch(Dispatchers.Default) {
            combine(
                _recentlyAddedAlbums,
                _recentlyAddedTracks,
                _quickMixes,
                playlists,
                _artists
            ) { recentAlbums, recentTracks, mixes, playlists, artists ->
                AutoBrowseSnapshot(
                    recentlyAddedAlbums = recentAlbums,
                    recentlyAddedTracks = recentTracks,
                    quickMixes = mixes,
                    playlists = playlists,
                    artists = artists
                )
            }.combine(_wholeLibraryIndex) { base, allTracks ->
                base.copy(allTracks = allTracks.ifEmpty { _tracks.value })
            }.combine(offlineReadyTracks) { base, offlineTracks ->
                base.copy(offlineReadyTracks = offlineTracks)
            }.conflate().collectLatest { snapshot ->
                delay(300L)
                playerManager.updateAutoBrowseCatalog(snapshot)
            }
        }
    }

    private data class Tuple5<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E
    )

    private fun clearActiveLibraryUiState(clearPlaybackSession: Boolean = false) {
        smartPlaylistRefreshJob?.cancel()
        smartPlaylistRefreshJob = null
        lastSmartPlaylistLibraryCount = 0
        backdropResolveJob?.cancel()
        backdropResolveJob = null
        artistBioResolveJob?.cancel()
        artistBioResolveJob = null
        artistBioCache.clear()
        _currentArtistBackdropUrl.value = null
        _currentArtistBio.value = com.example.model.ArtistBioState()
        _tracks.value = emptyList()
        _wholeLibraryIndex.value = emptyList()
        _albums.value = emptyList()
        _artists.value = emptyList()
        _recentlyAddedAlbums.value = emptyList()
        _recentlyAddedTracks.value = emptyList()
        _recentlyPlayedTracks.value = emptyList()
        _quickMixes.value = emptyList()
        _smartPlaylists.value = emptyList()
        _lastGeneratedAiPlaylist.value = null
        _lastSonicSageBundle.value = null
        _sonicAdventureResult.value = null
        _libraryDistributionDigest.value = null
        _selectedAlbum.value = null
        _selectedArtist.value = null
        _indexedCount.value = 0
        _estimatedTotalTracks.value = 0
        _hasMoreTracks.value = false
        _isLoadingDelta.value = false
        _searchQuery.value = ""
        sonicAdventurePickerController.reset()
        playlistEditorPickerController.reset()
        playerManager.updateLibraryCatalog(emptyList(), forceReplace = true)
        playerManager.updateAutoBrowseCatalog(AutoBrowseSnapshot())
        if (clearPlaybackSession) {
            playerManager.clearSessionAndQueue()
            _isNowPlayingExpanded.value = false
        }
    }

    private fun applyOfflineCachedCatalog(cachedTracksOverride: List<Track>? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val activeServerId = _activeAccount.value?.id?.takeIf { it.isNotBlank() }
                val hasMultipleServers = dao.getAllServers().size > 1
                val serverTracksCount = if (activeServerId != null) dao.getTrackCountForServer(activeServerId) else 0
                val presyncedIndexedTracks = when {
                    activeServerId != null -> loadAllCatalogTrackEntities(
                        serverId = activeServerId,
                        sectionsList = emptyList(),
                        sectionTracksCount = 0,
                        serverTracksCount = serverTracksCount,
                        allowCrossServerFallback = !hasMultipleServers
                    )
                    hasMultipleServers -> emptyList()
                    else -> loadAllCatalogTrackEntities(
                        serverId = "",
                        sectionsList = emptyList(),
                        sectionTracksCount = 0,
                        serverTracksCount = 0,
                        allowCrossServerFallback = true
                    )
                }.map { it.toModel() }
                val totalIndexedCount = if (activeServerId != null) {
                    serverTracksCount
                } else if (hasMultipleServers) {
                    0
                } else {
                    dao.getTotalIndexedTracksCount()
                }
                val presyncedIndexedAlbums = when {
                    activeServerId != null -> loadAllCatalogAlbumEntities(
                        serverId = activeServerId,
                        sectionsList = emptyList(),
                        allowCrossServerFallback = !hasMultipleServers
                    )
                    hasMultipleServers -> emptyList()
                    else -> loadAllCatalogAlbumEntities(
                        serverId = "",
                        sectionsList = emptyList(),
                        allowCrossServerFallback = true
                    )
                }.map { it.toModel() }
                val presyncedIndexedArtists = when {
                    activeServerId != null -> loadAllCatalogArtistEntities(
                        serverId = activeServerId,
                        sectionsList = emptyList(),
                        allowCrossServerFallback = !hasMultipleServers
                    )
                    hasMultipleServers -> emptyList()
                    else -> loadAllCatalogArtistEntities(
                        serverId = "",
                        sectionsList = emptyList(),
                        allowCrossServerFallback = true
                    )
                }.map { it.toModel() }

                val cachedTracks = cachedTracksOverride ?: if (activeServerId != null) {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracksForServer(activeServerId, 150)
                } else {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                }
                val cachedRecentAddedAlbums = if (activeServerId != null) {
                    offlineMetadataRepository.getCachedRecentlyAddedAlbums(serverId = activeServerId, limit = 60)
                } else {
                    offlineMetadataRepository.getCachedRecentlyAddedAlbums(limit = 60)
                }

                val lruFallbackTracks = if (presyncedIndexedTracks.isEmpty() && !hasMultipleServers) {
                    libraryCacheManager.getMostRecentlyUsedTracks(limit = 500)
                } else {
                    emptyList()
                }
                val warmFallbackSnapshot = if (presyncedIndexedTracks.isEmpty() || presyncedIndexedAlbums.isEmpty()) {
                    smartWarmStartCache.readSnapshotFast()
                } else {
                    null
                }
                val downloadedFallbackTracks = downloadedTracks.value.values.map { info ->
                    Track(
                        id = info.ratingKey,
                        ratingKey = info.ratingKey,
                        title = info.title.ifBlank { "Saved Track" },
                        artist = info.artist,
                        album = info.album,
                        durationMs = info.durationMs,
                        thumbUrl = info.thumbUrl,
                        streamUrl = ""
                    )
                }

                val combinedTracks = (
                    presyncedIndexedTracks +
                        cachedTracks +
                        downloadedFallbackTracks +
                        lruFallbackTracks +
                        warmFallbackSnapshot?.tracks.orEmpty()
                    ).distinctBy { it.ratingKey.ifBlank { it.id } }

                if (combinedTracks.isEmpty() &&
                    cachedRecentAddedAlbums.isEmpty() &&
                    presyncedIndexedAlbums.isEmpty() &&
                    warmFallbackSnapshot?.albums.orEmpty().isEmpty()
                ) {
                    if (_activeAccount.value == null && !serverStorage.hasAnySavedServer()) {
                        clearActiveLibraryUiState(clearPlaybackSession = false)
                    }
                    return@launch
                }

                if (combinedTracks.size >= _wholeLibraryIndex.value.size && combinedTracks.isNotEmpty()) {
                    updateBoundedWholeLibraryIndex(combinedTracks)
                    playerManager.updateLibraryCatalog(_wholeLibraryIndex.value, forceReplace = true)
                }

                val derivedAlbums = OfflineMetadataCacheRepository.deriveAlbumsFromCachedTracks(combinedTracks)
                val combinedAlbums = (presyncedIndexedAlbums + cachedRecentAddedAlbums + warmFallbackSnapshot?.albums.orEmpty() + derivedAlbums)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }

                val derivedArtists = OfflineMetadataCacheRepository.deriveArtistsFromCachedTracks(combinedTracks)
                val combinedArtists = (presyncedIndexedArtists + warmFallbackSnapshot?.artists.orEmpty() + derivedArtists)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }

                if (cachedTracks.isNotEmpty()) {
                    _recentlyPlayedTracks.value = cachedTracks
                } else if (_recentlyPlayedTracks.value.isEmpty() && !warmFallbackSnapshot?.recentlyPlayedTracks.isNullOrEmpty()) {
                    _recentlyPlayedTracks.value = warmFallbackSnapshot.recentlyPlayedTracks
                }
                val shouldApplyOfflineState = _manualOfflineBrowse.value ||
                    !_isNetworkAvailable.value ||
                    _activeAccount.value == null ||
                    _tracks.value.isEmpty() ||
                    _albums.value.isEmpty() ||
                    _artists.value.isEmpty()
                if (shouldApplyOfflineState) {
                    val warmTotalCount = if (presyncedIndexedTracks.isEmpty()) warmFallbackSnapshot?.totalIndexedTracks ?: 0 else 0
                    val effectiveCount = maxOf(totalIndexedCount, combinedTracks.size, warmTotalCount)
                    if (combinedTracks.size >= _tracks.value.size || _tracks.value.isEmpty()) {
                        _tracks.value = combinedTracks
                    }
                    if (combinedAlbums.size >= _albums.value.size || _albums.value.isEmpty()) {
                        _albums.value = combinedAlbums
                    }
                    if (combinedArtists.size >= _artists.value.size || _artists.value.isEmpty()) {
                        _artists.value = combinedArtists
                    }
                    val fallbackRecentAlbums = cachedRecentAddedAlbums
                        .ifEmpty { warmFallbackSnapshot?.recentlyAddedAlbums.orEmpty() }
                        .ifEmpty { combinedAlbums.take(30) }
                    if (fallbackRecentAlbums.isNotEmpty() || _recentlyAddedAlbums.value.isEmpty()) {
                        _recentlyAddedAlbums.value = fallbackRecentAlbums
                    }
                    val fallbackRecentTracks = (if (activeServerId != null) {
                        dao.getRecentlyAddedTracksForServer(activeServerId, 50)
                    } else {
                        dao.getAllRecentlyAddedTracks(50)
                    }).map { it.toModel() }
                        .ifEmpty { warmFallbackSnapshot?.recentlyAddedTracks.orEmpty() }
                        .ifEmpty { combinedTracks.take(30) }
                    if (fallbackRecentTracks.isNotEmpty() || _recentlyAddedTracks.value.isEmpty()) {
                        _recentlyAddedTracks.value = fallbackRecentTracks
                    }
                    _quickMixes.value = buildPlexampZuneMixes(
                        allTracks = combinedTracks,
                        recentAdded = _recentlyAddedTracks.value,
                        recentPlayed = cachedTracks.ifEmpty { _recentlyPlayedTracks.value }.ifEmpty { combinedTracks.take(30) }
                    )
                    _indexedCount.value = effectiveCount
                    _estimatedTotalTracks.value = effectiveCount
                    _hasMoreTracks.value = presyncedIndexedTracks.size < totalIndexedCount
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
                    playlistSyncController.refreshFromRoom(
                        serverId = _activeAccount.value?.id.orEmpty(),
                        systemPlaylists = offlineSystem,
                        trackLookupByKey = combinedTracks.associateBy { it.ratingKey.ifBlank { it.id } },
                        onlyIfNonEmptyOrCurrentlyEmpty = true
                    )
                    if (_manualOfflineBrowse.value || !_isNetworkAvailable.value) {
                        _connectionStatusMessage.value = "Offline metadata cache active • $effectiveCount presynced songs (${combinedAlbums.size} albums, ${combinedArtists.size} artists)"
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e("ZuneViewModel", "applyOfflineCachedCatalog failed", t)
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
                val liveServerEntities = serverEntities.filterNot { it.id in removedServerIds }
                if (liveServerEntities.isEmpty()) {
                    // Check if permanent App Data has saved servers
                    val persisted = serverStorage.getAllServers().filterNot { it.id in removedServerIds }
                    if (persisted.isNotEmpty()) {
                        Log.i("ZuneViewModel", "Restoring ${persisted.size} servers from persistent App Data into Room")
                        persisted.forEach { saved ->
                            val existing = dao.getServerById(saved.id)
                            dao.upsertServer(mergeServerEntities(saved, existing))
                        }
                        serverStorage.getActiveServer()?.takeUnless { it.id in removedServerIds }?.let { dao.setActiveServer(it.id) }
                        return@collectLatest
                    } else if (!hasCompletedInitialBootstrap) {
                        // Wait for initial cold-start bootstrap to finish reconciling Room + SharedPreferences
                        // before ever clearing connection state to disconnected.
                        return@collectLatest
                    } else {
                        // User has never connected or explicitly removed all servers;
                        // check if Room has presynced or cached metadata for browsing!
                        _accounts.value = emptyList()
                        _activeAccount.value = null
                        _serverConfig.value = PlexServerConfig()
                        _availableMusicSections.value = emptyList()
                        val cachedCount = dao.getTotalIndexedTracksCount() + dao.getCachedRecentlyPlayedCount()
                        val hasDiskFallback = libraryCacheManager.getCacheStats().metadataEntryCount > 0 ||
                            smartWarmStartCache.readSnapshotFast()?.hasContent == true
                        if (cachedCount > 0 || hasDiskFallback) {
                            applyOfflineCachedCatalog()
                        } else {
                            clearActiveLibraryUiState(clearPlaybackSession = true)
                            playlistSyncController.clearInMemoryPlaylists()
                            _connectionStatusMessage.value = "Connect a Plex Media Server to access your music library"
                        }
                    }
                    return@collectLatest
                }

                val totalAcrossAll = dao.getTotalIndexedTracksCount()
                val accountsList = liveServerEntities.map { entity ->
                    val srvCount = dao.getTrackCountForServer(entity.id)
                    val count = if (srvCount > 0 || liveServerEntities.size > 1) srvCount else totalAcrossAll
                    entity.toAccount(count)
                }
                _accounts.value = accountsList

                val activeEntity = liveServerEntities.firstOrNull { it.isActive }
                if (activeEntity != null) {
                    // Update persistent App Data with active server configuration
                    val existingInStorage = serverStorage.getAllServers().firstOrNull { it.id == activeEntity.id }
                    val mergedEntity = if (existingInStorage != null) {
                        mergeServerEntities(existingInStorage, activeEntity, preferRoomSettings = true)
                    } else {
                        activeEntity
                    }
                    if (mergedEntity.id in removedServerIds || dao.getServerById(mergedEntity.id) == null) {
                        return@collectLatest
                    }
                    serverStorage.saveServer(mergedEntity)
                    serverStorage.setActiveServerId(mergedEntity.id)

                    var directSrvCount = dao.getTrackCountForServer(mergedEntity.id)
                    val totalIndexed = dao.getTotalIndexedTracksCount()
                    if (directSrvCount == 0 && totalIndexed > 0 && liveServerEntities.size <= 1) {
                        dao.adoptAllIndexedLibraryToServer(mergedEntity.id)
                        directSrvCount = dao.getTrackCountForServer(mergedEntity.id)
                    }
                    val serverTrackCount = if (directSrvCount > 0 || liveServerEntities.size > 1) directSrvCount else totalIndexed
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
                } else if (liveServerEntities.isNotEmpty()) {
                    val savedActiveId = serverStorage.getActiveServer()
                        ?.takeUnless { it.id in removedServerIds }
                        ?.id
                        ?: liveServerEntities.first().id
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
            try {
                if (serverId in removedServerIds) return@launch
                val hasMultipleServers = dao.getAllServers().size > 1
                if (!isFromLiveSyncProgress && serverId.isNotBlank() && !hasMultipleServers) {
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
                val allIndexedTracksCount = if (hasMultipleServers) serverTracksCount else dao.getTotalIndexedTracksCount()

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

                // Cold-start fast window for large libraries (> 1,000 tracks):
                // Emit initial windows of tracks, albums, AND artists immediately so Songs, Albums,
                // and Artists tabs all populate within milliseconds while the full paged load completes.
                if (
                    !isFromLiveSyncProgress &&
                    _searchQuery.value.isBlank() &&
                    (_tracks.value.isEmpty() || _albums.value.isEmpty() || _artists.value.isEmpty()) &&
                    totalTracks > 1000
                ) {
                    val fastInitialBatch = runCatching {
                        dao.getTracksDelta(serverId, sectionsList, limit = 350, offset = 0)
                            .ifEmpty { dao.getTracksDeltaForServer(serverId, limit = 350, offset = 0) }
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedTracksDelta(limit = 350, offset = 0) }
                    }.getOrDefault(emptyList()).map { entity ->
                        val model = entity.toModel()
                        val enriched = SmartShuffleEngine.enrichTrackWithHabit(model, habitsMap[model.ratingKey.ifBlank { model.id }])
                        if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
                    }
                    val hotLruTracks = if (hasMultipleServers) {
                        emptyList()
                    } else {
                        libraryCacheManager.getMostRecentlyUsedTracks(limit = 150)
                    }
                    val fastWindow = (fastInitialBatch + hotLruTracks).distinctBy { it.ratingKey.ifBlank { it.id } }

                    val fastAlbums = runCatching {
                        dao.getAlbumsDelta(serverId, sectionsList, limit = 250, offset = 0)
                            .ifEmpty { dao.getAlbumsDeltaForServer(serverId, limit = 250, offset = 0) }
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedAlbumsDelta(limit = 250, offset = 0) }
                    }.getOrDefault(emptyList()).map { it.toModel() }.ifEmpty {
                        deriveAlbumsFromTracks(fastWindow)
                    }
                    val fastArtists = runCatching {
                        dao.getArtistsDelta(serverId, sectionsList, limit = 200, offset = 0)
                            .ifEmpty { dao.getArtistsDeltaForServer(serverId, limit = 200, offset = 0) }
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedArtistsDelta(limit = 200, offset = 0) }
                    }.getOrDefault(emptyList()).map { it.toModel() }.ifEmpty {
                        deriveArtistsFromTracksAndAlbums(fastWindow, fastAlbums)
                    }

                    if (serverId !in removedServerIds && _activeAccount.value?.id == serverId) {
                        if (fastWindow.isNotEmpty() && _tracks.value.isEmpty()) {
                            _tracks.value = fastWindow
                        }
                        if (fastAlbums.isNotEmpty() && _albums.value.isEmpty()) {
                            _albums.value = fastAlbums
                        }
                        if (fastArtists.isNotEmpty() && _artists.value.isEmpty()) {
                            _artists.value = fastArtists
                        }
                        _indexedCount.value = totalTracks
                        _estimatedTotalTracks.value = maxOf(_estimatedTotalTracks.value, totalTracks)
                    }
                }

                // Load tracks using CursorWindow-safe paged queries
                val initialTracksEntities = if (_searchQuery.value.isNotBlank()) {
                    val q = _searchQuery.value.trim()
                    searchIndexedTracksSafely(
                        serverId = serverId,
                        sectionsList = sectionsList,
                        query = q,
                        allowCrossServerFallback = !hasMultipleServers
                    )
                } else if (isFromLiveSyncProgress) {
                    runCatching {
                        dao.getTracksDelta(serverId, sectionsList, limit = 400, offset = 0)
                            .ifEmpty { dao.getTracksDeltaForServer(serverId, limit = 400, offset = 0) }
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedTracksDelta(limit = 400, offset = 0) }
                    }.getOrDefault(emptyList())
                } else {
                    loadAllCatalogTrackEntities(
                        serverId = serverId,
                        sectionsList = sectionsList,
                        sectionTracksCount = sectionTracksCount,
                        serverTracksCount = serverTracksCount,
                        allowCrossServerFallback = !hasMultipleServers
                    )
                }

                val cachedRecent = offlineMetadataRepository.getCachedRecentlyPlayedTracksForServer(serverId, 150)
                val savedPlaylistTracks = playlists.value
                    .filter { it.serverId == serverId || it.serverId.isBlank() }
                    .flatMap { it.tracks }
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                val lruFallbackTracks = if (initialTracksEntities.isEmpty() && cachedRecent.isEmpty() && !hasMultipleServers) {
                    libraryCacheManager.getMostRecentlyUsedTracks(limit = 500)
                } else {
                    emptyList()
                }
                val warmFallbackTracks = if (initialTracksEntities.isEmpty() && cachedRecent.isEmpty() && lruFallbackTracks.isEmpty()) {
                    smartWarmStartCache.readSnapshotFast()?.tracks.orEmpty()
                } else {
                    emptyList()
                }
                val rawInitialTracks = when {
                    initialTracksEntities.isNotEmpty() -> initialTracksEntities.map { it.toModel() }
                    cachedRecent.isNotEmpty() -> cachedRecent
                    favTracks.isNotEmpty() && !hasMultipleServers -> favTracks
                    savedPlaylistTracks.isNotEmpty() -> savedPlaylistTracks
                    lruFallbackTracks.isNotEmpty() -> lruFallbackTracks
                    warmFallbackTracks.isNotEmpty() -> warmFallbackTracks
                    !hasMultipleServers -> playHistoryFlow.value.map { it.toModel() }
                    else -> emptyList()
                }
                val initialTracks = rawInitialTracks.map { trk ->
                    val enriched = SmartShuffleEngine.enrichTrackWithHabit(trk, habitsMap[trk.ratingKey.ifBlank { trk.id }])
                    if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
                }

                // Guard against stale reload overwriting state after disconnect or server switch
                if (serverId in removedServerIds || (_activeAccount.value != null && _activeAccount.value?.id != serverId)) {
                    return@launch
                }

                // During live sync ticks, never shrink an already-loaded full track catalog down to the 400-row preview
                val preserveExistingTracks = isFromLiveSyncProgress &&
                    _searchQuery.value.isBlank() &&
                    _tracks.value.size > initialTracks.size
                val effectiveTracks = if (preserveExistingTracks) _tracks.value else initialTracks

                val effectiveTotalCount = if (_searchQuery.value.isBlank() && totalTracks > 0) {
                    maxOf(totalTracks, effectiveTracks.size)
                } else if (effectiveTracks.isNotEmpty()) {
                    effectiveTracks.size
                } else {
                    totalTracks
                }
                _indexedCount.value = effectiveTotalCount
                if (!_isIndexing.value || _estimatedTotalTracks.value < effectiveTotalCount) {
                    _estimatedTotalTracks.value = effectiveTotalCount
                }

                if (!preserveExistingTracks) {
                    if (initialTracks.isNotEmpty() || _searchQuery.value.isNotBlank() || serverId in removedServerIds) {
                        _tracks.value = initialTracks
                    }
                }
                if (_searchQuery.value.isBlank()) {
                    if (effectiveTracks.isNotEmpty()) {
                        updateBoundedWholeLibraryIndex(effectiveTracks, onlyIfLarger = isFromLiveSyncProgress)
                        playerManager.updateLibraryCatalog(_wholeLibraryIndex.value, forceReplace = !isFromLiveSyncProgress)
                    } else if (!isFromLiveSyncProgress && serverId in removedServerIds) {
                        _wholeLibraryIndex.value = emptyList()
                        playerManager.updateLibraryCatalog(emptyList(), forceReplace = true)
                    }
                }
                _hasMoreTracks.value = false

                // Load & publish full albums and artists via CursorWindow-safe paged queries immediately
                // (never blocked behind Sonic Mixes, playlists, or secondary enrichment)
                val albumsEntities = if (isFromLiveSyncProgress) {
                    runCatching {
                        dao.getAlbumsDelta(serverId, sectionsList, limit = 300, offset = 0)
                            .ifEmpty { dao.getAlbumsDeltaForServer(serverId, limit = 300, offset = 0) }
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedAlbumsDelta(limit = 300, offset = 0) }
                    }.getOrDefault(emptyList())
                } else {
                    loadAllCatalogAlbumEntities(
                        serverId = serverId,
                        sectionsList = sectionsList,
                        allowCrossServerFallback = !hasMultipleServers
                    )
                }
                val isSameAsWarmServer = initialWarmStartSnapshot?.server?.serverId == serverId
                val albumsList = albumsEntities.map { it.toModel() }.ifEmpty {
                    deriveAlbumsFromTracks(effectiveTracks)
                }
                if ((!isFromLiveSyncProgress || albumsList.size >= _albums.value.size) &&
                    (albumsList.isNotEmpty() || !isSameAsWarmServer || serverId in removedServerIds)
                ) {
                    _albums.value = albumsList
                }

                val artistsEntities = if (isFromLiveSyncProgress) {
                    runCatching {
                        dao.getArtistsDelta(serverId, sectionsList, limit = 250, offset = 0)
                            .ifEmpty { dao.getArtistsDeltaForServer(serverId, limit = 250, offset = 0) }
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedArtistsDelta(limit = 250, offset = 0) }
                    }.getOrDefault(emptyList())
                } else {
                    loadAllCatalogArtistEntities(
                        serverId = serverId,
                        sectionsList = sectionsList,
                        allowCrossServerFallback = !hasMultipleServers
                    )
                }
                val publishedAlbums = _albums.value
                val artistsList = artistsEntities.map { it.toModel() }.ifEmpty {
                    deriveArtistsFromTracksAndAlbums(effectiveTracks, publishedAlbums)
                }
                if ((!isFromLiveSyncProgress || artistsList.size >= _artists.value.size) &&
                    (artistsList.isNotEmpty() || !isSameAsWarmServer || serverId in removedServerIds)
                ) {
                    _artists.value = artistsList
                }

                // Recently added / recently played (scoped to active server)
                val recentAdded = dao.getRecentlyAddedTracks(serverId, sectionsList, 50)
                    .ifEmpty { dao.getRecentlyAddedTracksForServer(serverId, 50) }
                    .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllRecentlyAddedTracks(50) }
                    .map { it.toModel() }
                    .ifEmpty { effectiveTracks.take(30) }

                val serverRecentPlayed = dao.getRecentlyPlayedTracks(serverId, sectionsList, 50)
                    .ifEmpty { dao.getRecentlyPlayedTracksForServer(serverId, 50) }
                    .map { it.toModel() }

                val historyTracks = if (hasMultipleServers) {
                    val validServerKeys = effectiveTracks.mapTo(HashSet()) { it.ratingKey.ifBlank { it.id } }
                    playHistoryFlow.value.take(40).map { it.toModel() }.filter {
                        val k = it.ratingKey.ifBlank { it.id }
                        k in validServerKeys
                    }
                } else {
                    playHistoryFlow.value.take(40).map { it.toModel() }
                }
                val recentPlayed = buildCleanRecentlyPlayedList(
                    cachedRecent = cachedRecent,
                    serverRecentPlayed = serverRecentPlayed,
                    historyTracks = historyTracks
                )
                val effectiveRecentAdded = if (recentAdded.isEmpty() && isSameAsWarmServer && _recentlyAddedTracks.value.isNotEmpty()) {
                    _recentlyAddedTracks.value
                } else {
                    recentAdded
                }
                val effectiveRecentPlayed = if (recentPlayed.isEmpty() && isSameAsWarmServer && _recentlyPlayedTracks.value.isNotEmpty()) {
                    _recentlyPlayedTracks.value
                } else {
                    recentPlayed
                }
                _recentlyAddedTracks.value = effectiveRecentAdded
                _recentlyPlayedTracks.value = effectiveRecentPlayed

                val recentAlbums = offlineMetadataRepository.getCachedRecentlyAddedAlbums(
                    serverId = serverId,
                    sectionIds = sectionsList,
                    limit = 60
                ).ifEmpty {
                    publishedAlbums.sortedWith(
                        compareByDescending<Album> { it.addedAt }
                            .thenByDescending { it.year }
                    ).take(60)
                }
                val effectiveRecentAlbums = if (recentAlbums.isEmpty() && isSameAsWarmServer && _recentlyAddedAlbums.value.isNotEmpty()) {
                    _recentlyAddedAlbums.value
                } else {
                    recentAlbums
                }
                _recentlyAddedAlbums.value = effectiveRecentAlbums

                // Build & publish Sonic Mixes (with album fallback if tracks were empty)
                val immediateMixes = buildPlexampZuneMixes(
                    allTracks = effectiveTracks,
                    recentAdded = effectiveRecentAdded,
                    recentPlayed = effectiveRecentPlayed,
                    habitsMap = habitsMap,
                    favoriteTracks = if (hasMultipleServers) effectiveTracks.filter { it.isFavorite } else favTracks,
                    fallbackAlbums = effectiveRecentAlbums.ifEmpty { publishedAlbums }
                )
                _quickMixes.value = immediateMixes

                // Dynamic playlists (Favorites + Recent Crates + Offline Recently Played)
                val scopedFavTracks = if (hasMultipleServers) {
                    val validServerKeys = effectiveTracks.mapTo(HashSet()) { it.ratingKey.ifBlank { it.id } }
                    favTracks.filter { it.ratingKey.ifBlank { it.id } in validServerKeys }
                } else {
                    favTracks
                }
                val plList = mutableListOf<Playlist>()
                if (scopedFavTracks.isNotEmpty()) {
                    plList.add(
                        Playlist(
                            id = "pl-favorites",
                            title = "Favorite Tracks",
                            description = "${scopedFavTracks.size} loved songs from your Plex library",
                            trackCount = scopedFavTracks.size,
                            durationTotalMs = scopedFavTracks.sumOf { it.durationMs },
                            thumbUrl = scopedFavTracks.firstOrNull()?.thumbUrl.orEmpty(),
                            tracks = scopedFavTracks,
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
                val trackLookupByKey = effectiveTracks.associateBy { it.ratingKey.ifBlank { it.id } }
                playlistSyncController.refreshFromRoom(
                    serverId = serverId,
                    systemPlaylists = plList,
                    trackLookupByKey = trackLookupByKey
                )

                // Only run SQLite backfill if albums or artists tables were empty in Room
                if (!isFromLiveSyncProgress && !_isIndexing.value && (albumsEntities.isEmpty() || artistsEntities.isEmpty()) && serverTracksCount > 0) {
                    runCatching {
                        dao.backfillAlbumsFromTracks(serverId)
                        dao.backfillArtistsFromTracks(serverId)
                    }
                }

                // Keep the fast binary warm-start checkpoint synchronized whenever the full catalog loads
                if (!isFromLiveSyncProgress && effectiveTracks.isNotEmpty()) {
                    persistSmartWarmStartCheckpoint()
                }

                // If active server has never completed a full sync (0 tracks OR lastSyncedAt == 0L after an
                // interrupted initial seed), resume full library indexing automatically whenever online —
                // never trapping the user with only a handful of seeded tracks until midnight.
                if (!isFromLiveSyncProgress && _serverConfig.value.isConnected && _isNetworkAvailable.value && !_isIndexing.value) {
                    val lastSyncMs = _activeAccount.value?.lastSyncedAt ?: 0L
                    val needsInitialCompletion = (totalTracks == 0 || lastSyncMs == 0L)
                    if (needsInitialCompletion) {
                        if (_serverConfig.value.hasMusicLibraries && autoSyncedServerIds.add(serverId)) {
                            hasTriggeredInitialDeltaSync = true
                            rescanAndIndexActiveServer(clearPreviousIndex = false, deltaOnly = false)
                        }
                    } else if (
                        !hasTriggeredInitialDeltaSync &&
                        _activeAccount.value?.backgroundSyncEnabled == true &&
                        (System.currentTimeMillis() - lastSyncMs >= 30 * 60 * 1000L)
                    ) {
                        hasTriggeredInitialDeltaSync = true
                        triggerQuickDeltaSync()
                    }
                }

                if (_isNetworkAvailable.value && !isFromLiveSyncProgress && !hasTriggeredArtworkEnrich) {
                    hasTriggeredArtworkEnrich = true
                    enrichCatalogMissingArtworkInBackground()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e("ZuneViewModel", "reloadActiveServerDelta failed for server=$serverId", t)
            }
        }
    }

    /**
     * Reconciles saved Plex server credentials across SharedPreferences ([PlexServerStorage]) and
     * Room SQLite, self-healing transient Keystore decryption gaps, adopting orphaned cached library
     * rows, hydrating in-memory catalog flows immediately, and resuming any incomplete initial index.
     */
    private suspend fun restoreSavedServerAndHydrateIfNeeded(
        triggerSyncIfIncomplete: Boolean,
        reason: String
    ): PlexServerEntity? = withContext(Dispatchers.IO) {
        val onlineNow = checkCurrentNetworkAvailable(getApplication())
        _isNetworkAvailable.value = onlineNow

        val savedActive = serverStorage.getActiveServer()
        val roomActive = dao.getActiveServer()
        val allSaved = serverStorage.getAllServers().filterNot { it.id in removedServerIds }
        val allRoom = dao.getAllServers().filterNot { it.id in removedServerIds }

        val mergedById = LinkedHashMap<String, PlexServerEntity>()
        for (room in allRoom) {
            mergedById[room.id] = room
        }
        for (saved in allSaved) {
            val existingRoom = mergedById[saved.id]
            val merged = mergeServerEntities(saved, existingRoom)
            mergedById[merged.id] = merged
        }

        if (mergedById.isNotEmpty()) {
            val mergedList = mergedById.values.toList()
            _accounts.value = mergedList.map { it.toAccount() }
            mergedList.forEach { entity ->
                dao.upsertServer(entity)
                serverStorage.saveServer(entity)
            }
        }

        val preferredId = savedActive?.takeUnless { it.id in removedServerIds }?.id
            ?: roomActive?.takeUnless { it.id in removedServerIds }?.id
            ?: mergedById.values.firstOrNull { it.isActive }?.id
            ?: mergedById.keys.firstOrNull()

        var primaryServer = preferredId?.let { mergedById[it] }
        if (primaryServer == null) {
            // Attempt full Room recovery from the durable offline JSON backup before concluding no server exists
            offlineCacheBackupManager.restoreIfNeeded(dao, null)
            val restoredFromBackup = dao.getActiveServer()?.takeUnless { it.id in removedServerIds }
                ?: dao.getAllServers().firstOrNull { it.id !in removedServerIds }
            if (restoredFromBackup != null) {
                primaryServer = restoredFromBackup
            } else {
                applyOfflineCachedCatalog()
                return@withContext null
            }
        }

        // If AndroidKeyStore transiently returned a blank token during cold wake while raw credentials
        // exist on disk, retry decryption briefly before settling into offline cached mode.
        if (primaryServer.token.isBlank() && serverStorage.hasStoredCredentialsForServer(primaryServer.id)) {
            delay(75L)
            val retriedSaved = serverStorage.getAllServers().firstOrNull { it.id == primaryServer.id }
            val roomToken = dao.getServerById(primaryServer.id)?.token.orEmpty()
            val recoveredToken = retriedSaved?.token?.ifBlank { roomToken }.orEmpty()
            if (recoveredToken.isNotBlank()) {
                primaryServer = primaryServer.copy(token = recoveredToken)
                dao.upsertServer(primaryServer)
                serverStorage.saveServer(primaryServer)
            }
        }

        dao.setActiveServer(primaryServer.id)
        serverStorage.setActiveServerId(primaryServer.id)
        offlineCacheBackupManager.restoreIfNeeded(dao, primaryServer.id)
        dao.consolidateOrphanedLibraryToServer(primaryServer.id)

        var directTrackCount = dao.getTrackCountForServer(primaryServer.id)
        val totalIndexedCount = dao.getTotalIndexedTracksCount()
        val totalServerCount = dao.getAllServers().size
        if (directTrackCount == 0 && totalIndexedCount > 0 && totalServerCount <= 1) {
            dao.adoptAllIndexedLibraryToServer(primaryServer.id)
            directTrackCount = dao.getTrackCountForServer(primaryServer.id)
        }

        val refreshed = dao.getServerById(primaryServer.id) ?: primaryServer
        if (refreshed.serverUrl.isNotBlank() && refreshed.token.isNotBlank()) {
            OnlineArtworkClient.updateActivePlexCredentials(refreshed.serverUrl, refreshed.token)
        }
        val effectiveCount = if (directTrackCount > 0 || totalServerCount > 1) directTrackCount else totalIndexedCount
        val acc = refreshed.toAccount(effectiveCount)
        val refreshedConfig = refreshed.toConfig()
        _activeAccount.value = acc
        _serverConfig.value = refreshedConfig
        _availableMusicSections.value = acc.availableSections
        _connectionStatusMessage.value = when {
            !onlineNow -> "Offline cache ready • $effectiveCount songs (${refreshed.name})"
            !refreshedConfig.hasMusicLibraries -> buildNoMusicLibraryMessage(refreshed.name)
            refreshedConfig.isConnected -> "Connected to ${refreshed.name}"
            else -> "Offline cache ready • ${refreshed.name}"
        }
        lastObservedActiveServerId = refreshed.id
        lastObservedSections = acc.selectedSectionIds

        // IMMEDIATELY load cached tracks, albums, and artists into memory from Room SQLite
        // and await hydration completion before _isRestoringSession flips false.
        reloadActiveServerDelta(refreshed.id, acc.selectedSectionIds)
        withTimeoutOrNull(4_000L) { deltaLoadJob?.join() }
        flushPendingPlexRatings()
        if (onlineNow && refreshed.serverUrl.isNotBlank() && refreshed.token.isNotBlank()) {
            syncPlaylistsWithPlex(manualUserRequest = false)
        }

        if (triggerSyncIfIncomplete && onlineNow && refreshed.serverUrl.isNotBlank() && refreshed.token.isNotBlank()) {
            val isIndexIncomplete = effectiveCount == 0 || refreshed.lastSyncedAt == 0L
            if (isIndexIncomplete && refreshedConfig.hasMusicLibraries && activeSyncJob?.isActive != true) {
                if (autoSyncedServerIds.add(refreshed.id) || reason == "app_resume") {
                    rescanAndIndexActiveServer(
                        clearPreviousIndex = false,
                        deltaOnly = false,
                        forceFullScan = false,
                        manualUserRequest = false
                    )
                }
            } else if (
                effectiveCount > 0 &&
                refreshed.backgroundSyncEnabled &&
                activeSyncJob?.isActive != true &&
                (System.currentTimeMillis() - refreshed.lastSyncedAt >= 30 * 60 * 1000L)
            ) {
                triggerQuickDeltaSync(manualUserRequest = false)
            }
        }

        refreshed
    }

    /**
     * Standard Pull-to-Refresh action for any page:
     * Re-checks live connectivity, restores any dropped Plex session from persistent storage/Room,
     * validates and heals the Plex route, refreshes Local Device & Jellyfin libraries, reloads Room,
     * and forces a real Plex sync (completing the full library if an earlier scan was partial).
     */
    fun refreshPageContent(section: PivotSection? = null) {
        if (_isRefreshingPage.value) return
        _isRefreshingPage.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                playerManager.storageManager.refreshStorageVolumes()
                val onlineNow = checkCurrentNetworkAvailable(getApplication())
                _isNetworkAvailable.value = onlineNow

                // Trigger secondary sources (Local Device folders & Jellyfin accounts) if configured
                if (localMusicFolders.value.isNotEmpty()) {
                    rescanLocalMusicFolders()
                }
                if (onlineNow) {
                    jellyfinAccounts.value.forEach { jf ->
                        syncJellyfinAccount(jf.sourceId)
                    }
                }

                // Always attempt to restore saved Plex session if state was dropped or blank after backgrounding
                if (_activeAccount.value == null || !_serverConfig.value.isConnected || _activeAccount.value?.token.isNullOrBlank()) {
                    restoreSavedServerAndHydrateIfNeeded(
                        triggerSyncIfIncomplete = false,
                        reason = "pull_to_refresh"
                    )
                }

                val active = _activeAccount.value
                if (active == null) {
                    applyOfflineCachedCatalog()
                    _connectionStatusMessage.value = "No Plex Media Server connected"
                    return@launch
                }

                // Stay in explicit Offline Mode on pull-to-refresh; only refresh local offline cache state
                if (_manualOfflineBrowse.value) {
                    playerManager.refreshQueueBufferStates()
                    _connectionStatusMessage.value = "Offline mode — ${offlineReadyTracks.value.size} offline-ready songs"
                    return@launch
                }

                // Immediately refresh in-memory catalog from Room SQLite and wait for it to finish
                reloadActiveServerDelta(
                    serverId = active.id,
                    selectedSectionIds = active.selectedSectionIds,
                    isFromLiveSyncProgress = false
                )
                withTimeoutOrNull(3_000L) { deltaLoadJob?.join() }

                if (!onlineNow) {
                    _connectionStatusMessage.value = "Offline — showing cached library from ${active.name}"
                    return@launch
                }

                if (active.serverUrl.isBlank() || active.token.isBlank()) {
                    if (serverStorage.hasStoredCredentialsForServer(active.id)) {
                        restoreSavedServerAndHydrateIfNeeded(
                            triggerSyncIfIncomplete = false,
                            reason = "pull_to_refresh_keystore_retry"
                        )
                    }
                    val postRetry = _activeAccount.value ?: active
                    if (postRetry.serverUrl.isBlank() || postRetry.token.isBlank()) {
                        _connectionStatusMessage.value = "Offline cache ready • ${postRetry.name.ifBlank { "cached library" }}"
                        return@launch
                    }
                }

                // Heal/validate server route (e.g., Wi-Fi <-> Cellular switch) before syncing
                _connectionStatusMessage.value = "Refreshing ${active.name}..."
                withTimeoutOrNull(6_000L) {
                    validateAndWarmServerConnection(reason = "pull_to_refresh", forceDiscovery = false)
                }

                val refreshedActive = _activeAccount.value ?: active
                val dbServer = dao.getServerById(refreshedActive.id)
                val roomTrackCount = dao.getTrackCountForServer(refreshedActive.id)
                val effectiveLastSynced = dbServer?.lastSyncedAt ?: refreshedActive.lastSyncedAt
                val estimatedTotal = _estimatedTotalTracks.value
                val needsFullCompletion = roomTrackCount == 0 ||
                    effectiveLastSynced == 0L ||
                    (estimatedTotal > 0 && roomTrackCount < (estimatedTotal * 95) / 100)

                if (section == PivotSection.PLAYLISTS) {
                    syncPlaylistsWithPlex(manualUserRequest = true)
                    delay(450L)
                } else {
                    if (activeSyncJob?.isActive != true) {
                        _isIndexing.value = false
                        rescanAndIndexActiveServer(
                            clearPreviousIndex = false,
                            deltaOnly = !needsFullCompletion,
                            forceFullScan = needsFullCompletion,
                            manualUserRequest = true
                        )
                    }
                    // Wait briefly so fast delta syncs finish right inside the pull-to-refresh gesture,
                    // while multi-thousand track full scans smoothly hand off to the live indexing indicator.
                    withTimeoutOrNull(4_500L) {
                        activeSyncJob?.join()
                    }
                }

                if (section == PivotSection.MUSIC) {
                    refreshSmartPlaylists(forceRefresh = true)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("ZuneViewModel", "Pull-to-refresh failed", t)
                _connectionStatusMessage.value = "Refresh failed: ${t.localizedMessage ?: "Network error"}"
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
            val hasMultipleServers = dao.getAllServers().size > 1
            val nextBatchEntities = if (active != null) {
                val sectionsList = active.selectedSectionIds.toList().ifEmpty {
                    active.availableSections.map { it.first }.ifEmpty { listOf("1") }
                }
                dao.getTracksDelta(active.id, sectionsList, limit = DELTA_PAGE_SIZE, offset = currentOffset)
                    .ifEmpty { dao.getTracksDeltaForServer(active.id, limit = DELTA_PAGE_SIZE, offset = currentOffset) }
                    .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedTracksDelta(limit = DELTA_PAGE_SIZE, offset = currentOffset) }
            } else if (hasMultipleServers) {
                emptyList()
            } else {
                dao.getAllIndexedTracksDelta(limit = DELTA_PAGE_SIZE, offset = currentOffset)
            }
            val nextBatch = nextBatchEntities.map { it.toModel() }

            if (nextBatch.isNotEmpty()) {
                _tracks.update { (it + nextBatch).distinctBy { trk -> trk.ratingKey.ifBlank { trk.id } } }
                updateBoundedWholeLibraryIndex(_wholeLibraryIndex.value + nextBatch)
                val total = if (active != null) {
                    val sectionsList = active.selectedSectionIds.toList().ifEmpty {
                        active.availableSections.map { it.first }.ifEmpty { listOf("1") }
                    }
                    dao.getTrackCountForSections(active.id, sectionsList)
                        .coerceAtLeast(dao.getTrackCountForServer(active.id))
                        .let { scoped -> if (hasMultipleServers) scoped else scoped.coerceAtLeast(dao.getTotalIndexedTracksCount()) }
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

    private suspend fun <T> readPagedSafely(
        initialPageSize: Int,
        fallbackPageSize: Int = 50,
        maxItems: Int = CATALOG_ENTITY_LIMIT,
        keySelector: (T) -> String,
        startOffset: Int = 0,
        fetchPage: suspend (limit: Int, offset: Int) -> List<T>
    ): List<T> {
        val result = ArrayList<T>(initialPageSize.coerceAtMost(256))
        val seen = HashSet<String>()
        var pageSize = initialPageSize.coerceAtLeast(1)
        var offset = startOffset
        while (offset < maxItems) {
            val batch = try {
                fetchPage(pageSize, offset)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (pageSize > fallbackPageSize) {
                    Log.w("ZuneViewModel", "SQLite page read failed at offset=$offset size=$pageSize, retrying with $fallbackPageSize", t)
                    pageSize = fallbackPageSize
                    continue
                } else if (pageSize > 1) {
                    Log.w("ZuneViewModel", "SQLite fallback page read failed at offset=$offset size=$pageSize, retrying row-by-row", t)
                    pageSize = 1
                    continue
                } else {
                    Log.e("ZuneViewModel", "Skipping oversized SQLite row at offset=$offset", t)
                    offset += 1
                    continue
                }
            }
            if (batch.isEmpty()) break
            for (item in batch) {
                if (seen.add(keySelector(item))) {
                    result.add(item)
                }
            }
            if (batch.size < pageSize) break
            offset += batch.size
        }
        return result
    }

    private suspend fun searchIndexedTracksSafely(
        serverId: String,
        sectionsList: List<String>,
        query: String,
        allowCrossServerFallback: Boolean
    ): List<com.example.data.local.IndexedTrackEntity> {
        val pageSizes = intArrayOf(SEARCH_RESULT_LIMIT, 400, 120)
        for (limit in pageSizes) {
            try {
                if (serverId.isNotBlank() && sectionsList.isNotEmpty()) {
                    val bySection = dao.searchTracksDelta(serverId, sectionsList, query, limit)
                    if (bySection.isNotEmpty()) return bySection
                }
                if (serverId.isNotBlank()) {
                    val byServer = dao.searchTracksDeltaForServer(serverId, query, limit)
                    if (byServer.isNotEmpty()) return byServer
                }
                if (allowCrossServerFallback) {
                    return dao.searchAllIndexedTracksDelta(query, limit)
                }
                return emptyList()
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("ZuneViewModel", "Search query failed at limit=$limit, retrying smaller window", t)
            }
        }
        return emptyList()
    }

    private suspend fun loadAllCatalogTrackEntities(
        serverId: String,
        sectionsList: List<String>,
        sectionTracksCount: Int,
        serverTracksCount: Int,
        allowCrossServerFallback: Boolean = true
    ): List<com.example.data.local.IndexedTrackEntity> {
        val pageSize = 400
        val useSectionScope = serverId.isNotBlank() && sectionsList.isNotEmpty() && sectionTracksCount > 0 && sectionTracksCount >= serverTracksCount
        val useServerScope = serverId.isNotBlank() && (serverTracksCount > 0 || !allowCrossServerFallback)

        val accumulated = ArrayList<com.example.data.local.IndexedTrackEntity>(
            readPagedSafely(
                initialPageSize = pageSize,
                fallbackPageSize = 50,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                when {
                    useSectionScope -> dao.getTracksDelta(serverId, sectionsList, limit = limit, offset = offset)
                    useServerScope -> dao.getTracksDeltaForServer(serverId, limit = limit, offset = offset)
                    else -> dao.getAllIndexedTracksDelta(limit = limit, offset = offset)
                }
            }
        )
        val seenKeys = accumulated.mapTo(HashSet(accumulated.size)) { it.ratingKey }

        // If section-scoped query unexpectedly returned fewer rows than serverTracksCount, top up from server scope
        if (serverId.isNotBlank() && accumulated.size < serverTracksCount) {
            val serverEntities = readPagedSafely(
                initialPageSize = pageSize,
                fallbackPageSize = 50,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getTracksDeltaForServer(serverId, limit = limit, offset = offset)
            }
            for (entity in serverEntities) {
                if (seenKeys.add(entity.ratingKey)) {
                    accumulated.add(entity)
                }
            }
        }

        // Only fall back to all indexed tracks when allowed (single-server/offline mode)
        if (accumulated.isEmpty() && allowCrossServerFallback) {
            val allEntities = readPagedSafely(
                initialPageSize = pageSize,
                fallbackPageSize = 50,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getAllIndexedTracksDelta(limit = limit, offset = offset)
            }
            for (entity in allEntities) {
                if (seenKeys.add(entity.ratingKey)) {
                    accumulated.add(entity)
                }
            }
        }

        return accumulated
    }

    private suspend fun loadAllCatalogAlbumEntities(
        serverId: String,
        sectionsList: List<String>,
        allowCrossServerFallback: Boolean = true
    ): List<com.example.data.local.IndexedAlbumEntity> {
        if (serverId.isNotBlank() && sectionsList.isNotEmpty()) {
            val bySection = readPagedSafely(
                initialPageSize = 350,
                fallbackPageSize = 50,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getAlbumsDelta(serverId, sectionsList, limit = limit, offset = offset)
            }
            if (bySection.isNotEmpty()) return bySection
        }
        if (serverId.isNotBlank()) {
            val byServer = readPagedSafely(
                initialPageSize = 350,
                fallbackPageSize = 50,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getAlbumsDeltaForServer(serverId, limit = limit, offset = offset)
            }
            if (byServer.isNotEmpty()) return byServer
        }
        if (allowCrossServerFallback) {
            return readPagedSafely(
                initialPageSize = 350,
                fallbackPageSize = 50,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getAllIndexedAlbumsDelta(limit = limit, offset = offset)
            }
        }
        return emptyList()
    }

    private suspend fun loadAllCatalogArtistEntities(
        serverId: String,
        sectionsList: List<String>,
        allowCrossServerFallback: Boolean = true
    ): List<com.example.data.local.IndexedArtistEntity> {
        if (serverId.isNotBlank() && sectionsList.isNotEmpty()) {
            val bySection = readPagedSafely(
                initialPageSize = 250,
                fallbackPageSize = 40,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getArtistsDelta(serverId, sectionsList, limit = limit, offset = offset)
            }
            if (bySection.isNotEmpty()) return bySection
        }
        if (serverId.isNotBlank()) {
            val byServer = readPagedSafely(
                initialPageSize = 250,
                fallbackPageSize = 40,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getArtistsDeltaForServer(serverId, limit = limit, offset = offset)
            }
            if (byServer.isNotEmpty()) return byServer
        }
        if (allowCrossServerFallback) {
            return readPagedSafely(
                initialPageSize = 250,
                fallbackPageSize = 40,
                maxItems = CATALOG_ENTITY_LIMIT,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                dao.getAllIndexedArtistsDelta(limit = limit, offset = offset)
            }
        }
        return emptyList()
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
     * Executes whole-library Song search across Room SQLite (instant results) AND live Plex Media Server
     * (`/hubs/search` + section `title=` query) so every song in the library is searchable even when
     * full Room indexing has not finished yet.
     */
    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        songSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _remoteSearchedTracks.value = emptyList()
            _isSearchingRemoteLibrary.value = false
        }
        val active = _activeAccount.value
        songSearchJob = viewModelScope.launch(Dispatchers.IO) {
            val favoriteKeys = dao.getFavoriteRatingKeys().toHashSet()
            val habitsMap = offlineMetadataRepository.getListeningHabitsMap()
            val hasMultipleServers = dao.getAllServers().size > 1

            fun enrichTrackList(raw: List<Track>): List<Track> = raw.map { trk ->
                val enriched = SmartShuffleEngine.enrichTrackWithHabit(trk, habitsMap[trk.ratingKey.ifBlank { trk.id }])
                if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
            }

            if (active == null || isOfflineBrowseMode.value) {
                val cached = if (active != null) {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracksForServer(active.id, 150)
                } else {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                }
                val rawMatches = if (trimmed.isEmpty()) {
                    val presynced = if (active != null) {
                        loadAllCatalogTrackEntities(
                            serverId = active.id,
                            sectionsList = active.selectedSectionIds.toList(),
                            sectionTracksCount = 0,
                            serverTracksCount = dao.getTrackCountForServer(active.id),
                            allowCrossServerFallback = !hasMultipleServers
                        ).map { it.toModel() }
                    } else if (hasMultipleServers) {
                        emptyList()
                    } else {
                        loadAllCatalogTrackEntities(
                            serverId = "",
                            sectionsList = emptyList(),
                            sectionTracksCount = 0,
                            serverTracksCount = 0,
                            allowCrossServerFallback = true
                        ).map { it.toModel() }
                    }
                    (presynced + cached).distinctBy { it.ratingKey.ifBlank { it.id } }
                } else {
                    val indexedMatches = searchIndexedTracksSafely(
                        serverId = active?.id.orEmpty(),
                        sectionsList = emptyList(),
                        query = trimmed,
                        allowCrossServerFallback = !hasMultipleServers
                    ).map { it.toModel() }
                    val cachedMatches = cached.filter {
                        it.title.contains(trimmed, ignoreCase = true) ||
                            it.artist.contains(trimmed, ignoreCase = true) ||
                            it.album.contains(trimmed, ignoreCase = true) ||
                            it.genre.contains(trimmed, ignoreCase = true)
                    }
                    (indexedMatches + cachedMatches).distinctBy { it.ratingKey.ifBlank { it.id } }
                }
                val enrichedMatches = enrichTrackList(rawMatches)
                _tracks.value = enrichedMatches
                if (trimmed.isEmpty() && enrichedMatches.isNotEmpty()) {
                    updateBoundedWholeLibraryIndex(enrichedMatches)
                }
                _hasMoreTracks.value = false
                return@launch
            }

            val sectionsList = active.selectedSectionIds.toList().ifEmpty {
                active.availableSections.map { it.first }.ifEmpty { listOf("1") }
            }
            if (trimmed.isEmpty()) {
                val sectionTracksCount = dao.getTrackCountForSections(active.id, sectionsList)
                val serverTracksCount = dao.getTrackCountForServer(active.id)
                val resetBatch = loadAllCatalogTrackEntities(
                    serverId = active.id,
                    sectionsList = sectionsList,
                    sectionTracksCount = sectionTracksCount,
                    serverTracksCount = serverTracksCount,
                    allowCrossServerFallback = !hasMultipleServers
                )
                val models = resetBatch.map { it.toModel() }.ifEmpty {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracksForServer(active.id, 150)
                }
                val enrichedModels = enrichTrackList(models)
                _tracks.value = enrichedModels
                if (enrichedModels.isNotEmpty()) {
                    updateBoundedWholeLibraryIndex(enrichedModels)
                    _indexedCount.value = enrichedModels.size
                }
                _hasMoreTracks.value = false
            } else {
                // Phase 1: Instant local Room SQLite matches
                val localResults = searchIndexedTracksSafely(
                    serverId = active.id,
                    sectionsList = sectionsList,
                    query = trimmed,
                    allowCrossServerFallback = !hasMultipleServers
                ).map { it.toModel() }
                val enrichedLocal = enrichTrackList(localResults)
                _tracks.value = enrichedLocal
                _remoteSearchedTracks.value = emptyList()
                _hasMoreTracks.value = false

                // Phase 2: Live whole-library Plex Media Server search so unindexed songs are always findable
                if (trimmed.length >= 2 && _isNetworkAvailable.value && active.serverUrl.isNotBlank() && active.token.isNotBlank()) {
                    delay(200L)
                    if (_searchQuery.value.trim() != trimmed) return@launch
                    _isSearchingRemoteLibrary.value = true
                    try {
                        val sectionIdForQuery = sectionsList.firstOrNull().orEmpty()
                        val serverResult = withTimeoutOrNull(4_000L) {
                            plexClient.searchTracksOnServer(
                                serverUrl = active.serverUrl,
                                token = active.token,
                                sectionId = sectionIdForQuery,
                                query = trimmed,
                                start = 0,
                                pageSize = 100
                            )
                        }
                        val remoteTracks = serverResult?.items.orEmpty()
                        if (remoteTracks.isNotEmpty() && _searchQuery.value.trim() == trimmed) {
                            val enrichedRemote = enrichTrackList(remoteTracks)
                            val targetSection = sectionIdForQuery.ifBlank { "1" }
                            runCatching {
                                dao.upsertIndexedTracks(enrichedRemote.map { it.toIndexedEntity(active.id, targetSection) })
                            }
                            _remoteSearchedTracks.value = enrichedRemote
                            _tracks.value = (enrichedLocal + enrichedRemote)
                                .distinctBy { it.ratingKey.ifBlank { it.id } }
                        }
                    } finally {
                        if (_searchQuery.value.trim() == trimmed) {
                            _isSearchingRemoteLibrary.value = false
                        }
                    }
                }
            }
        }
    }

    /**
     * Whole-library Album search combining instant Room SQLite queries with live Plex Media Server
     * `/hubs/search` + section `type=9` matching, upserting discovered albums into Room so tapping
     * any album opens its full tracklist immediately.
     */
    fun setAlbumSearchQuery(query: String) {
        _albumSearchQuery.value = query
        albumSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _remoteSearchedAlbums.value = emptyList()
            _isSearchingRemoteLibrary.value = false
            return
        }
        val active = _activeAccount.value
        albumSearchJob = viewModelScope.launch(Dispatchers.IO) {
            val localMatches = runCatching {
                if (active != null) {
                    dao.searchAlbumsForServer(active.id, trimmed, limit = 150)
                        .ifEmpty { dao.searchAllSourcesAlbums(trimmed, limit = 150) }
                } else {
                    dao.searchAllSourcesAlbums(trimmed, limit = 150)
                }.map { it.toModel() }
            }.getOrDefault(emptyList())

            if (_albumSearchQuery.value.trim() != trimmed) return@launch
            _remoteSearchedAlbums.value = localMatches

            if (trimmed.length >= 2 && active != null && !isOfflineBrowseMode.value &&
                _isNetworkAvailable.value && active.serverUrl.isNotBlank() && active.token.isNotBlank()
            ) {
                delay(200L)
                if (_albumSearchQuery.value.trim() != trimmed) return@launch
                _isSearchingRemoteLibrary.value = true
                try {
                    val primarySection = active.selectedSectionIds.firstOrNull()
                        ?: active.availableSections.firstOrNull()?.first
                        ?: ""
                    val serverAlbums = withTimeoutOrNull(4_000L) {
                        plexClient.searchAlbumsOnServer(
                            serverUrl = active.serverUrl,
                            token = active.token,
                            sectionId = primarySection,
                            query = trimmed,
                            limit = 80
                        )
                    }.orEmpty()
                    if (serverAlbums.isNotEmpty() && _albumSearchQuery.value.trim() == trimmed) {
                        val targetSection = primarySection.ifBlank { "1" }
                        runCatching {
                            dao.upsertIndexedAlbums(serverAlbums.map { it.toIndexedEntity(active.id, targetSection) })
                        }
                        _remoteSearchedAlbums.value = (localMatches + serverAlbums)
                            .distinctBy { it.ratingKey.ifBlank { it.id } }
                    }
                } finally {
                    if (_albumSearchQuery.value.trim() == trimmed) {
                        _isSearchingRemoteLibrary.value = false
                    }
                }
            }
        }
    }

    /**
     * Whole-library Artist search combining instant Room SQLite queries with live Plex Media Server
     * `/hubs/search` + section `type=8` matching, upserting discovered artists into Room so tapping
     * any artist opens their discography immediately.
     */
    fun setArtistSearchQuery(query: String) {
        _artistSearchQuery.value = query
        artistSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _remoteSearchedArtists.value = emptyList()
            _isSearchingRemoteLibrary.value = false
            return
        }
        val active = _activeAccount.value
        artistSearchJob = viewModelScope.launch(Dispatchers.IO) {
            val localMatches = runCatching {
                if (active != null) {
                    dao.searchArtistsForServer(active.id, trimmed, limit = 150)
                        .ifEmpty { dao.searchAllSourcesArtists(trimmed, limit = 150) }
                } else {
                    dao.searchAllSourcesArtists(trimmed, limit = 150)
                }.map { it.toModel() }
            }.getOrDefault(emptyList())

            if (_artistSearchQuery.value.trim() != trimmed) return@launch
            _remoteSearchedArtists.value = localMatches

            if (trimmed.length >= 2 && active != null && !isOfflineBrowseMode.value &&
                _isNetworkAvailable.value && active.serverUrl.isNotBlank() && active.token.isNotBlank()
            ) {
                delay(200L)
                if (_artistSearchQuery.value.trim() != trimmed) return@launch
                _isSearchingRemoteLibrary.value = true
                try {
                    val primarySection = active.selectedSectionIds.firstOrNull()
                        ?: active.availableSections.firstOrNull()?.first
                        ?: ""
                    val serverArtists = withTimeoutOrNull(4_000L) {
                        plexClient.searchArtistsOnServer(
                            serverUrl = active.serverUrl,
                            token = active.token,
                            sectionId = primarySection,
                            query = trimmed,
                            limit = 80
                        )
                    }.orEmpty()
                    if (serverArtists.isNotEmpty() && _artistSearchQuery.value.trim() == trimmed) {
                        val targetSection = primarySection.ifBlank { "1" }
                        runCatching {
                            dao.upsertIndexedArtists(serverArtists.map { it.toIndexedEntity(active.id, targetSection) })
                        }
                        _remoteSearchedArtists.value = (localMatches + serverArtists)
                            .distinctBy { it.ratingKey.ifBlank { it.id } }
                    }
                } finally {
                    if (_artistSearchQuery.value.trim() == trimmed) {
                        _isSearchingRemoteLibrary.value = false
                    }
                }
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
            deltaLoadJob?.cancel()
            clearActiveLibraryUiState(clearPlaybackSession = false)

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
                lastObservedActiveServerId = srv.id
                lastObservedSections = acc.selectedSectionIds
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
                } else if (srvTrackCount > 0 && srv.backgroundSyncEnabled && _isNetworkAvailable.value && PlexSyncScheduler.isWithinNightSyncWindow()) {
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
     * Removes/disconnects a Plex server account permanently from App Data, Room SQLite, disk LRU
     * caches, audio smart cache, offline downloads, artwork cache, rating queue, and backup snapshot.
     * Purges only the records associated with this specific serverId, leaving all other
     * connected servers' cached libraries and playback intact.
     */
    fun removeAccount(serverId: String) {
        removedServerIds.add(serverId)
        snapshotSaveJob?.cancel()
        snapshotSaveJob = null

        val wasActive = _activeAccount.value?.id == serverId || _serverConfig.value.serverId == serverId
        val allStoredServers = serverStorage.getAllServers()
        val removedServerUrls = buildList {
            if (_activeAccount.value?.id == serverId) {
                _activeAccount.value?.serverUrl?.takeIf { it.isNotBlank() }?.let(::add)
            }
            if (_serverConfig.value.serverId == serverId) {
                _serverConfig.value.serverUrl.takeIf { it.isNotBlank() }?.let(::add)
            }
            allStoredServers.firstOrNull { it.id == serverId }?.serverUrl?.takeIf { it.isNotBlank() }?.let(::add)
            addAll(serverStorage.getCandidateUrls(serverId))
        }.distinct()
        val remainingServerUrls = buildList {
            allStoredServers.filter { it.id != serverId }.forEach { srv ->
                if (srv.serverUrl.isNotBlank()) add(srv.serverUrl)
                addAll(serverStorage.getCandidateUrls(srv.id))
            }
            _accounts.value.filter { it.id != serverId }.forEach { acc ->
                if (acc.serverUrl.isNotBlank()) add(acc.serverUrl)
            }
        }.distinct()

        removingServerIds.update { it + serverId }
        _accounts.update { it.filterNot { acc -> acc.id == serverId } }
        if (wasActive) {
            syncRunCounter.incrementAndGet()
            activeSyncJob?.cancel()
            deltaLoadJob?.cancel()
            artworkEnrichJob?.cancel()
            lyricsPrefetchJob?.cancel()
            routeHealJob?.cancel()
            sonicProbeJob?.cancel()
            _isIndexing.value = false
            _isConnecting.value = false
            _activeAccount.value = null
            _serverConfig.value = PlexServerConfig()
            _availableMusicSections.value = emptyList()
            lastObservedActiveServerId = null
            lastObservedSections = emptySet()
            clearActiveLibraryUiState(clearPlaybackSession = true)
            playlistSyncController.clearInMemoryPlaylists()
            PlexSyncScheduler.cancelAllSyncWork(getApplication())
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                autoSyncedServerIds.remove(serverId)
                serverStorage.removeServer(serverId)
                playerManager.cancelPendingCatalogCacheWrites()

                val allRemovedUrls = (removedServerUrls + listOfNotNull(dao.getServerById(serverId)?.serverUrl)).distinct()
                val allRemainingUrls = (remainingServerUrls + dao.getAllServers().filter { it.id != serverId }.map { it.serverUrl }).distinct()
                val purgeResult = musicLibraryRepository.deleteServerAndPurgeCache(
                    serverId = serverId,
                    removedServerUrls = allRemovedUrls,
                    remainingServerUrls = allRemainingUrls
                )
                plexRatingController.clearPendingRatingsForServer(serverId)

                if (purgeResult.noServersRemaining) {
                    playerManager.audioCacheManager.cancelAllPrefetchesExcept("")
                    playerManager.audioCacheManager.cancelLiveStreamsForOtherTracks("")
                    playerManager.storageManager.clearSmartCacheNow()
                    playerManager.storageManager.clearAllDownloadsNow()
                    OnlineArtworkClient.clearAllServerCaches()
                    playlistStorage.clearAll()
                    offlineCacheBackupManager.clearSnapshot()
                    smartWarmStartCache.clearSnapshot()
                    libraryCacheManager.clearAll()
                } else {
                    for (key in purgeResult.exclusiveRemovedTrackKeys) {
                        playerManager.audioCacheManager.cancelPrefetch(key)
                        playerManager.audioCacheManager.cancelLiveStreamsForTrack(key)
                        playerManager.audioCacheManager.evictSmartCacheFile(key, evictSurvivalToo = true)
                    }
                    playerManager.storageManager.removeDownloadsBatch(
                        ratingKeys = purgeResult.exclusiveRemovedTrackKeys,
                        urlOriginsToPurge = purgeResult.exclusiveRemovedOrigins,
                        keepOrigins = purgeResult.remainingOrigins
                    )
                    OnlineArtworkClient.evictCachedEntriesForServerOrigins(purgeResult.exclusiveRemovedOrigins)
                    playlistStorage.removePlaylistsForServer(
                        serverId = serverId,
                        exclusiveRemovedTrackKeys = purgeResult.exclusiveRemovedTrackKeys,
                        removedOrigins = purgeResult.exclusiveRemovedOrigins
                    )
                    libraryCacheManager.removeTrackMetadataBatch(
                        ratingKeys = purgeResult.exclusiveRemovedTrackKeys,
                        urlOriginsToPurge = purgeResult.exclusiveRemovedOrigins
                    )
                    offlineCacheBackupManager.saveSnapshot(dao, allowEmptyOverwrite = true)
                    if (!wasActive) {
                        playerManager.pruneTracksForRemovedServer(
                            removedTrackKeys = purgeResult.exclusiveRemovedTrackKeys,
                            removedOrigins = purgeResult.exclusiveRemovedOrigins,
                            remainingOrigins = purgeResult.remainingOrigins
                        )
                    }
                }

                val remainingEntities = dao.getAllServers().filterNot { it.id in removedServerIds }
                _accounts.value = remainingEntities.map { srv ->
                    srv.toAccount(dao.getTrackCountForServer(srv.id))
                }

                if (wasActive) {
                    val nextServer = dao.getActiveServer()?.takeUnless { it.id in removedServerIds }
                        ?: remainingEntities.firstOrNull()
                        ?: serverStorage.getActiveServer()?.takeUnless { it.id in removedServerIds }
                    playlistSyncController.onServerRemoved(serverId, nextServer?.id.orEmpty())
                    if (nextServer != null) {
                        switchActiveAccount(nextServer.id)
                    } else {
                        _activeAccount.value = null
                        _serverConfig.value = PlexServerConfig()
                        _availableMusicSections.value = emptyList()
                        _accounts.value = emptyList()
                        lastObservedActiveServerId = null
                        lastObservedSections = emptySet()
                        OnlineArtworkClient.clearActivePlexCredentials()
                        playerManager.updateActiveServer("", "", emptyList())
                        clearActiveLibraryUiState(clearPlaybackSession = true)
                        playlistSyncController.clearInMemoryPlaylists()
                        _manualOfflineBrowse.value = false
                        _connectionStatusMessage.value = "Disconnected from Plex server"
                    }
                } else {
                    val currentActive = _activeAccount.value
                    if (currentActive != null) {
                        reloadActiveServerDelta(currentActive.id, currentActive.selectedSectionIds)
                    } else {
                        playlistSyncController.onServerRemoved(serverId, "")
                    }
                    _connectionStatusMessage.value = "Removed server account"
                }
            } finally {
                removingServerIds.update { it - serverId }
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
            removedServerIds.remove(serverId)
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
        val runId = syncRunCounter.incrementAndGet()
        lastSyncStartedAtMs = System.currentTimeMillis()
        _isIndexing.value = true

        activeSyncJob?.cancel()
        activeSyncJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val activeEntity = dao.getActiveServer()
                    ?: serverStorage.getActiveServer()
                    ?: dao.getAllServers().firstOrNull()

                if (activeEntity == null) {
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
                    enrichArtworkInline = false,
                    onProgress = onProgress@{ prog ->
                        if (syncRunCounter.get() != runId) return@onProgress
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
                            if (syncRunCounter.get() != runId || prog.serverId in removedServerIds) return@onProgress
                            val updatedServer = dao.getServerById(prog.serverId) ?: return@onProgress
                            val updatedAcc = updatedServer.toAccount(prog.indexedCount)
                            _activeAccount.value = updatedAcc
                            _serverConfig.value = updatedServer.toConfig()
                            _availableMusicSections.value = updatedAcc.availableSections
                            if (deltaLoadJob?.isActive != true) {
                                reloadActiveServerDelta(
                                    serverId = updatedServer.id,
                                    selectedSectionIds = updatedAcc.selectedSectionIds,
                                    isFromLiveSyncProgress = true
                                )
                            }
                        }
                    }
                )

                if (syncRunCounter.get() != runId || activeEntity.id in removedServerIds) return@launch
                val refreshedEntity = dao.getServerById(activeEntity.id) ?: return@launch

                // Only enqueue WorkManager retry if server is still connected and background sync is enabled
                if (!outcome.success && !outcome.skipped && refreshedEntity.backgroundSyncEnabled) {
                    PlexSyncScheduler.enqueueImmediateSync(
                        context = getApplication(),
                        serverId = activeEntity.id,
                        serverUrl = refreshedEntity.serverUrl,
                        token = refreshedEntity.token,
                        sections = sectionsStr,
                        clearPreviousIndex = false,
                        deltaOnly = deltaOnly
                    )
                }

                if (syncRunCounter.get() != runId || activeEntity.id in removedServerIds) return@launch
                _isIndexing.value = false
                _indexedCount.value = outcome.indexedCount
                _estimatedTotalTracks.value = outcome.estimatedTotal.coerceAtLeast(outcome.indexedCount)
                if (outcome.statusMessage.isNotBlank()) {
                    _connectionStatusMessage.value = outcome.statusMessage
                }

                // Refresh active account state and reload full catalog from Room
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
                if (_isNetworkAvailable.value) {
                    enrichCatalogMissingArtworkInBackground()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (syncRunCounter.get() == runId) {
                    _connectionStatusMessage.value = "Sync failed: ${e.localizedMessage ?: "Unexpected error"}"
                }
            } finally {
                if (syncRunCounter.get() == runId) {
                    _isIndexing.value = false
                }
            }
        }
    }

    fun toggleBackgroundSync(enabled: Boolean) {
        val active = _activeAccount.value ?: return
        _activeAccount.value = active.copy(backgroundSyncEnabled = enabled)
        if (_serverConfig.value.serverId == active.id) {
            _serverConfig.value = _serverConfig.value.copy(backgroundSyncEnabled = enabled)
        }
        _accounts.update { list ->
            list.map { if (it.id == active.id) it.copy(backgroundSyncEnabled = enabled) else it }
        }
        viewModelScope.launch(Dispatchers.IO) {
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
                                if (deltaLoadJob?.isActive != true) {
                                    reloadActiveServerDelta(acc.id, acc.selectedSectionIds, isFromLiveSyncProgress = true)
                                }
                            }
                        }
                    } else if (activeSyncJob?.isActive != true) {
                        _isIndexing.value = false
                        val succeededWork = workInfos
                            .filter { it.state == WorkInfo.State.SUCCEEDED }
                            .maxByOrNull { it.outputData.getLong(PlexLibrarySyncWorker.KEY_COMPLETED_AT, 0L) }
                        val failedWork = workInfos.firstOrNull { it.state == WorkInfo.State.FAILED }

                        if (succeededWork != null) {
                            val completedAt = succeededWork.outputData.getLong(PlexLibrarySyncWorker.KEY_COMPLETED_AT, 0L)
                            val minRelevantAt = maxOf(lastSyncStartedAtMs, viewModelCreatedAtMs)
                            val isFreshCompletion = completedAt > 0L && completedAt >= minRelevantAt
                            val needsColdFallback = _tracks.value.isEmpty() && _albums.value.isEmpty() && deltaLoadJob?.isActive != true
                            if (isFreshCompletion || needsColdFallback) {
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
            removedServerIds.remove(serverId)
            withContext(Dispatchers.IO) {
                if (becomeActive) {
                    dao.deactivateAllServers()
                }
                serverStorage.saveServer(entity)
                serverStorage.saveCandidateUrls(entity.id, server.candidateUris)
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
        if (!_isNowPlayingExpanded.value && _nowPlayingMode.value == com.example.ui.screens.ZuneNowPlayingMode.VIDEO) {
            _nowPlayingMode.value = com.example.ui.screens.ZuneNowPlayingMode.BACKDROP
        }
        val rawQueue = if (queue.isNotEmpty()) queue else listOf(track)
        val offlineKeys = _offlinePlayableTrackKeys.value
        val effectiveQueue = if (isOfflineBrowseMode.value) {
            val offlineOnlyQueue = rawQueue.filter {
                com.example.data.player.OfflineCatalogFilter.isTrackOfflineReady(it, offlineKeys)
            }
            if (offlineOnlyQueue.isNotEmpty()) offlineOnlyQueue else listOf(track)
        } else {
            rawQueue
        }
        val active = _activeAccount.value

        // Fast path for normal indexed tracks: hand off immediately to MusicPlayerManager without
        // blocking the UI thread on pre-flight network calls (MusicPlayerManager resolves direct
        // /library/parts/ URLs asynchronously on Dispatchers.IO after showing instant buffering UI).
        if (!track.id.startsWith("album_seed:") || track.parentRatingKey.isBlank()) {
            playerManager.playTrack(track, effectiveQueue)
            if (!track.isLocalDevice) {
                viewModelScope.launch(Dispatchers.IO) {
                    offlineMetadataRepository.cacheFrequentlyAccessedTrack(
                        track = track,
                        serverId = active?.id ?: "local",
                        sectionId = active?.selectedSectionIds?.firstOrNull() ?: "1"
                    )
                }
            }
            return
        }

        // Album-seed path (before tracks finished indexing): resolve album tracks on Dispatchers.IO
        viewModelScope.launch {
            var playableTrack = track
            var resolvedQueue = effectiveQueue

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
     * Called whenever the user returns to the app from background/lockscreen/long suspension.
     * Re-checks live connectivity, restores any dropped Plex session & Room catalog into memory,
     * validates/heals stale IP/DNS routes, resumes incomplete library indexing, and pre-buffers audio.
     */
    fun warmOfflineQuickPlayNow() {
        val mixes = _quickMixes.value
        val smart = _smartPlaylists.value
        if (mixes.isNotEmpty() || smart.isNotEmpty()) {
            predictiveCacheController.warmAllTopMixesNow(forceOnCellular = true)
            postQueueFeedback("Saving top quick-play songs offline…")
        } else {
            val seedTracks = (_recentlyPlayedTracks.value + _recentlyAddedTracks.value + _wholeLibraryIndex.value)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
                .take(10)
            if (seedTracks.isNotEmpty()) {
                predictiveCacheController.warmMixNow(
                    mixId = "offline_quick_play",
                    mixTitle = "Offline Quick Play",
                    tracks = seedTracks,
                    maxTracks = 10
                )
                postQueueFeedback("Saving ${seedTracks.size} songs offline…")
            }
        }
    }

    fun onAppResume() {
        viewModelScope.launch(Dispatchers.IO) {
            // Ensure localhost streaming proxy socket is alive after prolonged OS suspension / Doze
            playerManager.ensureAudioProxyHealthy()

            val onlineNow = checkCurrentNetworkAvailable(getApplication())
            _isNetworkAvailable.value = onlineNow

            val needsSessionRestore = _activeAccount.value == null ||
                !_serverConfig.value.isConnected ||
                _activeAccount.value?.token.isNullOrBlank()
            val needsCatalogReload = _tracks.value.isEmpty() || _albums.value.isEmpty() || _artists.value.isEmpty()

            if (needsSessionRestore) {
                restoreSavedServerAndHydrateIfNeeded(
                    triggerSyncIfIncomplete = true,
                    reason = "app_resume"
                )
            } else {
                val active = _activeAccount.value
                if (active != null && needsCatalogReload && deltaLoadJob?.isActive != true) {
                    reloadActiveServerDelta(active.id, active.selectedSectionIds, isFromLiveSyncProgress = false)
                }
            }

            if (!onlineNow && (_tracks.value.isEmpty() || _albums.value.isEmpty() || _artists.value.isEmpty())) {
                applyOfflineCachedCatalog()
            }

            if (onlineNow) {
                val connected = validateAndWarmServerConnection(reason = "app_resume")
                val active = _activeAccount.value
                if (connected && active != null && activeSyncJob?.isActive != true) {
                    val dbServer = dao.getServerById(active.id)
                    val roomCount = dao.getTrackCountForServer(active.id)
                    val isIncomplete = roomCount == 0 || (dbServer?.lastSyncedAt ?: active.lastSyncedAt) == 0L
                    if (isIncomplete && _serverConfig.value.hasMusicLibraries) {
                        rescanAndIndexActiveServer(
                            clearPreviousIndex = false,
                            deltaOnly = false,
                            forceFullScan = false,
                            manualUserRequest = false
                        )
                    }
                }
            }
            withContext(Dispatchers.Main) {
                playerManager.preBufferOnAppFocus()
            }
        }
        checkForAppUpdates(force = false)
    }

    fun checkForAppUpdates(force: Boolean = false) {
        appUpdateController.checkForUpdates(force = force)
    }

    fun openAppUpdateChangelog() {
        appUpdateController.openChangelog()
    }

    fun dismissAppUpdateChangelog() {
        appUpdateController.dismissChangelog()
    }

    fun dismissAppUpdateBannerForCurrentVersion() {
        appUpdateController.dismissBannerForCurrentVersion()
    }

    fun healServerRouteNow() {
        triggerServerRouteHeal(reason = "manual_user_heal", autoRetryTrack = true, force = true)
    }

    fun clearPlaybackDiagnostics() {
        PlaybackDiagnosticsLog.clearAll()
    }

    fun dismissPlaybackErrorBanner() {
        playerManager.clearPlaybackErrorBanner()
    }

    private fun triggerServerRouteHeal(
        reason: String,
        autoRetryTrack: Boolean = true,
        force: Boolean = false
    ) {
        if (!force && routeHealJob?.isActive == true) return
        routeHealJob?.cancel()
        routeHealJob = viewModelScope.launch {
            _isHealingServerRoute.value = true
            try {
                val healed = validateAndWarmServerConnection(reason = reason, forceDiscovery = force)
                if (healed && autoRetryTrack) {
                    playerManager.retryActiveTrackAfterRouteHeal()
                }
            } finally {
                _isHealingServerRoute.value = false
            }
        }
    }

    private suspend fun validateAndWarmServerConnection(
        reason: String = "app_resume",
        forceDiscovery: Boolean = false
    ): Boolean {
        val active = _activeAccount.value ?: return false
        val serverUrl = active.serverUrl
        val token = active.token
        if (serverUrl.isBlank() || token.isBlank()) return false

        val isOnCellular = playerManager.networkMonitor.isOnMobileData()
        val isCurrentLan = PlaybackDiagnosticsLog.isPrivateOrLanUrl(serverUrl)

        return withContext(Dispatchers.IO) {
            try {
                val savedCandidates = serverStorage.getCandidateUrls(active.id)
                val initialMerged = (listOf(serverUrl) + savedCandidates + PlexApiClient.buildCandidateUrls(serverUrl))
                    .map { PlexApiClient.normalizeServerUrl(it) }
                    .filter { it.isNotBlank() }
                    .distinct()

                // On Mobile Data, don't waste time testing a dead local LAN IP first if we don't have to.
                if (!forceDiscovery && !(isOnCellular && isCurrentLan)) {
                    val fastResult = plexClient.testConnection(serverUrl, token)
                    if (fastResult.success) {
                        val resolved = fastResult.resolvedUrl.ifBlank { serverUrl }
                        val merged = (listOf(resolved) + initialMerged).distinct()
                        serverStorage.saveCandidateUrls(active.id, merged)
                        playerManager.updateActiveServer(resolved, token, merged)
                        if (!resolved.equals(serverUrl, ignoreCase = true)) {
                            handleHealedServerUrl(resolved, merged)
                        }
                        return@withContext true
                    }
                }

                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.ROUTE,
                    "Healing Plex route ($reason, cellular=$isOnCellular, current=${PlaybackDiagnosticsLog.classifyServerRouteType(serverUrl)})"
                )

                // Step 1: Probe saved remote/WAN/Relay candidates before hitting plex.tv
                val orderedSaved = if (isOnCellular) {
                    val ext = initialMerged.filter { !PlaybackDiagnosticsLog.isPrivateOrLanUrl(it) }
                        .sortedBy { if (PlaybackDiagnosticsLog.isPlexRelayUrl(it)) 1 else 0 }
                    ext
                } else {
                    initialMerged
                }
                if (orderedSaved.isNotEmpty() && !forceDiscovery) {
                    val savedProbed = plexClient.probeCandidateUrls(orderedSaved, token)
                    if (savedProbed != null && savedProbed.second.success) {
                        val healedUrl = savedProbed.first
                        PlaybackDiagnosticsLog.record(
                            DiagnosticCategory.ROUTE,
                            "Healed via saved route: ${PlaybackDiagnosticsLog.classifyServerRouteType(healedUrl)} (${PlaybackDiagnosticsLog.extractSafeHost(healedUrl)})"
                        )
                        handleHealedServerUrl(healedUrl, initialMerged)
                        return@withContext true
                    }
                }

                // Step 2: Query plex.tv/api/v2/resources (includeHttps=1&includeRelay=1) to discover fresh
                // Remote WAN and Plex Relay endpoints (fixes Wi-Fi-only saved LAN IP failing on Mobile Data!)
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.ROUTE,
                    "Querying plex.tv for fresh Remote WAN & Plex Relay endpoints..."
                )
                val discoveredServers = plexClient.discoverPlexServers(token)
                val matchingServer = discoveredServers.firstOrNull {
                    it.clientIdentifier.equals(active.id, ignoreCase = true)
                } ?: discoveredServers.firstOrNull {
                    it.name.equals(active.name, ignoreCase = true)
                } ?: discoveredServers.firstOrNull()

                if (matchingServer != null && matchingServer.candidateUris.isNotEmpty()) {
                    val effectiveToken = matchingServer.accessToken.trim().ifBlank { token }
                    val allDiscovered = (matchingServer.candidateUris + initialMerged)
                        .map { PlexApiClient.normalizeServerUrl(it) }
                        .filter { it.isNotBlank() }
                        .distinct()
                    serverStorage.saveCandidateUrls(active.id, allDiscovered)

                    // On Cellular, probe Remote WAN first, then Plex Relay; never waste time on LAN IPs
                    val probeOrder = if (isOnCellular) {
                        val external = allDiscovered.filter { !PlaybackDiagnosticsLog.isPrivateOrLanUrl(it) }
                            .sortedBy { if (PlaybackDiagnosticsLog.isPlexRelayUrl(it)) 1 else 0 }
                        if (external.isNotEmpty()) external else allDiscovered
                    } else {
                        allDiscovered
                    }

                    val probed = plexClient.probeCandidateUrls(probeOrder, effectiveToken)
                    if (probed != null && probed.second.success) {
                        val healedUrl = probed.first
                        PlaybackDiagnosticsLog.record(
                            DiagnosticCategory.ROUTE,
                            "Healed via plex.tv discovery: ${PlaybackDiagnosticsLog.classifyServerRouteType(healedUrl)} (${PlaybackDiagnosticsLog.extractSafeHost(healedUrl)})"
                        )
                        handleHealedServerUrl(healedUrl, allDiscovered, updatedToken = effectiveToken)
                        return@withContext true
                    } else {
                        PlaybackDiagnosticsLog.record(
                            DiagnosticCategory.ROUTE,
                            "plex.tv returned ${probeOrder.size} route(s) for '${matchingServer.name}', but none responded (check Plex Remote Access or Relay settings)",
                            isError = true
                        )
                    }
                } else {
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.ROUTE,
                        "plex.tv discovery returned no reachable server routes (check internet or Plex token)",
                        isError = true
                    )
                }
                false
            } catch (e: Exception) {
                Log.w("ZuneViewModel", "Server connection validation encountered an issue", e)
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.ROUTE,
                    "Route healing error: ${e.javaClass.simpleName}: ${e.message?.take(60).orEmpty()}",
                    isError = true
                )
                false
            }
        }
    }

    fun handleHealedServerUrl(
        newServerUrl: String,
        discoveredCandidates: List<String> = emptyList(),
        updatedToken: String? = null
    ) {
        val active = _activeAccount.value ?: return
        val cleanUrl = PlexApiClient.normalizeServerUrl(newServerUrl)
        if (cleanUrl.isBlank()) return
        val effectiveToken = updatedToken?.trim()?.takeIf { it.isNotBlank() } ?: active.token

        val savedCandidates = serverStorage.getCandidateUrls(active.id)
        val mergedCandidates = (listOf(cleanUrl) + discoveredCandidates + savedCandidates + PlexApiClient.buildCandidateUrls(cleanUrl))
            .map { PlexApiClient.normalizeServerUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()

        serverStorage.saveCandidateUrls(active.id, mergedCandidates)
        playerManager.updateActiveServer(cleanUrl, effectiveToken, mergedCandidates)
        OnlineArtworkClient.updateActivePlexCredentials(cleanUrl, effectiveToken)

        if (active.serverUrl.equals(cleanUrl, ignoreCase = true) && active.token == effectiveToken) {
            return
        }

        Log.i("ZuneViewModel", "Updating active server URL to healed address: ${PlaybackDiagnosticsLog.extractSafeHost(cleanUrl)}")
        val updatedAccount = active.copy(serverUrl = cleanUrl, token = effectiveToken)
        _activeAccount.value = updatedAccount
        _serverConfig.update { it.copy(serverUrl = cleanUrl, token = effectiveToken) }

        viewModelScope.launch(Dispatchers.IO) {
            val serverEntity = dao.getServerById(active.id)
            if (serverEntity != null) {
                val updated = serverEntity.copy(serverUrl = cleanUrl, token = effectiveToken)
                dao.upsertServer(updated)
                serverStorage.saveServer(updated)
            }
            playlistSyncController.healCachedPlaylistUrls(
                serverId = active.id,
                newServerUrl = cleanUrl,
                newToken = effectiveToken
            )
        }
    }

    /**
     * Resolves a bounded in-memory library catalog snapshot (capped to
     * [MAX_IN_MEMORY_LIBRARY_INDEX_TRACKS]) from Room SQLite so Smart Shuffle and Guest DJ
     * operate across a rich catalog without unbounded heap duplication.
     */
    private suspend fun resolveCompleteWholeLibraryCatalog(): List<Track> {
        val currentIndex = _wholeLibraryIndex.value
        val active = _activeAccount.value
        return withContext(Dispatchers.IO) {
            val hasMultipleServers = dao.getAllServers().size > 1
            val serverId = active?.id.orEmpty()
            val targetLimit = (if (serverId.isNotBlank()) dao.getTrackCountForServer(serverId) else dao.getTotalIndexedTracksCount())
                .coerceAtMost(MAX_IN_MEMORY_LIBRARY_INDEX_TRACKS)
            if (currentIndex.size >= targetLimit && currentIndex.isNotEmpty()) {
                return@withContext currentIndex
            }
            val sectionsList = active?.selectedSectionIds?.toList().orEmpty().ifEmpty {
                active?.availableSections?.map { it.first }.orEmpty()
            }
            val entities = readPagedSafely(
                initialPageSize = 400,
                fallbackPageSize = 50,
                maxItems = MAX_IN_MEMORY_LIBRARY_INDEX_TRACKS,
                keySelector = { it.ratingKey }
            ) { limit, offset ->
                when {
                    serverId.isNotBlank() && sectionsList.isNotEmpty() ->
                        dao.getTracksDelta(serverId, sectionsList, limit = limit, offset = offset)
                            .ifEmpty { dao.getTracksDeltaForServer(serverId, limit = limit, offset = offset) }
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedTracksDelta(limit = limit, offset = offset) }
                    serverId.isNotBlank() ->
                        dao.getTracksDeltaForServer(serverId, limit = limit, offset = offset)
                            .ifEmpty { if (hasMultipleServers) emptyList() else dao.getAllIndexedTracksDelta(limit = limit, offset = offset) }
                    hasMultipleServers ->
                        emptyList()
                    else ->
                        dao.getAllIndexedTracksDelta(limit = limit, offset = offset)
                }
            }
            if (entities.size > currentIndex.size) {
                val favoriteKeys = dao.getFavoriteRatingKeys().toHashSet()
                val habitsMap = offlineMetadataRepository.getListeningHabitsMap()
                val boundedModels = entities.take(MAX_IN_MEMORY_LIBRARY_INDEX_TRACKS).map { entity ->
                    val raw = entity.toModel()
                    val enriched = SmartShuffleEngine.enrichTrackWithHabit(
                        raw,
                        habitsMap[raw.ratingKey.ifBlank { raw.id }]
                    )
                    if (favoriteKeys.contains(enriched.ratingKey)) enriched.copy(isFavorite = true) else enriched
                }
                updateBoundedWholeLibraryIndex(boundedModels)
                _wholeLibraryIndex.value
            } else {
                currentIndex.ifEmpty { _tracks.value.take(MAX_IN_MEMORY_LIBRARY_INDEX_TRACKS) }
            }
        }
    }

    /**
     * Launches a Whole-Library Smart Shuffle session across the ENTIRE indexed library
     * (never capped to the Songs tab's current filter or page), with stratified discovery
     * and continuous rolling auto-refill.
     */
    fun playSmartShuffle(
        tracks: List<Track> = emptyList(),
        anchorTrack: Track? = null
    ) {
        viewModelScope.launch {
            val fullCatalog = resolveCompleteWholeLibraryCatalog()
            val habitsMap = withContext(Dispatchers.IO) {
                offlineMetadataRepository.getListeningHabitsMap()
            }
            playerManager.updateListeningHabits(habitsMap)
            if (fullCatalog.isNotEmpty()) {
                playerManager.updateLibraryCatalog(fullCatalog)
            }

            // If caller passed a specific small collection (like an explicit playlist or album) that is
            // NOT just the Songs tab list, shuffle that collection; otherwise always use the ENTIRE library!
            val isExplicitSubset = tracks.isNotEmpty() &&
                tracks !== _tracks.value &&
                tracks.size < fullCatalog.size &&
                _searchQuery.value.isBlank() &&
                tracks.size <= 80
            val candidatePool = if (isExplicitSubset) {
                tracks
            } else {
                fullCatalog.ifEmpty {
                    (tracks + _tracks.value + _recentlyPlayedTracks.value)
                        .distinctBy { it.ratingKey.ifBlank { it.id } }
                }
            }
            if (candidatePool.isEmpty()) return@launch

            if (!_playbackSettings.value.smartShuffleEnabled) {
                updatePlaybackSettings(_playbackSettings.value.copy(smartShuffleEnabled = true))
            }
            playerManager.playSmartShuffleQueue(
                tracks = candidatePool,
                anchorTrack = anchorTrack,
                useWholeLibrary = !isExplicitSubset
            )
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
     * Cycles through official Plexamp Guest DJ modes (strictly gated on Plex Sonic Analysis).
     */
    fun cycleDjMode() {
        if (!_sonicCapabilityState.value.isGuestDjEnabled) {
            postQueueFeedback(
                _sonicCapabilityState.value.detailMessage.ifBlank {
                    "Guest DJ disabled: enable Sonic Analysis on your Plex server"
                }
            )
            return
        }
        val modes = com.example.model.DjMode.entries
        val next = modes[(modes.indexOf(_playbackSettings.value.djMode) + 1) % modes.size]
        setDjMode(next)
    }

    fun setDjMode(mode: com.example.model.DjMode) {
        if (mode != com.example.model.DjMode.OFF && !_sonicCapabilityState.value.isGuestDjEnabled) {
            postQueueFeedback(
                _sonicCapabilityState.value.detailMessage.ifBlank {
                    "Guest DJ disabled: enable Sonic Analysis on your Plex server"
                }
            )
            if (_playbackSettings.value.djMode != com.example.model.DjMode.OFF) {
                updatePlaybackSettings(_playbackSettings.value.copy(djMode = com.example.model.DjMode.OFF))
            }
            return
        }
        viewModelScope.launch {
            val fullCatalog = resolveCompleteWholeLibraryCatalog()
            if (fullCatalog.isNotEmpty()) {
                playerManager.updateLibraryCatalog(fullCatalog)
            }
            val habitsMap = withContext(Dispatchers.IO) {
                offlineMetadataRepository.getListeningHabitsMap()
            }
            playerManager.updateListeningHabits(habitsMap)
            updatePlaybackSettings(_playbackSettings.value.copy(djMode = mode))
            if (mode != com.example.model.DjMode.OFF && playbackState.value.queue.isEmpty() && fullCatalog.isNotEmpty()) {
                playerManager.startWholeLibraryDjSession(mode)
            }
        }
    }

    /**
     * Re-rolls a brand-new whole-library Shuffle or Guest DJ sequence with a fresh random seed
     * anchored to the currently playing track without interrupting playback.
     */
    fun refreshActiveMix() {
        playerManager.refreshActiveDjOrShuffleMix()
        postQueueFeedback("Refreshed whole-library mix")
    }

    fun togglePlayPause() = playerManager.togglePlayPause()
    fun playNext() = playerManager.playNext()
    fun playPrevious() = playerManager.playPrevious()
    fun seekTo(positionMs: Long) = playerManager.seekTo(positionMs)
    fun toggleShuffle() = playerManager.toggleShuffle()
    fun toggleRepeat() = playerManager.toggleRepeat()
    fun cycleVisualizerMode() = playerManager.cycleVisualizerMode()
    fun playTrackAtQueueIndex(index: Int) = playerManager.playTrackAtQueueIndex(index)

    fun searchYouTubeForCurrentTrack(customQuery: String? = null, forceRefresh: Boolean = false) {
        val track = playerManager.playbackState.value.currentTrack ?: return
        val trackKey = track.ratingKey.ifBlank { track.id }
        val isDefaultLookup = customQuery.isNullOrBlank()
        val effectiveQuery = customQuery?.trim()?.takeIf { it.isNotBlank() }
            ?: com.example.data.remote.YouTubeVideoSearchClient.buildSmartSearchQuery(track.title, track.artist)

        val savedDefault = youtubeVideoOverrideStore.getSavedVideo(
            trackKey = trackKey,
            title = track.title,
            artist = track.artist
        )

        val current = _youtubeVideoState.value
        if (!forceRefresh &&
            current.trackKey == trackKey &&
            current.query == effectiveQuery &&
            current.results.isNotEmpty()
        ) {
            return
        }

        youtubeSearchJob?.cancel()
        val sameTrack = current.trackKey == trackKey

        // If the user previously chose a default video for this song, play it immediately with 0ms wait
        // while silently populating alternate search results in the background for the picker list.
        if (isDefaultLookup && savedDefault != null && !forceRefresh) {
            val initialList = buildList {
                add(savedDefault)
                if (sameTrack) {
                    current.results.filterTo(this) { it.videoId != savedDefault.videoId }
                }
            }
            _youtubeVideoState.value = com.example.data.remote.YouTubeVideoSearchState(
                trackKey = trackKey,
                query = effectiveQuery,
                isSearching = false,
                results = initialList,
                selectedVideoId = savedDefault.videoId,
                savedDefaultVideoId = savedDefault.videoId,
                errorMessage = null
            )

            // Quietly populate alternate videos for the switcher list without interrupting the saved default
            youtubeSearchJob = viewModelScope.launch {
                val result = youtubeVideoSearchClient.searchVideos(
                    query = effectiveQuery,
                    trackTitle = track.title,
                    trackArtist = track.artist,
                    maxResults = 10,
                    forceRefresh = false
                )
                result.onSuccess { videos ->
                    _youtubeVideoState.update { state ->
                        if (state.trackKey != trackKey) return@update state
                        val merged = buildList {
                            add(savedDefault)
                            videos.filterTo(this) { it.videoId != savedDefault.videoId }
                        }
                        state.copy(
                            isSearching = false,
                            results = merged,
                            selectedVideoId = state.selectedVideoId ?: savedDefault.videoId,
                            savedDefaultVideoId = savedDefault.videoId
                        )
                    }
                }
            }
            return
        }

        _youtubeVideoState.value = current.copy(
            trackKey = trackKey,
            query = effectiveQuery,
            isSearching = true,
            results = if (sameTrack) current.results else emptyList(),
            selectedVideoId = if (sameTrack) current.selectedVideoId else savedDefault?.videoId,
            savedDefaultVideoId = savedDefault?.videoId,
            errorMessage = null
        )

        youtubeSearchJob = viewModelScope.launch {
            val result = youtubeVideoSearchClient.searchVideos(
                query = effectiveQuery,
                trackTitle = track.title,
                trackArtist = track.artist,
                maxResults = 10,
                forceRefresh = forceRefresh
            )
            result.onSuccess { videos ->
                _youtubeVideoState.update { state ->
                    if (state.trackKey != trackKey) return@update state
                    val effectiveSaved = savedDefault?.takeIf { isDefaultLookup }
                    val merged = if (effectiveSaved != null) {
                        buildList {
                            add(effectiveSaved)
                            videos.filterTo(this) { it.videoId != effectiveSaved.videoId }
                        }
                    } else {
                        videos
                    }
                    state.copy(
                        isSearching = false,
                        results = merged,
                        selectedVideoId = effectiveSaved?.videoId ?: merged.firstOrNull()?.videoId,
                        savedDefaultVideoId = savedDefault?.videoId,
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _youtubeVideoState.update { state ->
                    if (state.trackKey != trackKey) return@update state
                    state.copy(
                        isSearching = false,
                        errorMessage = err.message?.takeIf { it.isNotBlank() }
                            ?: "Unable to search YouTube right now."
                    )
                }
            }
        }
    }

    fun selectYouTubeVideo(videoId: String, saveAsDefault: Boolean = true) {
        if (!com.example.data.remote.YouTubeVideoSearchClient.isValidVideoId(videoId)) return
        val currentState = _youtubeVideoState.value
        val track = playerManager.playbackState.value.currentTrack
        val selectedResult = currentState.results.firstOrNull { it.videoId == videoId }

        if (saveAsDefault && track != null && selectedResult != null) {
            val trackKey = track.ratingKey.ifBlank { track.id }
            youtubeVideoOverrideStore.saveDefaultVideo(
                trackKey = trackKey,
                title = track.title,
                artist = track.artist,
                video = selectedResult
            )
        }

        _youtubeVideoState.update { state ->
            val updatedResults = if (saveAsDefault && selectedResult != null) {
                buildList {
                    add(selectedResult)
                    state.results.filterTo(this) { it.videoId != videoId }
                }
            } else {
                state.results
            }
            state.copy(
                results = updatedResults,
                selectedVideoId = videoId,
                savedDefaultVideoId = if (saveAsDefault) videoId else state.savedDefaultVideoId
            )
        }
    }

    fun pausePlexAudioForVideo() {
        playerManager.pauseAndReleaseCodecsForVideo()
    }

    fun syncPlaybackPositionFromVideo(positionMs: Long) {
        playerManager.syncExternalVideoPosition(positionMs)
    }

    fun resumePlexAudioAfterVideo(
        resumePositionMs: Long? = null,
        autoPlay: Boolean = true
    ) {
        playerManager.resumeFromVideoAfterCodecRelease(
            resumePositionMs = resumePositionMs,
            autoPlay = autoPlay
        )
    }

    private val _queueActionFeedback = MutableStateFlow<String?>(null)
    val queueActionFeedback: StateFlow<String?> = _queueActionFeedback.asStateFlow()
    private var queueFeedbackJob: Job? = null

    private fun postQueueFeedback(message: String) {
        queueFeedbackJob?.cancel()
        _queueActionFeedback.value = message
        queueFeedbackJob = viewModelScope.launch {
            delay(2_200L)
            if (_queueActionFeedback.value == message) {
                _queueActionFeedback.value = null
            }
        }
    }

    fun enqueuePlayNext(track: Track) {
        if (playerManager.enqueuePlayNext(track)) {
            postQueueFeedback("Playing next • ${track.title}")
        }
    }

    fun addToQueue(track: Track) {
        if (playerManager.addToQueue(track)) {
            postQueueFeedback("Added to queue • ${track.title}")
        }
    }

    fun addAllToQueue(tracks: List<Track>, label: String = "") {
        if (tracks.isEmpty()) return
        if (playerManager.addAllToQueue(tracks)) {
            val suffix = if (label.isNotBlank()) label else "${tracks.size} tracks"
            postQueueFeedback("Added to queue • $suffix")
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        playerManager.moveQueueItem(fromIndex, toIndex)
    }

    fun removeQueueItem(index: Int) {
        val removed = playbackState.value.queue.getOrNull(index)
        if (playerManager.removeQueueItem(index) && removed != null) {
            postQueueFeedback("Removed • ${removed.title}")
        }
    }

    fun setNowPlayingExpanded(expanded: Boolean) {
        _isNowPlayingExpanded.value = expanded
        if (!expanded) {
            _isCarModeActive.value = false
        }
    }
    fun setNowPlayingMode(mode: com.example.ui.screens.ZuneNowPlayingMode) {
        _nowPlayingMode.value = mode
    }

    fun setCarModeActive(active: Boolean) {
        if (active && _nowPlayingMode.value == com.example.ui.screens.ZuneNowPlayingMode.VIDEO) {
            _nowPlayingMode.value = com.example.ui.screens.ZuneNowPlayingMode.BACKDROP
        }
        _isCarModeActive.value = active
    }
    fun toggleCarMode() { setCarModeActive(!_isCarModeActive.value) }
    fun setSection(section: PivotSection) { _currentSection.value = section }

    /**
     * Handles deep-link launches from the Compact 4x1 and Expanded 4x2 Home Screen Widgets
     * (either opening full-screen Now Playing or jumping directly into high-contrast Car Mode).
     */
    fun handleWidgetLaunchRequest(launchMode: String, autoPlay: Boolean = false) {
        val currentTrack = playbackState.value.currentTrack
        val fallbackQueue = _tracks.value
            .ifEmpty { _wholeLibraryIndex.value }
            .ifEmpty { _recentlyPlayedTracks.value }

        when (launchMode) {
            com.example.widget.ZuneWidgetStateStore.LAUNCH_MODE_CAR_MODE -> {
                if (currentTrack != null) {
                    _isNowPlayingExpanded.value = true
                    setCarModeActive(true)
                    if (autoPlay && !playbackState.value.isPlaying) {
                        togglePlayPause()
                    }
                } else if (fallbackQueue.isNotEmpty()) {
                    playTrack(fallbackQueue.first(), fallbackQueue)
                    _isNowPlayingExpanded.value = true
                    setCarModeActive(true)
                } else {
                    setSection(PivotSection.MUSIC)
                }
            }
            com.example.widget.ZuneWidgetStateStore.LAUNCH_MODE_NOW_PLAYING -> {
                if (currentTrack != null) {
                    _isNowPlayingExpanded.value = true
                    if (autoPlay && !playbackState.value.isPlaying) {
                        togglePlayPause()
                    }
                } else if (autoPlay && fallbackQueue.isNotEmpty()) {
                    playTrack(fallbackQueue.first(), fallbackQueue)
                    _isNowPlayingExpanded.value = true
                }
            }
        }
    }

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
        // Strict 4-way mutual exclusion across The Zune Effect (0..2), Vinyl Warmth, Graphical PEQ, and Bit-Perfect:
        val clampedLevel = skinNormalized.zuneEffectLevel.coerceIn(0, 2)
        val normVinyl = skinNormalized.vinylFilter.normalized()
        val bitPerfectJustTurnedOn = skinNormalized.bitPerfectStreamingEnabled && !oldSettings.bitPerfectStreamingEnabled
        val peqJustTurnedOn = skinNormalized.parametricEq.enabled && !oldSettings.parametricEq.enabled
        val zuneJustTurnedOn = clampedLevel > 0 && oldSettings.zuneEffectLevel == 0
        val vinylJustTurnedOn = normVinyl.enabled && !oldSettings.vinylFilter.enabled
        val normalizedSettings = when {
            bitPerfectJustTurnedOn -> skinNormalized.copy(
                bitPerfectStreamingEnabled = true,
                zuneEffectLevel = 0,
                vinylFilter = normVinyl.copy(enabled = false),
                parametricEq = skinNormalized.parametricEq.copy(enabled = false)
            )
            vinylJustTurnedOn -> skinNormalized.copy(
                vinylFilter = normVinyl,
                zuneEffectLevel = 0,
                parametricEq = skinNormalized.parametricEq.copy(enabled = false),
                bitPerfectStreamingEnabled = false
            )
            zuneJustTurnedOn -> skinNormalized.copy(
                zuneEffectLevel = clampedLevel,
                vinylFilter = normVinyl.copy(enabled = false),
                parametricEq = skinNormalized.parametricEq.copy(enabled = false),
                bitPerfectStreamingEnabled = false
            )
            peqJustTurnedOn -> skinNormalized.copy(
                zuneEffectLevel = 0,
                vinylFilter = normVinyl.copy(enabled = false),
                bitPerfectStreamingEnabled = false
            )
            clampedLevel > 0 && (normVinyl.enabled || skinNormalized.parametricEq.enabled) -> {
                if (clampedLevel != oldSettings.zuneEffectLevel) {
                    skinNormalized.copy(
                        zuneEffectLevel = clampedLevel,
                        vinylFilter = normVinyl.copy(enabled = false),
                        parametricEq = skinNormalized.parametricEq.copy(enabled = false)
                    )
                } else if (normVinyl.enabled) {
                    skinNormalized.copy(
                        zuneEffectLevel = 0,
                        vinylFilter = normVinyl,
                        parametricEq = skinNormalized.parametricEq.copy(enabled = false)
                    )
                } else {
                    skinNormalized.copy(zuneEffectLevel = 0, vinylFilter = normVinyl.copy(enabled = false))
                }
            }
            normVinyl.enabled && skinNormalized.parametricEq.enabled -> skinNormalized.copy(
                vinylFilter = normVinyl,
                parametricEq = skinNormalized.parametricEq.copy(enabled = false)
            )
            else -> skinNormalized.copy(
                zuneEffectLevel = clampedLevel,
                vinylFilter = normVinyl
            )
        }
        val sonicGatedSettings = if (normalizedSettings.djMode != com.example.model.DjMode.OFF &&
            !_sonicCapabilityState.value.isGuestDjEnabled
        ) {
            normalizedSettings.copy(djMode = com.example.model.DjMode.OFF)
        } else {
            normalizedSettings
        }
        _playbackSettings.value = sonicGatedSettings
        if (skinChanged) {
            com.example.ui.theme.ZuneThemeColorController.setSkinMode(sonicGatedSettings.activeSkinMode)
            customizationPackManager.syncActiveSkinState(sonicGatedSettings.activeSkinMode)
        }
        playerManager.updatePlaybackSettings(sonicGatedSettings)
        predictiveCacheController.onSettingsUpdated(oldSettings, sonicGatedSettings)
        viewModelScope.launch(Dispatchers.IO) {
            playbackSettingsStorage.saveSettings(sonicGatedSettings)
            com.example.widget.ZuneWidgetStateStore.refreshWidgetsForSettings(
                context = getApplication(),
                settings = sonicGatedSettings,
                isUsbDacConnected = usbDacSnapshot.value.isUsbDacConnected
            )
            deviceAudioProfileController.persistIfNeeded(
                oldSettings = oldSettings,
                normalizedSettings = normalizedSettings
            )
        }
    }

    fun deleteSavedDeviceAudioProfile(deviceKey: String) {
        deviceAudioProfileController.deleteProfile(deviceKey)
    }

    fun clearAllSavedDeviceAudioProfiles() {
        deviceAudioProfileController.clearAllProfiles()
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
                        offlineMetadataRepository.saveTrackLyrics(
                            ratingKey = key,
                            lyrics = resolved.text,
                            title = track.title,
                            artist = track.artist
                        )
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
        val settings = _playbackSettings.value
        if (!settings.predictiveLyricsPrefetchEnabled) return
        val state = playbackState.value
        val currentTrack = state.currentTrack ?: return
        val queue = state.queue
        if (queue.size <= 1) return

        val currentIdx = queue.indexOfFirst {
            (it.ratingKey.isNotBlank() && it.ratingKey == currentTrack.ratingKey) || it.id == currentTrack.id
        }
        if (currentIdx < 0) return

        val lookahead = settings.predictiveQueueLookaheadTracks.coerceIn(2, 6)
        val upcomingTracks = (1..lookahead).mapNotNull { offset -> queue.getOrNull(currentIdx + offset) }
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
            try {
                // Fast path: if already high-res Plex art backdrop, cache and retain
                if (track.artistThumbUrl.isNotBlank() && track.artistThumbUrl.contains("/art/")) {
                    _currentArtistBackdropUrl.value = track.artistThumbUrl
                    runCatching {
                        OnlineArtworkClient.cacheArtworkToDiskLocally(
                            url = track.artistThumbUrl,
                            metaKey = OnlineArtworkClient.artistCacheKey(track.artist)
                        )
                    }
                    return@launch
                }

                // Check if we already have a cached high-res backdrop for this artist
                val cachedArtistUrl = OnlineArtworkClient.getCachedArtistArtwork(track.artist)
                if (!cachedArtistUrl.isNullOrBlank() && cachedArtistUrl.contains("/art/")) {
                    _currentArtistBackdropUrl.value = cachedArtistUrl
                    return@launch
                }

                // Fetch from Plex API with full null/blank session parameter guards
                val active = _activeAccount.value
                val serverUrl = active?.serverUrl?.trim().orEmpty()
                val token = active?.token?.trim().orEmpty()
                var plexBackdropUrl: String? = null
                if (serverUrl.isNotBlank() && token.isNotBlank()) {
                    val ratingKey = track.ratingKey.trim().ifBlank { track.id.trim() }
                    val sectionId = active?.selectedSectionIds?.firstOrNull()?.trim().orEmpty()
                    plexBackdropUrl = runCatching {
                        plexClient.fetchArtistBackdrop(
                            serverUrl = serverUrl,
                            token = token,
                            artistName = track.artist,
                            trackRatingKey = ratingKey,
                            sectionId = sectionId
                        )
                    }.getOrNull()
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
                    runCatching {
                        OnlineArtworkClient.cacheArtworkToDiskLocally(
                            url = plexBackdropUrl,
                            metaKey = OnlineArtworkClient.artistCacheKey(track.artist)
                        )
                    }
                    return@launch
                }

                // If Plex didn't have a backdrop, check cached artist URL or fetch from online providers
                if (!cachedArtistUrl.isNullOrBlank()) {
                    _currentArtistBackdropUrl.value = cachedArtistUrl
                    return@launch
                }

                val webArtistArt = runCatching { OnlineArtworkClient.fetchArtistArtwork(track.artist) }.getOrNull()
                if (!webArtistArt.isNullOrBlank()) {
                    _currentArtistBackdropUrl.value = webArtistArt
                    try {
                        dao.saveResolvedArtistArtworkEverywhere(
                            artistRatingKey = "",
                            artistName = track.artist,
                            thumbUrl = webArtistArt
                        )
                    } catch (_: Exception) {}
                    runCatching {
                        OnlineArtworkClient.cacheArtworkToDiskLocally(
                            url = webArtistArt,
                            metaKey = OnlineArtworkClient.artistCacheKey(track.artist)
                        )
                    }
                    return@launch
                }

                // Fallback to track thumbnail or artist thumb
                val fallback = track.artistThumbUrl.ifBlank { track.thumbUrl }
                if (fallback.isNotBlank()) {
                    _currentArtistBackdropUrl.value = fallback
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("ZuneViewModel", "Safe fallback during artist backdrop resolution: ${t.message}")
                val fallback = track.artistThumbUrl.ifBlank { track.thumbUrl }
                if (fallback.isNotBlank() && _currentArtistBackdropUrl.value.isNullOrBlank()) {
                    _currentArtistBackdropUrl.value = fallback
                }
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
            try {
                val active = _activeAccount.value
                val ratingKey = track.ratingKey.trim().ifBlank { track.id.trim() }
                val sectionId = active?.selectedSectionIds?.firstOrNull()?.trim().orEmpty()
                val fetched = try {
                    plexClient.fetchArtistBio(
                        serverUrl = active?.serverUrl?.trim().orEmpty(),
                        token = active?.token?.trim().orEmpty(),
                        artistName = artistName,
                        trackRatingKey = ratingKey,
                        sectionId = sectionId
                    )
                } catch (e: Throwable) {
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
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("ZuneViewModel", "Safe fallback during artist bio resolution: ${t.message}")
                val fallbackState = com.example.model.ArtistBioState(
                    artistName = artistName,
                    isLoading = false,
                    hasAttempted = true
                )
                artistBioCache[cacheKey] = fallbackState
                if (playbackState.value.currentTrack?.artist?.trim().equals(artistName, ignoreCase = true)) {
                    _currentArtistBio.value = fallbackState
                }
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
                val hasMultipleServers = dao.getAllServers().size > 1
                val dbTracks = (if (active != null && !artist.isLocalDevice) {
                    dao.getTracksForArtist(active.id, artist.name)
                } else {
                    emptyList()
                }).ifEmpty {
                    if (hasMultipleServers && active != null && !artist.isLocalDevice) emptyList() else dao.getAllTracksForArtist(artist.name)
                }.map { it.toModel() }

                val cachedTracks = (if (active != null && !artist.isLocalDevice) {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracksForServer(active.id, 150)
                } else if (!artist.isLocalDevice) {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                } else {
                    emptyList()
                })
                    .filter {
                        it.artist.contains(artist.name, ignoreCase = true) ||
                            LibraryDistributionPromptEngine.matchesArtistCredit(it, artist.name)
                    }
                val inMemoryCollabMatches = _tracks.value.filter {
                    !it.isLocalDevice && LibraryDistributionPromptEngine.matchesArtistCredit(it, artist.name)
                }
                val mergedServerTracks = (dbTracks.filterNot { it.isLocalDevice } + cachedTracks + inMemoryCollabMatches)
                    .distinctBy { it.ratingKey.ifBlank { it.id } }

                val dbAlbums = (if (active != null && !artist.isLocalDevice) {
                    dao.getAlbumsForArtist(active.id, artist.name)
                } else {
                    emptyList()
                }).ifEmpty {
                    if (hasMultipleServers && active != null && !artist.isLocalDevice) emptyList() else dao.getAllAlbumsForArtist(artist.name)
                }.map { it.toModel() }.filterNot { it.isLocalDevice }

                val cachedAlbums = OfflineMetadataCacheRepository.deriveAlbumsFromCachedTracks(cachedTracks)
                var mergedServerAlbums = (dbAlbums + cachedAlbums).distinctBy { it.ratingKey.ifBlank { it.id } }
                var finalServerTracks = mergedServerTracks

                // On-demand fetch from Plex when tapping an artist discovered via live whole-library search
                if ((mergedServerAlbums.isEmpty() || finalServerTracks.isEmpty()) &&
                    active != null && !artist.isLocalDevice && !artist.isJellyfin &&
                    !isOfflineBrowseMode.value && _isNetworkAvailable.value &&
                    active.serverUrl.isNotBlank() && active.token.isNotBlank() &&
                    artist.ratingKey.isNotBlank() && !artist.ratingKey.startsWith("artist_")
                ) {
                    val primarySection = active.selectedSectionIds.firstOrNull()
                        ?: active.availableSections.firstOrNull()?.first
                        ?: "1"
                    if (mergedServerAlbums.isEmpty()) {
                        val liveAlbums = withTimeoutOrNull(4_000L) {
                            plexClient.getAlbums(
                                serverUrl = active.serverUrl,
                                token = active.token,
                                sectionId = primarySection,
                                artistRatingKey = artist.ratingKey
                            )
                        }.orEmpty()
                        if (liveAlbums.isNotEmpty()) {
                            runCatching {
                                dao.upsertIndexedAlbums(liveAlbums.map { it.toIndexedEntity(active.id, primarySection) })
                            }
                            mergedServerAlbums = (mergedServerAlbums + liveAlbums)
                                .distinctBy { it.ratingKey.ifBlank { it.id } }
                        }
                    }
                    if (finalServerTracks.isEmpty()) {
                        val liveTracks = withTimeoutOrNull(5_000L) {
                            plexClient.getTracks(
                                serverUrl = active.serverUrl,
                                token = active.token,
                                sectionId = primarySection,
                                artistRatingKey = artist.ratingKey
                            )
                        }.orEmpty()
                        if (liveTracks.isNotEmpty()) {
                            runCatching {
                                dao.upsertIndexedTracks(liveTracks.map { it.toIndexedEntity(active.id, primarySection) })
                            }
                            finalServerTracks = (finalServerTracks + liveTracks)
                                .distinctBy { it.ratingKey.ifBlank { it.id } }
                        }
                    }
                }

                if (finalServerTracks.isNotEmpty()) {
                    _tracks.update { current -> (finalServerTracks + current).distinctBy { it.ratingKey.ifBlank { it.id } } }
                }
                if (mergedServerAlbums.isNotEmpty()) {
                    _albums.update { current -> (mergedServerAlbums + current).distinctBy { it.ratingKey.ifBlank { it.id } } }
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
            if (album.isLocalDevice || album.isJellyfin) {
                return
            }
            viewModelScope.launch(Dispatchers.IO) {
                val active = _activeAccount.value
                val hasMultipleServers = dao.getAllServers().size > 1
                val dbAlbumTracks = (if (active != null) {
                    dao.getTracksForAlbum(active.id, album.ratingKey, album.title)
                } else {
                    emptyList()
                }).ifEmpty {
                    if (hasMultipleServers && active != null) emptyList() else dao.getAllTracksForAlbum(album.ratingKey, album.title)
                }.map { it.toModel() }.filterNot { it.isLocalDevice }

                val cachedAlbumTracks = (if (active != null) {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracksForServer(active.id, 150)
                } else {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                })
                    .filter {
                        it.parentRatingKey == album.ratingKey ||
                            it.album.equals(album.title, ignoreCase = true)
                    }
                var mergedAlbumTracks = (dbAlbumTracks + cachedAlbumTracks).distinctBy { it.ratingKey.ifBlank { it.id } }

                // On-demand fetch from Plex when opening an album discovered via live whole-library search
                if (mergedAlbumTracks.isEmpty() && active != null &&
                    !isOfflineBrowseMode.value && _isNetworkAvailable.value &&
                    active.serverUrl.isNotBlank() && active.token.isNotBlank() &&
                    album.ratingKey.isNotBlank() && !album.ratingKey.startsWith("album_")
                ) {
                    val primarySection = active.selectedSectionIds.firstOrNull()
                        ?: active.availableSections.firstOrNull()?.first
                        ?: "1"
                    val liveAlbumTracks = withTimeoutOrNull(4_500L) {
                        plexClient.getTracks(
                            serverUrl = active.serverUrl,
                            token = active.token,
                            sectionId = primarySection,
                            albumRatingKey = album.ratingKey
                        )
                    }.orEmpty()
                    if (liveAlbumTracks.isNotEmpty()) {
                        runCatching {
                            dao.upsertIndexedTracks(liveAlbumTracks.map { it.toIndexedEntity(active.id, primarySection) })
                        }
                        mergedAlbumTracks = liveAlbumTracks.distinctBy { it.ratingKey.ifBlank { it.id } }
                    }
                }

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
                // Pull latest server userRating for this album if online and no local pending override exists
                if (active != null && active.serverUrl.isNotBlank() && active.token.isNotBlank() &&
                    !isOfflineBrowseMode.value && _isNetworkAvailable.value && album.ratingKey.isNotBlank() &&
                    !album.ratingKey.startsWith("album_") &&
                    ratingSyncQueue.getPendingForServer(active.id).none { it.ratingKey == album.ratingKey }
                ) {
                    val serverRating = plexClient.fetchItemUserRating(active.serverUrl, active.token, album.ratingKey)
                    if (serverRating != null && serverRating != album.userRating) {
                        dao.updateIndexedAlbumRating(album.ratingKey, serverRating)
                        _albums.update { list ->
                            mapListIfChanged(list) { if (it.ratingKey == album.ratingKey || it.id == album.id) it.copy(userRating = serverRating) else it }
                        }
                        _selectedAlbum.update { sel ->
                            if (sel != null && (sel.ratingKey == album.ratingKey || sel.id == album.id)) sel.copy(userRating = serverRating) else sel
                        }
                    }
                }
            }
        }
    }

    /**
     * Navigates directly from the Now Playing screen to the [track]'s artist detail view.
     */
    fun navigateToArtistForTrack(track: Track) {
        navigateToArtistByName(
            artistName = track.artist,
            fallbackThumbUrl = track.artistThumbUrl.ifBlank { track.thumbUrl }
        )
    }

    /**
     * Navigates directly to an artist detail view by [artistName] (from Albums tab, Album Detail, or Now Playing).
     */
    fun navigateToArtistByName(artistName: String, fallbackThumbUrl: String = "") {
        val cleanName = artistName.trim()
        if (cleanName.isEmpty()) return
        val existingArtist = _artists.value.firstOrNull {
            it.name.equals(cleanName, ignoreCase = true)
        } ?: Artist(
            id = "artist_${cleanName.lowercase().replace(" ", "_")}",
            ratingKey = "artist_${cleanName.lowercase().replace(" ", "_")}",
            name = cleanName,
            thumbUrl = fallbackThumbUrl,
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
                if (album.isLocalDevice || album.isJellyfin) {
                    val sourcePool = if (album.isJellyfin) _jellyfinTracks.value else _localTracks.value
                    val fallbackSourceId = if (album.isJellyfin) album.sourceId else LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID
                    val matches = sourcePool.filter {
                        it.parentRatingKey == album.ratingKey ||
                            (it.album.equals(album.title, ignoreCase = true) &&
                                (album.artist.isBlank() || it.artist.equals(album.artist, ignoreCase = true)))
                    }.ifEmpty {
                        dao.getTracksForAlbum(
                            fallbackSourceId,
                            album.ratingKey,
                            album.title
                        ).map { it.toModel() }
                    }
                    return@withContext matches
                        .distinctBy { it.ratingKey.ifBlank { it.id } }
                        .sortedWith(compareBy<Track> { it.trackIndex }.thenBy { it.title })
                }

                val active = _activeAccount.value
                val hasMultipleServers = dao.getAllServers().size > 1
                val dbAlbumTracks = (if (active != null) {
                    dao.getTracksForAlbum(active.id, album.ratingKey, album.title)
                } else {
                    emptyList()
                }).ifEmpty {
                    if (hasMultipleServers && active != null) emptyList() else dao.getAllTracksForAlbum(album.ratingKey, album.title)
                }.map { it.toModel() }.filterNot { it.isLocalDevice }

                val cachedAlbumTracks = (if (active != null) {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracksForServer(active.id, 150)
                } else {
                    offlineMetadataRepository.getCachedRecentlyPlayedTracks(150)
                })
                    .filter {
                        it.parentRatingKey == album.ratingKey ||
                            it.album.equals(album.title, ignoreCase = true)
                    }
                val inMemoryMatches = (_tracks.value + _recentlyAddedTracks.value)
                    .filter {
                        !it.isLocalDevice && (it.parentRatingKey == album.ratingKey ||
                            it.album.equals(album.title, ignoreCase = true))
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
                com.example.data.player.AlbumTrackDeduplicator.selectDefaultBestQualityTracks(resolved)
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

        val liveCurrent = playbackState.value.currentTrack
        val authoritativeTrack = when {
            liveCurrent != null && matchesTrack(liveCurrent) -> liveCurrent
            else -> wholeLibraryIndex.value.firstOrNull(::matchesTrack)
                ?: tracks.value.firstOrNull(::matchesTrack)
                ?: track
        }
        val targetRating = com.example.model.PlexRating.toggleFavoriteRating(
            currentPlexRating = authoritativeTrack.userRating,
            currentIsFavorite = authoritativeTrack.isFavorite
        )
        rateTrack(authoritativeTrack, targetRating)
        if (authoritativeTrack.isJellyfin) {
            val isNowFavorite = targetRating >= 8f
            viewModelScope.launch(Dispatchers.IO) {
                jellyfinLibraryProvider.setItemFavorite(
                    sourceId = authoritativeTrack.sourceId,
                    itemKey = authoritativeTrack.ratingKey.ifBlank { authoritativeTrack.id },
                    isFavorite = isNowFavorite
                )
            }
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
     * Rates a [track] using the official Plex 0..10 half-star scale (0f clears the rating),
     * updates UI and Room immediately, and syncs to Plex Media Server via `PUT /:/rate`.
     * If offline or the server is unreachable, queues the update for automatic retry on reconnect.
     */
    fun rateTrack(track: Track, newPlexRating: Float) {
        plexRatingController.rateTrack(track, newPlexRating)
    }

    fun rateAlbum(album: Album, newPlexRating: Float) {
        plexRatingController.rateAlbum(album, newPlexRating)
    }

    fun rateArtist(artist: Artist, newPlexRating: Float) {
        plexRatingController.rateArtist(artist, newPlexRating)
    }

    fun flushPendingPlexRatings() {
        plexRatingController.flushPendingRatings()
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
                val cfg = _serverConfig.value

                // Hybrid Sonic Sage enrichment: fetch Plex Sonic /nearest & ListenBrainz similar artists for prompt seeds
                val seedTracks = com.example.data.player.SonicAdventureEngine.findPromptSeedTracks(
                    prompt = userQuery,
                    allTracks = pool,
                    limit = 3
                )
                val (sonicNeighbors, lbSimilarArtists) = coroutineScope {
                    val sonicDeferred = if (cfg.serverUrl.isNotBlank() && cfg.token.isNotBlank()) {
                        seedTracks.map { seed ->
                            async(Dispatchers.IO) {
                                withTimeoutOrNull(4_500L) {
                                    plexClient.fetchSonicallySimilarTracks(
                                        serverUrl = cfg.serverUrl,
                                        token = cfg.token,
                                        ratingKey = seed.ratingKey.ifBlank { seed.id },
                                        limit = 20
                                    )
                                } ?: emptyList()
                            }
                        }
                    } else emptyList()

                    val lbDeferred = seedTracks.map { it.artist }.distinct().take(2).map { artist ->
                        async(Dispatchers.IO) {
                            withTimeoutOrNull(4_500L) {
                                openMusicIntelligenceClient.fetchSimilarArtists(artist, limit = 15)
                                    .map { it.name }
                            } ?: emptyList()
                        }
                    }
                    val sonicPool = sonicDeferred.awaitAll().flatten().distinctBy { it.ratingKey.ifBlank { it.id } }
                    val similarPool = lbDeferred.awaitAll().flatten().toSet()
                    sonicPool to similarPool
                }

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
                                if (sonicNeighbors.isNotEmpty()) append(" + Plex Sonic")
                            }
                            val baseResult = LibraryDistributionPromptEngine.generateDynamicPlaylistFromAiPlan(
                                userQuery = userQuery,
                                aiPlan = aiPlan,
                                providerLabel = label,
                                tracks = pool,
                                habits = habitsList,
                                previousDigest = evolvedDigest
                            )
                            if (sonicNeighbors.isNotEmpty() && baseResult.playlist.tracks.size < 25) {
                                val existingKeys = baseResult.playlist.tracks.map { it.ratingKey.ifBlank { it.id } }.toSet()
                                val extras = sonicNeighbors.filterNot { existingKeys.contains(it.ratingKey.ifBlank { it.id }) }.take(8)
                                val mergedTracks = baseResult.playlist.tracks + extras
                                baseResult.copy(
                                    playlist = baseResult.playlist.copy(
                                        tracks = mergedTracks,
                                        trackCount = mergedTracks.size,
                                        durationTotalMs = mergedTracks.sumOf { it.durationMs }
                                    )
                                )
                            } else {
                                baseResult
                            }
                        },
                        onFailure = { error ->
                            Log.w("ZuneViewModel", "OpenAI-compatible provider fallback to Hybrid Sonic Sage: ${error.message}")
                            buildHybridSageFallbackResult(
                                userQuery = userQuery,
                                pool = pool,
                                sonicNeighbors = sonicNeighbors,
                                similarArtists = lbSimilarArtists,
                                evolvedDigest = evolvedDigest
                            )
                        }
                    )
                } else {
                    buildHybridSageFallbackResult(
                        userQuery = userQuery,
                        pool = pool,
                        sonicNeighbors = sonicNeighbors,
                        similarArtists = lbSimilarArtists,
                        evolvedDigest = evolvedDigest
                    )
                }

                val sageBundle = com.example.data.player.SonicAdventureEngine.buildLocalHybridSonicSage(
                    prompt = userQuery,
                    allTracks = generated.playlist.tracks.ifEmpty { pool },
                    sonicNeighbors = sonicNeighbors,
                    similarArtists = lbSimilarArtists,
                    providerLabel = generated.providerUsedLabel,
                    targetSize = generated.playlist.tracks.size.coerceAtLeast(20)
                ).copy(
                    title = generated.playlist.title.lowercase(java.util.Locale.US),
                    tracks = generated.playlist.tracks
                )

                val savedAiPlaylist = playlistSyncController.saveGeneratedAiPlaylist(generated.playlist)

                _libraryDistributionDigest.value = generated.digest
                _lastGeneratedAiPlaylist.value = generated.copy(playlist = savedAiPlaylist)
                _lastSonicSageBundle.value = sageBundle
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

    private fun buildHybridSageFallbackResult(
        userQuery: String,
        pool: List<Track>,
        sonicNeighbors: List<Track>,
        similarArtists: Set<String>,
        evolvedDigest: LibraryDistributionDigest
    ): GeneratedAiPlaylistResult {
        val providerLabel = when {
            sonicNeighbors.isNotEmpty() && similarArtists.isNotEmpty() -> "Plex Sonic + ListenBrainz Sage"
            sonicNeighbors.isNotEmpty() -> "Plex Sonic Sage"
            similarArtists.isNotEmpty() -> "ListenBrainz + Local Sage"
            else -> "Local Sonic Sage"
        }
        val bundle = com.example.data.player.SonicAdventureEngine.buildLocalHybridSonicSage(
            prompt = userQuery,
            allTracks = pool,
            sonicNeighbors = sonicNeighbors,
            similarArtists = similarArtists,
            providerLabel = providerLabel
        )
        val playlist = Playlist(
            id = "sonic-sage-${System.currentTimeMillis()}",
            title = userQuery.trim().ifBlank { "Sonic Sage Mix" },
            description = bundle.reasonLine,
            trackCount = bundle.tracks.size,
            durationTotalMs = bundle.tracks.sumOf { it.durationMs },
            thumbUrl = bundle.tracks.firstOrNull()?.thumbUrl.orEmpty(),
            tracks = bundle.tracks,
            isAiGenerated = true,
            aiPrompt = userQuery,
            aiProviderLabel = providerLabel,
            updatedAtMs = System.currentTimeMillis()
        )
        val multiArtistCount = bundle.tracks.count {
            it.artist.contains(",") || it.artist.contains("&") || it.artist.contains("feat", ignoreCase = true)
        }
        val filterSpec = com.example.data.player.EvolvedAiPlaylistFilterSpec(
            rawQuery = userQuery,
            title = playlist.title,
            description = playlist.description,
            matchedArtists = bundle.tracks.map { it.artist }.distinct().take(6),
            matchedCollaborators = emptyList(),
            includeMultiArtistCredits = true,
            multiArtistTargetShare = 0.35,
            matchedGenres = bundle.tracks.map { it.genre }.filter { it.isNotBlank() }.distinct().take(4),
            matchedDecades = emptyList(),
            moodKeywords = emptyList(),
            preferFavoritesAndLowSkip = true,
            compressedDigestHeader = evolvedDigest.schemaVersion,
            evolvedPromptUsed = userQuery
        )
        return GeneratedAiPlaylistResult(
            playlist = playlist,
            filterSpec = filterSpec,
            digest = evolvedDigest,
            soloTrackCount = (bundle.tracks.size - multiArtistCount).coerceAtLeast(0),
            multiArtistTrackCount = multiArtistCount,
            participatingCollaborators = emptyList(),
            providerUsedLabel = providerLabel
        )
    }

    /**
     * Auto-refreshes Spotify-style Smart Playlists (Time-of-Day Flow, Release Radar, Sonic Discovery,
     * On Repeat, Time Capsule) using an instant local pass followed by live Plex Sonic `/nearest`
     * and zero-setup ListenBrainz Fresh Releases / Similar Artists enrichment.
     */
    fun refreshSmartPlaylists(forceRefresh: Boolean = false) {
        val allPool = (_wholeLibraryIndex.value + _tracks.value + _recentlyAddedTracks.value + _recentlyPlayedTracks.value)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
        if (allPool.isEmpty()) return

        val nowMs = System.currentTimeMillis()
        val currentHour = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
            .get(java.util.Calendar.HOUR_OF_DAY)

        if (!forceRefresh && !com.example.data.player.SmartPlaylistEngine.needsAutoRefresh(
                existing = _smartPlaylists.value,
                currentHour24 = currentHour,
                lastLibraryTrackCount = lastSmartPlaylistLibraryCount,
                currentLibraryTrackCount = allPool.size,
                nowMs = nowMs
            )
        ) {
            return
        }

        smartPlaylistRefreshJob?.cancel()
        smartPlaylistRefreshJob = viewModelScope.launch(Dispatchers.Default) {
            _isRefreshingSmartPlaylists.value = true
            try {
                val trackByKey = allPool.associateBy { it.ratingKey.ifBlank { it.id } }
                val favTracks = favoriteTracksFlow.value.mapNotNull { fav ->
                    trackByKey[fav.ratingKey] ?: Track(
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
                val history = playHistoryFlow.value
                val recentAdded = _recentlyAddedTracks.value

                // Pass 1: Instant local pass so Home renders generative Smart Playlists with 0ms wait
                val initialBundles = com.example.data.player.SmartPlaylistEngine.buildSmartPlaylists(
                    allTracks = allPool,
                    recentlyAddedTracks = recentAdded,
                    playHistory = history,
                    favoriteTracks = favTracks,
                    currentHour24 = currentHour,
                    nowMs = nowMs
                )
                _smartPlaylists.value = initialBundles
                lastSmartPlaylistLibraryCount = allPool.size

                // Pass 2: Parallel Plex Sonic + zero-setup ListenBrainz/MusicBrainz enrichment
                val seedTracks = (favTracks.take(2) + _recentlyPlayedTracks.value.take(2) + allPool.take(1))
                    .distinctBy { it.ratingKey.ifBlank { it.id } }
                    .take(3)
                val seedArtists = (favTracks.map { it.artist } + history.take(15).map { it.artist } + allPool.take(5).map { it.artist })
                    .map { it.trim() }
                    .filter { it.isNotBlank() && !it.equals("Various Artists", ignoreCase = true) }
                    .distinct()
                    .take(3)

                val cfg = _serverConfig.value
                val sonicMap = LinkedHashMap<String, List<Track>>()
                val similarMap = LinkedHashMap<String, List<String>>()
                var freshReleases: List<com.example.data.remote.FreshReleaseEntry> = emptyList()

                coroutineScope {
                    val freshDeferred = async(Dispatchers.IO) {
                        withTimeoutOrNull(6_000L) {
                            openMusicIntelligenceClient.fetchFreshReleases(days = 30, forceRefresh = forceRefresh)
                        } ?: emptyList()
                    }
                    val sonicDeferreds = if (cfg.serverUrl.isNotBlank() && cfg.token.isNotBlank()) {
                        seedTracks.map { seed ->
                            val seedKey = seed.ratingKey.ifBlank { seed.id }
                            seedKey to async(Dispatchers.IO) {
                                withTimeoutOrNull(5_000L) {
                                    plexClient.fetchSonicallySimilarTracks(
                                        serverUrl = cfg.serverUrl,
                                        token = cfg.token,
                                        ratingKey = seedKey,
                                        limit = 25
                                    )
                                } ?: emptyList()
                            }
                        }
                    } else emptyList()

                    val similarDeferreds = seedArtists.map { artistName ->
                        artistName to async(Dispatchers.IO) {
                            withTimeoutOrNull(7_000L) {
                                openMusicIntelligenceClient.fetchSimilarArtists(
                                    artistName = artistName,
                                    limit = 18,
                                    forceRefresh = forceRefresh
                                ).map { it.name }
                            } ?: emptyList()
                        }
                    }

                    freshReleases = freshDeferred.await()
                    sonicDeferreds.forEach { (key, deferred) ->
                        val neighbors = deferred.await()
                        if (neighbors.isNotEmpty()) sonicMap[key] = neighbors
                    }
                    similarDeferreds.forEach { (artist, deferred) ->
                        val sims = deferred.await()
                        if (sims.isNotEmpty()) similarMap[artist] = sims
                    }
                }

                if (sonicMap.isNotEmpty() || similarMap.isNotEmpty() || freshReleases.isNotEmpty()) {
                    val enrichedBundles = com.example.data.player.SmartPlaylistEngine.buildSmartPlaylists(
                        allTracks = allPool,
                        recentlyAddedTracks = recentAdded,
                        playHistory = history,
                        favoriteTracks = favTracks,
                        sonicNeighborsBySeed = sonicMap,
                        similarArtistsBySeed = similarMap,
                        freshReleases = freshReleases,
                        currentHour24 = currentHour,
                        nowMs = System.currentTimeMillis()
                    )
                    _smartPlaylists.value = enrichedBundles
                }
            } catch (e: Exception) {
                Log.w("ZuneViewModel", "Smart playlist enrichment failed gracefully: ${e.message}")
            } finally {
                _isRefreshingSmartPlaylists.value = false
            }
        }
    }

    /**
     * Updates the persisted Plex device name (`X-Plex-Device-Name`) shown in Plex Authorized
     * Devices and new-device login alerts.
     */
    fun updatePlexDeviceName(newName: String) {
        val updated = PlexServerStorage.setCustomDeviceName(getApplication(), newName)
        _plexDeviceName.value = updated
        _connectionStatusMessage.value = "Plex device name set to $updated"
    }

    /**
     * Generates and persists a fresh unique `Zune-<Word>-<4Hex>` Plex device name.
     */
    fun regeneratePlexDeviceName() {
        val updated = PlexServerStorage.regenerateDeviceName(getApplication())
        _plexDeviceName.value = updated
        _connectionStatusMessage.value = "Generated new Plex device name: $updated"
    }

    /**
     * Opens / initializes the Sonic Adventure track picker with page 0 of the full library
     * (local SQLite index + Plex server pagination), without any artificial cap.
     */
    fun openSonicAdventurePicker() = sonicAdventurePickerController.open()

    /**
     * Searches the full Plex library (server `/hubs/search` + `/library/sections/{id}/all?type=10`
     * + complete local Room index) for Sonic Adventure anchor tracks with pagination support.
     */
    fun onSonicAdventureSearchQueryChanged(query: String) =
        sonicAdventurePickerController.onSearchQueryChanged(query)

    /**
     * Loads the next page of tracks as the user scrolls in the Sonic Adventure track picker.
     */
    fun loadMoreSonicAdventureCandidates() = sonicAdventurePickerController.loadMore()

    /**
     * Opens / initializes the Playlist Editor track picker backed by full Plex server + Room SQLite search.
     */
    fun openPlaylistEditorPicker() = playlistEditorPickerController.open()

    /**
     * Searches the entire Plex library for tracks to add inside the Playlist Editor.
     */
    fun onPlaylistEditorSearchQueryChanged(query: String) =
        playlistEditorPickerController.onSearchQueryChanged(query)

    /**
     * Loads additional pages of matching or browsed tracks while scrolling in the Playlist Editor.
     */
    fun loadMorePlaylistEditorCandidates() = playlistEditorPickerController.loadMore()

    /**
     * Builds a multi-anchor Sonic Adventure using the original Plex / Plexamp algorithm:
     * 1. Queries Plex Media Server `GET /library/sections/{sectionId}/computePath?startID=...&endID=...`
     *    for every consecutive pair of anchors.
     * 2. Only if a leg has no `computePath` result, falls back to Plex Sonic `/nearest` neighbors.
     * Requires Sonic Analysis to be enabled on the connected Plex server.
     */
    fun buildSonicAdventure(anchors: List<Track>) {
        if (anchors.size < 2) return
        val cap = _sonicCapabilityState.value
        if (!cap.isGuestDjEnabled) {
            postQueueFeedback(
                cap.detailMessage.ifBlank {
                    "Add a device music folder or connect a Plex server to build a Sonic Adventure."
                }
            )
            return
        }
        val pool = (wholeLibraryIndex.value + tracks.value + recentlyAddedTracks.value + _recentlyPlayedTracks.value)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
        viewModelScope.launch(Dispatchers.Default) {
            _isBuildingSonicAdventure.value = true
            try {
                val sonicDataSource = resolveHybridSonicDataSource()
                val computedPaths = LinkedHashMap<String, List<Track>>()
                val sonicByAnchor = LinkedHashMap<String, List<Track>>()

                // 1. Source-routed Sonic Adventure path per consecutive anchor pair
                coroutineScope {
                    val pairJobs = (0 until anchors.lastIndex).map { idx ->
                        val startKey = anchors[idx].ratingKey.ifBlank { anchors[idx].id }
                        val endKey = anchors[idx + 1].ratingKey.ifBlank { anchors[idx + 1].id }
                        val pairKey = "$startKey->$endKey"
                        pairKey to async(Dispatchers.IO) {
                            withTimeoutOrNull(8_000L) {
                                sonicDataSource.fetchSonicPath(
                                    startRatingKey = startKey,
                                    endRatingKey = endKey,
                                    maxBridgeTracks = 16
                                )
                            } ?: emptyList()
                        }
                    }
                    pairJobs.forEach { (pairKey, job) ->
                        val path = job.await()
                        if (path.isNotEmpty()) {
                            computedPaths[pairKey] = path
                        }
                    }
                }

                // 2. For any leg where computePath returned empty, query source-routed nearest neighbors
                val missingEndpoints = LinkedHashSet<String>()
                for (idx in 0 until anchors.lastIndex) {
                    val startKey = anchors[idx].ratingKey.ifBlank { anchors[idx].id }
                    val endKey = anchors[idx + 1].ratingKey.ifBlank { anchors[idx + 1].id }
                    if (computedPaths["$startKey->$endKey"].isNullOrEmpty()) {
                        missingEndpoints.add(startKey)
                        missingEndpoints.add(endKey)
                    }
                }
                if (missingEndpoints.isNotEmpty()) {
                    coroutineScope {
                        val sonicJobs = missingEndpoints.map { key ->
                            key to async(Dispatchers.IO) {
                                withTimeoutOrNull(5_000L) {
                                    sonicDataSource.fetchNearestTracks(
                                        ratingKey = key,
                                        limit = 30
                                    )
                                } ?: emptyList()
                            }
                        }
                        sonicJobs.forEach { (key, job) ->
                            val items = job.await()
                            if (items.isNotEmpty()) sonicByAnchor[key] = items
                        }
                    }
                }

                val bundle = com.example.data.player.SonicAdventureEngine.buildSonicAdventure(
                    anchors = anchors,
                    allTracks = pool,
                    computedPathsByPairKey = computedPaths,
                    sonicNeighborsByAnchorKey = sonicByAnchor,
                    similarArtistsByAnchorArtist = emptyMap(),
                    stepsPerBridge = 4
                )
                _sonicAdventureResult.value = bundle
            } finally {
                _isBuildingSonicAdventure.value = false
            }
        }
    }

    fun clearSonicAdventureResult() {
        _sonicAdventureResult.value = null
    }

    fun saveSmartPlaylistAsPermanent(bundle: com.example.model.SmartPlaylistBundle) {
        if (bundle.tracks.isEmpty()) return
        val displayTitle = bundle.title.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(java.util.Locale.US) else ch.toString()
        }
        createCustomPlaylist(
            title = displayTitle,
            description = bundle.reasonLine,
            tracks = bundle.tracks
        )
        postQueueFeedback("Saved \"$displayTitle\" to Playlists")
    }

    /**
     * Synchronizes playlists bidirectionally with the active Plex Media Server via [PlaylistSyncController].
     */
    fun syncPlaylistsWithPlex(manualUserRequest: Boolean = false) {
        playlistSyncController.syncWithPlex(manualUserRequest = manualUserRequest)
    }

    /**
     * Retries syncing a playlist that entered [Playlist.SYNC_STATE_ERROR].
     */
    fun retryFailedPlaylistSync(playlistId: String) {
        playlistSyncController.retryFailedPlaylistSync(playlistId)
    }

    /**
     * Discards failed offline mutations for [playlistId] and restores server state.
     */
    fun discardFailedPlaylistChanges(playlistId: String) {
        playlistSyncController.discardFailedPlaylistChanges(playlistId)
    }

    /**
     * Edits any playlist (including AI-generated lists and Plex-synced playlists),
     * persists changes immediately in Room SQLite, and syncs to Plex (or queues offline).
     */
    fun updatePlaylist(
        playlistId: String,
        title: String,
        description: String,
        tracks: List<Track>
    ) {
        playlistSyncController.updatePlaylist(
            playlistId = playlistId,
            title = title,
            description = description,
            tracks = tracks,
            onPlaylistUpdated = { updated ->
                _lastGeneratedAiPlaylist.update { current ->
                    if (current != null && current.playlist.id == playlistId) {
                        current.copy(playlist = updated)
                    } else {
                        current
                    }
                }
            }
        )
    }

    /**
     * Adds [track] directly to the playlist identified by [playlistId], persists immediately
     * into Room SQLite, and syncs the addition to Plex Media Server (or queues it offline).
     */
    fun addTrackToPlaylist(playlistId: String, track: Track) {
        playlistSyncController.addTrackToPlaylist(
            playlistId = playlistId,
            track = track,
            catalogPool = _wholeLibraryIndex.value.ifEmpty { _tracks.value },
            fallbackTracks = _tracks.value,
            onToggleFavorite = { toggleFavorite(it) },
            onPlaylistUpdated = { updated ->
                _lastGeneratedAiPlaylist.update { current ->
                    if (current != null && current.playlist.id == playlistId) {
                        current.copy(playlist = updated)
                    } else {
                        current
                    }
                }
            }
        )
    }

    /**
     * Removes the track matching [trackKey] directly from the playlist identified by [playlistId],
     * updates Room SQLite immediately, and removes the item on Plex (or queues it offline).
     */
    fun removeTrackFromPlaylist(playlistId: String, trackKey: String) {
        playlistSyncController.removeTrackFromPlaylist(
            playlistId = playlistId,
            trackKey = trackKey,
            onToggleFavorite = { toggleFavorite(it) },
            onPlaylistUpdated = { updated ->
                _lastGeneratedAiPlaylist.update { current ->
                    if (current != null && current.playlist.id == playlistId) {
                        current.copy(playlist = updated)
                    } else {
                        current
                    }
                }
            }
        )
    }

    /**
     * Deletes any playlist locally in Room immediately and deletes it from Plex Media Server
     * (or queues remote deletion when offline).
     */
    fun deletePlaylist(playlistId: String) {
        playlistSyncController.deletePlaylist(
            playlistId = playlistId,
            onPlaylistDeleted = { deletedId ->
                _lastGeneratedAiPlaylist.update { current ->
                    if (current != null && current.playlist.id == deletedId) null else current
                }
            }
        )
    }

    /**
     * Creates and persists a brand-new user playlist in Room SQLite and syncs it to Plex
     * Media Server (or queues creation offline when unreachable).
     */
    fun createCustomPlaylist(
        title: String,
        description: String,
        tracks: List<Track>
    ): Playlist {
        return playlistSyncController.createCustomPlaylist(
            title = title,
            description = description,
            tracks = tracks,
            catalogPool = _wholeLibraryIndex.value.ifEmpty { _tracks.value }
        )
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
        youtubeSearchJob?.cancel()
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
