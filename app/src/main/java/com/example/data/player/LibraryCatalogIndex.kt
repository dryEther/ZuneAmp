package com.example.data.player

import com.example.data.local.TrackListeningHabitEntity
import com.example.model.DjMode
import com.example.model.Track
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * Immutable O(1) indexed view of the entire deduplicated music library used by
 * Whole-Library Shuffle and all 8 Guest DJ curation engines.
 *
 * Built once per catalog revision (not per track selection), enabling instant,
 * alphabetically unbiased uniform & stratified sampling across 25,000+ track catalogs
 * without linear head-of-list truncation.
 */
class LibraryCatalogIndex private constructor(
    val revisionHash: Int,
    val rawCatalogSize: Int,
    val allTracks: List<Track>,
    val byKey: Map<String, Track>,
    val byArtist: Map<String, List<Track>>,
    val byAlbum: Map<String, List<Track>>,
    val byGenreToken: Map<String, List<Track>>,
    val byYear: Map<Int, List<Track>>,
    val byDecade: Map<Int, List<Track>>,
    val byLanguage: Map<String, List<Track>>,
    val byNormalizedTitle: Map<String, List<Track>>,
    val byTitleKeyword: Map<String, List<Track>>,
    val inferredYearByKey: Map<String, Int>,
    val inferredGenreTokensByArtist: Map<String, Set<String>>,
    val artistsWithTwoOrMoreTracks: List<String>,
    val artistsWithThreeOrMoreTracks: List<String>,
    val versionClusterTitles: List<String>,
    val titleEchoKeywords: List<String>,
    val habitsByKey: Map<String, TrackListeningHabitEntity>
) {
    val size: Int get() = allTracks.size

    fun effectiveYear(track: Track): Int {
        if (track.year in 1900..2100) return track.year
        return inferredYearByKey[trackKey(track)] ?: 0
    }

    fun effectiveGenreTokens(track: Track): Set<String> {
        val direct = tokenizeGenres(track.genre)
        if (direct.isNotEmpty()) return direct
        return inferredGenreTokensByArtist[normalizeArtist(track.artist)].orEmpty()
    }

    fun effectiveLanguage(track: Track): String {
        val existing = SongLanguageDetector.normalizeCode(track.languageCode)
        if (existing.isNotBlank()) return existing
        return SongLanguageDetector.detectLanguageCode(track)
    }

    fun effectivePlayCount(track: Track): Int {
        val habit = habitsByKey[trackKey(track)]
        return maxOf(track.viewCount, habit?.playCount ?: 0)
    }

    fun effectiveSkipCount(track: Track): Int {
        val habit = habitsByKey[trackKey(track)]
        return maxOf(track.skipCount, habit?.skipCount ?: 0)
    }

    fun effectiveCompletionCount(track: Track): Int {
        val habit = habitsByKey[trackKey(track)]
        return habit?.completionCount ?: 0
    }

    fun effectiveLastPlayedMs(track: Track): Long {
        val habit = habitsByKey[trackKey(track)]
        val plexLastMs = if (track.lastViewedAt in 1L..9_999_999_999L) {
            track.lastViewedAt * 1000L
        } else {
            track.lastViewedAt
        }
        val habitLastMs = habit?.lastPlayedAt?.let { raw ->
            if (raw in 1L..9_999_999_999L) raw * 1000L else raw
        } ?: 0L
        return maxOf(plexLastMs, habitLastMs)
    }

    /**
     * Returns tracks across the entire library released within [anchorYear - radius, anchorYear + radius].
     */
    fun tracksInYearWindow(anchorYear: Int, radius: Int): List<Track> {
        if (anchorYear !in 1900..2100) return emptyList()
        val result = ArrayList<Track>()
        for (yr in (anchorYear - radius)..(anchorYear + radius)) {
            byYear[yr]?.let { result.addAll(it) }
        }
        return result
    }

    companion object {
        private val VERSION_PAREN_REGEX = Regex(
            """\s*[\(\[]([^)\]]*(live|remix|mix|edit|acoustic|unplugged|remaster|remastered|version|demo|instrumental|karaoke|radio|extended|club|dub|cover|reprise|mono|stereo|deluxe|bonus|session|feat\.?|ft\.?|explicit|clean)[^)\]]*)[\)\]]""",
            RegexOption.IGNORE_CASE
        )
        private val VERSION_DASH_REGEX = Regex(
            """\s*[-–—]\s*(live|remix|acoustic|unplugged|remaster(ed)?|\d{4}\s*remaster|radio edit|extended mix|single version|album version|demo|instrumental|cover).*$""",
            RegexOption.IGNORE_CASE
        )
        private val FEAT_SUFFIX_REGEX = Regex(
            """\s+(feat\.?|ft\.?|featuring)\s+.*$""",
            RegexOption.IGNORE_CASE
        )
        private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val GENRE_SPLIT_REGEX = Regex("[,;/&|/\\-]+")

        private val TITLE_STOP_WORDS = setOf(
            "the", "and", "for", "with", "from", "that", "this", "your", "have", "will",
            "into", "over", "under", "about", "like", "just", "when", "what", "where",
            "feat", "remix", "live", "version", "edit", "mix", "remaster", "remastered",
            "acoustic", "radio", "deluxe", "bonus", "track", "song", "part", "intro",
            "outro", "interlude", "untitled", "instrumental", "demo", "original", "official"
        )

        fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }

        fun normalizeArtist(artist: String): String {
            return artist.trim()
                .lowercase(Locale.US)
                .replace(FEAT_SUFFIX_REGEX, "")
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        }

        fun normalizeAlbum(album: String): String {
            return album.trim()
                .lowercase(Locale.US)
                .replace(WHITESPACE_REGEX, " ")
        }

        fun normalizeBaseTitle(title: String): String {
            val cleaned = title
                .replace(VERSION_PAREN_REGEX, "")
                .replace(VERSION_DASH_REGEX, "")
                .replace(FEAT_SUFFIX_REGEX, "")
                .lowercase(Locale.US)
                .replace(NON_ALNUM_REGEX, " ")
                .replace(WHITESPACE_REGEX, " ")
                .trim()
            return cleaned.ifBlank {
                title.lowercase(Locale.US)
                    .replace(NON_ALNUM_REGEX, " ")
                    .replace(WHITESPACE_REGEX, " ")
                    .trim()
            }
        }

        fun extractTitleKeywords(title: String): List<String> {
            val base = normalizeBaseTitle(title)
            if (base.isBlank()) return emptyList()
            return base.split(' ')
                .filter { it.length >= 4 && it !in TITLE_STOP_WORDS }
                .distinct()
        }

        fun tokenizeGenres(genre: String): Set<String> {
            if (genre.isBlank()) return emptySet()
            return genre.lowercase(Locale.US)
                .split(GENRE_SPLIT_REGEX)
                .map { it.trim() }
                .filter { it.length >= 2 && it != "music" && it != "other" && it != "unknown" }
                .toSet()
        }

        fun isAlternateVersionTitle(title: String): Boolean {
            return VERSION_PAREN_REGEX.containsMatchIn(title) || VERSION_DASH_REGEX.containsMatchIn(title)
        }

        fun computeCatalogRevision(tracks: List<Track>, habitsSize: Int): Int {
            if (tracks.isEmpty()) return habitsSize
            var h = tracks.size * 31 + habitsSize
            h = h * 31 + trackKey(tracks.first()).hashCode()
            h = h * 31 + trackKey(tracks.last()).hashCode()
            h = h * 31 + trackKey(tracks[tracks.size / 2]).hashCode()
            return h
        }

        fun build(
            rawCatalog: List<Track>,
            habitsByRatingKey: Map<String, TrackListeningHabitEntity> = emptyMap(),
            deduplicateAlbumVariants: Boolean = true
        ): LibraryCatalogIndex {
            val distinctRaw = rawCatalog.distinctBy { trackKey(it) }
            val canonicalTracks = if (deduplicateAlbumVariants && distinctRaw.size > 1) {
                AlbumTrackDeduplicator.selectDefaultBestQualityTracks(distinctRaw)
            } else {
                distinctRaw
            }

            // Enrich with cached/detected language and habits in a single linear pass
            val enriched = ArrayList<Track>(canonicalTracks.size)
            val byKey = HashMap<String, Track>(canonicalTracks.size * 2)
            val byArtist = HashMap<String, MutableList<Track>>()
            val byAlbum = HashMap<String, MutableList<Track>>()
            val byGenreToken = HashMap<String, MutableList<Track>>()
            val byLanguage = HashMap<String, MutableList<Track>>()
            val byNormalizedTitle = HashMap<String, MutableList<Track>>()
            val byTitleKeyword = HashMap<String, MutableList<Track>>()
            val albumYearVotes = HashMap<String, MutableMap<Int, Int>>()
            val artistGenreTokens = HashMap<String, MutableSet<String>>()

            for (raw in canonicalTracks) {
                val key = trackKey(raw)
                val habit = habitsByRatingKey[key]
                val withHabit = SmartShuffleEngine.enrichTrackWithHabit(raw, habit)
                val normalizedLang = SongLanguageDetector.normalizeCode(withHabit.languageCode)
                    .ifBlank { SongLanguageDetector.detectLanguageCode(withHabit) }
                val track = if (normalizedLang != withHabit.languageCode) {
                    withHabit.copy(languageCode = normalizedLang)
                } else {
                    withHabit
                }

                enriched.add(track)
                byKey[key] = track

                val artistKey = normalizeArtist(track.artist)
                if (artistKey.isNotBlank()) {
                    byArtist.getOrPut(artistKey) { mutableListOf() }.add(track)
                }

                val albumKey = normalizeAlbum(track.album)
                if (albumKey.isNotBlank()) {
                    byAlbum.getOrPut(albumKey) { mutableListOf() }.add(track)
                    if (track.year in 1900..2100) {
                        val votes = albumYearVotes.getOrPut(albumKey) { mutableMapOf() }
                        votes[track.year] = (votes[track.year] ?: 0) + 1
                    }
                }

                val genreTokens = tokenizeGenres(track.genre)
                if (genreTokens.isNotEmpty()) {
                    for (token in genreTokens) {
                        byGenreToken.getOrPut(token) { mutableListOf() }.add(track)
                    }
                    if (artistKey.isNotBlank()) {
                        artistGenreTokens.getOrPut(artistKey) { mutableSetOf() }.addAll(genreTokens)
                    }
                }

                val langBucketKey = normalizedLang.ifBlank { "unknown" }
                byLanguage.getOrPut(langBucketKey) { mutableListOf() }.add(track)

                val normTitle = normalizeBaseTitle(track.title)
                if (normTitle.length >= 2) {
                    byNormalizedTitle.getOrPut(normTitle) { mutableListOf() }.add(track)
                }
                for (kw in extractTitleKeywords(track.title)) {
                    byTitleKeyword.getOrPut(kw) { mutableListOf() }.add(track)
                }
            }

            // Second lightweight pass: infer missing track years from album siblings & build year/decade maps
            val inferredYearByKey = HashMap<String, Int>(enriched.size)
            val byYear = HashMap<Int, MutableList<Track>>()
            val byDecade = HashMap<Int, MutableList<Track>>()
            for (track in enriched) {
                val key = trackKey(track)
                val resolvedYear = when {
                    track.year in 1900..2100 -> track.year
                    else -> {
                        val albumKey = normalizeAlbum(track.album)
                        albumYearVotes[albumKey]?.maxByOrNull { it.value }?.key ?: 0
                    }
                }
                if (resolvedYear in 1900..2100) {
                    inferredYearByKey[key] = resolvedYear
                    byYear.getOrPut(resolvedYear) { mutableListOf() }.add(track)
                    val decade = (resolvedYear / 10) * 10
                    byDecade.getOrPut(decade) { mutableListOf() }.add(track)
                }
            }

            // Fill inferred genre buckets for tracks missing direct genre tags if their artist has known genres
            for (track in enriched) {
                if (tokenizeGenres(track.genre).isEmpty()) {
                    val artistKey = normalizeArtist(track.artist)
                    val inferred = artistGenreTokens[artistKey]
                    if (!inferred.isNullOrEmpty()) {
                        for (token in inferred) {
                            byGenreToken.getOrPut(token) { mutableListOf() }.add(track)
                        }
                    }
                }
            }

            val artistsWith2 = byArtist.entries
                .filter { it.value.size >= 2 }
                .map { it.key }
            val artistsWith3 = byArtist.entries
                .filter { it.value.size >= 3 }
                .map { it.key }
            val versionTitles = byNormalizedTitle.entries
                .filter { it.value.size >= 2 }
                .map { it.key }
            val echoKeywords = byTitleKeyword.entries
                .filter { (_, list) ->
                    list.size in 2..80 && list.map { normalizeArtist(it.artist) }.distinct().size >= 2
                }
                .map { it.key }

            return LibraryCatalogIndex(
                revisionHash = computeCatalogRevision(distinctRaw, habitsByRatingKey.size),
                rawCatalogSize = distinctRaw.size,
                allTracks = enriched,
                byKey = byKey,
                byArtist = byArtist,
                byAlbum = byAlbum,
                byGenreToken = byGenreToken,
                byYear = byYear,
                byDecade = byDecade,
                byLanguage = byLanguage,
                byNormalizedTitle = byNormalizedTitle,
                byTitleKeyword = byTitleKeyword,
                inferredYearByKey = inferredYearByKey,
                inferredGenreTokensByArtist = artistGenreTokens,
                artistsWithTwoOrMoreTracks = artistsWith2,
                artistsWithThreeOrMoreTracks = artistsWith3,
                versionClusterTitles = versionTitles,
                titleEchoKeywords = echoKeywords,
                habitsByKey = habitsByRatingKey
            )
        }
    }
}

