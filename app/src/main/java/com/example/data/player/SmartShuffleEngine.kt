package com.example.data.player

import com.example.data.local.TrackListeningHabitEntity
import com.example.model.DjMode
import com.example.model.Track
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

/**
 * Result of ordering a playback queue with [SmartShuffleEngine].
 */
data class SmartShuffleResult(
    val orderedQueue: List<Track>,
    val summary: String,
    val skippedPriorityCount: Int,
    val rarelyPlayedCount: Int
)

/**
 * Room-backed Smart Shuffle Engine that learns the user's listening habits
 * (`playCount`, `completionCount`, `skipCount`, `lastPlayedAt`, `lastSkippedAt`)
 * from the local Room database to prioritize frequently skipped and rarely played
 * tracks within the Shuffle queue while penalizing overplayed or just-played tracks.
 */
object SmartShuffleEngine {

    private const val ONE_HOUR_MS = 60L * 60L * 1000L
    private const val ONE_DAY_MS = 24L * ONE_HOUR_MS
    private const val RECENT_SKIP_COOLDOWN_MS = 90_000L // 90s cooldown so an immediately skipped track isn't replayed seconds later

    /**
     * Merges a [Track]'s in-memory counters with its Room [TrackListeningHabitEntity] record.
     */
    fun enrichTrackWithHabit(
        track: Track,
        habit: TrackListeningHabitEntity?,
        reasonOverride: String? = null
    ): Track {
        if (habit == null && reasonOverride == null) return track
        val effectivePlays = maxOf(track.viewCount, habit?.playCount ?: 0)
        val effectiveSkips = maxOf(track.skipCount, habit?.skipCount ?: 0)
        val effectiveLastPlayed = maxOf(track.lastViewedAt, habit?.lastPlayedAt ?: 0L)
        val effectiveLastSkipped = maxOf(track.lastSkippedAt, habit?.lastSkippedAt ?: 0L)
        return track.copy(
            viewCount = effectivePlays,
            skipCount = effectiveSkips,
            lastViewedAt = effectiveLastPlayed,
            lastSkippedAt = effectiveLastSkipped,
            smartShuffleReason = reasonOverride ?: track.smartShuffleReason
        )
    }

    /**
     * Computes a deterministic Smart Shuffle priority score for [track] using Room listening habits.
     * Higher scores are placed earlier in the Smart Shuffle queue:
     * - Frequently skipped tracks receive a major second-chance priority boost (+30 to +85).
     * - Unplayed (`playCount == 0`) and rarely played (`playCount <= 2`) tracks receive a strong rediscovery boost (+26 to +52).
     * - Dormant tracks not played in a long time receive a recency rediscovery boost (+12 to +24).
     * - Heavily played tracks (`playCount >= 5`) and tracks played in the last hour receive a penalty so fresh tracks surface first.
     */
    fun computePriorityScore(
        track: Track,
        habit: TrackListeningHabitEntity?,
        nowMs: Long = System.currentTimeMillis()
    ): Double {
        val effectivePlayCount = maxOf(track.viewCount, habit?.playCount ?: 0).coerceAtLeast(0)
        val effectiveSkipCount = maxOf(track.skipCount, habit?.skipCount ?: 0).coerceAtLeast(0)
        val completionCount = (habit?.completionCount ?: (effectivePlayCount - effectiveSkipCount).coerceAtLeast(0)).coerceAtLeast(0)
        val effectiveLastPlayedAt = maxOf(track.lastViewedAt, habit?.lastPlayedAt ?: 0L)
        val effectiveLastSkippedAt = maxOf(track.lastSkippedAt, habit?.lastSkippedAt ?: 0L)

        var score = 50.0

        // 1. Frequently Skipped Priority Boost (Second-Chance Rediscovery)
        if (effectiveSkipCount > 0) {
            val baseSkipBoost = when (effectiveSkipCount) {
                1 -> 28.0
                2 -> 44.0
                3 -> 56.0
                else -> 64.0 + min((effectiveSkipCount - 3) * 5.0, 20.0)
            }
            // High skip-to-completion ratio bonus
            val skipRatio = effectiveSkipCount.toDouble() / (completionCount + 1).toDouble()
            val ratioBonus = min(skipRatio * 12.0, 20.0)

            // If skipped within the last 90 seconds, apply a brief cooldown so we don't immediately replay it
            val justSkippedPenalty = if (effectiveLastSkippedAt > 0L && (nowMs - effectiveLastSkippedAt) in 0..RECENT_SKIP_COOLDOWN_MS) {
                -22.0
            } else {
                0.0
            }

            score += baseSkipBoost + ratioBonus + justSkippedPenalty
        }

        // 2. Rarely Played / Unplayed Priority Boost
        val playFrequencyAdjustment = when {
            effectivePlayCount == 0 -> 48.0 // Unplayed gem
            effectivePlayCount == 1 -> 36.0 // Rarely played (1 spin)
            effectivePlayCount == 2 -> 26.0 // Rarely played (2 spins)
            effectivePlayCount <= 4 -> 10.0 // Light rotation
            else -> -min((effectivePlayCount - 4) * 9.0, 55.0) // Heavy rotation penalty
        }
        score += playFrequencyAdjustment

        // 3. Dormancy / Last Played Recency Adjustment
        if (effectiveLastPlayedAt <= 0L) {
            score += 18.0
        } else {
            val ageMs = (nowMs - effectiveLastPlayedAt).coerceAtLeast(0L)
            score += when {
                ageMs < ONE_HOUR_MS -> -28.0 // Played within the last hour
                ageMs < ONE_DAY_MS -> -8.0 // Played earlier today
                ageMs > 14L * ONE_DAY_MS -> 22.0 // Dormant > 2 weeks
                ageMs > 3L * ONE_DAY_MS -> 12.0 // Dormant > 3 days
                else -> 0.0
            }
        }

        // 4. Subtle boost for favorited tracks that are also rarely played or skipped
        if (track.isFavorite && (effectivePlayCount <= 2 || effectiveSkipCount > 0)) {
            score += 6.0
        }

        return score
    }

