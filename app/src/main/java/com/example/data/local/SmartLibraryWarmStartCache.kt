package com.example.data.local

import android.content.Context
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Compact, versioned binary warm-start checkpoint stored in [Context.getFilesDir].
 *
 * Designed for sub-10ms synchronous cold-restart hydration after OS background suspension or
 * process death so the app immediately renders the user's cached library (tracks, albums, artists,
 * recently added, recently played, and saved server identity) on Frame 1 before Room SQLite finishes
 * full paged loading — without ever storing raw authentication tokens on disk.
 */
class SmartLibraryWarmStartCache(private val context: Context) {

    data class ServerMetaSnapshot(
        val serverId: String,
        val serverName: String,
        val serverUrl: String,
        val selectedSectionIds: String,
        val availableSectionsJson: String,
        val lastSyncedAt: Long,
        val backgroundSyncEnabled: Boolean,
        val hasMusicLibraries: Boolean
    )

    data class WarmStartSnapshot(
        val savedAtMs: Long,
        val server: ServerMetaSnapshot?,
        val totalIndexedTracks: Int,
        val totalIndexedAlbums: Int,
        val totalIndexedArtists: Int,
        val tracks: List<Track>,
        val albums: List<Album>,
        val artists: List<Artist>,
        val recentlyAddedAlbums: List<Album>,
        val recentlyAddedTracks: List<Track>,
        val recentlyPlayedTracks: List<Track>
    ) {
        val hasContent: Boolean
            get() = tracks.isNotEmpty() ||
                albums.isNotEmpty() ||
                artists.isNotEmpty() ||
                recentlyAddedAlbums.isNotEmpty() ||
                recentlyAddedTracks.isNotEmpty() ||
                recentlyPlayedTracks.isNotEmpty()
    }

    private val snapshotFile: File
        get() = File(context.filesDir, FILE_NAME)

    private val tempFile: File
        get() = File(context.filesDir, "$FILE_NAME.tmp")

