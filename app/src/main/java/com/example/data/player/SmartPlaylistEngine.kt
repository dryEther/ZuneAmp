package com.example.data.player

import com.example.data.local.PlayHistoryEntity
import com.example.data.remote.FreshReleaseEntry
import com.example.data.remote.OpenMusicIntelligenceClient
import com.example.model.GenerativeArtArchetype
import com.example.model.GenerativeCoverSpec
import com.example.model.SmartPlaylistBundle
import com.example.model.SmartPlaylistKind
import com.example.model.TimeOfDayBucket
import com.example.model.Track
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/**
 * Pure, deterministic + intelligence-enriched Spotify-style Smart Playlist engine.
 *
 * Combines:
 * 1. **Plex Sonic Analysis** nearest-neighbor pools ([sonicNeighborsBySeed]) when available.
 * 2. **Zero-setup ListenBrainz & MusicBrainz** fresh releases ([freshReleases]) and similar artists
 *    ([similarArtistsBySeed]).
 * 3. **On-device listening intelligence** (play history, favorites, skip avoidance, addedAt recency,
 *    time-of-day heuristics, and strict artist-spacing diversity).
 */
object SmartPlaylistEngine {

    private const val STALE_AFTER_MS = 6L * 60L * 60L * 1000L // 6 hours
    private const val DEFAULT_PLAYLIST_SIZE = 28

    /**
     * Returns true if existing auto-updating mixes should be regenerated due to:
     * - Empty cache
     * - Time-of-day window transition (e.g. Morning -> Afternoon -> Golden Hour -> Late Night)
     * - Library track count change (e.g. after delta sync or new albums imported)
     * - Staleness (> 6 hours since last generation)
     */
    fun needsAutoRefresh(
        existing: List<SmartPlaylistBundle>,
        currentHour24: Int,
        lastLibraryTrackCount: Int,
        currentLibraryTrackCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (existing.isEmpty()) return currentLibraryTrackCount > 0
        if (currentLibraryTrackCount <= 0) return false
        val currentBucket = TimeOfDayBucket.fromHourOfDay(currentHour24)
        val timeOfDayMix = existing.firstOrNull { it.kind == SmartPlaylistKind.TIME_OF_DAY }
            ?: return true
        if (timeOfDayMix.timeBucket != currentBucket) return true
        if (abs(currentLibraryTrackCount - lastLibraryTrackCount) >= 1) return true
        if (nowMs - timeOfDayMix.generatedAtMs >= STALE_AFTER_MS) return true
        return false
    }

