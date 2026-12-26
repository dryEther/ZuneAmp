package com.example.data.remote

import android.content.Context
import android.os.Build
import com.example.data.local.JellyfinAccountStore
import com.example.data.local.LocalLibraryDao
import com.example.data.local.PlexDao
import com.example.data.local.toIndexedEntity
import com.example.model.Album
import com.example.model.Artist
import com.example.model.JellyfinAccount
import com.example.model.JellyfinServerInfo
import com.example.model.JellyfinSyncState
import com.example.model.LibrarySourceConstants
import com.example.model.Playlist
import com.example.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/**
 * Coordinates Jellyfin server accounts, full offline Room music library indexing,
 * playlist loading, and source-isolated favorite synchronization.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JellyfinLibraryProvider(
    context: Context,
    private val plexDao: PlexDao,
    private val localLibraryDao: LocalLibraryDao,
    val accountStore: JellyfinAccountStore = JellyfinAccountStore(context)
) {
    val apiClient: JellyfinApiClient = JellyfinApiClient(
        deviceId = accountStore.getOrCreateDeviceId(),
        deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "ZuneAmp Android"
    )

    val accountsFlow: StateFlow<List<JellyfinAccount>> = accountStore.accountsFlow

    private val _syncState = MutableStateFlow(JellyfinSyncState())
    val syncState: StateFlow<JellyfinSyncState> = _syncState.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val prefixPattern = "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}%"

    val tracksFlow: Flow<List<Track>> = localLibraryDao
        .observeTrackCountByServerPrefixFlow(prefixPattern)
        .mapLatest {
            loadPagedSafely(initialPageSize = 400) { limit, offset ->
                localLibraryDao.getTracksByServerPrefixPaged(prefixPattern, limit, offset)
            }.map { it.toModel() }
        }
        .flowOn(Dispatchers.IO)

    val albumsFlow: Flow<List<Album>> = localLibraryDao
        .observeAlbumCountByServerPrefixFlow(prefixPattern)
        .mapLatest {
            loadPagedSafely(initialPageSize = 350) { limit, offset ->
                localLibraryDao.getAlbumsByServerPrefixPaged(prefixPattern, limit, offset)
            }.map { it.toModel() }
        }
        .flowOn(Dispatchers.IO)

    val artistsFlow: Flow<List<Artist>> = localLibraryDao
        .observeArtistCountByServerPrefixFlow(prefixPattern)
        .mapLatest {
            loadPagedSafely(initialPageSize = 250) { limit, offset ->
                localLibraryDao.getArtistsByServerPrefixPaged(prefixPattern, limit, offset)
            }.map { it.toModel() }
        }
        .flowOn(Dispatchers.IO)

    private suspend fun <T> loadPagedSafely(
        initialPageSize: Int,
        maxItems: Int = 25_000,
        fetchPage: suspend (limit: Int, offset: Int) -> List<T>
    ): List<T> {
        val out = ArrayList<T>()
        var pageSize = initialPageSize
        var offset = 0
        while (offset < maxItems) {
            val batch = try {
                fetchPage(pageSize, offset)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (pageSize > 50) {
                    pageSize = 50
                    continue
                } else if (pageSize > 1) {
                    pageSize = 1
                    continue
                } else {
                    offset += 1
                    continue
                }
            }
            if (batch.isEmpty()) break
            out.addAll(batch)
            if (batch.size < pageSize) break
            offset += batch.size
        }
        return out
    }

    suspend fun probeServer(rawUrl: String): Result<JellyfinServerInfo> =
        apiClient.fetchPublicServerInfo(rawUrl)

    suspend fun initiateQuickConnect(rawUrl: String): Result<JellyfinQuickConnectSession> =
        apiClient.initiateQuickConnect(rawUrl)

    suspend fun pollQuickConnect(rawUrl: String, secret: String): Result<Boolean> =
        apiClient.pollQuickConnect(rawUrl, secret)

    suspend fun completeQuickConnect(
        rawUrl: String,
        secret: String,
        serverName: String
    ): Result<JellyfinAccount> = withContext(Dispatchers.IO) {
        _syncState.value = JellyfinSyncState(isConnecting = true, statusMessage = "Signing in…")
        val auth = apiClient.authenticateWithQuickConnect(rawUrl, secret, serverName)
        auth.map { result ->
            val account = JellyfinAccount(
                id = "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}${result.serverId}",
                serverName = result.serverName,
                baseUrl = JellyfinApiClient.normalizeServerUrl(rawUrl),
                userId = result.userId,
                userName = result.userName,
                accessToken = result.accessToken
            )
            accountStore.upsertAccount(account)
            _syncState.value = JellyfinSyncState(isConnecting = false)
            account
        }.onFailure { err ->
            _syncState.value = JellyfinSyncState(
                isConnecting = false,
                statusMessage = err.message ?: "Quick Connect failed"
            )
        }
    }

    suspend fun signInWithPassword(
        rawUrl: String,
        username: String,
        password: String
    ): Result<JellyfinAccount> = withContext(Dispatchers.IO) {
        _syncState.value = JellyfinSyncState(isConnecting = true, statusMessage = "Signing in…")
        val info = apiClient.fetchPublicServerInfo(rawUrl).getOrNull()
        val auth = apiClient.authenticateByName(
            rawBaseUrl = rawUrl,
            username = username,
            password = password,
            fallbackServerName = info?.serverName ?: "Jellyfin"
        )
        auth.map { result ->
            val account = JellyfinAccount(
                id = "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}${result.serverId}",
                serverName = info?.serverName?.ifBlank { result.serverName } ?: result.serverName,
                baseUrl = JellyfinApiClient.normalizeServerUrl(rawUrl),
                userId = result.userId,
                userName = result.userName,
                accessToken = result.accessToken
            )
            accountStore.upsertAccount(account)
            _syncState.value = JellyfinSyncState(isConnecting = false)
            account
        }.onFailure { err ->
            _syncState.value = JellyfinSyncState(
                isConnecting = false,
                statusMessage = err.message ?: "Sign-in failed"
            )
        }
    }

    suspend fun syncAccount(account: JellyfinAccount): Result<Int> = withContext(Dispatchers.IO) {
        _syncState.value = JellyfinSyncState(
            isSyncing = true,
            statusMessage = "Syncing ${account.serverName}…"
        )
        runCatching {
            val tracks = apiClient.fetchAllAudioTracks(account) { indexed, total ->
                _syncState.value = JellyfinSyncState(
                    isSyncing = true,
                    indexedTracks = indexed,
                    totalTracks = total,
                    statusMessage = "Syncing ${account.serverName} ($indexed / $total)…"
                )
            }.getOrThrow()

            val albums = apiClient.fetchAllMusicAlbums(account).getOrDefault(emptyList())
            val artists = apiClient.fetchAllMusicArtists(account).getOrDefault(emptyList())
            val playlists = apiClient.fetchAllPlaylists(account).getOrDefault(emptyList())

            val sourceId = account.sourceId
            localLibraryDao.clearIndexedTracksForSource(sourceId)
            localLibraryDao.clearIndexedAlbumsForSource(sourceId)
            localLibraryDao.clearIndexedArtistsForSource(sourceId)

            val trackEntities = tracks.map { it.toIndexedEntity(serverId = sourceId, sectionId = "jellyfin") }
            trackEntities.chunked(400).forEach { batch ->
                plexDao.upsertIndexedTracks(batch)
            }

            // Fall back to deriving albums/artists from tracks if server returned empty album/artist listings
            val effectiveAlbums = if (albums.isNotEmpty()) {
                albums
            } else {
                tracks.groupBy { it.parentRatingKey.ifBlank { "${LibrarySourceConstants.JELLYFIN_ALBUM_KEY_PREFIX}${it.album.lowercase()}" } }
                    .map { (key, list) ->
                        val first = list.first()
                        Album(
                            id = key,
                            ratingKey = key,
                            title = first.album,
                            artist = first.artist,
                            year = first.year,
                            thumbUrl = first.thumbUrl,
                            trackCount = list.size,
                            genre = first.genre,
                            addedAt = list.maxOfOrNull { it.addedAt } ?: 0L,
                            sourceType = com.example.model.TrackSourceType.JELLYFIN,
                            sourceId = sourceId
                        )
                    }
            }
            val effectiveArtists = if (artists.isNotEmpty()) {
                artists
            } else {
                tracks.groupBy { it.artist.trim().lowercase() }
                    .map { (_, list) ->
                        val first = list.first()
                        val key = "${LibrarySourceConstants.JELLYFIN_ARTIST_KEY_PREFIX}${first.artist.lowercase().hashCode().toUInt().toString(16)}"
                        Artist(
                            id = key,
                            ratingKey = key,
                            name = first.artist,
                            thumbUrl = first.artistThumbUrl.ifBlank { first.thumbUrl },
                            albumCount = list.map { it.album.lowercase() }.distinct().size,
                            trackCount = list.size,
                            sourceType = com.example.model.TrackSourceType.JELLYFIN,
                            sourceId = sourceId
                        )
                    }
            }

            effectiveAlbums.map { it.toIndexedEntity(serverId = sourceId, sectionId = "jellyfin") }
                .chunked(400).forEach { plexDao.upsertIndexedAlbums(it) }
            effectiveArtists.map { it.toIndexedEntity(serverId = sourceId, sectionId = "jellyfin") }
                .chunked(400).forEach { plexDao.upsertIndexedArtists(it) }

            accountStore.updateSyncStats(sourceId = sourceId, trackCount = tracks.size)
            val otherPlaylists = _playlists.value.filterNot { it.serverId == sourceId }
            _playlists.value = otherPlaylists + playlists

            _syncState.value = JellyfinSyncState(
                isSyncing = false,
                indexedTracks = tracks.size,
                totalTracks = tracks.size,
                statusMessage = ""
            )
            tracks.size
        }.onFailure { err ->
            _syncState.value = JellyfinSyncState(
                isSyncing = false,
                statusMessage = err.message ?: "Jellyfin sync failed"
            )
        }
    }

    suspend fun syncAllAccounts() {
        val accounts = accountStore.getAccounts()
        for (acc in accounts) {
            syncAccount(acc)
        }
    }

    suspend fun removeAccount(sourceId: String) = withContext(Dispatchers.IO) {
        accountStore.removeAccount(sourceId)
        localLibraryDao.clearIndexedTracksForSource(sourceId)
        localLibraryDao.clearIndexedAlbumsForSource(sourceId)
        localLibraryDao.clearIndexedArtistsForSource(sourceId)
        localLibraryDao.clearSonicProfilesForSource(sourceId)
        _playlists.value = _playlists.value.filterNot { it.serverId == sourceId }
    }

    suspend fun setItemFavorite(sourceId: String, itemKey: String, isFavorite: Boolean): Boolean {
        val account = accountStore.findBySourceId(sourceId) ?: return false
        return apiClient.setFavorite(account, itemKey, isFavorite)
    }

    fun buildStreamUrl(track: Track, maxBitrateKbps: Int): String {
        val account = accountStore.findBySourceId(track.sourceId)
            ?: accountStore.getAccounts().firstOrNull()
        if (account == null) return track.streamUrl
        return JellyfinApiClient.buildAudioStreamUrl(
            baseUrl = account.baseUrl,
            rawItemId = track.ratingKey.ifBlank { track.id },
            accessToken = account.accessToken,
            userId = account.userId,
            deviceId = accountStore.getOrCreateDeviceId(),
            maxBitrateKbps = maxBitrateKbps
        )
    }
}
