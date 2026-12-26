package com.example.viewmodel

import android.app.Application
import com.example.data.local.FavoriteTrackEntity
import com.example.data.local.PendingRatingSync
import com.example.data.local.PlaylistStorage
import com.example.data.local.PlexDao
import com.example.data.local.PlexRatedItemType
import com.example.data.local.PlexRatingSyncQueue
import com.example.data.player.MusicPlayerManager
import com.example.data.remote.PlexApiClient
import com.example.data.repository.OfflineMetadataCacheRepository
import com.example.data.sync.LyricsPrefetchScheduler
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.PlexAccount
import com.example.model.PlexRating
import com.example.model.SmartPlaylistBundle
import com.example.model.Track
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates official Plex 0..10 half-star ratings across in-memory catalog StateFlows,
 * unified Favorites playlist state, Room persistence, bidirectional Plex Media Server sync,
 * and the offline retry queue.
 */
class PlexRatingController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val dao: PlexDao,
    private val plexClient: PlexApiClient,
    private val offlineMetadataRepository: OfflineMetadataCacheRepository,
    private val playlistStorage: PlaylistStorage? = null,
    private val playerManager: MusicPlayerManager,
    private val ratingSyncQueue: PlexRatingSyncQueue,
    private val tracksFlow: MutableStateFlow<List<Track>>,
    private val wholeLibraryIndexFlow: MutableStateFlow<List<Track>>,
    private val recentlyPlayedTracksFlow: MutableStateFlow<List<Track>>,
    private val recentlyAddedTracksFlow: MutableStateFlow<List<Track>>,
    private val playlistsFlow: MutableStateFlow<List<Playlist>>,
    private val smartPlaylistsFlow: MutableStateFlow<List<SmartPlaylistBundle>>,
    private val albumsFlow: MutableStateFlow<List<Album>>,
    private val recentlyAddedAlbumsFlow: MutableStateFlow<List<Album>>,
    private val selectedAlbumFlow: MutableStateFlow<Album?>,
    private val artistsFlow: MutableStateFlow<List<Artist>>,
    private val selectedArtistFlow: MutableStateFlow<Artist?>,
    private val activeAccountFlow: StateFlow<PlexAccount?>,
    private val isNetworkAvailableFlow: StateFlow<Boolean>,
    private val scheduleBackupSnapshot: () -> Unit,
    private val postQueueFeedback: (String) -> Unit,
    private val onPersistFavoritesPlaylist: (suspend (Playlist) -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main
) {
    private val _pendingRatingSyncCount = MutableStateFlow(ratingSyncQueue.count())
    val pendingRatingSyncCount: StateFlow<Int> = _pendingRatingSyncCount.asStateFlow()

    private var ratingFlushJob: Job? = null

    fun clearPendingRatingsForServer(serverId: String) {
        if (serverId.isBlank()) return
        _pendingRatingSyncCount.value = ratingSyncQueue.clearForServer(serverId)
    }

    /**
     * Rates a [track] using the official Plex 0..10 half-star scale (0f clears the rating),
     * updates UI and Room immediately, and syncs to Plex Media Server via `PUT /:/rate`.
     * If offline or the server is unreachable, queues the update for automatic retry on reconnect.
     */
    fun rateTrack(track: Track, newPlexRating: Float) {
        val normalized = PlexRating.normalizePlexRating(newPlexRating)
        val isFav = PlexRating.isFavoriteRating(normalized)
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

        // 1. Instant 0ms unified rating + favorite update in Now Playing, queue, and all in-memory catalog lists
        playerManager.updateTrackUserRating(
            ratingKey = targetKey,
            userRating = normalized,
            trackId = targetId,
            title = track.title,
            artist = track.artist
        )
        playerManager.updateTrackFavoriteState(
            ratingKey = targetKey,
            isFavorite = isFav,
            trackId = targetId,
            title = track.title,
            artist = track.artist
        )
        tracksFlow.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(userRating = normalized, isFavorite = isFav) else it }
        }
        wholeLibraryIndexFlow.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(userRating = normalized, isFavorite = isFav) else it }
        }
        recentlyPlayedTracksFlow.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(userRating = normalized, isFavorite = isFav) else it }
        }
        recentlyAddedTracksFlow.update { list ->
            mapListIfChanged(list) { if (matchesTrack(it)) it.copy(userRating = normalized, isFavorite = isFav) else it }
        }

        // 1b. Sync unified Favorites playlist ("pl-favorites") in playlistsFlow (persisted to Room asynchronously)
        val persistKey = targetKey.ifBlank { "fav_${track.title.lowercase().replace(" ", "_")}" }
        val resolvedTrack = (wholeLibraryIndexFlow.value.firstOrNull(::matchesTrack)
            ?: tracksFlow.value.firstOrNull(::matchesTrack)
            ?: track).copy(
            id = targetId.ifBlank { persistKey },
            ratingKey = persistKey,
            userRating = normalized,
            isFavorite = isFav
        )
        val existingFavPlaylist = playlistsFlow.value.firstOrNull { it.id == "pl-favorites" }
            ?: Playlist(
                id = "pl-favorites",
                title = "Favorite Tracks",
                description = "Loved songs from your Plex library",
                trackCount = 0,
                durationTotalMs = 0L,
                thumbUrl = resolvedTrack.thumbUrl,
                tracks = emptyList(),
                isSystemPlaylist = true
            )
        val updatedFavTracks = if (isFav) {
            (listOf(resolvedTrack) + existingFavPlaylist.tracks.filterNot(::matchesTrack))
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
        playlistsFlow.update { playlists ->
            val mapped = playlists.map { pl ->
                when {
                    pl.id == "pl-favorites" -> updatedFavPlaylist
                    pl.tracks.any(::matchesTrack) -> pl.copy(
                        tracks = pl.tracks.map {
                            if (matchesTrack(it)) it.copy(userRating = normalized, isFavorite = isFav) else it
                        }
                    )
                    else -> pl
                }
            }
            if (mapped.any { it.id == "pl-favorites" } || !isFav) mapped else listOf(updatedFavPlaylist) + mapped
        }
        smartPlaylistsFlow.update { bundles ->
            bundles.map { bundle ->
                if (bundle.tracks.any(::matchesTrack)) {
                    bundle.copy(
                        tracks = bundle.tracks.map {
                            if (matchesTrack(it)) it.copy(userRating = normalized, isFavorite = isFav) else it
                        }
                    )
                } else bundle
            }
        }

        val ratingLabel = PlexRating.formatStarsLabel(normalized)
        val favSuffix = if (isFav) " • Favorited" else ""
        val active = activeAccountFlow.value

        // 2. Persist locally to Room SQLite (rating + favorite) + sync bidirectionally to Plex Media Server
        scope.launch(ioDispatcher) {
            if (targetKey.isNotBlank()) {
                dao.updateIndexedTrackRating(targetKey, normalized)
                dao.updateCachedTrackRating(targetKey, normalized)
                dao.updatePlayHistoryTrackRating(targetKey, normalized)
                dao.updateCachedPlaylistTrackRating(targetKey, normalized, isFav)
            }
            dao.updateIndexedTrackFavorite(persistKey, isFav)
            offlineMetadataRepository.updateFavoriteStatus(persistKey, isFav)
            onPersistFavoritesPlaylist?.invoke(updatedFavPlaylist)
            if (isFav) {
                dao.addFavorite(
                    FavoriteTrackEntity(
                        ratingKey = persistKey,
                        title = resolvedTrack.title,
                        artist = resolvedTrack.artist,
                        album = resolvedTrack.album,
                        durationMs = resolvedTrack.durationMs,
                        streamUrl = resolvedTrack.streamUrl,
                        thumbUrl = resolvedTrack.thumbUrl,
                        artistThumbUrl = resolvedTrack.artistThumbUrl
                    )
                )
                LyricsPrefetchScheduler.enqueueFavoriteAlbumsLyricsPrefetch(
                    context = application,
                    albumRatingKey = resolvedTrack.parentRatingKey,
                    albumTitle = resolvedTrack.album,
                    artistName = resolvedTrack.artist
                )
            } else {
                dao.removeFavorite(persistKey)
            }
            scheduleBackupSnapshot()

            val serverUrl = active?.serverUrl.orEmpty()
            val token = active?.token.orEmpty()
            val serverId = active?.id.orEmpty()

            if (!track.isLocalDevice && !track.isJellyfin && serverUrl.isNotBlank() && token.isNotBlank() && targetKey.isNotBlank()) {
                val synced = if (isNetworkAvailableFlow.value) {
                    plexClient.setItemRating(serverUrl, token, targetKey, normalized)
                } else {
                    false
                }
                if (synced) {
                    _pendingRatingSyncCount.value = ratingSyncQueue.remove(serverId, targetKey)
                    val msg = if (normalized <= 0f) {
                        "Cleared rating on Plex"
                    } else {
                        "Synced $ratingLabel to Plex$favSuffix"
                    }
                    withContext(mainDispatcher) { postQueueFeedback(msg) }
                } else {
                    _pendingRatingSyncCount.value = ratingSyncQueue.enqueue(
                        PendingRatingSync(
                            serverId = serverId,
                            ratingKey = targetKey,
                            itemType = PlexRatedItemType.TRACK,
                            userRating = normalized
                        )
                    )
                    val msg = if (normalized <= 0f) {
                        "Rating cleared • Will sync to Plex"
                    } else {
                        "Rated $ratingLabel$favSuffix • Queued for Plex sync"
                    }
                    withContext(mainDispatcher) { postQueueFeedback(msg) }
                }
            } else {
                val msg = if (normalized <= 0f) "Rating cleared" else "Rated $ratingLabel$favSuffix"
                withContext(mainDispatcher) { postQueueFeedback(msg) }
            }
        }
    }

    /**
     * Rates an [album] on the official Plex 0..10 half-star scale and syncs with Plex Media Server.
     */
    fun rateAlbum(album: Album, newPlexRating: Float) {
        val normalized = PlexRating.normalizePlexRating(newPlexRating)
        val key = album.ratingKey.trim().ifBlank { album.id.trim() }
        if (key.isBlank()) return

        albumsFlow.update { list ->
            mapListIfChanged(list) { if (it.ratingKey == key || it.id == album.id) it.copy(userRating = normalized) else it }
        }
        recentlyAddedAlbumsFlow.update { list ->
            mapListIfChanged(list) { if (it.ratingKey == key || it.id == album.id) it.copy(userRating = normalized) else it }
        }
        selectedAlbumFlow.update { sel ->
            if (sel != null && (sel.ratingKey == key || sel.id == album.id)) sel.copy(userRating = normalized) else sel
        }

        val ratingLabel = PlexRating.formatStarsLabel(normalized)
        val active = activeAccountFlow.value

        scope.launch(ioDispatcher) {
            dao.updateIndexedAlbumRating(key, normalized)
            scheduleBackupSnapshot()

            val serverUrl = active?.serverUrl.orEmpty()
            val token = active?.token.orEmpty()
            val serverId = active?.id.orEmpty()

            if (!album.isLocalDevice && !album.isJellyfin && serverUrl.isNotBlank() && token.isNotBlank() && !key.startsWith("album_")) {
                val synced = if (isNetworkAvailableFlow.value) {
                    plexClient.setItemRating(serverUrl, token, key, normalized)
                } else {
                    false
                }
                if (synced) {
                    _pendingRatingSyncCount.value = ratingSyncQueue.remove(serverId, key)
                    val msg = if (normalized <= 0f) "Cleared album rating on Plex" else "Album rated $ratingLabel • Synced to Plex"
                    withContext(mainDispatcher) { postQueueFeedback(msg) }
                } else {
                    _pendingRatingSyncCount.value = ratingSyncQueue.enqueue(
                        PendingRatingSync(
                            serverId = serverId,
                            ratingKey = key,
                            itemType = PlexRatedItemType.ALBUM,
                            userRating = normalized
                        )
                    )
                    val msg = if (normalized <= 0f) "Album rating cleared • Queued for Plex" else "Album rated $ratingLabel • Queued for Plex"
                    withContext(mainDispatcher) { postQueueFeedback(msg) }
                }
            } else {
                val msg = if (normalized <= 0f) "Album rating cleared" else "Album rated $ratingLabel"
                withContext(mainDispatcher) { postQueueFeedback(msg) }
            }
        }
    }

    /**
     * Rates an [artist] on the official Plex 0..10 half-star scale and syncs with Plex Media Server.
     */
    fun rateArtist(artist: Artist, newPlexRating: Float) {
        val normalized = PlexRating.normalizePlexRating(newPlexRating)
        val key = artist.ratingKey.trim().ifBlank { artist.id.trim() }
        if (key.isBlank()) return

        artistsFlow.update { list ->
            mapListIfChanged(list) { if (it.ratingKey == key || it.id == artist.id) it.copy(userRating = normalized) else it }
        }
        selectedArtistFlow.update { sel ->
            if (sel != null && (sel.ratingKey == key || sel.id == artist.id)) sel.copy(userRating = normalized) else sel
        }

        val ratingLabel = PlexRating.formatStarsLabel(normalized)
        val active = activeAccountFlow.value

        scope.launch(ioDispatcher) {
            dao.updateIndexedArtistRating(key, normalized)
            scheduleBackupSnapshot()

            val serverUrl = active?.serverUrl.orEmpty()
            val token = active?.token.orEmpty()
            val serverId = active?.id.orEmpty()

            if (!artist.isLocalDevice && !artist.isJellyfin && serverUrl.isNotBlank() && token.isNotBlank() && !key.startsWith("artist_")) {
                val synced = if (isNetworkAvailableFlow.value) {
                    plexClient.setItemRating(serverUrl, token, key, normalized)
                } else {
                    false
                }
                if (synced) {
                    _pendingRatingSyncCount.value = ratingSyncQueue.remove(serverId, key)
                    val msg = if (normalized <= 0f) "Cleared artist rating on Plex" else "Artist rated $ratingLabel • Synced to Plex"
                    withContext(mainDispatcher) { postQueueFeedback(msg) }
                } else {
                    _pendingRatingSyncCount.value = ratingSyncQueue.enqueue(
                        PendingRatingSync(
                            serverId = serverId,
                            ratingKey = key,
                            itemType = PlexRatedItemType.ARTIST,
                            userRating = normalized
                        )
                    )
                    val msg = if (normalized <= 0f) "Artist rating cleared • Queued for Plex" else "Artist rated $ratingLabel • Queued for Plex"
                    withContext(mainDispatcher) { postQueueFeedback(msg) }
                }
            } else {
                val msg = if (normalized <= 0f) "Artist rating cleared" else "Artist rated $ratingLabel"
                withContext(mainDispatcher) { postQueueFeedback(msg) }
            }
        }
    }

    /**
     * Flushes any offline-queued ratings to the active Plex Media Server when connectivity returns.
     */
    fun flushPendingRatings() {
        val active = activeAccountFlow.value ?: return
        if (active.serverUrl.isBlank() || active.token.isBlank() || !isNetworkAvailableFlow.value) return
        if (ratingFlushJob?.isActive == true) return

        ratingFlushJob = scope.launch(ioDispatcher) {
            val pending = ratingSyncQueue.getPendingForServer(active.id)
            if (pending.isEmpty()) {
                _pendingRatingSyncCount.value = ratingSyncQueue.count()
                return@launch
            }
            var syncedCount = 0
            for (item in pending) {
                val ok = plexClient.setItemRating(
                    serverUrl = active.serverUrl,
                    token = active.token,
                    ratingKey = item.ratingKey,
                    userRating = item.userRating
                )
                if (ok) {
                    ratingSyncQueue.remove(item.serverId, item.ratingKey)
                    syncedCount++
                }
            }
            _pendingRatingSyncCount.value = ratingSyncQueue.count()
            if (syncedCount > 0) {
                val label = if (syncedCount == 1) {
                    "Synced 1 queued rating to Plex"
                } else {
                    "Synced $syncedCount queued ratings to Plex"
                }
                withContext(mainDispatcher) { postQueueFeedback(label) }
            }
        }
    }

    private inline fun <T> mapListIfChanged(list: List<T>, transform: (T) -> T): List<T> {
        var changed = false
        val out = ArrayList<T>(list.size)
        for (item in list) {
            val next = transform(item)
            if (next !== item) changed = true
            out.add(next)
        }
        return if (changed) out else list
    }
}