    /**
     * Builds the complete set of living Smart Playlists for the user's current library and time of day.
     */
    fun buildSmartPlaylists(
        allTracks: List<Track>,
        recentlyAddedTracks: List<Track> = emptyList(),
        playHistory: List<PlayHistoryEntity> = emptyList(),
        favoriteTracks: List<Track> = emptyList(),
        sonicNeighborsBySeed: Map<String, List<Track>> = emptyMap(),
        similarArtistsBySeed: Map<String, List<String>> = emptyMap(),
        freshReleases: List<FreshReleaseEntry> = emptyList(),
        currentHour24: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
        nowMs: Long = System.currentTimeMillis()
    ): List<SmartPlaylistBundle> {
        if (allTracks.isEmpty()) return emptyList()

        val timeBucket = TimeOfDayBucket.fromHourOfDay(currentHour24)
        val trackByKey = LinkedHashMap<String, Track>(allTracks.size)
        allTracks.forEach { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            if (key.isNotBlank()) trackByKey.putIfAbsent(key, trk)
        }

        val favoriteKeys = favoriteTracks.map { it.ratingKey.ifBlank { it.id } }.toSet()
        val recentHistoryKeys = playHistory.take(40).map { it.ratingKey }.toSet()
        val allSonicNeighbors = sonicNeighborsBySeed.values
            .flatten()
            .mapNotNull { candidate ->
                val key = candidate.ratingKey.ifBlank { candidate.id }
                trackByKey[key] ?: candidate
            }
            .distinctBy { it.ratingKey.ifBlank { it.id } }

        val similarArtistSet = similarArtistsBySeed.values
            .flatten()
            .map { OpenMusicIntelligenceClient.normalizeArtistForMatch(it) }
            .filter { it.isNotBlank() }
            .toSet()

        val favoriteArtistSet = buildSet {
            favoriteTracks.forEach { add(OpenMusicIntelligenceClient.normalizeArtistForMatch(it.artist)) }
            playHistory.take(30).forEach { add(OpenMusicIntelligenceClient.normalizeArtistForMatch(it.artist)) }
        }.filter { it.isNotBlank() }.toSet()

        val hasPlexSonic = allSonicNeighbors.isNotEmpty()
        val hasListenBrainz = similarArtistSet.isNotEmpty() || freshReleases.isNotEmpty()
        val intelligenceSource = when {
            hasPlexSonic && hasListenBrainz -> "PLEX SONIC + LISTENBRAINZ"
            hasPlexSonic -> "PLEX SONIC"
            hasListenBrainz -> "LISTENBRAINZ + LOCAL"
            else -> "LOCAL SONIC ENGINE"
        }

        val daySeed = nowMs / (24L * 60L * 60L * 1000L)
        val bundles = mutableListOf<SmartPlaylistBundle>()

        // 1. Time-of-Day Dynamic Flow
        val timeOfDayTracks = buildTimeOfDayTracks(
            allTracks = allTracks,
            playHistory = playHistory,
            favoriteKeys = favoriteKeys,
            sonicNeighbors = allSonicNeighbors,
            timeBucket = timeBucket,
            daySeed = daySeed
        )
        if (timeOfDayTracks.isNotEmpty()) {
            val anchorArtists = timeOfDayTracks.map { it.artist }.distinct().take(3).joinToString(", ")
            bundles.add(
                SmartPlaylistBundle(
                    id = "${SmartPlaylistKind.TIME_OF_DAY.idPrefix}-${timeBucket.id}",
                    kind = SmartPlaylistKind.TIME_OF_DAY,
                    title = timeBucket.mixTitle,
                    subtitle = timeBucket.mixSubtitle,
                    reasonLine = buildString {
                        append("Auto-tuned for ${timeBucket.name.lowercase(Locale.US).replace('_', ' ')}")
                        if (anchorArtists.isNotBlank()) append(" • Featuring $anchorArtists")
                        if (hasPlexSonic) append(" • Bridged via Plex Sonic")
                    },
                    sourceBadge = timeBucket.shortBadge,
                    timeBucket = timeBucket,
                    generatedAtMs = nowMs,
                    tracks = timeOfDayTracks,
                    coverSpec = buildGenerativeCoverSpec(
                        seedKey = "${SmartPlaylistKind.TIME_OF_DAY.idPrefix}:${timeBucket.id}:$daySeed",
                        archetype = GenerativeArtArchetype.SOLAR_HORIZON,
                        primaryHex = timeBucket.primaryHex,
                        secondaryHex = timeBucket.secondaryHex,
                        tertiaryHex = timeBucket.tertiaryHex,
                        accentHex = timeBucket.accentHex,
                        title = timeBucket.mixTitle,
                        badge = timeBucket.shortBadge,
                        tracks = timeOfDayTracks
                    )
                )
            )
        }

        // 2. Release Radar / Fresh Drops
        val (releaseRadarTracks, matchedReleaseHighlights) = buildReleaseRadarTracks(
            allTracks = allTracks,
            recentlyAddedTracks = recentlyAddedTracks,
            favoriteArtists = favoriteArtistSet,
            similarArtists = similarArtistSet,
            freshReleases = freshReleases,
            nowMs = nowMs
        )
        if (releaseRadarTracks.isNotEmpty()) {
            val sourceLabel = if (matchedReleaseHighlights.isNotEmpty()) {
                "FRESH DROPS • LISTENBRAINZ"
            } else {
                "FRESH DROPS • PLEX"
            }
            val reason = if (matchedReleaseHighlights.isNotEmpty()) {
                "Matched ${matchedReleaseHighlights.size} ListenBrainz fresh releases + your newest Plex imports"
            } else {
                "Latest imports & recent-year releases aligned with your favorite artists"
            }
            bundles.add(
                SmartPlaylistBundle(
                    id = SmartPlaylistKind.RELEASE_RADAR.idPrefix,
                    kind = SmartPlaylistKind.RELEASE_RADAR,
                    title = "release radar",
                    subtitle = "New drops & recent additions matched to your taste",
                    reasonLine = reason,
                    sourceBadge = sourceLabel,
                    timeBucket = timeBucket,
                    generatedAtMs = nowMs,
                    tracks = releaseRadarTracks,
                    freshReleaseHighlights = matchedReleaseHighlights,
                    coverSpec = buildGenerativeCoverSpec(
                        seedKey = "${SmartPlaylistKind.RELEASE_RADAR.idPrefix}:$daySeed:${releaseRadarTracks.size}",
                        archetype = GenerativeArtArchetype.PRISM_RIBBONS,
                        primaryHex = 0xFF1ED760,
                        secondaryHex = 0xFF00B4D8,
                        tertiaryHex = 0xFF06D6A0,
                        accentHex = 0xFFA7F3D0,
                        title = "release radar",
                        badge = "AUTO • FRESH DROPS",
                        tracks = releaseRadarTracks
                    )
                )
            )
        }

        // 3. Sonic Discovery (Unplayed / low-play gems near favorites via Plex Sonic + ListenBrainz)
        val discoveryTracks = buildSonicDiscoveryTracks(
            allTracks = allTracks,
            recentHistoryKeys = recentHistoryKeys,
            favoriteKeys = favoriteKeys,
            sonicNeighbors = allSonicNeighbors,
            similarArtists = similarArtistSet,
            favoriteArtists = favoriteArtistSet,
            daySeed = daySeed
        )
        if (discoveryTracks.isNotEmpty()) {
            val matchedSimilarCount = discoveryTracks.count {
                similarArtistSet.contains(OpenMusicIntelligenceClient.normalizeArtistForMatch(it.artist))
            }
            val reason = when {
                hasPlexSonic && matchedSimilarCount > 0 ->
                    "Underplayed library gems selected via Plex Sonic similarity & $matchedSimilarCount ListenBrainz artist links"
                hasPlexSonic ->
                    "Deep cuts acoustically nearest to your favorites via Plex Sonic Analysis"
                matchedSimilarCount > 0 ->
                    "Underplayed tracks from artists linked to your favorites via ListenBrainz"
                else ->
                    "Unplayed & rarely spun cuts across your library matching your favorite eras and genres"
            }
            bundles.add(
                SmartPlaylistBundle(
                    id = SmartPlaylistKind.SONIC_DISCOVERY.idPrefix,
                    kind = SmartPlaylistKind.SONIC_DISCOVERY,
                    title = "sonic discovery",
                    subtitle = "Hidden gems & acoustic neighbors you haven't spun lately",
                    reasonLine = reason,
                    sourceBadge = intelligenceSource,
                    timeBucket = timeBucket,
                    generatedAtMs = nowMs,
                    tracks = discoveryTracks,
                    coverSpec = buildGenerativeCoverSpec(
                        seedKey = "${SmartPlaylistKind.SONIC_DISCOVERY.idPrefix}:$daySeed",
                        archetype = GenerativeArtArchetype.ORBITAL_MESH,
                        primaryHex = 0xFFEC008C,
                        secondaryHex = 0xFF7B2CBF,
                        tertiaryHex = 0xFF00D4FF,
                        accentHex = 0xFFFF99C8,
                        title = "sonic discovery",
                        badge = if (hasPlexSonic) "PLEX SONIC" else "DISCOVERY",
                        tracks = discoveryTracks
                    )
                )
            )
        }

        // 4. On Repeat
        val onRepeatTracks = buildOnRepeatTracks(
            allTracks = allTracks,
            playHistory = playHistory,
            favoriteTracks = favoriteTracks,
            sonicNeighbors = allSonicNeighbors
        )
        if (onRepeatTracks.isNotEmpty()) {
            bundles.add(
                SmartPlaylistBundle(
                    id = SmartPlaylistKind.ON_REPEAT.idPrefix,
                    kind = SmartPlaylistKind.ON_REPEAT,
                    title = "on repeat",
                    subtitle = "Your heavy rotation woven with close sonic companions",
                    reasonLine = "Built from your most-played tracks, hearts, and nearest acoustic companions",
                    sourceBadge = "HEAVY ROTATION",
                    timeBucket = timeBucket,
                    generatedAtMs = nowMs,
                    tracks = onRepeatTracks,
                    coverSpec = buildGenerativeCoverSpec(
                        seedKey = "${SmartPlaylistKind.ON_REPEAT.idPrefix}:$daySeed",
                        archetype = GenerativeArtArchetype.TOPOGRAPHIC_WAVE,
                        primaryHex = 0xFFFF5500,
                        secondaryHex = 0xFFFFA200,
                        tertiaryHex = 0xFFEC008C,
                        accentHex = 0xFFFFD166,
                        title = "on repeat",
                        badge = "ON REPEAT",
                        tracks = onRepeatTracks
                    )
                )
            )
        }

        // 5. Time Capsule / Forgotten Favorites
        val timeCapsuleTracks = buildTimeCapsuleTracks(
            allTracks = allTracks,
            recentHistoryKeys = recentHistoryKeys,
            favoriteKeys = favoriteKeys,
            daySeed = daySeed
        )
        if (timeCapsuleTracks.isNotEmpty()) {
            val eraSpan = timeCapsuleTracks.mapNotNull { it.year.takeIf { y -> y > 1950 } }
            val eraHint = if (eraSpan.isNotEmpty()) {
                "${eraSpan.min()}–${eraSpan.max()}"
            } else {
                "classic favorites"
            }
            bundles.add(
                SmartPlaylistBundle(
                    id = SmartPlaylistKind.TIME_CAPSULE.idPrefix,
                    kind = SmartPlaylistKind.TIME_CAPSULE,
                    title = "time capsule",
                    subtitle = "Beloved tracks you haven't revisited in a while",
                    reasonLine = "Rediscovered library favorites ($eraHint) ready for a fresh spin",
                    sourceBadge = "TIME CAPSULE",
                    timeBucket = timeBucket,
                    generatedAtMs = nowMs,
                    tracks = timeCapsuleTracks,
                    coverSpec = buildGenerativeCoverSpec(
                        seedKey = "${SmartPlaylistKind.TIME_CAPSULE.idPrefix}:$daySeed",
                        archetype = GenerativeArtArchetype.EDITORIAL_MONOLITH,
                        primaryHex = 0xFFE5A00D,
                        secondaryHex = 0xFF9C27B0,
                        tertiaryHex = 0xFF3A86FF,
                        accentHex = 0xFFFDE68A,
                        title = "time capsule",
                        badge = "THROWBACK",
                        tracks = timeCapsuleTracks
                    )
                )
            )
        }

        // 6. Top Rated (Plex 4★–5★ Gems, shown when at least 3 tracks are rated 4★ or higher)
        val topRatedTracks = buildTopRatedTracks(allTracks, daySeed)
        if (topRatedTracks.size >= 3) {
            bundles.add(
                SmartPlaylistBundle(
                    id = SmartPlaylistKind.TOP_RATED.idPrefix,
                    kind = SmartPlaylistKind.TOP_RATED,
                    title = "top rated",
                    subtitle = "Your highest-rated Plex tracks (4★–5★)",
                    reasonLine = "Curated directly from your Plex star ratings across ${topRatedTracks.map { it.artist }.distinct().size} artists",
                    sourceBadge = "PLEX RATINGS ★",
                    timeBucket = timeBucket,
                    generatedAtMs = nowMs,
                    tracks = topRatedTracks,
                    coverSpec = buildGenerativeCoverSpec(
                        seedKey = "${SmartPlaylistKind.TOP_RATED.idPrefix}:$daySeed:${topRatedTracks.size}",
                        archetype = GenerativeArtArchetype.EDITORIAL_MONOLITH,
                        primaryHex = 0xFFE5A00D,
                        secondaryHex = 0xFFFF6B35,
                        tertiaryHex = 0xFFEC008C,
                        accentHex = 0xFFFDE68A,
                        title = "top rated",
                        badge = "PLEX 4★–5★",
                        tracks = topRatedTracks
                    )
                )
            )
        }

        return bundles
    }

