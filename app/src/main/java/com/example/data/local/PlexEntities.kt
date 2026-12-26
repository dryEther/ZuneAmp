package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.Album
import com.example.model.Artist
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.model.Track
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "plex_servers")
data class PlexServerEntity(
    @PrimaryKey val id: String, // Server client identifier or URL hash
    val name: String,
    val serverUrl: String,
    val token: String,
    val selectedSectionIds: String, // Comma-separated list of section IDs, e.g. "1,2"
    val availableSectionsJson: String, // JSON array of [{"id":"1","title":"Music"}]
    val isActive: Boolean,
    val backgroundSyncEnabled: Boolean = true,
    val lastSyncedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toAccount(indexedTrackCount: Int = 0): PlexAccount {
        val selected = selectedSectionIds.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val sections = mutableListOf<Pair<String, String>>()
        try {
            if (availableSectionsJson.isNotBlank()) {
                val array = JSONArray(availableSectionsJson)
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.optString("id", "")
                    val title = obj.optString("title", "Music")
                    if (id.isNotEmpty()) sections.add(id to title)
                }
            }
        } catch (_: Exception) {}

        return PlexAccount(
            id = id,
            name = name,
            serverUrl = serverUrl,
            token = token,
            selectedSectionIds = selected,
            availableSections = sections,
            isActive = isActive,
            backgroundSyncEnabled = backgroundSyncEnabled,
            lastSyncedAt = lastSyncedAt,
            totalIndexedTracks = indexedTrackCount
        )
    }

    fun toConfig(): PlexServerConfig {
        val selected = selectedSectionIds.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val names = mutableListOf<String>()
        try {
            if (availableSectionsJson.isNotBlank()) {
                val array = JSONArray(availableSectionsJson)
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.optString("id", "")
                    val title = obj.optString("title", "Music")
                    if (id in selected) names.add(title)
                }
            }
        } catch (_: Exception) {}

        val explicitlyNoMusicLibraries = availableSectionsJson.trim() == "[]" && selected.isEmpty()

        return PlexServerConfig(
            serverId = id,
            serverUrl = serverUrl,
            token = token,
            serverName = name,
            selectedSectionIds = selected,
            selectedSectionNames = when {
                names.isNotEmpty() -> names.joinToString(", ")
                explicitlyNoMusicLibraries -> "No Music Library"
                else -> "All Libraries"
            },
            isConnected = serverUrl.isNotBlank() && token.isNotBlank(),
            backgroundSyncEnabled = backgroundSyncEnabled,
            lastSyncedAt = lastSyncedAt,
            hasMusicLibraries = !explicitlyNoMusicLibraries
        )
    }

    companion object {
        fun serializeSections(sections: List<Pair<String, String>>): String {
            val array = JSONArray()
            for ((id, title) in sections) {
                val obj = JSONObject()
                obj.put("id", id)
                obj.put("title", title)
                array.put(obj)
            }
            return array.toString()
        }
    }
}

@Entity(tableName = "favorite_tracks")
data class FavoriteTrackEntity(
    @PrimaryKey val ratingKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val streamUrl: String,
    val thumbUrl: String,
    val artistThumbUrl: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "play_history")
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ratingKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val streamUrl: String,
    val thumbUrl: String,
    val playedAt: Long = System.currentTimeMillis(),
    val parentRatingKey: String = "",
    val artistThumbUrl: String = "",
    val year: Int = 0,
    val genre: String = "Music",
    val bitrate: String = "Direct Play",
    val format: String = "Direct Play",
    val trackIndex: Int = 1,
    val isFavorite: Boolean = false,
    val viewCount: Int = 1,
    val lyrics: String = "",
    val skipCount: Int = 0,
    val lastSkippedAt: Long = 0L,
    val userRating: Float = 0f
) {
    fun toModel(): Track = Track(
        id = ratingKey,
        ratingKey = ratingKey,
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
        lastViewedAt = playedAt,
        viewCount = viewCount,
        skipCount = skipCount,
        lastSkippedAt = lastSkippedAt,
        userRating = userRating,
        sourceType = com.example.model.TrackSourceType.fromSourceId("", streamUrl, ratingKey),
        sourceId = if (ratingKey.startsWith(com.example.model.LibrarySourceConstants.LOCAL_TRACK_KEY_PREFIX) ||
            streamUrl.startsWith("content://", ignoreCase = true)
        ) com.example.model.LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID else ""
    )
}

