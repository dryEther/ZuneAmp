package com.example.data.player.sonic

import com.example.data.local.LocalLibraryDao
import com.example.data.player.PlexSonicDataSource
import com.example.model.LibrarySourceConstants
import com.example.model.Track
import com.example.model.TrackSonicFeatures
import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure acoustic & hybrid similarity math powering on-device nearest-neighbor ranking
 * and Dijkstra Sonic Adventure pathfinding.
 */
object SonicSimilarityScorer {

    /**
     * Computes a normalized acoustic distance (`0.0 = identical`, `1.0 = maximally distant`)
     * between two [TrackSonicFeatures] vectors using:
     * - 38% 8-band Log-Mel timbre cosine distance
     * - 24% spectral & dynamic energy shape distance
     * - 20% 12-bin harmonic pitch-class chroma compatibility (supports exact + fifth shifts)
     * - 12% octave-aware BPM tempo proximity (85 BPM ~ 170 BPM)
     * - 6% lightweight genre/era affinity tie-breaker
     */
    fun acousticDistance(
        a: TrackSonicFeatures,
        b: TrackSonicFeatures,
        trackA: Track? = null,
        trackB: Track? = null
    ): Double {
        val melDist = cosineDistance(a.melTimbre8, b.melTimbre8)

        val dEnergy = abs(a.energy - b.energy).toDouble()
        val dCentroid = abs(a.spectralCentroidNorm - b.spectralCentroidNorm).toDouble()
        val dRolloff = abs(a.spectralRolloffNorm - b.spectralRolloffNorm).toDouble()
        val dFlatness = abs(a.spectralFlatness - b.spectralFlatness).toDouble()
        val dDyn = (abs(a.dynamicRangeDb - b.dynamicRangeDb) / 20.0).coerceIn(0.0, 1.0)
        val spectralDist = (dEnergy * 0.30 + dCentroid * 0.25 + dRolloff * 0.20 + dFlatness * 0.15 + dDyn * 0.10)
            .coerceIn(0.0, 1.0)

        val chromaDist = harmonicChromaDistance(a.chroma12, b.chroma12)
        val bpmDist = octaveAwareBpmDistance(a.bpm, a.bpmConfidence, b.bpm, b.bpmConfidence)
        val metaDist = if (trackA != null && trackB != null) metadataTieBreakerDistance(trackA, trackB) else 0.5

        return (
            melDist * 0.38 +
                spectralDist * 0.24 +
                chromaDist * 0.20 +
                bpmDist * 0.12 +
                metaDist * 0.06
            ).coerceIn(0.0, 1.0)
    }

    /**
     * Fallback similarity distance (`0.0..1.0`) for tracks that have not yet been acoustically
     * analyzed (e.g., uncached tracks on a non-Sonic Plex or future Jellyfin server).
     */
    fun metadataFallbackDistance(a: Track, b: Track): Double {
        var score = 0.72
        val genreA = a.genre.trim().lowercase(Locale.US)
        val genreB = b.genre.trim().lowercase(Locale.US)
        if (genreA.isNotBlank() && genreB.isNotBlank() && genreA != "music" && genreB != "music") {
            if (genreA == genreB) score -= 0.30
            else if (genreA.contains(genreB) || genreB.contains(genreA)) score -= 0.18
        }
        if (a.year in 1900..2100 && b.year in 1900..2100) {
            val diff = abs(a.year - b.year)
            score -= when {
                diff <= 2 -> 0.18
                diff <= 5 -> 0.12
                diff <= 10 -> 0.06
                else -> 0.0
            }
        }
        if (a.artist.equals(b.artist, ignoreCase = true)) {
            score -= 0.08
        }
        if (a.durationMs > 0L && b.durationMs > 0L) {
            val durRatio = min(a.durationMs, b.durationMs).toDouble() / maxOf(a.durationMs, b.durationMs).toDouble()
            if (durRatio > 0.78) score -= 0.05
        }
        if (b.isFavorite || b.userRating >= 8f) {
            score -= 0.04
        }
        if (b.skipCount >= 3 && b.skipCount > b.viewCount) {
            score += 0.14
        }
        return score.coerceIn(0.05, 1.0)
    }

