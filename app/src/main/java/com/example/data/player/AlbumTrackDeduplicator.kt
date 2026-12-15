package com.example.data.player

import com.example.model.Track
import java.util.Locale
import kotlin.math.abs

/**
 * Comparable audio-quality rank used to select the single best-quality default file when
 * an album contains multiple copies/encodes of the same song.
 *
 * Ranking hierarchy (highest wins):
 * 1. Lossless tier: DSD (3) > FLAC/ALAC/WAV/AIFF/PCM (2) > Lossy MP3/AAC/OGG/OPUS (1) > Unknown (0)
 * 2. Bit depth (e.g. 32-bit > 24-bit > 16-bit)
 * 3. Sample rate in Hz (e.g. 192000 > 96000 > 88200 > 48000 > 44100)
 * 4. Bitrate in kbps (e.g. 1411 > 320 > 256 > 128)
 * 5. File size in bytes (larger file wins tie-breaks or when bitrate/format tags are absent)
 */
data class TrackQualityRank(
    val losslessTier: Int,
    val bitDepth: Int,
    val sampleRateHz: Int,
    val bitrateKbps: Int,
    val fileSizeBytes: Long
) : Comparable<TrackQualityRank> {
    override fun compareTo(other: TrackQualityRank): Int {
        if (losslessTier != other.losslessTier) return losslessTier.compareTo(other.losslessTier)
        if (bitDepth != other.bitDepth) return bitDepth.compareTo(other.bitDepth)
        if (sampleRateHz != other.sampleRateHz) return sampleRateHz.compareTo(other.sampleRateHz)
        if (bitrateKbps != other.bitrateKbps) return bitrateKbps.compareTo(other.bitrateKbps)
        return fileSizeBytes.compareTo(other.fileSizeBytes)
    }

    val isLossless: Boolean get() = losslessTier >= 2
}

/**
 * Represents a logical song within an album that may have 1 or more matching audio files
 * (same normalized title and same/near-same duration).
 *
 * [versions] is always sorted from highest audio quality (`defaultTrack`) to lowest.
 */
data class AlbumTrackVersionGroup(
    val groupKey: String,
    val defaultTrack: Track,
    val versions: List<Track>
) {
    val hasAlternates: Boolean get() = versions.size > 1
    val alternateCount: Int get() = (versions.size - 1).coerceAtLeast(0)
}

/**
 * Detects duplicate / multi-encode copies of the same song within an album, ranks them by
 * audio fidelity + file size, selects the single best-quality default track, and provides
 * rich human-readable difference descriptions for the expandable version explorer.
 */
object AlbumTrackDeduplicator {

    const val DEFAULT_DURATION_TOLERANCE_MS: Long = 3_000L