    /**
     * Generates a concise Zune badge label explaining why [track] was prioritized by Smart Shuffle.
     */
    fun computeReasonTag(
        track: Track,
        habit: TrackListeningHabitEntity?,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val effectivePlayCount = maxOf(track.viewCount, habit?.playCount ?: 0).coerceAtLeast(0)
        val effectiveSkipCount = maxOf(track.skipCount, habit?.skipCount ?: 0).coerceAtLeast(0)
        val effectiveLastPlayedAt = maxOf(track.lastViewedAt, habit?.lastPlayedAt ?: 0L)

        return when {
            effectiveSkipCount >= 2 -> "FREQUENTLY SKIPPED (${effectiveSkipCount}×)"
            effectiveSkipCount == 1 -> "SKIPPED • SECOND CHANCE"
            effectivePlayCount == 0 -> "UNPLAYED GEM"
            effectivePlayCount <= 2 -> "RARELY PLAYED (${effectivePlayCount}×)"
            effectiveLastPlayedAt > 0L && (nowMs - effectiveLastPlayedAt) > 7L * ONE_DAY_MS -> "REDISCOVERY"
            else -> "SMART MIX"
        }
    }

    /**
     * Orders [tracks] into a Smart Shuffle queue based on learned Room listening habits.
     *
     * @param tracks Candidate tracks for the queue.
     * @param anchorTrack Optional track that the user explicitly tapped to start playback (kept at index 0).
     *                    If `null`, the highest-priority rarely played / frequently skipped track becomes index 0.
     * @param habitsByRatingKey Map of `ratingKey` -> [TrackListeningHabitEntity] loaded from Room SQLite.
     * @param nowMs Current epoch timestamp in milliseconds.
     * @param random Random instance used for controlled within-tier variety.
     * @param jitterMax Maximum random jitter added to scores (pass `0.0` for strictly deterministic sorting in tests).
     */
    fun buildSmartShuffleQueue(
        tracks: List<Track>,
        anchorTrack: Track? = null,
        habitsByRatingKey: Map<String, TrackListeningHabitEntity> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        random: Random = Random.Default,
        jitterMax: Double = 3.5
    ): SmartShuffleResult {
        if (tracks.isEmpty()) {
            return SmartShuffleResult(
                orderedQueue = emptyList(),
                summary = "Smart Shuffle ready",
                skippedPriorityCount = 0,
                rarelyPlayedCount = 0
            )
        }

        val anchorKey = anchorTrack?.let { it.ratingKey.ifBlank { it.id } }
        val pool = if (anchorKey != null) {
            tracks.filterNot { (it.ratingKey.ifBlank { it.id }) == anchorKey }
        } else {
            tracks
        }

        var skippedCount = 0
        var rarelyPlayedCount = 0

        data class ScoredCandidate(
            val track: Track,
            val normalizedArtist: String,
            val baseScore: Double,
            val finalScore: Double
        )

        val scoredPool = pool.map { rawTrack ->
            val key = rawTrack.ratingKey.ifBlank { rawTrack.id }
            val habit = habitsByRatingKey[key]
            val baseScore = computePriorityScore(rawTrack, habit, nowMs)
            val jitter = if (jitterMax > 0.0) random.nextDouble(0.0, jitterMax) else 0.0
            val reason = computeReasonTag(rawTrack, habit, nowMs)
            val enriched = enrichTrackWithHabit(rawTrack, habit, reasonOverride = reason)

            if (enriched.skipCount > 0) skippedCount++
            if (enriched.viewCount <= 2) rarelyPlayedCount++

            ScoredCandidate(
                track = enriched,
                normalizedArtist = enriched.artist.trim().lowercase(),
                baseScore = baseScore,
                finalScore = baseScore + jitter
            )
        }.sortedByDescending { it.finalScore }

        // Fast O(N) artist-spacing pass within close score bands (within 10 points) so the same artist
        // isn't played back-to-back when another similarly prioritized artist is available.
        val spacedTracks = deClumpAdjacentArtists(
            scoredItems = scoredPool,
            extractTrack = { it.track },
            extractArtist = { it.normalizedArtist },
            extractScore = { it.baseScore }
        )

        val finalQueue = if (anchorTrack != null) {
            val anchorHabit = habitsByRatingKey[anchorKey.orEmpty()]
            val anchorReason = computeReasonTag(anchorTrack, anchorHabit, nowMs)
            val enrichedAnchor = enrichTrackWithHabit(anchorTrack, anchorHabit, reasonOverride = anchorReason)
            if (enrichedAnchor.skipCount > 0) skippedCount++
            if (enrichedAnchor.viewCount <= 2) rarelyPlayedCount++
            listOf(enrichedAnchor) + spacedTracks
        } else {
            spacedTracks
        }

        val summary = buildString {
            append("Smart Shuffle")
            val parts = mutableListOf<String>()
            if (skippedCount > 0) parts.add("$skippedCount skipped")
            if (rarelyPlayedCount > 0) parts.add("$rarelyPlayedCount rarely played")
            if (parts.isNotEmpty()) {
                append(" • Prioritizing ${parts.joinToString(" & ")}")
            } else {
                append(" • Room habit learning active")
            }
        }

        return SmartShuffleResult(
            orderedQueue = finalQueue,
            summary = summary,
            skippedPriorityCount = skippedCount,
            rarelyPlayedCount = rarelyPlayedCount
        )
    }