/**
 * Mutable session state carried across initial generation and automatic background refills
 * (+30 tracks when playback approaches the end of the queue), ensuring seamless continuity
 * of cooldown ledgers, artist/album spacing ring buffers, language streaks, and DJ rules.
 */
class MixSessionState(
    val mode: DjMode,
    val isSmartShuffle: Boolean,
    val anchorTrack: Track,
    val sessionSeed: Long,
    val catalogRevisionHash: Int,
    val sampledCatalogSize: Int,
    val minArtistGap: Int = DEFAULT_ARTIST_GAP,
    val minAlbumGap: Int = DEFAULT_ALBUM_GAP,
    val languageStreakMin: Int = DEFAULT_LANGUAGE_STREAK_MIN,
    val languageStreakMax: Int = DEFAULT_LANGUAGE_STREAK_MAX
) {
    /** Keys already emitted in this session (strictly excluded until entire eligible pool exhausts). */
    val emittedKeys: LinkedHashSet<String> = LinkedHashSet()

    /** Cross-session recent playback cooldown keys (avoided unless eligible pool is exhausted). */
    val crossSessionCooldownKeys: HashSet<String> = HashSet()

    /** Ordered ring buffer of recently emitted normalized artist names. */
    val recentArtists: ArrayDeque<String> = ArrayDeque()

    /** Ordered ring buffer of recently emitted normalized album names. */
    val recentAlbums: ArrayDeque<String> = ArrayDeque()

    /** Artists already featured in a DJ Gemini pair or DJ Groupie mini-set during this session. */
    val featuredBlockArtists: LinkedHashSet<String> = LinkedHashSet()

    /** Normalized base titles already paired by DJ Twofer during this session. */
    val usedTwoferTitles: HashSet<String> = HashSet()

    /** Last emitted track so auto-refill continues smoothly from the exact tail of the queue. */
    var lastEmittedTrack: Track = anchorTrack

    /** Active language streak governance state. */
    var activeLanguage: String = SongLanguageDetector.normalizeCode(anchorTrack.languageCode)
        .ifBlank { SongLanguageDetector.detectLanguageCode(anchorTrack) }
    var currentLanguageStreakCount: Int = 1
    var targetLanguageStreakLength: Int = 4

    /** Optional DJ-specific era window label (e.g., "1994–2004 Era" for DJ Contempo). */
    var activeRuleSummary: String = ""

    /** Count of batches emitted (1 = initial, 2+ = auto-refills). */
    var batchNumber: Int = 0

    fun recordEmitted(
        track: Track,
        index: LibraryCatalogIndex,
        random: Random,
        countTowardsArtistSpacing: Boolean = true
    ) {
        val key = LibraryCatalogIndex.trackKey(track)
        emittedKeys.add(key)
        lastEmittedTrack = track

        val artistNorm = LibraryCatalogIndex.normalizeArtist(track.artist)
        if (countTowardsArtistSpacing && artistNorm.isNotBlank()) {
            recentArtists.addLast(artistNorm)
            while (recentArtists.size > minArtistGap) {
                recentArtists.removeFirst()
            }
        }

        val albumNorm = LibraryCatalogIndex.normalizeAlbum(track.album)
        if (albumNorm.isNotBlank()) {
            recentAlbums.addLast(albumNorm)
            while (recentAlbums.size > minAlbumGap) {
                recentAlbums.removeFirst()
            }
        }

        val lang = index.effectiveLanguage(track)
        if (lang.isNotBlank()) {
            if (lang == activeLanguage) {
                currentLanguageStreakCount += 1
            } else {
                activeLanguage = lang
                currentLanguageStreakCount = 1
                targetLanguageStreakLength = random.nextInt(languageStreakMin, languageStreakMax + 1)
            }
        }
    }

    /**
     * Checks whether the session should stay on [activeLanguage] or is ready to rotate languages.
     */
    fun shouldStayInActiveLanguage(): Boolean {
        return activeLanguage.isNotBlank() && currentLanguageStreakCount < targetLanguageStreakLength
    }

    /**
     * Picks the next cohesive language when a streak finishes, weighting by library representation
     * while avoiding immediate lock-in if the user has a multilingual library.
     */
    fun chooseNextLanguageForNewStreak(index: LibraryCatalogIndex, random: Random): String {
        val multiLangBuckets = index.byLanguage.entries
            .filter { (code, list) -> code != "unknown" && code.isNotBlank() && list.size >= 3 }
        if (multiLangBuckets.size <= 1) return activeLanguage

        val alternatives = multiLangBuckets.filter { it.key != activeLanguage }
        if (alternatives.isEmpty()) return activeLanguage

        // 72% chance to pivot to another well-represented language at streak boundary so multilingual
        // libraries naturally wave between languages (e.g., 4 Hindi -> 4 English -> 4 Hindi).
        val pivot = random.nextDouble() < 0.72
        val pool = if (pivot) alternatives else multiLangBuckets
        val totalWeight = pool.sumOf { kotlin.math.sqrt(it.value.size.toDouble()) }
        if (totalWeight <= 0.0) return activeLanguage
        var roll = random.nextDouble() * totalWeight
        for (entry in pool) {
            roll -= kotlin.math.sqrt(entry.value.size.toDouble())
            if (roll <= 0.0) {
                activeLanguage = entry.key
                currentLanguageStreakCount = 0
                targetLanguageStreakLength = random.nextInt(languageStreakMin, languageStreakMax + 1)
                return entry.key
            }
        }
        return pool.last().key
    }

    fun isArtistOnCooldown(artist: String): Boolean {
        val norm = LibraryCatalogIndex.normalizeArtist(artist)
        return norm.isNotBlank() && norm in recentArtists
    }

    fun isAlbumOnCooldown(album: String): Boolean {
        val norm = LibraryCatalogIndex.normalizeAlbum(album)
        return norm.isNotBlank() && norm in recentAlbums
    }

    fun isKeyEmitted(track: Track): Boolean = LibraryCatalogIndex.trackKey(track) in emittedKeys

    fun isKeyOnCrossSessionCooldown(track: Track): Boolean =
        LibraryCatalogIndex.trackKey(track) in crossSessionCooldownKeys

    companion object {
        const val DEFAULT_ARTIST_GAP = 6
        const val DEFAULT_ALBUM_GAP = 10
        const val DEFAULT_LANGUAGE_STREAK_MIN = 3
        const val DEFAULT_LANGUAGE_STREAK_MAX = 6
        const val DEFAULT_INITIAL_BATCH_SIZE = 60
        const val DEFAULT_REFILL_BATCH_SIZE = 30
        const val DEFAULT_REFILL_THRESHOLD_REMAINING = 15

        /**
         * Computes cross-session repeat cooldown keys from listening habits & recent playback.
         * Defaults to tracks played within the last 48 hours (capped at 150 most recent tracks,
         * and scaled down on small libraries so playback never stalls).
         */
        fun computeCrossSessionCooldownKeys(
            index: LibraryCatalogIndex,
            habitsByRatingKey: Map<String, TrackListeningHabitEntity>,
            nowMs: Long = System.currentTimeMillis(),
            windowMs: Long = 48L * 60L * 60L * 1000L
        ): Set<String> {
            if (index.size <= 12) return emptySet()
            val maxCooldownCount = minOf(150, (index.size * 0.45).toInt().coerceAtLeast(0))
            if (maxCooldownCount <= 0) return emptySet()

            val cutoffMs = nowMs - windowMs
            val recentFromHabits = habitsByRatingKey.values
                .mapNotNull { habit ->
                    val lastMs = if (habit.lastPlayedAt in 1L..9_999_999_999L) habit.lastPlayedAt * 1000L else habit.lastPlayedAt
                    if (lastMs >= cutoffMs && habit.playCount > 0) habit.ratingKey to lastMs else null
                }
                .sortedByDescending { it.second }
                .map { it.first }

            val recentFromTracks = index.allTracks
                .mapNotNull { track ->
                    val lastMs = index.effectiveLastPlayedMs(track)
                    if (lastMs >= cutoffMs && index.effectivePlayCount(track) > 0) {
                        LibraryCatalogIndex.trackKey(track) to lastMs
                    } else null
                }
                .sortedByDescending { it.second }
                .map { it.first }

            val combined = LinkedHashSet<String>(maxCooldownCount)
            for (k in recentFromHabits) {
                if (combined.size >= maxCooldownCount) break
                combined.add(k)
            }
            for (k in recentFromTracks) {
                if (combined.size >= maxCooldownCount) break
                combined.add(k)
            }
            return combined
        }
    }
}

