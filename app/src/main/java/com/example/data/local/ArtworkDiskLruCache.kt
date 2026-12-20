package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolution stages for the multi-stage artwork loading pipeline:
 * - [LOW_RES]: Fast, compact thumbnail (~96x96) displayed immediately as a progressive placeholder.
 * - [FULL_RES]: High-resolution cover/portrait (~600x600+) displayed once fetched or loaded from disk.
 */
enum class ArtworkResolutionStage(val suffix: String) {
    LOW_RES("low"),
    FULL_RES("full");

    companion object {
        fun fromSuffix(value: String): ArtworkResolutionStage {
            return if (value.equals("low", ignoreCase = true)) LOW_RES else FULL_RES
        }
    }
}

/**
 * Persistent disk-based Least-Recently-Used (LRU) image cache stored in [Context.getFilesDir]
 * (`filesDir/zune_persistent_artwork_lru_v1`) so album, artist, and song metadata artwork
 * survives app restarts, process recreation, and offline sessions.
 *
 * Features:
 * - Access-ordered [LinkedHashMap] backed by a persistent journal (`lru_journal.txt`).
 * - Lock-free [fastFileIndex] for zero-blocking main-thread lookups in Compose.
 * - Dual-stage storage per logical metadata key or URL key ([ArtworkResolutionStage.LOW_RES] and
 *   [ArtworkResolutionStage.FULL_RES]).
 * - Automatic downsampling of full-resolution images into 96x96 low-resolution thumbnails when
 *   full-res bytes are stored.
 * - Automatic byte-budget enforcement (`trimToSize`) that evicts the least-recently-used files
 *   from disk when the cache exceeds [maxSizeBytes].
 */