/**
 * Room-based offline metadata cache entity for recently played music.
 * Stores complete track, album, and artist metadata locally on-device so users
 * can browse, search, and inspect their recently played songs, albums, and artists
 * even when the device is completely offline.
 */
@Entity(
    tableName = "cached_recently_played_metadata",
    indices = [
        Index(value = ["lastPlayedAt"]),
        Index(value = ["artist"]),
        Index(value = ["album"]),
        Index(value = ["title"]),
        Index(value = ["serverId"])
    ]
)
data class RecentlyPlayedMetadataCacheEntity(
    @PrimaryKey val ratingKey: String,
    val serverId: String = "local",
    val sectionId: String = "1",
    val parentRatingKey: String = "",
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val streamUrl: String,
    val thumbUrl: String,
    val artistThumbUrl: String = "",
    val year: Int = 0,
    val genre: String = "Music",
    val bitrate: String = "Direct Play",
    val format: String = "Direct Play",
    val trackIndex: Int = 1,
    val isFavorite: Boolean = false,
    val lyrics: String = "",
    val addedAt: Long = 0L,
    val lastPlayedAt: Long = System.currentTimeMillis(),
    val playCount: Int = 1,
    val skipCount: Int = 0,
    val lastSkippedAt: Long = 0L,
    val cachedAt: Long = System.currentTimeMillis(),
    val fileSizeBytes: Long = 0L,
    val filePath: String = "",
    val languageCode: String = "",
    val userRating: Float = 0f
) {
    fun toModel(): Track = Track(
        id = ratingKey,
        ratingKey = ratingKey,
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
        lastViewedAt = lastPlayedAt,
        viewCount = playCount,
        skipCount = skipCount,
        lastSkippedAt = lastSkippedAt,
        fileSizeBytes = fileSizeBytes,
        filePath = filePath,
        languageCode = languageCode,
        userRating = userRating,
        sourceType = com.example.model.TrackSourceType.fromSourceId(serverId, streamUrl, ratingKey),
        sourceId = serverId
    )
}

fun Track.toRecentlyPlayedCacheEntity(
    serverId: String = "local",
    sectionId: String = "1",
    playedAt: Long = if (lastViewedAt > 0L) lastViewedAt else System.currentTimeMillis(),
    playCountOverride: Int = viewCount.coerceAtLeast(1)
): RecentlyPlayedMetadataCacheEntity = RecentlyPlayedMetadataCacheEntity(
    ratingKey = ratingKey.ifBlank { id },
    serverId = serverId,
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
    lastPlayedAt = playedAt,
    playCount = playCountOverride,
    skipCount = skipCount,
    lastSkippedAt = lastSkippedAt,
    cachedAt = System.currentTimeMillis(),
    fileSizeBytes = fileSizeBytes,
    filePath = filePath,
    languageCode = languageCode,
    userRating = userRating
)

/**
 * Room entity tracking user listening habits (play counts, completion counts, skip counts,
 * and timestamps) per track ratingKey to power Smart Shuffle queue prioritization.
 */
@Entity(
    tableName = "track_listening_habits",
    indices = [
        Index(value = ["skipCount"]),
        Index(value = ["playCount"]),
        Index(value = ["lastPlayedAt"]),
        Index(value = ["lastSkippedAt"])
    ]
)
data class TrackListeningHabitEntity(
    @PrimaryKey val ratingKey: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val playCount: Int = 0,
    val completionCount: Int = 0,
    val skipCount: Int = 0,
    val lastPlayedAt: Long = 0L,
    val lastSkippedAt: Long = 0L,
    val totalListenDurationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "pinned_items")