    private fun <T> deClumpAdjacentArtists(
        scoredItems: List<T>,
        extractTrack: (T) -> Track,
        extractArtist: (T) -> String,
        extractScore: (T) -> Double
    ): List<Track> {
        val total = scoredItems.size
        if (total <= 2) return scoredItems.map(extractTrack)

        val result = ArrayList<Track>(total)
        val used = BooleanArray(total)
        var head = 0

        used[0] = true
        result.add(extractTrack(scoredItems[0]))
        var prevArtist = extractArtist(scoredItems[0])
        head = 1

        while (result.size < total) {
            while (head < total && used[head]) {
                head++
            }
            if (head >= total) break

            val topCandidate = scoredItems[head]
            val topScore = extractScore(topCandidate)
            var chosenIdx = head

            if (extractArtist(topCandidate) == prevArtist && prevArtist.isNotEmpty()) {
                val maxLookahead = min(total, head + 64)
                var idx = head + 1
                while (idx < maxLookahead) {
                    if (!used[idx]) {
                        val candidate = scoredItems[idx]
                        // Since items are sorted by score descending, stop scanning once outside the 10-point band
                        if ((topScore - extractScore(candidate)) > 10.0 + 3.5) {
                            break
                        }
                        if (extractArtist(candidate) != prevArtist && (topScore - extractScore(candidate)) <= 10.0) {
                            chosenIdx = idx
                            break
                        }
                    }
                    idx++
                }
            }

            used[chosenIdx] = true
            val chosenItem = scoredItems[chosenIdx]
            result.add(extractTrack(chosenItem))
            prevArtist = extractArtist(chosenItem)
        }
        return result
    }

