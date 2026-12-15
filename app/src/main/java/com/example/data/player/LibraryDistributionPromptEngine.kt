package com.example.data.player

import com.example.data.local.TrackListeningHabitEntity
import com.example.model.Playlist
import com.example.model.Track
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Defines WHEN the AI prompt & compressed library distribution digest must evolve.
 */
enum class PromptEvolutionTrigger(val code: String, val description: String) {
    INITIAL_BOOTSTRAP(
        code = "INIT_BOOT",
        description = "Initial library distribution digest computed from loaded catalog"
    ),
    CATALOG_SYNC_DELTA(
        code = "CAT_DELTA",
        description = "Plex library count, genre/decade buckets, or multi-artist credit graph changed after sync"
    ),
    HABIT_AFFINITY_SHIFT(
        code = "HABIT_SHIFT",
        description = "User play completions, skip ratios, or favorites shifted affinity weights"
    ),
    QUERY_CONTEXT_EXPANSION(
        code = "QUERY_CTX",
        description = "User query matched specific artists/genres; injected targeted multi-artist collaboration sub-graph"
    )
}

/**
 * Breakdown of all artists credited on a single [Track], extracted from both
 * `track.artist` and featured/collaboration credits in `track.title`.
 */
data class ArtistCreditBreakdown(
    val primaryArtist: String,
    val allArtists: List<String>,
    val normalizedKeys: Set<String>,
    val isMultiArtist: Boolean
)

/**
 * Per-artist statistical node in the library distribution graph.
 */
data class ArtistDistributionNode(
    val canonicalName: String,
    val normalizedKey: String,
    val soloTrackCount: Int,
    val multiArtistTrackCount: Int,
    val topCollaborators: List<Pair<String, Int>>,
    val primaryGenres: List<String>
) {
    val totalTrackCount: Int get() = soloTrackCount + multiArtistTrackCount
}

/**
 * Snapshot of the Compressed Library Distribution Digest (`CLDD/1`) and its evolution metadata.
 */
data class LibraryDistributionDigest(
    val schemaVersion: String = "CLDD/1",
    val revision: Int,
    val lastTrigger: PromptEvolutionTrigger,
    val catalogFingerprint: Long,
    val habitFingerprint: Long,
    val totalTracks: Int,
    val multiArtistTrackCount: Int,
    val multiArtistRatioPercent: Int,
    val genreDistribution: List<Pair<String, Int>>,     // Genre -> %
    val decadeDistribution: List<Pair<String, Int>>,    // Decade (e.g. "2020s") -> %
    val languageDistribution: List<Pair<String, Int>> = emptyList(), // Language display -> %
    val topArtistNodes: List<ArtistDistributionNode>,
    val focusedArtistNodes: List<ArtistDistributionNode>,
    val favoriteCount: Int,
    val lowSkipGenres: List<String>,
    val compressedMachineReadableDigest: String,
    val evolvedSystemPromptPreview: String,
    val suggestedPrompts: List<String>
)

/**
 * Structured filter specification produced by the evolved AI prompt / distribution analyzer.
 */
data class EvolvedAiPlaylistFilterSpec(
    val rawQuery: String,
    val title: String,
    val description: String,
    val matchedArtists: List<String>,
    val matchedCollaborators: List<String>,
    val includeMultiArtistCredits: Boolean,
    val multiArtistTargetShare: Double,
    val matchedGenres: List<String>,
    val matchedDecades: List<Int>,
    val matchedLanguages: List<String> = emptyList(),
    val moodKeywords: List<String>,
    val preferFavoritesAndLowSkip: Boolean,
    val compressedDigestHeader: String,
    val evolvedPromptUsed: String
)

/**
 * Structured playlist filter plan returned by a user-configured OpenAI-compatible AI provider.
 */
data class OpenAiPlaylistFilterPlan(
    val title: String = "",
    val description: String = "",
    val artists: List<String> = emptyList(),
    val includeMultiArtistCredits: Boolean = true,
    val genres: List<String> = emptyList(),
    val decades: List<Int> = emptyList(),
    val languages: List<String> = emptyList(),
    val moodKeywords: List<String> = emptyList(),
    val preferFavorites: Boolean = false,
    val maxTracks: Int = 35
)

/**
 * Result of generating a dynamic on-demand playlist using the evolved library distribution digest.
 */
data class GeneratedAiPlaylistResult(
    val playlist: Playlist,
    val filterSpec: EvolvedAiPlaylistFilterSpec,
    val digest: LibraryDistributionDigest,
    val soloTrackCount: Int,
    val multiArtistTrackCount: Int,
    val participatingCollaborators: List<String>,
    val providerUsedLabel: String = "Local CLDD/1 Engine"
)

/**
 * Engine responsible for:
 * 1. Extracting multi-artist credits from `track.artist` and `track.title` (`feat.`, `ft.`, `&`, `,`, `/`, `;`, `with`, `x`).
 * 2. Determining WHEN the AI prompt & library distribution digest should evolve (`CATALOG_SYNC_DELTA`, `HABIT_AFFINITY_SHIFT`, `QUERY_CONTEXT_EXPANSION`).
 * 3. Encoding the library's property distribution in a token-efficient Machine-Readable Compressed Format (`CLDD/1`) for OpenAI-compatible AI providers and deterministic local fallback.
 * 4. Generating dynamic on-demand playlists that automatically consider both solo tracks and multi-artist collaborations when a user requests a playlist for a particular artist, mood, or era.
 */
object LibraryDistributionPromptEngine {

    // Regex patterns for extracting featured/collaborating artists from track titles:
    // e.g. "Get Lucky (feat. Pharrell Williams & Nile Rodgers)", "One Kiss [ft. Dua Lipa]", "Song - with Artist B"
    private val TITLE_FEAT_PAREN_REGEX = Regex(
        pattern = """[\(\[\{]\s*(?:feat\.?|ft\.?|featuring|with|prod\.?\s*by)\s+([^\)\]\}]+)[\)\]\}]""",
        option = RegexOption.IGNORE_CASE
    )
    private val TITLE_FEAT_INLINE_REGEX = Regex(
        pattern = """(?:^|\s+[-–—]?\s+|\s+)(?:feat\.?|ft\.?|featuring)\s+([^(\[\n\r]+)$""",
        option = RegexOption.IGNORE_CASE
    )

