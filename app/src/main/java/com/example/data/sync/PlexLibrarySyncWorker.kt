package com.example.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.data.local.AppDatabase
import com.example.data.local.PlexDao
import com.example.data.local.PlexServerEntity
import com.example.data.local.PlexServerStorage
import com.example.data.local.toIndexedEntity
import com.example.data.remote.OnlineArtworkClient
import com.example.data.remote.PlexApiClient
import com.example.model.Album
import com.example.model.Artist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * WorkManager [CoroutineWorker] and shared delta/full sync engine that scans and indexes the
 * selected music libraries of the active Plex Media Server account into the local Room SQLite
 * database while keeping [PlexServerStorage] synchronized.
 *
 * Key capabilities:
 * - Explicit internet connectivity verification before attempting network sync.
 * - Exponential backoff retry support (`Result.retry()`) on transient connectivity or server errors.
 * - Fast `addedAt:desc` Delta Sync pass that picks up newly added music on the server on the first
 *   page without rescanning unchanged catalog items.
 * - Preserves resolved Internet cover artwork across syncs and enriches missing album/artist/song
 *   covers into the local Room cache.
 */
class PlexLibrarySyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val db = AppDatabase.getDatabase(appContext)
    private val dao = db.plexDao()
    private val serverStorage = PlexServerStorage(appContext)
    private val plexClient = PlexApiClient()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            OnlineArtworkClient.initialize(applicationContext)
            val serverIdInput = inputData.getString(KEY_SERVER_ID).orEmpty()
            val serverUrlInput = inputData.getString(KEY_SERVER_URL).orEmpty()
            val tokenInput = inputData.getString(KEY_TOKEN).orEmpty()
            val sectionsInput = inputData.getString(KEY_SECTIONS).orEmpty()
            val clearPreviousIndex = inputData.getBoolean(KEY_CLEAR_PREVIOUS_INDEX, false)
            val deltaOnly = inputData.getBoolean(KEY_DELTA_ONLY, false)
            val nightOnly = inputData.getBoolean(KEY_NIGHT_ONLY, false)

            // Check whether any Plex server is configured before verifying connectivity
            val fallbackServer = dao.getActiveServer()
                ?: serverStorage.getActiveServer()
                ?: dao.getAllServers().firstOrNull()
            val effectiveServerId = serverIdInput.trim().ifEmpty { fallbackServer?.id.orEmpty() }
            val effectiveServerUrl = serverUrlInput.trim().ifEmpty { fallbackServer?.serverUrl.orEmpty() }
            val effectiveToken = tokenInput.trim().ifEmpty { fallbackServer?.token.orEmpty() }

            if (effectiveServerId.isBlank() || effectiveServerUrl.isBlank() || effectiveToken.isBlank()) {
                return@withContext Result.success(
                    workDataOf(
                        KEY_STATUS_MESSAGE to "Sync skipped: no active Plex server account configured",
                        KEY_COMPLETED_AT to System.currentTimeMillis()
                    )
                )
            }

            // Enforce night-only window (12:00 AM - 6:00 AM) for background sync jobs
            if (nightOnly && !PlexSyncScheduler.isWithinNightSyncWindow()) {
                return@withContext Result.success(
                    workDataOf(
                        KEY_STATUS_MESSAGE to "Background sync deferred to night hours (12:00 AM – 6:00 AM)",
                        KEY_SERVER_ID to effectiveServerId,
                        KEY_COMPLETED_AT to System.currentTimeMillis()
                    )
                )
            }

            // Explicitly verify active internet connectivity before attempting a sync
            if (!PlexSyncScheduler.hasActiveInternetConnection(applicationContext)) {
                val offlineMsg = "Sync deferred: waiting for active internet connectivity"
                setProgress(workDataOf(KEY_STATUS_MESSAGE to offlineMsg))
                return@withContext if (runAttemptCount < MAX_SYNC_RETRY_ATTEMPTS) {
                    Result.retry()
                } else {
                    Result.failure(
                        workDataOf(
                            KEY_STATUS_MESSAGE to offlineMsg,
                            KEY_SERVER_ID to effectiveServerId
                        )
                    )
                }
            }

            val outcome = performServerSync(
                dao = dao,
                serverStorage = serverStorage,
                plexClient = plexClient,
                serverIdInput = serverIdInput,
                serverUrlInput = serverUrlInput,
                tokenInput = tokenInput,
                sectionsInput = sectionsInput,
                clearPreviousIndex = clearPreviousIndex,
                deltaOnly = deltaOnly,
                enrichArtworkInline = false,
                onProgress = { progress ->
                    setProgress(
                        workDataOf(
                            KEY_STATUS_MESSAGE to progress.statusMessage,
                            KEY_SERVER_ID to progress.serverId,
                            KEY_INDEXED_COUNT to progress.indexedCount,
                            KEY_ESTIMATED_TOTAL to progress.estimatedTotal,
                            KEY_ARTISTS_COUNT to progress.artistsCount,
                            KEY_ALBUMS_COUNT to progress.albumsCount,
                            KEY_DELTA_NEW_COUNT to progress.deltaNewTracksCount
                        )
                    )
                }
            )

            if (outcome.skipped) {
                return@withContext Result.success(
                    workDataOf(
                        KEY_STATUS_MESSAGE to outcome.statusMessage,
                        KEY_COMPLETED_AT to System.currentTimeMillis()
                    )
                )
            }

            if (!outcome.success) {
                return@withContext if (runAttemptCount < MAX_SYNC_RETRY_ATTEMPTS) {
                    Result.retry()
                } else {
                    Result.failure(
                        workDataOf(
                            KEY_STATUS_MESSAGE to outcome.statusMessage,
                            KEY_SERVER_ID to outcome.serverId,
                            KEY_INDEXED_COUNT to outcome.indexedCount
                        )
                    )
                }
            }

            runCatching {
                withTimeoutOrNull(15_000L) {
                    enrichMissingArtworkFromInternet(dao, maxArtists = 10, maxAlbums = 12, maxTracks = 12)
                }
                com.example.data.local.OfflineCacheBackupManager(applicationContext).saveSnapshot(dao)
                val activeServer = dao.getServerById(outcome.serverId) ?: dao.getActiveServer()
                if (activeServer != null) {
                    val warmTracks = dao.getTracksDeltaForServer(activeServer.id, 400, 0).map { it.toModel() }
                    val warmAlbums = dao.getAlbumsDeltaForServer(activeServer.id, 200, 0).map { it.toModel() }
                    val warmArtists = dao.getArtistsDeltaForServer(activeServer.id, 160, 0).map { it.toModel() }
                    val warmRecentAlbums = dao.getRecentlyAddedAlbumsForServer(activeServer.id, 60).map { it.toModel() }
                    val warmRecentTracks = dao.getRecentlyAddedTracksForServer(activeServer.id, 60).map { it.toModel() }
                    val warmRecentPlayed = dao.getCachedRecentlyPlayedMetadataForServer(activeServer.id, 60).map { it.toModel() }
                    val totalAlbums = dao.getAlbumsCountForServer(activeServer.id).coerceAtLeast(warmAlbums.size)
                    val totalArtists = dao.getArtistsCountForServer(activeServer.id).coerceAtLeast(warmArtists.size)
                    com.example.data.local.SmartLibraryWarmStartCache(applicationContext).saveSnapshot(
                        server = com.example.data.local.SmartLibraryWarmStartCache.ServerMetaSnapshot(
                            serverId = activeServer.id,
                            serverName = activeServer.name,
                            serverUrl = activeServer.serverUrl,
                            selectedSectionIds = activeServer.selectedSectionIds,
                            availableSectionsJson = activeServer.availableSectionsJson,
                            lastSyncedAt = activeServer.lastSyncedAt,
                            backgroundSyncEnabled = activeServer.backgroundSyncEnabled,
                            hasMusicLibraries = activeServer.selectedSectionIds.isNotBlank() || warmTracks.isNotEmpty()
                        ),
                        totalIndexedTracks = outcome.indexedCount.coerceAtLeast(warmTracks.size),
                        totalIndexedAlbums = totalAlbums,
                        totalIndexedArtists = totalArtists,
                        tracks = warmTracks,
                        albums = warmAlbums,
                        artists = warmArtists,
                        recentlyAddedAlbums = warmRecentAlbums,
                        recentlyAddedTracks = warmRecentTracks,
                        recentlyPlayedTracks = warmRecentPlayed
                    )
                }
                LyricsPrefetchScheduler.enqueueFavoriteAlbumsLyricsPrefetch(applicationContext)
            }

            Result.success(
                workDataOf(
                    KEY_STATUS_MESSAGE to outcome.statusMessage,
                    KEY_SERVER_ID to outcome.serverId,
                    KEY_INDEXED_COUNT to outcome.indexedCount,
                    KEY_ESTIMATED_TOTAL to outcome.estimatedTotal,
                    KEY_ARTISTS_COUNT to outcome.artistsCount,
                    KEY_ALBUMS_COUNT to outcome.albumsCount,
                    KEY_DELTA_NEW_COUNT to outcome.deltaNewTracksCount,
                    KEY_COMPLETED_AT to outcome.completedAt
                )
            )
        } catch (e: Exception) {
            if (runAttemptCount < MAX_SYNC_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure(
                    workDataOf(
                        KEY_STATUS_MESSAGE to "Sync error: ${e.localizedMessage ?: "Unknown error"}"
                    )
                )
            }
        }
    }

    data class SyncProgress(
        val statusMessage: String,
        val serverId: String,
        val indexedCount: Int,
        val estimatedTotal: Int,
        val artistsCount: Int,
        val albumsCount: Int,
        val deltaNewTracksCount: Int = 0
    )

    data class SyncOutcome(
        val success: Boolean,
        val skipped: Boolean = false,
        val statusMessage: String,
        val serverId: String = "",
        val indexedCount: Int = 0,
        val estimatedTotal: Int = 0,
        val artistsCount: Int = 0,
        val albumsCount: Int = 0,
        val deltaNewTracksCount: Int = 0,
        val usedFastDeltaPath: Boolean = false,
        val hasMusicLibraries: Boolean = true,
        val completedAt: Long = 0L,
        val isPartialSync: Boolean = false
    )

    companion object {
        const val KEY_SERVER_ID = "key_server_id"
        const val KEY_SERVER_URL = "key_server_url"
        const val KEY_TOKEN = "key_token"
        const val KEY_SECTIONS = "key_sections"
        const val KEY_CLEAR_PREVIOUS_INDEX = "key_clear_previous_index"
        const val KEY_DELTA_ONLY = "key_delta_only"
        const val KEY_NIGHT_ONLY = "key_night_only"

        const val KEY_STATUS_MESSAGE = "key_status_message"
        const val KEY_INDEXED_COUNT = "key_indexed_count"
        const val KEY_ESTIMATED_TOTAL = "key_estimated_total"
        const val KEY_ARTISTS_COUNT = "key_artists_count"
        const val KEY_ALBUMS_COUNT = "key_albums_count"
        const val KEY_DELTA_NEW_COUNT = "key_delta_new_count"
        const val KEY_COMPLETED_AT = "key_completed_at"

        const val MAX_SYNC_RETRY_ATTEMPTS = 3

        private val syncMutex = Mutex()

        /**
         * Enriches up to [maxArtists] and [maxAlbums] missing artwork entries in Room using
         * [OnlineArtworkClient] so newly synced items without Plex covers get Internet artwork
         * saved directly into the local cache.
         */
        suspend fun enrichMissingArtworkFromInternet(
            dao: PlexDao,
            maxArtists: Int = 20,
            maxAlbums: Int = 25,
            maxTracks: Int = 25
        ) {
            runCatching {
                val missingArtists = dao.getArtistsWithMissingArtwork(maxArtists)
                for (artist in missingArtists) {
                    val url = OnlineArtworkClient.getCachedArtistArtwork(artist.name)
                        ?: OnlineArtworkClient.fetchArtistArtwork(artist.name)
                    if (!url.isNullOrBlank()) {
                        dao.saveResolvedArtistArtworkEverywhere(
                            artistRatingKey = artist.ratingKey,
                            artistName = artist.name,
                            thumbUrl = url
                        )
                    }
                }

                val missingAlbums = dao.getAlbumsWithMissingArtwork(maxAlbums)
                for (album in missingAlbums) {
                    val resolved = OnlineArtworkClient.fetchAlbumArtwork(album.title, album.artist)
                    if (resolved != null && resolved.coverUrl.isNotBlank()) {
                        dao.saveResolvedAlbumArtworkEverywhere(
                            albumRatingKey = album.ratingKey,
                            albumTitle = album.title,
                            artistName = album.artist,
                            thumbUrl = resolved.coverUrl,
                            artistThumbUrl = resolved.artistUrl
                        )
                    }
                }

                val missingTracks = dao.getTracksWithMissingArtwork(maxTracks)
                for (track in missingTracks) {
                    val resolved = OnlineArtworkClient.fetchTrackArtwork(track.title, track.artist, track.album)
                    if (resolved != null && resolved.coverUrl.isNotBlank()) {
                        dao.saveResolvedTrackArtworkEverywhere(
                            trackRatingKey = track.ratingKey,
                            albumTitle = track.album,
                            artistName = track.artist,
                            thumbUrl = resolved.coverUrl,
                            artistThumbUrl = resolved.artistUrl
                        )
                    }
                }
            }
        }

        /**
         * Executes an incremental delta or full Plex server music catalog sync into Room SQLite
         * and synchronizes server metadata with [PlexServerStorage].
         *
         * When the server already has presynced tracks in Room and [clearPreviousIndex] is false,
         * Phase 0 executes a fast `addedAt:desc` delta sync that immediately picks up newly added
         * tracks, albums, and artists on the very first page without re-downloading unchanged items.
         */
        suspend fun performServerSync(
            dao: PlexDao,
            serverStorage: PlexServerStorage,
            plexClient: PlexApiClient,
            serverIdInput: String = "",
            serverUrlInput: String = "",
            tokenInput: String = "",
            sectionsInput: String = "",
            clearPreviousIndex: Boolean = false,
            deltaOnly: Boolean = false,
            forceFullScan: Boolean = false,
            triggerServerRefresh: Boolean = false,
            enrichArtworkInline: Boolean = false,
            onProgress: suspend (SyncProgress) -> Unit = {}
        ): SyncOutcome = syncMutex.withLock {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val roomActive = dao.getActiveServer()
                val storageActive = serverStorage.getActiveServer()
                val fallbackServer = roomActive ?: storageActive ?: dao.getAllServers().firstOrNull()

                if (roomActive == null && storageActive != null) {
                    dao.upsertServer(storageActive)
                    dao.setActiveServer(storageActive.id)
                }

                val serverId = serverIdInput.trim().ifEmpty { fallbackServer?.id.orEmpty() }
                val hadServerRecordAtStart = serverId.isNotBlank() && (
                    dao.getServerById(serverId) != null ||
                        serverStorage.getAllServers().any { it.id == serverId }
                    )
                val rawUrl = serverUrlInput.trim().ifEmpty { fallbackServer?.serverUrl.orEmpty() }
                val rawToken = tokenInput.trim().ifEmpty { fallbackServer?.token.orEmpty() }
                val (extractedUrl, extractedToken) = PlexApiClient.extractUrlAndToken(rawUrl, rawToken)
                var serverUrl = extractedUrl
                var token = extractedToken
                val sectionsString = sectionsInput.trim().ifEmpty { fallbackServer?.selectedSectionIds.orEmpty() }

                if (serverId.isBlank() || serverUrl.isBlank() || token.isBlank()) {
                    return@withContext SyncOutcome(
                        success = false,
                        skipped = true,
                        statusMessage = "Sync skipped: no active Plex server account configured"
                    )
                }

                OnlineArtworkClient.updateActivePlexCredentials(serverUrl, token)

                // Consolidate any orphaned records from previous serverId variations before counting
                runCatching { dao.consolidateOrphanedLibraryToServer(serverId) }

                val existingTracksCount = dao.getTrackCountForServer(serverId)
                    .coerceAtLeast(dao.getTotalIndexedTracksCount())
                val existingAlbumsCount = dao.getAlbumsCountForServer(serverId)
                    .coerceAtLeast(dao.getTotalIndexedAlbumsCount())
                val existingArtistsCount = dao.getArtistsCountForServer(serverId)
                    .coerceAtLeast(dao.getTotalIndexedArtistsCount())

                onProgress(
                    SyncProgress(
                        statusMessage = if (deltaOnly) "Delta sync: checking Plex server for new music..." else "Connecting to Plex server...",
                        serverId = serverId,
                        indexedCount = existingTracksCount,
                        estimatedTotal = existingTracksCount,
                        artistsCount = existingArtistsCount,
                        albumsCount = existingAlbumsCount
                    )
                )

                var connResult = plexClient.testConnection(serverUrl, token)
                currentCoroutineContext().ensureActive()
                if (hadServerRecordAtStart && dao.getServerById(serverId) == null) {
                    return@withContext SyncOutcome(
                        success = false,
                        skipped = true,
                        statusMessage = "Sync cancelled: server was disconnected",
                        serverId = serverId
                    )
                }
                if (connResult.success && connResult.resolvedUrl.isNotBlank() && connResult.resolvedUrl != serverUrl) {
                    serverUrl = connResult.resolvedUrl
                    val existingEntity = dao.getServerById(serverId)
                    if (existingEntity != null) {
                        val healed = existingEntity.copy(
                            serverUrl = serverUrl,
                            token = token,
                            name = connResult.serverName.ifBlank { existingEntity.name }
                        )
                        dao.upsertServer(healed)
                        serverStorage.saveServer(healed)
                    }
                }

                // If direct connection failed, attempt to auto-discover updated LAN/remote server URI via plex.tv in parallel
                if (!connResult.success && connResult.musicSections.isEmpty()) {
                    val discovered = plexClient.discoverPlexServers(token)
                    currentCoroutineContext().ensureActive()
                    val orderedCandidates = discovered.sortedByDescending {
                        it.clientIdentifier == serverId ||
                            it.name.equals(fallbackServer?.name, ignoreCase = true)
                    }
                    for (resource in orderedCandidates) {
                        currentCoroutineContext().ensureActive()
                        val candidateToken = resource.accessToken.ifBlank { token }
                        val probed = plexClient.probeCandidateUrls(resource.candidateUris, candidateToken)
                        if (probed != null && probed.second.success) {
                            serverUrl = probed.first
                            token = candidateToken
                            connResult = probed.second
                            val existingEntity = dao.getServerById(serverId)
                            if (existingEntity != null) {
                                val healed = existingEntity.copy(
                                    serverUrl = serverUrl,
                                    token = token,
                                    name = connResult.serverName.ifBlank { existingEntity.name }
                                )
                                dao.upsertServer(healed)
                                serverStorage.saveServer(healed)
                            }
                            break
                        }
                    }
                }

                currentCoroutineContext().ensureActive()
                if (hadServerRecordAtStart && dao.getServerById(serverId) == null) {
                    return@withContext SyncOutcome(
                        success = false,
                        skipped = true,
                        statusMessage = "Sync cancelled: server was disconnected",
                        serverId = serverId
                    )
                }

                OnlineArtworkClient.updateActivePlexCredentials(serverUrl, token)

                if (!connResult.success && connResult.musicSections.isEmpty()) {
                    val preservedMsg = if (existingTracksCount > 0) {
                        " • Preserved $existingTracksCount presynced songs in Room"
                    } else {
                        ""
                    }
                    return@withContext SyncOutcome(
                        success = false,
                        statusMessage = "Resync failed: ${connResult.errorMessage ?: "Server unreachable"}$preservedMsg",
                        serverId = serverId,
                        indexedCount = existingTracksCount,
                        estimatedTotal = existingTracksCount,
                        artistsCount = existingArtistsCount,
                        albumsCount = existingAlbumsCount
                    )
                }

                // Update available music sections in both Room and SharedPreferences (including empty "[]" to heal stale non-music sections)
                val availableSectionIds = connResult.musicSections.map { it.first }
                if (connResult.success) {
                    val serialized = PlexServerEntity.serializeSections(connResult.musicSections)
                    dao.updateServerAvailableSections(serverId, serialized)
                    serverStorage.updateAvailableSections(serverId, serialized)
                }

                // If the connected server exposes NO Music libraries, stop cleanly and report this state
                // instead of falling back to section "1" (which may be Movies or TV Shows).
                if (connResult.success && availableSectionIds.isEmpty()) {
                    val completedAt = System.currentTimeMillis()
                    dao.updateServerSelectedSections(serverId, "")
                    serverStorage.updateSelectedSections(serverId, "")
                    dao.updateServerLastSynced(serverId, completedAt)
                    serverStorage.updateLastSynced(serverId, completedAt)

                    val serverLabel = (dao.getServerById(serverId)?.name ?: fallbackServer?.name)
                        ?.takeIf { it.isNotBlank() && !it.equals("Plex Library", ignoreCase = true) }
                        ?: connResult.serverName
                            .takeIf { it.isNotBlank() && !it.equals("Plex Library", ignoreCase = true) }
                        ?: "this Plex server"
                    val nonMusicSummary = connResult.nonMusicSections
                        .map { it.second }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(4)
                        .joinToString(", ")
                    val noMusicMsg = if (nonMusicSummary.isNotBlank()) {
                        "No Music library found on $serverLabel (only non-music libraries detected: $nonMusicSummary). Add or share a Music library in Plex, or switch servers."
                    } else {
                        "No Music library found on $serverLabel. Add a Music library in Plex to load your music."
                    }

                    return@withContext SyncOutcome(
                        success = true,
                        statusMessage = noMusicMsg,
                        serverId = serverId,
                        indexedCount = 0,
                        estimatedTotal = 0,
                        artistsCount = 0,
                        albumsCount = 0,
                        deltaNewTracksCount = 0,
                        usedFastDeltaPath = false,
                        hasMusicLibraries = false,
                        completedAt = completedAt
                    )
                }

                // Validate selected sections against actual music sections on the server
                val requestedSections = sectionsString.split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }

                val validRequestedSections = if (availableSectionIds.isNotEmpty()) {
                    requestedSections.filter { it in availableSectionIds }
                } else {
                    requestedSections
                }

                val sectionsToScan = when {
                    validRequestedSections.isNotEmpty() -> validRequestedSections
                    availableSectionIds.isNotEmpty() -> {
                        val healedSectionsStr = availableSectionIds.joinToString(",")
                        dao.updateServerSelectedSections(serverId, healedSectionsStr)
                        serverStorage.updateSelectedSections(serverId, healedSectionsStr)
                        availableSectionIds
                    }
                    requestedSections.isNotEmpty() -> requestedSections
                    else -> listOf("1")
                }

                if (triggerServerRefresh) {
                    onProgress(
                        SyncProgress(
                            statusMessage = "Refreshing Plex library sections & checking for updates...",
                            serverId = serverId,
                            indexedCount = existingTracksCount,
                            estimatedTotal = existingTracksCount,
                            artistsCount = existingArtistsCount,
                            albumsCount = existingAlbumsCount
                        )
                    )
                    for (sec in sectionsToScan) {
                        currentCoroutineContext().ensureActive()
                        runCatching {
                            withTimeoutOrNull(5_000L) {
                                plexClient.refreshLibrarySection(serverUrl, token, sec)
                            }
                        }
                    }
                }

                val favoriteKeys = dao.getFavoriteRatingKeys().toHashSet()
                val habitsByKey = dao.getAllListeningHabits().associateBy { it.ratingKey }

                // Snapshot existing non-empty artwork in Room so sync never overwrites resolved Internet covers with blank
                val existingArtistArtByKey = HashMap<String, String>()
                val existingArtistArtByName = HashMap<String, String>()
                runCatching {
                    for (art in dao.getArtistsWithNonEmptyArtwork(serverId)) {
                        existingArtistArtByKey[art.ratingKey] = art.thumbUrl
                        existingArtistArtByName[art.name.trim().lowercase()] = art.thumbUrl
                    }
                }
                val existingAlbumArtByKey = HashMap<String, String>()
                val existingAlbumArtByTitle = HashMap<String, String>()
                runCatching {
                    for (alb in dao.getAlbumsWithNonEmptyArtwork(serverId)) {
                        existingAlbumArtByKey[alb.ratingKey] = alb.thumbUrl
                        existingAlbumArtByTitle["${alb.artist.trim().lowercase()}|${alb.title.trim().lowercase()}"] = alb.thumbUrl
                    }
                }
                val existingTrackArtByKey = HashMap<String, Pair<String, String>>()
                runCatching {
                    for (trk in dao.getTracksWithNonEmptyArtwork(serverId)) {
                        existingTrackArtByKey[trk.ratingKey] = trk.thumbUrl to trk.artistThumbUrl
                    }
                }

                fun enrichArtistArtwork(artist: Artist): Artist {
                    val validServerThumb = artist.thumbUrl.takeIf { it.isNotBlank() && !OnlineArtworkClient.hasServerUrlFailed(it) }
                    val resolvedThumb = validServerThumb
                        ?: OnlineArtworkClient.getCachedArtistArtwork(artist.name)
                        ?: existingArtistArtByKey[artist.ratingKey]
                        ?: existingArtistArtByName[artist.name.trim().lowercase()]
                        ?: artist.thumbUrl
                    if (resolvedThumb.isNotBlank()) {
                        existingArtistArtByKey[artist.ratingKey] = resolvedThumb
                        existingArtistArtByName[artist.name.trim().lowercase()] = resolvedThumb
                    }
                    return if (resolvedThumb != artist.thumbUrl) artist.copy(thumbUrl = resolvedThumb) else artist
                }

                fun enrichAlbumArtwork(album: Album): Album {
                    val validServerThumb = album.thumbUrl.takeIf { it.isNotBlank() && !OnlineArtworkClient.hasServerUrlFailed(it) }
                    val resolvedThumb = validServerThumb
                        ?: OnlineArtworkClient.getCachedAlbumArtwork(album.artist, album.title)
                        ?: existingAlbumArtByKey[album.ratingKey]
                        ?: existingAlbumArtByTitle["${album.artist.trim().lowercase()}|${album.title.trim().lowercase()}"]
                        ?: existingArtistArtByName[album.artist.trim().lowercase()]
                        ?: album.thumbUrl
                    if (resolvedThumb.isNotBlank()) {
                        existingAlbumArtByKey[album.ratingKey] = resolvedThumb
                        existingAlbumArtByTitle["${album.artist.trim().lowercase()}|${album.title.trim().lowercase()}"] = resolvedThumb
                    }
                    return if (resolvedThumb != album.thumbUrl) album.copy(thumbUrl = resolvedThumb) else album
                }

                fun enrichTrackArtwork(trk: com.example.model.Track): com.example.model.Track {
                    val prevPair = existingTrackArtByKey[trk.ratingKey]
                    val validServerThumb = trk.thumbUrl.takeIf { it.isNotBlank() && !OnlineArtworkClient.hasServerUrlFailed(it) }
                    val validServerArtistThumb = trk.artistThumbUrl.takeIf { it.isNotBlank() && !OnlineArtworkClient.hasServerUrlFailed(it) }

                    val resolvedThumb = validServerThumb
                        ?: OnlineArtworkClient.getCachedTrackArtwork(trk.artist, trk.album, trk.title)
                        ?: prevPair?.first?.takeIf { it.isNotBlank() }
                        ?: existingAlbumArtByKey[trk.parentRatingKey]
                        ?: existingAlbumArtByTitle["${trk.artist.trim().lowercase()}|${trk.album.trim().lowercase()}"]
                        ?: existingArtistArtByName[trk.artist.trim().lowercase()]
                        ?: trk.thumbUrl

                    val resolvedArtistThumb = validServerArtistThumb
                        ?: OnlineArtworkClient.getCachedArtistArtwork(trk.artist)
                        ?: prevPair?.second?.takeIf { it.isNotBlank() }
                        ?: existingArtistArtByName[trk.artist.trim().lowercase()]
                        ?: resolvedThumb

                    return trk.copy(
                        thumbUrl = resolvedThumb,
                        artistThumbUrl = resolvedArtistThumb
                    )
                }

                // =========================================================================
                // PHASE 0: FAST INCREMENTAL DELTA SYNC (Newest Music First via addedAt:desc)
                // =========================================================================
                val hasCompletedFullSyncBefore =
                    (dao.getServerById(serverId)?.lastSyncedAt ?: fallbackServer?.lastSyncedAt ?: 0L) > 0L
                var deltaNewTracksTotal = 0
                var allSectionsSatisfiedByDelta = !clearPreviousIndex && existingTracksCount > 0 && hasCompletedFullSyncBefore

                if (!clearPreviousIndex && existingTracksCount > 0 && hasCompletedFullSyncBefore) {
                    for (sec in sectionsToScan) {
                        val existingSectionKeys = dao.getTrackRatingKeysForSection(serverId, sec).toHashSet()
                        val maxTrackAddedAt = dao.getMaxTrackAddedAtForSection(serverId, sec)

                        // 0a. Quickly pull newest artists sorted by addedAt:desc
                        val recentArtists = plexClient.getRecentlyAddedArtists(
                            serverUrl = serverUrl,
                            token = token,
                            sectionId = sec,
                            limit = 60
                        )
                        if (recentArtists.isNotEmpty()) {
                            dao.upsertIndexedArtists(
                                recentArtists.map { enrichArtistArtwork(it).toIndexedEntity(serverId, sec) }
                            )
                        }

                        // 0b. Quickly pull newest albums sorted by addedAt:desc
                        val recentAlbums = plexClient.getRecentlyAddedAlbums(
                            serverUrl = serverUrl,
                            token = token,
                            sectionId = sec,
                            limit = 60
                        )
                        if (recentAlbums.isNotEmpty()) {
                            dao.upsertIndexedAlbums(
                                recentAlbums.map { enrichAlbumArtwork(it).toIndexedEntity(serverId, sec) }
                            )
                        }

                        // 0c. Quickly pull newest tracks sorted by addedAt:desc up to the watermark
                        val deltaResult = plexClient.getDeltaTracks(
                            serverUrl = serverUrl,
                            token = token,
                            sectionId = sec,
                            sinceAddedAt = maxTrackAddedAt,
                            existingRatingKeys = existingSectionKeys,
                            pageSize = 250,
                            onDeltaBatch = { deltaBatch, _, serverTotal ->
                                if (deltaBatch.isNotEmpty()) {
                                    val enrichedDelta = deltaBatch.map { trk ->
                                        val habit = habitsByKey[trk.ratingKey]
                                        enrichTrackArtwork(
                                            trk.copy(
                                                isFavorite = trk.isFavorite || favoriteKeys.contains(trk.ratingKey),
                                                viewCount = maxOf(trk.viewCount, habit?.playCount ?: 0),
                                                lastViewedAt = maxOf(trk.lastViewedAt, habit?.lastPlayedAt ?: 0L),
                                                skipCount = maxOf(trk.skipCount, habit?.skipCount ?: 0),
                                                lastSkippedAt = maxOf(trk.lastSkippedAt, habit?.lastSkippedAt ?: 0L)
                                            )
                                        )
                                    }
                                    dao.upsertIndexedTracks(enrichedDelta.map { it.toIndexedEntity(serverId, sec) })

                                    val newKeysInBatch = enrichedDelta.count { !existingSectionKeys.contains(it.ratingKey) }
                                    deltaNewTracksTotal += newKeysInBatch.coerceAtLeast(enrichedDelta.size)
                                    for (trk in enrichedDelta) {
                                        existingSectionKeys.add(trk.ratingKey)
                                    }
                                }

                                val currentTracksCount = existingSectionKeys.size.coerceAtLeast(existingTracksCount)
                                val currentAlbumsCount = dao.getAlbumsCountForServer(serverId).coerceAtLeast(existingAlbumsCount)
                                val currentArtistsCount = dao.getArtistsCountForServer(serverId).coerceAtLeast(existingArtistsCount)
                                onProgress(
                                    SyncProgress(
                                        statusMessage = if (deltaNewTracksTotal > 0) {
                                            "Delta sync: added $deltaNewTracksTotal new songs ($currentTracksCount total)..."
                                        } else {
                                            "Checking Plex library ($currentTracksCount / ${serverTotal.coerceAtLeast(currentTracksCount)} songs)..."
                                        },
                                        serverId = serverId,
                                        indexedCount = currentTracksCount,
                                        estimatedTotal = serverTotal.coerceAtLeast(currentTracksCount),
                                        artistsCount = currentArtistsCount,
                                        albumsCount = currentAlbumsCount,
                                        deltaNewTracksCount = deltaNewTracksTotal
                                    )
                                )
                            }
                        )

                        val sectionCountAfterDelta = dao.getTrackCountForSection(serverId, sec)
                        val sectionComplete = deltaResult.reachedWatermark &&
                            sectionCountAfterDelta > 0 &&
                            (deltaResult.serverTotalTracks <= 0 || sectionCountAfterDelta >= deltaResult.serverTotalTracks)
                        if (!sectionComplete) {
                            allSectionsSatisfiedByDelta = false
                        }
                    }

                    dao.backfillAlbumsFromTracks(serverId)
                    dao.backfillArtistsFromTracks(serverId)

                    val currentAlbumsTotal = dao.getAlbumsCountForServer(serverId)
                    val currentArtistsTotal = dao.getArtistsCountForServer(serverId)

                    if (!forceFullScan && allSectionsSatisfiedByDelta && currentAlbumsTotal > 0 && currentArtistsTotal > 0) {
                        currentCoroutineContext().ensureActive()
                        if (enrichArtworkInline) {
                            withTimeoutOrNull(15_000L) {
                                enrichMissingArtworkFromInternet(dao, maxArtists = 15, maxAlbums = 20, maxTracks = 20)
                            }
                        }

                        val completedAt = System.currentTimeMillis()
                        dao.syncRecentlyPlayedMetadataCacheFromIndexedTracks(serverId, completedAt)
                        dao.pruneUnplayedVisitedTracksFromMetadataCache()
                        dao.syncListeningHabitsFromRecentlyPlayedCache(completedAt)

                        runCatching {
                            withTimeoutOrNull(15_000L) {
                                val playlistSyncRepo = com.example.data.repository.PlaylistSyncRepository(
                                    dao = dao,
                                    plexClient = plexClient,
                                    offlineMetadataRepository = com.example.data.repository.OfflineMetadataCacheRepository(
                                        plexDao = dao
                                    )
                                )
                                playlistSyncRepo.syncPlaylistsWithPlex(serverId, serverUrl, token)
                            }
                        }

                        if (hadServerRecordAtStart && dao.getServerById(serverId) == null) {
                            return@withContext SyncOutcome(
                                success = false,
                                skipped = true,
                                statusMessage = "Sync cancelled: server was disconnected",
                                serverId = serverId
                            )
                        }
                        dao.updateServerLastSynced(serverId, completedAt)
                        serverStorage.updateLastSynced(serverId, completedAt)

                        val finalTrackCount = dao.getTrackCountForServer(serverId)
                            .coerceAtLeast(dao.getTotalIndexedTracksCount())
                        val finalAlbumCount = dao.getAlbumsCountForServer(serverId)
                            .coerceAtLeast(dao.getTotalIndexedAlbumsCount())
                        val finalArtistCount = dao.getArtistsCountForServer(serverId)
                            .coerceAtLeast(dao.getTotalIndexedArtistsCount())

                        val summaryMessage = if (deltaNewTracksTotal > 0) {
                            "Delta sync complete: +$deltaNewTracksTotal new songs ($finalTrackCount songs, $finalAlbumCount albums, $finalArtistCount artists)"
                        } else {
                            "Delta sync up to date: $finalTrackCount songs, $finalAlbumCount albums, $finalArtistCount artists cached in Room"
                        }

                        return@withContext SyncOutcome(
                            success = true,
                            statusMessage = summaryMessage,
                            serverId = serverId,
                            indexedCount = finalTrackCount,
                            estimatedTotal = finalTrackCount,
                            artistsCount = finalArtistCount,
                            albumsCount = finalAlbumCount,
                            deltaNewTracksCount = deltaNewTracksTotal,
                            usedFastDeltaPath = true,
                            completedAt = completedAt
                        )
                    }
                }

                // =========================================================================
                // PHASE 1-3: FULL CATALOG SCAN (Initial Sync, Clean Rebuild, or Deep Reconcile)
                // =========================================================================
                var hasClearedOldArtists = false
                var hasClearedOldAlbums = false
                var hasClearedOldTracks = false

                suspend fun clearOldArtistsOnceIfNeeded() {
                    if (clearPreviousIndex && !hasClearedOldArtists) {
                        hasClearedOldArtists = true
                        dao.clearArtistsForServer(serverId)
                    }
                }

                suspend fun clearOldAlbumsOnceIfNeeded() {
                    if (clearPreviousIndex && !hasClearedOldAlbums) {
                        hasClearedOldAlbums = true
                        dao.clearAlbumsForServer(serverId)
                    }
                }

                suspend fun clearOldTracksOnceIfNeeded() {
                    if (clearPreviousIndex && !hasClearedOldTracks) {
                        hasClearedOldTracks = true
                        dao.clearTracksForServer(serverId)
                    }
                }

                // Fast initial track seed when starting from 0 tracks so Sonic Mixes, Recently Added,
                // and Recently Played populate immediately before full Artist/Album scans finish.
                var seededTracksCount = existingTracksCount
                if (existingTracksCount == 0 || clearPreviousIndex) {
                    for (sec in sectionsToScan) {
                        runCatching {
                            val quickRecentAdded = plexClient.getRecentlyAddedTracks(
                                serverUrl = serverUrl,
                                token = token,
                                sectionId = sec,
                                limit = 60
                            )
                            val quickRecentPlayed = plexClient.getRecentlyPlayedTracks(
                                serverUrl = serverUrl,
                                token = token,
                                sectionId = sec,
                                limit = 50
                            )
                            val seedBatch = (quickRecentAdded + quickRecentPlayed)
                                .distinctBy { it.ratingKey.ifBlank { it.id } }
                            if (seedBatch.isNotEmpty()) {
                                clearOldTracksOnceIfNeeded()
                                val enrichedSeed = seedBatch.map { trk ->
                                    val habit = habitsByKey[trk.ratingKey]
                                    enrichTrackArtwork(
                                        trk.copy(
                                            isFavorite = trk.isFavorite || favoriteKeys.contains(trk.ratingKey),
                                            viewCount = maxOf(trk.viewCount, habit?.playCount ?: 0),
                                            lastViewedAt = maxOf(trk.lastViewedAt, habit?.lastPlayedAt ?: 0L),
                                            skipCount = maxOf(trk.skipCount, habit?.skipCount ?: 0),
                                            lastSkippedAt = maxOf(trk.lastSkippedAt, habit?.lastSkippedAt ?: 0L)
                                        )
                                    )
                                }
                                dao.upsertIndexedTracks(enrichedSeed.map { it.toIndexedEntity(serverId, sec) })
                                seededTracksCount = dao.getTrackCountForServer(serverId).coerceAtLeast(enrichedSeed.size)
                                deltaNewTracksTotal += enrichedSeed.size
                                onProgress(
                                    SyncProgress(
                                        statusMessage = "Seeded ${enrichedSeed.size} tracks for Sonic Mixes & Quickplay...",
                                        serverId = serverId,
                                        indexedCount = seededTracksCount,
                                        estimatedTotal = seededTracksCount,
                                        artistsCount = existingArtistsCount,
                                        albumsCount = existingAlbumsCount,
                                        deltaNewTracksCount = deltaNewTracksTotal
                                    )
                                )
                            }
                        }
                    }
                }

                // 1. Scan & Index All Artists across selected music sections
                val accumulatedArtists = LinkedHashMap<String, Artist>()
                for (sec in sectionsToScan) {
                    onProgress(
                        SyncProgress(
                            statusMessage = "Syncing artists (library section $sec)...",
                            serverId = serverId,
                            indexedCount = seededTracksCount,
                            estimatedTotal = seededTracksCount,
                            artistsCount = accumulatedArtists.size.coerceAtLeast(existingArtistsCount),
                            albumsCount = existingAlbumsCount,
                            deltaNewTracksCount = deltaNewTracksTotal
                        )
                    )
                    val secArtists = plexClient.getArtists(serverUrl, token, sec)
                    if (secArtists.isNotEmpty()) {
                        clearOldArtistsOnceIfNeeded()
                        val enrichedArtists = secArtists.map { enrichArtistArtwork(it) }
                        dao.upsertIndexedArtists(enrichedArtists.map { it.toIndexedEntity(serverId, sec) })
                        for (art in enrichedArtists) {
                            accumulatedArtists[art.ratingKey] = art
                        }
                    }
                }

                // 2. Scan & Index All Albums across selected music sections
                val accumulatedAlbums = LinkedHashMap<String, Album>()
                for (sec in sectionsToScan) {
                    onProgress(
                        SyncProgress(
                            statusMessage = "Syncing albums (${accumulatedArtists.size.coerceAtLeast(existingArtistsCount)} artists indexed)...",
                            serverId = serverId,
                            indexedCount = existingTracksCount,
                            estimatedTotal = existingTracksCount,
                            artistsCount = accumulatedArtists.size.coerceAtLeast(existingArtistsCount),
                            albumsCount = accumulatedAlbums.size.coerceAtLeast(existingAlbumsCount),
                            deltaNewTracksCount = deltaNewTracksTotal
                        )
                    )
                    val secAlbums = plexClient.getAlbums(serverUrl, token, sec)
                    if (secAlbums.isNotEmpty()) {
                        clearOldAlbumsOnceIfNeeded()
                        val enrichedAlbums = secAlbums.map { enrichAlbumArtwork(it) }
                        dao.upsertIndexedAlbums(enrichedAlbums.map { it.toIndexedEntity(serverId, sec) })
                        for (alb in enrichedAlbums) {
                            accumulatedAlbums[alb.ratingKey] = alb
                        }
                    }
                }

                // 3. Scan & Index All Tracks across selected music sections in 500-item streaming batches
                val preScanTrackKeys = if (clearPreviousIndex) emptySet() else dao.getTrackRatingKeysForServer(serverId).toHashSet()
                val seenTrackKeys = HashSet<String>()
                var totalIndexedTracks = 0
                var estimatedTotal = 0
                var anySectionIncomplete = false
                var reportedExpectedTotalAcrossSections = 0

                suspend fun indexSectionTracks(sec: String) {
                    val baseOffset = totalIndexedTracks
                    var sectionReportedTotal = 0
                    val secTracks = plexClient.getTracks(
                        serverUrl = serverUrl,
                        token = token,
                        sectionId = sec,
                        pageSize = 500,
                        onBatchStep = { newBatch, _, sectionTotal ->
                            clearOldTracksOnceIfNeeded()
                            if (sectionTotal > sectionReportedTotal) {
                                sectionReportedTotal = sectionTotal
                            }
                            val enrichedBatch = newBatch.map { trk ->
                                val habit = habitsByKey[trk.ratingKey]
                                enrichTrackArtwork(
                                    trk.copy(
                                        isFavorite = trk.isFavorite || favoriteKeys.contains(trk.ratingKey),
                                        viewCount = maxOf(trk.viewCount, habit?.playCount ?: 0),
                                        lastViewedAt = maxOf(trk.lastViewedAt, habit?.lastPlayedAt ?: 0L),
                                        skipCount = maxOf(trk.skipCount, habit?.skipCount ?: 0),
                                        lastSkippedAt = maxOf(trk.lastSkippedAt, habit?.lastSkippedAt ?: 0L)
                                    )
                                )
                            }
                            dao.upsertIndexedTracks(enrichedBatch.map { it.toIndexedEntity(serverId, sec) })
                            for (trk in enrichedBatch) {
                                if (!preScanTrackKeys.contains(trk.ratingKey) && !seenTrackKeys.contains(trk.ratingKey)) {
                                    deltaNewTracksTotal++
                                }
                                seenTrackKeys.add(trk.ratingKey)
                            }
                            totalIndexedTracks = seenTrackKeys.size
                            estimatedTotal = (baseOffset + sectionTotal).coerceAtLeast(totalIndexedTracks)
                            val currentAlbumsCount = accumulatedAlbums.size.coerceAtLeast(existingAlbumsCount)
                            val currentArtistsCount = accumulatedArtists.size.coerceAtLeast(existingArtistsCount)

                            onProgress(
                                SyncProgress(
                                    statusMessage = "Indexing songs ($totalIndexedTracks / $estimatedTotal)...",
                                    serverId = serverId,
                                    indexedCount = totalIndexedTracks,
                                    estimatedTotal = estimatedTotal,
                                    artistsCount = currentArtistsCount,
                                    albumsCount = currentAlbumsCount,
                                    deltaNewTracksCount = deltaNewTracksTotal
                                )
                            )
                        }
                    )

                    if (sectionReportedTotal > 0) {
                        reportedExpectedTotalAcrossSections += sectionReportedTotal
                    }
                    val sectionCountInRoom = dao.getTrackCountForSection(serverId, sec)
                    if (plexClient.lastTrackScanWasPartial ||
                        (sectionReportedTotal > 0 && sectionCountInRoom < (sectionReportedTotal * 98) / 100)
                    ) {
                        anySectionIncomplete = true
                    }

                    // Fallback: if section returned 0 tracks via type=10 despite having albums, scan album children
                    if (secTracks.isEmpty() && accumulatedAlbums.isNotEmpty()) {
                        for (album in accumulatedAlbums.values) {
                            val albTracks = plexClient.getTracks(
                                serverUrl = serverUrl,
                                token = token,
                                sectionId = sec,
                                albumRatingKey = album.ratingKey
                            )
                            if (albTracks.isNotEmpty()) {
                                clearOldTracksOnceIfNeeded()
                                val enriched = albTracks.map { trk ->
                                    val habit = habitsByKey[trk.ratingKey]
                                    enrichTrackArtwork(
                                        trk.copy(
                                            isFavorite = trk.isFavorite || favoriteKeys.contains(trk.ratingKey),
                                            viewCount = maxOf(trk.viewCount, habit?.playCount ?: 0),
                                            lastViewedAt = maxOf(trk.lastViewedAt, habit?.lastPlayedAt ?: 0L),
                                            skipCount = maxOf(trk.skipCount, habit?.skipCount ?: 0),
                                            lastSkippedAt = maxOf(trk.lastSkippedAt, habit?.lastSkippedAt ?: 0L)
                                        )
                                    )
                                }
                                dao.upsertIndexedTracks(enriched.map { it.toIndexedEntity(serverId, sec) })
                                for (trk in enriched) {
                                    if (!preScanTrackKeys.contains(trk.ratingKey) && !seenTrackKeys.contains(trk.ratingKey)) {
                                        deltaNewTracksTotal++
                                    }
                                    seenTrackKeys.add(trk.ratingKey)
                                }
                                totalIndexedTracks = seenTrackKeys.size
                                estimatedTotal = totalIndexedTracks
                                val currentAlbumsCount = accumulatedAlbums.size.coerceAtLeast(existingAlbumsCount)
                                val currentArtistsCount = accumulatedArtists.size.coerceAtLeast(existingArtistsCount)
                                onProgress(
                                    SyncProgress(
                                        statusMessage = "Deep-indexing album tracks ($totalIndexedTracks songs)...",
                                        serverId = serverId,
                                        indexedCount = totalIndexedTracks,
                                        estimatedTotal = estimatedTotal,
                                        artistsCount = currentArtistsCount,
                                        albumsCount = currentAlbumsCount,
                                        deltaNewTracksCount = deltaNewTracksTotal
                                    )
                                )
                            }
                        }
                    }
                }

                for (sec in sectionsToScan) {
                    indexSectionTracks(sec)
                }

                // If selected sections yielded 0 tracks, automatically scan any other available music sections
                val remainingMusicSections = availableSectionIds.filter { it !in sectionsToScan }
                if (seenTrackKeys.isEmpty() && remainingMusicSections.isNotEmpty()) {
                    val discoveredNonEmptySections = mutableListOf<String>()
                    for (sec in remainingMusicSections) {
                        val beforeCount = seenTrackKeys.size
                        val secArtists = plexClient.getArtists(serverUrl, token, sec)
                        if (secArtists.isNotEmpty()) {
                            dao.upsertIndexedArtists(secArtists.map { enrichArtistArtwork(it).toIndexedEntity(serverId, sec) })
                        }
                        val secAlbums = plexClient.getAlbums(serverUrl, token, sec)
                        if (secAlbums.isNotEmpty()) {
                            val enrichedAlbums = secAlbums.map { enrichAlbumArtwork(it) }
                            dao.upsertIndexedAlbums(enrichedAlbums.map { it.toIndexedEntity(serverId, sec) })
                            for (alb in enrichedAlbums) {
                                accumulatedAlbums[alb.ratingKey] = alb
                            }
                        }
                        indexSectionTracks(sec)
                        if (seenTrackKeys.size > beforeCount || secAlbums.isNotEmpty()) {
                            discoveredNonEmptySections.add(sec)
                        }
                    }
                    if (discoveredNonEmptySections.isNotEmpty()) {
                        val newSelectedStr = discoveredNonEmptySections.joinToString(",")
                        dao.updateServerSelectedSections(serverId, newSelectedStr)
                        serverStorage.updateSelectedSections(serverId, newSelectedStr)
                    }
                }

                // Synthesize albums/artists once after track indexing, cross-fill artwork, and enrich missing covers via Internet
                currentCoroutineContext().ensureActive()
                dao.backfillAlbumsFromTracks(serverId)
                dao.backfillArtistsFromTracks(serverId)
                runCatching { dao.propagateArtistLanguagesForServer(serverId) }
                if (enrichArtworkInline) {
                    withTimeoutOrNull(15_000L) {
                        enrichMissingArtworkFromInternet(dao, maxArtists = 25, maxAlbums = 30, maxTracks = 30)
                    }
                }

                val completedAt = System.currentTimeMillis()
                dao.syncRecentlyPlayedMetadataCacheFromIndexedTracks(serverId, completedAt)
                dao.pruneUnplayedVisitedTracksFromMetadataCache()
                dao.syncListeningHabitsFromRecentlyPlayedCache(completedAt)

                runCatching {
                    withTimeoutOrNull(15_000L) {
                        val playlistSyncRepo = com.example.data.repository.PlaylistSyncRepository(
                            dao = dao,
                            plexClient = plexClient,
                            offlineMetadataRepository = com.example.data.repository.OfflineMetadataCacheRepository(
                                plexDao = dao
                            )
                        )
                        playlistSyncRepo.syncPlaylistsWithPlex(serverId, serverUrl, token)
                    }
                }

                if (hadServerRecordAtStart && dao.getServerById(serverId) == null) {
                    return@withContext SyncOutcome(
                        success = false,
                        skipped = true,
                        statusMessage = "Sync cancelled: server was disconnected",
                        serverId = serverId
                    )
                }

                // Only stamp lastSyncedAt when the full scan finished without truncated pages;
                // leaving lastSyncedAt = 0L on partial scans ensures the next resume or pull-to-refresh
                // automatically finishes indexing the remaining tracks without wiping already-cached rows.
                val persistedLastSyncedAt = if (anySectionIncomplete) 0L else completedAt
                dao.updateServerLastSynced(serverId, persistedLastSyncedAt)
                serverStorage.updateLastSynced(serverId, persistedLastSyncedAt)

                val finalTrackCount = dao.getTrackCountForServer(serverId)
                    .coerceAtLeast(totalIndexedTracks)
                    .coerceAtLeast(dao.getTotalIndexedTracksCount())
                val finalAlbumCount = dao.getAlbumsCountForServer(serverId)
                    .coerceAtLeast(accumulatedAlbums.size)
                    .coerceAtLeast(dao.getTotalIndexedAlbumsCount())
                val finalArtistCount = dao.getArtistsCountForServer(serverId)
                    .coerceAtLeast(accumulatedArtists.size)
                    .coerceAtLeast(dao.getTotalIndexedArtistsCount())
                val finalEstimatedTotal = maxOf(
                    finalTrackCount,
                    estimatedTotal,
                    reportedExpectedTotalAcrossSections
                )

                val serverLabel = (dao.getServerById(serverId)?.name ?: fallbackServer?.name)
                    ?.takeIf { it.isNotBlank() && !it.equals("Plex Library", ignoreCase = true) }
                    ?: connResult.serverName
                        .takeIf { it.isNotBlank() && !it.equals("Plex Library", ignoreCase = true) }
                    ?: "your Plex server"

                val summaryMessage = when {
                    anySectionIncomplete ->
                        "Partially indexed $finalTrackCount / $finalEstimatedTotal songs — pull to refresh to finish"
                    finalTrackCount == 0 && finalAlbumCount == 0 && finalArtistCount == 0 ->
                        "No music found in your Music library on $serverLabel (0 songs)"
                    else ->
                        "Sync complete: $finalTrackCount songs, $finalAlbumCount albums, $finalArtistCount artists cached in Room"
                }

                SyncOutcome(
                    success = !anySectionIncomplete,
                    statusMessage = summaryMessage,
                    serverId = serverId,
                    indexedCount = finalTrackCount,
                    estimatedTotal = finalEstimatedTotal,
                    artistsCount = finalArtistCount,
                    albumsCount = finalAlbumCount,
                    deltaNewTracksCount = deltaNewTracksTotal,
                    usedFastDeltaPath = false,
                    hasMusicLibraries = true,
                    completedAt = persistedLastSyncedAt,
                    isPartialSync = anySectionIncomplete
                )
            }
        }
    }
}