data class PinnedItemEntity(
    @PrimaryKey val itemId: String,
    val itemType: String, // "ARTIST", "ALBUM", "MIX", "PLAYLIST"
    val title: String,
    val subtitle: String,
    val thumbUrl: String,
    val colorHex: Long = 0xFFEC008C,
    val pinnedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "indexed_tracks",
    primaryKeys = ["serverId", "ratingKey"],
    indices = [
        Index(value = ["serverId", "sectionId"]),
        Index(value = ["serverId", "title"]),
        Index(value = ["serverId", "artist"]),
        Index(value = ["serverId", "album"]),
        Index(value = ["serverId", "addedAt"]),
        Index(value = ["serverId", "lastViewedAt"])
    ]
)
data class IndexedTrackEntity(
    val serverId: String,
    val ratingKey: String,
    val sectionId: String,
    val parentRatingKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val streamUrl: String,
    val thumbUrl: String,
    val artistThumbUrl: String,
    val year: Int,
    val genre: String,
    val bitrate: String,
    val format: String,
    val trackIndex: Int,
    val isFavorite: Boolean = false,
    val lyrics: String = "",
    val addedAt: Long = 0L,
    val lastViewedAt: Long = 0L,
    val viewCount: Int = 0,
    val skipCount: Int = 0,
    val lastSkippedAt: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val filePath: String = "",
    val languageCode: String = "",
    val userRating: Float = 0f
) {
    fun toModel(): Track = Track(
        id = ratingKey,
        ratingKey = ratingKey,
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
        lastViewedAt = lastViewedAt,
        viewCount = viewCount,
        skipCount = skipCount,
        lastSkippedAt = lastSkippedAt,
        fileSizeBytes = fileSizeBytes,
        filePath = filePath,
        languageCode = languageCode,
        userRating = userRating,
        sourceType = com.example.model.TrackSourceType.fromSourceId(serverId, streamUrl, ratingKey),
        sourceId = serverId
    )
}

fun Track.toIndexedEntity(serverId: String, sectionId: String = "1"): IndexedTrackEntity = IndexedTrackEntity(
    serverId = serverId,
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
    isFavorite = isFavorite,
    lyrics = lyrics,
    addedAt = addedAt,
    lastViewedAt = lastViewedAt,
    viewCount = viewCount,
    skipCount = skipCount,
    lastSkippedAt = lastSkippedAt,
    fileSizeBytes = fileSizeBytes,
    filePath = filePath,
    languageCode = languageCode,
    userRating = userRating
)

@Entity(
    tableName = "indexed_albums",
    primaryKeys = ["serverId", "ratingKey"],
    indices = [
        Index(value = ["serverId", "sectionId"]),
        Index(value = ["serverId", "title"]),
        Index(value = ["serverId", "artist"]),
        Index(value = ["serverId", "addedAt"])
    ]
)
data class IndexedAlbumEntity(
    val serverId: String,
    val ratingKey: String,
    val sectionId: String,
    val title: String,
    val artist: String,
    val year: Int,
    val thumbUrl: String,
    val trackCount: Int,
    val genre: String,
    val addedAt: Long = 0L,
    val lastViewedAt: Long = 0L,
    val userRating: Float = 0f
) {
    fun toModel(): Album = Album(
        id = ratingKey,
        ratingKey = ratingKey,
        title = title,
        artist = artist,
        year = year,
        thumbUrl = thumbUrl,
        trackCount = trackCount,
        genre = genre,
        addedAt = addedAt,
        lastViewedAt = lastViewedAt,
        userRating = userRating,
        sourceType = com.example.model.TrackSourceType.fromSourceId(serverId, "", ratingKey),
        sourceId = serverId
    )
}

fun Album.toIndexedEntity(serverId: String, sectionId: String = "1"): IndexedAlbumEntity = IndexedAlbumEntity(
    serverId = serverId,
    ratingKey = ratingKey,
    sectionId = sectionId,
    title = title,
    artist = artist,
    year = year,
    thumbUrl = thumbUrl,
    trackCount = trackCount,
    genre = genre,
    addedAt = addedAt,
    lastViewedAt = lastViewedAt,
    userRating = userRating
)

@Entity(
    tableName = "indexed_artists",
    primaryKeys = ["serverId", "ratingKey"],
    indices = [
        Index(value = ["serverId", "sectionId"]),
        Index(value = ["serverId", "name"])
    ]
)
data class IndexedArtistEntity(
    val serverId: String,
    val ratingKey: String,
    val sectionId: String,
    val name: String,
    val thumbUrl: String,
    val bio: String,
    val albumCount: Int,
    val trackCount: Int,
    val userRating: Float = 0f
) {
    fun toModel(): Artist = Artist(
        id = ratingKey,
        ratingKey = ratingKey,
        name = name,
        thumbUrl = thumbUrl,
        bio = bio,
        albumCount = albumCount,
        trackCount = trackCount,
        userRating = userRating,
        sourceType = com.example.model.TrackSourceType.fromSourceId(serverId, "", ratingKey),
        sourceId = serverId
    )
}