    /**
     * Sequences [tracks] (and optionally injects matching tracks from [libraryCatalog])
     * according to a Plexamp Guest [DjMode].
     * Preserves [anchorTrack] at index 0 when present and populates `smartShuffleReason` badges
     * so the Play Queue drawer shows why the Guest DJ queued each track.
     */
    fun applyDjMode(
        mode: DjMode,
        tracks: List<Track>,
        anchorTrack: Track? = null,
        habitsByRatingKey: Map<String, TrackListeningHabitEntity> = emptyMap(),
        libraryCatalog: List<Track> = emptyMap<String, Track>().values.toList()
    ): SmartShuffleResult {
        if (tracks.isEmpty() || mode == DjMode.OFF) {
            return SmartShuffleResult(
                orderedQueue = tracks,
                summary = "",
                skippedPriorityCount = 0,
                rarelyPlayedCount = 0
            )
        }

        val enrichedQueue = tracks.map { raw ->
            val key = raw.ratingKey.ifBlank { raw.id }
            enrichTrackWithHabit(raw, habitsByRatingKey[key])
        }
        val anchorKey = anchorTrack?.let { it.ratingKey.ifBlank { it.id } }
        val resolvedAnchor = if (anchorKey != null) {
            enrichedQueue.firstOrNull { (it.ratingKey.ifBlank { it.id }) == anchorKey }
                ?: enrichTrackWithHabit(anchorTrack, habitsByRatingKey[anchorKey])
        } else {
            enrichedQueue.first()
        }
        val resolvedAnchorId = resolvedAnchor.ratingKey.ifBlank { resolvedAnchor.id }
        val baseQueuePool = enrichedQueue.filterNot { (it.ratingKey.ifBlank { it.id }) == resolvedAnchorId }
        val existingIds = enrichedQueue.mapTo(HashSet()) { it.ratingKey.ifBlank { it.id } }
        existingIds.add(resolvedAnchorId)
        val anchorArtistNorm = resolvedAnchor.artist.trim().lowercase()
        val anchorGenreNorm = resolvedAnchor.genre.trim().lowercase()
        val anchorCoreTitle = normalizeSongCoreTitle(resolvedAnchor.title)
        val anchorYear = resolvedAnchor.year

        val extraCatalogPool = if (libraryCatalog.isNotEmpty()) {
            val prioritized = ArrayList<Track>(480)
            val fallback = ArrayList<Track>(240)
            for (raw in libraryCatalog) {
                val key = raw.ratingKey.ifBlank { raw.id }
                if (key.isBlank() || existingIds.contains(key)) continue
                val rawArtistNorm = raw.artist.trim().lowercase()
                val artistMatch = anchorArtistNorm.isNotEmpty() &&
                    rawArtistNorm.isNotEmpty() &&
                    (rawArtistNorm == anchorArtistNorm ||
                        rawArtistNorm.contains(anchorArtistNorm) ||
                        anchorArtistNorm.contains(rawArtistNorm))
                val genreMatch = anchorGenreNorm.isNotEmpty() &&
                    raw.genre.trim().lowercase().let { g ->
                        g.isNotEmpty() && (g == anchorGenreNorm || g.contains(anchorGenreNorm) || anchorGenreNorm.contains(g))
                    }
                val eraMatch = anchorYear > 1900 && raw.year > 1900 && abs(raw.year - anchorYear) <= 5
                val titleMatch = anchorCoreTitle.length >= 2 && normalizeSongCoreTitle(raw.title) == anchorCoreTitle
                val deepCutMatch = mode == DjMode.DJ_CRATE_DIGGER && (raw.viewCount <= 1 || raw.trackIndex >= 5)
                if (artistMatch || genreMatch || eraMatch || titleMatch || deepCutMatch) {
                    if (prioritized.size < 400) {
                        prioritized.add(enrichTrackWithHabit(raw, habitsByRatingKey[key]))
                    }
                } else if (fallback.size < 200) {
                    fallback.add(enrichTrackWithHabit(raw, habitsByRatingKey[key]))
                }
                if (prioritized.size >= 400 && fallback.size >= 200) break
            }
            (prioritized + fallback).take(500)
        } else {
            emptyList()
        }

        // If the active queue is a single track or small list (< 24 tracks), automatically seed queuePool
        // from the whole-library index so every Guest DJ builds a full continuous DJ session!
        val minTargetPoolSize = 24
        val (queuePool, remainingExtraCatalog) = if (baseQueuePool.size < minTargetPoolSize && extraCatalogPool.isNotEmpty()) {
            val needed = (minTargetPoolSize - baseQueuePool.size).coerceAtMost(extraCatalogPool.size)
            val seeded = extraCatalogPool.take(needed)
            val seededKeys = seeded.mapTo(HashSet()) { it.ratingKey.ifBlank { it.id } }
            val leftoverCatalog = extraCatalogPool.filterNot { seededKeys.contains(it.ratingKey.ifBlank { it.id }) }
            (baseQueuePool + seeded) to leftoverCatalog
        } else {
            baseQueuePool to extraCatalogPool
        }

        return when (mode) {
            DjMode.OFF -> SmartShuffleResult(tracks, "", 0, 0)
            DjMode.DJ_STRETCH -> buildDjStretchQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
            DjMode.DJ_GEMINI -> buildDjGeminiQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
            DjMode.DJ_FREEZE -> buildDjFreezeQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
            DjMode.DJ_TWOFER -> buildDjTwoferQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
            DjMode.DJ_DOPPELGANGER -> buildDjDoppelgangerQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
            DjMode.DJ_GROUPIE -> buildDjGroupieQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
            DjMode.DJ_CONTEMPO -> buildDjContempoQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
            DjMode.DJ_CRATE_DIGGER -> buildDjCrateDiggerQueue(resolvedAnchor, queuePool, remainingExtraCatalog)
        }
    }

