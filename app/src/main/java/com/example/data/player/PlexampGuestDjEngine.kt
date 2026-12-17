package com.example.data.player

import com.example.data.remote.PlexApiClient
import com.example.model.DjMode
import com.example.model.Track
import java.util.Locale

/**
 * Server-backed data source for Plexamp Guest DJ operations.
 * Backed in production by [PlexApiSonicDataSource] calling Plex Media Server Sonic Analysis APIs
 * (`/nearest`, `/computePath`, artist & era endpoints), and easily mockable in unit tests.
 */
interface PlexSonicDataSource {
    suspend fun fetchNearestTracks(
        ratingKey: String,
        limit: Int = 25,
        maxDistance: Float? = null
    ): List<Track>

    suspend fun fetchSonicPath(
        startRatingKey: String,
        endRatingKey: String,
        maxBridgeTracks: Int = 2
    ): List<Track>

    suspend fun fetchArtistTracks(
        artistName: String,
        limit: Int = 40
    ): List<Track>

    suspend fun fetchEraTracks(
        targetYear: Int,
        spanYears: Int = 5,
        limit: Int = 40
    ): List<Track>
}

/**
 * Production implementation of [PlexSonicDataSource] backed by [PlexApiClient].
 */
class PlexApiSonicDataSource(
    private val plexApiClient: PlexApiClient,
    private val serverUrl: String,
    private val token: String,
    private val sectionId: String
) : PlexSonicDataSource {

    override suspend fun fetchNearestTracks(
        ratingKey: String,
        limit: Int,
        maxDistance: Float?
    ): List<Track> {
        return plexApiClient.fetchSonicallySimilarTracks(
            serverUrl = serverUrl,
            token = token,
            ratingKey = ratingKey,
            limit = limit,
            maxDistance = maxDistance
        )
    }

    override suspend fun fetchSonicPath(
        startRatingKey: String,
        endRatingKey: String,
        maxBridgeTracks: Int
    ): List<Track> {
        return plexApiClient.fetchSonicPath(
            serverUrl = serverUrl,
            token = token,
            sectionId = sectionId,
            startRatingKey = startRatingKey,
            endRatingKey = endRatingKey,
            maxBridgeTracks = maxBridgeTracks
        )
    }

    override suspend fun fetchArtistTracks(
        artistName: String,
        limit: Int
    ): List<Track> {
        return plexApiClient.fetchArtistTracksFromServer(
            serverUrl = serverUrl,
            token = token,
            sectionId = sectionId,
            artistName = artistName,
            limit = limit
        )
    }

    override suspend fun fetchEraTracks(
        targetYear: Int,
        spanYears: Int,
        limit: Int
    ): List<Track> {
        return plexApiClient.fetchEraTracksFromServer(
            serverUrl = serverUrl,
            token = token,
            sectionId = sectionId,
            targetYear = targetYear,
            spanYears = spanYears,
            limit = limit
        )
    }
}

/**
 * Result of a Plexamp Guest DJ queue build or refill.
 */
data class PlexampGuestDjResult(
    val tracks: List<Track>,
    val summary: String,
    val injectedCount: Int,
    val canAutoRefill: Boolean
)

/**
 * Official Plexamp Guest DJ Engine powered exclusively by Plex Media Server's Sonic Analysis APIs.
 *
 * Strictly gated behind [sonicAnalysisEnabled]: when Sonic Analysis is not enabled on the server,
 * this engine refuses to run and returns `null` rather than falling back to local heuristic mixing.
 */
object PlexampGuestDjEngine {

    private const val DEFAULT_TARGET_QUEUE_SIZE = 32
    private const val MAX_SEEDS_PER_BATCH = 10