    private fun metadataTieBreakerDistance(a: Track, b: Track): Double {
        var d = 0.65
        val ga = a.genre.trim().lowercase(Locale.US)
        val gb = b.genre.trim().lowercase(Locale.US)
        if (ga.isNotBlank() && gb.isNotBlank() && ga != "music" && ga == gb) d -= 0.30
        if (a.year in 1900..2100 && b.year in 1900..2100 && abs(a.year - b.year) <= 6) d -= 0.20
        return d.coerceIn(0.0, 1.0)
    }

    private fun cosineDistance(v1: List<Float>, v2: List<Float>): Double {
        val len = min(v1.size, v2.size)
        if (len == 0) return 0.5
        var dot = 0.0
        var n1 = 0.0
        var n2 = 0.0
        for (i in 0 until len) {
            val a = v1[i].toDouble()
            val b = v2[i].toDouble()
            dot += a * b
            n1 += a * a
            n2 += b * b
        }
        if (n1 < 1e-12 || n2 < 1e-12) return 0.5
        val sim = (dot / (sqrt(n1) * sqrt(n2))).coerceIn(-1.0, 1.0)
        return (1.0 - sim).coerceIn(0.0, 1.0)
    }

    /**
     * Evaluates harmonic chroma similarity across identical key (shift 0), fifth (+7 semitones),
     * and fourth (+5 semitones) so DJ transitions favor harmonically consonant mixes.
     */
    private fun harmonicChromaDistance(c1: List<Float>, c2: List<Float>): Double {
        if (c1.size != 12 || c2.size != 12) return 0.5
        val exact = cosineSimilarityShifted(c1, c2, 0)
        val fifth = cosineSimilarityShifted(c1, c2, 7) * 0.90
        val fourth = cosineSimilarityShifted(c1, c2, 5) * 0.90
        val bestSim = maxOf(exact, fifth, fourth).coerceIn(0.0, 1.0)
        return (1.0 - bestSim).coerceIn(0.0, 1.0)
    }

    private fun cosineSimilarityShifted(c1: List<Float>, c2: List<Float>, shift: Int): Double {
        var dot = 0.0
        var n1 = 0.0
        var n2 = 0.0
        for (i in 0 until 12) {
            val a = c1[i].toDouble()
            val b = c2[(i + shift) % 12].toDouble()
            dot += a * b
            n1 += a * a
            n2 += b * b
        }
        if (n1 < 1e-12 || n2 < 1e-12) return 0.5
        return (dot / (sqrt(n1) * sqrt(n2))).coerceIn(0.0, 1.0)
    }

    private fun octaveAwareBpmDistance(bpmA: Float, confA: Float, bpmB: Float, confB: Float): Double {
        if (bpmA <= 20f || bpmB <= 20f) return 0.4
        val a = bpmA.toDouble()
        val b = bpmB.toDouble()
        val diffDirect = abs(a - b) / maxOf(a, b)
        val diffHalf = abs(a - b * 0.5) / maxOf(a, b * 0.5)
        val diffDouble = abs(a - b * 2.0) / maxOf(a, b * 2.0)
        val rawDist = minOf(diffDirect, diffHalf + 0.06, diffDouble + 0.06).coerceIn(0.0, 1.0)
        val confWeight = ((confA + confB) * 0.5).coerceIn(0.25, 1.0)
        return rawDist * confWeight + 0.35 * (1.0 - confWeight)
    }
}

/**
 * Built-in on-device implementation of [PlexSonicDataSource] backed by locally stored
 * [TrackSonicFeatures] vectors in Room (`track_sonic_profiles`) and the in-memory catalog.
 *
 * Powers Guest DJs (`DJ Freeze`, `DJ Stretch`, `DJ Contiguity`, `DJ Groupie`, `DJ Twofer`,
 * `DJ Doppelgänger`) and `Sonic Adventure` completely offline with zero server dependency.
 */
