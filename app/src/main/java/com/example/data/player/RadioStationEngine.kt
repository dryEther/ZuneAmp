package com.example.data.player

import com.example.data.local.TrackListeningHabitEntity
import com.example.model.Album
import com.example.model.QuickMix
import com.example.model.Track
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * Curated, whole-library Radio Station & Artist Radio generator for ZuneAmp.
 *
 * Fixes the core failure modes of naive shuffle/mix synthesis:
 * 1. Samples across the ENTIRE library (never truncating to alphabetical A-only slices).
 * 2. Filters out unplayable stubs (`album_seed:`), tiny skits/intros/interludes (< 45s),
 *    spoken-word/audiobook/commentary items, strongly low-rated tracks, and heavily-skipped junk.
 * 3. Deduplicates identical songs across album/deluxe/greatest-hits editions by normalized
 *    `(baseTitle, primaryArtist)` while keeping the highest-affinity version.
 * 4. Builds musically cohesive radio flows using genre, era, language momentum, user taste
 *    affinity, and optional Plex/Local Sonic similarity neighbors, with strict artist & album
 *    spacing so one album never hijacks a station.
 */
object RadioStationEngine {

    private const val MIN_MUSIC_DURATION_MS = 45_000L
    private const val MAX_MUSIC_DURATION_MS = 1_200_000L // 20 min (filters audiobooks/full-set rips)

    private val NON_MUSIC_GENRE_TOKENS = listOf(
        "audiobook", "spoken", "podcast", "speech", "comedy",
        "sound effect", "soundtrack commentary", "interview", "talk", "news", "lecture"
    )

    private val JUNK_TITLE_EXACT = setOf(
        "intro", "outro", "skit", "interlude", "silence", "untitled",
        "track 01", "track 1", "commentary", "hidden track", "bonus skit"
    )

