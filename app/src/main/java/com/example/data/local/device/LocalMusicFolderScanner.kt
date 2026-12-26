package com.example.data.local.device

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.LocalLibraryDao
import com.example.data.local.LocalMusicFolderEntity
import com.example.data.local.PlexDao
import com.example.model.LibrarySourceConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale

/**
 * Summary of a local SAF folder scan pass.
 */
data class LocalFolderScanResult(
    val scannedFolderCount: Int,
    val totalTracks: Int,
    val addedOrUpdatedTracks: Int,
    val removedTracks: Int,
    val durationMs: Long
)

/**
 * Fast, zero-permission Android Storage Access Framework (SAF) music folder scanner & indexer.
 *
 * Uses bulk `DocumentsContract.buildChildDocumentsUriUsingTree` cursor queries instead of
 * `DocumentFile.listFiles()` to eliminate per-file Binder IPC latency, performs incremental
 * delta rescans via `(fileSizeBytes, lastModifiedMs)`, extracts embedded tags & cover art
 * (plus folder `cover.jpg`/`folder.jpg` fallbacks), and persists local tracks/albums/artists
 * under the isolated `local_device` source ID in Room.
 */
class LocalMusicFolderScanner(
    private val context: Context,
    private val plexDao: PlexDao,
    private val localLibraryDao: LocalLibraryDao
) {
    private val artCacheDir: File by lazy {
        File(context.filesDir, "local_album_art").apply { mkdirs() }
    }

    /**
     * Persists durable SAF read permission for [treeUri] and registers the folder in Room.
     */
    suspend fun registerFolder(treeUri: Uri): LocalMusicFolderEntity = withContext(Dispatchers.IO) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (e: SecurityException) {
            Log.w(TAG, "Persistable URI permission already granted or unsupported for $treeUri", e)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to persist URI permission for $treeUri", e)
        }

        val displayName = resolveTreeDisplayName(treeUri)
        val existing = localLibraryDao.getAllFolders().firstOrNull { it.treeUri == treeUri.toString() }
        val entity = LocalMusicFolderEntity(
            treeUri = treeUri.toString(),
            displayName = displayName,
            trackCount = existing?.trackCount ?: 0,
            lastScannedAtMs = existing?.lastScannedAtMs ?: 0L,
            isEnabled = true,
            addedAtMs = existing?.addedAtMs ?: System.currentTimeMillis()
        )
        localLibraryDao.upsertFolder(entity)
        entity
    }

    /**
     * Removes a registered SAF folder and deletes ONLY tracks, sonic profiles, and rebuilt
     * album/artist aggregates belonging to that folder—never touching Plex or other local folders.
     */
    suspend fun removeFolder(treeUriString: String) = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(treeUriString)
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
            // Best-effort release
        }

        val existingInFolder = localLibraryDao.getLocalTracksInFolder(
            LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            treeUriString
        )
        val keysToRemove = existingInFolder.map { it.ratingKey }
        if (keysToRemove.isNotEmpty()) {
            keysToRemove.chunked(400).forEach { chunk ->
                localLibraryDao.deleteSonicProfilesByKeys(
                    LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
                    chunk
                )
            }
        }
        localLibraryDao.deleteLocalTracksInFolder(
            LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            treeUriString
        )
        localLibraryDao.deleteFolder(treeUriString)
        rebuildLocalAlbumAndArtistAggregates()
    }

    /**
     * Scans all enabled SAF folders incrementally and updates Room tracks, albums, and artists.
     */
    suspend fun scanAllEnabledFolders(
        onProgress: (scannedCount: Int, currentLabel: String) -> Unit = { _, _ -> }
    ): LocalFolderScanResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val folders = localLibraryDao.getEnabledFolders()
        if (folders.isEmpty()) {
            localLibraryDao.clearLocalIndexedAlbums(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
            localLibraryDao.clearLocalIndexedArtists(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
            return@withContext LocalFolderScanResult(
                scannedFolderCount = 0,
                totalTracks = 0,
                addedOrUpdatedTracks = 0,
                removedTracks = 0,
                durationMs = System.currentTimeMillis() - startedAt
            )
        }

        var totalTracks = 0
        var totalAddedOrUpdated = 0
        var totalRemoved = 0

        for (folder in folders) {
            val single = scanSingleFolderInternal(
                folder = folder,
                onProgress = { count, label ->
                    onProgress(totalTracks + count, label)
                }
            )
            totalTracks += single.totalTracks
            totalAddedOrUpdated += single.addedOrUpdatedTracks
            totalRemoved += single.removedTracks
        }

        rebuildLocalAlbumAndArtistAggregates()

        LocalFolderScanResult(
            scannedFolderCount = folders.size,
            totalTracks = totalTracks,
            addedOrUpdatedTracks = totalAddedOrUpdated,
            removedTracks = totalRemoved,
            durationMs = System.currentTimeMillis() - startedAt
        )
    }

    /**
     * Scans a single registered SAF folder and rebuilds local album/artist aggregates.
     */
    suspend fun scanSingleFolder(
        treeUriString: String,
        onProgress: (scannedCount: Int, currentLabel: String) -> Unit = { _, _ -> }
    ): LocalFolderScanResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val folder = localLibraryDao.getAllFolders().firstOrNull { it.treeUri == treeUriString }
            ?: return@withContext LocalFolderScanResult(0, 0, 0, 0, 0L)
        val result = scanSingleFolderInternal(folder, onProgress)
        rebuildLocalAlbumAndArtistAggregates()
        result.copy(durationMs = System.currentTimeMillis() - startedAt)
    }

    private suspend fun scanSingleFolderInternal(
        folder: LocalMusicFolderEntity,
        onProgress: (scannedCount: Int, currentLabel: String) -> Unit
    ): LocalFolderScanResult {
        val treeUri = Uri.parse(folder.treeUri)
        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            Log.w(TAG, "Invalid SAF tree URI: ${folder.treeUri}", e)
            return LocalFolderScanResult(0, 0, 0, 0, 0L)
        }

        val existingRows = localLibraryDao.getLocalTracksInFolder(
            LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            folder.treeUri
        )
        val existingByKey = existingRows.associateBy { it.ratingKey }

        // Discover all audio files + directory cover art via fast bulk DocumentsContract cursors
        val discovered = discoverAudioDocuments(treeUri, rootDocId, folder.displayName)
        val discoveredKeys = HashSet<String>(discovered.size * 2)
        val upserts = ArrayList<IndexedTrackEntity>(discovered.size)

        var addedOrUpdated = 0
        val retriever = MediaMetadataRetriever()
        try {
            discovered.forEachIndexed { idx, doc ->
                val ratingKey = buildDeterministicTrackKey(doc.documentUri.toString())
                discoveredKeys.add(ratingKey)

                val existing = existingByKey[ratingKey]
                val unchanged = existing != null &&
                    existing.fileSizeBytes == doc.sizeBytes &&
                    existing.addedAt == doc.lastModifiedMs &&
                    existing.durationMs > 0L

                if (unchanged && existing != null) {
                    // Refresh cover art if a folder image appeared later and track had none
                    val refreshedThumb = if (existing.thumbUrl.isBlank() && doc.folderCoverUri != null) {
                        cacheCoverFromUri(doc.folderCoverUri, existing.parentRatingKey)
                    } else {
                        existing.thumbUrl
                    }
                    if (refreshedThumb != existing.thumbUrl) {
                        upserts.add(existing.copy(thumbUrl = refreshedThumb, artistThumbUrl = refreshedThumb))
                        addedOrUpdated++
                    }
                } else {
                    val parsed = extractTrackEntity(
                        retriever = retriever,
                        doc = doc,
                        folderTreeUri = folder.treeUri,
                        ratingKey = ratingKey,
                        existing = existing
                    )
                    if (parsed != null) {
                        upserts.add(parsed)
                        addedOrUpdated++
                    }
                }

                if (idx % 12 == 0 || idx == discovered.lastIndex) {
                    onProgress(idx + 1, doc.displayName)
                }
            }
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        if (upserts.isNotEmpty()) {
            upserts.chunked(250).forEach { chunk ->
                plexDao.upsertIndexedTracks(chunk)
            }
        }

        // Remove stale tracks that were deleted from the folder on disk
        val staleKeys = existingByKey.keys.filter { it !in discoveredKeys }
        if (staleKeys.isNotEmpty()) {
            val remaining = existingRows.filter { it.ratingKey in discoveredKeys }
            localLibraryDao.deleteLocalTracksInFolder(
                LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
                folder.treeUri
            )
            val finalToPersist = buildMap<String, IndexedTrackEntity> {
                remaining.forEach { put(it.ratingKey, it) }
                upserts.forEach { put(it.ratingKey, it) }
            }.values.toList()
            finalToPersist.chunked(250).forEach { chunk ->
                plexDao.upsertIndexedTracks(chunk)
            }
            staleKeys.chunked(400).forEach { chunk ->
                localLibraryDao.deleteSonicProfilesByKeys(
                    LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
                    chunk
                )
            }
        }

        val now = System.currentTimeMillis()
        val finalCount = discoveredKeys.size
        localLibraryDao.updateFolderScanStats(folder.treeUri, finalCount, now)

        return LocalFolderScanResult(
            scannedFolderCount = 1,
            totalTracks = finalCount,
            addedOrUpdatedTracks = addedOrUpdated,
            removedTracks = staleKeys.size,
            durationMs = 0L
        )
    }

    private data class DiscoveredAudioDoc(
        val documentUri: Uri,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val relativePath: String,
        val parentFolderName: String,
        val grandParentFolderName: String,
        val folderCoverUri: Uri?
    )

    private data class DirQueueEntry(
        val docId: String,
        val relativePath: String,
        val folderName: String,
        val parentFolderName: String
    )

    private fun discoverAudioDocuments(
        treeUri: Uri,
        rootDocId: String,
        rootDisplayName: String
    ): List<DiscoveredAudioDoc> {
        val results = mutableListOf<DiscoveredAudioDoc>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<DirQueueEntry>()
        queue.add(DirQueueEntry(rootDocId, rootDisplayName, rootDisplayName, ""))

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        while (queue.isNotEmpty() && results.size < MAX_LOCAL_TRACKS) {
            val dir = queue.removeFirst()
            if (!visited.add(dir.docId)) continue

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dir.docId)
            val dirAudio = mutableListOf<DiscoveredAudioDoc>()
            var dirCoverUri: Uri? = null

            try {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (cursor.moveToNext()) {
                        if (idIdx < 0) continue
                        val childId = cursor.getString(idIdx) ?: continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        if (name.startsWith(".")) continue // skip hidden macOS/Android dotfiles
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            queue.addLast(
                                DirQueueEntry(
                                    docId = childId,
                                    relativePath = "${dir.relativePath}/$name",
                                    folderName = name,
                                    parentFolderName = dir.folderName
                                )
                            )
                        } else if (isSupportedAudioFile(name, mime)) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            dirAudio.add(
                                DiscoveredAudioDoc(
                                    documentUri = docUri,
                                    displayName = name,
                                    mimeType = mime,
                                    sizeBytes = size,
                                    lastModifiedMs = modified,
                                    relativePath = "${dir.relativePath}/$name",
                                    parentFolderName = dir.folderName,
                                    grandParentFolderName = dir.parentFolderName,
                                    folderCoverUri = null
                                )
                            )
                        } else if (dirCoverUri == null && isFolderCoverImage(name, mime)) {
                            dirCoverUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed querying SAF children for ${dir.docId}", e)
            }

            if (dirCoverUri != null && dirAudio.isNotEmpty()) {
                dirAudio.forEach { results.add(it.copy(folderCoverUri = dirCoverUri)) }
            } else {
                results.addAll(dirAudio)
            }
        }
        return results
    }

    private fun extractTrackEntity(
        retriever: MediaMetadataRetriever,
        doc: DiscoveredAudioDoc,
        folderTreeUri: String,
        ratingKey: String,
        existing: IndexedTrackEntity?
    ): IndexedTrackEntity? {
        var title = ""
        var artist = ""
        var album = ""
        var genre = ""
        var year = 0
        var durationMs = 0L
        var trackIndex = 0
        var bitrateKbps = 0
        var embeddedArt: ByteArray? = null

        try {
            retriever.setDataSource(context, doc.documentUri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
            val rawArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
            val rawAlbumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty().trim()
            artist = rawArtist.ifBlank { rawAlbumArtist }
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
            genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty().trim()
            year = parseYear(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR))
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            trackIndex = parseTrackNumber(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER))
            val bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            if (bitrateBps > 0L) {
                bitrateKbps = (bitrateBps / 1000L).toInt()
            }
            embeddedArt = retriever.embeddedPicture
        } catch (e: Exception) {
            Log.w(TAG, "Metadata extraction fallback for ${doc.displayName}: ${e.message}")
        }

        val parsedFromFile = parseFilenameFallback(doc.displayName)
        val finalTitle = title.ifBlank { parsedFromFile.title }
        val finalTrackIndex = if (trackIndex > 0) trackIndex else parsedFromFile.trackIndex
        val finalAlbum = album.ifBlank { doc.parentFolderName.ifBlank { "Device Music" } }
        val finalArtist = artist.ifBlank {
            doc.grandParentFolderName.ifBlank { "Unknown Artist" }
        }
        val finalGenre = genre.ifBlank { "Music" }
        val albumKey = buildDeterministicAlbumKey(finalArtist, finalAlbum)

        val thumbUrl = cacheAlbumArtIfAvailable(
            albumKey = albumKey,
            embeddedArt = embeddedArt,
            folderCoverUri = doc.folderCoverUri
        )

        val ext = doc.displayName.substringAfterLast('.', "").uppercase(Locale.US)
        val formatLabel = when {
            ext.isNotBlank() -> ext
            doc.mimeType.contains("flac", ignoreCase = true) -> "FLAC"
            doc.mimeType.contains("mpeg", ignoreCase = true) -> "MP3"
            doc.mimeType.contains("mp4", ignoreCase = true) -> "M4A"
            doc.mimeType.contains("ogg", ignoreCase = true) -> "OGG"
            doc.mimeType.contains("wav", ignoreCase = true) -> "WAV"
            else -> "AUDIO"
        }
        val bitrateLabel = if (bitrateKbps > 0) "$bitrateKbps kbps" else formatLabel

        return IndexedTrackEntity(
            serverId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            ratingKey = ratingKey,
            sectionId = folderTreeUri,
            parentRatingKey = albumKey,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            durationMs = durationMs.coerceAtLeast(0L),
            streamUrl = doc.documentUri.toString(),
            thumbUrl = thumbUrl,
            artistThumbUrl = thumbUrl,
            year = year,
            genre = finalGenre,
            bitrate = bitrateLabel,
            format = formatLabel,
            trackIndex = finalTrackIndex,
            isFavorite = existing?.isFavorite ?: false,
            lyrics = existing?.lyrics.orEmpty(),
            addedAt = doc.lastModifiedMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
            lastViewedAt = existing?.lastViewedAt ?: 0L,
            viewCount = existing?.viewCount ?: 0,
            skipCount = existing?.skipCount ?: 0,
            lastSkippedAt = existing?.lastSkippedAt ?: 0L,
            fileSizeBytes = doc.sizeBytes,
            filePath = doc.relativePath,
            languageCode = existing?.languageCode.orEmpty(),
            userRating = existing?.userRating ?: 0f
        )
    }

    private fun cacheAlbumArtIfAvailable(
        albumKey: String,
        embeddedArt: ByteArray?,
        folderCoverUri: Uri?
    ): String {
        val targetFile = File(artCacheDir, "$albumKey.jpg")
        if (targetFile.exists() && targetFile.length() > 128L) {
            return Uri.fromFile(targetFile).toString()
        }
        if (embeddedArt != null && embeddedArt.size > 128) {
            return try {
                targetFile.writeBytes(embeddedArt)
                Uri.fromFile(targetFile).toString()
            } catch (_: Exception) {
                ""
            }
        }
        if (folderCoverUri != null) {
            return cacheCoverFromUri(folderCoverUri, albumKey)
        }
        return ""
    }

    private fun cacheCoverFromUri(coverUri: Uri, albumKey: String): String {
        val targetFile = File(artCacheDir, "$albumKey.jpg")
        if (targetFile.exists() && targetFile.length() > 128L) {
            return Uri.fromFile(targetFile).toString()
        }
        return try {
            context.contentResolver.openInputStream(coverUri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size in 129..(4 * 1024 * 1024)) {
                    targetFile.writeBytes(bytes)
                    Uri.fromFile(targetFile).toString()
                } else {
                    ""
                }
            } ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private suspend fun rebuildLocalAlbumAndArtistAggregates() {
        val allLocalTracks = localLibraryDao.getAllLocalIndexedTracks(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
        localLibraryDao.clearLocalIndexedAlbums(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
        localLibraryDao.clearLocalIndexedArtists(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
        if (allLocalTracks.isEmpty()) return

        val albums = allLocalTracks
            .groupBy { it.parentRatingKey.ifBlank { buildDeterministicAlbumKey(it.artist, it.album) } }
            .map { (albumKey, tracks) ->
                val sample = tracks.first()
                val bestArt = tracks.firstOrNull { it.thumbUrl.isNotBlank() }?.thumbUrl.orEmpty()
                val bestYear = tracks.maxOfOrNull { it.year } ?: 0
                val latestAdded = tracks.maxOfOrNull { it.addedAt } ?: 0L
                val latestPlayed = tracks.maxOfOrNull { it.lastViewedAt } ?: 0L
                IndexedAlbumEntity(
                    serverId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
                    ratingKey = albumKey,
                    sectionId = sample.sectionId,
                    title = sample.album,
                    artist = sample.artist,
                    year = bestYear,
                    thumbUrl = bestArt,
                    trackCount = tracks.size,
                    genre = sample.genre,
                    addedAt = latestAdded,
                    lastViewedAt = latestPlayed,
                    userRating = tracks.map { it.userRating }.filter { it > 0f }.average().toFloat().takeIf { it.isFinite() } ?: 0f
                )
            }

        val albumsByArtist = albums.groupBy { it.artist.trim().lowercase(Locale.US) }
        val artists = allLocalTracks
            .groupBy { it.artist.trim().lowercase(Locale.US) }
            .map { (normArtist, tracks) ->
                val displayArtist = tracks.first().artist.ifBlank { "Unknown Artist" }
                val artistKey = buildDeterministicArtistKey(normArtist)
                val artistAlbums = albumsByArtist[normArtist].orEmpty()
                val bestArt = tracks.firstOrNull { it.thumbUrl.isNotBlank() }?.thumbUrl.orEmpty()
                IndexedArtistEntity(
                    serverId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
                    ratingKey = artistKey,
                    sectionId = tracks.first().sectionId,
                    name = displayArtist,
                    thumbUrl = bestArt,
                    bio = "",
                    albumCount = artistAlbums.size,
                    trackCount = tracks.size,
                    userRating = 0f
                )
            }

        albums.chunked(250).forEach { plexDao.upsertIndexedAlbums(it) }
        artists.chunked(250).forEach { plexDao.upsertIndexedArtists(it) }
    }

    private fun resolveTreeDisplayName(treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val tail = docId.substringAfter(':', docId).trim('/')
            if (tail.isBlank()) "Device Storage" else tail.substringAfterLast('/')
        } catch (_: Exception) {
            treeUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { "Music Folder" }
                ?: "Music Folder"
        }
    }

    companion object {
        private const val TAG = "LocalMusicScanner"
        private const val MAX_LOCAL_TRACKS = 25_000

        private val AUDIO_EXTENSIONS = setOf(
            "mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "alac", "aif", "aiff", "wma", "wv", "dsf"
        )
        private val COVER_FILENAMES = setOf(
            "cover.jpg", "cover.jpeg", "cover.png",
            "folder.jpg", "folder.jpeg", "folder.png",
            "front.jpg", "front.jpeg", "front.png",
            "album.jpg", "album.jpeg", "album.png"
        )

        fun isSupportedAudioFile(displayName: String, mimeType: String): Boolean {
            if (mimeType.startsWith("audio/", ignoreCase = true)) return true
            val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
            return ext in AUDIO_EXTENSIONS
        }

        fun isFolderCoverImage(displayName: String, mimeType: String): Boolean {
            val lower = displayName.lowercase(Locale.US)
            if (lower in COVER_FILENAMES) return true
            return mimeType.startsWith("image/", ignoreCase = true) &&
                (lower.contains("cover") || lower.contains("folder") || lower.contains("front"))
        }

        internal data class FilenameMeta(val title: String, val trackIndex: Int)

        internal fun parseFilenameFallback(displayName: String): FilenameMeta {
            val base = displayName.substringBeforeLast('.').trim()
            val match = Regex("^(\\d{1,3})\\s*[-._)]\\s*(.+)$").find(base)
            if (match != null) {
                val idx = match.groupValues[1].toIntOrNull() ?: 0
                val title = match.groupValues[2].trim().ifBlank { base }
                return FilenameMeta(title = title, trackIndex = idx)
            }
            return FilenameMeta(title = base.ifBlank { "Untitled Track" }, trackIndex = 0)
        }

        internal fun parseTrackNumber(raw: String?): Int {
            if (raw.isNullOrBlank()) return 0
            return raw.substringBefore('/').trim().toIntOrNull() ?: 0
        }

        internal fun parseYear(raw: String?): Int {
            if (raw.isNullOrBlank()) return 0
            val match = Regex("(\\d{4})").find(raw)
            return match?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1900..2100 } ?: 0
        }

        fun buildDeterministicTrackKey(documentUri: String): String =
            "${LibrarySourceConstants.LOCAL_TRACK_KEY_PREFIX}${shortSha256(documentUri)}"

        fun buildDeterministicAlbumKey(artist: String, album: String): String {
            val norm = "${artist.trim().lowercase(Locale.US)}|${album.trim().lowercase(Locale.US)}"
            return "${LibrarySourceConstants.LOCAL_ALBUM_KEY_PREFIX}${shortSha256(norm)}"
        }

        fun buildDeterministicArtistKey(normalizedArtist: String): String =
            "${LibrarySourceConstants.LOCAL_ARTIST_KEY_PREFIX}${shortSha256(normalizedArtist.trim().lowercase(Locale.US))}"

        private fun shortSha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(16)
            for (i in 0 until 8) {
                sb.append(String.format(Locale.US, "%02x", digest[i]))
            }
            return sb.toString()
        }
    }
}
