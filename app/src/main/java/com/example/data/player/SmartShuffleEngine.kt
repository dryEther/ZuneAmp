package com.example.data.player

import com.example.data.local.TrackListeningHabitEntity
import com.example.model.DjMode
import com.example.model.Track
import java.util.Locale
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
 * Result of starting or refilling a whole-library streaming Shuffle or Guest DJ session.
 */
data class StreamingMixBatch(
    val tracks: List<Track>,
    val summary: String,
    val sessionState: MixSessionState,
    val sampledCatalogSize: Int
)

/**
 * Whole-Library Smart Shuffle & Uniform Shuffle Engine.
 *
 * Uses [LibraryCatalogIndex] for O(1) bucketed whole-library reach (never truncating to index-0
 * subsets), [WholeLibrarySampler] for alphabetically unbiased Floyd reservoir sampling, and
 * [MixSessionState] for cross-session repeat cooldowns, adaptive artist/album spacing, and
 * natural 3–6 song language streaks.
 *
 * Guest DJ modes are handled exclusively by [PlexampGuestDjEngine] using Plex Media Server
 * Sonic Analysis APIs.
 */
object SmartShuffleEngine {

    private const val ONE_HOUR_MS = 60L * 60L * 1000L
    private const val ONE_DAY_MS = 24L * ONE_HOUR_MS
    private const val THIRTY_DAYS_MS = 30L * ONE_DAY_MS
    private const val RECENT_SKIP_COOLDOWN_MS = 90_000L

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
     * Computes a Smart Shuffle habit priority score for [track] using Room listening habits.
     */
    fun computePriorityScore(
        track: Track,
        habit: TrackListeningHabitEntity?,
        nowMs: Long = System.currentTimeMillis()
    ): Double {
        val effectivePlayCount = maxOf(track.viewCount, habit?.playCount ?: 0).coerceAtLeast(0)
        val effectiveSkipCount = maxOf(track.skipCount, habit?.skipCount ?: 0).coerceAtLeast(0)
        val completionCount = (habit?.completionCount ?: (effectivePlayCount - effectiveSkipCount).coerceAtLeast(0)).coerceAtLeast(0)
        val rawLastPlayed = maxOf(track.lastViewedAt, habit?.lastPlayedAt ?: 0L)
        val effectiveLastPlayedAt = if (rawLastPlayed in 1L..9_999_999_999L) rawLastPlayed * 1000L else rawLastPlayed
        val rawLastSkipped = maxOf(track.lastSkippedAt, habit?.lastSkippedAt ?: 0L)
        val effectiveLastSkippedAt = if (rawLastSkipped in 1L..9_999_999_999L) rawLastSkipped * 1000L else rawLastSkipped

        var score = 50.0

        if (effectiveSkipCount > 0) {
            val baseSkipBoost = when (effectiveSkipCount) {
                1 -> 28.0
                2 -> 44.0
                3 -> 56.0
                else -> 64.0 + min((effectiveSkipCount - 3) * 5.0, 20.0)
            }
            val skipRatio = effectiveSkipCount.toDouble() / (completionCount + 1).toDouble()
            val ratioBonus = min(skipRatio * 12.0, 20.0)
            val justSkippedPenalty = if (effectiveLastSkippedAt > 0L && (nowMs - effectiveLastSkippedAt) in 0..RECENT_SKIP_COOLDOWN_MS) {
                -22.0
            } else {
                0.0
            }
            score += baseSkipBoost + ratioBonus + justSkippedPenalty
        }

        val playFrequencyAdjustment = when {
            effectivePlayCount == 0 -> 48.0
            effectivePlayCount == 1 -> 36.0
            effectivePlayCount == 2 -> 26.0
            effectivePlayCount <= 4 -> 10.0
            else -> -min((effectivePlayCount - 4) * 9.0, 55.0)
        }
        score += playFrequencyAdjustment

        if (effectiveLastPlayedAt <= 0L) {
            score += 18.0
        } else {
            val ageMs = (nowMs - effectiveLastPlayedAt).coerceAtLeast(0L)
            score += when {
                ageMs < ONE_HOUR_MS -> -30.0
                ageMs < 6L * ONE_HOUR_MS -> -14.0
                ageMs < ONE_DAY_MS -> -4.0
                ageMs >= 14L * ONE_DAY_MS -> 22.0
                ageMs >= 7L * ONE_DAY_MS -> 14.0
                ageMs >= 3L * ONE_DAY_MS -> 8.0
                else -> 2.0
            }
        }

        val normalizedRating = com.example.model.PlexRating.normalizePlexRating(track.userRating)
        score += when {
            normalizedRating >= 9f -> 22.0
            normalizedRating >= 8f -> 14.0
            normalizedRating >= 6f -> 4.0
            normalizedRating in 1f..3f -> -28.0
            else -> 0.0
        }

        return score
    }