    /**
     * Atomically writes a compact binary warm-start checkpoint to disk.
     * Strips any `X-Plex-Token` query parameter from persisted URLs and never stores auth tokens.
     */
    fun saveSnapshot(
        server: ServerMetaSnapshot?,
        totalIndexedTracks: Int,
        totalIndexedAlbums: Int,
        totalIndexedArtists: Int,
        tracks: List<Track>,
        albums: List<Album>,
        artists: List<Artist>,
        recentlyAddedAlbums: List<Album>,
        recentlyAddedTracks: List<Track>,
        recentlyPlayedTracks: List<Track>,
        allowEmptyOverwrite: Boolean = false
    ): Boolean {
        val boundedTracks = selectWarmTracks(tracks, MAX_WARM_TRACKS)
        val boundedAlbums = albums.distinctBy { it.ratingKey.ifBlank { it.id } }.take(MAX_WARM_ALBUMS)
        val boundedArtists = artists.distinctBy { it.ratingKey.ifBlank { it.id } }.take(MAX_WARM_ARTISTS)
        val boundedRecentAlbums = recentlyAddedAlbums.distinctBy { it.ratingKey.ifBlank { it.id } }.take(MAX_RECENT_ALBUMS)
        val boundedRecentAddedTracks = recentlyAddedTracks.distinctBy { it.ratingKey.ifBlank { it.id } }.take(MAX_RECENT_TRACKS)
        val boundedRecentPlayedTracks = recentlyPlayedTracks.distinctBy { it.ratingKey.ifBlank { it.id } }.take(MAX_RECENT_TRACKS)

        val hasAnyData = boundedTracks.isNotEmpty() ||
            boundedAlbums.isNotEmpty() ||
            boundedArtists.isNotEmpty() ||
            boundedRecentAlbums.isNotEmpty() ||
            boundedRecentPlayedTracks.isNotEmpty()

        synchronized(ioLock) {
            if (!allowEmptyOverwrite && !hasAnyData && snapshotFile.exists() && snapshotFile.length() > 32L) {
                return false
            }
            return runCatching {
                DataOutputStream(BufferedOutputStream(FileOutputStream(tempFile), 32 * 1024)).use { out ->
                    out.writeInt(MAGIC)
                    out.writeInt(VERSION)
                    out.writeLong(System.currentTimeMillis())

                    if (server != null && (server.serverId.isNotBlank() || server.serverUrl.isNotBlank())) {
                        out.writeBoolean(true)
                        out.writeSafeUtf(server.serverId)
                        out.writeSafeUtf(server.serverName)
                        out.writeSafeUtf(server.serverUrl)
                        out.writeSafeUtf(server.selectedSectionIds)
                        out.writeSafeUtf(server.availableSectionsJson)
                        out.writeLong(server.lastSyncedAt)
                        out.writeBoolean(server.backgroundSyncEnabled)
                        out.writeBoolean(server.hasMusicLibraries)
                    } else {
                        out.writeBoolean(false)
                    }

                    out.writeInt(totalIndexedTracks.coerceAtLeast(boundedTracks.size))
                    out.writeInt(totalIndexedAlbums.coerceAtLeast(boundedAlbums.size))
                    out.writeInt(totalIndexedArtists.coerceAtLeast(boundedArtists.size))

                    out.writeTrackList(boundedTracks)
                    out.writeAlbumList(boundedAlbums)
                    out.writeArtistList(boundedArtists)
                    out.writeAlbumList(boundedRecentAlbums)
                    out.writeTrackList(boundedRecentAddedTracks)
                    out.writeTrackList(boundedRecentPlayedTracks)
                    out.flush()
                }

                if (tempFile.exists() && tempFile.length() > 0L) {
                    if (snapshotFile.exists()) {
                        snapshotFile.delete()
                    }
                    if (!tempFile.renameTo(snapshotFile)) {
                        tempFile.copyTo(snapshotFile, overwrite = true)
                        tempFile.delete()
                    }
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }
    }

    /**
     * Synchronously reads the warm-start binary snapshot from disk.
     * Safe to invoke during `ZuneViewModel.init {}` for immediate Frame-1 hydration.
     */
    fun readSnapshotFast(): WarmStartSnapshot? {
        synchronized(ioLock) {
            if (!snapshotFile.exists() || snapshotFile.length() < 16L) return null
            return runCatching {
                DataInputStream(BufferedInputStream(FileInputStream(snapshotFile), 32 * 1024)).use { input ->
                    val magic = input.readInt()
                    val version = input.readInt()
                    if (magic != MAGIC || version != VERSION) return null
                    val savedAtMs = input.readLong()

                    val hasServer = input.readBoolean()
                    val server = if (hasServer) {
                        ServerMetaSnapshot(
                            serverId = input.readUTF(),
                            serverName = input.readUTF(),
                            serverUrl = input.readUTF(),
                            selectedSectionIds = input.readUTF(),
                            availableSectionsJson = input.readUTF(),
                            lastSyncedAt = input.readLong(),
                            backgroundSyncEnabled = input.readBoolean(),
                            hasMusicLibraries = input.readBoolean()
                        )
                    } else {
                        null
                    }

                    val totalIndexedTracks = input.readInt().coerceAtLeast(0)
                    val totalIndexedAlbums = input.readInt().coerceAtLeast(0)
                    val totalIndexedArtists = input.readInt().coerceAtLeast(0)

                    val tracks = input.readTrackList()
                    val albums = input.readAlbumList()
                    val artists = input.readArtistList()
                    val recentlyAddedAlbums = input.readAlbumList()
                    val recentlyAddedTracks = input.readTrackList()
                    val recentlyPlayedTracks = input.readTrackList()

                    WarmStartSnapshot(
                        savedAtMs = savedAtMs,
                        server = server,
                        totalIndexedTracks = totalIndexedTracks,
                        totalIndexedAlbums = totalIndexedAlbums,
                        totalIndexedArtists = totalIndexedArtists,
                        tracks = tracks,
                        albums = albums,
                        artists = artists,
                        recentlyAddedAlbums = recentlyAddedAlbums,
                        recentlyAddedTracks = recentlyAddedTracks,
                        recentlyPlayedTracks = recentlyPlayedTracks
                    )
                }
            }.getOrNull()
        }
    }

    fun clearSnapshot() {
        synchronized(ioLock) {
            runCatching {
                snapshotFile.delete()
                tempFile.delete()
            }
        }
    }

    private fun selectWarmTracks(tracks: List<Track>, maxCount: Int): List<Track> {
        val deduped = tracks.distinctBy { it.ratingKey.ifBlank { it.id } }
        if (deduped.size <= maxCount) return deduped
        // Keep alphabetical head (for instant Songs list display) + favorites + recently played/added
        val headCount = (maxCount * 2) / 3
        val head = deduped.take(headCount)
        val seenKeys = head.mapTo(HashSet(head.size)) { it.ratingKey.ifBlank { it.id } }
        val priorityExtras = deduped
            .asSequence()
            .filter { it.ratingKey.ifBlank { it.id } !in seenKeys }
            .sortedWith(
                compareByDescending<Track> { it.isFavorite }
                    .thenByDescending { it.lastViewedAt }
                    .thenByDescending { it.addedAt }
                    .thenByDescending { it.viewCount }
            )
            .take(maxCount - head.size)
            .toList()
        return head + priorityExtras
    }

    private fun DataOutputStream.writeSafeUtf(value: String?) {
        val clean = value.orEmpty()
        if (clean.length <= 16_000) {
            writeUTF(clean)
        } else {
            writeUTF(clean.take(16_000))
        }
    }

    private fun DataOutputStream.writeTrackList(list: List<Track>) {
        writeInt(list.size)
        for (t in list) {
            writeSafeUtf(t.id)
            writeSafeUtf(t.ratingKey)
            writeSafeUtf(t.parentRatingKey)
            writeSafeUtf(t.title)
            writeSafeUtf(t.artist)
            writeSafeUtf(t.album)
            writeLong(t.durationMs)
            writeSafeUtf(KeystoreSecretVault.stripPlexTokenFromUrl(t.streamUrl))
            writeSafeUtf(KeystoreSecretVault.stripPlexTokenFromUrl(t.thumbUrl))
            writeSafeUtf(KeystoreSecretVault.stripPlexTokenFromUrl(t.artistThumbUrl))
            writeInt(t.year)
            writeSafeUtf(t.genre)
            writeSafeUtf(t.bitrate)
            writeSafeUtf(t.format)
            writeInt(t.trackIndex)
            writeBoolean(t.isFavorite)
            writeFloat(t.userRating)
            writeLong(t.addedAt)
            writeLong(t.lastViewedAt)
            writeInt(t.viewCount)
            writeInt(t.skipCount)
            writeLong(t.lastSkippedAt)
            writeSafeUtf(t.sourceType.name)
            writeSafeUtf(t.sourceId)
            writeSafeUtf(t.filePath)
        }
    }

    private fun DataInputStream.readTrackList(): List<Track> {
        val count = readInt().coerceIn(0, MAX_READ_ITEMS)
        val result = ArrayList<Track>(count)
        repeat(count) {
            val id = readUTF()
            val ratingKey = readUTF()
            val parentRatingKey = readUTF()
            val title = readUTF()
            val artist = readUTF()
            val album = readUTF()
            val durationMs = readLong()
            val streamUrl = readUTF()
            val thumbUrl = readUTF()
            val artistThumbUrl = readUTF()
            val year = readInt()
            val genre = readUTF()
            val bitrate = readUTF()
            val format = readUTF()
            val trackIndex = readInt()
            val isFavorite = readBoolean()
            val userRating = readFloat()
            val addedAt = readLong()
            val lastViewedAt = readLong()
            val viewCount = readInt()
            val skipCount = readInt()
            val lastSkippedAt = readLong()
            val sourceTypeName = readUTF()
            val sourceId = readUTF()
            val filePath = readUTF()
            val sourceType = runCatching { com.example.model.TrackSourceType.valueOf(sourceTypeName) }
                .getOrDefault(com.example.model.TrackSourceType.PLEX)
            result.add(
                Track(
                    id = id.ifBlank { ratingKey },
                    ratingKey = ratingKey.ifBlank { id },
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
                    addedAt = addedAt,
                    lastViewedAt = lastViewedAt,
                    viewCount = viewCount,
                    skipCount = skipCount,
                    lastSkippedAt = lastSkippedAt,
                    filePath = filePath,
                    sourceType = sourceType,
                    sourceId = sourceId
                )
            )
        }
        return result
    }

    private fun DataOutputStream.writeAlbumList(list: List<Album>) {
        writeInt(list.size)
        for (a in list) {
            writeSafeUtf(a.id)
            writeSafeUtf(a.ratingKey)
            writeSafeUtf(a.title)
            writeSafeUtf(a.artist)
            writeInt(a.year)
            writeSafeUtf(KeystoreSecretVault.stripPlexTokenFromUrl(a.thumbUrl))
            writeInt(a.trackCount)
            writeSafeUtf(a.genre)
            writeBoolean(a.isPinned)
            writeBoolean(a.isFavorite)
            writeLong(a.addedAt)
            writeLong(a.lastViewedAt)
            writeFloat(a.userRating)
            writeSafeUtf(a.sourceType.name)
            writeSafeUtf(a.sourceId)
        }
    }

    private fun DataInputStream.readAlbumList(): List<Album> {
        val count = readInt().coerceIn(0, MAX_READ_ITEMS)
        val result = ArrayList<Album>(count)
        repeat(count) {
            val id = readUTF()
            val ratingKey = readUTF()
            val title = readUTF()
            val artist = readUTF()
            val year = readInt()
            val thumbUrl = readUTF()
            val trackCount = readInt()
            val genre = readUTF()
            val isPinned = readBoolean()
            val isFavorite = readBoolean()
            val addedAt = readLong()
            val lastViewedAt = readLong()
            val userRating = readFloat()
            val sourceTypeName = readUTF()
            val sourceId = readUTF()
            val sourceType = runCatching { com.example.model.TrackSourceType.valueOf(sourceTypeName) }
                .getOrDefault(com.example.model.TrackSourceType.PLEX)
            result.add(
                Album(
                    id = id.ifBlank { ratingKey },
                    ratingKey = ratingKey.ifBlank { id },
                    title = title,
                    artist = artist,
                    year = year,
                    thumbUrl = thumbUrl,
                    trackCount = trackCount,
                    genre = genre,
                    isPinned = isPinned,
                    isFavorite = isFavorite,
                    addedAt = addedAt,
                    lastViewedAt = lastViewedAt,
                    userRating = userRating,
                    sourceType = sourceType,
                    sourceId = sourceId
                )
            )
        }
        return result
    }

    private fun DataOutputStream.writeArtistList(list: List<Artist>) {
        writeInt(list.size)
        for (art in list) {
            writeSafeUtf(art.id)
            writeSafeUtf(art.ratingKey)
            writeSafeUtf(art.name)
            writeSafeUtf(KeystoreSecretVault.stripPlexTokenFromUrl(art.thumbUrl))
            writeSafeUtf(art.bio)
            writeInt(art.albumCount)
            writeInt(art.trackCount)
            writeBoolean(art.isPinned)
            writeFloat(art.userRating)
            writeSafeUtf(art.sourceType.name)
            writeSafeUtf(art.sourceId)
        }
    }

    private fun DataInputStream.readArtistList(): List<Artist> {
        val count = readInt().coerceIn(0, MAX_READ_ITEMS)
        val result = ArrayList<Artist>(count)
        repeat(count) {
            val id = readUTF()
            val ratingKey = readUTF()
            val name = readUTF()
            val thumbUrl = readUTF()
            val bio = readUTF()
            val albumCount = readInt()
            val trackCount = readInt()
            val isPinned = readBoolean()
            val userRating = readFloat()
            val sourceTypeName = readUTF()
            val sourceId = readUTF()
            val sourceType = runCatching { com.example.model.TrackSourceType.valueOf(sourceTypeName) }
                .getOrDefault(com.example.model.TrackSourceType.PLEX)
            result.add(
                Artist(
                    id = id.ifBlank { ratingKey },
                    ratingKey = ratingKey.ifBlank { id },
                    name = name,
                    thumbUrl = thumbUrl,
                    bio = bio,
                    albumCount = albumCount,
                    trackCount = trackCount,
                    isPinned = isPinned,
                    userRating = userRating,
                    sourceType = sourceType,
                    sourceId = sourceId
                )
            )
        }
        return result
    }

    companion object {
        private const val FILE_NAME = "zune_warm_start_catalog_v1.bin"
        private const val MAGIC = 0x5A554E45 // "ZUNE"
        private const val VERSION = 1
        private const val MAX_WARM_TRACKS = 450
        private const val MAX_WARM_ALBUMS = 250
        private const val MAX_WARM_ARTISTS = 250
        private const val MAX_RECENT_ALBUMS = 60
        private const val MAX_RECENT_TRACKS = 60
        private const val MAX_READ_ITEMS = 2_000
        private val ioLock = Any()
    }
}
