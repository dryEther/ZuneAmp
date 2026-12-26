package com.example.viewmodel

import com.example.data.local.PlexDao
import com.example.data.remote.PlexApiClient
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.model.SonicAdventurePickerState
import com.example.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Reusable full-library paginated track search & browse controller backed by:
 * 1. Instant local Room SQLite index (Plex + Local Device + Jellyfin) + in-memory library pool
 *    emitted immediately so Sonic Adventure never stalls on a spinner, AND
 * 2. Live Plex Media Server queries (`/hubs/search` + `/library/sections/{id}/all?type=10`)
 *    with strict cancellable timeouts and automatic pagination.
 *
 * Powers both Sonic Adventure anchor picking and Playlist Editor track selection without
 * any artificial in-memory cap.
 */
class PlexLibraryTrackPickerController(
    private val scope: CoroutineScope,
    private val plexClient: PlexApiClient,
    private val dao: PlexDao,
    private val serverConfigProvider: () -> PlexServerConfig,
    private val activeAccountProvider: () -> PlexAccount?,
    private val isOfflineProvider: () -> Boolean,
    private val inMemoryFallbackProvider: () -> List<Track>
) {
    private val _state = MutableStateFlow(SonicAdventurePickerState())
    val state: StateFlow<SonicAdventurePickerState> = _state.asStateFlow()

    private var pickerJob: Job? = null
    private var localOffset: Int = 0
    private var serverOffset: Int = 0
    private var localHasMore: Boolean = false
    private var serverHasMore: Boolean = false
    private var lastOpenAtMs: Long = 0L

    fun reset() {
        pickerJob?.cancel()
        pickerJob = null
        localOffset = 0
        serverOffset = 0
        localHasMore = false
        serverHasMore = false
        lastOpenAtMs = 0L
        _state.value = SonicAdventurePickerState()
    }

    fun open() {
        val now = System.currentTimeMillis()
        val current = _state.value
        if (current.query.isEmpty() &&
            (current.isLoading || current.tracks.isNotEmpty()) &&
            (now - lastOpenAtMs) < 600L
        ) {
            return
        }
        lastOpenAtMs = now
        pickerJob?.cancel()
        localOffset = 0
        serverOffset = 0
        localHasMore = false
        serverHasMore = false
        _state.value = SonicAdventurePickerState(
            query = "",
            tracks = emptyList(),
            totalCount = 0,
            isLoading = true,
            isLoadingMore = false,
            hasMore = false
        )
        loadPage(query = "", append = false, debounceMs = 0L)
    }

    fun onSearchQueryChanged(query: String) {
        val currentQuery = _state.value.query
        if (currentQuery == query && _state.value.tracks.isNotEmpty() && !_state.value.isLoading) return
        pickerJob?.cancel()
        localOffset = 0
        serverOffset = 0
        localHasMore = false
        serverHasMore = false
        _state.update {
            it.copy(
                query = query,
                isLoading = true,
                isLoadingMore = false,
                statusNote = null
            )
        }
        loadPage(
            query = query,
            append = false,
            debounceMs = if (query.isBlank()) 0L else 160L
        )
    }

    fun loadMore() {
        val current = _state.value
        if (current.isLoading || current.isLoadingMore || !current.hasMore) return
        _state.update { it.copy(isLoadingMore = true) }
        loadPage(
            query = current.query,
            append = true,
            debounceMs = 0L
        )
    }

    private fun loadPage(
        query: String,
        append: Boolean,
        debounceMs: Long
    ) {
        val pageSize = 100
        pickerJob = scope.launch(Dispatchers.IO) {
            try {
                if (debounceMs > 0L) delay(debounceMs)

                val trimmedQuery = query.trim()
                val cfg = serverConfigProvider()
                val active = activeAccountProvider()
                val sectionsList = (active?.selectedSectionIds?.toList().orEmpty()
                    .ifEmpty { cfg.selectedSectionIds.toList() }
                    .ifEmpty { active?.availableSections?.map { it.first }.orEmpty() })
                    .filter { it.isNotBlank() }
                    .distinct()
                val primarySectionId = sectionsList.firstOrNull().orEmpty()
                val canQueryServer = !isOfflineProvider() &&
                    cfg.serverUrl.isNotBlank() &&
                    cfg.token.isNotBlank() &&
                    primarySectionId.isNotBlank()

                val currentLocalOffset = if (append) localOffset else 0
                val currentServerOffset = if (append) serverOffset else 0

                // 1. Instant local Room SQLite + in-memory pool lookup (Plex + Local Device + Jellyfin)
                val (localBatch, localTotal) = fetchLocalPage(
                    activeServerId = active?.id,
                    sectionsList = sectionsList,
                    query = trimmedQuery,
                    limit = pageSize,
                    offset = currentLocalOffset
                )
                val localMore = localBatch.size >= pageSize && (currentLocalOffset + localBatch.size) < localTotal
                val inMemoryMatches = if (!append) {
                    filterInMemoryFallback(trimmedQuery)
                } else {
                    emptyList()
                }

                val existingBefore = if (append) _state.value.tracks else emptyList()
                val immediateMap = LinkedHashMap<String, Track>(
                    existingBefore.size + localBatch.size + inMemoryMatches.size
                )
                fun addUniqueTo(target: LinkedHashMap<String, Track>, items: List<Track>) {
                    for (trk in items) {
                        val key = trk.ratingKey.ifBlank { trk.id }
                        if (key.isNotBlank()) target.putIfAbsent(key, trk)
                    }
                }
                addUniqueTo(immediateMap, existingBefore)
                addUniqueTo(immediateMap, localBatch)
                addUniqueTo(immediateMap, inMemoryMatches)

                val immediateList = immediateMap.values.toList()
                val immediateTotal = maxOf(immediateList.size, localTotal)

                localOffset = currentLocalOffset + localBatch.size
                localHasMore = localMore

                // Instant-first progressive emission: publish local/in-memory results immediately
                // so the user never gets stuck watching "Searching full Plex library..."
                if (!append && (immediateList.isNotEmpty() || !canQueryServer)) {
                    _state.value = SonicAdventurePickerState(
                        query = query,
                        tracks = immediateList,
                        totalCount = immediateTotal,
                        isLoading = false,
                        isLoadingMore = false,
                        hasMore = localMore || (canQueryServer && trimmedQuery.isBlank() && localBatch.size < pageSize),
                        isServerBacked = false,
                        statusNote = if (immediateList.isEmpty() && !canQueryServer && trimmedQuery.isNotBlank()) {
                            "No matching tracks found for \"$trimmedQuery\""
                        } else null
                    )
                }

                // 2. Progressive remote Plex server enrichment with strict cancellable 3.5s timeout
                var serverBatch: List<Track> = emptyList()
                var serverTotal = 0
                var serverMore = false
                var usedServer = false

                if (canQueryServer && (!append || serverHasMore)) {
                    val sectionsToQuery = sectionsList.ifEmpty { listOf(primarySectionId) }.take(2)
                    if (trimmedQuery.isNotBlank()) {
                        val sectionPages = coroutineScope {
                            sectionsToQuery.map { secId ->
                                async(Dispatchers.IO) {
                                    withTimeoutOrNull(3_500L) {
                                        plexClient.searchTracksOnServer(
                                            serverUrl = cfg.serverUrl,
                                            token = cfg.token,
                                            sectionId = secId,
                                            query = trimmedQuery,
                                            start = currentServerOffset,
                                            pageSize = pageSize
                                        )
                                    }
                                }
                            }.awaitAll().filterNotNull()
                        }
                        if (sectionPages.isNotEmpty()) {
                            usedServer = true
                            serverBatch = sectionPages.flatMap { it.items }
                            serverTotal = sectionPages.sumOf { it.totalSize }
                            serverMore = sectionPages.any { it.hasMore }
                        }
                    } else {
                        val needServerBrowse = localBatch.size < pageSize || !localMore
                        if (needServerBrowse) {
                            val effectiveServerStart =
                                if (localBatch.isEmpty()) currentServerOffset else (currentLocalOffset + localBatch.size)
                            val serverPage = withTimeoutOrNull(3_500L) {
                                plexClient.fetchTracksPage(
                                    serverUrl = cfg.serverUrl,
                                    token = cfg.token,
                                    sectionId = primarySectionId,
                                    start = effectiveServerStart,
                                    pageSize = pageSize
                                )
                            }
                            if (serverPage != null && (serverPage.items.isNotEmpty() || serverPage.totalSize > 0)) {
                                usedServer = true
                                serverBatch = serverPage.items
                                serverTotal = serverPage.totalSize
                                serverMore = serverPage.hasMore
                                serverOffset = effectiveServerStart + serverPage.items.size
                            }
                        }
                    }
                }

                if (usedServer) {
                    if (trimmedQuery.isNotBlank()) {
                        serverOffset = currentServerOffset + pageSize
                    }
                    serverHasMore = serverMore
                } else if (!append) {
                    serverHasMore = false
                }

                val mergedMap = LinkedHashMap<String, Track>(
                    existingBefore.size + serverBatch.size + localBatch.size + inMemoryMatches.size
                )
                addUniqueTo(mergedMap, existingBefore)
                if (trimmedQuery.isNotBlank()) {
                    addUniqueTo(mergedMap, serverBatch)
                    addUniqueTo(mergedMap, localBatch)
                    addUniqueTo(mergedMap, inMemoryMatches)
                } else {
                    addUniqueTo(mergedMap, localBatch)
                    addUniqueTo(mergedMap, serverBatch)
                    addUniqueTo(mergedMap, inMemoryMatches)
                }

                val mergedList = mergedMap.values.toList()
                val hasMore = localHasMore || serverHasMore
                val estimatedTotal = maxOf(mergedList.size, localTotal, serverTotal)

                _state.value = SonicAdventurePickerState(
                    query = query,
                    tracks = mergedList,
                    totalCount = estimatedTotal,
                    isLoading = false,
                    isLoadingMore = false,
                    hasMore = hasMore,
                    isServerBacked = usedServer || (append && _state.value.isServerBacked),
                    statusNote = if (mergedList.isEmpty() && trimmedQuery.isNotBlank()) {
                        "No matching tracks found for \"$trimmedQuery\""
                    } else null
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                val fallback = filterInMemoryFallback(query.trim())
                _state.update { prev ->
                    val kept = prev.tracks.ifEmpty { fallback }
                    prev.copy(
                        tracks = kept,
                        totalCount = maxOf(prev.totalCount, kept.size),
                        isLoading = false,
                        isLoadingMore = false,
                        hasMore = false,
                        statusNote = if (kept.isEmpty() && query.isNotBlank()) {
                            "No matching tracks found for \"${query.trim()}\""
                        } else null
                    )
                }
            } finally {
                if (currentCoroutineContext().isActive &&
                    (_state.value.isLoading || _state.value.isLoadingMore)
                ) {
                    _state.update { it.copy(isLoading = false, isLoadingMore = false) }
                }
            }
        }
    }

    private fun filterInMemoryFallback(trimmedQuery: String): List<Track> {
        val memPool = try {
            inMemoryFallbackProvider()
                .filter { it.title.isNotBlank() && !it.ratingKey.startsWith("album_seed:") }
                .distinctBy { it.ratingKey.ifBlank { it.id } }
        } catch (_: Throwable) {
            emptyList()
        }
        if (trimmedQuery.isBlank()) return memPool
        val qLower = trimmedQuery.lowercase(Locale.US)
        val tokens = qLower.split(Regex("\\s+")).filter { it.isNotBlank() }
        return memPool.filter { trk ->
            val haystack = "${trk.title} ${trk.artist} ${trk.album}".lowercase(Locale.US)
            tokens.all { haystack.contains(it) }
        }
    }

    private suspend fun fetchLocalPage(
        activeServerId: String?,
        sectionsList: List<String>,
        query: String,
        limit: Int,
        offset: Int
    ): Pair<List<Track>, Int> {
        return try {
            if (query.isBlank()) {
                val primaryEntities = if (activeServerId != null && sectionsList.isNotEmpty()) {
                    dao.getTracksDelta(activeServerId, sectionsList, limit = limit, offset = offset)
                        .ifEmpty { dao.getTracksDeltaForServer(activeServerId, limit = limit, offset = offset) }
                        .ifEmpty { dao.getAllIndexedTracksDelta(limit = limit, offset = offset) }
                        .ifEmpty { dao.getAllSourcesIndexedTracksDelta(limit = limit, offset = offset) }
                } else if (activeServerId != null) {
                    dao.getTracksDeltaForServer(activeServerId, limit = limit, offset = offset)
                        .ifEmpty { dao.getAllIndexedTracksDelta(limit = limit, offset = offset) }
                        .ifEmpty { dao.getAllSourcesIndexedTracksDelta(limit = limit, offset = offset) }
                } else {
                    dao.getAllIndexedTracksDelta(limit = limit, offset = offset)
                        .ifEmpty { dao.getAllSourcesIndexedTracksDelta(limit = limit, offset = offset) }
                }
                val total = if (activeServerId != null && sectionsList.isNotEmpty()) {
                    dao.getTrackCountForSections(activeServerId, sectionsList)
                        .coerceAtLeast(dao.getTrackCountForServer(activeServerId))
                        .coerceAtLeast(dao.getTotalIndexedTracksCount())
                        .coerceAtLeast(dao.getAllSourcesIndexedTracksCount())
                } else if (activeServerId != null) {
                    dao.getTrackCountForServer(activeServerId)
                        .coerceAtLeast(dao.getTotalIndexedTracksCount())
                        .coerceAtLeast(dao.getAllSourcesIndexedTracksCount())
                } else {
                    dao.getTotalIndexedTracksCount()
                        .coerceAtLeast(dao.getAllSourcesIndexedTracksCount())
                }
                primaryEntities.map { it.toModel() } to total
            } else {
                val primaryEntities = if (activeServerId != null && sectionsList.isNotEmpty()) {
                    dao.searchTracksPaged(activeServerId, sectionsList, query, limit = limit, offset = offset)
                        .ifEmpty { dao.searchTracksForServerPaged(activeServerId, query, limit = limit, offset = offset) }
                        .ifEmpty { dao.searchAllIndexedTracksPaged(query, limit = limit, offset = offset) }
                } else if (activeServerId != null) {
                    dao.searchTracksForServerPaged(activeServerId, query, limit = limit, offset = offset)
                        .ifEmpty { dao.searchAllIndexedTracksPaged(query, limit = limit, offset = offset) }
                } else {
                    dao.searchAllIndexedTracksPaged(query, limit = limit, offset = offset)
                }
                val allSourceEntities = dao.searchAllSourcesIndexedTracksPaged(query, limit = limit, offset = offset)
                val combined = LinkedHashMap<String, Track>(primaryEntities.size + allSourceEntities.size)
                for (entity in primaryEntities) {
                    val m = entity.toModel()
                    combined.putIfAbsent(m.ratingKey.ifBlank { m.id }, m)
                }
                for (entity in allSourceEntities) {
                    val m = entity.toModel()
                    combined.putIfAbsent(m.ratingKey.ifBlank { m.id }, m)
                }
                val total = if (activeServerId != null && sectionsList.isNotEmpty()) {
                    dao.countMatchingTracks(activeServerId, sectionsList, query)
                        .coerceAtLeast(dao.countMatchingTracksForServer(activeServerId, query))
                        .coerceAtLeast(dao.countAllMatchingTracks(query))
                        .coerceAtLeast(dao.countAllSourcesMatchingTracks(query))
                } else if (activeServerId != null) {
                    dao.countMatchingTracksForServer(activeServerId, query)
                        .coerceAtLeast(dao.countAllMatchingTracks(query))
                        .coerceAtLeast(dao.countAllSourcesMatchingTracks(query))
                } else {
                    dao.countAllMatchingTracks(query)
                        .coerceAtLeast(dao.countAllSourcesMatchingTracks(query))
                }
                combined.values.toList() to total
            }
        } catch (_: Throwable) {
            emptyList<Track>() to 0
        }
    }
}
