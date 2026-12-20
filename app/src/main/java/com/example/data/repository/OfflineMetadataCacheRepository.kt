package com.example.data.repository

import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.PlayHistoryEntity
import com.example.data.local.PlexDao
import com.example.data.local.RecentlyPlayedMetadataCacheEntity
import com.example.data.local.TrackListeningHabitEntity
import com.example.data.local.toIndexedEntity
import com.example.data.local.toRecentlyPlayedCacheEntity
import com.example.data.player.SmartShuffleEngine
import com.example.data.player.SmartShuffleResult
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Room-backed Repository for caching and querying recently played and recently added music metadata.
 * Enables full offline browsing of recently played tracks, their parent albums,
 * recently added albums, and artists even when the device has no network connection.
 */
class OfflineMetadataCacheRepository(
    private val plexDao: PlexDao,
    private val libraryCacheManager: com.example.data.local.LibraryCacheManager? = null
) {

    /**
     * Reactive stream of recently played tracks cached in Room SQLite, ordered by most recent play.
     */
    val cachedRecentlyPlayedTracksFlow: Flow<List<Track>> =
        plexDao.getCachedRecentlyPlayedMetadataFlow(limit = 150)
            .map { entities -> entities.map { it.toModel() } }

    /**
     * Server-scoped reactive stream of recently played tracks cached in Room SQLite.
     */
    fun observeCachedRecentlyPlayedTracksForServer(
        serverId: String,
        limit: Int = 150
    ): Flow<List<Track>> =
        plexDao.getCachedRecentlyPlayedMetadataForServerFlow(serverId, limit)
            .map { entities -> entities.map { it.toModel() } }

    /**
     * Server-scoped reactive count of tracks stored in the offline recently played metadata cache.
     */
    fun observeCachedRecentlyPlayedCountForServer(serverId: String): Flow<Int> =
        plexDao.getCachedRecentlyPlayedCountForServerFlow(serverId)

    /**
     * Server-scoped reactive stream of the latest albums cached in Room for [serverId].
     */
    fun observeCachedRecentlyAddedAlbumsForServer(
        serverId: String,
        limit: Int = 60
    ): Flow<List<Album>> =
        combine(
            plexDao.getRecentlyAddedAlbumsForServerFlow(serverId, limit),
            observeCachedRecentlyPlayedTracksForServer(serverId, limit = 150)
        ) { indexedAlbumEntities, cachedTracks ->
            val indexedAlbums = indexedAlbumEntities.map { it.toModel() }
            val derivedFromRecent = deriveAlbumsFromCachedTracks(cachedTracks)
                .sortedWith(compareByDescending<Album> { it.addedAt }.thenByDescending { it.lastViewedAt })
            (indexedAlbums + derivedFromRecent)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
                .sortedWith(
                    compareByDescending<Album> { it.addedAt }
                        .thenByDescending { it.year }
                        .thenByDescending { it.lastViewedAt }
                )
                .take(limit)
        }

    /**
     * Reactive stream of distinct albums synthesized from cached recently played track metadata,
     * allowing users to browse album details for their recently played music while offline.
     */
    val cachedRecentlyPlayedAlbumsFlow: Flow<List<Album>> =
        cachedRecentlyPlayedTracksFlow.map { tracks ->
            deriveAlbumsFromCachedTracks(tracks)
        }

    /**
     * Reactive stream of the latest albums pulled from the cached Room database
     * (`indexed_albums` ordered by `addedAt DESC, year DESC`, merged with albums derived
     * from `cached_recently_played_metadata`), keeping the 'Recently Added' Pivot section fresh.
     */
    val cachedRecentlyAddedAlbumsFlow: Flow<List<Album>> =
        combine(
            plexDao.getAllCachedRecentlyAddedAlbumsFlow(limit = 60),
            cachedRecentlyPlayedTracksFlow
        ) { indexedAlbumEntities, cachedTracks ->
            val indexedAlbums = indexedAlbumEntities.map { it.toModel() }
            val derivedFromRecent = deriveAlbumsFromCachedTracks(cachedTracks)
                .sortedWith(compareByDescending<Album> { it.addedAt }.thenByDescending { it.lastViewedAt })
            (indexedAlbums + derivedFromRecent)
                .distinctBy { it.ratingKey.ifBlank { it.id } }
                .sortedWith(
                    compareByDescending<Album> { it.addedAt }
                        .thenByDescending { it.year }
                        .thenByDescending { it.lastViewedAt }
                )
                .take(60)
        }

    /**
     * Reactive stream of distinct artists synthesized from cached recently played track metadata,
     * allowing users to browse artist pages for their recently played music while offline.
     */
    val cachedRecentlyPlayedArtistsFlow: Flow<List<Artist>> =
        cachedRecentlyPlayedTracksFlow.map { tracks ->
            deriveArtistsFromCachedTracks(tracks)
        }

    /**
     * Reactive count of tracks stored in the offline recently played metadata cache.
     */
    val cachedTrackCountFlow: Flow<Int> = plexDao.getCachedRecentlyPlayedCountFlow()

    /**
     * Reactive stream of learned listening habits (`playCount`, `skipCount`, `completionCount`,
     * `lastPlayedAt`, `lastSkippedAt`) from Room SQLite to power Smart Shuffle.
     */
    val listeningHabitsFlow: Flow<List<TrackListeningHabitEntity>> =
        plexDao.getAllListeningHabitsFlow()

    /**
     * Returns all learned listening habits keyed by `ratingKey`.
     */
    suspend fun getListeningHabitsMap(): Map<String, TrackListeningHabitEntity> {
        return plexDao.getAllListeningHabits().associateBy { it.ratingKey }
    }

    /**
     * Builds a Smart Shuffle queue ordered by learned listening habits stored in Room SQLite,
     * prioritizing frequently skipped and rarely played tracks.
     */
    suspend fun buildSmartShuffleQueue(
        tracks: List<Track>,
        anchorTrack: Track? = null,
        nowMs: Long = System.currentTimeMillis(),
        jitterMax: Double = 3.5
    ): SmartShuffleResult {
        val habitsMap = getListeningHabitsMap()
        return SmartShuffleEngine.buildSmartShuffleQueue(
            tracks = tracks,
            anchorTrack = anchorTrack,
            habitsByRatingKey = habitsMap,
            nowMs = nowMs,
            jitterMax = jitterMax
        )
    }

    /**
     * Reactive search across cached recently played metadata (title, artist, album, genre).
     */
    fun searchOfflineRecentlyPlayedFlow(query: String, limit: Int = 100): Flow<List<Track>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return cachedRecentlyPlayedTracksFlow
        return plexDao.searchCachedRecentlyPlayedMetadataFlow(trimmed, limit)
            .map { list -> list.map { it.toModel() } }
    }

    /**
     * Snapshots the current list of cached recently played tracks from Room SQLite.
     */
    suspend fun getCachedRecentlyPlayedTracks(limit: Int = 150): List<Track> {
        val roomTracks = plexDao.getCachedRecentlyPlayedMetadata(limit).map { it.toModel() }
        if (roomTracks.isNotEmpty()) {
            return roomTracks
        }
        return libraryCacheManager?.getMostRecentlyUsedTracks(limit)
            ?.filter { it.lastViewedAt > 0L && it.viewCount > 0 }
            ?: emptyList()
    }

    /**
     * Snapshots cached recently played tracks scoped to [serverId] (plus `'local'`).
     * Never falls back to unscoped cross-server LRU entries.
     */
    suspend fun getCachedRecentlyPlayedTracksForServer(
        serverId: String,
        limit: Int = 150
    ): List<Track> {
        if (serverId.isBlank()) return emptyList()
        return plexDao.getCachedRecentlyPlayedMetadataForServer(serverId, limit).map { it.toModel() }
    }

    /**
     * Resolves a track's metadata in O(1) via the LRU disk/memory cache (`LibraryCacheManager`),
     * falling back to Room SQLite (`cached_recently_played_metadata` and `indexed_tracks`) and
     * promoting the entry to MRU on hit.
     */
    suspend fun getTrackMetadataLru(ratingKey: String): Track? {
        val key = ratingKey.trim()
        if (key.isBlank()) return null
        libraryCacheManager?.getTrackMetadata(key)?.let { cached ->
            plexDao.touchCachedRecentlyPlayedAccess(key)
            return cached
        }
        val fromRoom = plexDao.getCachedRecentlyPlayedByKey(key)?.toModel()
            ?: plexDao.getIndexedTrackByKey(key)?.toModel()
        if (fromRoom != null) {
            libraryCacheManager?.putTrackMetadata(fromRoom)
            plexDao.touchCachedRecentlyPlayedAccess(key)
        }
        return fromRoom
    }

    /**
     * Queries the latest albums from the cached Room database (`indexed_albums` and
     * `cached_recently_played_metadata`), ordered by `addedAt DESC, year DESC`.
     */
    suspend fun getCachedRecentlyAddedAlbums(
        serverId: String? = null,
        sectionIds: List<String> = emptyList(),
        limit: Int = 60
    ): List<Album> {
        val indexedEntities = when {
            !serverId.isNullOrBlank() && sectionIds.isNotEmpty() -> {
                plexDao.getRecentlyAddedAlbums(serverId, sectionIds, limit)
                    .ifEmpty { plexDao.getRecentlyAddedAlbumsForServer(serverId, limit) }
            }
            !serverId.isNullOrBlank() -> {
                plexDao.getRecentlyAddedAlbumsForServer(serverId, limit)
            }
            else -> {
                plexDao.getAllCachedRecentlyAddedAlbums(limit)
            }
        }
        val indexedAlbums = indexedEntities.map { it.toModel() }
        val cachedTracks = if (!serverId.isNullOrBlank()) {
            getCachedRecentlyPlayedTracksForServer(serverId, 150)
        } else {
            getCachedRecentlyPlayedTracks(150)
        }
        val derivedAlbums = deriveAlbumsFromCachedTracks(cachedTracks)
        return (indexedAlbums + derivedAlbums)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
            .sortedWith(
                compareByDescending<Album> { it.addedAt }
                    .thenByDescending { it.year }
                    .thenByDescending { it.lastViewedAt }
            )
            .take(limit)
    }

    /**
     * Caches a played track's full metadata into Room (`cached_recently_played_metadata`,
     * `track_listening_habits`, `play_history`, and `indexed_tracks` / `indexed_albums` / `indexed_artists`)
     * so that the track, its album, its artist, and its listening habits are persisted locally.
     */
    suspend fun cacheTrackPlayed(
        track: Track,
        serverId: String = "local",
        sectionId: String = "1",
        playedAt: Long = System.currentTimeMillis()
    ) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return

        val existing = plexDao.getCachedRecentlyPlayedByKey(key)
        val existingHabit = plexDao.getListeningHabitByKey(key)
        val newPlayCount = maxOf(
            existing?.playCount ?: 0,
            existingHabit?.playCount ?: 0,
            track.viewCount
        ).coerceAtLeast(0) + 1
        val mergedSkipCount = maxOf(
            existing?.skipCount ?: 0,
            existingHabit?.skipCount ?: 0,
            track.skipCount
        )
        val mergedLastSkippedAt = maxOf(
            existing?.lastSkippedAt ?: 0L,
            existingHabit?.lastSkippedAt ?: 0L,
            track.lastSkippedAt
        )
        val mergedLyrics = track.lyrics.ifBlank { existing?.lyrics.orEmpty() }
        val mergedThumb = track.thumbUrl.ifBlank { existing?.thumbUrl.orEmpty() }
        val mergedArtistThumb = track.artistThumbUrl.ifBlank { existing?.artistThumbUrl.orEmpty() }
        val mergedParentKey = track.parentRatingKey.ifBlank { existing?.parentRatingKey.orEmpty() }
        val mergedStreamUrl = track.streamUrl.ifBlank { existing?.streamUrl.orEmpty() }
        val mergedBitrate = track.bitrate.ifBlank { existing?.bitrate.orEmpty() }
        val mergedFormat = track.format.ifBlank { existing?.format.orEmpty() }
        val effectiveServerId = serverId.ifBlank { existing?.serverId ?: "local" }

        val enrichedTrack = track.copy(
            id = key,
            ratingKey = key,
            parentRatingKey = mergedParentKey,
            streamUrl = mergedStreamUrl,
            bitrate = mergedBitrate,
            format = mergedFormat,
            thumbUrl = mergedThumb,
            artistThumbUrl = mergedArtistThumb,
            lyrics = mergedLyrics,
            lastViewedAt = playedAt,
            viewCount = newPlayCount,
            skipCount = mergedSkipCount,
            lastSkippedAt = mergedLastSkippedAt
        )

        val cacheEntity = enrichedTrack.toRecentlyPlayedCacheEntity(
            serverId = effectiveServerId,
            sectionId = sectionId,
            playedAt = playedAt,
            playCountOverride = newPlayCount
        )

        plexDao.upsertCachedRecentlyPlayed(cacheEntity)
        libraryCacheManager?.putTrackMetadata(enrichedTrack)
        plexDao.trimCachedRecentlyPlayedToLruLimit(
            com.example.data.local.LibraryCacheManager.DEFAULT_MAX_ROOM_METADATA_CACHE_ENTRIES
        )

        // Update TrackListeningHabitEntity in Room SQLite
        plexDao.upsertListeningHabit(
            TrackListeningHabitEntity(
                ratingKey = key,
                title = enrichedTrack.title,
                artist = enrichedTrack.artist,
                album = enrichedTrack.album,
                playCount = newPlayCount,
                completionCount = existingHabit?.completionCount ?: 0,
                skipCount = mergedSkipCount,
                lastPlayedAt = playedAt,
                lastSkippedAt = mergedLastSkippedAt,
                totalListenDurationMs = existingHabit?.totalListenDurationMs ?: 0L,
                updatedAt = playedAt
            )
        )

        // Record enriched entry in play_history
        plexDao.recordPlay(
            PlayHistoryEntity(
                ratingKey = key,
                title = enrichedTrack.title,
                artist = enrichedTrack.artist,
                album = enrichedTrack.album,
                durationMs = enrichedTrack.durationMs,
                streamUrl = enrichedTrack.streamUrl,
                thumbUrl = enrichedTrack.thumbUrl,
                playedAt = playedAt,
                parentRatingKey = enrichedTrack.parentRatingKey,
                artistThumbUrl = enrichedTrack.artistThumbUrl,
                year = enrichedTrack.year,
                genre = enrichedTrack.genre,
                bitrate = enrichedTrack.bitrate,
                format = enrichedTrack.format,
                trackIndex = enrichedTrack.trackIndex,
                isFavorite = enrichedTrack.isFavorite,
                viewCount = newPlayCount,
                lyrics = enrichedTrack.lyrics,
                skipCount = mergedSkipCount,
                lastSkippedAt = mergedLastSkippedAt
            )
        )

        // Update or insert into indexed tables so album/artist detail queries also work offline
        plexDao.updateIndexedTrackPlayed(key, playedAt)
        if (effectiveServerId.isNotBlank()) {
            plexDao.upsertIndexedTracks(listOf(enrichedTrack.toIndexedEntity(effectiveServerId, sectionId)))
            val albumKey = enrichedTrack.parentRatingKey.trim().ifEmpty {
                "alb_${enrichedTrack.album.trim().lowercase()}_${enrichedTrack.artist.trim().lowercase()}"
            }
            plexDao.upsertIndexedAlbums(
                listOf(
                    IndexedAlbumEntity(
                        serverId = effectiveServerId,
                        ratingKey = albumKey,
                        sectionId = sectionId,
                        title = enrichedTrack.album.ifBlank { "Unknown Album" },
                        artist = enrichedTrack.artist.ifBlank { "Unknown Artist" },
                        year = enrichedTrack.year,
                        thumbUrl = enrichedTrack.thumbUrl.ifBlank { enrichedTrack.artistThumbUrl },
                        trackCount = 1,
                        genre = enrichedTrack.genre.ifBlank { "Music" },
                        addedAt = enrichedTrack.addedAt,
                        lastViewedAt = playedAt
                    )
                )
            )
            val artistKey = "art_${enrichedTrack.artist.trim().ifEmpty { "Unknown Artist" }.lowercase()}"
            plexDao.upsertIndexedArtists(
                listOf(
                    IndexedArtistEntity(
                        serverId = effectiveServerId,
                        ratingKey = artistKey,
                        sectionId = sectionId,
                        name = enrichedTrack.artist.ifBlank { "Unknown Artist" },
                        thumbUrl = enrichedTrack.artistThumbUrl.ifBlank { enrichedTrack.thumbUrl },
                        bio = "",
                        albumCount = 1,
                        trackCount = 1
                    )
                )
            )
        }
    }

    /**
     * Records a track skip event in the local Room database (`track_listening_habits`,
     * `indexed_tracks`, and `cached_recently_played_metadata`) when a user skips a track
     * before completion. Smart Shuffle uses this telemetry to prioritize frequently skipped tracks.
     */
    suspend fun recordTrackSkipped(
        track: Track,
        listenedMs: Long = 0L,
        skippedAt: Long = System.currentTimeMillis()
    ) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return

        val existingHabit = plexDao.getListeningHabitByKey(key)
        val existingCache = plexDao.getCachedRecentlyPlayedByKey(key)
        val effectivePlays = maxOf(
            existingHabit?.playCount ?: 0,
            existingCache?.playCount ?: 0,
            track.viewCount
        )
        val newSkipCount = maxOf(
            existingHabit?.skipCount ?: 0,
            existingCache?.skipCount ?: 0,
            track.skipCount
        ).coerceAtLeast(0) + 1
        val effectiveLastPlayedAt = maxOf(
            existingHabit?.lastPlayedAt ?: 0L,
            existingCache?.lastPlayedAt ?: 0L,
            track.lastViewedAt
        )

        plexDao.upsertListeningHabit(
            TrackListeningHabitEntity(
                ratingKey = key,
                title = track.title.ifBlank { existingHabit?.title.orEmpty() },
                artist = track.artist.ifBlank { existingHabit?.artist.orEmpty() },
                album = track.album.ifBlank { existingHabit?.album.orEmpty() },
                playCount = effectivePlays,
                completionCount = existingHabit?.completionCount ?: 0,
                skipCount = newSkipCount,
                lastPlayedAt = effectiveLastPlayedAt,
                lastSkippedAt = skippedAt,
                totalListenDurationMs = (existingHabit?.totalListenDurationMs ?: 0L) + listenedMs.coerceAtLeast(0L),
                updatedAt = skippedAt
            )
        )

        plexDao.updateIndexedTrackSkipped(key, skippedAt)
        plexDao.updateCachedRecentlyPlayedSkipped(key, skippedAt)
    }

    /**
     * Records a full track completion in the local Room database (`track_listening_habits`).
     */
    suspend fun recordTrackCompleted(
        track: Track,
        listenedMs: Long = track.durationMs,
        completedAt: Long = System.currentTimeMillis()
    ) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return

        val existingHabit = plexDao.getListeningHabitByKey(key)
        val effectivePlays = maxOf(existingHabit?.playCount ?: 0, track.viewCount, 1)
        val newCompletionCount = (existingHabit?.completionCount ?: 0) + 1

        plexDao.upsertListeningHabit(
            TrackListeningHabitEntity(
                ratingKey = key,
                title = track.title.ifBlank { existingHabit?.title.orEmpty() },
                artist = track.artist.ifBlank { existingHabit?.artist.orEmpty() },
                album = track.album.ifBlank { existingHabit?.album.orEmpty() },
                playCount = effectivePlays,
                completionCount = newCompletionCount,
                skipCount = maxOf(existingHabit?.skipCount ?: 0, track.skipCount),
                lastPlayedAt = maxOf(existingHabit?.lastPlayedAt ?: 0L, track.lastViewedAt, completedAt),
                lastSkippedAt = maxOf(existingHabit?.lastSkippedAt ?: 0L, track.lastSkippedAt),
                totalListenDurationMs = (existingHabit?.totalListenDurationMs ?: 0L) + listenedMs.coerceAtLeast(0L),
                updatedAt = completedAt
            )
        )
    }

    /**
     * Caches a batch of recently played tracks fetched from a Plex server into Room SQLite.
     * Preserves any newer local play timestamps or higher local play/skip counts.
     */
    suspend fun cacheBatchFromServer(
        tracks: List<Track>,
        serverId: String,
        sectionId: String = "1"
    ) {
        if (tracks.isEmpty()) return
        val now = System.currentTimeMillis()
        val entities = ArrayList<RecentlyPlayedMetadataCacheEntity>(tracks.size)
        for ((index, track) in tracks.withIndex()) {
            val key = track.ratingKey.ifBlank { track.id }
            if (key.isBlank()) continue
            val existing = plexDao.getCachedRecentlyPlayedByKey(key)
            val existingHabit = plexDao.getListeningHabitByKey(key)
            val fallbackPlayedAt = now - (index * 1000L)
            val effectivePlayedAt = maxOf(
                track.lastViewedAt,
                existing?.lastPlayedAt ?: 0L,
                existingHabit?.lastPlayedAt ?: 0L
            ).let { if (it > 0L) it else fallbackPlayedAt }
            val effectivePlayCount = maxOf(
                track.viewCount,
                existing?.playCount ?: 0,
                existingHabit?.playCount ?: 0,
                1
            )
            val effectiveSkipCount = maxOf(
                track.skipCount,
                existing?.skipCount ?: 0,
                existingHabit?.skipCount ?: 0
            )
            val effectiveLastSkippedAt = maxOf(
                track.lastSkippedAt,
                existing?.lastSkippedAt ?: 0L,
                existingHabit?.lastSkippedAt ?: 0L
            )
            entities.add(
                track.toRecentlyPlayedCacheEntity(
                    serverId = serverId.ifBlank { existing?.serverId ?: "local" },
                    sectionId = sectionId,
                    playedAt = effectivePlayedAt,
                    playCountOverride = effectivePlayCount
                ).copy(
                    streamUrl = track.streamUrl.ifBlank { existing?.streamUrl.orEmpty() },
                    bitrate = track.bitrate.ifBlank { existing?.bitrate.orEmpty() },
                    format = track.format.ifBlank { existing?.format.orEmpty() },
                    lyrics = track.lyrics.ifBlank { existing?.lyrics.orEmpty() },
                    thumbUrl = track.thumbUrl.ifBlank { existing?.thumbUrl.orEmpty() },
                    artistThumbUrl = track.artistThumbUrl.ifBlank { existing?.artistThumbUrl.orEmpty() },
                    skipCount = effectiveSkipCount,
                    lastSkippedAt = effectiveLastSkippedAt
                )
            )
        }
        if (entities.isNotEmpty()) {
            plexDao.upsertCachedRecentlyPlayedBatch(entities)
            plexDao.syncListeningHabitsFromRecentlyPlayedCache(now)
            plexDao.trimCachedRecentlyPlayedToLruLimit(
                com.example.data.local.LibraryCacheManager.DEFAULT_MAX_ROOM_METADATA_CACHE_ENTRIES
            )
            libraryCacheManager?.putTrackMetadataBatch(entities.map { it.toModel() })
        }
    }

    /**
     * Synchronizes the Room metadata cache with `play_history`, `indexed_tracks`, and
     * `track_listening_habits` so all historical plays and skips are available offline.
     */
    suspend fun syncFromHistoryAndIndexedTracks(serverId: String? = null) {
        plexDao.backfillMetadataCacheFromPlayHistory()
        if (!serverId.isNullOrBlank()) {
            plexDao.syncRecentlyPlayedMetadataCacheFromIndexedTracks(serverId)
        }
        plexDao.pruneUnplayedVisitedTracksFromMetadataCache()
        plexDao.syncListeningHabitsFromRecentlyPlayedCache()
    }

    suspend fun updateFavoriteStatus(ratingKey: String, isFavorite: Boolean) {
        plexDao.updateCachedRecentlyPlayedFavorite(ratingKey, isFavorite)
        libraryCacheManager?.getTrackMetadata(ratingKey)?.let { existing ->
            libraryCacheManager.putTrackMetadata(existing.copy(isFavorite = isFavorite))
        }
    }

    /**
     * Looks up cached lyrics for a track across the LRU disk metadata cache and Room SQLite tables
     * (`cached_recently_played_metadata`, `indexed_tracks`, `play_history`).
     */
    suspend fun getCachedLyrics(ratingKey: String): String? {
        if (ratingKey.isBlank()) return null
        val lruLyrics = libraryCacheManager?.peekTrackMetadataFast(ratingKey)?.lyrics?.takeIf { it.isNotBlank() }
        if (lruLyrics != null) {
            libraryCacheManager?.touchTrackMetadata(ratingKey)
            return lruLyrics
        }
        return plexDao.getCachedLyricsForTrack(ratingKey)?.takeIf { it.isNotBlank() }
    }

    /**
     * Persists resolved lyrics (from Plex server or free online sources) into Room SQLite
     * and the LRU disk track metadata cache so they are permanently available offline.
     */
    suspend fun saveTrackLyrics(
        ratingKey: String,
        lyrics: String,
        title: String = "",
        artist: String = "",
        isSynced: Boolean = com.example.data.remote.LrcParser.containsLrcTimestamps(lyrics)
    ) {
        if ((ratingKey.isBlank() && title.isBlank()) || lyrics.isBlank()) return
        plexDao.saveTrackLyricsEverywhere(
            ratingKey = ratingKey,
            lyrics = lyrics,
            title = title,
            artist = artist,
            isSynced = isSynced
        )
        val detectedLang = com.example.data.player.SongLanguageDetector.detectFromTrack(
            track = Track(
                id = ratingKey,
                ratingKey = ratingKey,
                title = title,
                artist = artist,
                album = "",
                durationMs = 0L,
                streamUrl = "",
                thumbUrl = "",
                lyrics = lyrics
            ),
            extraLyrics = lyrics
        )
        if (detectedLang.isKnown && detectedLang.confidence >= 0.75f) {
            plexDao.saveTrackLanguageEverywhere(
                ratingKey = ratingKey,
                languageCode = detectedLang.code,
                artist = artist
            )
        }
        if (ratingKey.isNotBlank()) {
            libraryCacheManager?.getTrackMetadata(ratingKey)?.let { existing ->
                val updatedLang = if (detectedLang.isKnown && detectedLang.confidence >= 0.75f) {
                    detectedLang.code
                } else {
                    existing.languageCode
                }
                libraryCacheManager.putTrackMetadata(
                    existing.copy(lyrics = lyrics, languageCode = updatedLang)
                )
            }
        }
    }

    suspend fun saveTrackLanguage(
        ratingKey: String,
        languageCode: String,
        artist: String = ""
    ) {
        val normalized = com.example.data.player.SongLanguageDetector.normalizeCode(languageCode)
        if (normalized.isBlank()) return
        plexDao.saveTrackLanguageEverywhere(
            ratingKey = ratingKey,
            languageCode = normalized,
            artist = artist
        )
        if (ratingKey.isNotBlank()) {
            libraryCacheManager?.getTrackMetadata(ratingKey)?.let { existing ->
                libraryCacheManager.putTrackMetadata(existing.copy(languageCode = normalized))
            }
        }
    }

    suspend fun removeCachedTrack(ratingKey: String) {
        plexDao.deleteCachedRecentlyPlayed(ratingKey)
        libraryCacheManager?.removeTrackMetadata(ratingKey)
    }

    suspend fun clearOfflineCache() {
        plexDao.clearCachedRecentlyPlayed()
        libraryCacheManager?.trackMetadataDiskCache?.clear()
    }

    /**
     * Stores a frequently accessed track's complete metadata in Room SQLite
     * and triggers proactive background offline album art caching so that the track,
     * its album, its artist, and its artwork remain functional when network conditions are poor.
     */
    suspend fun cacheFrequentlyAccessedTrack(
        track: Track,
        serverId: String = "local",
        sectionId: String = "1"
    ) {
        val key = track.ratingKey.ifBlank { track.id }
        if (key.isBlank()) return

        // 1. Persist track metadata in Room SQLite
        cacheTrackPlayed(
            track = track,
            serverId = serverId,
            sectionId = sectionId,
            playedAt = if (track.lastViewedAt > 0L) track.lastViewedAt else System.currentTimeMillis()
        )

        // 2. Pre-cache album artwork for offline availability
        com.example.data.remote.OnlineArtworkClient.preloadArtworkForTrack(track)
    }

    /**
     * Stores a frequently accessed album and all its associated tracks in Room SQLite,
     * pre-caching album artwork to ensure the entire album remains browsable and playable offline.
     */
    suspend fun cacheFrequentlyAccessedAlbum(
        album: Album,
        tracks: List<Track>,
        serverId: String = "local",
        sectionId: String = "1"
    ) {
        val effectiveServerId = serverId.ifBlank { "local" }
        val albumKey = album.ratingKey.ifBlank { album.id }
        if (albumKey.isBlank()) return

        // Save album entity to indexed_albums
        plexDao.upsertIndexedAlbums(
            listOf(
                album.toIndexedEntity(effectiveServerId, sectionId)
            )
        )

        // Save all album tracks to indexed_tracks and disk LRU metadata cache without polluting
        // cached_recently_played_metadata (visiting an album must never mark its tracks as played).
        if (tracks.isNotEmpty()) {
            val entities = tracks.map { trk ->
                trk.toIndexedEntity(effectiveServerId, sectionId)
            }
            plexDao.upsertIndexedTracks(entities)
            libraryCacheManager?.putTrackMetadataBatch(tracks)

            // Preload artist art once if available
            val artistThumb = tracks.firstNotNullOfOrNull { it.artistThumbUrl.ifBlank { null } }
            if (!artistThumb.isNullOrBlank()) {
                val artistMetaKey = com.example.data.remote.OnlineArtworkClient.artistCacheKey(album.artist)
                com.example.data.remote.OnlineArtworkClient.cacheArtworkToDiskLocally(artistThumb, metaKey = artistMetaKey)
            }
        }

        // Preload album art directly once
        val effectiveAlbumThumb = album.thumbUrl.ifBlank { tracks.firstNotNullOfOrNull { it.thumbUrl.ifBlank { null } } }
        if (!effectiveAlbumThumb.isNullOrBlank()) {
            val albumMetaKey = com.example.data.remote.OnlineArtworkClient.albumCacheKey(album.artist, album.title)
            com.example.data.remote.OnlineArtworkClient.cacheArtworkToDiskLocally(effectiveAlbumThumb, metaKey = albumMetaKey)
        }
    }

    /**
     * Removes any tracks from `cached_recently_played_metadata` that were previously inserted
     * merely from visiting an album or syncing an unplayed catalog (zero server plays and absent
     * from local `play_history`).
     */
    suspend fun pruneUnplayedVisitedTracks() {
        plexDao.pruneUnplayedVisitedTracksFromMetadataCache()
    }

    /**
     * Retrieves frequently accessed tracks stored in the local Room database,
     * ordered by a composite score of play count, favorite status, and recent access,
     * ensuring immediate offline functionality.
     */
    suspend fun getFrequentlyAccessedTracks(limit: Int = 100): List<Track> {
        val cached = getCachedRecentlyPlayedTracks(limit)
        val favorites = plexDao.getFavoriteTracks().map { fav ->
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
        val habits = plexDao.getAllListeningHabits().associateBy { it.ratingKey }

        return (favorites + cached)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
            .sortedByDescending { trk ->
                val key = trk.ratingKey.ifBlank { trk.id }
                val habit = habits[key]
                val plays = habit?.playCount ?: trk.viewCount
                val favWeight = if (trk.isFavorite) 100 else 0
                val recentWeight = if (trk.lastViewedAt > 0L) 50 else 0
                plays * 10 + favWeight + recentWeight
            }
            .take(limit)
    }

    /**
     * Proactively pre-caches artwork for a list of tracks so that album covers and artist art
     * are stored in local disk cache before poor network conditions or offline transit occur.
     */
    suspend fun preloadFrequentlyAccessedArtwork(tracks: List<Track>, limit: Int = 30) {
        val toPreload = tracks.take(limit)
        for (trk in toPreload) {
            com.example.data.remote.OnlineArtworkClient.preloadArtworkForTrack(trk)
        }
    }

    /**
     * Caches full track metadata (e.g., tracks pulled from Plex playlists or browsed albums)
     * into Room's `indexed_tracks` table and the LRU disk cache for offline browsing,
     * preserving any existing local lyrics, ratings, or favorite flags without falsely
     * marking unplayed tracks as recently played.
     */
    suspend fun cacheTracksMetadataForOffline(
        tracks: List<Track>,
        serverId: String,
        sectionId: String = "1"
    ): Int {
        if (tracks.isEmpty()) return 0
        val effectiveServerId = serverId.trim().ifBlank { "local" }
        val normalized = tracks
            .filter { it.ratingKey.isNotBlank() || it.id.isNotBlank() }
            .distinctBy { it.ratingKey.ifBlank { it.id } }
        if (normalized.isEmpty()) return 0

        val keys = normalized.map { it.ratingKey.ifBlank { it.id } }
        val existingByKey = keys.chunked(200)
            .flatMap { chunk -> plexDao.getIndexedTracksByKeys(effectiveServerId, chunk) }
            .associateBy { it.ratingKey }

        val entitiesToUpsert = normalized.map { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            val existing = existingByKey[key]
            val mergedTrack = trk.copy(
                id = key,
                ratingKey = key,
                parentRatingKey = trk.parentRatingKey.ifBlank { existing?.parentRatingKey.orEmpty() },
                streamUrl = trk.streamUrl.ifBlank { existing?.streamUrl.orEmpty() },
                thumbUrl = trk.thumbUrl.ifBlank { existing?.thumbUrl.orEmpty() },
                artistThumbUrl = trk.artistThumbUrl.ifBlank { existing?.artistThumbUrl.orEmpty() },
                bitrate = trk.bitrate.ifBlank { existing?.bitrate.orEmpty() },
                format = trk.format.ifBlank { existing?.format.orEmpty() },
                lyrics = trk.lyrics.ifBlank { existing?.lyrics.orEmpty() },
                isFavorite = trk.isFavorite || (existing?.isFavorite == true),
                userRating = if (trk.userRating > 0f) trk.userRating else (existing?.userRating ?: 0f),
                viewCount = maxOf(trk.viewCount, existing?.viewCount ?: 0),
                lastViewedAt = maxOf(trk.lastViewedAt, existing?.lastViewedAt ?: 0L),
                addedAt = maxOf(trk.addedAt, existing?.addedAt ?: 0L),
                skipCount = maxOf(trk.skipCount, existing?.skipCount ?: 0),
                lastSkippedAt = maxOf(trk.lastSkippedAt, existing?.lastSkippedAt ?: 0L)
            )
            libraryCacheManager?.putTrackMetadata(mergedTrack)
            mergedTrack.toIndexedEntity(
                serverId = effectiveServerId,
                sectionId = existing?.sectionId?.ifBlank { sectionId } ?: sectionId
            )
        }

        entitiesToUpsert.chunked(250).forEach { batch ->
            plexDao.upsertIndexedTracks(batch)
        }
        return entitiesToUpsert.size
    }

    /**
     * Unified offline track metadata resolver checking LRU memory/disk cache, Room recently played
     * metadata, Room indexed tracks, and Room cached playlist tracks.
     */
    suspend fun getOfflineTrackMetadata(ratingKey: String): Track? {
        val cleanKey = ratingKey.trim()
        if (cleanKey.isBlank()) return null

        libraryCacheManager?.getTrackMetadata(cleanKey)?.let { return it }

        plexDao.getCachedRecentlyPlayedByKey(cleanKey)?.toModel()?.let {
            libraryCacheManager?.putTrackMetadata(it)
            return it
        }

        plexDao.getIndexedTrackByKey(cleanKey)?.toModel()?.let {
            libraryCacheManager?.putTrackMetadata(it)
            return it
        }

        plexDao.getPlaylistTrackMetadataByRatingKey(cleanKey)?.toTrackModel()?.let {
            libraryCacheManager?.putTrackMetadata(it)
            return it
        }

        return null
    }

    companion object {
        fun deriveAlbumsFromCachedTracks(tracks: List<Track>): List<Album> {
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
                .sortedByDescending { it.lastViewedAt }
        }

        fun deriveArtistsFromCachedTracks(tracks: List<Track>): List<Artist> {
            if (tracks.isEmpty()) return emptyList()
            return tracks
                .groupBy { it.artist.trim().ifEmpty { "Unknown Artist" }.lowercase() }
                .map { (lowerKey, artistTracks) ->
                    val displayName = artistTracks.firstOrNull()?.artist?.trim()?.ifEmpty { null }
                        ?: "Unknown Artist"
                    val thumbUrl = artistTracks.firstNotNullOfOrNull { it.artistThumbUrl.ifBlank { null } }
                        ?: artistTracks.firstNotNullOfOrNull { it.thumbUrl.ifBlank { null } }
                        .orEmpty()
                    val albumCount = artistTracks.map { it.album.trim().lowercase() }.distinct().size.coerceAtLeast(1)
                    Artist(
                        id = "art_$lowerKey",
                        ratingKey = "art_$lowerKey",
                        name = displayName,
                        thumbUrl = thumbUrl,
                        bio = "Cached for offline browsing (${artistTracks.size} recently played ${if (artistTracks.size == 1) "song" else "songs"})",
                        albumCount = albumCount,
                        trackCount = artistTracks.size
                    )
                }
                .sortedBy { it.name.lowercase() }
        }
    }
}