    // Delimiters used to split multi-artist strings into individual artist credits
    private val ARTIST_SPLIT_REGEX = Regex(
        pattern = """\s*(?:,|;|/|\+|\b(?:feat\.?|ft\.?|featuring|with|vs\.?|versus|x)\b|&|\band\b)\s*""",
        option = RegexOption.IGNORE_CASE
    )

    // Known band/duo names that contain "&" or "and" so we keep their canonical band name intact
    // while still indexing components when helpful.
    private val PRESERVED_AMPERSAND_ARTISTS = setOf(
        "simon & garfunkel",
        "simon and garfunkel",
        "hall & oates",
        "hall and oates",
        "earth, wind & fire",
        "earth wind & fire",
        "earth, wind and fire",
        "mumford & sons",
        "mumford and sons",
        "florence + the machine",
        "florence and the machine",
        "belle & sebastian",
        "belle and sebastian",
        "angus & julia stone",
        "angus and julia stone",
        "tegan and sara",
        "tegan & sara",
        "crosby, stills, nash & young",
        "crosby, stills & nash",
        "coheed and cambria",
        "iron & wine",
        "iron and wine",
        "echo & the bunnymen",
        "sly & the family stone",
        "kc & the sunshine band",
        "kool & the gang",
        "guns n' roses",
        "ac/dc"
    )