/**
 * Uniform, alphabetically unbiased sampling helpers that operate across any size list
 * (from 10 tracks to 50,000+ tracks) in O(sampleSize) time without bias toward index 0.
 */
object WholeLibrarySampler {

    /**
     * Draws up to [maxSample] distinct items uniformly at random from [source]
     * using Floyd's / partial Fisher-Yates index selection in O(min(maxSample, source.size))
     * — guaranteed ZERO alphabetical or index-0 bias!
     */
    fun <T> sampleUniform(
        source: List<T>,
        maxSample: Int,
        random: Random
    ): List<T> {
        val n = source.size
        if (n == 0 || maxSample <= 0) return emptyList()
        if (n <= maxSample) return source.shuffled(random)

        val chosenIndices = LinkedHashSet<Int>(maxSample * 2)
        // Floyd's algorithm: exact uniform sampling without replacement in O(maxSample)
        for (i in (n - maxSample) until n) {
            val idx = random.nextInt(i + 1)
            if (!chosenIndices.add(idx)) {
                chosenIndices.add(i)
            }
        }
        val result = ArrayList<T>(chosenIndices.size)
        for (idx in chosenIndices) {
            result.add(source[idx])
        }
        result.shuffle(random)
        return result
    }

    /**
     * Picks the best next track from [candidates] applying tiered graceful relaxation:
     *  - Tier 0: Not emitted + not cross-session cooldown + artist & album spacing respected + language streak match
     *  - Tier 1: Not emitted + not cross-session cooldown + artist spacing respected (any language)
     *  - Tier 2: Not emitted + artist spacing respected (relaxes cross-session cooldown)
     *  - Tier 3: Not emitted (relaxes artist spacing)
     *
     * Uses unbiased uniform pre-sampling when [candidates] is huge so deep-catalog items
     * compete on equal footing with index-0 items.
     */
    fun selectBestWithGovernance(
        candidates: List<Track>,
        index: LibraryCatalogIndex,
        session: MixSessionState,
        random: Random,
        preferredLanguage: String? = null,
        disallowArtist: String? = null,
        enforceArtistSpacing: Boolean = true,
        scorer: ((Track) -> Double)? = null,
        topK: Int = 5,
        sampleBudget: Int = 220
    ): Track? {
        if (candidates.isEmpty()) return null
        val sampled = if (candidates.size > sampleBudget) {
            sampleUniform(candidates, sampleBudget, random)
        } else {
            candidates
        }

        val disallowArtistNorm = disallowArtist?.let { LibraryCatalogIndex.normalizeArtist(it) }.orEmpty()
        val desiredLang = preferredLanguage?.takeIf { it.isNotBlank() }

        val tier0 = ArrayList<Track>()
        val tier1 = ArrayList<Track>()
        val tier2 = ArrayList<Track>()
        val tier3 = ArrayList<Track>()

        for (track in sampled) {
            if (session.isKeyEmitted(track)) continue
            val artistNorm = LibraryCatalogIndex.normalizeArtist(track.artist)
            if (disallowArtistNorm.isNotBlank() && artistNorm == disallowArtistNorm) continue

            val onCrossCooldown = session.isKeyOnCrossSessionCooldown(track)
            val artistBlocked = enforceArtistSpacing && session.isArtistOnCooldown(track.artist)
            val albumBlocked = enforceArtistSpacing && session.isAlbumOnCooldown(track.album)
            val langMatches = desiredLang == null || index.effectiveLanguage(track) == desiredLang

            when {
                !onCrossCooldown && !artistBlocked && !albumBlocked && langMatches -> tier0.add(track)
                !onCrossCooldown && !artistBlocked -> tier1.add(track)
                !artistBlocked -> tier2.add(track)
                else -> tier3.add(track)
            }
        }

        val winningTier = when {
            tier0.isNotEmpty() -> tier0
            tier1.isNotEmpty() -> tier1
            tier2.isNotEmpty() -> tier2
            tier3.isNotEmpty() -> tier3
            else -> return null
        }

        if (scorer == null) {
            return winningTier[random.nextInt(winningTier.size)]
        }

        val scored = winningTier.map { it to scorer(it) }.sortedByDescending { it.second }
        val k = minOf(topK.coerceAtLeast(1), scored.size)
        return scored[random.nextInt(k)].first
    }