    private fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }.trim()

    private fun normalizedArtist(artist: String): String =
        artist.trim().lowercase(Locale.US)

    private fun normalizedAlbum(album: String): String =
        album.trim().lowercase(Locale.US)

    /**
     * Builds an initial Plexamp Guest DJ queue anchored at [anchorTrack] (preserving any user-queued
     * [upcomingTracks] where appropriate for interleaving DJs like Stretch, Gemini, Twofer, and Doppelgänger).
     *
     * Returns `null` if [sonicAnalysisEnabled] is false or [mode] is [DjMode.OFF].
     */
    suspend fun buildQueue(
        mode: DjMode,
        anchorTrack: Track,
        upcomingTracks: List<Track>,
        dataSource: PlexSonicDataSource,
        sonicAnalysisEnabled: Boolean,
        targetQueueSize: Int = DEFAULT_TARGET_QUEUE_SIZE,
        alreadyUsedKeys: Set<String> = emptySet()
    ): PlexampGuestDjResult? {
        if (!sonicAnalysisEnabled || mode == DjMode.OFF) return null

        val anchorKey = trackKey(anchorTrack)
        if (anchorKey.isBlank()) return null

        val usedKeys = LinkedHashSet<String>().apply {
            addAll(alreadyUsedKeys)
            add(anchorKey)
        }
        val cleanUpcoming = upcomingTracks.filter {
            val k = trackKey(it)
            k.isNotBlank() && k != anchorKey
        }

        return when (mode) {
            DjMode.OFF -> null
            DjMode.DJ_STRETCH -> buildStretchQueue(anchorTrack, cleanUpcoming, dataSource, usedKeys, targetQueueSize)
            DjMode.DJ_GEMINI -> buildGeminiQueue(anchorTrack, cleanUpcoming, dataSource, usedKeys, targetQueueSize)
            DjMode.DJ_FREEZE -> buildFreezeQueue(anchorTrack, dataSource, usedKeys, targetQueueSize)
            DjMode.DJ_TWOFER -> buildTwoferQueue(anchorTrack, cleanUpcoming, dataSource, usedKeys, targetQueueSize)
            DjMode.DJ_GROUPIE -> buildGroupieQueue(anchorTrack, dataSource, usedKeys, targetQueueSize)
            DjMode.DJ_CONTEMPO -> buildContempoQueue(anchorTrack, dataSource, usedKeys, targetQueueSize)
            DjMode.DJ_DOPPELGANGER -> buildDoppelgangerQueue(anchorTrack, cleanUpcoming, dataSource, usedKeys, targetQueueSize)
        }
    }

    /**
     * Generates a refill batch appended to the tail of an active Plexamp Guest DJ queue.
     */
    suspend fun refillQueue(
        mode: DjMode,
        tailAnchorTrack: Track,
        freezeOriginTrack: Track?,
        dataSource: PlexSonicDataSource,
        sonicAnalysisEnabled: Boolean,
        alreadyUsedKeys: Set<String>,
        batchSize: Int = 18
    ): PlexampGuestDjResult? {
        if (!sonicAnalysisEnabled || mode == DjMode.OFF) return null
        val effectiveAnchor = if (mode == DjMode.DJ_FREEZE && freezeOriginTrack != null) {
            freezeOriginTrack
        } else {
            tailAnchorTrack
        }
        val built = buildQueue(
            mode = mode,
            anchorTrack = effectiveAnchor,
            upcomingTracks = emptyList(),
            dataSource = dataSource,
            sonicAnalysisEnabled = true,
            targetQueueSize = batchSize + 1,
            alreadyUsedKeys = alreadyUsedKeys
        ) ?: return null

        val anchorKey = trackKey(effectiveAnchor)
        val appended = built.tracks.filter { trackKey(it) != anchorKey && trackKey(it) !in alreadyUsedKeys }
        return PlexampGuestDjResult(
            tracks = appended,
            summary = built.summary,
            injectedCount = appended.size,
            canAutoRefill = appended.isNotEmpty()
        )
    }

    /**
     * DJ Stretch: Inserts a Plex Sonic Adventure bridge (`/computePath`) between pairs of tracks
     * in the upcoming queue (or bridges from the current track to a distant sonic destination
     * when starting from a single track).
     */
    private suspend fun buildStretchQueue(
        anchor: Track,
        upcoming: List<Track>,
        dataSource: PlexSonicDataSource,
        usedKeys: LinkedHashSet<String>,
        targetQueueSize: Int
    ): PlexampGuestDjResult {
        val result = ArrayList<Track>(targetQueueSize)
        result.add(anchor.copy(smartShuffleReason = "DJ STRETCH • SONIC START"))
        var injected = 0

        if (upcoming.isNotEmpty()) {
            val seedQueue = upcoming.take(MAX_SEEDS_PER_BATCH)
            var prev = anchor
            for (next in seedQueue) {
                if (result.size >= targetQueueSize) break
                val nextKey = trackKey(next)
                val bridge = fetchStretchBridge(prev, next, dataSource, usedKeys, maxBridge = 2)
                for (step in bridge) {
                    if (result.size >= targetQueueSize - 1) break
                    val stepKey = trackKey(step)
                    if (stepKey != nextKey && usedKeys.add(stepKey)) {
                        result.add(step.copy(smartShuffleReason = "DJ STRETCH • SONIC BRIDGE"))
                        injected++
                    }
                }
                if (usedKeys.add(nextKey)) {
                    result.add(next)
                }
                prev = next
            }
            // Append any remaining untouched user queue items after the bridged segment
            for (extra in upcoming.drop(seedQueue.size)) {
                val extraKey = trackKey(extra)
                if (usedKeys.add(extraKey)) {
                    result.add(extra)
                }
            }
        } else {
            // Single-track seed: chain Sonic Adventure hops to distant Plex Sonic destinations
            var cursor = anchor
            var hops = 0
            while (result.size < targetQueueSize && hops < 6) {
                hops++
                val neighbors = dataSource.fetchNearestTracks(trackKey(cursor), limit = 35, maxDistance = 0.95f)
                    .filter { trackKey(it) !in usedKeys }
                if (neighbors.isEmpty()) break
                val destination = neighbors.last()
                val destKey = trackKey(destination)
                val bridge = fetchStretchBridge(cursor, destination, dataSource, usedKeys, maxBridge = 2)
                for (step in bridge) {
                    if (result.size >= targetQueueSize) break
                    val stepKey = trackKey(step)
                    if (stepKey != destKey && usedKeys.add(stepKey)) {
                        result.add(step.copy(smartShuffleReason = "DJ STRETCH • SONIC BRIDGE"))
                        injected++
                    }
                }
                if (result.size < targetQueueSize && usedKeys.add(destKey)) {
                    result.add(destination.copy(smartShuffleReason = "DJ STRETCH • WAYPOINT"))
                    injected++
                    cursor = destination
                } else {
                    break
                }
            }
        }

        return PlexampGuestDjResult(
            tracks = result,
            summary = "DJ Stretch • Plex Sonic Path ($injected bridge picks)",
            injectedCount = injected,
            canAutoRefill = injected > 0
        )
    }

    private suspend fun fetchStretchBridge(
        start: Track,
        end: Track,
        dataSource: PlexSonicDataSource,
        usedKeys: Set<String>,
        maxBridge: Int
    ): List<Track> {
        val startKey = trackKey(start)
        val endKey = trackKey(end)
        val serverPath = dataSource.fetchSonicPath(startKey, endKey, maxBridgeTracks = maxBridge)
            .filter {
                val k = trackKey(it)
                k.isNotBlank() && k != startKey && k != endKey && k !in usedKeys
            }
        if (serverPath.isNotEmpty()) return serverPath.take(maxBridge)

        // Secondary Plex Sonic bridge via /nearest intersection if /computePath returned empty for this pair
        val nearStart = dataSource.fetchNearestTracks(startKey, limit = 20, maxDistance = 0.85f)
            .filter {
                val k = trackKey(it)
                k.isNotBlank() && k != startKey && k != endKey && k !in usedKeys
            }
        if (nearStart.isEmpty()) return emptyList()
        val nearEndKeys = dataSource.fetchNearestTracks(endKey, limit = 20, maxDistance = 0.85f)
            .mapTo(HashSet()) { trackKey(it) }
        val overlap = nearStart.filter { trackKey(it) in nearEndKeys }
        return if (overlap.isNotEmpty()) overlap.take(maxBridge) else nearStart.take(1)
    }

    /**
     * DJ Gemini: Follows each track in the queue with the single most sonically similar track
     * returned by Plex Sonic Analysis (`/nearest`).
     */
    private suspend fun buildGeminiQueue(
        anchor: Track,
        upcoming: List<Track>,
        dataSource: PlexSonicDataSource,
        usedKeys: LinkedHashSet<String>,
        targetQueueSize: Int
    ): PlexampGuestDjResult {
        val result = ArrayList<Track>(targetQueueSize)
        result.add(anchor.copy(smartShuffleReason = "DJ GEMINI • SEED"))
        var injected = 0

        if (upcoming.isNotEmpty()) {
            val seedTracks = listOf(anchor) + upcoming.take(MAX_SEEDS_PER_BATCH)
            for ((idx, seed) in seedTracks.withIndex()) {
                if (result.size >= targetQueueSize) break
                val seedKey = trackKey(seed)
                if (idx > 0 && usedKeys.add(seedKey)) {
                    result.add(seed)
                }
                if (result.size >= targetQueueSize) break
                val twin = dataSource.fetchNearestTracks(seedKey, limit = 15, maxDistance = 0.70f)
                    .firstOrNull { trackKey(it) !in usedKeys }
                if (twin != null && usedKeys.add(trackKey(twin))) {
                    result.add(twin.copy(smartShuffleReason = "DJ GEMINI • SONIC MATCH"))
                    injected++
                }
            }
            for (extra in upcoming.drop(MAX_SEEDS_PER_BATCH)) {
                val extraKey = trackKey(extra)
                if (usedKeys.add(extraKey)) {
                    result.add(extra)
                }
            }
        } else {
            var cursor = anchor
            var steps = 0
            while (result.size < targetQueueSize && steps < targetQueueSize) {
                steps++
                val nearest = dataSource.fetchNearestTracks(trackKey(cursor), limit = 15, maxDistance = 0.75f)
                val match = nearest.firstOrNull { trackKey(it) !in usedKeys } ?: break
                if (usedKeys.add(trackKey(match))) {
                    result.add(match.copy(smartShuffleReason = "DJ GEMINI • SONIC MATCH"))
                    injected++
                    cursor = match
                }
            }
        }

        return PlexampGuestDjResult(
            tracks = result,
            summary = "DJ Gemini • Plex Sonic Matches ($injected tracks)",
            injectedCount = injected,
            canAutoRefill = injected > 0
        )
    }

    /**
     * DJ Freeze: Locks strictly onto the current track's sonic vibe and continuously queues
     * sonically nearest tracks from Plex Media Server (`/nearest`).
     */
    private suspend fun buildFreezeQueue(
        anchor: Track,
        dataSource: PlexSonicDataSource,
        usedKeys: LinkedHashSet<String>,
        targetQueueSize: Int
    ): PlexampGuestDjResult {
        val result = ArrayList<Track>(targetQueueSize)
        result.add(anchor.copy(smartShuffleReason = "DJ FREEZE • LOCKED VIBE"))
        var injected = 0

        val anchorKey = trackKey(anchor)
        var pool = dataSource.fetchNearestTracks(anchorKey, limit = 45, maxDistance = 0.55f)
            .filter { trackKey(it) !in usedKeys }
        if (pool.size < 12) {
            val wider = dataSource.fetchNearestTracks(anchorKey, limit = 50, maxDistance = 0.85f)
                .filter { trackKey(it) !in usedKeys }
            val seen = pool.mapTo(HashSet()) { trackKey(it) }
            pool = pool + wider.filter { trackKey(it) !in seen }
        }

        for (candidate in pool) {
            if (result.size >= targetQueueSize) break
            if (usedKeys.add(trackKey(candidate))) {
                result.add(candidate.copy(smartShuffleReason = "DJ FREEZE • SONIC VIBE LOCK"))
                injected++
            }
        }

        return PlexampGuestDjResult(
            tracks = result,
            summary = "DJ Freeze • Locked to ${anchor.title} ($injected tracks)",
            injectedCount = injected,
            canAutoRefill = injected > 0
        )
    }

    /**
     * DJ Twofer: Inserts a second track by the exact same artist immediately after each song
     * in the queue (preferring a different album). When starting from a single track, advances
     * between artists using Plex Sonic `/nearest`.
     */
    private suspend fun buildTwoferQueue(
        anchor: Track,
        upcoming: List<Track>,
        dataSource: PlexSonicDataSource,
        usedKeys: LinkedHashSet<String>,
        targetQueueSize: Int
    ): PlexampGuestDjResult {
        val result = ArrayList<Track>(targetQueueSize)
        result.add(anchor.copy(smartShuffleReason = "DJ TWOFER • PAIR 1/2"))
        var injected = 0
        val artistCache = HashMap<String, List<Track>>()

        suspend fun pickSecondByArtist(seed: Track): Track? {
            val artistKey = normalizedArtist(seed.artist)
            if (artistKey.isBlank()) return null
            val artistTracks = artistCache.getOrPut(artistKey) {
                dataSource.fetchArtistTracks(seed.artist, limit = 40)
            }
            val available = artistTracks.filter {
                trackKey(it) !in usedKeys && normalizedArtist(it.artist) == artistKey
            }
            if (available.isEmpty()) return null
            val seedAlbum = normalizedAlbum(seed.album)
            return available.firstOrNull { normalizedAlbum(it.album) != seedAlbum }
                ?: available.first()
        }

        if (upcoming.isNotEmpty()) {
            val seedTracks = listOf(anchor) + upcoming.take(MAX_SEEDS_PER_BATCH)
            for ((idx, seed) in seedTracks.withIndex()) {
                if (result.size >= targetQueueSize) break
                val seedKey = trackKey(seed)
                if (idx > 0) {
                    if (!usedKeys.add(seedKey)) continue
                    result.add(seed.copy(smartShuffleReason = "DJ TWOFER • PAIR 1/2"))
                }
                if (result.size >= targetQueueSize) break
                val second = pickSecondByArtist(seed)
                if (second != null && usedKeys.add(trackKey(second))) {
                    result.add(second.copy(smartShuffleReason = "DJ TWOFER • PAIR 2/2"))
                    injected++
                }
            }
            for (extra in upcoming.drop(MAX_SEEDS_PER_BATCH)) {
                val extraKey = trackKey(extra)
                if (usedKeys.add(extraKey)) {
                    result.add(extra)
                }
            }
        } else {
            // Pair the anchor first, then walk Plex Sonic neighbors for subsequent artist twofers
            pickSecondByArtist(anchor)?.let { second ->
                if (usedKeys.add(trackKey(second))) {
                    result.add(second.copy(smartShuffleReason = "DJ TWOFER • PAIR 2/2"))
                    injected++
                }
            }
            val sonicSeeds = dataSource.fetchNearestTracks(trackKey(anchor), limit = 35, maxDistance = 0.85f)
            val seenArtists = hashSetOf(normalizedArtist(anchor.artist))
            for (seed in sonicSeeds) {
                if (result.size >= targetQueueSize) break
                val artistKey = normalizedArtist(seed.artist)
                if (artistKey in seenArtists) continue
                val seedKey = trackKey(seed)
                if (!usedKeys.add(seedKey)) continue
                seenArtists.add(artistKey)
                result.add(seed.copy(smartShuffleReason = "DJ TWOFER • PAIR 1/2"))
                injected++
                if (result.size >= targetQueueSize) break
                pickSecondByArtist(seed)?.let { second ->
                    if (usedKeys.add(trackKey(second))) {
                        result.add(second.copy(smartShuffleReason = "DJ TWOFER • PAIR 2/2"))
                        injected++
                    }
                }
            }
        }

        return PlexampGuestDjResult(
            tracks = result,
            summary = "DJ Twofer • Same-Artist Pairs ($injected tracks)",
            injectedCount = injected,
            canAutoRefill = injected > 0
        )
    }

    /**
     * DJ Groupie: Keeps playing tracks from the current artist (ordered with Plex Sonic proximity
     * first), then transitions seamlessly to sonically kindred artists from Plex `/nearest` once
     * the current artist's catalog is exhausted.
     */
    private suspend fun buildGroupieQueue(
        anchor: Track,
        dataSource: PlexSonicDataSource,
        usedKeys: LinkedHashSet<String>,
        targetQueueSize: Int
    ): PlexampGuestDjResult {
        val result = ArrayList<Track>(targetQueueSize)
        val anchorArtistNorm = normalizedArtist(anchor.artist)
        result.add(anchor.copy(smartShuffleReason = "DJ GROUPIE • ${anchor.artist.uppercase(Locale.US)}"))
        var injected = 0

        val sonicNeighbors = dataSource.fetchNearestTracks(trackKey(anchor), limit = 45, maxDistance = 0.85f)
        val sonicRank = sonicNeighbors.withIndex().associate { (i, trk) -> trackKey(trk) to i }

        val artistCatalog = dataSource.fetchArtistTracks(anchor.artist, limit = 50)
            .filter { trackKey(it) !in usedKeys && normalizedArtist(it.artist) == anchorArtistNorm }
            .sortedBy { sonicRank[trackKey(it)] ?: Int.MAX_VALUE }

        for (trk in artistCatalog) {
            if (result.size >= targetQueueSize) break
            if (usedKeys.add(trackKey(trk))) {
                result.add(trk.copy(smartShuffleReason = "DJ GROUPIE • ${anchor.artist.uppercase(Locale.US)}"))
                injected++
            }
        }

        // If the current artist has fewer tracks than targetQueueSize, continue via sonically kindred artists
        if (result.size < targetQueueSize) {
            val kindredArtists = sonicNeighbors
                .map { it.artist }
                .filter { it.isNotBlank() && normalizedArtist(it) != anchorArtistNorm }
                .distinctBy { normalizedArtist(it) }
                .take(4)

            for (kindred in kindredArtists) {
                if (result.size >= targetQueueSize) break
                val kindredNorm = normalizedArtist(kindred)
                val kindredTracks = dataSource.fetchArtistTracks(kindred, limit = 12)
                    .filter { trackKey(it) !in usedKeys && normalizedArtist(it.artist) == kindredNorm }
                    .ifEmpty {
                        sonicNeighbors.filter {
                            trackKey(it) !in usedKeys && normalizedArtist(it.artist) == kindredNorm
                        }
                    }
                for (trk in kindredTracks.take(4)) {
                    if (result.size >= targetQueueSize) break
                    if (usedKeys.add(trackKey(trk))) {
                        result.add(trk.copy(smartShuffleReason = "DJ GROUPIE • KINDRED ${kindred.uppercase(Locale.US)}"))
                        injected++
                    }
                }
            }
        }

        return PlexampGuestDjResult(
            tracks = result,
            summary = "DJ Groupie • ${anchor.artist} Focus ($injected tracks)",
            injectedCount = injected,
            canAutoRefill = injected > 0
        )
    }

    /**
     * DJ Contempo: Queues tracks from the same release era (±5 years) as the current track,
     * prioritizing tracks returned by Plex Sonic Analysis (`/nearest`) within that era and
     * supplementing from the server's era-filtered music library.
     */
    private suspend fun buildContempoQueue(
        anchor: Track,
        dataSource: PlexSonicDataSource,
        usedKeys: LinkedHashSet<String>,
        targetQueueSize: Int
    ): PlexampGuestDjResult {
        val result = ArrayList<Track>(targetQueueSize)
        val targetYear = anchor.year.takeIf { it in 1900..2100 } ?: 0
        val anchorLabel = if (targetYear > 0) "DJ CONTEMPO • $targetYear ERA" else "DJ CONTEMPO • SONIC ERA"
        result.add(anchor.copy(smartShuffleReason = anchorLabel))
        var injected = 0

        val sonicNeighbors = dataSource.fetchNearestTracks(trackKey(anchor), limit = 45, maxDistance = 0.85f)
        val eraTracks = if (targetYear > 0) {
            dataSource.fetchEraTracks(targetYear = targetYear, spanYears = 5, limit = 45)
        } else {
            emptyList()
        }

        // Priority 1: Plex Sonic neighbors within ±5 years of anchor
        val sonicInEra = if (targetYear > 0) {
            sonicNeighbors.filter { it.year in (targetYear - 5)..(targetYear + 5) }
        } else {
            sonicNeighbors
        }
        // Priority 2: Server tracks in the same ±5 year window
        val serverEraCandidates = eraTracks.filter {
            targetYear <= 0 || it.year in (targetYear - 5)..(targetYear + 5)
        }
        // Priority 3: Remaining Plex Sonic neighbors if the era pool is sparse
        val combined = sonicInEra + serverEraCandidates + sonicNeighbors

        for (trk in combined) {
            if (result.size >= targetQueueSize) break
            if (usedKeys.add(trackKey(trk))) {
                val yrTag = if (trk.year in 1900..2100) "${trk.year} ERA" else "ERA MATCH"
                result.add(trk.copy(smartShuffleReason = "DJ CONTEMPO • $yrTag"))
                injected++
            }
        }

        val eraSummary = if (targetYear > 0) "${targetYear - 5}–${targetYear + 5}" else "Sonic Era"
        return PlexampGuestDjResult(
            tracks = result,
            summary = "DJ Contempo • $eraSummary ($injected tracks)",
            injectedCount = injected,
            canAutoRefill = injected > 0
        )
    }

    /**
     * DJ Doppelgänger: Follows each track with a sonically similar track strictly by a
     * DIFFERENT artist via Plex Sonic Analysis (`/nearest`).
     */
    private suspend fun buildDoppelgangerQueue(
        anchor: Track,
        upcoming: List<Track>,
        dataSource: PlexSonicDataSource,
        usedKeys: LinkedHashSet<String>,
        targetQueueSize: Int
    ): PlexampGuestDjResult {
        val result = ArrayList<Track>(targetQueueSize)
        result.add(anchor.copy(smartShuffleReason = "DJ DOPPELGÄNGER • SEED"))
        var injected = 0

        suspend fun pickDifferentArtistSonicTwin(seed: Track): Track? {
            val seedArtist = normalizedArtist(seed.artist)
            val nearest = dataSource.fetchNearestTracks(trackKey(seed), limit = 25, maxDistance = 0.80f)
            return nearest.firstOrNull { candidate ->
                trackKey(candidate) !in usedKeys &&
                    normalizedArtist(candidate.artist).isNotBlank() &&
                    normalizedArtist(candidate.artist) != seedArtist
            }
        }

        if (upcoming.isNotEmpty()) {
            val seedTracks = listOf(anchor) + upcoming.take(MAX_SEEDS_PER_BATCH)
            for ((idx, seed) in seedTracks.withIndex()) {
                if (result.size >= targetQueueSize) break
                val seedKey = trackKey(seed)
                if (idx > 0 && usedKeys.add(seedKey)) {
                    result.add(seed)
                }
                if (result.size >= targetQueueSize) break
                val doppel = pickDifferentArtistSonicTwin(seed)
                if (doppel != null && usedKeys.add(trackKey(doppel))) {
                    result.add(doppel.copy(smartShuffleReason = "DJ DOPPELGÄNGER • SONIC TWIN"))
                    injected++
                }
            }
            for (extra in upcoming.drop(MAX_SEEDS_PER_BATCH)) {
                val extraKey = trackKey(extra)
                if (usedKeys.add(extraKey)) {
                    result.add(extra)
                }
            }
        } else {
            var cursor = anchor
            var steps = 0
            while (result.size < targetQueueSize && steps < targetQueueSize) {
                steps++
                val doppel = pickDifferentArtistSonicTwin(cursor) ?: break
                if (usedKeys.add(trackKey(doppel))) {
                    result.add(doppel.copy(smartShuffleReason = "DJ DOPPELGÄNGER • SONIC TWIN"))
                    injected++
                    cursor = doppel
                }
            }
        }

        return PlexampGuestDjResult(
            tracks = result,
            summary = "DJ Doppelgänger • Different-Artist Sonic Twins ($injected tracks)",
            injectedCount = injected,
            canAutoRefill = injected > 0
        )
    }
}