fun Artist.toIndexedEntity(serverId: String, sectionId: String = "1"): IndexedArtistEntity = IndexedArtistEntity(
    serverId = serverId,
    ratingKey = ratingKey,
    sectionId = sectionId,
    name = name,
    thumbUrl = thumbUrl,
    bio = bio,
    albumCount = albumCount,
    trackCount = trackCount,
    userRating = userRating
)

/**
 * Room table storing synced Plex playlists as well as user/AI playlists so they load
 * instantaneously offline and stay synchronized with Plex Media Server.
 */
@Entity(
    tableName = "cached_playlists",
    indices = [
        Index(value = ["serverId"]),
        Index(value = ["plexRatingKey"]),
        Index(value = ["updatedAtMs"])
    ]
)
data class CachedPlaylistEntity(
    @PrimaryKey val id: String,
    val serverId: String = "",
    val plexRatingKey: String = "",
    val title: String,
    val description: String = "",
    val trackCount: Int = 0,
    val durationTotalMs: Long = 0L,
    val thumbUrl: String = "",
    val isAiGenerated: Boolean = false,
    val isSystemPlaylist: Boolean = false,
    val isSmartPlexPlaylist: Boolean = false,
    val aiPrompt: String = "",
    val aiProviderLabel: String = "",
    val syncState: String = com.example.model.Playlist.SYNC_STATE_LOCAL,
    val syncErrorMessage: String = "",
    val isDeletedLocally: Boolean = false,
    val updatedAtMs: Long = 0L,
    val lastSyncedAtMs: Long = 0L
) {
    fun toModel(tracks: List<Track>): com.example.model.Playlist = com.example.model.Playlist(
        id = id,
        title = title,
        description = description,
        trackCount = if (tracks.isNotEmpty()) tracks.size else trackCount,
        durationTotalMs = if (tracks.isNotEmpty()) tracks.sumOf { it.durationMs } else durationTotalMs,
        thumbUrl = thumbUrl.ifBlank { tracks.firstOrNull()?.thumbUrl.orEmpty() },
        tracks = tracks,
        isAiGenerated = isAiGenerated,
        isSystemPlaylist = isSystemPlaylist,
        aiPrompt = aiPrompt,
        aiProviderLabel = aiProviderLabel,
        updatedAtMs = updatedAtMs,
        plexRatingKey = plexRatingKey,
        serverId = serverId,
        isSmartPlexPlaylist = isSmartPlexPlaylist,
        syncState = syncState,
        lastSyncedAtMs = lastSyncedAtMs,
        syncErrorMessage = syncErrorMessage
    )
}

fun com.example.model.Playlist.toCachedPlaylistEntity(
    fallbackServerId: String = ""
): CachedPlaylistEntity = CachedPlaylistEntity(
    id = id,
    serverId = serverId.ifBlank { fallbackServerId },
    plexRatingKey = plexRatingKey,
    title = title,
    description = description,
    trackCount = tracks.size.coerceAtLeast(trackCount),
    durationTotalMs = if (tracks.isNotEmpty()) tracks.sumOf { it.durationMs } else durationTotalMs,
    thumbUrl = thumbUrl.ifBlank { tracks.firstOrNull()?.thumbUrl.orEmpty() },
    isAiGenerated = isAiGenerated,
    isSystemPlaylist = isSystemPlaylist,
    isSmartPlexPlaylist = isSmartPlexPlaylist,
    aiPrompt = aiPrompt,
    aiProviderLabel = aiProviderLabel,
    syncState = syncState,
    syncErrorMessage = syncErrorMessage,
    isDeletedLocally = false,
    updatedAtMs = if (updatedAtMs > 0L) updatedAtMs else System.currentTimeMillis(),
    lastSyncedAtMs = lastSyncedAtMs
)

/**
 * Room table storing ordered playlist track entries along with a full offline metadata snapshot
 * and the Plex server `playlistItemID` needed for precise server-side item removal.
 */
