package com.example.data.player

import com.example.data.remote.OpenMusicIntelligenceClient
import com.example.model.GenerativeArtArchetype
import com.example.model.SmartPlaylistBundle
import com.example.model.SmartPlaylistKind
import com.example.model.TimeOfDayBucket
import com.example.model.Track
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/**
 * Acoustic bridging & Hybrid Sonic Sage engine powering:
 * 1. **Sonic Adventure**: Takes 2–4 anchor tracks and weaves smooth multi-step acoustic bridges
 *    between each consecutive anchor using Plex Sonic `/nearest` pools, ListenBrainz similar
 *    artists, and interpolated era/loudness/genre similarity.
 * 2. **Hybrid Sonic Sage**: Turns natural-language prompts (e.g., *"late-night acoustic drive"*,
 *    *"90s rainy indie"*, *"upbeat morning jazz"*) into curated mixes with Plex Sonic + ListenBrainz
 *    expansion — working both with an optional AI provider in Settings AND 100% offline/zero-key.
 */
object SonicAdventureEngine {

    /**
     * Builds a smooth Sonic Adventure journey connecting [anchors] (2 to 6 tracks) in order.
     *
     * Follows the original Plex / Plexamp Sonic Adventure design:
     * 1. First uses Plex Media Server's native `GET /library/sections/{sectionId}/computePath`
     *    tracks supplied in [computedPathsByPairKey] (keyed by `"$startKey->$endKey"`).
     * 2. Only when a leg has no direct `computePath` result, falls back to Plex `/nearest`
     *    neighbors + acoustic interpolation.
     */
    fun buildSonicAdventure(
        anchors: List<Track>,
        allTracks: List<Track>,
        computedPathsByPairKey: Map<String, List<Track>> = emptyMap(),
        sonicNeighborsByAnchorKey: Map<String, List<Track>> = emptyMap(),
        similarArtistsByAnchorArtist: Map<String, List<String>> = emptyMap(),
        stepsPerBridge: Int = 4,
        nowMs: Long = System.currentTimeMillis()
    ): SmartPlaylistBundle {
        val cleanAnchors = anchors
            .distinctBy { it.ratingKey.ifBlank { it.id } }
            .take(6)

        val currentHour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        val timeBucket = TimeOfDayBucket.fromHourOfDay(currentHour)

        if (cleanAnchors.isEmpty()) {
            return SmartPlaylistBundle(
                id = "${SmartPlaylistKind.SONIC_ADVENTURE.idPrefix}-$nowMs",
                kind = SmartPlaylistKind.SONIC_ADVENTURE,
                title = "sonic adventure",
                subtitle = "Pick 2–6 anchor tracks to begin",
                reasonLine = "Select at least two tracks to build a Plex Sonic Adventure.",
                sourceBadge = "SONIC ADVENTURE",
                timeBucket = timeBucket,
                generatedAtMs = nowMs,
                tracks = emptyList(),
                coverSpec = SmartPlaylistEngine.buildGenerativeCoverSpec(
                    seedKey = "sonic-adventure-empty",
                    archetype = GenerativeArtArchetype.ORBITAL_MESH,
                    primaryHex = 0xFFEC008C,
                    secondaryHex = 0xFF00B4D8,
                    tertiaryHex = 0xFF7B2CBF,
                    accentHex = 0xFFFF99C8,
                    title = "sonic adventure",
                    badge = "SONIC ADVENTURE",
                    tracks = emptyList()
                )
            )
        }

        val trackByKey = LinkedHashMap<String, Track>(allTracks.size + cleanAnchors.size)
        allTracks.forEach { t -> trackByKey.putIfAbsent(t.ratingKey.ifBlank { t.id }, t) }
        cleanAnchors.forEach { t -> trackByKey.putIfAbsent(t.ratingKey.ifBlank { t.id }, t) }
        computedPathsByPairKey.values.flatten().forEach { t ->
            trackByKey.putIfAbsent(t.ratingKey.ifBlank { t.id }, t)
        }
        sonicNeighborsByAnchorKey.values.flatten().forEach { t ->
            trackByKey.putIfAbsent(t.ratingKey.ifBlank { t.id }, t)
        }

        val anchorKeys = cleanAnchors.map { it.ratingKey.ifBlank { it.id } }.toSet()
        val usedKeys = HashSet<String>(anchorKeys)
        val journey = ArrayList<Track>()
        val anchorIndices = LinkedHashSet<Int>()

        var usedComputePathLegs = 0
        val hasPlexSonicNearest = sonicNeighborsByAnchorKey.values.any { it.isNotEmpty() }
        val hasListenBrainz = similarArtistsByAnchorArtist.values.any { it.isNotEmpty() }

        for (i in cleanAnchors.indices) {
            val startAnchor = cleanAnchors[i]
            anchorIndices.add(journey.size)
            journey.add(startAnchor)

            if (i == cleanAnchors.lastIndex) break
            val endAnchor = cleanAnchors[i + 1]

            val startKey = startAnchor.ratingKey.ifBlank { startAnchor.id }
            val endKey = endAnchor.ratingKey.ifBlank { endAnchor.id }
            val pairKey = "$startKey->$endKey"

            // 1. Official Plex / Plexamp Sonic Adventure path from /library/sections/{id}/computePath
            val serverBridge = computedPathsByPairKey[pairKey]
                .orEmpty()
                .filter { candidate ->
                    val key = candidate.ratingKey.ifBlank { candidate.id }
                    key.isNotBlank() && !usedKeys.contains(key)
                }

            if (serverBridge.isNotEmpty()) {
                usedComputePathLegs++
                for (bridgeTrack in serverBridge) {
                    val key = bridgeTrack.ratingKey.ifBlank { bridgeTrack.id }
                    if (usedKeys.add(key)) {
                        journey.add(bridgeTrack)
                    }
                }
                continue
            }

            // 2. Fallback bridge when computePath returned empty for this leg
            val startSonicRanks = buildRankMap(sonicNeighborsByAnchorKey[startKey].orEmpty())
            val endSonicRanks = buildRankMap(sonicNeighborsByAnchorKey[endKey].orEmpty())

            val startSimilarArtists = similarArtistsByAnchorArtist[startAnchor.artist]
                .orEmpty()
                .map { OpenMusicIntelligenceClient.normalizeArtistForMatch(it) }
                .toSet()
            val endSimilarArtists = similarArtistsByAnchorArtist[endAnchor.artist]
                .orEmpty()
                .map { OpenMusicIntelligenceClient.normalizeArtistForMatch(it) }
                .toSet()

            val candidatePool = buildList {
                sonicNeighborsByAnchorKey[startKey].orEmpty().forEach { add(it) }
                sonicNeighborsByAnchorKey[endKey].orEmpty().forEach { add(it) }
                allTracks.forEach { add(it) }
            }.distinctBy { it.ratingKey.ifBlank { it.id } }
                .filter { !usedKeys.contains(it.ratingKey.ifBlank { it.id }) }

            val bridgeSteps = stepsPerBridge.coerceIn(1, 6)
            for (step in 0 until bridgeSteps) {
                val fraction = (step + 1).toDouble() / (bridgeSteps + 1).toDouble()
                val prevTrack = journey.last()
                val prevNormArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(prevTrack.artist)

                var bestCandidate: Track? = null
                var bestScore = Double.NEGATIVE_INFINITY

                for (candidate in candidatePool) {
                    val key = candidate.ratingKey.ifBlank { candidate.id }
                    if (usedKeys.contains(key)) continue
                    if (candidate.skipCount >= 3) continue

                    val score = scoreBridgeStep(
                        candidate = candidate,
                        candidateKey = key,
                        startAnchor = startAnchor,
                        endAnchor = endAnchor,
                        fraction = fraction,
                        startSonicRanks = startSonicRanks,
                        endSonicRanks = endSonicRanks,
                        startSimilarArtists = startSimilarArtists,
                        endSimilarArtists = endSimilarArtists,
                        prevNormArtist = prevNormArtist
                    )
                    if (score > bestScore) {
                        bestScore = score
                        bestCandidate = candidate
                    }
                }

                if (bestCandidate != null) {
                    val chosenKey = bestCandidate.ratingKey.ifBlank { bestCandidate.id }
                    usedKeys.add(chosenKey)
                    journey.add(bestCandidate)
                }
            }
        }

        val firstArtist = cleanAnchors.first().artist.ifBlank { cleanAnchors.first().title }
        val lastArtist = cleanAnchors.last().artist.ifBlank { cleanAnchors.last().title }
        val title = if (cleanAnchors.size >= 2) {
            "${firstArtist.lowercase(Locale.US)} → ${lastArtist.lowercase(Locale.US)}"
        } else {
            "sonic adventure"
        }
        val sourceBadge = when {
            usedComputePathLegs > 0 -> "PLEX SONIC ADVENTURE"
            hasPlexSonicNearest && hasListenBrainz -> "PLEX SONIC + LISTENBRAINZ"
            hasPlexSonicNearest -> "PLEX SONIC ADVENTURE"
            hasListenBrainz -> "LISTENBRAINZ BRIDGE"
            else -> "ACOUSTIC BRIDGE"
        }

        return SmartPlaylistBundle(
            id = "${SmartPlaylistKind.SONIC_ADVENTURE.idPrefix}-$nowMs",
            kind = SmartPlaylistKind.SONIC_ADVENTURE,
            title = title,
            subtitle = "${cleanAnchors.size} anchors bridged across ${journey.size} tracks",
            reasonLine = buildString {
                append("Bridges ")
                append(cleanAnchors.joinToString(" → ") { it.title })
                when {
                    usedComputePathLegs > 0 -> append(" via Plex Media Server Sonic Path")
                    hasPlexSonicNearest -> append(" using Plex Sonic nearest-neighbor interpolation")
                    else -> append(" using acoustic era, genre, loudness & similar-artist interpolation")
                }
            },
            sourceBadge = sourceBadge,
            timeBucket = timeBucket,
            generatedAtMs = nowMs,
            tracks = journey,
            anchorTrackIndices = anchorIndices,
            coverSpec = SmartPlaylistEngine.buildGenerativeCoverSpec(
                seedKey = "adventure:${cleanAnchors.joinToString("|") { it.ratingKey.ifBlank { it.id } }}",
                archetype = GenerativeArtArchetype.ORBITAL_MESH,
                primaryHex = 0xFFEC008C,
                secondaryHex = 0xFF00B4D8,
                tertiaryHex = 0xFF7B2CBF,
                accentHex = 0xFFFFD166,
                title = title,
                badge = "SONIC ADVENTURE",
                tracks = cleanAnchors
            )
        )
    }