    /**
     * Converts Plex's 0..10 [userRating] into a smart-playlist scoring boost/penalty.
     */
    internal fun ratingScoreBonus(userRating: Float): Double {
        val normalized = com.example.model.PlexRating.normalizePlexRating(userRating)
        return when {
            normalized >= 9f -> 28.0
            normalized >= 8f -> 18.0
            normalized >= 6f -> 6.0
            normalized in 1f..3f -> -32.0
            else -> 0.0
        }
    }

    private fun buildTopRatedTracks(
        allTracks: List<Track>,
        daySeed: Long
    ): List<Track> {
        val candidates = allTracks
            .filter { com.example.model.PlexRating.normalizePlexRating(it.userRating) >= 8f }
            .sortedWith(
                compareByDescending<Track> { it.userRating }
                    .thenByDescending { it.isFavorite }
                    .thenByDescending {
                        val key = it.ratingKey.ifBlank { it.id }
                        abs((key.hashCode().toLong() xor (daySeed * 71L))) % 100
                    }
            )
        return selectWithArtistSpacing(
            scored = candidates,
            targetSize = DEFAULT_PLAYLIST_SIZE,
            maxPerArtist = 3
        )
    }

    /**
     * Deterministically constructs a [GenerativeCoverSpec] from playlist metadata and anchor tracks.
     */
    fun buildGenerativeCoverSpec(
        seedKey: String,
        archetype: GenerativeArtArchetype,
        primaryHex: Long,
        secondaryHex: Long,
        tertiaryHex: Long,
        accentHex: Long,
        title: String,
        badge: String,
        tracks: List<Track>
    ): GenerativeCoverSpec {
        val anchorThumbs = tracks
            .mapNotNull { it.thumbUrl.ifBlank { it.artistThumbUrl }.takeIf { url -> url.isNotBlank() } }
            .distinct()
            .take(3)
        var hash = 1125899906842597L
        val composite = "$seedKey|${anchorThumbs.firstOrNull().orEmpty()}"
        for (ch in composite) {
            hash = 31L * hash + ch.code.toLong()
        }
        return GenerativeCoverSpec(
            seed = hash,
            archetype = archetype,
            primaryHex = primaryHex,
            secondaryHex = secondaryHex,
            tertiaryHex = tertiaryHex,
            accentHex = accentHex,
            titleLowercase = title.lowercase(Locale.US),
            badgeText = badge.uppercase(Locale.US),
            anchorThumbUrls = anchorThumbs
        )
    }

