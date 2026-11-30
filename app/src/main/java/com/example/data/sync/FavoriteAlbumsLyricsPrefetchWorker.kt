package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.data.local.AppDatabase
import com.example.data.local.PlexDao
import com.example.data.local.PlexServerStorage
import com.example.data.local.toIndexedEntity
import com.example.data.local.toRecentlyPlayedCacheEntity
import com.example.data.remote.LrcParser
import com.example.data.remote.OnlineLyricsClient
import com.example.data.remote.PlexApiClient
import com.example.data.remote.ResolvedLyrics
import com.example.model.Track
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * WorkManager [CoroutineWorker] that pre-fetches and caches synchronized LRC lyrics in the background
 * for all tracks belonging to the user's favorite albums:
 * 1. Explicitly favorited albums (`FAVORITE_ALBUM` in `pinned_items`)
 * 2. Quickplay-pinned albums (`ALBUM` in `pinned_items`)
 * 3. Albums containing one or more favorited tracks (`favorite_tracks` and `indexed_tracks.isFavorite = 1`)
 *
 * Resolved lyrics are persisted into Room SQLite (`indexed_tracks`, `cached_recently_played_metadata`,
 * `play_history`) AND warmed into [OnlineLyricsClient]'s process-wide 0ms in-memory cache so that
 * starting playback on any track from a favorite album displays synchronized lyrics instantaneously.
 */
class FavoriteAlbumsLyricsPrefetchWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val db = AppDatabase.getDatabase(appContext)
    private val dao = db.plexDao()
    private val serverStorage = PlexServerStorage(appContext)
    private val plexClient = PlexApiClient()
    private val onlineLyricsClient = OnlineLyricsClient()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val targetAlbumKey = inputData.getString(KEY_ALBUM_RATING_KEY).orEmpty().trim()
            val targetAlbumTitle = inputData.getString(KEY_ALBUM_TITLE).orEmpty().trim()
            val targetArtistName = inputData.getString(KEY_ARTIST_NAME).orEmpty().trim()
            val upgradePlain = inputData.getBoolean(KEY_UPGRADE_PLAIN_TO_SYNCED, true)
            val maxTracks = inputData.getInt(KEY_MAX_TRACKS, DEFAULT_MAX_PREFETCH_TRACKS)
                .coerceIn(1, 250)

            // Warm any existing Room synced lyrics into 0ms in-memory cache even before checking network
            warmExistingRoomLyricsIntoMemory(dao, targetAlbumKey, targetAlbumTitle)

            if (!PlexSyncScheduler.hasActiveInternetConnection(applicationContext)) {
                val offlineMsg = "Lyrics pre-fetch deferred: waiting for active internet connection"
                setProgress(workDataOf(KEY_STATUS_MESSAGE to offlineMsg))
                return@withContext if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                    Result.retry()
                } else {
                    Result.success(
                        workDataOf(
                            KEY_STATUS_MESSAGE to offlineMsg,
                            KEY_PREFETCHED_COUNT to 0,
                            KEY_SYNCED_COUNT to 0
                        )
                    )
                }
            }

            val outcome = performFavoriteAlbumsLyricsPrefetch(
                dao = dao,
                serverStorage = serverStorage,
                plexClient = plexClient,
                onlineLyricsClient = onlineLyricsClient,
                targetAlbumRatingKey = targetAlbumKey,
                targetAlbumTitle = targetAlbumTitle,
                targetArtistName = targetArtistName,
                upgradePlainToSynced = upgradePlain,
                maxTracksToFetch = maxTracks,
                onProgress = { progress ->
                    setProgress(
                        workDataOf(
                            KEY_STATUS_MESSAGE to progress.statusMessage,
                            KEY_PREFETCHED_COUNT to progress.newlyPrefetchedCount,
                            KEY_SYNCED_COUNT to progress.totalSyncedCount,
                            KEY_TOTAL_CANDIDATES to progress.totalCandidateTracks,
                            KEY_ALBUMS_COUNT to progress.favoriteAlbumsCount
                        )
                    )
                }
            )

            Result.success(
                workDataOf(
                    KEY_STATUS_MESSAGE to outcome.statusMessage,
                    KEY_PREFETCHED_COUNT to outcome.newlyPrefetchedCount,
                    KEY_SYNCED_COUNT to outcome.totalSyncedCount,
                    KEY_TOTAL_CANDIDATES to outcome.totalCandidateTracks,
                    KEY_ALBUMS_COUNT to outcome.favoriteAlbumsCount,
                    KEY_COMPLETED_AT to outcome.completedAt
                )
            )
        } catch (e: Exception) {
            Log.w("LyricsPrefetchWorker", "Error pre-fetching favorite album lyrics: ${e.message}")
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure(
                    workDataOf(
                        KEY_STATUS_MESSAGE to "Lyrics pre-fetch error: ${e.localizedMessage ?: "Unknown error"}"
                    )
                )
            }
        }
    }

    data class LyricsPrefetchProgress(
        val statusMessage: String,
        val newlyPrefetchedCount: Int,
        val totalSyncedCount: Int,
        val totalCandidateTracks: Int,
        val favoriteAlbumsCount: Int
    )

    data class LyricsPrefetchOutcome(
        val success: Boolean,
        val statusMessage: String,
        val newlyPrefetchedCount: Int = 0,
        val newlySyncedCount: Int = 0,
        val alreadySyncedCount: Int = 0,
        val totalSyncedCount: Int = 0,
        val totalCandidateTracks: Int = 0,
        val favoriteAlbumsCount: Int = 0,
        val completedAt: Long = System.currentTimeMillis()
    )

    companion object {
        const val KEY_ALBUM_RATING_KEY = "key_album_rating_key"
        const val KEY_ALBUM_TITLE = "key_album_title"
        const val KEY_ARTIST_NAME = "key_artist_name"
        const val KEY_UPGRADE_PLAIN_TO_SYNCED = "key_upgrade_plain_to_synced"
        const val KEY_MAX_TRACKS = "key_max_tracks"

        const val KEY_STATUS_MESSAGE = "key_lyrics_prefetch_status_message"
        const val KEY_PREFETCHED_COUNT = "key_lyrics_prefetched_count"
        const val KEY_SYNCED_COUNT = "key_lyrics_synced_count"
        const val KEY_TOTAL_CANDIDATES = "key_lyrics_total_candidates"
        const val KEY_ALBUMS_COUNT = "key_lyrics_albums_count"
        const val KEY_COMPLETED_AT = "key_lyrics_completed_at"

        const val DEFAULT_MAX_PREFETCH_TRACKS = 80
        const val MAX_RETRY_ATTEMPTS = 3
        private const val CONCURRENT_TRACK_FETCH_LIMIT = 4

        private val prefetchMutex = Mutex()

        /**
         * Warms any existing cached lyrics in Room for favorite albums into [OnlineLyricsClient]'s
         * shared 0ms in-memory cache so playback can resolve them without even a database query.
         */
        suspend fun warmExistingRoomLyricsIntoMemory(
            dao: PlexDao,
            targetAlbumRatingKey: String = "",
            targetAlbumTitle: String = ""
        ): Int = withContext(Dispatchers.IO) {
            var warmed = 0
            val tracks = if (targetAlbumRatingKey.isNotBlank() || targetAlbumTitle.isNotBlank()) {
                dao.getAllTracksForAlbum(targetAlbumRatingKey, targetAlbumTitle).map { it.toModel() }
            } else {
                dao.getTracksForFavoriteAlbums(limit = 250).map { it.toModel() }
            }
            for (trk in tracks) {
                val existing = trk.lyrics.takeIf { it.isNotBlank() }
                    ?: dao.getCachedLyricsForTrack(trk.ratingKey)
                if (!existing.isNullOrBlank()) {
                    val isSynced = LrcParser.containsLrcTimestamps(existing)
                    OnlineLyricsClient.putSharedInMemoryCache(
                        artist = trk.artist,
                        title = trk.title,
                        resolved = ResolvedLyrics(
                            text = existing,
                            syncedLrc = if (isSynced) existing else "",
                            source = if (isSynced) "Local Cache (Synced)" else "Local Cache"
                        )
                    )
                    warmed++
                }
            }
            warmed
        }

        /**
         * Core execution engine for pre-fetching and caching synced LRC lyrics for the user's
         * favorite albums (or a specific target album).
         *
         * Can be invoked from [FavoriteAlbumsLyricsPrefetchWorker.doWork], directly from
         * [com.example.viewmodel.ZuneViewModel], or from Robolectric tests.
         */
        suspend fun performFavoriteAlbumsLyricsPrefetch(
            dao: PlexDao,
            serverStorage: PlexServerStorage? = null,
            plexClient: PlexApiClient = PlexApiClient(),
            onlineLyricsClient: OnlineLyricsClient = OnlineLyricsClient(),
            targetAlbumRatingKey: String = "",
            targetAlbumTitle: String = "",
            targetArtistName: String = "",
            upgradePlainToSynced: Boolean = true,
            maxTracksToFetch: Int = DEFAULT_MAX_PREFETCH_TRACKS,
            onProgress: suspend (LyricsPrefetchProgress) -> Unit = {}
        ): LyricsPrefetchOutcome = prefetchMutex.withLock {
            withContext(Dispatchers.IO) {
                val activeServer = dao.getActiveServer()
                    ?: serverStorage?.getActiveServer()
                    ?: dao.getAllServers().firstOrNull()
                val serverId = activeServer?.id?.ifBlank { "local" } ?: "local"
                val serverUrl = activeServer?.serverUrl.orEmpty().trim()
                val token = activeServer?.token.orEmpty().trim()
                val defaultSectionId = activeServer?.selectedSectionIds
                    ?.split(",")
                    ?.firstOrNull { it.isNotBlank() }
                    ?.trim()
                    ?: "1"

                // 1. Collect candidate tracks belonging to the target album or all favorite albums
                val candidateMap = LinkedHashMap<String, Track>()

                if (targetAlbumRatingKey.isNotBlank() || targetAlbumTitle.isNotBlank()) {
                    val indexedAlbumTracks = dao.getAllTracksForAlbum(targetAlbumRatingKey, targetAlbumTitle)
                        .map { it.toModel() }
                    val cachedAlbumTracks = dao.getCachedRecentlyPlayedMetadata(150)
                        .map { it.toModel() }
                        .filter {
                            (targetAlbumRatingKey.isNotBlank() && it.parentRatingKey == targetAlbumRatingKey) ||
                                (targetAlbumTitle.isNotBlank() && it.album.equals(targetAlbumTitle, ignoreCase = true))
                        }

                    var combined = (indexedAlbumTracks + cachedAlbumTracks)
                    if (combined.isEmpty() && serverUrl.isNotBlank() && token.isNotBlank() && targetAlbumRatingKey.isNotBlank()) {
                        val cleanAlbumKey = targetAlbumRatingKey
                            .removePrefix("album:")
                            .removePrefix("fav_album:")
                        val fetchedFromServer = runCatching {
                            plexClient.getTracks(
                                serverUrl = serverUrl,
                                token = token,
                                sectionId = defaultSectionId,
                                albumRatingKey = cleanAlbumKey
                            )
                        }.getOrDefault(emptyList())
                        if (fetchedFromServer.isNotEmpty()) {
                            dao.upsertIndexedTracks(
                                fetchedFromServer.map { it.toIndexedEntity(serverId, defaultSectionId) }
                            )
                            combined = fetchedFromServer
                        }
                    }

                    for (trk in combined) {
                        val key = trk.ratingKey.ifBlank { trk.id }
                        if (key.isNotBlank()) candidateMap.putIfAbsent(key, trk)
                    }
                } else {
                    // Ensure any pinned/favorited albums that haven't had their tracks indexed yet are pulled from server if online
                    val favAlbumPins = dao.getFavoriteAlbumPins()
                    if (favAlbumPins.isNotEmpty() && serverUrl.isNotBlank() && token.isNotBlank()) {
                        for (pin in favAlbumPins) {
                            val rawAlbumKey = pin.itemId
                                .removePrefix("fav_album:")
                                .removePrefix("album:")
                                .trim()
                            val existingForAlbum = dao.getAllTracksForAlbum(rawAlbumKey, pin.title)
                            if (existingForAlbum.isEmpty() && rawAlbumKey.isNotBlank() && !rawAlbumKey.startsWith("alb_")) {
                                val remoteTracks = runCatching {
                                    plexClient.getTracks(
                                        serverUrl = serverUrl,
                                        token = token,
                                        sectionId = defaultSectionId,
                                        albumRatingKey = rawAlbumKey
                                    )
                                }.getOrDefault(emptyList())
                                if (remoteTracks.isNotEmpty()) {
                                    dao.upsertIndexedTracks(
                                        remoteTracks.map { it.toIndexedEntity(serverId, defaultSectionId) }
                                    )
                                }
                            }
                        }
                    }

                    // Pull all tracks from indexed_tracks and cached_recently_played_metadata for favorite albums
                    val indexedFavAlbumTracks = dao.getTracksForFavoriteAlbums(limit = maxTracksToFetch * 3)
                        .map { it.toModel() }
                    val cachedFavAlbumTracks = dao.getCachedTracksForFavoriteAlbums(limit = maxTracksToFetch * 2)
                        .map { it.toModel() }
                    val directFavTracks = dao.getFavoriteTracks().map { fav ->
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

                    for (trk in (indexedFavAlbumTracks + cachedFavAlbumTracks + directFavTracks)) {
                        val key = trk.ratingKey.ifBlank { trk.id }
                        if (key.isNotBlank()) {
                            val prev = candidateMap[key]
                            if (prev == null || (prev.lyrics.isBlank() && trk.lyrics.isNotBlank())) {
                                candidateMap[key] = trk
                            }
                        }
                    }
                }

                val allCandidates = candidateMap.values.toList()
                val distinctAlbumsCount = allCandidates
                    .map { it.parentRatingKey.ifBlank { "${it.artist.lowercase()}|${it.album.lowercase()}" } }
                    .distinct()
                    .size

                if (allCandidates.isEmpty()) {
                    return@withContext LyricsPrefetchOutcome(
                        success = true,
                        statusMessage = "No favorite album tracks queued for lyrics pre-fetching",
                        totalCandidateTracks = 0,
                        favoriteAlbumsCount = 0
                    )
                }

                // 2. Partition candidates into already-synced vs needing-fetch
                var alreadySyncedCount = 0
                val tracksToFetch = ArrayList<Track>()

                for (trk in allCandidates) {
                    val key = trk.ratingKey.ifBlank { trk.id }
                    val existingLyrics = trk.lyrics.takeIf { it.isNotBlank() }
                        ?: dao.getCachedLyricsForTrack(key).orEmpty()

                    val hasSynced = LrcParser.containsLrcTimestamps(existingLyrics)
                    if (existingLyrics.isNotBlank()) {
                        OnlineLyricsClient.putSharedInMemoryCache(
                            artist = trk.artist,
                            title = trk.title,
                            resolved = ResolvedLyrics(
                                text = existingLyrics,
                                syncedLrc = if (hasSynced) existingLyrics else "",
                                source = if (hasSynced) "Local Cache (Synced)" else "Local Cache"
                            )
                        )
                    }

                    if (hasSynced) {
                        alreadySyncedCount++
                    } else if (existingLyrics.isBlank() || upgradePlainToSynced) {
                        if (tracksToFetch.size < maxTracksToFetch) {
                            tracksToFetch.add(trk.copy(lyrics = existingLyrics))
                        }
                    }
                }

                if (tracksToFetch.isEmpty()) {
                    val msg = "All $alreadySyncedCount tracks across $distinctAlbumsCount favorite ${if (distinctAlbumsCount == 1) "album" else "albums"} have synced lyrics cached"
                    onProgress(
                        LyricsPrefetchProgress(
                            statusMessage = msg,
                            newlyPrefetchedCount = 0,
                            totalSyncedCount = alreadySyncedCount,
                            totalCandidateTracks = allCandidates.size,
                            favoriteAlbumsCount = distinctAlbumsCount
                        )
                    )
                    return@withContext LyricsPrefetchOutcome(
                        success = true,
                        statusMessage = msg,
                        newlyPrefetchedCount = 0,
                        newlySyncedCount = 0,
                        alreadySyncedCount = alreadySyncedCount,
                        totalSyncedCount = alreadySyncedCount,
                        totalCandidateTracks = allCandidates.size,
                        favoriteAlbumsCount = distinctAlbumsCount
                    )
                }

                onProgress(
                    LyricsPrefetchProgress(
                        statusMessage = "Pre-fetching synced lyrics for ${tracksToFetch.size} favorite album tracks...",
                        newlyPrefetchedCount = 0,
                        totalSyncedCount = alreadySyncedCount,
                        totalCandidateTracks = allCandidates.size,
                        favoriteAlbumsCount = distinctAlbumsCount
                    )
                )

                val newlyPrefetched = AtomicInteger(0)
                val newlySynced = AtomicInteger(0)
                val semaphore = Semaphore(CONCURRENT_TRACK_FETCH_LIMIT)

                // 3. Fetch lyrics in bounded parallel batches, racing Plex Server & Online LRCLIB/Lyrics.ovh
                coroutineScope {
                    tracksToFetch.map { trk ->
                        async {
                            semaphore.withPermit {
                                val key = trk.ratingKey.ifBlank { trk.id }
                                val hadPlainFallback = trk.lyrics.isNotBlank()

                                // Check if another concurrent task in the same album already resolved this track
                                val memHit = onlineLyricsClient.getCachedInMemory(trk.artist, trk.title)
                                val resolved: ResolvedLyrics? = if (memHit != null && memHit.hasSyncedLines) {
                                    memHit
                                } else {
                                    coroutineScope {
                                        val serverDef = async {
                                            if (serverUrl.isNotBlank() && token.isNotBlank() && key.isNotBlank()) {
                                                withTimeoutOrNull(2000L) {
                                                    plexClient.fetchServerLyrics(serverUrl, token, key)
                                                }
                                            } else {
                                                null
                                            }
                                        }
                                        val onlineDef = async {
                                            onlineLyricsClient.fetchOnlineLyrics(
                                                title = trk.title,
                                                artist = trk.artist,
                                                album = trk.album,
                                                durationMs = trk.durationMs
                                            )
                                        }

                                        val srv = serverDef.await()
                                        if (srv != null && srv.text.isNotBlank() && srv.hasSyncedLines) {
                                            onlineDef.cancel()
                                            srv
                                        } else {
                                            val onl = onlineDef.await()
                                            when {
                                                onl != null && onl.hasSyncedLines -> onl
                                                srv != null && srv.text.isNotBlank() -> srv
                                                onl != null && onl.text.isNotBlank() -> onl
                                                else -> null
                                            }
                                        }
                                    }
                                }

                                if (resolved != null && resolved.text.isNotBlank()) {
                                    if (!hadPlainFallback || resolved.hasSyncedLines) {
                                        onlineLyricsClient.putInMemoryCache(trk.artist, trk.title, resolved)
                                        dao.saveTrackLyricsEverywhere(
                                            ratingKey = key,
                                            lyrics = resolved.text,
                                            title = trk.title,
                                            artist = trk.artist,
                                            isSynced = resolved.hasSyncedLines
                                        )
                                        // Ensure the track is also present in cached_recently_played_metadata for offline durability
                                        val existingCache = dao.getCachedRecentlyPlayedByKey(key)
                                        if (existingCache == null) {
                                            dao.upsertCachedRecentlyPlayed(
                                                trk.copy(lyrics = resolved.text).toRecentlyPlayedCacheEntity(
                                                    serverId = serverId,
                                                    sectionId = defaultSectionId
                                                )
                                            )
                                        }
                                        val doneCount = newlyPrefetched.incrementAndGet()
                                        if (resolved.hasSyncedLines) {
                                            newlySynced.incrementAndGet()
                                        }
                                        onProgress(
                                            LyricsPrefetchProgress(
                                                statusMessage = "Pre-fetched lyrics for \"${trk.title}\" ($doneCount/${tracksToFetch.size})...",
                                                newlyPrefetchedCount = doneCount,
                                                totalSyncedCount = alreadySyncedCount + newlySynced.get(),
                                                totalCandidateTracks = allCandidates.size,
                                                favoriteAlbumsCount = distinctAlbumsCount
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }

                val finalPrefetched = newlyPrefetched.get()
                val finalNewlySynced = newlySynced.get()
                val finalTotalSynced = alreadySyncedCount + finalNewlySynced
                val completedAt = System.currentTimeMillis()

                val summary = when {
                    finalPrefetched > 0 ->
                        "Cached lyrics for $finalPrefetched tracks ($finalTotalSynced synced across $distinctAlbumsCount favorite ${if (distinctAlbumsCount == 1) "album" else "albums"})"
                    alreadySyncedCount > 0 ->
                        "Synced lyrics ready for $alreadySyncedCount tracks across $distinctAlbumsCount favorite ${if (distinctAlbumsCount == 1) "album" else "albums"}"
                    else ->
                        "Checked ${tracksToFetch.size} favorite album tracks for online lyrics"
                }

                LyricsPrefetchOutcome(
                    success = true,
                    statusMessage = summary,
                    newlyPrefetchedCount = finalPrefetched,
                    newlySyncedCount = finalNewlySynced,
                    alreadySyncedCount = alreadySyncedCount,
                    totalSyncedCount = finalTotalSynced,
                    totalCandidateTracks = allCandidates.size,
                    favoriteAlbumsCount = distinctAlbumsCount,
                    completedAt = completedAt
                )
            }
        }
    }
}