    /**
     * Parses a natural-language playlist prompt locally and expands matched seed tracks with
     * Plex Sonic neighbors and ListenBrainz similar artists — enabling full Sonic Sage
     * functionality even when no external AI key is configured in Settings.
     */
    fun buildLocalHybridSonicSage(
        prompt: String,
        allTracks: List<Track>,
        sonicNeighbors: List<Track> = emptyList(),
        similarArtists: Set<String> = emptySet(),
        providerLabel: String = "Plex Sonic + Local Sage",
        targetSize: Int = 25,
        nowMs: Long = System.currentTimeMillis()
    ): SmartPlaylistBundle {
        val cleanPrompt = prompt.trim()
        val lowerPrompt = cleanPrompt.lowercase(Locale.US)
        val tokens = lowerPrompt
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 }
            .toSet()

        val targetDecadeRange = extractYearRange(lowerPrompt)
        val moodIntent = detectMoodIntent(lowerPrompt)
        val sonicKeySet = sonicNeighbors.map { it.ratingKey.ifBlank { it.id } }.toSet()
        val normSimilarArtists = similarArtists
            .map { OpenMusicIntelligenceClient.normalizeArtistForMatch(it) }
            .filter { it.isNotBlank() }
            .toSet()

        val scored = allTracks.map { trk ->
            val key = trk.ratingKey.ifBlank { trk.id }
            val haystack = "${trk.title} ${trk.artist} ${trk.album} ${trk.genre} ${trk.languageCode}".lowercase(Locale.US)
            val normArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(trk.artist)
            var score = 0.0

            // Direct keyword / artist / genre matches from user prompt
            for (token in tokens) {
                if (token in STOP_WORDS) continue
                if (normArtist.contains(token)) score += 32.0
                else if (trk.genre.lowercase(Locale.US).contains(token)) score += 26.0
                else if (haystack.contains(token)) score += 16.0
            }

            // Expanded mood synonyms
            moodIntent.keywords.forEach { kw ->
                if (haystack.contains(kw)) score += 14.0
            }

            // Era / decade match
            if (targetDecadeRange != null && trk.year in targetDecadeRange) {
                score += 28.0
            }

            // Loudness / energy alignment
            val lufs = trk.loudnessLufs
            if (lufs != null) {
                if (moodIntent.preferQuiet && lufs < -11.5f) score += 12.0
                if (moodIntent.preferEnergetic && lufs > -10.5f) score += 12.0
            }

            // Plex Sonic & ListenBrainz enrichment boosts
            if (sonicKeySet.contains(key)) score += 24.0
            if (normSimilarArtists.contains(normArtist)) score += 18.0

            if (trk.isFavorite) score += 6.0
            if (trk.skipCount >= 2) score -= 18.0
            trk to score
        }