class OnDeviceSonicDataSource(
    private val localLibraryDao: LocalLibraryDao,
    private val catalogProvider: () -> List<Track>,
    private val restrictToLocalTracksOnly: Boolean = false
) : PlexSonicDataSource {

    private fun eligibleCatalog(): List<Track> {
        val all = catalogProvider()
        return if (restrictToLocalTracksOnly) all.filter { it.isLocalDevice } else all
    }

    private fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }.trim()

    override suspend fun fetchNearestTracks(
        ratingKey: String,
        limit: Int,
        maxDistance: Float?
    ): List<Track> {
        val cleanKey = ratingKey.trim()
        val catalog = eligibleCatalog()
        if (cleanKey.isBlank() || catalog.isEmpty()) return emptyList()

        val trackByKey = catalog.associateBy { trackKey(it) }
        val seedTrack = trackByKey[cleanKey]
        val profiles = loadProfilesMap()
        val seedProfile = profiles[cleanKey]
        val threshold = maxDistance?.toDouble() ?: 0.92

        val scored = ArrayList<Pair<Track, Double>>(catalog.size)
        for (candidate in catalog) {
            val candKey = trackKey(candidate)
            if (candKey.isBlank() || candKey == cleanKey) continue
            val candProfile = profiles[candKey]
            val dist = when {
                seedProfile != null && candProfile != null -> {
                    SonicSimilarityScorer.acousticDistance(seedProfile, candProfile, seedTrack, candidate)
                }
                seedTrack != null -> {
                    // Gently deprioritize unanalyzed fallback slightly below true acoustic matches
                    (SonicSimilarityScorer.metadataFallbackDistance(seedTrack, candidate) * 0.85 + 0.15)
                        .coerceIn(0.05, 1.0)
                }
                else -> 0.85
            }
            if (dist <= threshold) {
                scored.add(candidate to dist)
            }
        }

        scored.sortBy { it.second }
        return scored.take(limit.coerceIn(1, 100)).map { it.first }
    }

    /**
     * Computes a smooth musical bridge path between [startRatingKey] and [endRatingKey]
     * using weighted Dijkstra shortest-path over the local sonic vector space.
     */
    override suspend fun fetchSonicPath(
        startRatingKey: String,
        endRatingKey: String,
        maxBridgeTracks: Int
    ): List<Track> {
        val startKey = startRatingKey.trim()
        val endKey = endRatingKey.trim()
        if (startKey.isBlank() || endKey.isBlank() || startKey == endKey || maxBridgeTracks <= 0) {
            return emptyList()
        }

        val catalog = eligibleCatalog()
        if (catalog.size < 3) return emptyList()

        val trackByKey = catalog.associateBy { trackKey(it) }
        val startTrack = trackByKey[startKey] ?: return emptyList()
        val endTrack = trackByKey[endKey] ?: return emptyList()
        val profiles = loadProfilesMap()
        val startProf = profiles[startKey]
        val endProf = profiles[endKey]

        // Pre-select up to 160 strongest candidate nodes near the start..end corridor for fast Dijkstra (< 4ms)
        val candidates = catalog
            .asSequence()
            .filter {
                val k = trackKey(it)
                k.isNotBlank() && k != startKey && k != endKey
            }
            .map { cand ->
                val ck = trackKey(cand)
                val cp = profiles[ck]
                val dStart = if (startProf != null && cp != null) {
                    SonicSimilarityScorer.acousticDistance(startProf, cp, startTrack, cand)
                } else {
                    SonicSimilarityScorer.metadataFallbackDistance(startTrack, cand)
                }
                val dEnd = if (endProf != null && cp != null) {
                    SonicSimilarityScorer.acousticDistance(endProf, cp, endTrack, cand)
                } else {
                    SonicSimilarityScorer.metadataFallbackDistance(endTrack, cand)
                }
                Triple(cand, dStart, dEnd)
            }
            .sortedBy { it.second + it.third }
            .take(160)
            .map { it.first }
            .toList()

        if (candidates.isEmpty()) return emptyList()

        val nodes = ArrayList<Track>(candidates.size + 2).apply {
            add(startTrack)
            addAll(candidates)
            add(endTrack)
        }
        val n = nodes.size
        val endIdx = n - 1
        val nodeProfiles = Array(n) { i -> profiles[trackKey(nodes[i])] }

        fun edgeStepCost(i: Int, j: Int): Double {
            val pi = nodeProfiles[i]
            val pj = nodeProfiles[j]
            val d = if (pi != null && pj != null) {
                SonicSimilarityScorer.acousticDistance(pi, pj, nodes[i], nodes[j])
            } else {
                SonicSimilarityScorer.metadataFallbackDistance(nodes[i], nodes[j])
            }
            // Quadratic penalty strongly prefers smooth multi-hop musical steps over jarring jumps
            return (d * d) + 0.015
        }

        // Dijkstra searching for shortest smooth path with at most (maxBridgeTracks + 1) edges
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val prev = IntArray(n) { -1 }
        val hops = IntArray(n) { Int.MAX_VALUE }
        dist[0] = 0.0
        hops[0] = 0

        val pq = PriorityQueue<Pair<Int, Double>>(compareBy { it.second })
        pq.add(0 to 0.0)

        while (pq.isNotEmpty()) {
            val (u, curCost) = pq.poll() ?: break
            if (curCost > dist[u]) continue
            if (u == endIdx) break
            if (hops[u] >= maxBridgeTracks + 1) continue

            for (v in 1 until n) {
                if (v == u) continue
                // Prevent trivial 0-bridge direct hop when searching for bridge tracks
                if (u == 0 && v == endIdx) continue
                if (v != endIdx && hops[u] + 1 > maxBridgeTracks) continue
                val nextCost = curCost + edgeStepCost(u, v)
                if (nextCost < dist[v]) {
                    dist[v] = nextCost
                    prev[v] = u
                    hops[v] = hops[u] + 1
                    pq.add(v to nextCost)
                }
            }
        }

        val bridge = mutableListOf<Track>()
        var cursor = prev[endIdx]
        while (cursor > 0) {
            bridge.add(nodes[cursor])
            cursor = prev[cursor]
        }
        bridge.reverse()

        if (bridge.isNotEmpty()) {
            return bridge.take(maxBridgeTracks)
        }
        // Fallback: return the best midpoint candidate(s) if graph didn't connect
        return candidates.take(maxBridgeTracks)
    }

    override suspend fun fetchArtistTracks(artistName: String, limit: Int): List<Track> {
        val clean = artistName.trim()
        if (clean.isBlank()) return emptyList()
        return eligibleCatalog()
            .filter {
                it.artist.equals(clean, ignoreCase = true) ||
                    it.artist.contains(clean, ignoreCase = true)
            }
            .take(limit.coerceIn(1, 100))
    }

    override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int): List<Track> {
        if (targetYear !in 1900..2100) return emptyList()
        val minYear = targetYear - spanYears
        val maxYear = targetYear + spanYears
        return eligibleCatalog()
            .filter { it.year in minYear..maxYear }
            .sortedBy { abs(it.year - targetYear) }
            .take(limit.coerceIn(1, 100))
    }

    private suspend fun loadProfilesMap(): Map<String, TrackSonicFeatures> {
        val entities = if (restrictToLocalTracksOnly) {
            localLibraryDao.getSonicProfilesForSource(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
        } else {
            localLibraryDao.getAllSonicProfiles()
        }
        return entities.associate { it.ratingKey to it.toModel() }
    }
}

