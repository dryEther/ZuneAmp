package com.example.data.local

import android.content.Context
import com.example.model.Album
import com.example.model.Track
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Snapshot of current LRU disk and hot-memory cache utilization across album art and track metadata.
 */
data class LibraryCacheStats(
    val artworkSizeBytes: Long,
    val artworkMaxSizeBytes: Long,
    val artworkEntryCount: Int,
    val metadataSizeBytes: Long,
    val metadataMaxSizeBytes: Long,
    val metadataEntryCount: Int,
    val metadataMaxEntries: Int,
    val hotMemoryTrackCount: Int
)

/**
 * Persistent disk-backed Least-Recently-Used (LRU) cache for [Track] metadata stored in
 * [Context.getFilesDir] (`filesDir/zune_track_metadata_lru_v1`), paired with a bounded
 * lock-free hot-memory index so large local library catalogs (10,000–50,000+ tracks) remain
 * instantaneously responsive without holding every track payload or scanning large tables on the UI thread.
 *
 * Features:
 * - Access-ordered [LinkedHashMap] (`accessOrder = true`) tracking exact LRU -> MRU ordering.
 * - O(1) non-mutating metadata lookup map (`entryLookupMap`) and lock-free `hotTrackMemoryCache`
 *   so UI-thread reads never block on disk I/O or perform O(N) scans.
 * - Append-optimized journal (`metadata_lru_journal.txt`) that records access promotions in O(1)
 *   and periodically compacts, preventing full journal rewrites on every read or batch write.
 * - Automatic dual-budget LRU eviction by both entry count ([maxEntries]) and byte size ([maxSizeBytes]).
 */
