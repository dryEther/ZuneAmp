package com.example.data.local

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Durable file-backed snapshot manager for offline metadata cache, favorites, listening habits,
 * pinned items, and indexed library catalog (`indexed_tracks`, `indexed_albums`, `indexed_artists`).
 *
 * Ensures that across APK / Google Play version updates, schema migrations, or server ID re-keying,
 * the user's offline cache and synced library catalog are never lost.
 */
class OfflineCacheBackupManager(private val context: Context) {

    private val backupFile: File
        get() = File(context.filesDir, BACKUP_FILE_NAME)

    private val tempBackupFile: File
        get() = File(context.filesDir, "$BACKUP_FILE_NAME.tmp")

    /**
     * Writes a streaming JSON backup of all offline cache and indexed library tables.
     */
    suspend fun saveSnapshot(dao: PlexDao, allowEmptyOverwrite: Boolean = false) = withContext(Dispatchers.IO) {
        fileMutex.withLock {
            runCatching {
                val servers = dao.getAllServers()
                val recentlyPlayed = dao.getAllCachedRecentlyPlayedMetadataForBackup(limit = 500)
                val favorites = dao.getFavoriteTracks()
                val habits = dao.getAllListeningHabits()
                val pins = dao.getPinnedItems()
                val totalTracksCount = dao.getTotalIndexedTracksCount()
                val totalAlbumsCount = dao.getTotalIndexedAlbumsCount()
                val totalArtistsCount = dao.getTotalIndexedArtistsCount()
                val playlists = dao.getAllCachedPlaylists().filterNot { it.isDeletedLocally }
                val playlistTracks = playlists.flatMap { pl -> dao.getPlaylistTracks(pl.id) }

                // Don't overwrite a non-empty backup with a completely empty database unless explicitly requested
                if (!allowEmptyOverwrite &&
                    recentlyPlayed.isEmpty() &&
                    favorites.isEmpty() &&
                    totalTracksCount == 0 &&
                    totalAlbumsCount == 0 &&
                    totalArtistsCount == 0 &&
                    playlists.isEmpty() &&
                    backupFile.exists() &&
                    backupFile.length() > 256L
                ) {
                    return@runCatching
                }

                FileOutputStream(tempBackupFile).use { fos ->
                    BufferedWriter(OutputStreamWriter(fos, Charsets.UTF_8), 64 * 1024).use { bw ->
                        JsonWriter(bw).use { writer ->
                            writer.writeSnapshotStreaming(
                                dao = dao,
                                servers = servers,
                                recentlyPlayed = recentlyPlayed,
                                favorites = favorites,
                                habits = habits,
                                pins = pins,
                                playlists = playlists,
                                playlistTracks = playlistTracks
                            )
                        }
                    }
                }

                if (tempBackupFile.exists() && tempBackupFile.length() > 0L) {
                    if (!tempBackupFile.renameTo(backupFile)) {
                        tempBackupFile.copyTo(backupFile, overwrite = true)
                        tempBackupFile.delete()
                    }
                }
            }
        }
    }

    /**
     * Deletes the persisted offline backup snapshot (e.g. when the user explicitly disconnects
     * their last Plex server so it is not resurrected on next app launch).
     */
    suspend fun clearSnapshot() = withContext(Dispatchers.IO) {
        fileMutex.withLock {
            runCatching {
                backupFile.delete()
                tempBackupFile.delete()
            }
        }
    }

    /**
     * Checks if Room's offline metadata cache or indexed catalog was cleared or orphaned (e.g. after
     * a version update) and restores records from the persistent JSON backup in `filesDir`.
     *
     * @return true if any data was restored into Room.
     */
    suspend fun restoreIfNeeded(dao: PlexDao, activeServerId: String?): Boolean = withContext(Dispatchers.IO) {
        fileMutex.withLock {
            if (!backupFile.exists() || backupFile.length() <= 16L) {
                if (!activeServerId.isNullOrBlank()) {
                    runCatching { dao.consolidateOrphanedLibraryToServer(activeServerId) }
                }
                return@withLock false
            }

            val existingCacheCount = runCatching { dao.getCachedRecentlyPlayedCount() }.getOrDefault(0)
            val existingTrackCount = runCatching { dao.getTotalIndexedTracksCount() }.getOrDefault(0)
            val existingAlbumCount = runCatching { dao.getTotalIndexedAlbumsCount() }.getOrDefault(0)
            val existingArtistCount = runCatching { dao.getTotalIndexedArtistsCount() }.getOrDefault(0)
            val existingFavCount = runCatching { dao.getFavoriteRatingKeys().size }.getOrDefault(0)
            val existingHabitsCount = runCatching { dao.getAllListeningHabits().size }.getOrDefault(0)
            val existingPlaylistsCount = runCatching { dao.getAllCachedPlaylists().size }.getOrDefault(0)
            val existingServersCount = runCatching { dao.getAllServers().size }.getOrDefault(0)

            // If all primary tables are already populated, just consolidate orphaned serverIds
            if (existingServersCount > 0 &&
                existingCacheCount > 0 &&
                existingTrackCount > 0 &&
                existingAlbumCount > 0 &&
                existingArtistCount > 0 &&
                existingPlaylistsCount > 0
            ) {
                if (!activeServerId.isNullOrBlank()) {
                    runCatching { dao.consolidateOrphanedLibraryToServer(activeServerId) }
                }
                return@withLock false
            }

            var restoredAny = false
            runCatching {
                FileInputStream(backupFile).use { fis ->
                    BufferedReader(InputStreamReader(fis, Charsets.UTF_8), 64 * 1024).use { br ->
                        JsonReader(br).use { reader ->
                            restoredAny = reader.readAndRestoreSnapshot(
                                dao = dao,
                                activeServerId = activeServerId,
                                restoreCache = existingCacheCount == 0,
                                restoreFavorites = existingFavCount == 0,
                                restoreHabits = existingHabitsCount == 0,
                                restoreTracks = existingTrackCount == 0,
                                restoreAlbums = existingAlbumCount == 0,
                                restoreArtists = existingArtistCount == 0,
                                restorePlaylists = existingPlaylistsCount == 0
                            )
                        }
                    }
                }
                if (!activeServerId.isNullOrBlank()) {
                    dao.consolidateOrphanedLibraryToServer(activeServerId)
                }
            }
            restoredAny
        }
    }