    private fun buildTimeOfDayTracks(
        allTracks: List<Track>,
        playHistory: List<PlayHistoryEntity>,
        favoriteKeys: Set<String>,
        sonicNeighbors: List<Track>,
        timeBucket: TimeOfDayBucket,
        daySeed: Long
    ): List<Track> {
        val sonicKeys = sonicNeighbors.map { it.ratingKey.ifBlank { it.id } }.toSet()
        // Identify tracks historically played during this same time-of-day bucket
        val sameBucketPlayedKeys = playHistory.filter { entity ->
            if (entity.playedAt <= 0L) return@filter false
            val cal = Calendar.getInstance().apply { timeInMillis = entity.playedAt }
            TimeOfDayBucket.fromHourOfDay(cal.get(Calendar.HOUR_OF_DAY)) == timeBucket
        }.map { it.ratingKey }.toSet()

        val keywords = when (timeBucket) {
            TimeOfDayBucket.MORNING -> listOf("acoustic", "folk", "indie", "pop", "jazz", "morning", "sun", "light", "classical", "bossa")
            TimeOfDayBucket.AFTERNOON -> listOf("rock", "electronic", "funk", "groove", "hip", "dance", "alt", "synth", "house", "upbeat")
            TimeOfDayBucket.GOLDEN_HOUR -> listOf("soul", "r&b", "rnb", "indie", "chill", "sunset", "warm", "neo", "jazz", "melodic", "sufi", "ghazal")
            TimeOfDayBucket.LATE_NIGHT -> listOf("ambient", "lo-fi", "lofi", "downtempo", "trip", "dream", "night", "piano", "classical", "slow", "ballad", "noir")
        }

        val scored = allTracks.map { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            var score = 0.0
            if (sameBucketPlayedKeys.contains(key)) score += 32.0
            if (sonicKeys.contains(key)) score += 20.0
            if (favoriteKeys.contains(key) || trk.isFavorite) score += 14.0

            val haystack = "${trk.genre} ${trk.album} ${trk.title}".lowercase(Locale.US)
            val keywordHits = keywords.count { haystack.contains(it) }
            score += keywordHits * 16.0

            // Subtle loudness/duration profile match for time of day
            val durationMin = trk.durationMs / 60_000.0
            when (timeBucket) {
                TimeOfDayBucket.MORNING -> if (durationMin in 2.5..4.5) score += 6.0
                TimeOfDayBucket.AFTERNOON -> if ((trk.loudnessLufs ?: -12f) > -11f) score += 8.0
                TimeOfDayBucket.GOLDEN_HOUR -> if (durationMin in 3.2..5.5) score += 6.0
                TimeOfDayBucket.LATE_NIGHT -> {
                    if ((trk.loudnessLufs ?: -12f) < -11f) score += 10.0
                    if (durationMin >= 3.8) score += 6.0
                }
            }

            if (trk.skipCount >= 2) score -= 18.0
            score += ratingScoreBonus(trk.userRating)
            // Deterministic daily rotation jitter so mixes evolve gently each day
            val jitter = (abs((key.hashCode().toLong() xor (daySeed * 31L) xor timeBucket.ordinal.toLong())) % 100) / 10.0
            score += jitter
            trk to score
        }

        return selectWithArtistSpacing(
            scored = scored.sortedByDescending { it.second }.map { it.first },
            targetSize = DEFAULT_PLAYLIST_SIZE,
            maxPerArtist = 2
        )
    }