    private fun normalizeSongCoreTitle(rawTitle: String): String {
        val stripped = rawTitle.lowercase()
            .replace(Regex("\\((?:live|remix|remaster|acoustic|demo|version|edit|mono|stereo|radio|feat|extended|instrumental|deluxe)[^)]*\\)"), "")
            .replace(Regex("\\[(?:live|remix|remaster|acoustic|demo|version|edit|mono|stereo|radio|feat|extended|instrumental|deluxe)[^]]*]"), "")
            .replace(Regex("-(?:\\s*(?:live|remix|remaster|acoustic|demo|version|mono|stereo|radio|extended|instrumental)).*$"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return stripped.ifBlank { rawTitle.trim().lowercase() }
    }

    private fun buildDjStretchQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        val result = ArrayList<Track>(pool.size + 8)
        result.add(anchor.copy(smartShuffleReason = "DJ STRETCH • ANCHOR"))
        val remaining = pool.toMutableList()
        val bridgePool = extraCatalog.toMutableList()
        var current = anchor
        var bridgedCount = 0

        while (remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestScore = Double.NEGATIVE_INFINITY
            val curGenre = current.genre.trim().lowercase()
            val curArtist = current.artist.trim().lowercase()
            val curYear = current.year
            val curDurSec = (current.durationMs / 1000L).coerceAtLeast(60L)

            val scanLimit = min(remaining.size, 96)
            for (i in 0 until scanLimit) {
                val cand = remaining[i]
                var score = 50.0
                val candGenre = cand.genre.trim().lowercase()
                val candArtist = cand.artist.trim().lowercase()

                if (curGenre.isNotEmpty() && candGenre.isNotEmpty()) {
                    if (curGenre == candGenre) score += 35.0
                    else if (curGenre.contains(candGenre) || candGenre.contains(curGenre)) score += 22.0
                }
                if (curYear > 1900 && cand.year > 1900) {
                    val yearDiff = abs(curYear - cand.year)
                    score += (20.0 - min(yearDiff * 2.0, 20.0))
                }
                val candDurSec = (cand.durationMs / 1000L).coerceAtLeast(60L)
                val durDiffSec = abs(curDurSec - candDurSec)
                score += (15.0 - min(durDiffSec / 8.0, 15.0))

                if (candArtist.isNotEmpty() && candArtist != curArtist) {
                    score += 8.0
                } else {
                    score -= 10.0
                }

                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }

            val nextTrack = remaining.removeAt(bestIdx)
            // If transition between current and nextTrack is a wide sonic leap and we have a library bridge track, insert 1 bridge
            if (bestScore < 62.0 && bridgePool.isNotEmpty() && curGenre.isNotEmpty()) {
                val bridgeIdx = bridgePool.indexOfFirst {
                    it.genre.trim().lowercase() == curGenre &&
                        it.artist.trim().lowercase() != curArtist
                }
                if (bridgeIdx >= 0) {
                    val bridgeTrack = bridgePool.removeAt(bridgeIdx)
                        .copy(smartShuffleReason = "DJ STRETCH • BRIDGE")
                    result.add(bridgeTrack)
                    bridgedCount++
                }
            }

            val badge = if (nextTrack.genre.isNotBlank() && nextTrack.genre.equals(current.genre, ignoreCase = true)) {
                "DJ STRETCH • ${nextTrack.genre.uppercase()}"
            } else {
                "DJ STRETCH • BRIDGE"
            }
            val tagged = nextTrack.copy(smartShuffleReason = badge)
            result.add(tagged)
            current = tagged
            bridgedCount++
        }

        return SmartShuffleResult(
            orderedQueue = result,
            summary = "DJ Stretch • Smooth sonic bridges across ${result.size} tracks",
            skippedPriorityCount = 0,
            rarelyPlayedCount = bridgedCount
        )
    }

    private fun buildDjGeminiQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        val result = ArrayList<Track>(pool.size + 16)
        val remaining = pool.toMutableList()
        val catalogExtras = extraCatalog.toMutableList()
        var twinPairsCount = 0

        fun popGeminiFor(lead: Track): Track? {
            if (lead.artist.isBlank() && lead.title.isBlank()) return null
            val leadAlbum = lead.album.trim().lowercase()

            val diffAlbumQueueIdx = remaining.indexOfFirst {
                LibraryDistributionPromptEngine.sharesAnyArtistCredit(lead, it) &&
                    it.album.trim().lowercase() != leadAlbum
            }
            if (diffAlbumQueueIdx >= 0) return remaining.removeAt(diffAlbumQueueIdx)

            val diffAlbumCatalogIdx = catalogExtras.indexOfFirst {
                LibraryDistributionPromptEngine.sharesAnyArtistCredit(lead, it) &&
                    it.album.trim().lowercase() != leadAlbum
            }
            if (diffAlbumCatalogIdx >= 0) return catalogExtras.removeAt(diffAlbumCatalogIdx)

            val sameArtistQueueIdx = remaining.indexOfFirst {
                LibraryDistributionPromptEngine.sharesAnyArtistCredit(lead, it)
            }
            if (sameArtistQueueIdx >= 0) return remaining.removeAt(sameArtistQueueIdx)

            val sameArtistCatalogIdx = catalogExtras.indexOfFirst {
                LibraryDistributionPromptEngine.sharesAnyArtistCredit(lead, it)
            }
            return if (sameArtistCatalogIdx >= 0) catalogExtras.removeAt(sameArtistCatalogIdx) else null
        }

        result.add(anchor.copy(smartShuffleReason = "DJ GEMINI • LEAD"))
        popGeminiFor(anchor)?.let { twin ->
            result.add(twin.copy(smartShuffleReason = "DJ GEMINI • 2-FER"))
            twinPairsCount++
        }

        while (remaining.isNotEmpty()) {
            val lead = remaining.removeAt(0)
            val twin = popGeminiFor(lead)
            if (twin != null) {
                result.add(lead.copy(smartShuffleReason = "DJ GEMINI • LEAD"))
                result.add(twin.copy(smartShuffleReason = "DJ GEMINI • 2-FER"))
                twinPairsCount++
            } else {
                result.add(lead.copy(smartShuffleReason = "DJ GEMINI • SOLO"))
            }
        }

        return SmartShuffleResult(
            orderedQueue = result,
            summary = "DJ Gemini • $twinPairsCount same-artist 2-fer blocks queued",
            skippedPriorityCount = 0,
            rarelyPlayedCount = twinPairsCount
        )
    }

    private fun buildDjFreezeQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        val anchorGenre = anchor.genre.trim()
        val anchorArtist = anchor.artist.trim()
        val vibeLabel = anchorGenre.ifBlank { anchorArtist.ifBlank { "VIBE" } }.uppercase()

        val matched = mutableListOf<Track>()
        val secondary = mutableListOf<Track>()
        val rest = mutableListOf<Track>()