    /**
     * Generates a concise human-readable badge explaining why Smart Shuffle selected [track].
     */
    fun computeReasonTag(track: Track, habit: TrackListeningHabitEntity?): String {
        val effectivePlays = maxOf(track.viewCount, habit?.playCount ?: 0)
        val effectiveSkips = maxOf(track.skipCount, habit?.skipCount ?: 0)
        val normalizedRating = com.example.model.PlexRating.normalizePlexRating(track.userRating)
        return when {
            effectiveSkips >= 3 -> "SKIPPED ${effectiveSkips}× • SECOND CHANCE"
            effectiveSkips in 1..2 && effectivePlays <= 2 -> "SKIPPED & RARE"
            effectiveSkips >= 1 -> "SKIPPED ${effectiveSkips}×"
            normalizedRating >= 9f -> "${com.example.model.PlexRating.formatStarsLabel(normalizedRating)} PICK"
            effectivePlays == 0 -> "UNPLAYED GEM"
            effectivePlays == 1 -> "RARELY PLAYED (1×)"
            effectivePlays == 2 -> "RARELY PLAYED (2×)"
            track.isFavorite -> "FAVORITE PICK"
            else -> "DISCOVERY"
        }
    }

    // =========================================================================
    // WHOLE-LIBRARY STREAMING SESSIONS (INITIAL 60 + AUTO-REFILL +30)
    // =========================================================================

    /**
     * Starts a fresh Whole-Library Shuffle session (Stratified Smart Shuffle or Uniform Standard Shuffle)
     * across the ENTIRE indexed catalog, returning an initial rolling batch + mutable [MixSessionState]
     * for automatic background refills.
     */
    fun startWholeLibraryShuffleSession(
        index: LibraryCatalogIndex,
        smartShuffle: Boolean,
        anchorTrack: Track? = null,
        habitsByRatingKey: Map<String, TrackListeningHabitEntity> = index.habitsByKey,
        initialBatchSize: Int = MixSessionState.DEFAULT_INITIAL_BATCH_SIZE,
        nowMs: Long = System.currentTimeMillis(),
        seed: Long = System.nanoTime()
    ): StreamingMixBatch? {
        if (index.size == 0) return null
        val random = Random(seed)

        val resolvedAnchor = resolveOrPickUniformAnchor(
            index = index,
            requestedAnchor = anchorTrack,
            habitsByRatingKey = habitsByRatingKey,
            smartShuffle = smartShuffle,
            nowMs = nowMs,
            random = random
        )

        val session = MixSessionState(
            mode = DjMode.OFF,
            isSmartShuffle = smartShuffle,
            anchorTrack = resolvedAnchor,
            sessionSeed = seed,
            catalogRevisionHash = index.revisionHash,
            sampledCatalogSize = index.size
        )
        session.crossSessionCooldownKeys.addAll(
            MixSessionState.computeCrossSessionCooldownKeys(index, habitsByRatingKey, nowMs)
        )
        session.targetLanguageStreakLength = random.nextInt(
            session.languageStreakMin,
            session.languageStreakMax + 1
        )

        val anchorReason = if (smartShuffle) {
            computeReasonTag(resolvedAnchor, habitsByRatingKey[LibraryCatalogIndex.trackKey(resolvedAnchor)])
        } else {
            ""
        }
        val taggedAnchor = resolvedAnchor.copy(smartShuffleReason = anchorReason)
        session.recordEmitted(taggedAnchor, index, random)

        val targetRemaining = (initialBatchSize - 1).coerceAtLeast(0).coerceAtMost((index.size - 1).coerceAtLeast(0))
        val tail = generateShuffleBatchInternal(
            index = index,
            session = session,
            batchSize = targetRemaining,
            smartShuffle = smartShuffle,
            nowMs = nowMs,
            random = random
        )

        val fullBatch = ArrayList<Track>(1 + tail.size).apply {
            add(taggedAnchor)
            addAll(tail)
        }
        val summary = buildShuffleSummary(index, session, smartShuffle)
        return StreamingMixBatch(
            tracks = fullBatch,
            summary = summary,
            sessionState = session,
            sampledCatalogSize = index.size
        )
    }