    private fun buildReleaseRadarTracks(
        allTracks: List<Track>,
        recentlyAddedTracks: List<Track>,
        favoriteArtists: Set<String>,
        similarArtists: Set<String>,
        freshReleases: List<FreshReleaseEntry>,
        nowMs: Long
    ): Pair<List<Track>, List<String>> {
        val currentYear = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.YEAR)
        val freshArtistMap = HashMap<String, MutableList<FreshReleaseEntry>>()
        freshReleases.forEach { entry ->
            val normArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(entry.artistName)
            if (normArtist.isNotBlank()) {
                freshArtistMap.getOrPut(normArtist) { mutableListOf() }.add(entry)
            }
        }

        val recentAddedKeys = recentlyAddedTracks.map { it.ratingKey.ifBlank { it.id } }.toSet()
        val matchedHighlights = LinkedHashSet<String>()

        val scored = allTracks.map { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            val normArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(trk.artist)
            val normAlbum = trk.album.lowercase(Locale.US)
            var score = 0.0

            // Strong boost if artist/release appears in ListenBrainz Fresh Releases
            val freshEntries = freshArtistMap[normArtist]
            if (!freshEntries.isNullOrEmpty()) {
                score += 36.0
                val exactAlbumMatch = freshEntries.firstOrNull { entry ->
                    val normRel = entry.releaseName.lowercase(Locale.US)
                    normRel.length >= 3 && (normAlbum.contains(normRel) || normRel.contains(normAlbum))
                }
                if (exactAlbumMatch != null) {
                    score += 48.0
                    matchedHighlights.add("${exactAlbumMatch.artistName} — ${exactAlbumMatch.releaseName}")
                } else {
                    val topEntry = freshEntries.first()
                    matchedHighlights.add("${topEntry.artistName} — ${topEntry.releaseName}")
                }
            }

            // Recent release years
            if (trk.year >= currentYear) score += 32.0
            else if (trk.year == currentYear - 1) score += 22.0
            else if (trk.year >= currentYear - 2) score += 12.0

            // Newly imported to Plex library
            if (recentAddedKeys.contains(key)) score += 28.0
            if (trk.addedAt > 0L) {
                val addedMs = if (trk.addedAt < 10_000_000_000L) trk.addedAt * 1000L else trk.addedAt
                val ageDays = ((nowMs - addedMs).coerceAtLeast(0L)) / (24L * 60L * 60L * 1000L)
                when {
                    ageDays <= 14L -> score += 26.0
                    ageDays <= 45L -> score += 16.0
                    ageDays <= 120L -> score += 8.0
                }
            }

            // Taste alignment
            if (favoriteArtists.contains(normArtist)) score += 18.0
            else if (similarArtists.contains(normArtist)) score += 14.0

            if (trk.skipCount >= 2) score -= 20.0
            score += ratingScoreBonus(trk.userRating) * 0.75
            trk to score
        }