@Entity(
    tableName = "cached_playlist_tracks",
    primaryKeys = ["playlistId", "position"],
    indices = [
        Index(value = ["playlistId"]),
        Index(value = ["trackRatingKey"]),
        Index(value = ["serverId"])
    ]
)
data class CachedPlaylistTrackEntity(
    val playlistId: String,
    val position: Int,
    val serverId: String = "",
    val trackRatingKey: String,
    val plexPlaylistItemId: String = "",
    val parentRatingKey: String = "",
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long = 0L,
    val streamUrl: String = "",
    val thumbUrl: String = "",
    val artistThumbUrl: String = "",
    val year: Int = 0,
    val genre: String = "Music",
    val bitrate: String = "",
    val format: String = "",
    val trackIndex: Int = 0,
    val isFavorite: Boolean = false,
    val lyrics: String = "",
    val addedAt: Long = 0L,
    val lastViewedAt: Long = 0L,
    val viewCount: Int = 0,
    val userRating: Float = 0f,
    val cachedAtMs: Long = 0L
) {
    fun toTrackModel(): Track = Track(
        id = trackRatingKey,
        ratingKey = trackRatingKey,
        parentRatingKey = parentRatingKey,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        streamUrl = streamUrl,
        thumbUrl = thumbUrl,
        artistThumbUrl = artistThumbUrl.ifBlank { thumbUrl },
        year = year,
        genre = genre,
        bitrate = bitrate,
        format = format,
        trackIndex = trackIndex,
        isFavorite = isFavorite || com.example.model.PlexRating.isFavoriteRating(userRating),
        lyrics = lyrics,
        addedAt = addedAt,
        lastViewedAt = lastViewedAt,
        viewCount = viewCount,
        userRating = userRating,
        sourceType = com.example.model.TrackSourceType.fromSourceId(serverId, streamUrl, trackRatingKey),
        sourceId = serverId
    )
}

fun Track.toCachedPlaylistTrackEntity(
    playlistId: String,
    position: Int,
    serverId: String = "",
    plexPlaylistItemId: String = "",
    nowMs: Long = System.currentTimeMillis()
): CachedPlaylistTrackEntity = CachedPlaylistTrackEntity(
    playlistId = playlistId,
    position = position,
    serverId = serverId,
    trackRatingKey = ratingKey.ifBlank { id },
    plexPlaylistItemId = plexPlaylistItemId,
    parentRatingKey = parentRatingKey,
    title = title,
    artist = artist,
    album = album,
    durationMs = durationMs,
    streamUrl = streamUrl,
    thumbUrl = thumbUrl,
    artistThumbUrl = artistThumbUrl.ifBlank { thumbUrl },
    year = year,
    genre = genre.ifBlank { "Music" },
    bitrate = bitrate,
    format = format,
    trackIndex = trackIndex,
    isFavorite = isFavorite || com.example.model.PlexRating.isFavoriteRating(userRating),
    lyrics = lyrics,
    addedAt = addedAt,
    lastViewedAt = lastViewedAt,
    viewCount = viewCount,
    userRating = userRating,
    cachedAtMs = nowMs
)

/**
 * Durable offline queue of playlist mutations (create, rename/edit, add track, remove track,
 * replace tracklist, delete) waiting to be synchronized to Plex Media Server on reconnect.
 */
@Entity(
    tableName = "pending_playlist_mutations",
    indices = [
        Index(value = ["serverId"]),
        Index(value = ["playlistId"]),
        Index(value = ["createdAtMs"])
    ]
)
data class PendingPlaylistMutationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val serverId: String,
    val playlistId: String,
    val plexRatingKey: String = "",
    val operation: String,
    val payloadJson: String = "{}",
    val createdAtMs: Long = System.currentTimeMillis(),
    val retryCount: Int = 0,
    val lastError: String = "",
    val isFailed: Boolean = false
) {
    companion object {
        const val OP_CREATE = "CREATE"
        const val OP_UPDATE_META = "UPDATE_META"
        const val OP_ADD_TRACK = "ADD_TRACK"
        const val OP_REMOVE_TRACK = "REMOVE_TRACK"
        const val OP_REPLACE_TRACKS = "REPLACE_TRACKS"
        const val OP_DELETE = "DELETE"
        const val MAX_RETRY_ATTEMPTS = 5
    }
}