class TrackMetadataDiskLruCache(
    val cacheDir: File,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val maxSizeBytes: Long = DEFAULT_MAX_SIZE_BYTES,
    val hotMemoryLimit: Int = DEFAULT_HOT_MEMORY_LIMIT
) {
    data class MetadataEntry(
        val entryId: String,
        val ratingKey: String,
        val fileName: String,
        val sizeBytes: Long,
        var lastAccessEpochMs: Long,
        val isFavorite: Boolean = false
    )

    private val lock = Any()
    private val lruEntries = LinkedHashMap<String, MetadataEntry>(256, 0.75f, true)
    private val entryLookupMap = ConcurrentHashMap<String, MetadataEntry>(256)
    private val hotTrackMemoryCache = ConcurrentHashMap<String, Track>(256)
    private var currentBytes: Long = 0L
    private var accessCounter: Long = System.currentTimeMillis()
    private var journalAppendCountSinceCompaction: Int = 0
    private val journalFile = File(cacheDir, JOURNAL_FILE_NAME)

    init {
        synchronized(lock) {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            loadJournalFromDiskLocked()
        }
    }

    private fun nextAccessTimestampLocked(): Long {
        val now = System.currentTimeMillis()
        accessCounter = if (now > accessCounter) now else accessCounter + 1L
        return accessCounter
    }

    /**
     * Stores or updates [track] in the persistent disk LRU cache and promotes it to the
     * Most-Recently-Used (MRU) position.
     */
    fun put(track: Track): File? {
        val cleanKey = normalizeTrackKey(track.ratingKey.ifBlank { track.id })
        if (cleanKey.isEmpty()) return null
        val normalizedTrack = if (track.ratingKey.isBlank()) {
            track.copy(ratingKey = cleanKey, id = track.id.ifBlank { cleanKey })
        } else {
            track
        }
        val payloadBytes = serializeTrackToBytes(normalizedTrack)
        if (payloadBytes.isEmpty() || payloadBytes.size.toLong() > maxSizeBytes) return null

        return synchronized(lock) {
            val file = putInternalLocked(cleanKey, normalizedTrack, payloadBytes, flushJournal = true)
            file
        }
    }

    /**
     * Batch-inserts multiple [tracks] into the disk LRU cache with a single journal flush at the end,
     * keeping large library index imports fast and responsive.
     */
    fun putBatch(tracks: List<Track>): Int {
        if (tracks.isEmpty()) return 0
        var written = 0
        synchronized(lock) {
            for (track in tracks) {
                val cleanKey = normalizeTrackKey(track.ratingKey.ifBlank { track.id })
                if (cleanKey.isEmpty()) continue
                val normalizedTrack = if (track.ratingKey.isBlank()) {
                    track.copy(ratingKey = cleanKey, id = track.id.ifBlank { cleanKey })
                } else {
                    track
                }
                val payloadBytes = serializeTrackToBytes(normalizedTrack)
                if (payloadBytes.isEmpty() || payloadBytes.size.toLong() > maxSizeBytes) continue
                if (putInternalLocked(cleanKey, normalizedTrack, payloadBytes, flushJournal = false) != null) {
                    written++
                }
            }
            if (written > 0) {
                trimToBudgetLocked(maxEntries, maxSizeBytes)
                saveJournalToDiskLocked()
            }
        }
        return written
    }

    private fun putInternalLocked(
        cleanKey: String,
        track: Track,
        payloadBytes: ByteArray,
        flushJournal: Boolean
    ): File? {
        return try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val entryId = buildEntryId(cleanKey)
            val fileName = "$entryId.meta"
            val targetFile = File(cacheDir, fileName)
            val tempFile = File(cacheDir, "$fileName.tmp")

            tempFile.writeBytes(payloadBytes)
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            val previous = lruEntries.remove(entryId)
            if (previous != null) {
                currentBytes = (currentBytes - previous.sizeBytes).coerceAtLeast(0L)
            }

            val fileLength = targetFile.length()
            val metadata = MetadataEntry(
                entryId = entryId,
                ratingKey = cleanKey,
                fileName = fileName,
                sizeBytes = fileLength,
                lastAccessEpochMs = nextAccessTimestampLocked(),
                isFavorite = track.isFavorite
            )
            lruEntries[entryId] = metadata
            entryLookupMap[cleanKey] = metadata
            hotTrackMemoryCache[cleanKey] = track
            currentBytes += fileLength

            if (flushJournal) {
                trimToBudgetLocked(maxEntries, maxSizeBytes)
                saveJournalToDiskLocked()
            } else {
                trimHotMemoryWindowLocked()
            }
            targetFile
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Lock-free, zero-disk-I/O lookup from the hot-memory LRU window.
     * Ideal for UI-thread and immediate playback enrichment when the local index is large.
     */
    fun peekFast(ratingKey: String): Track? {
        val cleanKey = normalizeTrackKey(ratingKey)
        if (cleanKey.isEmpty()) return null
        return hotTrackMemoryCache[cleanKey]
    }

    /**
     * Retrieves the cached [Track] metadata for [ratingKey] from hot memory or disk,
     * promoting the entry to the Most-Recently-Used (MRU) position in the LRU order.
     */
    fun get(ratingKey: String): Track? {
        val cleanKey = normalizeTrackKey(ratingKey)
        if (cleanKey.isEmpty()) return null
        synchronized(lock) {
            val entryId = buildEntryId(cleanKey)
            // Accessing lruEntries[entryId] in accessOrder=true LinkedHashMap promotes it to MRU
            val metadata = lruEntries[entryId] ?: return null
            val file = File(cacheDir, metadata.fileName)
            if (!file.exists() || file.length() <= 0L) {
                lruEntries.remove(entryId)
                entryLookupMap.remove(cleanKey)
                hotTrackMemoryCache.remove(cleanKey)
                currentBytes = (currentBytes - metadata.sizeBytes).coerceAtLeast(0L)
                return null
            }

            val hotTrack = hotTrackMemoryCache[cleanKey]
            val resolvedTrack = hotTrack ?: try {
                deserializeTrackFromBytes(file.readBytes())
            } catch (_: Exception) {
                null
            }
            if (resolvedTrack == null) {
                lruEntries.remove(entryId)
                entryLookupMap.remove(cleanKey)
                hotTrackMemoryCache.remove(cleanKey)
                currentBytes = (currentBytes - metadata.sizeBytes).coerceAtLeast(0L)
                try { file.delete() } catch (_: Exception) {}
                return null
            }

            metadata.lastAccessEpochMs = nextAccessTimestampLocked()
            hotTrackMemoryCache[cleanKey] = resolvedTrack
            trimHotMemoryWindowLocked()
            recordAccessInJournalLocked(metadata)
            return resolvedTrack
        }
    }

    /**
     * Promotes [ratingKey] to Most-Recently-Used (MRU) if present in the disk LRU cache
     * without reading or deserializing the disk payload.
     */
    fun touch(ratingKey: String): Boolean {
        val cleanKey = normalizeTrackKey(ratingKey)
        if (cleanKey.isEmpty()) return false
        synchronized(lock) {
            val entryId = buildEntryId(cleanKey)
            val metadata = lruEntries[entryId] ?: return false
            val file = File(cacheDir, metadata.fileName)
            if (!file.exists() || file.length() <= 0L) {
                lruEntries.remove(entryId)
                entryLookupMap.remove(cleanKey)
                hotTrackMemoryCache.remove(cleanKey)
                currentBytes = (currentBytes - metadata.sizeBytes).coerceAtLeast(0L)
                return false
            }
            metadata.lastAccessEpochMs = nextAccessTimestampLocked()
            recordAccessInJournalLocked(metadata)
            return true
        }
    }

    /**
     * O(1) check whether a valid cached metadata file exists on disk without mutating LRU order.
     */
    fun contains(ratingKey: String): Boolean {
        val cleanKey = normalizeTrackKey(ratingKey)
        if (cleanKey.isEmpty()) return false
        val metadata = entryLookupMap[cleanKey] ?: return false
        val file = File(cacheDir, metadata.fileName)
        return file.exists() && file.length() > 0L
    }

    /**
     * Removes a single track metadata entry from the disk LRU cache.
     */
    fun remove(ratingKey: String): Boolean {
        val cleanKey = normalizeTrackKey(ratingKey)
        if (cleanKey.isEmpty()) return false
        synchronized(lock) {
            val entryId = buildEntryId(cleanKey)
            val removed = lruEntries.remove(entryId) ?: return false
            entryLookupMap.remove(cleanKey)
            hotTrackMemoryCache.remove(cleanKey)
            currentBytes = (currentBytes - removed.sizeBytes).coerceAtLeast(0L)
            try {
                File(cacheDir, removed.fileName).delete()
            } catch (_: Exception) {}
            saveJournalToDiskLocked()
            return true
        }
    }

    /**
     * Removes all entries matching [ratingKeys] or whose cached track URLs contain any origin in
     * [urlOriginsToPurge], writing the journal once for efficiency.
     */
    fun removeBatch(
        ratingKeys: Collection<String>,
        urlOriginsToPurge: Set<String> = emptySet()
    ): Int {
        val normalizedKeys = ratingKeys.map { normalizeTrackKey(it) }.filter { it.isNotEmpty() }.toSet()
        val normalizedOrigins = urlOriginsToPurge.map { it.trim().trimEnd('/').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
        if (normalizedKeys.isEmpty() && normalizedOrigins.isEmpty()) return 0

        synchronized(lock) {
            var removedCount = 0
            val iterator = lruEntries.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                var shouldRemove = entry.ratingKey in normalizedKeys
                if (!shouldRemove && normalizedOrigins.isNotEmpty()) {
                    val track = hotTrackMemoryCache[entry.ratingKey] ?: run {
                        val file = File(cacheDir, entry.fileName)
                        if (file.exists() && file.length() > 0L) {
                            try { deserializeTrackFromBytes(file.readBytes()) } catch (_: Exception) { null }
                        } else {
                            null
                        }
                    }
                    if (track != null) {
                        val urls = listOf(track.streamUrl, track.thumbUrl, track.artistThumbUrl)
                        shouldRemove = urls.any { rawUrl ->
                            val lower = rawUrl.lowercase(Locale.ROOT)
                            lower.isNotBlank() && normalizedOrigins.any { origin -> lower.contains(origin) }
                        }
                    }
                }
                if (shouldRemove) {
                    iterator.remove()
                    entryLookupMap.remove(entry.ratingKey)
                    hotTrackMemoryCache.remove(entry.ratingKey)
                    currentBytes = (currentBytes - entry.sizeBytes).coerceAtLeast(0L)
                    try {
                        File(cacheDir, entry.fileName).delete()
                    } catch (_: Exception) {}
                    removedCount++
                }
            }
            if (removedCount > 0) {
                saveJournalToDiskLocked()
            }
            return removedCount
        }
    }

    fun sizeBytes(): Long = synchronized(lock) { currentBytes }

    fun entryCount(): Int = synchronized(lock) { lruEntries.size }

    fun hotMemoryCount(): Int = hotTrackMemoryCache.size

    /**
     * Returns a snapshot of `ratingKey`s ordered from Least-Recently-Used (oldest)
     * to Most-Recently-Used (newest).
     */
    fun snapshotLruKeys(): List<String> {
        synchronized(lock) {
            return lruEntries.values.map { it.ratingKey }
        }
    }

    /**
     * Returns the Most-Recently-Used tracks up to [limit], ordered from Most-Recently-Used
     * to Least-Recently-Used.
     */
    fun getMostRecentlyUsedTracks(limit: Int = 200): List<Track> {
        if (limit <= 0) return emptyList()
        val mruEntries = synchronized(lock) {
            lruEntries.values.toList().asReversed().take(limit)
        }
        val result = ArrayList<Track>(mruEntries.size)
        for (meta in mruEntries) {
            val hot = hotTrackMemoryCache[meta.ratingKey]
            if (hot != null) {
                result.add(hot)
            } else {
                val file = File(cacheDir, meta.fileName)
                if (file.exists()) {
                    val parsed = try { deserializeTrackFromBytes(file.readBytes()) } catch (_: Exception) { null }
                    if (parsed != null) {
                        hotTrackMemoryCache[meta.ratingKey] = parsed
                        result.add(parsed)
                    }
                }
            }
        }
        return result
    }

    /**
     * Evicts the least-recently-used entries until both [entryCount] <= [targetMaxEntries]
     * and [currentBytes] <= [targetMaxBytes].
     */
    fun trimToBudget(
        targetMaxEntries: Int = maxEntries,
        targetMaxBytes: Long = maxSizeBytes
    ) {
        synchronized(lock) {
            trimToBudgetLocked(targetMaxEntries, targetMaxBytes)
            saveJournalToDiskLocked()
        }
    }

    private fun trimToBudgetLocked(
        targetMaxEntries: Int,
        targetMaxBytes: Long
    ) {
        val safeMaxEntries = targetMaxEntries.coerceAtLeast(1)
        val safeMaxBytes = targetMaxBytes.coerceAtLeast(1L)
        val iterator = lruEntries.entries.iterator()
        while ((lruEntries.size > safeMaxEntries || currentBytes > safeMaxBytes) && iterator.hasNext()) {
            val eldest = iterator.next().value
            iterator.remove()
            entryLookupMap.remove(eldest.ratingKey)
            hotTrackMemoryCache.remove(eldest.ratingKey)
            currentBytes = (currentBytes - eldest.sizeBytes).coerceAtLeast(0L)
            try {
                File(cacheDir, eldest.fileName).delete()
            } catch (_: Exception) {}
        }
        trimHotMemoryWindowLocked()
    }

    private fun trimHotMemoryWindowLocked() {
        val effectiveHotCap = minOf(hotMemoryLimit, maxEntries).coerceAtLeast(16)
        if (hotTrackMemoryCache.size <= effectiveHotCap) return
        val iterator = lruEntries.values.iterator()
        while (hotTrackMemoryCache.size > effectiveHotCap && iterator.hasNext()) {
            val eldest = iterator.next()
            hotTrackMemoryCache.remove(eldest.ratingKey)
        }
    }

    fun clear() {
        synchronized(lock) {
            lruEntries.clear()
            entryLookupMap.clear()
            hotTrackMemoryCache.clear()
            currentBytes = 0L
            journalAppendCountSinceCompaction = 0
            cacheDir.listFiles()?.forEach { file ->
                try {
                    file.delete()
                } catch (_: Exception) {}
            }
        }
    }

    private fun recordAccessInJournalLocked(metadata: MetadataEntry) {
        journalAppendCountSinceCompaction++
        if (journalAppendCountSinceCompaction >= JOURNAL_COMPACT_THRESHOLD || !journalFile.exists()) {
            saveJournalToDiskLocked()
            return
        }
        try {
            FileOutputStream(journalFile, true).use { fos ->
                val sanitizedKey = metadata.ratingKey.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
                val line = "TOUCH\t${metadata.entryId}\t${metadata.lastAccessEpochMs}\t${metadata.fileName}\t$sanitizedKey\n"
                fos.write(line.toByteArray(Charsets.UTF_8))
            }
        } catch (_: Throwable) {
            saveJournalToDiskLocked()
        }
    }

    private fun loadJournalFromDiskLocked() {
        lruEntries.clear()
        entryLookupMap.clear()
        hotTrackMemoryCache.clear()
        currentBytes = 0L
        journalAppendCountSinceCompaction = 0

        cacheDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".tmp")) {
                try { file.delete() } catch (_: Exception) {}
            }
        }

        val loadedMap = LinkedHashMap<String, MetadataEntry>()
        if (journalFile.exists()) {
            try {
                val lines = journalFile.readLines(Charsets.UTF_8)
                for (line in lines) {
                    if (line.isBlank() || line.startsWith("#")) continue
                    val parts = line.split('\t')
                    if (parts.isEmpty()) continue
                    if (parts[0] == "TOUCH" && parts.size >= 5) {
                        val entryId = parts[1]
                        val lastAccess = parts[2].toLongOrNull() ?: 0L
                        val fileName = parts[3]
                        val ratingKey = parts[4]
                        val existing = loadedMap[entryId]
                        if (existing != null) {
                            existing.lastAccessEpochMs = maxOf(existing.lastAccessEpochMs, lastAccess)
                        } else {
                            val file = File(cacheDir, fileName)
                            if (file.exists() && file.length() > 0L) {
                                loadedMap[entryId] = MetadataEntry(
                                    entryId = entryId,
                                    ratingKey = ratingKey,
                                    fileName = fileName,
                                    sizeBytes = file.length(),
                                    lastAccessEpochMs = lastAccess
                                )
                            }
                        }
                    } else if (parts.size >= 4) {
                        val entryId = parts[0]
                        val lastAccess = parts[1].toLongOrNull() ?: 0L
                        val fileName = parts[2]
                        val ratingKey = parts[3]
                        val isFav = parts.getOrNull(4)?.toBooleanStrictOrNull() ?: false
                        if (entryId.isBlank() || ratingKey.isBlank() || fileName.isBlank()) continue
                        val file = File(cacheDir, fileName)
                        if (file.exists() && file.length() > 0L) {
                            loadedMap[entryId] = MetadataEntry(
                                entryId = entryId,
                                ratingKey = ratingKey,
                                fileName = fileName,
                                sizeBytes = file.length(),
                                lastAccessEpochMs = lastAccess,
                                isFavorite = isFav
                            )
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        val sortedEntries = loadedMap.values.sortedBy { it.lastAccessEpochMs }
        for (entry in sortedEntries) {
            lruEntries[entry.entryId] = entry
            entryLookupMap[entry.ratingKey] = entry
            currentBytes += entry.sizeBytes
            if (entry.lastAccessEpochMs > accessCounter) {
                accessCounter = entry.lastAccessEpochMs
            }
        }

        trimToBudgetLocked(maxEntries, maxSizeBytes)

        // Pre-warm the most recently used entries into hot memory for immediate 0ms startup lookups
        val warmCandidates = lruEntries.values.toList().asReversed().take(minOf(hotMemoryLimit, 250))
        for (meta in warmCandidates) {
            val file = File(cacheDir, meta.fileName)
            if (file.exists()) {
                val track = try { deserializeTrackFromBytes(file.readBytes()) } catch (_: Exception) { null }
                if (track != null) {
                    hotTrackMemoryCache[meta.ratingKey] = track
                }
            }
        }
    }

    private fun saveJournalToDiskLocked() {
        try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            journalAppendCountSinceCompaction = 0
            val sb = StringBuilder()
            sb.append("# ZuneTrackMetadataDiskLruCache v1\n")
            for (entry in lruEntries.values) {
                val sanitizedKey = entry.ratingKey.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
                sb.append(entry.entryId)
                    .append('\t')
                    .append(entry.lastAccessEpochMs)
                    .append('\t')
                    .append(entry.fileName)
                    .append('\t')
                    .append(sanitizedKey)
                    .append('\t')
                    .append(entry.isFavorite)
                    .append('\n')
            }

            val tempJournal = File(cacheDir, "$JOURNAL_FILE_NAME.tmp")
            tempJournal.writeText(sb.toString(), Charsets.UTF_8)
            if (journalFile.exists()) {
                journalFile.delete()
            }
            if (!tempJournal.renameTo(journalFile)) {
                tempJournal.copyTo(journalFile, overwrite = true)
                tempJournal.delete()
            }
        } catch (_: Throwable) {}
    }

    companion object {
        const val DIR_NAME = "zune_track_metadata_lru_v1"
        private const val JOURNAL_FILE_NAME = "metadata_lru_journal.txt"
        private const val JOURNAL_COMPACT_THRESHOLD = 48
        const val DEFAULT_MAX_ENTRIES = 5_000
        const val DEFAULT_MAX_SIZE_BYTES = 48L * 1024L * 1024L // 48 MB
        const val DEFAULT_HOT_MEMORY_LIMIT = 1_500

        @Volatile
        private var instance: TrackMetadataDiskLruCache? = null

        fun getInstance(context: Context): TrackMetadataDiskLruCache {
            return instance ?: synchronized(this) {
                instance ?: TrackMetadataDiskLruCache(
                    cacheDir = File(context.applicationContext.filesDir, DIR_NAME),
                    maxEntries = DEFAULT_MAX_ENTRIES,
                    maxSizeBytes = DEFAULT_MAX_SIZE_BYTES
                ).also { instance = it }
            }
        }

        internal fun normalizeTrackKey(rawKey: String): String = rawKey.trim()

        internal fun buildEntryId(ratingKey: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("track_meta:${ratingKey.trim().lowercase(Locale.ROOT)}".toByteArray(Charsets.UTF_8))
            return buildString(37) {
                append("meta_")
                for (i in 0 until 16) {
                    append(String.format("%02x", digest[i]))
                }
            }
        }

        private const val BINARY_MAGIC_HEADER = 0x5A544D31 // "ZTM1"

        internal fun serializeTrackToBytes(track: Track): ByteArray {
            val key = track.ratingKey.ifBlank { track.id }.trim()
            val baos = ByteArrayOutputStream(512)
            DataOutputStream(baos).use { out ->
                out.writeInt(BINARY_MAGIC_HEADER)
                out.writeUTF(track.id.ifBlank { key })
                out.writeUTF(key)
                out.writeUTF(track.parentRatingKey)
                out.writeUTF(track.title)
                out.writeUTF(track.artist)
                out.writeUTF(track.album)
                out.writeLong(track.durationMs)
                out.writeUTF(track.streamUrl)
                out.writeUTF(track.thumbUrl)
                out.writeUTF(track.artistThumbUrl)
                out.writeInt(track.year)
                out.writeUTF(track.genre)
                out.writeUTF(track.bitrate)
                out.writeUTF(track.format)
                out.writeInt(track.trackIndex)
                out.writeBoolean(track.isFavorite)
                out.writeUTF(track.lyrics)
                out.writeLong(track.addedAt)
                out.writeLong(track.lastViewedAt)
                out.writeInt(track.viewCount)
                out.writeInt(track.skipCount)
                out.writeLong(track.lastSkippedAt)
            }
            return baos.toByteArray()
        }

        internal fun deserializeTrackFromBytes(bytes: ByteArray): Track? {
            if (bytes.size < 8) return null
            return try {
                DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                    val magic = input.readInt()
                    if (magic != BINARY_MAGIC_HEADER) return null
                    val rawId = input.readUTF().trim()
                    val ratingKey = input.readUTF().trim()
                    val id = rawId.ifBlank { ratingKey }
                    if (id.isEmpty()) return null
                    val parentRatingKey = input.readUTF()
                    val title = input.readUTF()
                    val artist = input.readUTF()
                    val album = input.readUTF()
                    val durationMs = input.readLong()
                    val streamUrl = input.readUTF()
                    val thumbUrl = input.readUTF()
                    val artistThumbUrl = input.readUTF()
                    val year = input.readInt()
                    val genre = input.readUTF().ifBlank { "Music" }
                    val bitrate = input.readUTF().ifBlank { "Direct Play" }
                    val format = input.readUTF().ifBlank { "Direct Play" }
                    val trackIndex = input.readInt()
                    val isFavorite = input.readBoolean()
                    val lyrics = input.readUTF()
                    val addedAt = input.readLong()
                    val lastViewedAt = input.readLong()
                    val viewCount = input.readInt()
                    val skipCount = input.readInt()
                    val lastSkippedAt = input.readLong()
                    Track(
                        id = id,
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
                        lyrics = lyrics,
                        addedAt = addedAt,
                        lastViewedAt = lastViewedAt,
                        viewCount = viewCount,
                        skipCount = skipCount,
                        lastSkippedAt = lastSkippedAt
                    )
                }
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/**
 * Unified Library Cache Manager implementing a Least-Recently-Used (LRU) disk caching mechanism
 * for both album art ([ArtworkDiskLruCache]) and track metadata ([TrackMetadataDiskLruCache]).
 *
 * Designed to keep the application fast and responsive even when the local library index is very
 * large (10,000+ to 50,000+ tracks) by:
 * 1. Serving hot track metadata and album art thumbnails from O(1) lock-free memory indexes backed
 *    by persistent disk LRU files.
 * 2. Automatically promoting accessed tracks and album covers to the Most-Recently-Used (MRU)
 *    position and evicting Least-Recently-Used (LRU) disk payloads when byte or entry budgets are exceeded.
 * 3. Coordinating windowed loading and SQLite LRU pruning so UI threads never block on full-table scans.
 */
class LibraryCacheManager(
    val artworkDiskCache: ArtworkDiskLruCache,
    val trackMetadataDiskCache: TrackMetadataDiskLruCache
) {
    constructor(
        rootCacheDir: File,
        maxArtworkBytes: Long = ArtworkDiskLruCache.DEFAULT_MAX_SIZE_BYTES,
        maxMetadataEntries: Int = TrackMetadataDiskLruCache.DEFAULT_MAX_ENTRIES,
        maxMetadataBytes: Long = TrackMetadataDiskLruCache.DEFAULT_MAX_SIZE_BYTES,
        hotMetadataMemoryLimit: Int = TrackMetadataDiskLruCache.DEFAULT_HOT_MEMORY_LIMIT
    ) : this(
        artworkDiskCache = ArtworkDiskLruCache(
            cacheDir = File(rootCacheDir, ArtworkDiskLruCache.DIR_NAME),
            maxSizeBytes = maxArtworkBytes
        ),
        trackMetadataDiskCache = TrackMetadataDiskLruCache(
            cacheDir = File(rootCacheDir, TrackMetadataDiskLruCache.DIR_NAME),
            maxEntries = maxMetadataEntries,
            maxSizeBytes = maxMetadataBytes,
            hotMemoryLimit = hotMetadataMemoryLimit
        )
    )

    // =========================================================================
    // Album Art LRU Disk Caching
    // =========================================================================

    fun buildAlbumArtKey(artist: String, album: String): String {
        val cleanArtist = artist.trim().ifEmpty { "unknown_artist" }.lowercase(Locale.ROOT)
        val cleanAlbum = album.trim().ifEmpty { "unknown_album" }.lowercase(Locale.ROOT)
        return "album::$cleanArtist::$cleanAlbum"
    }

    fun buildArtistArtKey(artist: String): String {
        val cleanArtist = artist.trim().ifEmpty { "unknown_artist" }.lowercase(Locale.ROOT)
        return "artist::$cleanArtist"
    }

    fun buildTrackArtKey(track: Track): String {
        return if (track.album.isNotBlank() && !track.album.equals("Unknown Album", ignoreCase = true)) {
            buildAlbumArtKey(track.artist, track.album)
        } else {
            val key = track.ratingKey.ifBlank { track.id }.trim()
            "track::$key"
        }
    }

    /**
     * Stores album art bytes in the disk LRU cache under [logicalKey] and [stage], promoting
     * the entry to Most-Recently-Used and evicting the Least-Recently-Used artwork if over budget.
     */
    fun putAlbumArt(
        logicalKey: String,
        bytes: ByteArray,
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES,
        generateLowResIfFull: Boolean = true
    ): File? {
        return artworkDiskCache.put(
            logicalKey = logicalKey,
            stage = stage,
            bytes = bytes,
            generateLowResIfFull = generateLowResIfFull
        )
    }

    /**
     * Stores album art bytes keyed by [artist] and [album].
     */
    fun putAlbumArtForAlbum(
        artist: String,
        album: String,
        bytes: ByteArray,
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES,
        generateLowResIfFull: Boolean = true
    ): File? {
        return putAlbumArt(
            logicalKey = buildAlbumArtKey(artist, album),
            bytes = bytes,
            stage = stage,
            generateLowResIfFull = generateLowResIfFull
        )
    }

    /**
     * Retrieves cached album art [File] for [logicalKey] and [stage], promoting it to Most-Recently-Used.
     */
    fun getAlbumArtFile(
        logicalKey: String,
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES
    ): File? {
        return artworkDiskCache.getFile(logicalKey, stage)
    }

    /**
     * Retrieves cached album art bytes for [logicalKey] and [stage], promoting it to Most-Recently-Used.
     */
    fun getAlbumArtBytes(
        logicalKey: String,
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES
    ): ByteArray? {
        return artworkDiskCache.getBytes(logicalKey, stage)
    }

    /**
     * Retrieves cached album art bytes for [artist] and [album], promoting it to Most-Recently-Used.
     */
    fun getAlbumArtBytesForAlbum(
        artist: String,
        album: String,
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES
    ): ByteArray? {
        return artworkDiskCache.getBytes(buildAlbumArtKey(artist, album), stage)
    }

    /**
     * Zero-blocking UI-thread peek for cached album art [File] without disk I/O.
     */
    fun peekAlbumArtFileFast(
        logicalKey: String,
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES
    ): File? {
        return artworkDiskCache.peekFileFast(logicalKey, stage)
    }

    fun containsAlbumArt(
        logicalKey: String,
        stage: ArtworkResolutionStage = ArtworkResolutionStage.FULL_RES
    ): Boolean {
        return artworkDiskCache.contains(logicalKey, stage)
    }

    // =========================================================================
    // Track Metadata LRU Disk Caching
    // =========================================================================

    /**
     * Caches a single [Track]'s metadata to disk in LRU order and promotes it to Most-Recently-Used.
     */
    fun putTrackMetadata(track: Track): File? {
        return trackMetadataDiskCache.put(track)
    }

    /**
     * Batch-caches a collection of [Track] metadata entries into the disk LRU cache.
     * When [tracks] comes from a large library index, prioritizes recently played, favorited,
     * and recently added tracks up to the cache's entry budget so indexing stays fast.
     */
    fun putTrackMetadataBatch(
        tracks: List<Track>,
        maxBatchToPersist: Int = trackMetadataDiskCache.maxEntries
    ): Int {
        if (tracks.isEmpty()) return 0
        val prioritized = if (tracks.size > maxBatchToPersist) {
            selectPriorityWorkingSetForLargeIndex(tracks, maxBatchToPersist)
        } else {
            tracks
        }
        return trackMetadataDiskCache.putBatch(prioritized)
    }

    /**
     * Retrieves cached [Track] metadata for [ratingKey], promoting it to Most-Recently-Used.
     */
    fun getTrackMetadata(ratingKey: String): Track? {
        return trackMetadataDiskCache.get(ratingKey)
    }

    /**
     * Lock-free, zero-I/O hot-memory lookup for [ratingKey].
     */
    fun peekTrackMetadataFast(ratingKey: String): Track? {
        return trackMetadataDiskCache.peekFast(ratingKey)
    }

    /**
     * Promotes [ratingKey] to Most-Recently-Used in the track metadata disk LRU cache.
     */
    fun touchTrackMetadata(ratingKey: String): Boolean {
        return trackMetadataDiskCache.touch(ratingKey)
    }

    fun containsTrackMetadata(ratingKey: String): Boolean {
        return trackMetadataDiskCache.contains(ratingKey)
    }

    fun removeTrackMetadata(ratingKey: String): Boolean {
        return trackMetadataDiskCache.remove(ratingKey)
    }

    fun removeTrackMetadataBatch(
        ratingKeys: Collection<String>,
        urlOriginsToPurge: Set<String> = emptySet()
    ): Int {
        return trackMetadataDiskCache.removeBatch(ratingKeys, urlOriginsToPurge)
    }

    /**
     * Returns the Most-Recently-Used tracks from the disk LRU cache (ordered MRU -> LRU).
     */
    fun getMostRecentlyUsedTracks(limit: Int = 200): List<Track> {
        return trackMetadataDiskCache.getMostRecentlyUsedTracks(limit)
    }

    /**
     * Selects a responsive working-set window of tracks when the local library index is large,
     * prioritizing tracks in the disk LRU cache, favorites, recently played tracks, and higher play counts.
     */
    fun selectPriorityWorkingSetForLargeIndex(
        allTracks: List<Track>,
        windowSize: Int = TrackMetadataDiskLruCache.DEFAULT_MAX_ENTRIES
    ): List<Track> {
        if (allTracks.size <= windowSize) return allTracks
        return allTracks
            .sortedWith(
                compareByDescending<Track> { it.isFavorite }
                    .thenByDescending { it.lastViewedAt }
                    .thenByDescending { it.viewCount }
                    .thenByDescending { it.addedAt }
            )
            .take(windowSize)
            .asReversed() // Insert oldest-to-newest so the highest priority ends up as MRU
    }

    /**
     * Enforces LRU disk cache budgets across both album art and track metadata, and optionally
     * prunes the Room SQLite `cached_recently_played_metadata` table in LRU order.
     */
    suspend fun enforceLruBudgets(
        dao: PlexDao? = null,
        maxRoomCachedMetadataEntries: Int = DEFAULT_MAX_ROOM_METADATA_CACHE_ENTRIES
    ) {
        artworkDiskCache.trimToSize()
        trackMetadataDiskCache.trimToBudget()
        if (dao != null && maxRoomCachedMetadataEntries > 0) {
            dao.trimCachedRecentlyPlayedToLruLimit(maxRoomCachedMetadataEntries)
        }
    }

    fun getCacheStats(): LibraryCacheStats {
        return LibraryCacheStats(
            artworkSizeBytes = artworkDiskCache.sizeBytes(),
            artworkMaxSizeBytes = artworkDiskCache.maxSizeBytes,
            artworkEntryCount = artworkDiskCache.entryCount(),
            metadataSizeBytes = trackMetadataDiskCache.sizeBytes(),
            metadataMaxSizeBytes = trackMetadataDiskCache.maxSizeBytes,
            metadataEntryCount = trackMetadataDiskCache.entryCount(),
            metadataMaxEntries = trackMetadataDiskCache.maxEntries,
            hotMemoryTrackCount = trackMetadataDiskCache.hotMemoryCount()
        )
    }

    fun clearAll() {
        artworkDiskCache.clear()
        trackMetadataDiskCache.clear()
    }

    companion object {
        const val DEFAULT_MAX_ROOM_METADATA_CACHE_ENTRIES = 1_500

        @Volatile
        private var instance: LibraryCacheManager? = null

        fun getInstance(context: Context): LibraryCacheManager {
            return instance ?: synchronized(this) {
                instance ?: LibraryCacheManager(
                    artworkDiskCache = ArtworkDiskLruCache.getInstance(context),
                    trackMetadataDiskCache = TrackMetadataDiskLruCache.getInstance(context)
                ).also { instance = it }
            }
        }
    }
}