    private val LEADING_TRACK_NUMBER_REGEX = Regex("""^\d{1,3}\s*[\.\-\)]\s+""")
    private val ENCODING_TAG_BRACKET_REGEX = Regex(
        pattern = """[\(\[\{]\s*(?:flac|alac|wav|aiff|dsd|mp3|aac|m4a|ogg|opus|wma|lossless|hi[\-\s]?res|24[\-\s]?bit|16[\-\s]?bit|320\s*k(?:bps)?|256\s*k(?:bps)?|192\s*k(?:bps)?|128\s*k(?:bps)?|cd[\-\s]?rip|web[\-\s]?dl|copy|\d+)\s*[\)\]\}]""",
        option = RegexOption.IGNORE_CASE
    )
    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}]+""")
    private val BIT_DEPTH_REGEX = Regex("""\b(16|24|32)\s*[\-\s]?bit\b""", RegexOption.IGNORE_CASE)
    private val SAMPLE_RATE_KHZ_REGEX = Regex("""\b(\d{2,3}(?:\.\d)?)\s*khz\b""", RegexOption.IGNORE_CASE)
    private val BITRATE_KBPS_REGEX = Regex("""\b(\d{2,5})\s*(?:kbps|k\b)""", RegexOption.IGNORE_CASE)

    /**
     * Normalizes a track title for in-album duplicate comparison while keeping genuinely
     * different musical editions (Live, Acoustic, Remix, Instrumental, Demo, Extended, etc.)
     * distinct so they are never collapsed together.
     */
    fun normalizeTitleForDuplicateMatch(title: String): String {
        var cleaned = title.trim().lowercase(Locale.ROOT)
        if (cleaned.isBlank()) return ""
        cleaned = LEADING_TRACK_NUMBER_REGEX.replaceFirst(cleaned, "")
        // Strip pure file-encoding / copy tags like "(FLAC)", "[320kbps]", "(1)"
        cleaned = ENCODING_TAG_BRACKET_REGEX.replace(cleaned, " ")
        cleaned = NON_ALNUM_REGEX.replace(cleaned, " ").trim()
        return cleaned
    }

    /**
     * Computes a structured [TrackQualityRank] from a track's format, bitrate, filename, and byte size.
     */
    fun computeQualityRank(track: Track): TrackQualityRank {
        val combinedSpec = "${track.format} ${track.bitrate} ${extractFileName(track.filePath)}"
            .lowercase(Locale.ROOT)

        val losslessTier = when {
            combinedSpec.contains("dsd") || combinedSpec.contains(".dsf") || combinedSpec.contains(".dff") -> 3
            combinedSpec.contains("flac") ||
                combinedSpec.contains("alac") ||
                combinedSpec.contains("wav") ||
                combinedSpec.contains("aiff") ||
                combinedSpec.contains("pcm") ||
                combinedSpec.contains("ape") ||
                combinedSpec.contains("wavpack") ||
                combinedSpec.contains("lossless") -> 2
            combinedSpec.contains("mp3") ||
                combinedSpec.contains("aac") ||
                combinedSpec.contains("m4a") ||
                combinedSpec.contains("ogg") ||
                combinedSpec.contains("opus") ||
                combinedSpec.contains("vorbis") ||
                combinedSpec.contains("wma") ||
                combinedSpec.contains("mp4") -> 1
            else -> 0
        }

        val bitDepth = BIT_DEPTH_REGEX.find(combinedSpec)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: if (losslessTier == 2) 16 else 0

        val sampleRateHz = SAMPLE_RATE_KHZ_REGEX.find(combinedSpec)?.groupValues?.getOrNull(1)
            ?.toDoubleOrNull()
            ?.let { (it * 1000.0).toInt() }
            ?: 0

        val bitrateKbps = BITRATE_KBPS_REGEX.find(combinedSpec)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: Regex("""\b(\d{2,5})\b""").find(track.bitrate)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: 0

        return TrackQualityRank(
            losslessTier = losslessTier,
            bitDepth = bitDepth,
            sampleRateHz = sampleRateHz,
            bitrateKbps = bitrateKbps,
            fileSizeBytes = track.fileSizeBytes.coerceAtLeast(0L)
        )
    }

    /**
     * Groups tracks within an album into logical song groups whenever two or more tracks
     * share the same normalized title AND have the same/near-same duration (within [durationToleranceMs]).
     *
     * Each group's [AlbumTrackVersionGroup.defaultTrack] is the highest-quality file.
     * Returned groups preserve the natural album track order.
     */
    fun groupAlbumTracks(
        albumTracks: List<Track>,
        durationToleranceMs: Long = DEFAULT_DURATION_TOLERANCE_MS
    ): List<AlbumTrackVersionGroup> {
        if (albumTracks.isEmpty()) return emptyList()

        data class MutableCluster(
            val normalizedTitle: String,
            val firstOrderIndex: Int,
            val minTrackIndex: Int,
            val anchorDurationMs: Long,
            val members: MutableList<Track>
        )

        val clustersByTitle = LinkedHashMap<String, MutableList<MutableCluster>>()
        val allClusters = ArrayList<MutableCluster>(albumTracks.size)

        albumTracks.forEachIndexed { orderIdx, track ->
            val normTitle = normalizeTitleForDuplicateMatch(track.title)
            val key = normTitle.ifBlank { "__raw_${track.ratingKey.ifBlank { track.id }}_$orderIdx" }
            val candidates = clustersByTitle.getOrPut(key) { mutableListOf() }

            val matchingCluster = candidates.firstOrNull { cluster ->
                durationsMatch(cluster.anchorDurationMs, track.durationMs, durationToleranceMs)
            }
            if (matchingCluster != null) {
                matchingCluster.members.add(track)
            } else {
                val created = MutableCluster(
                    normalizedTitle = key,
                    firstOrderIndex = orderIdx,
                    minTrackIndex = if (track.trackIndex > 0) track.trackIndex else Int.MAX_VALUE,
                    anchorDurationMs = track.durationMs,
                    members = mutableListOf(track)
                )
                candidates.add(created)
                allClusters.add(created)
            }
        }

        return allClusters
            .sortedWith(compareBy<MutableCluster> { it.firstOrderIndex })
            .mapIndexed { idx, cluster ->
                val sortedVersions = cluster.members.sortedWith(
                    compareByDescending<Track> { computeQualityRank(it) }
                        .thenByDescending { it.fileSizeBytes }
                        .thenBy { it.trackIndex }
                        .thenBy { it.ratingKey.ifBlank { it.id } }
                )
                val defaultTrack = sortedVersions.first()
                AlbumTrackVersionGroup(
                    groupKey = "${cluster.normalizedTitle}_${defaultTrack.durationMs / 1000L}_$idx",
                    defaultTrack = defaultTrack,
                    versions = sortedVersions
                )
            }
    }

    /**
     * Filters any track list (single album, artist catalog, playlist candidate pool, or full library)
     * so that whenever multiple tracks belong to the **same album** with the same normalized title
     * and near-same duration, ONLY the single best-quality default track is kept — preserving
     * the original ordering of surviving tracks.
     */
    fun selectDefaultBestQualityTracks(
        tracks: List<Track>,
        durationToleranceMs: Long = DEFAULT_DURATION_TOLERANCE_MS
    ): List<Track> {
        if (tracks.size <= 1) return tracks

        data class Bucket(
            val anchorDurationMs: Long,
            var bestTrack: Track,
            var bestRank: TrackQualityRank
        )

        val bucketsByKey = HashMap<String, MutableList<Bucket>>(tracks.size)
        val orderedBuckets = ArrayList<Bucket>(tracks.size)

        for (track in tracks) {
            val albumScope = resolveAlbumScopeKey(track)
            val normTitle = normalizeTitleForDuplicateMatch(track.title)
            if (albumScope.isBlank() || normTitle.isBlank()) {
                val rank = computeQualityRank(track)
                orderedBuckets.add(Bucket(track.durationMs, track, rank))
                continue
            }
            val compositeKey = "$albumScope||$normTitle"
            val buckets = bucketsByKey.getOrPut(compositeKey) { mutableListOf() }
            val existing = buckets.firstOrNull {
                durationsMatch(it.anchorDurationMs, track.durationMs, durationToleranceMs)
            }
            val rank = computeQualityRank(track)
            if (existing != null) {
                if (rank > existing.bestRank) {
                    existing.bestTrack = track
                    existing.bestRank = rank
                }
            } else {
                val created = Bucket(track.durationMs, track, rank)
                buckets.add(created)
                orderedBuckets.add(created)
            }
        }

        return orderedBuckets.map { it.bestTrack }
    }

    /**
     * Resolves the best-quality default representative for [track] within [catalog] (when the user
     * adds a track to a playlist or plays from a deduplicated album context).
     */
    fun resolveBestDefaultRepresentative(
        track: Track,
        catalog: List<Track>,
        durationToleranceMs: Long = DEFAULT_DURATION_TOLERANCE_MS
    ): Track {
        if (catalog.isEmpty()) return track
        val albumScope = resolveAlbumScopeKey(track)
        val normTitle = normalizeTitleForDuplicateMatch(track.title)
        if (albumScope.isBlank() || normTitle.isBlank()) return track

        val matchingSiblings = catalog.filter { candidate ->
            resolveAlbumScopeKey(candidate) == albumScope &&
                normalizeTitleForDuplicateMatch(candidate.title) == normTitle &&
                durationsMatch(track.durationMs, candidate.durationMs, durationToleranceMs)
        }
        if (matchingSiblings.size <= 1) return matchingSiblings.firstOrNull() ?: track
        return matchingSiblings.maxWithOrNull(
            compareBy<Track> { computeQualityRank(it) }
                .thenBy { it.fileSizeBytes }
        ) ?: track
    }

    /**
     * Builds a concise, informative comparison summary explaining how [version] differs from
     * [defaultTrack] so the user can inspect and pick the exact file they want.
     */
    fun describeVersionDifference(version: Track, defaultTrack: Track): String {
        val vKey = version.ratingKey.ifBlank { version.id }
        val dKey = defaultTrack.ratingKey.ifBlank { defaultTrack.id }
        val vRank = computeQualityRank(version)
        val dRank = computeQualityRank(defaultTrack)

        if (vKey == dKey) {
            return buildString {
                append("Best quality default")
                val spec = buildCompactSpecLabel(version)
                if (spec.isNotBlank()) append(" • ").append(spec)
            }
        }

        val diffs = mutableListOf<String>()
        if (dRank.isLossless && !vRank.isLossless) {
            diffs.add("Lossy copy vs lossless default")
        } else if (vRank.losslessTier < dRank.losslessTier) {
            diffs.add("Lower audio tier")
        } else if (vRank.bitDepth > 0 && dRank.bitDepth > 0 && vRank.bitDepth != dRank.bitDepth) {
            diffs.add("${vRank.bitDepth}-bit vs ${dRank.bitDepth}-bit")
        } else if (vRank.sampleRateHz > 0 && dRank.sampleRateHz > 0 && vRank.sampleRateHz != dRank.sampleRateHz) {
            val vKhz = formatKhz(vRank.sampleRateHz)
            val dKhz = formatKhz(dRank.sampleRateHz)
            diffs.add("$vKhz vs $dKhz")
        } else if (vRank.bitrateKbps > 0 && dRank.bitrateKbps > 0 && vRank.bitrateKbps != dRank.bitrateKbps) {
            diffs.add("${vRank.bitrateKbps} kbps vs ${dRank.bitrateKbps} kbps")
        }

        if (version.fileSizeBytes > 0L && defaultTrack.fileSizeBytes > 0L) {
            val delta = version.fileSizeBytes - defaultTrack.fileSizeBytes
            if (abs(delta) >= 100_000L) {
                val sign = if (delta < 0) "−" else "+"
                diffs.add("$sign${formatFileSize(abs(delta))} vs default")
            }
        }

        val durationDeltaMs = version.durationMs - defaultTrack.durationMs
        if (abs(durationDeltaMs) >= 500L) {
            val sign = if (durationDeltaMs > 0) "+" else "−"
            val secs = String.format(Locale.US, "%.1fs", abs(durationDeltaMs) / 1000.0)
            diffs.add("Duration $sign$secs")
        }

        if (diffs.isEmpty()) {
            val vFile = extractFileName(version.filePath)
            val dFile = extractFileName(defaultTrack.filePath)
            if (vFile.isNotBlank() && dFile.isNotBlank() && !vFile.equals(dFile, ignoreCase = true)) {
                diffs.add("Different file copy")
            } else {
                diffs.add("Same quality specs & size")
            }
        }

        return diffs.joinToString(" • ")
    }

    fun buildCompactSpecLabel(track: Track): String {
        val parts = mutableListOf<String>()
        val cleanFormat = track.format.trim()
        val cleanBitrate = track.bitrate.trim()
        if (cleanFormat.isNotBlank() && !cleanFormat.equals("Direct Play", ignoreCase = true)) {
            parts.add(cleanFormat)
        }
        if (cleanBitrate.isNotBlank() &&
            !cleanBitrate.equals("Direct Play", ignoreCase = true) &&
            !cleanFormat.contains(cleanBitrate, ignoreCase = true)
        ) {
            parts.add(cleanBitrate)
        }
        if (track.fileSizeBytes > 0L) {
            parts.add(formatFileSize(track.fileSizeBytes))
        }
        return parts.joinToString(" • ")
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun extractFileName(filePath: String): String {
        if (filePath.isBlank()) return ""
        val normalized = filePath.replace('\\', '/').trim()
        return normalized.substringAfterLast('/').trim()
    }

    private fun formatKhz(sampleRateHz: Int): String {
        val khz = sampleRateHz / 1000.0
        return if (khz % 1.0 == 0.0) {
            "${khz.toInt()} kHz"
        } else {
            String.format(Locale.US, "%.1f kHz", khz)
        }
    }

    private fun resolveAlbumScopeKey(track: Track): String {
        val parent = track.parentRatingKey.trim()
        if (parent.isNotBlank()) return "p:$parent"
        val album = track.album.trim().lowercase(Locale.ROOT)
        if (album.isBlank() || album == "unknown album") return ""
        val artist = track.artist.trim().lowercase(Locale.ROOT)
        return "a:$album|$artist"
    }

    private fun durationsMatch(aMs: Long, bMs: Long, toleranceMs: Long): Boolean {
        if (aMs <= 0L || bMs <= 0L) return aMs == bMs
        return abs(aMs - bMs) <= toleranceMs
    }
}