    private suspend fun JsonWriter.writeSnapshotStreaming(
        dao: PlexDao,
        servers: List<PlexServerEntity>,
        recentlyPlayed: List<RecentlyPlayedMetadataCacheEntity>,
        favorites: List<FavoriteTrackEntity>,
        habits: List<TrackListeningHabitEntity>,
        pins: List<PinnedItemEntity>,
        playlists: List<CachedPlaylistEntity>,
        playlistTracks: List<CachedPlaylistTrackEntity>
    ) {
        beginObject()
        name("version").value(2)
        name("savedAt").value(System.currentTimeMillis())

        name("servers")
        beginArray()
        for (s in servers) {
            beginObject()
            name("id").value(s.id)
            name("name").value(s.name)
            name("serverUrl").value(s.serverUrl)
            // Never persist plaintext Plex auth tokens in offline cache snapshot JSON.
            name("token").value("")
            name("isActive").value(s.isActive)
            name("selectedSectionIds").value(s.selectedSectionIds)
            name("availableSectionsJson").value(s.availableSectionsJson)
            name("lastSyncedAt").value(s.lastSyncedAt)
            name("backgroundSyncEnabled").value(s.backgroundSyncEnabled)
            name("createdAt").value(s.createdAt)
            endObject()
        }
        endArray()

        name("recentlyPlayed")
        beginArray()
        for (c in recentlyPlayed) {
            beginObject()
            name("ratingKey").value(c.ratingKey)
            name("serverId").value(c.serverId)
            name("sectionId").value(c.sectionId)
            name("parentRatingKey").value(c.parentRatingKey)
            name("title").value(c.title)
            name("artist").value(c.artist)
            name("album").value(c.album)
            name("durationMs").value(c.durationMs)
            name("streamUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(c.streamUrl))
            name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(c.thumbUrl))
            name("artistThumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(c.artistThumbUrl))
            name("year").value(c.year)
            name("genre").value(c.genre)
            name("bitrate").value(c.bitrate)
            name("format").value(c.format)
            name("trackIndex").value(c.trackIndex)
            name("isFavorite").value(c.isFavorite)
            name("lyrics").value(c.lyrics)
            name("addedAt").value(c.addedAt)
            name("lastPlayedAt").value(c.lastPlayedAt)
            name("playCount").value(c.playCount)
            name("skipCount").value(c.skipCount)
            name("lastSkippedAt").value(c.lastSkippedAt)
            name("cachedAt").value(c.cachedAt)
            name("fileSizeBytes").value(c.fileSizeBytes)
            name("filePath").value(c.filePath)
            name("languageCode").value(c.languageCode)
            endObject()
        }
        endArray()

        name("favorites")
        beginArray()
        for (f in favorites) {
            beginObject()
            name("ratingKey").value(f.ratingKey)
            name("title").value(f.title)
            name("artist").value(f.artist)
            name("album").value(f.album)
            name("durationMs").value(f.durationMs)
            name("streamUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(f.streamUrl))
            name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(f.thumbUrl))
            name("artistThumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(f.artistThumbUrl))
            name("addedAt").value(f.addedAt)
            endObject()
        }
        endArray()

        name("habits")
        beginArray()
        for (h in habits) {
            beginObject()
            name("ratingKey").value(h.ratingKey)
            name("title").value(h.title)
            name("artist").value(h.artist)
            name("album").value(h.album)
            name("playCount").value(h.playCount)
            name("completionCount").value(h.completionCount)
            name("skipCount").value(h.skipCount)
            name("lastPlayedAt").value(h.lastPlayedAt)
            name("lastSkippedAt").value(h.lastSkippedAt)
            name("totalListenDurationMs").value(h.totalListenDurationMs)
            name("updatedAt").value(h.updatedAt)
            endObject()
        }
        endArray()

        name("pins")
        beginArray()
        for (p in pins) {
            beginObject()
            name("itemId").value(p.itemId)
            name("itemType").value(p.itemType)
            name("title").value(p.title)
            name("subtitle").value(p.subtitle)
            name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(p.thumbUrl))
            name("colorHex").value(p.colorHex)
            name("pinnedAt").value(p.pinnedAt)
            endObject()
        }
        endArray()

        name("albums")
        beginArray()
        var albumOffset = 0
        while (albumOffset < MAX_BACKUP_ALBUMS) {
            val page = dao.getAllIndexedAlbumsDelta(limit = STREAM_PAGE_SIZE, offset = albumOffset)
            if (page.isEmpty()) break
            for (a in page) {
                beginObject()
                name("serverId").value(a.serverId)
                name("ratingKey").value(a.ratingKey)
                name("sectionId").value(a.sectionId)
                name("title").value(a.title)
                name("artist").value(a.artist)
                name("year").value(a.year)
                name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(a.thumbUrl))
                name("trackCount").value(a.trackCount)
                name("genre").value(a.genre)
                name("addedAt").value(a.addedAt)
                name("lastViewedAt").value(a.lastViewedAt)
                endObject()
            }
            if (page.size < STREAM_PAGE_SIZE) break
            albumOffset += page.size
        }
        endArray()

        name("artists")
        beginArray()
        var artistOffset = 0
        while (artistOffset < MAX_BACKUP_ARTISTS) {
            val page = dao.getAllIndexedArtistsDelta(limit = STREAM_PAGE_SIZE, offset = artistOffset)
            if (page.isEmpty()) break
            for (ar in page) {
                beginObject()
                name("serverId").value(ar.serverId)
                name("ratingKey").value(ar.ratingKey)
                name("sectionId").value(ar.sectionId)
                name("name").value(ar.name)
                name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(ar.thumbUrl))
                name("bio").value(ar.bio)
                name("albumCount").value(ar.albumCount)
                name("trackCount").value(ar.trackCount)
                endObject()
            }
            if (page.size < STREAM_PAGE_SIZE) break
            artistOffset += page.size
        }
        endArray()