        // Also surface ListenBrainz fresh releases from favorite/similar artists even if not in Plex yet as context chips
        if (matchedHighlights.size < 4) {
            freshReleases.forEach { entry ->
                val normArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(entry.artistName)
                if (favoriteArtists.contains(normArtist) || similarArtists.contains(normArtist)) {
                    matchedHighlights.add("${entry.artistName} — ${entry.releaseName}")
                }
            }
        }

        val ordered = selectWithArtistSpacing(
            scored = scored.sortedByDescending { it.second }.map { it.first },
            targetSize = DEFAULT_PLAYLIST_SIZE,
            maxPerArtist = 2
        )
        return ordered to matchedHighlights.take(5)
    }

    private fun buildSonicDiscoveryTracks(
        allTracks: List<Track>,
        recentHistoryKeys: Set<String>,
        favoriteKeys: Set<String>,
        sonicNeighbors: List<Track>,
        similarArtists: Set<String>,
        favoriteArtists: Set<String>,
        daySeed: Long
    ): List<Track> {
        val sonicRankMap = HashMap<String, Int>()
        sonicNeighbors.forEachIndexed { idx, trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            sonicRankMap.putIfAbsent(key, idx)
        }

        val favoriteGenres = allTracks
            .filter { favoriteKeys.contains(it.ratingKey.ifBlank { it.id }) || it.isFavorite }
            .map { it.genre.lowercase(Locale.US).trim() }
            .filter { it.isNotBlank() && it != "music" }
            .groupingBy { it }
            .eachCount()

        val scored = allTracks.mapNotNull { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            if (recentHistoryKeys.contains(key)) return@mapNotNull null
            if (trk.skipCount >= 3) return@mapNotNull null

            val normArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(trk.artist)
            var score = 0.0

            // Strongest signal: Plex Sonic nearest neighbor to a favorite/recent track
            val sonicRank = sonicRankMap[key]
            if (sonicRank != null) {
                score += (55.0 - sonicRank.coerceAtMost(40))
            }

            // Second signal: ListenBrainz similar artist match
            if (similarArtists.contains(normArtist) && !favoriteArtists.contains(normArtist)) {
                score += 36.0
            } else if (similarArtists.contains(normArtist)) {
                score += 20.0
            }

            // Favor genuinely unplayed or lightly played cuts
            score += when (trk.viewCount) {
                0 -> 24.0
                1 -> 16.0
                2 -> 10.0
                else -> -8.0
            }

            // Genre affinity with user's favorites
            val g = trk.genre.lowercase(Locale.US).trim()
            val gCount = favoriteGenres[g] ?: 0
            if (gCount > 0) score += (gCount * 4.0).coerceAtMost(16.0)

            score += ratingScoreBonus(trk.userRating)
            val jitter = (abs((key.hashCode().toLong() xor (daySeed * 97L))) % 100) / 12.0
            score += jitter
            trk to score
        }

        val fallbackPool = if (scored.isEmpty()) allTracks else scored.sortedByDescending { it.second }.map { it.first }
        return selectWithArtistSpacing(
            scored = fallbackPool,
            targetSize = DEFAULT_PLAYLIST_SIZE,
            maxPerArtist = 2
        )
    }

    private fun buildOnRepeatTracks(
        allTracks: List<Track>,
        playHistory: List<PlayHistoryEntity>,
        favoriteTracks: List<Track>,
        sonicNeighbors: List<Track>
    ): List<Track> {
        val playCountByKey = playHistory.groupingBy { it.ratingKey }.eachCount()
        val favoriteKeys = favoriteTracks.map { it.ratingKey.ifBlank { it.id } }.toSet()
        val sonicKeys = sonicNeighbors.map { it.ratingKey.ifBlank { it.id } }.toSet()

        val scored = allTracks.map { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            val recentSpins = playCountByKey[key] ?: 0
            var score = 0.0
            score += recentSpins * 24.0
            score += trk.viewCount.coerceAtMost(30) * 3.5
            if (favoriteKeys.contains(key) || trk.isFavorite) score += 26.0
            if (sonicKeys.contains(key)) score += 10.0
            if (trk.lastViewedAt > 0L) score += 8.0
            if (trk.skipCount >= 2) score -= 18.0
            score += ratingScoreBonus(trk.userRating)
            trk to score
        }

        return selectWithArtistSpacing(
            scored = scored.sortedByDescending { it.second }.map { it.first },
            targetSize = 24,
            maxPerArtist = 3
        )
    }

    private fun buildTimeCapsuleTracks(
        allTracks: List<Track>,
        recentHistoryKeys: Set<String>,
        favoriteKeys: Set<String>,
        daySeed: Long
    ): List<Track> {
        val scored = allTracks.mapNotNull { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            if (recentHistoryKeys.contains(key)) return@mapNotNull null
            var score = 0.0
            if (favoriteKeys.contains(key) || trk.isFavorite) score += 34.0
            if (trk.viewCount >= 3) score += (trk.viewCount.coerceAtMost(20) * 3.0)
            if (trk.year in 1960..2018) score += 16.0
            if (trk.skipCount >= 2) score -= 22.0
            score += ratingScoreBonus(trk.userRating)
            val jitter = (abs((key.hashCode().toLong() xor (daySeed * 53L))) % 100) / 10.0
            score += jitter
            trk to score
        }

        val pool = if (scored.isEmpty()) allTracks else scored.sortedByDescending { it.second }.map { it.first }
        return selectWithArtistSpacing(
            scored = pool,
            targetSize = 24,
            maxPerArtist = 2
        )
    }

    /**
     * Picks up to [targetSize] unique tracks while enforcing artist variety so back-to-back tracks
     * never repeat the same artist and no single artist dominates the mix.
     */
    internal fun selectWithArtistSpacing(
        scored: List<Track>,
        targetSize: Int,
        maxPerArtist: Int
    ): List<Track> {
        if (scored.isEmpty()) return emptyList()
        val result = ArrayList<Track>(targetSize)
        val usedKeys = HashSet<String>(targetSize * 2)
        val artistCounts = HashMap<String, Int>()
        val deferred = ArrayList<Track>()

        for (track in scored) {
            if (result.size >= targetSize) break
            val key = track.ratingKey.ifBlank { track.id }
            if (!usedKeys.add(key)) continue
            val normArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(track.artist)
            val currentArtistCount = artistCounts[normArtist] ?: 0
            val prevArtist = result.lastOrNull()?.let { OpenMusicIntelligenceClient.normalizeArtistForMatch(it.artist) }
            if (currentArtistCount < maxPerArtist && (normArtist.isBlank() || normArtist != prevArtist)) {
                result.add(track)
                if (normArtist.isNotBlank()) artistCounts[normArtist] = currentArtistCount + 1
            } else {
                deferred.add(track)
            }
        }

        // Fill remaining slots from deferred tracks if library is small
        for (track in deferred) {
            if (result.size >= targetSize) break
            result.add(track)
        }
        return result
    }
}