        val ordered = SmartPlaylistEngine.selectWithArtistSpacing(
            scored = scored.sortedByDescending { it.second }.map { it.first },
            targetSize = targetSize,
            maxPerArtist = 2
        )

        val currentHour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        val timeBucket = TimeOfDayBucket.fromHourOfDay(currentHour)
        val mixTitle = cleanPrompt
            .take(34)
            .lowercase(Locale.US)
            .ifBlank { "sonic sage mix" }

        val badge = when {
            sonicNeighbors.isNotEmpty() -> "SONIC SAGE • PLEX SONIC"
            normSimilarArtists.isNotEmpty() -> "SONIC SAGE • LISTENBRAINZ"
            else -> "SONIC SAGE"
        }

        return SmartPlaylistBundle(
            id = "${SmartPlaylistKind.SONIC_SAGE.idPrefix}-$nowMs",
            kind = SmartPlaylistKind.SONIC_SAGE,
            title = mixTitle,
            subtitle = "Curated via $providerLabel",
            reasonLine = buildString {
                append("Prompt: \"$cleanPrompt\"")
                if (targetDecadeRange != null) append(" • Era ${targetDecadeRange.first}–${targetDecadeRange.last}")
                if (sonicNeighbors.isNotEmpty()) append(" • Expanded with Plex Sonic similarity")
                if (normSimilarArtists.isNotEmpty()) append(" • Enriched via ListenBrainz")
            },
            sourceBadge = badge,
            timeBucket = timeBucket,
            generatedAtMs = nowMs,
            tracks = ordered,
            coverSpec = SmartPlaylistEngine.buildGenerativeCoverSpec(
                seedKey = "sage:$cleanPrompt:$nowMs",
                archetype = moodIntent.archetype,
                primaryHex = moodIntent.primaryHex,
                secondaryHex = moodIntent.secondaryHex,
                tertiaryHex = 0xFF00D4FF,
                accentHex = 0xFFFFD166,
                title = mixTitle,
                badge = badge,
                tracks = ordered
            )
        )
    }

    /**
     * Picks the top 2–3 seed tracks in [allTracks] matching [prompt] so the ViewModel can fetch
     * Plex Sonic `/nearest` neighbors and ListenBrainz similar artists around them before curating.
     */
    fun findPromptSeedTracks(prompt: String, allTracks: List<Track>, limit: Int = 3): List<Track> {
        if (allTracks.isEmpty()) return emptyList()
        val lower = prompt.trim().lowercase(Locale.US)
        val tokens = lower.replace(Regex("""[^a-z0-9\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 && it !in STOP_WORDS }
        val mood = detectMoodIntent(lower)
        val yearRange = extractYearRange(lower)

        return allTracks
            .map { trk ->
                val hay = "${trk.title} ${trk.artist} ${trk.album} ${trk.genre}".lowercase(Locale.US)
                var s = 0
                tokens.forEach { tok -> if (hay.contains(tok)) s += 15 }
                mood.keywords.forEach { kw -> if (hay.contains(kw)) s += 8 }
                if (yearRange != null && trk.year in yearRange) s += 12
                if (trk.isFavorite) s += 4
                trk to s
            }
            .sortedByDescending { it.second }
            .distinctBy { OpenMusicIntelligenceClient.normalizeArtistForMatch(it.first.artist) }
            .take(limit)
            .map { it.first }
    }

    private fun buildRankMap(tracks: List<Track>): Map<String, Int> {
        val map = HashMap<String, Int>(tracks.size)
        tracks.forEachIndexed { idx, t ->
            map.putIfAbsent(t.ratingKey.ifBlank { t.id }, idx)
        }
        return map
    }

    private fun scoreBridgeStep(
        candidate: Track,
        candidateKey: String,
        startAnchor: Track,
        endAnchor: Track,
        fraction: Double,
        startSonicRanks: Map<String, Int>,
        endSonicRanks: Map<String, Int>,
        startSimilarArtists: Set<String>,
        endSimilarArtists: Set<String>,
        prevNormArtist: String
    ): Double {
        var score = 0.0
        val wStart = 1.0 - fraction
        val wEnd = fraction

        // 1. Plex Sonic nearest-neighbor bridge scoring (strongest signal!)
        val rankStart = startSonicRanks[candidateKey]
        val rankEnd = endSonicRanks[candidateKey]
        if (rankStart != null && rankEnd != null) {
            // Appears in BOTH anchor sonic neighborhoods: golden acoustic bridge!
            score += 65.0
        }
        if (rankStart != null) {
            score += wStart * (44.0 - rankStart.coerceAtMost(35))
        }
        if (rankEnd != null) {
            score += wEnd * (44.0 - rankEnd.coerceAtMost(35))
        }

        // 2. ListenBrainz similar artists bridge scoring
        val normArtist = OpenMusicIntelligenceClient.normalizeArtistForMatch(candidate.artist)
        val inStartSim = startSimilarArtists.contains(normArtist)
        val inEndSim = endSimilarArtists.contains(normArtist)
        if (inStartSim && inEndSim) score += 32.0
        else if (inStartSim) score += wStart * 24.0
        else if (inEndSim) score += wEnd * 24.0

        // 3. Genre cohesion interpolation
        val candGenre = candidate.genre.lowercase(Locale.US).trim()
        val startGenre = startAnchor.genre.lowercase(Locale.US).trim()
        val endGenre = endAnchor.genre.lowercase(Locale.US).trim()
        if (candGenre.isNotBlank() && candGenre != "music") {
            if (candGenre == startGenre) score += wStart * 22.0
            if (candGenre == endGenre) score += wEnd * 22.0
        }

        // 4. Era (year) smooth interpolation
        if (candidate.year > 1950 && startAnchor.year > 1950 && endAnchor.year > 1950) {
            val targetYear = startAnchor.year * wStart + endAnchor.year * wEnd
            val yearDiff = abs(candidate.year - targetYear)
            score += (16.0 - (yearDiff * 0.7)).coerceAtLeast(0.0)
        }

        // 5. Loudness (LUFS) smooth interpolation
        val cLufs = candidate.loudnessLufs
        val sLufs = startAnchor.loudnessLufs
        val eLufs = endAnchor.loudnessLufs
        if (cLufs != null && sLufs != null && eLufs != null) {
            val targetLufs = sLufs * wStart + eLufs * wEnd
            val diff = abs(cLufs - targetLufs)
            score += (12.0 - diff * 2.0).coerceAtLeast(0.0)
        }

        // 6. Avoid repeating the exact same artist back-to-back
        if (normArtist.isNotBlank() && normArtist == prevNormArtist) {
            score -= 28.0
        }
        return score
    }

    private data class MoodIntent(
        val keywords: List<String>,
        val preferQuiet: Boolean,
        val preferEnergetic: Boolean,
        val archetype: GenerativeArtArchetype,
        val primaryHex: Long,
        val secondaryHex: Long
    )

    private fun detectMoodIntent(lowerPrompt: String): MoodIntent {
        return when {
            lowerPrompt.contains("night") || lowerPrompt.contains("midnight") || lowerPrompt.contains("sleep") ||
                lowerPrompt.contains("chill") || lowerPrompt.contains("ambient") || lowerPrompt.contains("rain") ||
                lowerPrompt.contains("lo-fi") || lowerPrompt.contains("lofi") -> MoodIntent(
                keywords = listOf("ambient", "chill", "acoustic", "piano", "dream", "night", "slow", "ballad", "indie", "jazz", "lo-fi"),
                preferQuiet = true,
                preferEnergetic = false,
                archetype = GenerativeArtArchetype.ORBITAL_MESH,
                primaryHex = 0xFF6C2BD9,
                secondaryHex = 0xFF1D4ED8
            )
            lowerPrompt.contains("workout") || lowerPrompt.contains("gym") || lowerPrompt.contains("run") ||
                lowerPrompt.contains("party") || lowerPrompt.contains("upbeat") || lowerPrompt.contains("energy") -> MoodIntent(
                keywords = listOf("electronic", "dance", "pop", "hip", "rock", "funk", "house", "synth", "club"),
                preferQuiet = false,
                preferEnergetic = true,
                archetype = GenerativeArtArchetype.PRISM_RIBBONS,
                primaryHex = 0xFFFF5500,
                secondaryHex = 0xFFEC008C
            )
            lowerPrompt.contains("drive") || lowerPrompt.contains("road") || lowerPrompt.contains("sunset") ||
                lowerPrompt.contains("golden") -> MoodIntent(
                keywords = listOf("indie", "synth", "rock", "soul", "alt", "acoustic", "r&b", "melodic"),
                preferQuiet = false,
                preferEnergetic = false,
                archetype = GenerativeArtArchetype.SOLAR_HORIZON,
                primaryHex = 0xFFEC008C,
                secondaryHex = 0xFFFF9F1C
            )
            lowerPrompt.contains("focus") || lowerPrompt.contains("study") || lowerPrompt.contains("work") ||
                lowerPrompt.contains("instrumental") || lowerPrompt.contains("acoustic") -> MoodIntent(
                keywords = listOf("instrumental", "classical", "piano", "acoustic", "jazz", "ambient", "soundtrack", "score"),
                preferQuiet = true,
                preferEnergetic = false,
                archetype = GenerativeArtArchetype.TOPOGRAPHIC_WAVE,
                primaryHex = 0xFF00B4D8,
                secondaryHex = 0xFF3A86FF
            )
            else -> MoodIntent(
                keywords = emptyList(),
                preferQuiet = false,
                preferEnergetic = false,
                archetype = GenerativeArtArchetype.EDITORIAL_MONOLITH,
                primaryHex = 0xFFEC008C,
                secondaryHex = 0xFF7B2CBF
            )
        }
    }

    private fun extractYearRange(lowerPrompt: String): IntRange? {
        return when {
            lowerPrompt.contains("60s") || lowerPrompt.contains("1960") -> 1960..1969
            lowerPrompt.contains("70s") || lowerPrompt.contains("1970") -> 1970..1979
            lowerPrompt.contains("80s") || lowerPrompt.contains("1980") -> 1980..1989
            lowerPrompt.contains("90s") || lowerPrompt.contains("1990") -> 1990..1999
            lowerPrompt.contains("2000s") || lowerPrompt.contains("00s") -> 2000..2009
            lowerPrompt.contains("2010s") || lowerPrompt.contains("10s") -> 2010..2019
            lowerPrompt.contains("2020s") || lowerPrompt.contains("recent") || lowerPrompt.contains("new") -> 2020..2030
            lowerPrompt.contains("classic") || lowerPrompt.contains("retro") || lowerPrompt.contains("oldies") -> 1965..1999
            else -> null
        }
    }

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "from", "that", "this", "mix", "playlist", "songs",
        "music", "tracks", "vibes", "vibe", "play", "make", "create", "build", "some", "into", "like"
    )
}