class ArtworkDiskLruCache(
    val cacheDir: File,
    val maxSizeBytes: Long = DEFAULT_MAX_SIZE_BYTES
) {
    data class EntryMetadata(
        val entryId: String,
        val logicalKey: String,
        val stage: ArtworkResolutionStage,
        val fileName: String,
        val sizeBytes: Long,
        var lastAccessEpochMs: Long
    )

    private val lock = Any()
    private val lruEntries = LinkedHashMap<String, EntryMetadata>(128, 0.75f, true)
    private val entryLookupMap = ConcurrentHashMap<String, EntryMetadata>(128)
    private val fastFileIndex = ConcurrentHashMap<String, File>(128)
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
     * Stores image [bytes] in the persistent disk LRU cache under [logicalKey] and [stage].
     * When [stage] is [ArtworkResolutionStage.FULL_RES] and [generateLowResIfFull] is true,
     * also generates and caches a compact [ArtworkResolutionStage.LOW_RES] thumbnail if missing.
     */
    fun put(
        logicalKey: String,
        stage: ArtworkResolutionStage,
        bytes: ByteArray,
        generateLowResIfFull: Boolean = true
    ): File? {
        val cleanKey = logicalKey.trim()
        if (cleanKey.isEmpty() || bytes.isEmpty()) return null
        if (bytes.size.toLong() > maxSizeBytes) return null

        val savedFile = synchronized(lock) {
            putInternalLocked(cleanKey, stage, bytes)
        }

        if (stage == ArtworkResolutionStage.FULL_RES && generateLowResIfFull) {
            val lowId = buildEntryId(cleanKey, ArtworkResolutionStage.LOW_RES)
            val hasLowRes = fastFileIndex.containsKey(lowId)
            if (!hasLowRes) {
                val lowResBytes = createLowResThumbnailBytes(bytes)
                if (lowResBytes != null && lowResBytes.isNotEmpty()) {
                    synchronized(lock) {
                        putInternalLocked(cleanKey, ArtworkResolutionStage.LOW_RES, lowResBytes)
                    }
                }
            }
        }

        return savedFile
    }

    private fun putInternalLocked(
        cleanKey: String,
        stage: ArtworkResolutionStage,
        bytes: ByteArray
    ): File? {
        return try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val entryId = buildEntryId(cleanKey, stage)
            val fileName = "$entryId.img"
            val targetFile = File(cacheDir, fileName)
            val tempFile = File(cacheDir, "$fileName.tmp")

            tempFile.writeBytes(bytes)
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
            val metadata = EntryMetadata(
                entryId = entryId,
                logicalKey = cleanKey,
                stage = stage,
                fileName = fileName,
                sizeBytes = fileLength,
                lastAccessEpochMs = nextAccessTimestampLocked()
            )
            lruEntries[entryId] = metadata
            entryLookupMap[entryId] = metadata
            fastFileIndex[entryId] = targetFile
            currentBytes += fileLength

            trimToSizeLocked(maxSizeBytes)
            saveJournalToDiskLocked()
            targetFile
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Lock-free, zero-disk-I/O lookup for UI-thread composition checks (`ZuneArtworkImage`).
     * Reads directly from [fastFileIndex] in memory without acquiring [lock] or invoking
     * `File.exists()` / `File.length()` syscalls on the main thread.
     */
    fun peekFileFast(logicalKey: String, stage: ArtworkResolutionStage): File? {
        val cleanKey = logicalKey.trim()
        if (cleanKey.isEmpty()) return null
        val entryId = buildEntryId(cleanKey, stage)
        return fastFileIndex[entryId]
    }

    /**
     * Retrieves the cached image [File] for [logicalKey] and [stage], promoting the entry
     * to the Most-Recently-Used position in the LRU order.
     */
    fun getFile(logicalKey: String, stage: ArtworkResolutionStage): File? {
        val cleanKey = logicalKey.trim()
        if (cleanKey.isEmpty()) return null
        synchronized(lock) {
            val entryId = buildEntryId(cleanKey, stage)
            val metadata = lruEntries[entryId] ?: return null
            val file = File(cacheDir, metadata.fileName)
            if (!file.exists() || file.length() <= 0L) {
                lruEntries.remove(entryId)
                entryLookupMap.remove(entryId)
                fastFileIndex.remove(entryId)
                currentBytes = (currentBytes - metadata.sizeBytes).coerceAtLeast(0L)
                return null
            }
            fastFileIndex[entryId] = file
            metadata.lastAccessEpochMs = nextAccessTimestampLocked()
            recordAccessInJournalLocked(metadata)
            return file
        }
    }

    /**
     * Retrieves the cached image bytes for [logicalKey] and [stage], promoting the entry
     * to the Most-Recently-Used position in the LRU order.
     */
    fun getBytes(logicalKey: String, stage: ArtworkResolutionStage): ByteArray? {
        val file = getFile(logicalKey, stage) ?: return null
        return try {
            file.readBytes().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Checks in O(1) time whether a valid cached file exists on disk without mutating the LRU order.
     */
    fun contains(logicalKey: String, stage: ArtworkResolutionStage): Boolean {
        val cleanKey = logicalKey.trim()
        if (cleanKey.isEmpty()) return false
        val entryId = buildEntryId(cleanKey, stage)
        val metadata = entryLookupMap[entryId] ?: return false
        val file = fastFileIndex[entryId] ?: File(cacheDir, metadata.fileName)
        return file.exists() && file.length() > 0L
    }

    /**
     * Returns total bytes currently stored in the disk LRU cache.
     */
    fun sizeBytes(): Long = synchronized(lock) { currentBytes }

    /**
     * Returns the number of cached image files currently tracked in the disk LRU cache.
     */
    fun entryCount(): Int = synchronized(lock) { lruEntries.size }

    /**
     * Returns a snapshot of `(logicalKey, stage)` pairs ordered from Least-Recently-Used (oldest)
     * to Most-Recently-Used (newest).
     */
    fun snapshotLruKeys(): List<Pair<String, ArtworkResolutionStage>> {
        synchronized(lock) {
            return lruEntries.values.map { it.logicalKey to it.stage }
        }
    }

    /**
     * Evicts the least-recently-used entries until [currentBytes] is at or below [targetMaxBytes].
     */
    fun trimToSize(targetMaxBytes: Long = maxSizeBytes) {
        synchronized(lock) {
            trimToSizeLocked(targetMaxBytes)
            saveJournalToDiskLocked()
        }
    }

    private fun trimToSizeLocked(targetMaxBytes: Long) {
        val iterator = lruEntries.entries.iterator()
        while (currentBytes > targetMaxBytes && iterator.hasNext()) {
            val eldest = iterator.next().value
            iterator.remove()
            entryLookupMap.remove(eldest.entryId)
            fastFileIndex.remove(eldest.entryId)
            currentBytes = (currentBytes - eldest.sizeBytes).coerceAtLeast(0L)
            try {
                File(cacheDir, eldest.fileName).delete()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Removes all cached image entries whose logical key matches [predicate] and compacts
     * the journal once if any entries were deleted.
     */
    fun removeEntriesMatching(predicate: (logicalKey: String) -> Boolean): Int {
        synchronized(lock) {
            var removedCount = 0
            val iterator = lruEntries.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                if (predicate(entry.logicalKey)) {
                    iterator.remove()
                    entryLookupMap.remove(entry.entryId)
                    fastFileIndex.remove(entry.entryId)
                    currentBytes = (currentBytes - entry.sizeBytes).coerceAtLeast(0L)
                    try {
                        File(cacheDir, entry.fileName).delete()
                    } catch (_: Exception) {
                    }
                    removedCount++
                }
            }
            if (removedCount > 0) {
                saveJournalToDiskLocked()
            }
            return removedCount
        }
    }

    /**
     * Clears all cached image files and resets the persistent journal.
     */
    fun clear() {
        synchronized(lock) {
            lruEntries.clear()
            entryLookupMap.clear()
            fastFileIndex.clear()
            currentBytes = 0L
            journalAppendCountSinceCompaction = 0
            cacheDir.listFiles()?.forEach { file ->
                try {
                    file.delete()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun recordAccessInJournalLocked(metadata: EntryMetadata) {
        journalAppendCountSinceCompaction++
        if (journalAppendCountSinceCompaction >= JOURNAL_COMPACT_THRESHOLD || !journalFile.exists()) {
            saveJournalToDiskLocked()
            return
        }
        try {
            java.io.FileOutputStream(journalFile, true).use { fos ->
                val sanitizedKey = metadata.logicalKey.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
                val line = "${metadata.entryId}\t${metadata.stage.suffix}\t${metadata.lastAccessEpochMs}\t${metadata.fileName}\t$sanitizedKey\n"
                fos.write(line.toByteArray(Charsets.UTF_8))
            }
        } catch (_: Throwable) {
            saveJournalToDiskLocked()
        }
    }

    private fun loadJournalFromDiskLocked() {
        lruEntries.clear()
        entryLookupMap.clear()
        fastFileIndex.clear()
        currentBytes = 0L
        journalAppendCountSinceCompaction = 0

        // Clean up any leftover temporary write files
        cacheDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".tmp")) {
                try {
                    file.delete()
                } catch (_: Exception) {
                }
            }
        }

        val loadedEntries = mutableListOf<EntryMetadata>()
        if (journalFile.exists()) {
            try {
                val lines = journalFile.readLines(Charsets.UTF_8)
                for (line in lines) {
                    if (line.isBlank() || line.startsWith("#")) continue
                    val parts = line.split('\t', limit = 5)
                    if (parts.size < 5) continue
                    val entryId = parts[0]
                    val stage = ArtworkResolutionStage.fromSuffix(parts[1])
                    val lastAccess = parts[2].toLongOrNull() ?: 0L
                    val fileName = parts[3]
                    val logicalKey = parts[4]
                    if (entryId.isBlank() || logicalKey.isBlank() || fileName.isBlank()) continue
                    val file = File(cacheDir, fileName)
                    if (file.exists() && file.length() > 0L) {
                        loadedEntries.add(
                            EntryMetadata(
                                entryId = entryId,
                                logicalKey = logicalKey,
                                stage = stage,
                                fileName = fileName,
                                sizeBytes = file.length(),
                                lastAccessEpochMs = lastAccess
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }

        // Deduplicate by entryId keeping the highest lastAccessEpochMs, then insert in ascending order
        val deduplicatedById = LinkedHashMap<String, EntryMetadata>()
        for (entry in loadedEntries) {
            val prev = deduplicatedById[entry.entryId]
            if (prev == null || entry.lastAccessEpochMs >= prev.lastAccessEpochMs) {
                deduplicatedById[entry.entryId] = entry
            }
        }
        val sortedEntries = deduplicatedById.values.sortedBy { it.lastAccessEpochMs }
        for (entry in sortedEntries) {
            lruEntries[entry.entryId] = entry
            entryLookupMap[entry.entryId] = entry
            fastFileIndex[entry.entryId] = File(cacheDir, entry.fileName)
            currentBytes += entry.sizeBytes
            if (entry.lastAccessEpochMs > accessCounter) {
                accessCounter = entry.lastAccessEpochMs
            }
        }

        trimToSizeLocked(maxSizeBytes)
    }

    private fun saveJournalToDiskLocked() {
        try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            journalAppendCountSinceCompaction = 0
            val sb = StringBuilder()
            sb.append("# ZuneArtworkDiskLruCache v1\n")
            for (entry in lruEntries.values) {
                val sanitizedKey = entry.logicalKey.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
                sb.append(entry.entryId)
                    .append('\t')
                    .append(entry.stage.suffix)
                    .append('\t')
                    .append(entry.lastAccessEpochMs)
                    .append('\t')
                    .append(entry.fileName)
                    .append('\t')
                    .append(sanitizedKey)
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
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val DIR_NAME = "zune_persistent_artwork_lru_v1"
        private const val JOURNAL_FILE_NAME = "lru_journal.txt"
        private const val JOURNAL_COMPACT_THRESHOLD = 48
        const val DEFAULT_MAX_SIZE_BYTES = 128L * 1024L * 1024L // 128 MB

        @Volatile
        private var instance: ArtworkDiskLruCache? = null

        fun getInstance(context: Context): ArtworkDiskLruCache {
            return instance ?: synchronized(this) {
                instance ?: ArtworkDiskLruCache(
                    cacheDir = File(context.applicationContext.filesDir, DIR_NAME),
                    maxSizeBytes = DEFAULT_MAX_SIZE_BYTES
                ).also { instance = it }
            }
        }

        internal fun buildEntryId(logicalKey: String, stage: ArtworkResolutionStage): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("${stage.suffix}:${logicalKey.trim().lowercase()}".toByteArray(Charsets.UTF_8))
            val hex = buildString(32) {
                for (i in 0 until 16) {
                    append(String.format("%02x", digest[i]))
                }
            }
            return "${hex}_${stage.suffix}"
        }

        /**
         * Downsamples full-resolution image bytes into a compact (~96x96) low-resolution JPEG
         * thumbnail for immediate Stage 1 placeholder display. Falls back to the original bytes
         * when already compact (<= 24 KB) or when running in headless JVM unit tests.
         */
        internal fun createLowResThumbnailBytes(fullResBytes: ByteArray): ByteArray? {
            if (fullResBytes.isEmpty() || fullResBytes.size > 24 * 1024 * 1024) return null
            var decoded: Bitmap? = null
            var scaled: Bitmap? = null
            return try {
                val boundsOptions = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeByteArray(fullResBytes, 0, fullResBytes.size, boundsOptions)
                val width = boundsOptions.outWidth
                val height = boundsOptions.outHeight
                if (width <= 0 || height <= 0 || width > 16384 || height > 16384) {
                    return if (fullResBytes.size <= 32 * 1024) fullResBytes else null
                }

                var sampleSize = 1
                val targetDim = 96
                while ((width / sampleSize) > targetDim * 2 && (height / sampleSize) > targetDim * 2) {
                    sampleSize *= 2
                }

                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                decoded = BitmapFactory.decodeByteArray(fullResBytes, 0, fullResBytes.size, decodeOptions)
                    ?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
                    ?: return if (fullResBytes.size <= 32 * 1024) fullResBytes else null

                scaled = if (decoded.width > targetDim || decoded.height > targetDim) {
                    Bitmap.createScaledBitmap(decoded, targetDim, targetDim, true)
                } else {
                    decoded
                }
                if (scaled.isRecycled) return null

                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 65, out)
                out.toByteArray().takeIf { it.isNotEmpty() }
            } catch (_: Throwable) {
                if (fullResBytes.size <= 32 * 1024) fullResBytes else null
            } finally {
                if (scaled != null && scaled !== decoded && !scaled.isRecycled) {
                    runCatching { scaled.recycle() }
                }
                if (decoded != null && !decoded.isRecycled) {
                    runCatching { decoded.recycle() }
                }
            }
        }
    }
}