    /**
     * Multi-signal sonic similarity in [0.0, 1.0] between two tracks using genre tokens,
     * release era proximity, duration/pacing similarity, and language match.
     */
    fun sonicSimilarity(
        a: Track,
        b: Track,
        index: LibraryCatalogIndex
    ): Double {
        val genresA = index.effectiveGenreTokens(a)
        val genresB = index.effectiveGenreTokens(b)
        val genreSim = if (genresA.isNotEmpty() && genresB.isNotEmpty()) {
            val inter = genresA.intersect(genresB).size.toDouble()
            val union = genresA.union(genresB).size.toDouble()
            if (union > 0.0) inter / union else 0.0
        } else {
            0.30
        }

        val yearA = index.effectiveYear(a)
        val yearB = index.effectiveYear(b)
        val yearSim = if (yearA in 1900..2100 && yearB in 1900..2100) {
            val diff = abs(yearA - yearB)
            (1.0 - (diff / 22.0)).coerceIn(0.0, 1.0)
        } else {
            0.35
        }

        val durA = a.durationMs.coerceAtLeast(60_000L)
        val durB = b.durationMs.coerceAtLeast(60_000L)
        val durDiffRatio = abs(durA - durB).toDouble() / maxOf(durA, durB).toDouble()
        val durationSim = (1.0 - durDiffRatio * 1.6).coerceIn(0.0, 1.0)

        val langA = index.effectiveLanguage(a)
        val langB = index.effectiveLanguage(b)
        val langSim = when {
            langA.isNotBlank() && langA == langB -> 1.0
            langA.isBlank() || langB.isBlank() -> 0.40
            else -> 0.05
        }

        return (genreSim * 0.42 + yearSim * 0.24 + durationSim * 0.14 + langSim * 0.20)
            .coerceIn(0.0, 1.0)
    }
}