        name("tracks")
        beginArray()
        var trackOffset = 0
        while (trackOffset < MAX_BACKUP_TRACKS) {
            val page = dao.getAllIndexedTracksDelta(limit = STREAM_PAGE_SIZE, offset = trackOffset)
            if (page.isEmpty()) break
            for (t in page) {
                beginObject()
                name("serverId").value(t.serverId)
                name("ratingKey").value(t.ratingKey)
                name("sectionId").value(t.sectionId)
                name("parentRatingKey").value(t.parentRatingKey)
                name("title").value(t.title)
                name("artist").value(t.artist)
                name("album").value(t.album)
                name("durationMs").value(t.durationMs)
                name("streamUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(t.streamUrl))
                name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(t.thumbUrl))
                name("artistThumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(t.artistThumbUrl))
                name("year").value(t.year)
                name("genre").value(t.genre)
                name("bitrate").value(t.bitrate)
                name("format").value(t.format)
                name("trackIndex").value(t.trackIndex)
                name("addedAt").value(t.addedAt)
                name("lastViewedAt").value(t.lastViewedAt)
                name("viewCount").value(t.viewCount)
                name("skipCount").value(t.skipCount)
                name("lastSkippedAt").value(t.lastSkippedAt)
                name("isFavorite").value(t.isFavorite)
                name("lyrics").value(t.lyrics)
                name("fileSizeBytes").value(t.fileSizeBytes)
                name("filePath").value(t.filePath)
                name("languageCode").value(t.languageCode)
                endObject()
            }
            if (page.size < STREAM_PAGE_SIZE) break
            trackOffset += page.size
        }
        endArray()

        name("cachedPlaylists")
        beginArray()
        for (pl in playlists) {
            beginObject()
            name("id").value(pl.id)
            name("serverId").value(pl.serverId)
            name("plexRatingKey").value(pl.plexRatingKey)
            name("title").value(pl.title)
            name("description").value(pl.description)
            name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(pl.thumbUrl))
            name("trackCount").value(pl.trackCount)
            name("durationTotalMs").value(pl.durationTotalMs)
            name("isAiGenerated").value(pl.isAiGenerated)
            name("isSystemPlaylist").value(pl.isSystemPlaylist)
            name("isSmartPlexPlaylist").value(pl.isSmartPlexPlaylist)
            name("aiPrompt").value(pl.aiPrompt)
            name("aiProviderLabel").value(pl.aiProviderLabel)
            name("updatedAtMs").value(pl.updatedAtMs)
            name("lastSyncedAtMs").value(pl.lastSyncedAtMs)
            name("syncState").value(pl.syncState)
            endObject()
        }
        endArray()