    /**
     * Normalizes an artist name into a canonical lookup key.
     */
    fun normalizeArtistKey(name: String): String {
        return name.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("""\s+"""), " ")
    }

    /**
     * Extracts all credited artists from a [Track], combining credits in `track.artist`
     * and featured artist credits in `track.title`.
     *
     * Example:
     * - `artist = "Daft Punk, Pharrell Williams"`, `title = "Get Lucky (feat. Nile Rodgers)"`
     *   -> `allArtists = ["Daft Punk", "Pharrell Williams", "Nile Rodgers"]`, `isMultiArtist = true`
     */
    fun extractArtistCredits(track: Track): ArtistCreditBreakdown {
        val rawArtist = track.artist.trim()
        val rawTitle = track.title.trim()

        val collectedDisplay = mutableListOf<String>()
        val seenNormalized = LinkedHashSet<String>()

        fun addCandidate(raw: String) {
            val cleaned = raw.trim().trim(',', ';', '-', '–', '—', '(', ')', '[', ']')
            if (cleaned.length < 2) return
            val key = normalizeArtistKey(cleaned)
            if (key.isBlank() || key == "unknown artist" || key == "various artists") return
            if (seenNormalized.add(key)) {
                collectedDisplay.add(cleaned)
            }
        }

        // 1. Check if the entire rawArtist is a preserved band name (e.g., "Simon & Garfunkel", "AC/DC")
        val lowerArtist = normalizeArtistKey(rawArtist)
        if (lowerArtist in PRESERVED_AMPERSAND_ARTISTS) {
            addCandidate(rawArtist)
        } else if (rawArtist.isNotEmpty()) {
            // Split on multi-artist delimiters
            val tokens = rawArtist.split(ARTIST_SPLIT_REGEX)
            for (token in tokens) {
                addCandidate(token)
            }
            // If splitting produced nothing (e.g. single artist), ensure rawArtist is added
            if (collectedDisplay.isEmpty()) {
                addCandidate(rawArtist)
            }
        }

        // 2. Extract featured artists from track.title (e.g., "(feat. Artist B & Artist C)")
        if (rawTitle.isNotEmpty()) {
            TITLE_FEAT_PAREN_REGEX.findAll(rawTitle).forEach { match ->
                val inside = match.groupValues.getOrNull(1).orEmpty()
                inside.split(ARTIST_SPLIT_REGEX).forEach { addCandidate(it) }
            }
            TITLE_FEAT_INLINE_REGEX.findAll(rawTitle).forEach { match ->
                val inline = match.groupValues.getOrNull(1).orEmpty()
                inline.split(ARTIST_SPLIT_REGEX).forEach { addCandidate(it) }
            }
        }

        if (collectedDisplay.isEmpty() && rawArtist.isNotEmpty()) {
            collectedDisplay.add(rawArtist)
            seenNormalized.add(normalizeArtistKey(rawArtist))
        }

        val primary = collectedDisplay.firstOrNull() ?: rawArtist.ifBlank { "Unknown Artist" }
        return ArtistCreditBreakdown(
            primaryArtist = primary,
            allArtists = collectedDisplay.toList(),
            normalizedKeys = seenNormalized.toSet(),
            isMultiArtist = collectedDisplay.size > 1
        )
    }

    /**
     * Returns true if [track] credits [targetArtist] either as a solo artist, primary lead,
     * co-artist, or featured artist in the title/artist metadata.
     */
    fun matchesArtistCredit(track: Track, targetArtist: String): Boolean {
        val targetKey = normalizeArtistKey(targetArtist)
        if (targetKey.isBlank()) return false
        val breakdown = extractArtistCredits(track)
        if (targetKey in breakdown.normalizedKeys) return true
        // Also support partial token match for multi-word artist queries (e.g. "arijit" -> "arijit singh")
        if (targetKey.length >= 4) {
            return breakdown.normalizedKeys.any { key ->
                key == targetKey ||
                    key.split(' ').contains(targetKey) ||
                    (targetKey.contains(' ') && key.contains(targetKey))
            }
        }
        return false
    }

    /**
     * Returns true if [trackA] and [trackB] share at least one credited artist (including co-artists/features).
     */
    fun sharesAnyArtistCredit(trackA: Track, trackB: Track): Boolean {
        val creditsA = extractArtistCredits(trackA).normalizedKeys
        val creditsB = extractArtistCredits(trackB).normalizedKeys
        if (creditsA.isEmpty() || creditsB.isEmpty()) return false
        return creditsA.any { it in creditsB }
    }

    /**
     * Computes a participation relevance score in `[0.0, 1.0]` for [track] with respect to [targetArtist]:
     * - `1.00`: Solo track by `targetArtist`
     * - `0.94`: Multi-artist track where `targetArtist` is the primary lead artist
     * - `0.88`: Multi-artist track where `targetArtist` is a co-artist or featured artist
     * - `0.00`: `targetArtist` is not credited on `track`
     */
    fun artistParticipationScore(track: Track, targetArtist: String): Double {
        val targetKey = normalizeArtistKey(targetArtist)
        if (targetKey.isBlank()) return 0.0
        val breakdown = extractArtistCredits(track)
        val exactMatch = targetKey in breakdown.normalizedKeys
        val fuzzyMatch = !exactMatch && targetKey.length >= 4 && breakdown.normalizedKeys.any { key ->
            key.split(' ').contains(targetKey) || (targetKey.contains(' ') && key.contains(targetKey))
        }
        if (!exactMatch && !fuzzyMatch) return 0.0
        if (!breakdown.isMultiArtist) return 1.0
        val primaryKey = normalizeArtistKey(breakdown.primaryArtist)
        val isPrimary = primaryKey == targetKey || (fuzzyMatch && primaryKey.contains(targetKey))
        return if (isPrimary) 0.94 else 0.88
    }

    /**
     * Computes a fast structural fingerprint of the catalog to detect when a library sync
     * or delta update requires evolving the distribution digest.
     */
    fun computeCatalogFingerprint(tracks: List<Track>): Long {
        if (tracks.isEmpty()) return 0L
        var hash = tracks.size.toLong() * 31L
        val step = (tracks.size / 64).coerceAtLeast(1)
        var i = 0
        while (i < tracks.size) {
            val t = tracks[i]
            hash = hash * 31L + t.ratingKey.hashCode().toLong()
            hash = hash * 31L + t.artist.hashCode().toLong()
            hash = hash * 31L + t.genre.hashCode().toLong()
            hash = hash * 31L + t.year.toLong()
            if (t.isFavorite) hash += 17L
            i += step
        }
        return hash
    }

    /**
     * Computes a fingerprint of user listening habits (`TrackListeningHabitEntity`) to detect
     * when play completions, skips, or favorites have shifted enough to evolve the prompt.
     */
    fun computeHabitFingerprint(habits: List<TrackListeningHabitEntity>, favoriteCount: Int): Long {
        var hash = favoriteCount.toLong() * 131L + habits.size.toLong() * 17L
        val totalPlays = habits.sumOf { it.playCount + it.completionCount }
        val totalSkips = habits.sumOf { it.skipCount }
        // Quantize play/skip buckets so minor single-second ticks don't thrash, while every
        // meaningful play/skip/favorite milestone triggers prompt evolution.
        val playBucket = totalPlays / 3
        val skipBucket = totalSkips / 3
        hash = hash * 31L + playBucket
        hash = hash * 31L + skipBucket
        return hash
    }

    /**
     * Evaluates whether the cached [LibraryDistributionDigest] should evolve given the current
     * catalog, listening habits, and optional user query.
     *
     * Returns the specific [PromptEvolutionTrigger] if evolution is needed, or `null` if the
     * current digest is already up-to-date.
     */
    fun shouldEvolveDigest(
        previous: LibraryDistributionDigest?,
        tracks: List<Track>,
        habits: List<TrackListeningHabitEntity>,
        userQuery: String = ""
    ): PromptEvolutionTrigger? {
        if (previous == null) return PromptEvolutionTrigger.INITIAL_BOOTSTRAP
        val favCount = tracks.count { it.isFavorite }
        val currentCatFp = computeCatalogFingerprint(tracks)
        if (currentCatFp != previous.catalogFingerprint || tracks.size != previous.totalTracks) {
            return PromptEvolutionTrigger.CATALOG_SYNC_DELTA
        }
        val currentHabitFp = computeHabitFingerprint(habits, favCount)
        if (currentHabitFp != previous.habitFingerprint) {
            return PromptEvolutionTrigger.HABIT_AFFINITY_SHIFT
        }
        if (userQuery.isNotBlank()) {
            return PromptEvolutionTrigger.QUERY_CONTEXT_EXPANSION
        }
        return null
    }

    /**
     * Builds or evolves the [LibraryDistributionDigest] and its `CLDD/1` machine-readable
     * compressed representation.
     */
    fun evolveDistributionDigest(
        tracks: List<Track>,
        habits: List<TrackListeningHabitEntity> = emptyList(),
        userQuery: String = "",
        previousDigest: LibraryDistributionDigest? = null
    ): LibraryDistributionDigest {
        val trigger = shouldEvolveDigest(previousDigest, tracks, habits, userQuery)
            ?: previousDigest?.lastTrigger
            ?: PromptEvolutionTrigger.INITIAL_BOOTSTRAP

        val nextRevision = (previousDigest?.revision ?: 0) + 1
        val total = tracks.size
        val favCount = tracks.count { it.isFavorite }
        val catFp = computeCatalogFingerprint(tracks)
        val habitFp = computeHabitFingerprint(habits, favCount)

        if (total == 0) {
            val emptyClld = "CLDD/1|REV:$nextRevision|TRIG:${trigger.code}|N:0|MA:0%(0)"
            return LibraryDistributionDigest(
                revision = nextRevision,
                lastTrigger = trigger,
                catalogFingerprint = catFp,
                habitFingerprint = habitFp,
                totalTracks = 0,
                multiArtistTrackCount = 0,
                multiArtistRatioPercent = 0,
                genreDistribution = emptyList(),
                decadeDistribution = emptyList(),
                topArtistNodes = emptyList(),
                focusedArtistNodes = emptyList(),
                favoriteCount = 0,
                lowSkipGenres = emptyList(),
                compressedMachineReadableDigest = emptyClld,
                evolvedSystemPromptPreview = buildEvolvedSystemPrompt(emptyClld, userQuery),
                suggestedPrompts = defaultSuggestedPrompts(emptyList(), emptyList())
            )
        }

        val langTracks = SongLanguageDetector.enrichTracksWithLanguage(
            AlbumTrackDeduplicator.selectDefaultBestQualityTracks(tracks)
        )

        // 1. Analyze artist credits, genres, decades & language distribution across all tracks
        val displayByNormalized = HashMap<String, String>()
        val soloCountByArtist = HashMap<String, Int>()
        val collabCountByArtist = HashMap<String, Int>()
        val coArtistMatrix = HashMap<String, HashMap<String, Int>>()
        val genresByArtist = HashMap<String, HashMap<String, Int>>()
        val genreCounts = HashMap<String, Int>()
        val decadeCounts = HashMap<String, Int>()
        val languageCounts = HashMap<String, Int>()

        var multiArtistTracks = 0

        for (track in langTracks) {
            val breakdown = extractArtistCredits(track)
            if (breakdown.isMultiArtist) {
                multiArtistTracks++
            }

            // Genre bucket
            val cleanGenre = track.genre.trim().ifBlank { "Uncategorized" }
            if (!cleanGenre.equals("Uncategorized", ignoreCase = true)) {
                genreCounts[cleanGenre] = (genreCounts[cleanGenre] ?: 0) + 1
            }

            // Decade bucket
            if (track.year in 1920..2039) {
                val decade = "${(track.year / 10) * 10}s"
                decadeCounts[decade] = (decadeCounts[decade] ?: 0) + 1
            }

            // Language bucket
            val langCode = SongLanguageDetector.normalizeCode(track.languageCode)
            if (langCode.isNotBlank()) {
                val langDisplay = SongLanguageDetector.displayNameForCode(langCode)
                languageCounts[langDisplay] = (languageCounts[langDisplay] ?: 0) + 1
            }

            val keys = breakdown.normalizedKeys.toList()
            for (idx in breakdown.allArtists.indices) {
                val display = breakdown.allArtists[idx]
                val key = normalizeArtistKey(display)
                if (key.isBlank()) continue
                displayByNormalized.putIfAbsent(key, display)

                if (breakdown.isMultiArtist) {
                    collabCountByArtist[key] = (collabCountByArtist[key] ?: 0) + 1
                    val peerMap = coArtistMatrix.getOrPut(key) { HashMap() }
                    for (peerKey in keys) {
                        if (peerKey != key) {
                            peerMap[peerKey] = (peerMap[peerKey] ?: 0) + 1
                        }
                    }
                } else {
                    soloCountByArtist[key] = (soloCountByArtist[key] ?: 0) + 1
                }

                if (!cleanGenre.equals("Uncategorized", ignoreCase = true)) {
                    val gMap = genresByArtist.getOrPut(key) { HashMap() }
                    gMap[cleanGenre] = (gMap[cleanGenre] ?: 0) + 1
                }
            }
        }

        val multiArtistPercent = ((multiArtistTracks * 100.0) / total.toDouble()).roundToInt().coerceIn(0, 100)

        // 2. Build Genre & Decade percentages
        val totalCategorizedGenre = genreCounts.values.sum().coerceAtLeast(1)
        val topGenres = genreCounts.entries
            .sortedByDescending { it.value }
            .take(6)
            .map { (genre, count) ->
                genre to ((count * 100.0) / totalCategorizedGenre).roundToInt().coerceAtLeast(1)
            }

        val totalDatedTracks = decadeCounts.values.sum().coerceAtLeast(1)
        val topDecades = decadeCounts.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { (decade, count) ->
                decade to ((count * 100.0) / totalDatedTracks).roundToInt().coerceAtLeast(1)
            }

        // 3. Build ArtistDistributionNodes (including solo + multi-artist counts & top collaborators)
        val allArtistKeys = HashSet<String>().apply {
            addAll(soloCountByArtist.keys)
            addAll(collabCountByArtist.keys)
        }

        val allArtistNodes = allArtistKeys.map { key ->
            val solo = soloCountByArtist[key] ?: 0
            val collab = collabCountByArtist[key] ?: 0
            val peers = coArtistMatrix[key]?.entries
                ?.sortedByDescending { it.value }
                ?.take(4)
                ?.map { (peerKey, cnt) ->
                    (displayByNormalized[peerKey] ?: peerKey) to cnt
                }
                .orEmpty()
            val artistGenres = genresByArtist[key]?.entries
                ?.sortedByDescending { it.value }
                ?.take(2)
                ?.map { it.key }
                .orEmpty()
            ArtistDistributionNode(
                canonicalName = displayByNormalized[key] ?: key,
                normalizedKey = key,
                soloTrackCount = solo,
                multiArtistTrackCount = collab,
                topCollaborators = peers,
                primaryGenres = artistGenres
            )
        }.sortedWith(
            compareByDescending<ArtistDistributionNode> { it.totalTrackCount }
                .thenByDescending { it.multiArtistTrackCount }
                .thenBy { it.canonicalName }
        )

        val topArtistNodes = allArtistNodes.take(8)

        // 4. Analyze Listening Habits (low-skip genres & top affinity artists)
        val habitsByKey = habits.associateBy { it.ratingKey }
        val genreSkipStats = HashMap<String, Pair<Int, Int>>() // genre -> (plays, skips)
        for (track in tracks) {
            val h = habitsByKey[track.ratingKey] ?: continue
            val g = track.genre.trim()
            if (g.isNotBlank()) {
                val cur = genreSkipStats[g] ?: (0 to 0)
                genreSkipStats[g] = (cur.first + h.playCount + h.completionCount) to (cur.second + h.skipCount)
            }
        }
        val lowSkipGenres = genreSkipStats.entries
            .filter { it.value.first >= 2 }
            .sortedBy { (_, pair) -> pair.second.toDouble() / (pair.first + pair.second).coerceAtLeast(1) }
            .take(3)
            .map { it.key }
            .ifEmpty { topGenres.take(2).map { it.first } }

        // 5. Query-Contextual Focus: find any artists mentioned in `userQuery`
        val lowerQuery = userQuery.trim().lowercase(Locale.ROOT)
        val focusedArtists = if (lowerQuery.isNotBlank()) {
            allArtistNodes.filter { node ->
                lowerQuery.contains(node.normalizedKey) ||
                    (node.normalizedKey.length >= 4 && lowerQuery.split(Regex("""\W+""")).any { token ->
                        token.length >= 4 && node.normalizedKey.split(' ').contains(token)
                    })
            }.take(3)
        } else {
            emptyList()
        }

        // 6. Encode Machine-Readable Compressed Format (`CLDD/1`)
        val gDistStr = if (topGenres.isEmpty()) "Uncategorized:100%" else {
            topGenres.joinToString(",") { "${it.first}:${it.second}%" }
        }
        val eDistStr = if (topDecades.isEmpty()) "Unknown:100%" else {
            topDecades.joinToString(",") { "${it.first}:${it.second}%" }
        }
        val aDistStr = topArtistNodes.joinToString(";") { node ->
            val collabPeers = if (node.topCollaborators.isNotEmpty()) {
                "->" + node.topCollaborators.take(2).joinToString("+") { "${it.first}:${it.second}" }
            } else ""
            "${node.canonicalName}(s:${node.soloTrackCount},c:${node.multiArtistTrackCount}$collabPeers)"
        }
        val hHotStr = "fav:$favCount|lowSkip:${lowSkipGenres.joinToString(",").ifBlank { "any" }}"

        val qFocusLines = focusedArtists.map { node ->
            val peers = node.topCollaborators.joinToString(",") { "${it.first}(${it.second})" }.ifBlank { "none" }
            "Q_FOCUS:artist=\"${node.canonicalName}\"|total:${node.totalTrackCount}|solo:${node.soloTrackCount}|collab:${node.multiArtistTrackCount}|peers:$peers|policy:INCLUDE_SOLO_AND_MULTI_ARTIST_CREDITS"
        }

        val totalLangTracks = languageCounts.values.sum().coerceAtLeast(1)
        val topLanguages = languageCounts.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { (langName, count) ->
                langName to ((count * 100.0) / totalLangTracks).roundToInt().coerceAtLeast(1)
            }
        val lDistStr = if (topLanguages.isEmpty()) "Mixed" else {
            topLanguages.joinToString(",") { "${it.first}:${it.second}%" }
        }

        val compressedLines = mutableListOf(
            "CLDD/1|REV:$nextRevision|TRIG:${trigger.code}|N:$total|MA:$multiArtistPercent%($multiArtistTracks)",
            "G_DIST:$gDistStr",
            "E_DIST:$eDistStr",
            "L_DIST:$lDistStr",
            "A_DIST:$aDistStr",
            "H_HOT:$hHotStr"
        )
        compressedLines.addAll(qFocusLines)

        val compressedDigest = compressedLines.joinToString("\n")
        val evolvedPrompt = buildEvolvedSystemPrompt(compressedDigest, userQuery)
        val suggestions = defaultSuggestedPrompts(allArtistNodes, topGenres.map { it.first })

        return LibraryDistributionDigest(
            revision = nextRevision,
            lastTrigger = trigger,
            catalogFingerprint = catFp,
            habitFingerprint = habitFp,
            totalTracks = total,
            multiArtistTrackCount = multiArtistTracks,
            multiArtistRatioPercent = multiArtistPercent,
            genreDistribution = topGenres,
            decadeDistribution = topDecades,
            languageDistribution = topLanguages,
            topArtistNodes = topArtistNodes,
            focusedArtistNodes = focusedArtists,
            favoriteCount = favCount,
            lowSkipGenres = lowSkipGenres,
            compressedMachineReadableDigest = compressedDigest,
            evolvedSystemPromptPreview = evolvedPrompt,
            suggestedPrompts = suggestions
        )
    }

    /**
     * Constructs the evolved prompt sent to the configured OpenAI-compatible AI provider
     * embedding the `CLDD/1` compressed distribution digest and explicit multi-artist inclusion rules.
     */
    fun buildEvolvedSystemPrompt(compressedDigest: String, userQuery: String): String {
        val cleanQuery = userQuery.trim().ifBlank { "Create a balanced dynamic mix from my library" }
        return buildString {
            appendLine("SYSTEM: OpenAI-Compatible Music Curator (Schema: AI_FILTER/1)")
            appendLine("LIBRARY_DISTRIBUTION_DIGEST:")
            appendLine(compressedDigest)
            appendLine("CURATION_RULES:")
            appendLine("1. MULTI_ARTIST_INCLUSION: When a target artist is requested, include both SOLO tracks (s:N) AND MULTI-ARTIST / FEATURED collaborations (c:M) where the artist is lead, co-artist, or featured.")
            appendLine("2. COLLAB_BRIDGE: Use top collaborators (->Peer:Count) in A_DIST/Q_FOCUS as natural bridge tracks.")
            appendLine("3. DISTRIBUTION_CALIBRATION: Weight genres and decades proportionally to G_DIST and E_DIST unless the user query explicitly narrows them.")
            appendLine("4. LANGUAGE_FLOW: Respect L_DIST. Filter strictly when the user names a language (e.g., Hindi, Japanese, English); otherwise sequence multi-language mixes into cohesive 3-5 track same-language runs.")
            appendLine("USER_REQUEST: \"$cleanQuery\"")
        }.trim()
    }

    private fun defaultSuggestedPrompts(
        artistNodes: List<ArtistDistributionNode>,
        topGenres: List<String>
    ): List<String> {
        val prompts = mutableListOf<String>()
        // Prioritize an artist that has multi-artist collaborations to showcase multi-artist inclusion
        val collabArtist = artistNodes.firstOrNull { it.multiArtistTrackCount > 0 && it.soloTrackCount > 0 }
            ?: artistNodes.firstOrNull()
        if (collabArtist != null) {
            prompts.add("${collabArtist.canonicalName} solo + collaborations mix")
        }
        val secondArtist = artistNodes.getOrNull(1)
        if (secondArtist != null) {
            prompts.add("Best of ${secondArtist.canonicalName} & featured artists")
        }
        val topGenre = topGenres.firstOrNull()
        if (topGenre != null) {
            prompts.add("Late night $topGenre deep cuts & collaborations")
        } else {
            prompts.add("Late night atmospheric chill & collaborations")
        }
        prompts.add("High-affinity favorites & multi-artist essentials")
        return prompts.distinct().take(4)
    }

    /**
     * Generates a playable, distribution-aware dynamic playlist from a natural-language [userQuery],
     * automatically evolving the prompt context and considering both solo and multi-artist songs
     * for any matched artist.
     */
    fun generateDynamicPlaylistFromPrompt(
        userQuery: String,
        tracks: List<Track>,
        habits: List<TrackListeningHabitEntity> = emptyList(),
        previousDigest: LibraryDistributionDigest? = null,
        maxTracks: Int = 35
    ): GeneratedAiPlaylistResult {
        val curatedCatalog = SongLanguageDetector.enrichTracksWithLanguage(
            AlbumTrackDeduplicator.selectDefaultBestQualityTracks(tracks)
        )
        val evolvedDigest = evolveDistributionDigest(
            tracks = curatedCatalog,
            habits = habits,
            userQuery = userQuery,
            previousDigest = previousDigest
        )

        val cleanQuery = userQuery.trim().ifBlank {
            evolvedDigest.suggestedPrompts.firstOrNull() ?: "Dynamic Library Mix"
        }
        val lowerQuery = cleanQuery.lowercase(Locale.ROOT)
        val queryTokens = lowerQuery.split(Regex("""[^a-z0-9']+""")).filter { it.length >= 2 }

        // 1. Identify matched target artists (from focusedArtistNodes or token matching)
        val matchedArtistNodes = evolvedDigest.focusedArtistNodes.ifEmpty {
            // Check if any artist in the library matches tokens in the query
            val allNodes = evolvedDigest.topArtistNodes
            allNodes.filter { node ->
                lowerQuery.contains(node.normalizedKey) ||
                    node.normalizedKey.split(' ').any { part -> part.length >= 4 && part in queryTokens }
            }
        }
        val matchedArtistNames = matchedArtistNodes.map { it.canonicalName }
        val matchedCollaborators = matchedArtistNodes
            .flatMap { it.topCollaborators.map { peer -> peer.first } }
            .distinct()
            .take(6)

        // 2. Identify matched genres
        val distinctGenres = curatedCatalog.mapNotNull { it.genre.trim().takeIf { g -> g.isNotBlank() } }.distinct()
        val matchedGenres = distinctGenres.filter { genre ->
            val lg = genre.lowercase(Locale.ROOT)
            lowerQuery.contains(lg) || lg.split(Regex("""\W+""")).any { it.length >= 3 && it in queryTokens }
        }

        // 2b. Identify explicitly requested song languages (e.g. "Hindi", "Japanese", "Spanish", "English")
        val matchedLanguageCodes = SongLanguageDetector.extractRequestedLanguages(cleanQuery)
        val matchedLanguageNames = matchedLanguageCodes.map { SongLanguageDetector.displayNameForCode(it) }

        // 3. Identify matched decades / years (e.g. "90s", "1990s", "2020s", "80s", "2015")
        val matchedDecades = mutableListOf<Int>()
        Regex("""\b(19|20)(\d)0s?\b""").findAll(lowerQuery).forEach { m ->
            val decade = "${m.groupValues[1]}${m.groupValues[2]}0".toIntOrNull()
            if (decade != null) matchedDecades.add(decade)
        }
        Regex("""\b([6789]0)s\b""").findAll(lowerQuery).forEach { m ->
            val shortDecade = m.groupValues[1].toIntOrNull()
            if (shortDecade != null) matchedDecades.add(1900 + shortDecade)
        }
        Regex("""\b(00|10|20)s\b""").findAll(lowerQuery).forEach { m ->
            val shortDecade = m.groupValues[1].toIntOrNull()
            if (shortDecade != null) matchedDecades.add(2000 + shortDecade)
        }

        // 4. Mood / Intent keywords
        val wantsCollabFocus = queryTokens.any {
            it in setOf("collab", "collabs", "collaboration", "collaborations", "feat", "featured", "duet", "duets", "multi", "together", "friends")
        }
        val wantsFavorites = queryTokens.any {
            it in setOf("favorite", "favorites", "starred", "loved", "best", "top", "essential", "essentials", "hits")
        }
        val moodKeywords = queryTokens.filter {
            it in setOf(
                "chill", "late", "night", "acoustic", "upbeat", "workout", "energy", "focus",
                "ambient", "romantic", "party", "road", "trip", "deep", "cuts", "relax", "mellow"
            )
        }

        val multiArtistTargetShare = when {
            wantsCollabFocus -> 0.65
            matchedArtistNames.isNotEmpty() -> 0.40
            else -> (evolvedDigest.multiArtistRatioPercent / 100.0).coerceIn(0.15, 0.45)
        }

        val habitsByKey = habits.associateBy { it.ratingKey }

        // 5. Score every track using the evolved distribution rules & multi-artist participation
        data class ScoredCandidate(
            val track: Track,
            val breakdown: ArtistCreditBreakdown,
            val score: Double,
            val isTargetArtistMatch: Boolean,
            val isCollaboratorBridgeMatch: Boolean
        )

        val scoredCandidates = curatedCatalog.map { track ->
            val breakdown = extractArtistCredits(track)
            var score = 0.0
            var isTargetArtistMatch = false
            var isCollaboratorBridgeMatch = false

            // A. Target Artist Match (Solo + Multi-Artist Co-Artist + Title Featured)
            if (matchedArtistNames.isNotEmpty()) {
                val maxParticipation = matchedArtistNames.maxOf { target ->
                    artistParticipationScore(track, target)
                }
                if (maxParticipation > 0.0) {
                    isTargetArtistMatch = true
                    score += 65.0 * maxParticipation
                    // If user specifically asked for collaborations/features or multi-artist tracks,
                    // give an extra boost to multi-artist tracks for that artist.
                    if (breakdown.isMultiArtist) {
                        score += if (wantsCollabFocus) 22.0 else 12.0
                    }
                } else if (matchedCollaborators.any { peer -> matchesArtistCredit(track, peer) }) {
                    // Collaborator bridge track (a song by one of the target artist's frequent collaborators)
                    isCollaboratorBridgeMatch = true
                    score += 18.0
                }
            } else if (wantsCollabFocus && breakdown.isMultiArtist) {
                score += 35.0
            }

            // B. Genre Match
            if (matchedGenres.isNotEmpty()) {
                if (matchedGenres.any { it.equals(track.genre.trim(), ignoreCase = true) }) {
                    score += 28.0
                }
            } else if (track.genre.trim() in evolvedDigest.lowSkipGenres) {
                score += 6.0
            }

            // C. Decade / Era Match
            if (matchedDecades.isNotEmpty() && track.year > 0) {
                val trackDecade = (track.year / 10) * 10
                if (trackDecade in matchedDecades) {
                    score += 24.0
                } else if (matchedDecades.any { abs(it - trackDecade) <= 10 }) {
                    score += 8.0
                }
            }

            // C2. Explicit Language Match
            if (matchedLanguageCodes.isNotEmpty()) {
                val trackLang = SongLanguageDetector.normalizeCode(track.languageCode)
                if (trackLang.isNotBlank()) {
                    if (trackLang in matchedLanguageCodes) {
                        score += 42.0
                    } else {
                        score -= 22.0
                    }
                }
            }

            // D. Direct title / album keyword overlap
            val lowerTitle = track.title.lowercase(Locale.ROOT)
            val lowerAlbum = track.album.lowercase(Locale.ROOT)
            for (token in queryTokens) {
                if (token.length >= 3) {
                    if (lowerTitle.contains(token)) score += 7.0
                    if (lowerAlbum.contains(token)) score += 5.0
                }
            }

            // E. Favorites & Listening Habit Affinity
            if (track.isFavorite) {
                score += if (wantsFavorites) 24.0 else 10.0
            }
            val habit = habitsByKey[track.ratingKey]
            if (habit != null) {
                val plays = habit.playCount + habit.completionCount
                val skips = habit.skipCount
                if (plays > 0) {
                    score += (ln(plays.toDouble() + 1.0) * 4.5).coerceAtMost(14.0)
                }
                if (skips > plays) {
                    score -= ((skips - plays) * 4.0).coerceAtMost(18.0)
                }
            } else if (track.viewCount > 0) {
                score += (ln(track.viewCount.toDouble() + 1.0) * 2.5).coerceAtMost(8.0)
            }

            ScoredCandidate(
                track = track,
                breakdown = breakdown,
                score = score,
                isTargetArtistMatch = isTargetArtistMatch,
                isCollaboratorBridgeMatch = isCollaboratorBridgeMatch
            )
        }

        // 6. Select tracks ensuring both Solo AND Multi-Artist tracks are represented when an artist is targeted
        val selected = if (matchedArtistNames.isNotEmpty()) {
            val directMatches = scoredCandidates
                .filter { it.isTargetArtistMatch }
                .sortedByDescending { it.score }

            val soloMatches = directMatches.filter { !it.breakdown.isMultiArtist }
            val multiArtistMatches = directMatches.filter { it.breakdown.isMultiArtist }

            // Interleave solo and multi-artist tracks so multi-artist collaborations are guaranteed part of consideration
            val combinedArtistTracks = mutableListOf<ScoredCandidate>()
            var sIdx = 0
            var mIdx = 0
            while (combinedArtistTracks.size < maxTracks && (sIdx < soloMatches.size || mIdx < multiArtistMatches.size)) {
                // Take up to 2 solo tracks then 1 multi-artist track (or 1:1 when collab focus is requested)
                val soloBurst = if (wantsCollabFocus) 1 else 2
                repeat(soloBurst) {
                    if (sIdx < soloMatches.size && combinedArtistTracks.size < maxTracks) {
                        combinedArtistTracks.add(soloMatches[sIdx++])
                    }
                }
                if (mIdx < multiArtistMatches.size && combinedArtistTracks.size < maxTracks) {
                    combinedArtistTracks.add(multiArtistMatches[mIdx++])
                }
            }

            // If the target artist has fewer tracks than maxTracks, optionally pad with top collaborator bridge tracks
            if (combinedArtistTracks.size < maxTracks.coerceAtMost(15)) {
                val bridges = scoredCandidates
                    .filter { it.isCollaboratorBridgeMatch && it !in combinedArtistTracks }
                    .sortedByDescending { it.score }
                    .take((maxTracks - combinedArtistTracks.size).coerceAtMost(6))
                combinedArtistTracks.addAll(bridges)
            }
            combinedArtistTracks
        } else {
            scoredCandidates
                .sortedByDescending { it.score }
                .take(maxTracks)
        }

        val finalCandidates = if (selected.isNotEmpty()) {
            selected
        } else {
            scoredCandidates.sortedByDescending { it.score }.take(maxTracks)
        }

        val rawFinalTracks = finalCandidates.map { it.track }
        // Sequence multi-language AI playlists into natural 3-5 track same-language waves
        val finalTracks = SongLanguageDetector.applyLanguageMomentumSequencing(
            orderedTracks = rawFinalTracks,
            keepFirstTrackLocked = false,
            preferredStartLanguage = matchedLanguageCodes.firstOrNull().orEmpty(),
            minStreak = 3,
            maxStreak = 5,
            lookaheadWindow = 18
        )
        val soloCount = finalCandidates.count { !it.breakdown.isMultiArtist }
        val multiCount = finalCandidates.count { it.breakdown.isMultiArtist }
        val collaboratorsInMix = finalCandidates
            .filter { it.breakdown.isMultiArtist }
            .flatMap { it.breakdown.allArtists }
            .filterNot { artist -> matchedArtistNames.any { it.equals(artist, ignoreCase = true) } }
            .distinct()
            .take(6)

        val generatedTitle = when {
            matchedArtistNames.isNotEmpty() && multiCount > 0 ->
                "${matchedArtistNames.first()} • Solo & Collabs Mix"
            matchedArtistNames.isNotEmpty() ->
                "${matchedArtistNames.first()} • AI Spotlight Mix"
            matchedLanguageNames.isNotEmpty() && matchedGenres.isNotEmpty() ->
                "${matchedLanguageNames.first()} ${matchedGenres.first()} • AI Mix"
            matchedLanguageNames.isNotEmpty() ->
                "${matchedLanguageNames.first()} • AI Language Flow"
            matchedGenres.isNotEmpty() ->
                "${matchedGenres.first()} • AI Distribution Mix"
            wantsCollabFocus ->
                "Multi-Artist Collaborations Mix"
            else ->
                "AI Mix: ${cleanQuery.take(28)}"
        }

        val generatedDescription = buildString {
            append("${finalTracks.size} tracks ($soloCount solo, $multiCount multi-artist)")
            if (collaboratorsInMix.isNotEmpty()) {
                append(" • w/ ${collaboratorsInMix.take(3).joinToString(", ")}")
            }
            append(" • ${evolvedDigest.schemaVersion} rev ${evolvedDigest.revision}")
        }

        val filterSpec = EvolvedAiPlaylistFilterSpec(
            rawQuery = cleanQuery,
            title = generatedTitle,
            description = generatedDescription,
            matchedArtists = matchedArtistNames,
            matchedCollaborators = collaboratorsInMix,
            includeMultiArtistCredits = true,
            multiArtistTargetShare = multiArtistTargetShare,
            matchedGenres = matchedGenres,
            matchedDecades = matchedDecades,
            matchedLanguages = matchedLanguageNames,
            moodKeywords = moodKeywords,
            preferFavoritesAndLowSkip = wantsFavorites,
            compressedDigestHeader = evolvedDigest.compressedMachineReadableDigest,
            evolvedPromptUsed = evolvedDigest.evolvedSystemPromptPreview
        )

        val playlist = Playlist(
            id = "ai_on_demand_${abs(cleanQuery.hashCode())}_${evolvedDigest.revision}",
            title = generatedTitle,
            description = generatedDescription,
            trackCount = finalTracks.size,
            durationTotalMs = finalTracks.sumOf { it.durationMs },
            thumbUrl = finalTracks.firstOrNull()?.thumbUrl.orEmpty(),
            tracks = finalTracks,
            isAiGenerated = true,
            isSystemPlaylist = false,
            aiPrompt = cleanQuery,
            aiProviderLabel = "Local CLDD/1 Engine",
            updatedAtMs = System.currentTimeMillis()
        )

        return GeneratedAiPlaylistResult(
            playlist = playlist,
            filterSpec = filterSpec,
            digest = evolvedDigest,
            soloTrackCount = soloCount,
            multiArtistTrackCount = multiCount,
            participatingCollaborators = collaboratorsInMix,
            providerUsedLabel = "Local CLDD/1 Engine"
        )
    }

    /**
     * Applies a structured [aiPlan] returned by a user-configured OpenAI-compatible AI provider
     * to the local catalog while enforcing multi-artist inclusion and real track matching.
     */
    fun generateDynamicPlaylistFromAiPlan(
        userQuery: String,
        aiPlan: OpenAiPlaylistFilterPlan,
        providerLabel: String,
        tracks: List<Track>,
        habits: List<TrackListeningHabitEntity> = emptyList(),
        previousDigest: LibraryDistributionDigest? = null
    ): GeneratedAiPlaylistResult {
        val augmentedQuery = buildString {
            append(userQuery.trim())
            if (aiPlan.artists.isNotEmpty()) {
                append(' ')
                append(aiPlan.artists.joinToString(" "))
            }
            if (aiPlan.genres.isNotEmpty()) {
                append(' ')
                append(aiPlan.genres.joinToString(" "))
            }
            if (aiPlan.decades.isNotEmpty()) {
                append(' ')
                append(aiPlan.decades.joinToString(" ") { "${it}s" })
            }
            if (aiPlan.languages.isNotEmpty()) {
                append(' ')
                append(aiPlan.languages.joinToString(" "))
            }
            if (aiPlan.moodKeywords.isNotEmpty()) {
                append(' ')
                append(aiPlan.moodKeywords.joinToString(" "))
            }
            if (aiPlan.preferFavorites) {
                append(" favorites")
            }
            if (aiPlan.includeMultiArtistCredits) {
                append(" collaborations")
            }
        }.trim()

        val baseResult = generateDynamicPlaylistFromPrompt(
            userQuery = augmentedQuery.ifBlank { userQuery },
            tracks = tracks,
            habits = habits,
            previousDigest = previousDigest,
            maxTracks = aiPlan.maxTracks.coerceIn(5, 100)
        )

        val resolvedTitle = aiPlan.title.trim().takeIf { it.isNotBlank() }
            ?: baseResult.playlist.title
        val resolvedDescription = buildString {
            if (aiPlan.description.isNotBlank()) {
                append(aiPlan.description.trim())
                append(" • ")
            }
            append(baseResult.playlist.description)
            append(" • ")
            append(providerLabel)
        }

        val updatedPlaylist = baseResult.playlist.copy(
            id = "ai_on_demand_${abs((userQuery + resolvedTitle).hashCode())}_${baseResult.digest.revision}",
            title = resolvedTitle,
            description = resolvedDescription,
            isAiGenerated = true,
            aiPrompt = userQuery.trim(),
            aiProviderLabel = providerLabel,
            updatedAtMs = System.currentTimeMillis()
        )

        return baseResult.copy(
            playlist = updatedPlaylist,
            filterSpec = baseResult.filterSpec.copy(
                rawQuery = userQuery.trim(),
                title = resolvedTitle,
                description = resolvedDescription
            ),
            providerUsedLabel = providerLabel
        )
    }
}
