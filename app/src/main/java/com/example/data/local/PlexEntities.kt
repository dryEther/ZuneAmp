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
        userRating = userRating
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
        userRating = userRating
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
        userRating = userRating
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
        userRating = userRating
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
        userRating = userRating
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