        name("cachedPlaylistTracks")
        beginArray()
        for (pt in playlistTracks) {
            beginObject()
            name("playlistId").value(pt.playlistId)
            name("position").value(pt.position)
            name("trackRatingKey").value(pt.trackRatingKey)
            name("plexPlaylistItemId").value(pt.plexPlaylistItemId)
            name("serverId").value(pt.serverId)
            name("parentRatingKey").value(pt.parentRatingKey)
            name("title").value(pt.title)
            name("artist").value(pt.artist)
            name("album").value(pt.album)
            name("durationMs").value(pt.durationMs)
            name("streamUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(pt.streamUrl))
            name("thumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(pt.thumbUrl))
            name("artistThumbUrl").value(KeystoreSecretVault.stripPlexTokenFromUrl(pt.artistThumbUrl))
            name("year").value(pt.year)
            name("genre").value(pt.genre)
            name("bitrate").value(pt.bitrate)
            name("format").value(pt.format)
            name("trackIndex").value(pt.trackIndex)
            name("isFavorite").value(pt.isFavorite)
            name("userRating").value(pt.userRating.toDouble())
            name("lyrics").value(pt.lyrics)
            name("addedAt").value(pt.addedAt)
            name("lastViewedAt").value(pt.lastViewedAt)
            name("viewCount").value(pt.viewCount)
            name("cachedAtMs").value(pt.cachedAtMs)
            endObject()
        }
        endArray()

        endObject()
    }

    private suspend fun JsonReader.readAndRestoreSnapshot(
        dao: PlexDao,
        activeServerId: String?,
        restoreCache: Boolean,
        restoreFavorites: Boolean,
        restoreHabits: Boolean,
        restoreTracks: Boolean,
        restoreAlbums: Boolean,
        restoreArtists: Boolean,
        restorePlaylists: Boolean
    ): Boolean {
        if (peek() != JsonToken.BEGIN_OBJECT) return false
        var restoredAny = false
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "servers" -> {
                    val existingServers = dao.getAllServers()
                    if (existingServers.isEmpty() && peek() == JsonToken.BEGIN_ARRAY) {
                        val storedTokensById = runCatching {
                            PlexServerStorage(context).getAllServers().associate { it.id to it.token }
                        }.getOrDefault(emptyMap())
                        beginArray()
                        while (hasNext()) {
                            val s = readServerEntity()
                            if (s != null) {
                                val resolvedToken = s.token.ifBlank { storedTokensById[s.id].orEmpty() }
                                // Preserve saved server profile even if Keystore token decryption is temporarily
                                // unavailable during cold wake so offline cached browsing works without reconnect prompts.
                                if (resolvedToken.isNotBlank() || s.serverUrl.isNotBlank()) {
                                    dao.upsertServer(s.copy(token = resolvedToken))
                                    restoredAny = true
                                }
                            }
                        }
                        endArray()
                    } else {
                        skipValue()
                    }
                }
                "recentlyPlayed" -> {
                    if (restoreCache && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<RecentlyPlayedMetadataCacheEntity>(128)
                        beginArray()
                        while (hasNext()) {
                            val item = readRecentlyPlayedEntity(activeServerId)
                            if (item != null) {
                                batch.add(item)
                                if (batch.size >= 200) {
                                    dao.upsertCachedRecentlyPlayedBatch(batch)
                                    batch.clear()
                                    restoredAny = true
                                }
                            }
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.upsertCachedRecentlyPlayedBatch(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                "favorites" -> {
                    if (restoreFavorites && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<FavoriteTrackEntity>(64)
                        beginArray()
                        while (hasNext()) {
                            val fav = readFavoriteEntity()
                            if (fav != null) batch.add(fav)
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.upsertFavoritesBatch(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                "habits" -> {
                    if (restoreHabits && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<TrackListeningHabitEntity>(128)
                        beginArray()
                        while (hasNext()) {
                            val habit = readHabitEntity()
                            if (habit != null) batch.add(habit)
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.upsertListeningHabitsBatch(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                "pins" -> {
                    if (peek() == JsonToken.BEGIN_ARRAY) {
                        val existingPins = dao.getPinnedItems()
                        if (existingPins.isEmpty()) {
                            val batch = ArrayList<PinnedItemEntity>(32)
                            beginArray()
                            while (hasNext()) {
                                val pin = readPinEntity()
                                if (pin != null) batch.add(pin)
                            }
                            endArray()
                            if (batch.isNotEmpty()) {
                                dao.upsertPinsBatch(batch)
                                restoredAny = true
                            }
                        } else {
                            skipValue()
                        }
                    } else {
                        skipValue()
                    }
                }
                "albums" -> {
                    if (restoreAlbums && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<IndexedAlbumEntity>(250)
                        beginArray()
                        while (hasNext()) {
                            val alb = readAlbumEntity(activeServerId)
                            if (alb != null) {
                                batch.add(alb)
                                if (batch.size >= 250) {
                                    dao.upsertIndexedAlbums(batch)
                                    batch.clear()
                                    restoredAny = true
                                }
                            }
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.upsertIndexedAlbums(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                "artists" -> {
                    if (restoreArtists && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<IndexedArtistEntity>(250)
                        beginArray()
                        while (hasNext()) {
                            val art = readArtistEntity(activeServerId)
                            if (art != null) {
                                batch.add(art)
                                if (batch.size >= 250) {
                                    dao.upsertIndexedArtists(batch)
                                    batch.clear()
                                    restoredAny = true
                                }
                            }
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.upsertIndexedArtists(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                "tracks" -> {
                    if (restoreTracks && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<IndexedTrackEntity>(400)
                        beginArray()
                        while (hasNext()) {
                            val trk = readTrackEntity(activeServerId)
                            if (trk != null) {
                                batch.add(trk)
                                if (batch.size >= 400) {
                                    dao.upsertIndexedTracks(batch)
                                    batch.clear()
                                    restoredAny = true
                                }
                            }
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.upsertIndexedTracks(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                "cachedPlaylists" -> {
                    if (restorePlaylists && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<CachedPlaylistEntity>(32)
                        beginArray()
                        while (hasNext()) {
                            val pl = readCachedPlaylistEntity(activeServerId)
                            if (pl != null) batch.add(pl)
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.upsertCachedPlaylists(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                "cachedPlaylistTracks" -> {
                    if (restorePlaylists && peek() == JsonToken.BEGIN_ARRAY) {
                        val batch = ArrayList<CachedPlaylistTrackEntity>(200)
                        beginArray()
                        while (hasNext()) {
                            val pt = readCachedPlaylistTrackEntity(activeServerId)
                            if (pt != null) {
                                batch.add(pt)
                                if (batch.size >= 250) {
                                    dao.insertPlaylistTracks(batch)
                                    batch.clear()
                                    restoredAny = true
                                }
                            }
                        }
                        endArray()
                        if (batch.isNotEmpty()) {
                            dao.insertPlaylistTracks(batch)
                            restoredAny = true
                        }
                    } else {
                        skipValue()
                    }
                }
                else -> skipValue()
            }
        }
        endObject()
        return restoredAny
    }

    private fun JsonReader.readServerEntity(): PlexServerEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var id = ""
        var name = "Plex Media Server"
        var serverUrl = ""
        var token = ""
        var isActive = false
        var selectedSectionIds = "1"
        var availableSectionsJson = ""
        var lastSyncedAt = 0L
        var backgroundSyncEnabled = true
        var createdAt = System.currentTimeMillis()
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "id" -> id = nextStringOrDefault("")
                "name" -> name = nextStringOrDefault("Plex Media Server")
                "serverUrl" -> serverUrl = nextStringOrDefault("")
                "token" -> token = nextStringOrDefault("")
                "isActive" -> isActive = nextBooleanOrDefault(false)
                "selectedSectionIds" -> selectedSectionIds = nextStringOrDefault("1")
                "availableSectionsJson" -> availableSectionsJson = nextStringOrDefault("")
                "lastSyncedAt" -> lastSyncedAt = nextLongOrDefault(0L)
                "backgroundSyncEnabled" -> backgroundSyncEnabled = nextBooleanOrDefault(true)
                "createdAt" -> createdAt = nextLongOrDefault(createdAt)
                else -> skipValue()
            }
        }
        endObject()
        if (id.isBlank() || serverUrl.isBlank()) return null
        return PlexServerEntity(
            id = id,
            name = name,
            serverUrl = serverUrl,
            token = token,
            isActive = isActive,
            selectedSectionIds = selectedSectionIds,
            availableSectionsJson = availableSectionsJson,
            lastSyncedAt = lastSyncedAt,
            backgroundSyncEnabled = backgroundSyncEnabled,
            createdAt = createdAt
        )
    }

    private fun JsonReader.readRecentlyPlayedEntity(activeServerId: String?): RecentlyPlayedMetadataCacheEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var ratingKey = ""
        var serverId = activeServerId ?: "local"
        var sectionId = "1"
        var parentRatingKey = ""
        var title = ""
        var artist = ""
        var album = ""
        var durationMs = 0L
        var streamUrl = ""
        var thumbUrl = ""
        var artistThumbUrl = ""
        var year = 0
        var genre = "Music"
        var bitrate = "Direct Play"
        var format = "Direct Play"
        var trackIndex = 1
        var isFavorite = false
        var lyrics = ""
        var addedAt = 0L
        var lastPlayedAt = 0L
        var playCount = 1
        var skipCount = 0
        var lastSkippedAt = 0L
        var cachedAt = System.currentTimeMillis()
        var fileSizeBytes = 0L
        var filePath = ""
        var languageCode = ""
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "ratingKey" -> ratingKey = nextStringOrDefault("")
                "serverId" -> serverId = nextStringOrDefault(serverId)
                "sectionId" -> sectionId = nextStringOrDefault("1")
                "parentRatingKey" -> parentRatingKey = nextStringOrDefault("")
                "title" -> title = nextStringOrDefault("")
                "artist" -> artist = nextStringOrDefault("")
                "album" -> album = nextStringOrDefault("")
                "durationMs" -> durationMs = nextLongOrDefault(0L)
                "streamUrl" -> streamUrl = nextStringOrDefault("")
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "artistThumbUrl" -> artistThumbUrl = nextStringOrDefault("")
                "year" -> year = nextIntOrDefault(0)
                "genre" -> genre = nextStringOrDefault("Music")
                "bitrate" -> bitrate = nextStringOrDefault("Direct Play")
                "format" -> format = nextStringOrDefault("Direct Play")
                "trackIndex" -> trackIndex = nextIntOrDefault(1)
                "isFavorite" -> isFavorite = nextBooleanOrDefault(false)
                "lyrics" -> lyrics = nextStringOrDefault("")
                "addedAt" -> addedAt = nextLongOrDefault(0L)
                "lastPlayedAt" -> lastPlayedAt = nextLongOrDefault(0L)
                "playCount" -> playCount = nextIntOrDefault(1)
                "skipCount" -> skipCount = nextIntOrDefault(0)
                "lastSkippedAt" -> lastSkippedAt = nextLongOrDefault(0L)
                "cachedAt" -> cachedAt = nextLongOrDefault(cachedAt)
                "fileSizeBytes" -> fileSizeBytes = nextLongOrDefault(0L)
                "filePath" -> filePath = nextStringOrDefault("")
                "languageCode" -> languageCode = nextStringOrDefault("")
                else -> skipValue()
            }
        }
        endObject()
        if (ratingKey.isBlank()) return null
        val resolvedServerId = if (!activeServerId.isNullOrBlank() && serverId != "local") activeServerId else serverId
        return RecentlyPlayedMetadataCacheEntity(
            ratingKey = ratingKey,
            serverId = resolvedServerId,
            sectionId = sectionId,
            parentRatingKey = parentRatingKey,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            streamUrl = streamUrl,
            thumbUrl = thumbUrl,
            artistThumbUrl = artistThumbUrl,
            year = year,
            genre = genre,
            bitrate = bitrate,
            format = format,
            trackIndex = trackIndex,
            isFavorite = isFavorite,
            lyrics = lyrics,
            addedAt = addedAt,
            lastPlayedAt = lastPlayedAt,
            playCount = playCount,
            skipCount = skipCount,
            lastSkippedAt = lastSkippedAt,
            cachedAt = cachedAt,
            fileSizeBytes = fileSizeBytes,
            filePath = filePath,
            languageCode = languageCode
        )
    }

    private fun JsonReader.readFavoriteEntity(): FavoriteTrackEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var ratingKey = ""
        var title = ""
        var artist = ""
        var album = ""
        var durationMs = 0L
        var streamUrl = ""
        var thumbUrl = ""
        var artistThumbUrl = ""
        var addedAt = System.currentTimeMillis()
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "ratingKey" -> ratingKey = nextStringOrDefault("")
                "title" -> title = nextStringOrDefault("")
                "artist" -> artist = nextStringOrDefault("")
                "album" -> album = nextStringOrDefault("")
                "durationMs" -> durationMs = nextLongOrDefault(0L)
                "streamUrl" -> streamUrl = nextStringOrDefault("")
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "artistThumbUrl" -> artistThumbUrl = nextStringOrDefault("")
                "addedAt" -> addedAt = nextLongOrDefault(addedAt)
                else -> skipValue()
            }
        }
        endObject()
        if (ratingKey.isBlank()) return null
        return FavoriteTrackEntity(
            ratingKey = ratingKey,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            streamUrl = streamUrl,
            thumbUrl = thumbUrl,
            artistThumbUrl = artistThumbUrl,
            addedAt = addedAt
        )
    }

    private fun JsonReader.readHabitEntity(): TrackListeningHabitEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var ratingKey = ""
        var title = ""
        var artist = ""
        var album = ""
        var playCount = 0
        var completionCount = 0
        var skipCount = 0
        var lastPlayedAt = 0L
        var lastSkippedAt = 0L
        var totalListenDurationMs = 0L
        var updatedAt = System.currentTimeMillis()
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "ratingKey" -> ratingKey = nextStringOrDefault("")
                "title" -> title = nextStringOrDefault("")
                "artist" -> artist = nextStringOrDefault("")
                "album" -> album = nextStringOrDefault("")
                "playCount" -> playCount = nextIntOrDefault(0)
                "completionCount" -> completionCount = nextIntOrDefault(0)
                "skipCount" -> skipCount = nextIntOrDefault(0)
                "lastPlayedAt" -> lastPlayedAt = nextLongOrDefault(0L)
                "lastSkippedAt" -> lastSkippedAt = nextLongOrDefault(0L)
                "totalListenDurationMs" -> totalListenDurationMs = nextLongOrDefault(0L)
                "updatedAt" -> updatedAt = nextLongOrDefault(updatedAt)
                else -> skipValue()
            }
        }
        endObject()
        if (ratingKey.isBlank()) return null
        return TrackListeningHabitEntity(
            ratingKey = ratingKey,
            title = title,
            artist = artist,
            album = album,
            playCount = playCount,
            completionCount = completionCount,
            skipCount = skipCount,
            lastPlayedAt = lastPlayedAt,
            lastSkippedAt = lastSkippedAt,
            totalListenDurationMs = totalListenDurationMs,
            updatedAt = updatedAt
        )
    }

    private fun JsonReader.readPinEntity(): PinnedItemEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var itemId = ""
        var itemType = "ALBUM"
        var title = ""
        var subtitle = ""
        var thumbUrl = ""
        var colorHex = 0xFFEC008CL
        var pinnedAt = System.currentTimeMillis()
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "itemId" -> itemId = nextStringOrDefault("")
                "itemType" -> itemType = nextStringOrDefault("ALBUM")
                "title" -> title = nextStringOrDefault("")
                "subtitle" -> subtitle = nextStringOrDefault("")
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "colorHex" -> colorHex = nextLongOrDefault(colorHex)
                "pinnedAt" -> pinnedAt = nextLongOrDefault(pinnedAt)
                else -> skipValue()
            }
        }
        endObject()
        if (itemId.isBlank()) return null
        return PinnedItemEntity(
            itemId = itemId,
            itemType = itemType,
            title = title,
            subtitle = subtitle,
            thumbUrl = thumbUrl,
            colorHex = colorHex,
            pinnedAt = pinnedAt
        )
    }

    private fun JsonReader.readAlbumEntity(activeServerId: String?): IndexedAlbumEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var serverId = activeServerId ?: ""
        var ratingKey = ""
        var sectionId = "1"
        var title = ""
        var artist = ""
        var year = 0
        var thumbUrl = ""
        var trackCount = 0
        var genre = ""
        var addedAt = 0L
        var lastViewedAt = 0L
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "serverId" -> serverId = nextStringOrDefault(serverId)
                "ratingKey" -> ratingKey = nextStringOrDefault("")
                "sectionId" -> sectionId = nextStringOrDefault("1")
                "title" -> title = nextStringOrDefault("")
                "artist" -> artist = nextStringOrDefault("")
                "year" -> year = nextIntOrDefault(0)
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "trackCount" -> trackCount = nextIntOrDefault(0)
                "genre" -> genre = nextStringOrDefault("")
                "addedAt" -> addedAt = nextLongOrDefault(0L)
                "lastViewedAt" -> lastViewedAt = nextLongOrDefault(0L)
                else -> skipValue()
            }
        }
        endObject()
        val resolvedServerId = if (serverId.isNotBlank()) serverId else (activeServerId ?: "")
        if (resolvedServerId.isBlank() || ratingKey.isBlank()) return null
        return IndexedAlbumEntity(
            serverId = resolvedServerId,
            ratingKey = ratingKey,
            sectionId = sectionId,
            title = title,
            artist = artist,
            year = year,
            thumbUrl = thumbUrl,
            trackCount = trackCount,
            genre = genre,
            addedAt = addedAt,
            lastViewedAt = lastViewedAt
        )
    }

    private fun JsonReader.readArtistEntity(activeServerId: String?): IndexedArtistEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var serverId = activeServerId ?: ""
        var ratingKey = ""
        var sectionId = "1"
        var name = ""
        var thumbUrl = ""
        var bio = ""
        var albumCount = 0
        var trackCount = 0
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "serverId" -> serverId = nextStringOrDefault(serverId)
                "ratingKey" -> ratingKey = nextStringOrDefault("")
                "sectionId" -> sectionId = nextStringOrDefault("1")
                "name" -> name = nextStringOrDefault("")
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "bio" -> bio = nextStringOrDefault("")
                "albumCount" -> albumCount = nextIntOrDefault(0)
                "trackCount" -> trackCount = nextIntOrDefault(0)
                else -> skipValue()
            }
        }
        endObject()
        val resolvedServerId = if (serverId.isNotBlank()) serverId else (activeServerId ?: "")
        if (resolvedServerId.isBlank() || ratingKey.isBlank()) return null
        return IndexedArtistEntity(
            serverId = resolvedServerId,
            ratingKey = ratingKey,
            sectionId = sectionId,
            name = name,
            thumbUrl = thumbUrl,
            bio = bio,
            albumCount = albumCount,
            trackCount = trackCount
        )
    }

    private fun JsonReader.readTrackEntity(activeServerId: String?): IndexedTrackEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var serverId = activeServerId ?: ""
        var ratingKey = ""
        var sectionId = "1"
        var parentRatingKey = ""
        var title = ""
        var artist = ""
        var album = ""
        var durationMs = 0L
        var streamUrl = ""
        var thumbUrl = ""
        var artistThumbUrl = ""
        var year = 0
        var genre = "Music"
        var bitrate = "Direct Play"
        var format = "Direct Play"
        var trackIndex = 1
        var addedAt = 0L
        var lastViewedAt = 0L
        var viewCount = 0
        var skipCount = 0
        var lastSkippedAt = 0L
        var isFavorite = false
        var lyrics = ""
        var fileSizeBytes = 0L
        var filePath = ""
        var languageCode = ""
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "serverId" -> serverId = nextStringOrDefault(serverId)
                "ratingKey" -> ratingKey = nextStringOrDefault("")
                "sectionId" -> sectionId = nextStringOrDefault("1")
                "parentRatingKey" -> parentRatingKey = nextStringOrDefault("")
                "title" -> title = nextStringOrDefault("")
                "artist" -> artist = nextStringOrDefault("")
                "album" -> album = nextStringOrDefault("")
                "durationMs" -> durationMs = nextLongOrDefault(0L)
                "streamUrl" -> streamUrl = nextStringOrDefault("")
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "artistThumbUrl" -> artistThumbUrl = nextStringOrDefault("")
                "year" -> year = nextIntOrDefault(0)
                "genre" -> genre = nextStringOrDefault("Music")
                "bitrate" -> bitrate = nextStringOrDefault("Direct Play")
                "format" -> format = nextStringOrDefault("Direct Play")
                "trackIndex" -> trackIndex = nextIntOrDefault(1)
                "addedAt" -> addedAt = nextLongOrDefault(0L)
                "lastViewedAt" -> lastViewedAt = nextLongOrDefault(0L)
                "viewCount" -> viewCount = nextIntOrDefault(0)
                "skipCount" -> skipCount = nextIntOrDefault(0)
                "lastSkippedAt" -> lastSkippedAt = nextLongOrDefault(0L)
                "isFavorite" -> isFavorite = nextBooleanOrDefault(false)
                "lyrics" -> lyrics = nextStringOrDefault("")
                "fileSizeBytes" -> fileSizeBytes = nextLongOrDefault(0L)
                "filePath" -> filePath = nextStringOrDefault("")
                "languageCode" -> languageCode = nextStringOrDefault("")
                else -> skipValue()
            }
        }
        endObject()
        val resolvedServerId = if (serverId.isNotBlank()) serverId else (activeServerId ?: "")
        if (resolvedServerId.isBlank() || ratingKey.isBlank()) return null
        return IndexedTrackEntity(
            serverId = resolvedServerId,
            ratingKey = ratingKey,
            sectionId = sectionId,
            parentRatingKey = parentRatingKey,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            streamUrl = streamUrl,
            thumbUrl = thumbUrl,
            artistThumbUrl = artistThumbUrl,
            year = year,
            genre = genre,
            bitrate = bitrate,
            format = format,
            trackIndex = trackIndex,
            addedAt = addedAt,
            lastViewedAt = lastViewedAt,
            viewCount = viewCount,
            skipCount = skipCount,
            lastSkippedAt = lastSkippedAt,
            isFavorite = isFavorite,
            lyrics = lyrics,
            fileSizeBytes = fileSizeBytes,
            filePath = filePath,
            languageCode = languageCode
        )
    }

    private fun JsonReader.readCachedPlaylistEntity(activeServerId: String?): CachedPlaylistEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var id = ""
        var serverId = activeServerId ?: ""
        var plexRatingKey = ""
        var title = ""
        var description = ""
        var thumbUrl = ""
        var trackCount = 0
        var durationTotalMs = 0L
        var isAiGenerated = false
        var isSystemPlaylist = false
        var isSmartPlexPlaylist = false
        var aiPrompt = ""
        var aiProviderLabel = ""
        var updatedAtMs = 0L
        var lastSyncedAtMs = 0L
        var syncState = com.example.model.Playlist.SYNC_STATE_SYNCED
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "id" -> id = nextStringOrDefault("")
                "serverId" -> serverId = nextStringOrDefault(serverId)
                "plexRatingKey" -> plexRatingKey = nextStringOrDefault("")
                "title" -> title = nextStringOrDefault("")
                "description" -> description = nextStringOrDefault("")
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "trackCount" -> trackCount = nextIntOrDefault(0)
                "durationTotalMs" -> durationTotalMs = nextLongOrDefault(0L)
                "isAiGenerated" -> isAiGenerated = nextBooleanOrDefault(false)
                "isSystemPlaylist" -> isSystemPlaylist = nextBooleanOrDefault(false)
                "isSmartPlexPlaylist" -> isSmartPlexPlaylist = nextBooleanOrDefault(false)
                "aiPrompt" -> aiPrompt = nextStringOrDefault("")
                "aiProviderLabel" -> aiProviderLabel = nextStringOrDefault("")
                "updatedAtMs" -> updatedAtMs = nextLongOrDefault(0L)
                "lastSyncedAtMs" -> lastSyncedAtMs = nextLongOrDefault(0L)
                "syncState" -> syncState = nextStringOrDefault(com.example.model.Playlist.SYNC_STATE_SYNCED)
                else -> skipValue()
            }
        }
        endObject()
        if (id.isBlank()) return null
        return CachedPlaylistEntity(
            id = id,
            serverId = serverId.ifBlank { activeServerId.orEmpty() },
            plexRatingKey = plexRatingKey,
            title = title.ifBlank { "Untitled Playlist" },
            description = description,
            thumbUrl = thumbUrl,
            trackCount = trackCount,
            durationTotalMs = durationTotalMs,
            isAiGenerated = isAiGenerated,
            isSystemPlaylist = isSystemPlaylist,
            isSmartPlexPlaylist = isSmartPlexPlaylist,
            aiPrompt = aiPrompt,
            aiProviderLabel = aiProviderLabel,
            updatedAtMs = updatedAtMs,
            lastSyncedAtMs = lastSyncedAtMs,
            syncState = syncState,
            isDeletedLocally = false
        )
    }