/**
 * Source-isolated Hybrid Sonic Dispatcher fulfilling ZuneAmp's core architectural rule:
 * - **On-Device Tracks (`LOCAL_DEVICE`)** → ALWAYS routed to built-in [localSonicDataSource].
 * - **Plex Tracks with native Plex Sonic Analysis** → routed to [plexSonicDataSource].
 * - **Non-Sonic Server Tracks (Plex without Sonic / future Jellyfin)** → routed cleanly to
 *   [fallbackSonicDataSource] (locally cached acoustic vectors + metadata/era/habit graph).
 */
class HybridSonicDataSource(
    private val localSonicDataSource: OnDeviceSonicDataSource,
    private val fallbackSonicDataSource: OnDeviceSonicDataSource,
    private val plexSonicDataSourceProvider: () -> PlexSonicDataSource?,
    private val isNativePlexSonicAvailable: () -> Boolean,
    private val trackLookup: (ratingKey: String) -> Track?
) : PlexSonicDataSource {

    private fun isLocalKey(ratingKey: String): Boolean {
        if (ratingKey.startsWith(LibrarySourceConstants.LOCAL_TRACK_KEY_PREFIX)) return true
        return trackLookup(ratingKey)?.isLocalDevice == true
    }

    private fun isJellyfinKey(ratingKey: String): Boolean {
        if (ratingKey.startsWith(LibrarySourceConstants.JELLYFIN_TRACK_KEY_PREFIX)) return true
        return trackLookup(ratingKey)?.isJellyfin == true
    }

    private fun resolveDelegateForKey(ratingKey: String): PlexSonicDataSource {
        if (isLocalKey(ratingKey)) {
            return localSonicDataSource
        }
        if (isJellyfinKey(ratingKey)) {
            return fallbackSonicDataSource
        }
        if (isNativePlexSonicAvailable()) {
            plexSonicDataSourceProvider()?.let { return it }
        }
        return fallbackSonicDataSource
    }

    override suspend fun fetchNearestTracks(
        ratingKey: String,
        limit: Int,
        maxDistance: Float?
    ): List<Track> {
        val primary = resolveDelegateForKey(ratingKey)
        val result = primary.fetchNearestTracks(ratingKey, limit, maxDistance)
        if (result.isNotEmpty() || primary === fallbackSonicDataSource) {
            return result
        }
        return fallbackSonicDataSource.fetchNearestTracks(ratingKey, limit, maxDistance)
    }

    override suspend fun fetchSonicPath(
        startRatingKey: String,
        endRatingKey: String,
        maxBridgeTracks: Int
    ): List<Track> {
        val startLocal = isLocalKey(startRatingKey)
        val endLocal = isLocalKey(endRatingKey)
        val eitherJellyfin = isJellyfinKey(startRatingKey) || isJellyfinKey(endRatingKey)
        // If either endpoint is on-device or Jellyfin (or server lacks native sonic), compute path locally
        if (startLocal || endLocal || eitherJellyfin) {
            return if (startLocal && endLocal) {
                localSonicDataSource.fetchSonicPath(startRatingKey, endRatingKey, maxBridgeTracks)
            } else {
                fallbackSonicDataSource.fetchSonicPath(startRatingKey, endRatingKey, maxBridgeTracks)
            }
        }
        if (isNativePlexSonicAvailable()) {
            val native = plexSonicDataSourceProvider()
            if (native != null) {
                val path = native.fetchSonicPath(startRatingKey, endRatingKey, maxBridgeTracks)
                if (path.isNotEmpty()) return path
            }
        }
        return fallbackSonicDataSource.fetchSonicPath(startRatingKey, endRatingKey, maxBridgeTracks)
    }

    override suspend fun fetchArtistTracks(artistName: String, limit: Int): List<Track> {
        val nativeTracks = if (isNativePlexSonicAvailable()) {
            plexSonicDataSourceProvider()?.fetchArtistTracks(artistName, limit).orEmpty()
        } else {
            emptyList()
        }
        val localTracks = fallbackSonicDataSource.fetchArtistTracks(artistName, limit)
        if (nativeTracks.isEmpty()) return localTracks
        if (localTracks.isEmpty()) return nativeTracks
        val seen = LinkedHashSet<String>()
        val merged = ArrayList<Track>(limit)
        for (t in nativeTracks + localTracks) {
            val k = t.ratingKey.ifBlank { t.id }
            if (seen.add(k)) {
                merged.add(t)
                if (merged.size >= limit) break
            }
        }
        return merged
    }

    override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int): List<Track> {
        val nativeTracks = if (isNativePlexSonicAvailable()) {
            plexSonicDataSourceProvider()?.fetchEraTracks(targetYear, spanYears, limit).orEmpty()
        } else {
            emptyList()
        }
        val localTracks = fallbackSonicDataSource.fetchEraTracks(targetYear, spanYears, limit)
        if (nativeTracks.isEmpty()) return localTracks
        if (localTracks.isEmpty()) return nativeTracks
        val seen = LinkedHashSet<String>()
        val merged = ArrayList<Track>(limit)
        for (t in nativeTracks + localTracks) {
            val k = t.ratingKey.ifBlank { t.id }
            if (seen.add(k)) {
                merged.add(t)
                if (merged.size >= limit) break
            }
        }
        return merged
    }
}