    /**
     * Generates the next rolling refill batch (default +30 tracks) for an active Whole-Library
     * Shuffle session, seamlessly preserving cooldowns, artist/album spacing, and language streaks.
     */
    fun refillSessionBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int = MixSessionState.DEFAULT_REFILL_BATCH_SIZE,
        nowMs: Long = System.currentTimeMillis(),
        seed: Long = System.nanoTime()
    ): StreamingMixBatch {
        val random = Random(seed)
        if (index.size > 0 && session.emittedKeys.size >= (index.size * 0.92).toInt().coerceAtLeast(index.size - 2)) {
            val recentTail = session.emittedKeys.toList().takeLast(minOf(30, index.size / 2))
            session.emittedKeys.clear()
            session.emittedKeys.addAll(recentTail)
            session.featuredBlockArtists.clear()
            session.usedTwoferTitles.clear()
        }

        val nextTracks = generateShuffleBatchInternal(
            index = index,
            session = session,
            batchSize = batchSize,
            smartShuffle = session.isSmartShuffle,
            nowMs = nowMs,
            random = random
        )

        val summary = buildShuffleSummary(index, session, session.isSmartShuffle)

        return StreamingMixBatch(
            tracks = nextTracks,
            summary = summary,
            sessionState = session,
            sampledCatalogSize = index.size
        )
    }

    // =========================================================================
    // BACKWARD-COMPATIBLE ONE-SHOT APIs (UPGRADED TO ZERO-TRUNCATION INDEX!)
    // =========================================================================

    /**
     * Builds a Smart Shuffle queue from [tracks].
     * - For small explicit playlists/albums (<= 80 tracks) or deterministic test mode (`jitterMax == 0.0`),
     *   orders all tracks using habit priority + language momentum + artist spacing.
     * - For large whole-library pools (> 80 tracks with stochastic jitter), uses stratified whole-library
     *   sampling with zero alphabetical bias!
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
            return SmartShuffleResult(emptyList(), "", 0, 0)
        }

        // Large library stochastic path -> stratified whole-library sampling (no flat alphabetical sort!)
        if (tracks.size > 80 && jitterMax > 0.0) {
            val index = LibraryCatalogIndex.build(tracks, habitsByRatingKey, deduplicateAlbumVariants = true)
            val batch = startWholeLibraryShuffleSession(
                index = index,
                smartShuffle = true,
                anchorTrack = anchorTrack,
                habitsByRatingKey = habitsByRatingKey,
                initialBatchSize = MixSessionState.DEFAULT_INITIAL_BATCH_SIZE,
                nowMs = nowMs,
                seed = random.nextLong()
            )
            if (batch != null) {
                val skippedCount = batch.tracks.count { it.skipCount > 0 }
                val rareCount = batch.tracks.count { it.viewCount <= 2 }
                return SmartShuffleResult(
                    orderedQueue = batch.tracks,
                    summary = batch.summary,
                    skippedPriorityCount = skippedCount,
                    rarelyPlayedCount = rareCount
                )
            }
        }

        // Small explicit queue / deterministic priority path (preserves full playlist ordering & test contracts)
        val langEnrichedTracks = SongLanguageDetector.enrichTracksWithLanguage(
            tracks.distinctBy { LibraryCatalogIndex.trackKey(it) }
        )
        var skippedCount = 0
        var rarelyPlayedCount = 0

        val enrichedList = langEnrichedTracks.map { track ->
            val key = LibraryCatalogIndex.trackKey(track)
            val habit = habitsByRatingKey[key]
            val merged = enrichTrackWithHabit(track, habit)
            val reason = computeReasonTag(merged, habit)
            if (merged.skipCount > 0) skippedCount++
            if (merged.viewCount <= 2) rarelyPlayedCount++
            merged.copy(smartShuffleReason = reason)
        }

        val resolvedAnchor = anchorTrack?.let { target ->
            val targetKey = LibraryCatalogIndex.trackKey(target)
            enrichedList.firstOrNull { LibraryCatalogIndex.trackKey(it) == targetKey }
                ?: enrichTrackWithHabit(target, habitsByRatingKey[targetKey]).let {
                    it.copy(smartShuffleReason = computeReasonTag(it, habitsByRatingKey[targetKey]))
                }
        }

        val candidates = if (resolvedAnchor != null) {
            val anchorKey = LibraryCatalogIndex.trackKey(resolvedAnchor)
            enrichedList.filterNot { LibraryCatalogIndex.trackKey(it) == anchorKey }
        } else {
            enrichedList
        }

        // Apply strong stochastic spread when jitterMax > 0 so unplayed tracks never freeze in A-Z order
        val effectiveSpread = if (jitterMax <= 0.0) 0.0 else maxOf(jitterMax, 18.0)
        val prioritized = candidates.map { track ->
            val habit = habitsByRatingKey[LibraryCatalogIndex.trackKey(track)]
            val baseScore = computePriorityScore(track, habit, nowMs)
            val jitter = if (effectiveSpread > 0.0) random.nextDouble(0.0, effectiveSpread) else 0.0
            track to (baseScore + jitter)
        }.sortedByDescending { it.second }.map { it.first }

        val spaced = applyArtistSpacingPass(prioritized, minGap = 4)
        val orderedBeforeLang = if (resolvedAnchor != null) listOf(resolvedAnchor) + spaced else spaced

        val startLang = resolvedAnchor?.let {
            SongLanguageDetector.normalizeCode(it.languageCode).ifBlank { SongLanguageDetector.detectLanguageCode(it) }
        }.orEmpty()
        val finalQueue = SongLanguageDetector.applyLanguageMomentumSequencing(
            orderedTracks = orderedBeforeLang,
            keepFirstTrackLocked = resolvedAnchor != null,
            preferredStartLanguage = startLang,
            minStreak = 3,
            maxStreak = 6
        )

        val summary = buildString {
            append("Smart Shuffle")
            val parts = mutableListOf<String>()
            if (skippedCount > 0) parts.add("$skippedCount second-chance")
            if (rarelyPlayedCount > 0) parts.add("$rarelyPlayedCount deep/unplayed")
            if (parts.isNotEmpty()) append(" • ").append(parts.joinToString(" • "))
        }

        return SmartShuffleResult(
            orderedQueue = finalQueue,
            summary = summary,
            skippedPriorityCount = skippedCount,
            rarelyPlayedCount = rarelyPlayedCount
        )
    }

    // =========================================================================
    // STRATIFIED SMART SHUFFLE & UNIFORM SHUFFLE BATCH ENGINE
    // =========================================================================

    private fun generateShuffleBatchInternal(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        smartShuffle: Boolean,
        nowMs: Long,
        random: Random
    ): List<Track> {
        if (batchSize <= 0 || index.size == 0) return emptyList()
        session.batchNumber += 1

        if (!smartShuffle) {
            return generateUniformStandardShuffleBatch(index, session, batchSize, random)
        }

        // Partition the ENTIRE library into 4 discovery strata in one fast linear pass
        val vaultStratum = ArrayList<Track>()
        val lovedStratum = ArrayList<Track>()
        val secondChanceStratum = ArrayList<Track>()
        val dormantCutoffMs = nowMs - THIRTY_DAYS_MS

        for (track in index.allTracks) {
            if (session.isKeyEmitted(track)) continue
            val plays = index.effectivePlayCount(track)
            val skips = index.effectiveSkipCount(track)
            val completions = index.effectiveCompletionCount(track)
            val lastPlayedMs = index.effectiveLastPlayedMs(track)

            if (plays == 0 || (lastPlayedMs in 1L..dormantCutoffMs)) {
                vaultStratum.add(track)
            }
            if (track.isFavorite || completions >= 2 || (plays >= 3 && skips == 0)) {
                lovedStratum.add(track)
            }
            if (skips >= 1 || plays in 1..2) {
                secondChanceStratum.add(track)
            }
        }

        val emitted = ArrayList<Track>(batchSize)
        while (emitted.size < batchSize) {
            val desiredLang = if (session.shouldStayInActiveLanguage()) {
                session.activeLanguage.takeIf { it.isNotBlank() && it != "unknown" }
            } else {
                session.chooseNextLanguageForNewStreak(index, random)
                    .takeIf { it.isNotBlank() && it != "unknown" }
            }

            // Stratified roll: 35% Vault, 25% Loved, 20% Second-Chance, 20% Pure Whole-Library Wildcard
            val roll = random.nextDouble()
            val (stratumPool, stratumLabel) = when {
                roll < 0.35 && vaultStratum.isNotEmpty() -> vaultStratum to "VAULT GEM"
                roll < 0.60 && lovedStratum.isNotEmpty() -> lovedStratum to "FAVORITE PICK"
                roll < 0.80 && secondChanceStratum.isNotEmpty() -> secondChanceStratum to "SECOND CHANCE"
                else -> index.allTracks to "LIBRARY DISCOVERY"
            }

            val picked = WholeLibrarySampler.selectBestWithGovernance(
                candidates = stratumPool,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                sampleBudget = 240
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                sampleBudget = 240
            ) ?: break

            val habit = index.habitsByKey[LibraryCatalogIndex.trackKey(picked)]
            val baseTag = computeReasonTag(picked, habit)
            val finalReason = if (baseTag == "DISCOVERY") stratumLabel else baseTag
            val tagged = picked.copy(smartShuffleReason = finalReason)
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    private fun generateUniformStandardShuffleBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val emitted = ArrayList<Track>(batchSize)
        while (emitted.size < batchSize) {
            val desiredLang = if (session.shouldStayInActiveLanguage()) {
                session.activeLanguage.takeIf { it.isNotBlank() && it != "unknown" }
            } else {
                session.chooseNextLanguageForNewStreak(index, random)
                    .takeIf { it.isNotBlank() && it != "unknown" }
            }

            val langPool = if (!desiredLang.isNullOrBlank()) {
                index.byLanguage[desiredLang].orEmpty().takeIf { it.size >= 4 } ?: index.allTracks
            } else {
                index.allTracks
            }

            val picked = WholeLibrarySampler.selectBestWithGovernance(
                candidates = langPool,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                sampleBudget = 240
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                enforceArtistSpacing = true,
                sampleBudget = 240
            ) ?: break

            val tagged = picked.copy(smartShuffleReason = "SHUFFLE • FULL LIBRARY")
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    private fun resolveOrPickUniformAnchor(
        index: LibraryCatalogIndex,
        requestedAnchor: Track?,
        habitsByRatingKey: Map<String, TrackListeningHabitEntity>,
        smartShuffle: Boolean,
        nowMs: Long,
        random: Random
    ): Track {
        if (requestedAnchor != null) {
            val key = LibraryCatalogIndex.trackKey(requestedAnchor)
            index.byKey[key]?.let { return it }
            val merged = enrichTrackWithHabit(requestedAnchor, habitsByRatingKey[key])
            val lang = SongLanguageDetector.normalizeCode(merged.languageCode)
                .ifBlank { SongLanguageDetector.detectLanguageCode(merged) }
            return if (lang != merged.languageCode) merged.copy(languageCode = lang) else merged
        }

        // Uniform whole-library anchor selection (NEVER catalog.first()!)
        val sample = WholeLibrarySampler.sampleUniform(index.allTracks, 48, random)
        if (!smartShuffle) {
            return sample.first()
        }
        val scored = sample.map { t ->
            t to computePriorityScore(t, habitsByRatingKey[LibraryCatalogIndex.trackKey(t)], nowMs)
        }.sortedByDescending { it.second }
        val topK = minOf(8, scored.size)
        return scored[random.nextInt(topK)].first
    }

    private fun buildShuffleSummary(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        smartShuffle: Boolean
    ): String {
        val poolLabel = if (index.size >= 1000) {
            String.format(Locale.US, "%,d tracks", index.size)
        } else {
            "${index.size} tracks"
        }
        val langSuffix = session.activeLanguage
            .takeIf { it.isNotBlank() && it != "unknown" }
            ?.let { " • ${SongLanguageDetector.displayNameForCode(it)} Flow" }
            .orEmpty()
        val label = if (smartShuffle) "Smart Shuffle" else "Library Shuffle"
        return "$label • Sampling $poolLabel$langSuffix"
    }

    private fun applyArtistSpacingPass(tracks: List<Track>, minGap: Int): List<Track> {
        if (tracks.size <= 2) return tracks
        val remaining = tracks.toMutableList()
        val output = ArrayList<Track>(tracks.size)
        val recent = ArrayDeque<String>()

        while (remaining.isNotEmpty()) {
            val idx = remaining.indexOfFirst { cand ->
                val norm = LibraryCatalogIndex.normalizeArtist(cand.artist)
                norm.isBlank() || norm !in recent
            }.let { if (it >= 0) it else 0 }

            val picked = remaining.removeAt(idx)
            output.add(picked)
            val norm = LibraryCatalogIndex.normalizeArtist(picked.artist)
            if (norm.isNotBlank()) {
                recent.addLast(norm)
                while (recent.size > minGap) recent.removeFirst()
            }
        }
        return output
    }
}