    private val EDITION_SUFFIX_REGEX = Regex(
        """\s*[\(\[](?:remaster(?:ed)?|deluxe|bonus|radio edit|single version|explicit|clean|album version|anniversary|\d{4}\s*remaster)[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val HYPHEN_EDITION_REGEX = Regex(
        """\s*-\s*(?:remaster(?:ed)?|deluxe|radio edit|single version|bonus track|\d{4}\s*remaster).*$""",
        RegexOption.IGNORE_CASE
    )

    private data class TasteProfile(
        val topArtists: Set<String>,
        val topGenres: Set<String>,
        val preferredLanguages: Set<String>,
        val medianYear: Int
    )

    private fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }.trim()

    private fun normalizeArtist(artist: String): String =
        artist.trim().lowercase(Locale.US)
            .substringBefore(" feat.")
            .substringBefore(" ft.")
            .substringBefore(" &")
            .substringBefore(",")
            .trim()

    private fun normalizeAlbum(album: String): String =
        album.trim().lowercase(Locale.US)

    private fun normalizeBaseTitle(title: String): String =
        title.trim()
            .replace(EDITION_SUFFIX_REGEX, "")
            .replace(HYPHEN_EDITION_REGEX, "")
            .lowercase(Locale.US)
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun songSignature(track: Track): String {
        val baseTitle = normalizeBaseTitle(track.title)
        val artist = normalizeArtist(track.artist)
        return if (baseTitle.isNotBlank() && artist.isNotBlank()) {
            "$artist||$baseTitle"
        } else {
            trackKey(track)
        }
    }

    /**
     * Returns true if [track] is a genuine, playable music track suitable for Radio Stations.
     */
    fun isRadioEligibleTrack(
        track: Track,
        habit: TrackListeningHabitEntity? = null
    ): Boolean {
        val key = trackKey(track)
        if (key.isBlank() || key.startsWith("album_seed:")) return false
        if (track.title.isBlank()) return false
        if (!track.isLocalDevice && track.streamUrl.isBlank() && key.startsWith("stub_")) return false

        // Filter out micro-clips/skits (< 45s) and long audiobooks/podcasts (> 20m) when duration is known
        if (track.durationMs in 1L until MIN_MUSIC_DURATION_MS) return false
        if (track.durationMs > MAX_MUSIC_DURATION_MS) return false

        // Filter out obvious spoken-word/podcast/audiobook genres
        val genreLower = track.genre.trim().lowercase(Locale.US)
        if (genreLower.isNotBlank() && NON_MUSIC_GENRE_TOKENS.any { genreLower.contains(it) }) {
            return false
        }

        // Filter out bare skit/intro/interlude titles
        val cleanTitle = normalizeBaseTitle(track.title)
        if (cleanTitle in JUNK_TITLE_EXACT) return false

        // Exclude tracks the user explicitly rated 1 star or repeatedly skipped without finishing
        val rating = com.example.model.PlexRating.normalizePlexRating(track.userRating)
        if (rating in 1f..3f) return false

        val plays = maxOf(track.viewCount, habit?.playCount ?: 0)
        val skips = maxOf(track.skipCount, habit?.skipCount ?: 0)
        val completions = habit?.completionCount ?: (plays - skips).coerceAtLeast(0)
        if (skips >= 3 && completions <= 1 && !track.isFavorite) return false

        return true
    }

    /**
     * Cleans and deduplicates a raw track pool, removing unplayable stubs, skits, low-rated/heavily-skipped
     * tracks, and duplicate album/greatest-hits copies of the same song.
     */
    fun filterAndDeduplicateMusicPool(
        tracks: List<Track>,
        habitsMap: Map<String, TrackListeningHabitEntity> = emptyMap()
    ): List<Track> {
        if (tracks.isEmpty()) return emptyList()
        val playable = tracks.filter { trk ->
            val key = trackKey(trk)
            key.isNotBlank() && !key.startsWith("album_seed:") && trk.title.isNotBlank()
        }
        if (playable.isEmpty()) return emptyList()

        val strictlyEligible = playable.filter { trk ->
            isRadioEligibleTrack(trk, habitsMap[trackKey(trk)])
        }
        val source = if (strictlyEligible.size >= 6 || strictlyEligible.size >= (playable.size / 2).coerceAtLeast(1)) {
            strictlyEligible
        } else {
            playable
        }

        // Deduplicate by songSignature keeping the highest-affinity (favorited / rated / most played) copy
        val bestBySignature = LinkedHashMap<String, Track>(source.size)
        for (trk in source) {
            val sig = songSignature(trk)
            val existing = bestBySignature[sig]
            if (existing == null || trackQualityRank(trk, habitsMap) > trackQualityRank(existing, habitsMap)) {
                bestBySignature[sig] = trk
            }
        }
        return bestBySignature.values.toList()
    }

    private fun trackQualityRank(
        track: Track,
        habitsMap: Map<String, TrackListeningHabitEntity>
    ): Int {
        val habit = habitsMap[trackKey(track)]
        var score = 0
        if (track.isFavorite) score += 50
        if (track.streamUrl.isNotBlank() || track.isLocalDevice) score += 20
        score += (com.example.model.PlexRating.normalizePlexRating(track.userRating) * 4f).toInt()
        score += maxOf(track.viewCount, habit?.playCount ?: 0).coerceAtMost(25)
        score -= maxOf(track.skipCount, habit?.skipCount ?: 0).coerceAtMost(10) * 4
        if (track.thumbUrl.isNotBlank()) score += 5
        if (track.genre.isNotBlank()) score += 3
        return score
    }

    private fun buildTasteProfile(
        pool: List<Track>,
        recentPlayed: List<Track>,
        favoriteTracks: List<Track>,
        habitsMap: Map<String, TrackListeningHabitEntity>
    ): TasteProfile {
        val affinityTracks = buildList {
            addAll(favoriteTracks)
            addAll(recentPlayed)
            pool.forEach { trk ->
                val habit = habitsMap[trackKey(trk)]
                val plays = maxOf(trk.viewCount, habit?.playCount ?: 0)
                val skips = maxOf(trk.skipCount, habit?.skipCount ?: 0)
                val rating = com.example.model.PlexRating.normalizePlexRating(trk.userRating)
                if (trk.isFavorite || rating >= 8f || (plays >= 2 && skips < plays)) {
                    add(trk)
                }
            }
        }.distinctBy { trackKey(it) }

        val artistCounts = HashMap<String, Int>()
        val genreCounts = HashMap<String, Int>()
        val langCounts = HashMap<String, Int>()
        val years = ArrayList<Int>()

        for (trk in affinityTracks) {
            val a = normalizeArtist(trk.artist)
            if (a.isNotBlank()) artistCounts[a] = (artistCounts[a] ?: 0) + 1
            val g = trk.genre.trim().lowercase(Locale.US)
            if (g.isNotBlank()) genreCounts[g] = (genreCounts[g] ?: 0) + 1
            val lang = SongLanguageDetector.normalizeCode(trk.languageCode)
                .ifBlank { SongLanguageDetector.detectLanguageCode(trk) }
            if (lang.isNotBlank() && lang != "unknown") {
                langCounts[lang] = (langCounts[lang] ?: 0) + 1
            }
            if (trk.year in 1950..2030) years.add(trk.year)
        }

        val topArtists = artistCounts.entries.sortedByDescending { it.value }.take(30).map { it.key }.toSet()
        val topGenres = genreCounts.entries.sortedByDescending { it.value }.take(8).map { it.key }.toSet()
        val preferredLanguages = langCounts.entries.sortedByDescending { it.value }.take(3).map { it.key }.toSet()
        val medianYear = if (years.isNotEmpty()) {
            years.sorted()[years.size / 2]
        } else {
            0
        }
        return TasteProfile(topArtists, topGenres, preferredLanguages, medianYear)
    }

    /**
     * Builds the full set of Home Radio Stations using the ENTIRE library catalog without
     * alphabetical bias, non-music junk, or skip-boosted garbage.
     */
    fun buildRadioStations(
        allTracks: List<Track>,
        recentAdded: List<Track> = emptyList(),
        recentPlayed: List<Track> = emptyList(),
        favoriteTracks: List<Track> = emptyList(),
        habitsMap: Map<String, TrackListeningHabitEntity> = emptyMap(),
        fallbackAlbums: List<Album> = emptyList(),
        seed: Long = System.nanoTime()
    ): List<QuickMix> {
        val random = Random(seed)

        // Merge across the ENTIRE catalog (never truncating to allTracks.take(600)!)
        val rawCombined = buildList(allTracks.size + recentAdded.size + recentPlayed.size + favoriteTracks.size) {
            addAll(allTracks)
            addAll(recentAdded)
            addAll(recentPlayed)
            addAll(favoriteTracks)
        }
        val cleanPool = filterAndDeduplicateMusicPool(rawCombined, habitsMap)

        if (cleanPool.isEmpty()) {
            // Preserve legacy album-only placeholder fallback ONLY when zero real tracks exist yet
            if (fallbackAlbums.isEmpty()) return emptyList()
            val albumSeedTracks = fallbackAlbums.take(35).mapIndexed { index, alb ->
                val albKey = alb.ratingKey.ifBlank { alb.id }
                Track(
                    id = "album_seed:$albKey",
                    ratingKey = "album_seed:$albKey",
                    parentRatingKey = albKey,
                    title = alb.title,
                    artist = alb.artist,
                    album = alb.title,
                    durationMs = 210_000L,
                    streamUrl = "",
                    thumbUrl = alb.thumbUrl,
                    year = alb.year,
                    genre = alb.genre,
                    trackIndex = index + 1,
                    addedAt = alb.addedAt,
                    lastViewedAt = alb.lastViewedAt
                )
            }
            return listOf(
                QuickMix(
                    id = "plex-smart-shuffle",
                    title = "Smart Shuffle Mix",
                    subtitle = "Syncing library tracks…",
                    colorPrimary = 0xFF9C27B0,
                    colorSecondary = 0xFFEC008C,
                    tracks = albumSeedTracks
                )
            )
        }

        val cleanRecentAdded = filterAndDeduplicateMusicPool(recentAdded, habitsMap)
        val cleanRecentPlayed = filterAndDeduplicateMusicPool(recentPlayed, habitsMap)
        val cleanFavorites = filterAndDeduplicateMusicPool(
            favoriteTracks + cleanPool.filter {
                it.isFavorite || com.example.model.PlexRating.normalizePlexRating(it.userRating) >= 8f
            },
            habitsMap
        )
        val taste = buildTasteProfile(cleanPool, cleanRecentPlayed, cleanFavorites, habitsMap)

        // Uniform whole-library working sample (up to 1,500 tracks across A..Z) for O(1)-fast scoring
        val workingSample = if (cleanPool.size > 1_500) {
            WholeLibrarySampler.sampleUniform(cleanPool, maxSample = 1_500, random = random)
        } else {
            cleanPool
        }

        val mixes = mutableListOf<QuickMix>()

        // 1. Library Radio — Cohesive Sonic/Genre/Era flow seeded from a strong track
        val libraryRadioTracks = buildCohesiveLibraryRadio(
            workingPool = workingSample,
            favorites = cleanFavorites,
            recentPlayed = cleanRecentPlayed,
            taste = taste,
            habitsMap = habitsMap,
            targetSize = 40,
            random = Random(seed xor 0x517CC1B727220A95L)
        )
        // 2. Smart Shuffle Mix — Balanced Favorites + Unplayed Taste Gems + Rediscovery (penalizes skipped junk!)
        val smartMixTracks = buildBalancedSmartMix(
            workingPool = workingSample,
            favorites = cleanFavorites,
            taste = taste,
            habitsMap = habitsMap,
            targetSize = 45,
            random = Random(seed xor 0x1A2B3C4D5E6F7788L)
        )

        mixes.add(
            QuickMix(
                id = "plex-smart-shuffle",
                title = "Smart Shuffle Mix",
                subtitle = "Favorites, fresh gems & cohesive flow across your library",
                colorPrimary = 0xFF9C27B0,
                colorSecondary = 0xFFEC008C,
                tracks = smartMixTracks.ifEmpty { libraryRadioTracks }
            )
        )

        val radioSeed = libraryRadioTracks.firstOrNull()
        val radioSubtitle = buildString {
            val g = radioSeed?.genre?.trim().orEmpty()
            if (g.isNotBlank()) {
                append("$g flow & matching vibes across your library")
            } else {
                append("Cohesive musical flow across your entire library")
            }
        }
        mixes.add(
            QuickMix(
                id = "plex-sonic-1",
                title = "Library Radio",
                subtitle = radioSubtitle,
                colorPrimary = 0xFFEC008C,
                colorSecondary = 0xFFFF5500,
                tracks = libraryRadioTracks
            )
        )

        // 3. Fresh Crates Radio — Newest arrivals de-clumped (max 2 per album, spaced by artist)
        val freshPool = cleanRecentAdded.ifEmpty {
            cleanPool.sortedByDescending { it.addedAt }.take(120)
        }
        val freshTracks = sequenceWithSpacing(
            candidates = freshPool,
            targetSize = 32,
            minArtistGap = 3,
            minAlbumGap = 3,
            maxPerAlbum = 2
        )
        if (freshTracks.isNotEmpty()) {
            mixes.add(
                QuickMix(
                    id = "plex-fresh-crates",
                    title = "Fresh Crates Radio",
                    subtitle = "Latest additions balanced across artists & albums",
                    colorPrimary = 0xFF1ED760,
                    colorSecondary = 0xFF0089FF,
                    tracks = freshTracks
                )
            )
        }

        // 4. Heavy Rotation — Genuinely played & completed favorites (never unplayed alphabetical junk)
        val playedCandidates = (cleanRecentPlayed + cleanPool.filter { trk ->
            val h = habitsMap[trackKey(trk)]
            maxOf(trk.viewCount, h?.playCount ?: 0) > 0 || maxOf(trk.lastViewedAt, h?.lastPlayedAt ?: 0L) > 0L
        }).distinctBy { trackKey(it) }
            .sortedByDescending { trk ->
                val h = habitsMap[trackKey(trk)]
                val plays = maxOf(trk.viewCount, h?.playCount ?: 0)
                val skips = maxOf(trk.skipCount, h?.skipCount ?: 0)
                val completions = h?.completionCount ?: (plays - skips).coerceAtLeast(0)
                val rating = com.example.model.PlexRating.normalizePlexRating(trk.userRating)
                (plays * 3.0) + (completions * 4.0) - (skips * 5.0) +
                    (if (trk.isFavorite) 18.0 else 0.0) +
                    (rating * 2.0) +
                    (if (maxOf(trk.lastViewedAt, h?.lastPlayedAt ?: 0L) > 0L) 6.0 else 0.0)
            }
        val heavyTracks = sequenceWithSpacing(
            candidates = playedCandidates.ifEmpty { cleanFavorites.ifEmpty { libraryRadioTracks } },
            targetSize = 32,
            minArtistGap = 3,
            minAlbumGap = 3,
            maxPerAlbum = 2
        )
        if (heavyTracks.isNotEmpty()) {
            mixes.add(
                QuickMix(
                    id = "plex-heavy-rotation",
                    title = "Heavy Rotation",
                    subtitle = "Your most-played & completed tracks",
                    colorPrimary = 0xFFFFA200,
                    colorSecondary = 0xFFE5A00D,
                    tracks = heavyTracks
                )
            )
        }

        // 5. Loved & Favorited Station (starred + 4-5★ tracks)
        if (cleanFavorites.isNotEmpty()) {
            val favShuffled = sequenceWithSpacing(
                candidates = cleanFavorites.shuffled(Random(seed xor 0x33445566L)),
                targetSize = 36,
                minArtistGap = 3,
                minAlbumGap = 2,
                maxPerAlbum = 3
            )
            mixes.add(
                QuickMix(
                    id = "plex-favorites-sonic",
                    title = "Loved & Favorited",
                    subtitle = "${cleanFavorites.size} starred & top-rated songs",
                    colorPrimary = 0xFFE91E63,
                    colorSecondary = 0xFFFF8A00,
                    tracks = favShuffled
                )
            )
        }

        // 6. Deep Cuts Radio — Unplayed / rarely heard gems matched to your taste across the WHOLE library
        val deepPool = workingSample.filter { trk ->
            val h = habitsMap[trackKey(trk)]
            val plays = maxOf(trk.viewCount, h?.playCount ?: 0)
            val skips = maxOf(trk.skipCount, h?.skipCount ?: 0)
            plays <= 1 && skips == 0
        }.ifEmpty { workingSample }
        val deepScored = deepPool.map { trk ->
            var score = random.nextDouble(0.0, 22.0)
            val artistNorm = normalizeArtist(trk.artist)
            val genreNorm = trk.genre.trim().lowercase(Locale.US)
            if (artistNorm in taste.topArtists) score += 26.0
            if (genreNorm.isNotBlank() && genreNorm in taste.topGenres) score += 20.0
            if (taste.medianYear > 0 && trk.year in (taste.medianYear - 8)..(taste.medianYear + 8)) score += 8.0
            val lang = SongLanguageDetector.normalizeCode(trk.languageCode)
                .ifBlank { SongLanguageDetector.detectLanguageCode(trk) }
            if (lang in taste.preferredLanguages) score += 10.0
            trk to score
        }.sortedByDescending { it.second }.map { it.first }

        val deepCuts = sequenceWithSpacing(
            candidates = deepScored,
            targetSize = 32,
            minArtistGap = 4,
            minAlbumGap = 3,
            maxPerAlbum = 2
        )
        if (deepCuts.size >= 3) {
            mixes.add(
                QuickMix(
                    id = "plex-deep-cuts",
                    title = "Deep Cuts Radio",
                    subtitle = "Unheard album tracks matched to your taste",
                    colorPrimary = 0xFF00B4D8,
                    colorSecondary = 0xFF7209B7,
                    tracks = deepCuts
                )
            )
        }

        return mixes
    }

    /**
     * Builds an authentic Plexamp-style Artist Radio queue blending [artistName]'s best tracks
     * with sonically similar neighbors ([sonicNeighbors]) and genre/era-matched peers from [fullCatalog].
     */
    fun buildArtistRadioQueue(
        artistName: String,
        artistTracks: List<Track>,
        sonicNeighbors: List<Track> = emptyList(),
        fullCatalog: List<Track> = emptyList(),
        habitsMap: Map<String, TrackListeningHabitEntity> = emptyMap(),
        targetSize: Int = 36,
        seed: Long = System.nanoTime()
    ): List<Track> {
        val random = Random(seed)
        val normTarget = normalizeArtist(artistName)

        val cleanArtistTracks = filterAndDeduplicateMusicPool(artistTracks, habitsMap)
            .sortedByDescending { trk ->
                trackQualityRank(trk, habitsMap) + random.nextInt(0, 22)
            }
        if (cleanArtistTracks.isEmpty()) return emptyList()

        val artistKeys = cleanArtistTracks.mapTo(HashSet()) { trackKey(it) }
        val artistGenres = cleanArtistTracks.map { it.genre.trim().lowercase(Locale.US) }
            .filter { it.isNotBlank() }.toSet()
        val artistYears = cleanArtistTracks.mapNotNull { it.year.takeIf { y -> y in 1950..2030 } }
        val medianArtistYear = if (artistYears.isNotEmpty()) artistYears.sorted()[artistYears.size / 2] else 0
        val artistLangs = cleanArtistTracks.map {
            SongLanguageDetector.normalizeCode(it.languageCode)
                .ifBlank { SongLanguageDetector.detectLanguageCode(it) }
        }.filter { it.isNotBlank() && it != "unknown" }.toSet()

        // 1. Sonic neighbors first (excluding duplicates of seed artist)
        val cleanSonicNeighbors = filterAndDeduplicateMusicPool(sonicNeighbors, habitsMap)
            .filterNot { trackKey(it) in artistKeys || normalizeArtist(it.artist) == normTarget }

        // 2. Genre / era / language peers from catalog when sonic neighbors are sparse
        val peerPool = if (cleanSonicNeighbors.size < targetSize / 2 && fullCatalog.isNotEmpty()) {
            val sample = if (fullCatalog.size > 1_200) {
                WholeLibrarySampler.sampleUniform(fullCatalog, 1_200, random)
            } else {
                fullCatalog
            }
            filterAndDeduplicateMusicPool(sample, habitsMap)
                .filterNot { trackKey(it) in artistKeys || normalizeArtist(it.artist) == normTarget }
                .mapNotNull { trk ->
                    var affinity = 0.0
                    val g = trk.genre.trim().lowercase(Locale.US)
                    if (g.isNotBlank() && g in artistGenres) affinity += 40.0
                    if (medianArtistYear > 0 && trk.year in 1950..2030) {
                        val delta = abs(trk.year - medianArtistYear)
                        when {
                            delta <= 4 -> affinity += 22.0
                            delta <= 8 -> affinity += 12.0
                            delta <= 14 -> affinity += 4.0
                        }
                    }
                    val lang = SongLanguageDetector.normalizeCode(trk.languageCode)
                        .ifBlank { SongLanguageDetector.detectLanguageCode(trk) }
                    if (artistLangs.isNotEmpty() && lang in artistLangs) affinity += 14.0
                    if (affinity >= 18.0) {
                        trk to (affinity + random.nextDouble(0.0, 14.0))
                    } else {
                        null
                    }
                }
                .sortedByDescending { it.second }
                .map { it.first }
        } else {
            emptyList()
        }

        val combinedNeighbors = (cleanSonicNeighbors + peerPool).distinctBy { songSignature(it) }
        val spacedNeighbors = sequenceWithSpacing(
            candidates = combinedNeighbors,
            targetSize = targetSize,
            minArtistGap = 3,
            minAlbumGap = 2,
            maxPerAlbum = 2
        )

        // Interleave: open with the seed artist's signature track, then alternate ~1 seed track per 1-2 neighbor tracks
        val output = ArrayList<Track>(targetSize)
        val usedSigs = HashSet<String>()
        var aIdx = 0
        var nIdx = 0

        fun addIfNew(track: Track): Boolean {
            if (output.size >= targetSize) return false
            val sig = songSignature(track)
            if (!usedSigs.add(sig)) return false
            output.add(track)
            return true
        }

        while (output.size < targetSize && (aIdx < cleanArtistTracks.size || nIdx < spacedNeighbors.size)) {
            if (aIdx < cleanArtistTracks.size) {
                addIfNew(cleanArtistTracks[aIdx++])
            }
            if (nIdx < spacedNeighbors.size) {
                addIfNew(spacedNeighbors[nIdx++])
            }
            if (nIdx < spacedNeighbors.size && output.size >= 3) {
                addIfNew(spacedNeighbors[nIdx++])
            }
        }
        return output
    }

    private fun buildCohesiveLibraryRadio(
        workingPool: List<Track>,
        favorites: List<Track>,
        recentPlayed: List<Track>,
        taste: TasteProfile,
        habitsMap: Map<String, TrackListeningHabitEntity>,
        targetSize: Int,
        random: Random
    ): List<Track> {
        if (workingPool.isEmpty()) return emptyList()

        // Pick a strong seed track from favorites / completed / well-rated songs so the station has a great vibe
        val seedCandidates = (favorites + recentPlayed + workingPool.filter { trk ->
            val h = habitsMap[trackKey(trk)]
            val skips = maxOf(trk.skipCount, h?.skipCount ?: 0)
            skips == 0 && (trk.genre.isNotBlank() || trk.year in 1950..2030)
        }).distinctBy { trackKey(it) }.ifEmpty { workingPool }

        val seedTrack = seedCandidates[random.nextInt(minOf(seedCandidates.size, 32))]
        val seedGenre = seedTrack.genre.trim().lowercase(Locale.US)
        val seedYear = seedTrack.year
        val seedLang = SongLanguageDetector.normalizeCode(seedTrack.languageCode)
            .ifBlank { SongLanguageDetector.detectLanguageCode(seedTrack) }

        val scored = workingPool.filterNot { trackKey(it) == trackKey(seedTrack) }.map { trk ->
            val h = habitsMap[trackKey(trk)]
            val plays = maxOf(trk.viewCount, h?.playCount ?: 0)
            val skips = maxOf(trk.skipCount, h?.skipCount ?: 0)
            val rating = com.example.model.PlexRating.normalizePlexRating(trk.userRating)

            var score = random.nextDouble(0.0, 22.0)
            val g = trk.genre.trim().lowercase(Locale.US)
            if (seedGenre.isNotBlank() && g == seedGenre) {
                score += 36.0
            } else if (seedGenre.isNotBlank() && g.isNotBlank() && (g.contains(seedGenre) || seedGenre.contains(g))) {
                score += 24.0
            } else if (g.isNotBlank() && g in taste.topGenres) {
                score += 12.0
            }

            if (seedYear in 1950..2030 && trk.year in 1950..2030) {
                val delta = abs(trk.year - seedYear)
                when {
                    delta <= 4 -> score += 18.0
                    delta <= 9 -> score += 10.0
                    delta <= 15 -> score += 4.0
                }
            }

            val lang = SongLanguageDetector.normalizeCode(trk.languageCode)
                .ifBlank { SongLanguageDetector.detectLanguageCode(trk) }
            if (seedLang.isNotBlank() && seedLang != "unknown" && lang == seedLang) {
                score += 18.0
            }

            if (trk.isFavorite) score += 14.0
            if (rating >= 8f) score += 12.0
            if (plays in 1..6 && skips == 0) score += 8.0
            if (skips >= 2) score -= (skips * 12.0)

            trk to score
        }.sortedByDescending { it.second }.map { it.first }

        val tail = sequenceWithSpacing(
            candidates = scored,
            targetSize = (targetSize - 1).coerceAtLeast(0),
            minArtistGap = 4,
            minAlbumGap = 3,
            maxPerAlbum = 2,
            initialArtists = listOf(normalizeArtist(seedTrack.artist)),
            initialAlbums = listOf(normalizeAlbum(seedTrack.album))
        )
        return listOf(seedTrack) + tail
    }

    private fun buildBalancedSmartMix(
        workingPool: List<Track>,
        favorites: List<Track>,
        taste: TasteProfile,
        habitsMap: Map<String, TrackListeningHabitEntity>,
        targetSize: Int,
        random: Random
    ): List<Track> {
        if (workingPool.isEmpty()) return emptyList()

        val scored = workingPool.map { trk ->
            val h = habitsMap[trackKey(trk)]
            val plays = maxOf(trk.viewCount, h?.playCount ?: 0)
            val skips = maxOf(trk.skipCount, h?.skipCount ?: 0)
            val completions = h?.completionCount ?: (plays - skips).coerceAtLeast(0)
            val rating = com.example.model.PlexRating.normalizePlexRating(trk.userRating)

            // Balanced affinity: reward favorites, completions, and unplayed taste-aligned gems;
            // NEVER reward heavily-skipped junk!
            var score = random.nextDouble(0.0, 28.0)
            if (trk.isFavorite) score += 26.0
            score += when {
                rating >= 9f -> 24.0
                rating >= 8f -> 16.0
                rating >= 6f -> 6.0
                else -> 0.0
            }
            if (completions >= 2) score += 14.0
            if (plays == 0) score += 16.0 // Fresh discovery across entire catalog
            if (plays in 1..2 && skips == 0) score += 12.0
            if (skips > 0) score -= (skips * 14.0) // Penalize skipped tracks so bad tracks stay buried

            val artistNorm = normalizeArtist(trk.artist)
            val genreNorm = trk.genre.trim().lowercase(Locale.US)
            if (artistNorm in taste.topArtists) score += 14.0
            if (genreNorm.isNotBlank() && genreNorm in taste.topGenres) score += 12.0

            trk to score
        }.sortedByDescending { it.second }.map { it.first }

        val spaced = sequenceWithSpacing(
            candidates = (favorites.shuffled(random).take(6) + scored).distinctBy { songSignature(it) },
            targetSize = targetSize,
            minArtistGap = 4,
            minAlbumGap = 3,
            maxPerAlbum = 2
        )

        return SongLanguageDetector.applyLanguageMomentumSequencing(
            orderedTracks = SongLanguageDetector.enrichTracksWithLanguage(spaced),
            keepFirstTrackLocked = false,
            preferredStartLanguage = taste.preferredLanguages.firstOrNull().orEmpty(),
            minStreak = 3,
            maxStreak = 6
        )
    }

    /**
     * Sequences tracks while enforcing artist gap, album gap, and per-album cap so no single
     * artist or freshly imported album monopolizes a radio station.
     */
    fun sequenceWithSpacing(
        candidates: List<Track>,
        targetSize: Int,
        minArtistGap: Int = 4,
        minAlbumGap: Int = 3,
        maxPerAlbum: Int = 2,
        initialArtists: List<String> = emptyList(),
        initialAlbums: List<String> = emptyList()
    ): List<Track> {
        if (candidates.isEmpty() || targetSize <= 0) return emptyList()

        val remaining = candidates.toMutableList()
        val output = ArrayList<Track>(minOf(targetSize, candidates.size))
        val recentArtists = ArrayDeque<String>().apply { initialArtists.filter { it.isNotBlank() }.forEach { addLast(it) } }
        val recentAlbums = ArrayDeque<String>().apply { initialAlbums.filter { it.isNotBlank() }.forEach { addLast(it) } }
        val albumCounts = HashMap<String, Int>()
        initialAlbums.filter { it.isNotBlank() }.forEach { albumCounts[it] = (albumCounts[it] ?: 0) + 1 }

        while (output.size < targetSize && remaining.isNotEmpty()) {
            // Pass 1: satisfies artist gap, album gap, and per-album cap
            var pickIdx = remaining.indexOfFirst { cand ->
                val a = normalizeArtist(cand.artist)
                val alb = normalizeAlbum(cand.album)
                val artistOk = a.isBlank() || a !in recentArtists
                val albumOk = alb.isBlank() || (alb !in recentAlbums && (albumCounts[alb] ?: 0) < maxPerAlbum)
                artistOk && albumOk
            }
            // Pass 2: relax per-album cap if small library, still enforce artist gap
            if (pickIdx < 0) {
                pickIdx = remaining.indexOfFirst { cand ->
                    val a = normalizeArtist(cand.artist)
                    a.isBlank() || a !in recentArtists
                }
            }
            // Pass 3: last resort for tiny single-artist libraries
            if (pickIdx < 0) pickIdx = 0

            val chosen = remaining.removeAt(pickIdx)
            output.add(chosen)
            val a = normalizeArtist(chosen.artist)
            val alb = normalizeAlbum(chosen.album)
            if (a.isNotBlank()) {
                recentArtists.addLast(a)
                while (recentArtists.size > minArtistGap) recentArtists.removeFirst()
            }
            if (alb.isNotBlank()) {
                albumCounts[alb] = (albumCounts[alb] ?: 0) + 1
                recentAlbums.addLast(alb)
                while (recentAlbums.size > minAlbumGap) recentAlbums.removeFirst()
            }
        }
        return output
    }
}