    private fun JsonReader.readCachedPlaylistTrackEntity(activeServerId: String?): CachedPlaylistTrackEntity? {
        if (peek() != JsonToken.BEGIN_OBJECT) {
            skipValue()
            return null
        }
        var playlistId = ""
        var position = 0
        var trackRatingKey = ""
        var plexPlaylistItemId = ""
        var serverId = activeServerId ?: ""
        var parentRatingKey = ""
        var title = ""
        var artist = ""
        var album = ""
        var durationMs = 0L
        var streamUrl = ""
        var thumbUrl = ""
        var artistThumbUrl = ""
        var year = 0
        var genre = "Music"
        var bitrate = ""
        var format = ""
        var trackIndex = 1
        var isFavorite = false
        var userRating = 0f
        var lyrics = ""
        var addedAt = 0L
        var lastViewedAt = 0L
        var viewCount = 0
        var cachedAtMs = System.currentTimeMillis()
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "playlistId" -> playlistId = nextStringOrDefault("")
                "position" -> position = nextIntOrDefault(0)
                "trackRatingKey" -> trackRatingKey = nextStringOrDefault("")
                "plexPlaylistItemId" -> plexPlaylistItemId = nextStringOrDefault("")
                "serverId" -> serverId = nextStringOrDefault(serverId)
                "parentRatingKey" -> parentRatingKey = nextStringOrDefault("")
                "title" -> title = nextStringOrDefault("")
                "artist" -> artist = nextStringOrDefault("")
                "album" -> album = nextStringOrDefault("")
                "durationMs" -> durationMs = nextLongOrDefault(0L)
                "streamUrl" -> streamUrl = nextStringOrDefault("")
                "thumbUrl" -> thumbUrl = nextStringOrDefault("")
                "artistThumbUrl" -> artistThumbUrl = nextStringOrDefault("")
                "year" -> year = nextIntOrDefault(0)
                "genre" -> genre = nextStringOrDefault("Music")
                "bitrate" -> bitrate = nextStringOrDefault("")
                "format" -> format = nextStringOrDefault("")
                "trackIndex" -> trackIndex = nextIntOrDefault(1)
                "isFavorite" -> isFavorite = nextBooleanOrDefault(false)
                "userRating" -> userRating = nextDoubleOrDefault(0.0).toFloat()
                "lyrics" -> lyrics = nextStringOrDefault("")
                "addedAt" -> addedAt = nextLongOrDefault(0L)
                "lastViewedAt" -> lastViewedAt = nextLongOrDefault(0L)
                "viewCount" -> viewCount = nextIntOrDefault(0)
                "cachedAtMs" -> cachedAtMs = nextLongOrDefault(cachedAtMs)
                else -> skipValue()
            }
        }
        endObject()
        if (playlistId.isBlank() || trackRatingKey.isBlank()) return null
        return CachedPlaylistTrackEntity(
            playlistId = playlistId,
            position = position,
            trackRatingKey = trackRatingKey,
            plexPlaylistItemId = plexPlaylistItemId,
            serverId = serverId.ifBlank { activeServerId.orEmpty() },
            parentRatingKey = parentRatingKey,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            streamUrl = streamUrl,
            thumbUrl = thumbUrl,
            artistThumbUrl = artistThumbUrl,
            year = year,
            genre = genre,
            bitrate = bitrate,
            format = format,
            trackIndex = trackIndex,
            isFavorite = isFavorite,
            userRating = userRating,
            lyrics = lyrics,
            addedAt = addedAt,
            lastViewedAt = lastViewedAt,
            viewCount = viewCount,
            cachedAtMs = cachedAtMs
        )
    }

    private fun JsonReader.nextDoubleOrDefault(default: Double): Double {
        return when (peek()) {
            JsonToken.NUMBER -> runCatching { nextDouble() }.getOrDefault(default)
            JsonToken.STRING -> nextString().toDoubleOrNull() ?: default
            JsonToken.NULL -> {
                nextNull()
                default
            }
            else -> {
                skipValue()
                default
            }
        }
    }

    private fun JsonReader.nextStringOrDefault(default: String): String {
        return when (peek()) {
            JsonToken.STRING -> nextString()
            JsonToken.NUMBER -> nextString()
            JsonToken.BOOLEAN -> nextBoolean().toString()
            JsonToken.NULL -> {
                nextNull()
                default
            }
            else -> {
                skipValue()
                default
            }
        }
    }

    private fun JsonReader.nextLongOrDefault(default: Long): Long {
        return when (peek()) {
            JsonToken.NUMBER -> runCatching { nextLong() }.getOrDefault(default)
            JsonToken.STRING -> nextString().toLongOrNull() ?: default
            JsonToken.NULL -> {
                nextNull()
                default
            }
            else -> {
                skipValue()
                default
            }
        }
    }

    private fun JsonReader.nextIntOrDefault(default: Int): Int {
        return when (peek()) {
            JsonToken.NUMBER -> runCatching { nextInt() }.getOrDefault(default)
            JsonToken.STRING -> nextString().toIntOrNull() ?: default
            JsonToken.NULL -> {
                nextNull()
                default
            }
            else -> {
                skipValue()
                default
            }
        }
    }

    private fun JsonReader.nextBooleanOrDefault(default: Boolean): Boolean {
        return when (peek()) {
            JsonToken.BOOLEAN -> nextBoolean()
            JsonToken.STRING -> nextString().toBooleanStrictOrNull() ?: default
            JsonToken.NUMBER -> nextInt() != 0
            JsonToken.NULL -> {
                nextNull()
                default
            }
            else -> {
                skipValue()
                default
            }
        }
    }

    companion object {
        private const val BACKUP_FILE_NAME = "zune_offline_cache_backup_v1.json"
        private const val STREAM_PAGE_SIZE = 500
        private const val MAX_BACKUP_TRACKS = 50_000
        private const val MAX_BACKUP_ALBUMS = 15_000
        private const val MAX_BACKUP_ARTISTS = 15_000
        private val fileMutex = Mutex()
    }
}