        for (trk in pool) {
            val sameGenre = anchorGenre.isNotEmpty() && (
                trk.genre.equals(anchorGenre, ignoreCase = true) ||
                    trk.genre.contains(anchorGenre, ignoreCase = true) ||
                    anchorGenre.contains(trk.genre, ignoreCase = true) && trk.genre.isNotBlank()
                )
            val sameArtistOrDecade = LibraryDistributionPromptEngine.sharesAnyArtistCredit(anchor, trk) ||
                (anchor.year > 1900 && trk.year > 1900 && abs(anchor.year - trk.year) <= 4)

            when {
                sameGenre -> matched.add(trk.copy(smartShuffleReason = "DJ FREEZE • $vibeLabel"))
                sameArtistOrDecade -> secondary.add(trk.copy(smartShuffleReason = "DJ FREEZE • POCKET"))
                else -> rest.add(trk.copy(smartShuffleReason = "DJ FREEZE • DRIFT"))
            }
        }

        if (matched.size < 12 && extraCatalog.isNotEmpty()) {
            val catalogVibeMatches = extraCatalog.filter { trk ->
                (anchorGenre.isNotEmpty() && trk.genre.equals(anchorGenre, ignoreCase = true)) ||
                    (anchorGenre.isEmpty() && LibraryDistributionPromptEngine.sharesAnyArtistCredit(anchor, trk))
            }.take(12 - matched.size).map { it.copy(smartShuffleReason = "DJ FREEZE • $vibeLabel") }
            matched.addAll(catalogVibeMatches)
        }

        val ordered = listOf(anchor.copy(smartShuffleReason = "DJ FREEZE • $vibeLabel")) + matched + secondary + rest
        val lockedCount = matched.size + secondary.size + 1
        return SmartShuffleResult(
            orderedQueue = ordered,
            summary = "DJ Freeze • Locked to $vibeLabel mood ($lockedCount tracks)",
            skippedPriorityCount = 0,
            rarelyPlayedCount = lockedCount
        )
    }

    private fun buildDjTwoferQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        val result = ArrayList<Track>(pool.size + 16)
        val remaining = pool.toMutableList()
        val catalogExtras = extraCatalog.toMutableList()
        var twoferMatches = 0

        fun popCoverOrAltVersionFor(lead: Track): Pair<Track, String>? {
            val coreTitle = normalizeSongCoreTitle(lead.title)
            val leadArtist = lead.artist.trim().lowercase()
            if (coreTitle.length >= 2) {
                // 1. Exact cover by a different artist in queue or library catalog
                val coverQueueIdx = remaining.indexOfFirst {
                    normalizeSongCoreTitle(it.title) == coreTitle && it.artist.trim().lowercase() != leadArtist
                }
                if (coverQueueIdx >= 0) return remaining.removeAt(coverQueueIdx) to "DJ TWOFER • COVER"

                val coverCatIdx = catalogExtras.indexOfFirst {
                    normalizeSongCoreTitle(it.title) == coreTitle && it.artist.trim().lowercase() != leadArtist
                }
                if (coverCatIdx >= 0) return catalogExtras.removeAt(coverCatIdx) to "DJ TWOFER • COVER"

                // 2. Alternate recording (live, acoustic, remix, remaster) of the same song title
                val altQueueIdx = remaining.indexOfFirst {
                    normalizeSongCoreTitle(it.title) == coreTitle
                }
                if (altQueueIdx >= 0) return remaining.removeAt(altQueueIdx) to "DJ TWOFER • ALT TAKE"

                val altCatIdx = catalogExtras.indexOfFirst {
                    normalizeSongCoreTitle(it.title) == coreTitle
                }
                if (altCatIdx >= 0) return catalogExtras.removeAt(altCatIdx) to "DJ TWOFER • ALT TAKE"

                // 3. Shared significant title word (>= 4 chars) across a different artist
                val keywords = coreTitle.split(" ").filter { it.length >= 4 }
                if (keywords.isNotEmpty()) {
                    val kwQueueIdx = remaining.indexOfFirst { cand ->
                        val candWords = normalizeSongCoreTitle(cand.title).split(" ")
                        cand.artist.trim().lowercase() != leadArtist && keywords.any { kw -> candWords.contains(kw) }
                    }
                    if (kwQueueIdx >= 0) return remaining.removeAt(kwQueueIdx) to "DJ TWOFER • TITLE PAIR"

                    val kwCatIdx = catalogExtras.indexOfFirst { cand ->
                        val candWords = normalizeSongCoreTitle(cand.title).split(" ")
                        cand.artist.trim().lowercase() != leadArtist && keywords.any { kw -> candWords.contains(kw) }
                    }
                    if (kwCatIdx >= 0) return catalogExtras.removeAt(kwCatIdx) to "DJ TWOFER • TITLE PAIR"
                }
            }
            return null
        }

        result.add(anchor.copy(smartShuffleReason = "DJ TWOFER • ORIGINAL"))
        popCoverOrAltVersionFor(anchor)?.let { (match, badge) ->
            result.add(match.copy(smartShuffleReason = badge))
            twoferMatches++
        }

        while (remaining.isNotEmpty()) {
            val lead = remaining.removeAt(0)
            val pair = popCoverOrAltVersionFor(lead)
            if (pair != null) {
                result.add(lead.copy(smartShuffleReason = "DJ TWOFER • ORIGINAL"))
                result.add(pair.first.copy(smartShuffleReason = pair.second))
                twoferMatches++
            } else {
                result.add(lead.copy(smartShuffleReason = "DJ TWOFER • TRACK"))
            }
        }

        return SmartShuffleResult(
            orderedQueue = result,
            summary = "DJ Twofer • $twoferMatches covers, alt takes & title pairs queued",
            skippedPriorityCount = 0,
            rarelyPlayedCount = twoferMatches
        )
    }

    private fun buildDjDoppelgangerQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        val result = ArrayList<Track>(pool.size + 16)
        val remaining = pool.toMutableList()
        val catalogExtras = extraCatalog.toMutableList()
        var doppelgangerPairs = 0

        fun popSonicTwinArtistTrack(lead: Track): Track? {
            val leadArtist = lead.artist.trim().lowercase()
            val leadGenre = lead.genre.trim().lowercase()
            val leadYear = lead.year

            fun scoreSonicTwin(cand: Track): Double {
                val candArtist = cand.artist.trim().lowercase()
                if (candArtist.isEmpty() || candArtist == leadArtist) return -1.0
                var s = 10.0
                val candGenre = cand.genre.trim().lowercase()
                if (leadGenre.isNotEmpty() && candGenre.isNotEmpty()) {
                    if (candGenre == leadGenre) s += 45.0
                    else if (candGenre.contains(leadGenre) || leadGenre.contains(candGenre)) s += 28.0
                }
                if (leadYear > 1900 && cand.year > 1900) {
                    val diff = abs(leadYear - cand.year)
                    if (diff <= 5) s += (20.0 - diff * 2.5)
                }
                return s
            }

            var bestQueueIdx = -1
            var bestQueueScore = 25.0
            for (i in remaining.indices) {
                val sc = scoreSonicTwin(remaining[i])
                if (sc > bestQueueScore) {
                    bestQueueScore = sc
                    bestQueueIdx = i
                }
            }
            if (bestQueueIdx >= 0) return remaining.removeAt(bestQueueIdx)

            var bestCatIdx = -1
            var bestCatScore = 25.0
            val scanLimit = min(catalogExtras.size, 150)
            for (i in 0 until scanLimit) {
                val sc = scoreSonicTwin(catalogExtras[i])
                if (sc > bestCatScore) {
                    bestCatScore = sc
                    bestCatIdx = i
                }
            }
            if (bestCatIdx >= 0) return catalogExtras.removeAt(bestCatIdx)

            // Fallback: any different artist in remaining queue
            val diffArtistIdx = remaining.indexOfFirst { it.artist.trim().lowercase() != leadArtist }
            return if (diffArtistIdx >= 0) remaining.removeAt(diffArtistIdx) else null
        }

        result.add(anchor.copy(smartShuffleReason = "DOPPELGÄNGER • LEAD"))
        popSonicTwinArtistTrack(anchor)?.let { twin ->
            val label = twin.genre.ifBlank { twin.artist }.uppercase()
            result.add(twin.copy(smartShuffleReason = "DOPPELGÄNGER • $label"))
            doppelgangerPairs++
        }

        while (remaining.isNotEmpty()) {
            val lead = remaining.removeAt(0)
            val twin = popSonicTwinArtistTrack(lead)
            if (twin != null) {
                result.add(lead.copy(smartShuffleReason = "DOPPELGÄNGER • LEAD"))
                val label = twin.genre.ifBlank { twin.artist }.uppercase()
                result.add(twin.copy(smartShuffleReason = "DOPPELGÄNGER • $label"))
                doppelgangerPairs++
            } else {
                result.add(lead.copy(smartShuffleReason = "DOPPELGÄNGER"))
            }
        }

        return SmartShuffleResult(
            orderedQueue = result,
            summary = "DJ Doppelgänger • $doppelgangerPairs similar-artist sonic twins paired",
            skippedPriorityCount = 0,
            rarelyPlayedCount = doppelgangerPairs
        )
    }

    private fun buildDjGroupieQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        val result = ArrayList<Track>(pool.size + 24)
        val remaining = pool.toMutableList()
        val catalogExtras = extraCatalog.toMutableList()
        var artistBlocks = 0

        fun popArtistBlockFor(lead: Track): List<Track> {
            if (lead.artist.isBlank() && lead.title.isBlank()) return emptyList()
            val companions = mutableListOf<Track>()

            while (companions.size < 2) {
                val qIdx = remaining.indexOfFirst {
                    LibraryDistributionPromptEngine.sharesAnyArtistCredit(lead, it)
                }
                if (qIdx >= 0) {
                    companions.add(remaining.removeAt(qIdx))
                } else {
                    val cIdx = catalogExtras.indexOfFirst {
                        LibraryDistributionPromptEngine.sharesAnyArtistCredit(lead, it)
                    }
                    if (cIdx >= 0) {
                        companions.add(catalogExtras.removeAt(cIdx))
                    } else {
                        break
                    }
                }
            }
            return companions
        }

        val anchorCompanions = popArtistBlockFor(anchor)
        val anchorTotal = anchorCompanions.size + 1
        result.add(anchor.copy(smartShuffleReason = "DJ GROUPIE • SET 1/$anchorTotal"))
        anchorCompanions.forEachIndexed { idx, trk ->
            result.add(trk.copy(smartShuffleReason = "DJ GROUPIE • SET ${idx + 2}/$anchorTotal"))
        }
        if (anchorCompanions.isNotEmpty()) artistBlocks++

        while (remaining.isNotEmpty()) {
            val lead = remaining.removeAt(0)
            val companions = popArtistBlockFor(lead)
            val setSize = companions.size + 1
            result.add(lead.copy(smartShuffleReason = "DJ GROUPIE • SET 1/$setSize"))
            companions.forEachIndexed { idx, trk ->
                result.add(trk.copy(smartShuffleReason = "DJ GROUPIE • SET ${idx + 2}/$setSize"))
            }
            if (companions.isNotEmpty()) artistBlocks++
        }

        return SmartShuffleResult(
            orderedQueue = result,
            summary = "DJ Groupie • $artistBlocks artist mini-sets (up to 3 tracks per artist)",
            skippedPriorityCount = 0,
            rarelyPlayedCount = artistBlocks
        )
    }

    private fun buildDjContempoQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        val referenceYear = anchor.year.takeIf { it > 1900 }
            ?: pool.firstOrNull { it.year > 1900 }?.year
            ?: extraCatalog.firstOrNull { it.year > 1900 }?.year
            ?: 0

        if (referenceYear <= 1900) {
            val tagged = listOf(anchor.copy(smartShuffleReason = "DJ CONTEMPO • ERA")) +
                pool.map { it.copy(smartShuffleReason = "DJ CONTEMPO • ERA") }
            return SmartShuffleResult(
                orderedQueue = tagged,
                summary = "DJ Contempo • Contemporary era sequence active",
                skippedPriorityCount = 0,
                rarelyPlayedCount = tagged.size
            )
        }

        val combinedPool = if (pool.count { it.year > 1900 && abs(it.year - referenceYear) <= 5 } < 10 && extraCatalog.isNotEmpty()) {
            val injected = extraCatalog.filter { it.year > 1900 && abs(it.year - referenceYear) <= 5 }.take(12)
            pool + injected
        } else {
            pool
        }

        val sortedPool = combinedPool.sortedWith(
            compareBy<Track> { trk ->
                if (trk.year > 1900) abs(trk.year - referenceYear) else 999
            }.thenByDescending { it.isFavorite }
        ).map { trk ->
            val badge = if (trk.year > 1900 && abs(trk.year - referenceYear) <= 5) {
                "DJ CONTEMPO • ${trk.year}"
            } else if (trk.year > 1900) {
                "ERA • ${trk.year}"
            } else {
                "DJ CONTEMPO"
            }
            trk.copy(smartShuffleReason = badge)
        }

        val eraMatches = sortedPool.count { it.year > 1900 && abs(it.year - referenceYear) <= 5 }
        val anchorBadge = if (anchor.year > 1900) "DJ CONTEMPO • ${anchor.year}" else "DJ CONTEMPO • $referenceYear"
        return SmartShuffleResult(
            orderedQueue = listOf(anchor.copy(smartShuffleReason = anchorBadge)) + sortedPool,
            summary = "DJ Contempo • Centered around $referenceYear (±5 yrs, $eraMatches matches)",
            skippedPriorityCount = 0,
            rarelyPlayedCount = eraMatches
        )
    }

    private fun buildDjCrateDiggerQueue(
        anchor: Track,
        pool: List<Track>,
        extraCatalog: List<Track>
    ): SmartShuffleResult {
        var deepCutCount = 0
        val candidatePool = if (pool.size < 10 && extraCatalog.isNotEmpty()) {
            pool + extraCatalog.filter { it.viewCount <= 1 || it.trackIndex >= 5 }.take(12)
        } else {
            pool
        }

        val scored = candidatePool.map { trk ->
            var score = 0.0
            when {
                trk.viewCount == 0 -> score += 60.0
                trk.viewCount == 1 -> score += 42.0
                trk.viewCount == 2 -> score += 25.0
                else -> score -= min(trk.viewCount * 8.0, 48.0)
            }
            if (trk.trackIndex >= 5) score += 24.0
            if (trk.skipCount > 0) score += 18.0
            if (trk.isFavorite && trk.viewCount <= 2) score += 12.0

            val badge = when {
                trk.viewCount == 0 -> "DJ CRATE • UNPLAYED"
                trk.trackIndex >= 5 && trk.viewCount <= 2 -> "DJ CRATE • DEEP CUT"
                trk.viewCount <= 2 -> "DJ CRATE • RARE (${trk.viewCount}×)"
                else -> "DJ CRATE • ROTATION"
            }
            if (trk.viewCount <= 2 || trk.trackIndex >= 5) deepCutCount++
            trk.copy(smartShuffleReason = badge) to score
        }.sortedByDescending { it.second }.map { it.first }

        val anchorTagged = anchor.copy(smartShuffleReason = "DJ CRATE • LEAD")
        return SmartShuffleResult(
            orderedQueue = listOf(anchorTagged) + scored,
            summary = "DJ Crate Digger • $deepCutCount deep cuts & unplayed gems surfaced",
            skippedPriorityCount = 0,
            rarelyPlayedCount = deepCutCount
        )
    }
}
