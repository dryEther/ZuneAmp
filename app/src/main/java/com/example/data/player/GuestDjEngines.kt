package com.example.data.player

import com.example.model.DjMode
import com.example.model.Track
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * Distinct whole-library curation engines for all 8 Guest DJs.
 *
 * Every DJ queries [LibraryCatalogIndex] across the entire indexed library (never truncating to
 * index-0 subsets), anchors its session to the active track, respects cross-session cooldowns,
 * adaptive artist/album spacing, and language streaks, and supports seamless +30 track auto-refill.
 */
object GuestDjEngines {

    fun generateBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        if (index.size == 0 || batchSize <= 0) return emptyList()
        session.batchNumber += 1
        return when (session.mode) {
            DjMode.OFF -> emptyList()
            DjMode.DJ_STRETCH -> generateStretchBatch(index, session, batchSize, random)
            DjMode.DJ_GEMINI -> generateGeminiBatch(index, session, batchSize, random)
            DjMode.DJ_FREEZE -> generateFreezeBatch(index, session, batchSize, random)
            DjMode.DJ_TWOFER -> generateTwoferBatch(index, session, batchSize, random)
            DjMode.DJ_DOPPELGANGER -> generateDoppelgangerBatch(index, session, batchSize, random)
            DjMode.DJ_GROUPIE -> generateGroupieBatch(index, session, batchSize, random)
            DjMode.DJ_CONTEMPO -> generateContempoBatch(index, session, batchSize, random)
            DjMode.DJ_CRATE_DIGGER -> generateCrateDiggerBatch(index, session, batchSize, random)
        }
    }

    fun buildSessionSummary(session: MixSessionState, index: LibraryCatalogIndex): String {
        val poolLabel = formatPoolCount(index.size)
        val langSuffix = session.activeLanguage
            .takeIf { it.isNotBlank() && it != "unknown" }
            ?.let { " • ${SongLanguageDetector.displayNameForCode(it)} Flow" }
            .orEmpty()
        val core = when (session.mode) {
            DjMode.OFF -> "Whole Library ($poolLabel)"
            DjMode.DJ_STRETCH -> "DJ Stretch • Sonic Bridges ($poolLabel)"
            DjMode.DJ_GEMINI -> "DJ Gemini • 2-Track Artist Pairs ($poolLabel)"
            DjMode.DJ_FREEZE -> {
                val pocket = session.activeRuleSummary.ifBlank { "Vibe Pocket" }
                "DJ Freeze • $pocket ($poolLabel)"
            }
            DjMode.DJ_TWOFER -> "DJ Twofer • Covers & Alt Versions ($poolLabel)"
            DjMode.DJ_DOPPELGANGER -> "DJ Doppelgänger • Cross-Artist Twins ($poolLabel)"
            DjMode.DJ_GROUPIE -> "DJ Groupie • 3-Track Artist Sets ($poolLabel)"
            DjMode.DJ_CONTEMPO -> {
                val era = session.activeRuleSummary.ifBlank { "Era Time Machine" }
                "DJ Contempo • $era ($poolLabel)"
            }
            DjMode.DJ_CRATE_DIGGER -> "DJ Crate Digger • Unplayed Vault ($poolLabel)"
        }
        return "$core$langSuffix"
    }

    private fun formatPoolCount(size: Int): String {
        return if (size >= 1000) {
            String.format(Locale.US, "%,d tracks", size)
        } else {
            "$size tracks"
        }
    }

    private fun desiredLanguageForNextSlot(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        random: Random
    ): String? {
        if (session.shouldStayInActiveLanguage()) {
            return session.activeLanguage.takeIf { it.isNotBlank() && it != "unknown" }
        }
        val nextLang = session.chooseNextLanguageForNewStreak(index, random)
        return nextLang.takeIf { it.isNotBlank() && it != "unknown" }
    }

    // =========================================================================
    // 1. DJ STRETCH — Multi-Hop Sonic Bridge Across Whole Library
    // =========================================================================
    private fun generateStretchBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val emitted = ArrayList<Track>(batchSize)
        var current = session.lastEmittedTrack

        while (emitted.size < batchSize) {
            val desiredLang = desiredLanguageForNextSlot(index, session, random)
            // Pick a contrasting waypoint across the full library (different artist, moderate distance)
            val waypointPool = buildLanguageAwarePool(index, desiredLang)
            val waypoint = WholeLibrarySampler.selectBestWithGovernance(
                candidates = waypointPool,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                disallowArtist = current.artist,
                enforceArtistSpacing = true,
                scorer = { cand ->
                    val sim = WholeLibrarySampler.sonicSimilarity(current, cand, index)
                    // Favor intriguing medium-distance destinations (sim around 0.45..0.75) to bridge toward
                    1.0 - abs(sim - 0.58)
                },
                topK = if (index.size <= 16) 2 else 6,
                sampleBudget = 240
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = false
            ) ?: break

            // If we have room for at least 2 slots, insert a transitional bridge track between current & waypoint
            if (emitted.size + 1 < batchSize) {
                val bridgeCandidatePool = buildSonicNeighborPool(index, current, waypoint, desiredLang)
                val waypointKey = LibraryCatalogIndex.trackKey(waypoint)
                val bridge = WholeLibrarySampler.selectBestWithGovernance(
                    candidates = bridgeCandidatePool.filter {
                        LibraryCatalogIndex.trackKey(it) != waypointKey &&
                            LibraryCatalogIndex.normalizeArtist(it.artist) != LibraryCatalogIndex.normalizeArtist(waypoint.artist)
                    },
                    index = index,
                    session = session,
                    random = random,
                    preferredLanguage = desiredLang,
                    disallowArtist = current.artist,
                    enforceArtistSpacing = true,
                    scorer = { cand ->
                        val simPrev = WholeLibrarySampler.sonicSimilarity(current, cand, index)
                        val simNext = WholeLibrarySampler.sonicSimilarity(cand, waypoint, index)
                        // Ideal bridge maximizes the weaker leg + smooth midpoint balance
                        minOf(simPrev, simNext) * 1.35 + (simPrev + simNext) * 0.45 - abs(simPrev - simNext) * 0.40
                    },
                    topK = if (index.size <= 16) 1 else 3,
                    sampleBudget = 220
                )
                if (bridge != null) {
                    val taggedBridge = bridge.copy(smartShuffleReason = "DJ STRETCH • SONIC BRIDGE")
                    emitted.add(taggedBridge)
                    session.recordEmitted(taggedBridge, index, random)
                    current = taggedBridge
                }
            }

            if (emitted.size < batchSize && !session.isKeyEmitted(waypoint)) {
                val taggedWaypoint = waypoint.copy(smartShuffleReason = "DJ STRETCH • FLOW")
                emitted.add(taggedWaypoint)
                session.recordEmitted(taggedWaypoint, index, random)
                current = taggedWaypoint
            }
        }
        return emitted
    }

    // =========================================================================
    // 2. DJ GEMINI — Strict 2-Track Same-Artist Pairs (Preferring Diff Albums)
    // =========================================================================
    private fun generateGeminiBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val emitted = ArrayList<Track>(batchSize)

        // On the very first batch, immediately pair the anchor track with a 2nd track by the same artist!
        if (session.batchNumber == 1 && emitted.size < batchSize) {
            val anchorArtist = LibraryCatalogIndex.normalizeArtist(session.anchorTrack.artist)
            val anchorAlbum = LibraryCatalogIndex.normalizeAlbum(session.anchorTrack.album)
            val partner = pickSameArtistPartner(
                artistTracks = index.byArtist[anchorArtist].orEmpty(),
                avoidAlbums = setOf(anchorAlbum),
                session = session,
                random = random
            )
            if (partner != null) {
                val diffAlbum = LibraryCatalogIndex.normalizeAlbum(partner.album) != anchorAlbum &&
                    partner.album.isNotBlank()
                val label = if (diffAlbum) "DJ GEMINI • 2-FER • DIFF ALBUM" else "DJ GEMINI • 2-FER"
                val tagged = partner.copy(smartShuffleReason = label)
                emitted.add(tagged)
                session.recordEmitted(tagged, index, random, countTowardsArtistSpacing = true)
            }
            if (anchorArtist.isNotBlank()) {
                session.featuredBlockArtists.add(anchorArtist)
            }
        }

        // Now emit strict 2-track artist blocks sampled uniformly across the whole library
        while (emitted.size < batchSize) {
            val desiredLang = desiredLanguageForNextSlot(index, session, random)
            val nextArtist = selectArtistForBlock(
                candidateArtists = index.artistsWithTwoOrMoreTracks,
                minAvailableTracks = 2,
                index = index,
                session = session,
                desiredLang = desiredLang,
                random = random
            )

            if (nextArtist != null) {
                val eligible = index.byArtist[nextArtist].orEmpty()
                    .filter { !session.isKeyEmitted(it) }
                if (eligible.size >= 2) {
                    val freshEligible = eligible.filter { !session.isKeyOnCrossSessionCooldown(it) }
                        .ifEmpty { eligible }
                    val lead = freshEligible[random.nextInt(freshEligible.size)]
                    val leadAlbum = LibraryCatalogIndex.normalizeAlbum(lead.album)
                    val taggedLead = lead.copy(smartShuffleReason = "DJ GEMINI • PAIR 1/2")
                    emitted.add(taggedLead)
                    // Suspend artist spacing for the immediate 2nd track of the pair
                    session.recordEmitted(taggedLead, index, random, countTowardsArtistSpacing = false)

                    if (emitted.size < batchSize) {
                        val partner = pickSameArtistPartner(
                            artistTracks = eligible,
                            avoidAlbums = setOf(leadAlbum),
                            session = session,
                            random = random
                        )
                        if (partner != null) {
                            val diffAlbum = LibraryCatalogIndex.normalizeAlbum(partner.album) != leadAlbum &&
                                partner.album.isNotBlank()
                            val label = if (diffAlbum) "DJ GEMINI • 2-FER • DIFF ALBUM" else "DJ GEMINI • 2-FER"
                            val taggedPartner = partner.copy(smartShuffleReason = label)
                            emitted.add(taggedPartner)
                            session.recordEmitted(taggedPartner, index, random, countTowardsArtistSpacing = true)
                        }
                    }
                    session.featuredBlockArtists.add(nextArtist)
                    continue
                }
            }

            // Graceful fallback only after all 2+ track artists in the library are exhausted
            val single = WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true
            ) ?: break
            val tagged = single.copy(smartShuffleReason = "DJ GEMINI • SOLO CUT")
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    // =========================================================================
    // 3. DJ FREEZE — Tight Sonic Vibe, Genre & Era Pocket Lock
    // =========================================================================
    private fun generateFreezeBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val anchor = session.anchorTrack
        val anchorGenres = index.effectiveGenreTokens(anchor)
        val anchorYear = index.effectiveYear(anchor)
        val anchorLang = index.effectiveLanguage(anchor)
        val anchorDur = anchor.durationMs.coerceAtLeast(60_000L)

        // Build primary pocket from ALL tracks sharing any genre token with anchor across the whole library
        val primaryPocket = LinkedHashMap<String, Track>()
        for (token in anchorGenres) {
            for (t in index.byGenreToken[token].orEmpty()) {
                primaryPocket[LibraryCatalogIndex.trackKey(t)] = t
            }
        }
        val primaryPocketList = primaryPocket.values.toList()

        // Secondary pocket when explicit genre tags are sparse: same decade + similar duration + same language
        val secondaryPocketList = if (primaryPocketList.size < batchSize * 2) {
            val eraCandidates = if (anchorYear in 1900..2100) {
                index.tracksInYearWindow(anchorYear, radius = 8)
            } else {
                emptyList()
            }
            val langCandidates = if (anchorLang.isNotBlank()) {
                index.byLanguage[anchorLang].orEmpty()
            } else {
                emptyList()
            }
            (eraCandidates + langCandidates).distinctBy { LibraryCatalogIndex.trackKey(it) }
        } else {
            emptyList()
        }

        val pocketLabel = when {
            anchor.genre.isNotBlank() -> "${anchor.genre.trim().uppercase(Locale.US)} POCKET"
            anchorGenres.isNotEmpty() -> "${anchorGenres.first().uppercase(Locale.US)} POCKET"
            anchorYear in 1900..2100 -> "${(anchorYear / 10) * 10}s VIBE LOCK"
            else -> "VIBE POCKET"
        }
        session.activeRuleSummary = pocketLabel

        val emitted = ArrayList<Track>(batchSize)
        val freezeScorer: (Track) -> Double = { cand ->
            val sim = WholeLibrarySampler.sonicSimilarity(anchor, cand, index)
            val candGenres = index.effectiveGenreTokens(cand)
            val exactGenreBonus = if (anchorGenres.isNotEmpty() && candGenres.intersect(anchorGenres).isNotEmpty()) 0.45 else 0.0
            val durDiff = abs(cand.durationMs - anchorDur).toDouble() / anchorDur.toDouble()
            val paceBonus = (1.0 - durDiff).coerceIn(0.0, 1.0) * 0.20
            val langBonus = if (anchorLang.isNotBlank() && index.effectiveLanguage(cand) == anchorLang) 0.22 else 0.0
            sim + exactGenreBonus + paceBonus + langBonus
        }

        while (emitted.size < batchSize) {
            // Strictly exhaust the primary genre pocket FIRST before widening to secondary or full library
            val picked = WholeLibrarySampler.selectBestWithGovernance(
                candidates = primaryPocketList,
                index = index,
                session = session,
                random = random,
                preferredLanguage = anchorLang.takeIf { it.isNotBlank() },
                enforceArtistSpacing = true,
                scorer = freezeScorer,
                topK = if (primaryPocketList.size <= 16) 1 else 6,
                sampleBudget = 280
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = secondaryPocketList,
                index = index,
                session = session,
                random = random,
                preferredLanguage = anchorLang.takeIf { it.isNotBlank() },
                enforceArtistSpacing = true,
                scorer = freezeScorer,
                topK = 6,
                sampleBudget = 260
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = anchorLang.takeIf { it.isNotBlank() },
                enforceArtistSpacing = true,
                scorer = freezeScorer,
                topK = 6,
                sampleBudget = 260
            ) ?: break

            val isStrictMatch = anchorGenres.isNotEmpty() &&
                index.effectiveGenreTokens(picked).intersect(anchorGenres).isNotEmpty()
            val reason = if (isStrictMatch) {
                "DJ FREEZE • $pocketLabel"
            } else {
                "DJ FREEZE • SONIC MATCH"
            }
            val tagged = picked.copy(smartShuffleReason = reason)
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    // =========================================================================
    // 4. DJ TWOFER — Full-Library Covers, Live/Remix Versions & Title Echoes
    // =========================================================================
    private fun generateTwoferBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val emitted = ArrayList<Track>(batchSize)

        // Step 1 (batch 1): Immediately check if the anchor has a cover / live / remix / alternate take anywhere in the library!
        if (session.batchNumber == 1 && emitted.size < batchSize) {
            val anchorNormTitle = LibraryCatalogIndex.normalizeBaseTitle(session.anchorTrack.title)
            val anchorArtist = LibraryCatalogIndex.normalizeArtist(session.anchorTrack.artist)
            val siblings = index.byNormalizedTitle[anchorNormTitle].orEmpty()
                .filter { !session.isKeyEmitted(it) }
            if (siblings.isNotEmpty()) {
                val bestTwin = siblings.maxByOrNull { cand ->
                    var score = 0
                    if (LibraryCatalogIndex.normalizeArtist(cand.artist) != anchorArtist) score += 30 // Cover!
                    if (LibraryCatalogIndex.isAlternateVersionTitle(cand.title)) score += 20 // Live / Remix / Acoustic!
                    if (LibraryCatalogIndex.normalizeAlbum(cand.album) != LibraryCatalogIndex.normalizeAlbum(session.anchorTrack.album)) score += 10
                    score
                }
                if (bestTwin != null) {
                    val isCover = LibraryCatalogIndex.normalizeArtist(bestTwin.artist) != anchorArtist
                    val tag = when {
                        isCover && LibraryCatalogIndex.isAlternateVersionTitle(bestTwin.title) -> "DJ TWOFER • LIVE / COVER"
                        isCover -> "DJ TWOFER • COVER VERSION"
                        else -> "DJ TWOFER • ALT VERSION"
                    }
                    val tagged = bestTwin.copy(smartShuffleReason = tag)
                    emitted.add(tagged)
                    session.recordEmitted(tagged, index, random)
                    session.usedTwoferTitles.add(anchorNormTitle)
                }
            }
        }

        // Step 2: Uniformly sample true version/cover title clusters from across the ENTIRE library
        val remainingClusters = index.versionClusterTitles
            .filter { it !in session.usedTwoferTitles }
            .shuffled(random)

        for (normTitle in remainingClusters) {
            if (emitted.size >= batchSize) break
            val cluster = index.byNormalizedTitle[normTitle].orEmpty()
                .filter { !session.isKeyEmitted(it) }
            if (cluster.size < 2) {
                session.usedTwoferTitles.add(normTitle)
                continue
            }

            // Prefer pairing two different artists (covers!) or an original + live/remix take
            val first = cluster.firstOrNull { !LibraryCatalogIndex.isAlternateVersionTitle(it.title) }
                ?: cluster.first()
            val firstKey = LibraryCatalogIndex.trackKey(first)
            val firstArtist = LibraryCatalogIndex.normalizeArtist(first.artist)
            val second = cluster.filter { LibraryCatalogIndex.trackKey(it) != firstKey }
                .maxByOrNull { cand ->
                    var s = 0
                    if (LibraryCatalogIndex.normalizeArtist(cand.artist) != firstArtist) s += 30
                    if (LibraryCatalogIndex.isAlternateVersionTitle(cand.title)) s += 20
                    if (LibraryCatalogIndex.normalizeAlbum(cand.album) != LibraryCatalogIndex.normalizeAlbum(first.album)) s += 10
                    s
                } ?: continue

            session.usedTwoferTitles.add(normTitle)
            val isCover = LibraryCatalogIndex.normalizeArtist(second.artist) != firstArtist
            val secondTag = when {
                isCover && LibraryCatalogIndex.isAlternateVersionTitle(second.title) -> "DJ TWOFER • LIVE / COVER"
                isCover -> "DJ TWOFER • COVER PAIR"
                else -> "DJ TWOFER • ALT TAKE"
            }

            val taggedFirst = first.copy(smartShuffleReason = "DJ TWOFER • ORIGINAL")
            emitted.add(taggedFirst)
            session.recordEmitted(taggedFirst, index, random)

            if (emitted.size < batchSize) {
                val taggedSecond = second.copy(smartShuffleReason = secondTag)
                emitted.add(taggedSecond)
                session.recordEmitted(taggedSecond, index, random)
            }
        }

        // Step 3: When exact version clusters are spent, pair distinctive shared-title-keyword echoes across artists
        if (emitted.size < batchSize) {
            val sampledKeywords = WholeLibrarySampler.sampleUniform(index.titleEchoKeywords, 180, random)
            for (keyword in sampledKeywords) {
                if (emitted.size >= batchSize) break
                val pool = index.byTitleKeyword[keyword].orEmpty()
                    .filter { !session.isKeyEmitted(it) && !session.isKeyOnCrossSessionCooldown(it) }
                if (pool.size < 2) continue
                val shuffled = pool.shuffled(random)
                val first = shuffled.first()
                val firstArtist = LibraryCatalogIndex.normalizeArtist(first.artist)
                val second = shuffled.firstOrNull {
                    LibraryCatalogIndex.normalizeArtist(it.artist) != firstArtist
                } ?: continue

                val kwUpper = keyword.uppercase(Locale.US)
                val taggedFirst = first.copy(smartShuffleReason = "DJ TWOFER • ECHO '$kwUpper'")
                emitted.add(taggedFirst)
                session.recordEmitted(taggedFirst, index, random)

                if (emitted.size < batchSize) {
                    val taggedSecond = second.copy(smartShuffleReason = "DJ TWOFER • TITLE ECHO")
                    emitted.add(taggedSecond)
                    session.recordEmitted(taggedSecond, index, random)
                }
            }
        }

        // Step 4: Final graceful fallback for tiny libraries with no remaining title echoes
        while (emitted.size < batchSize) {
            val desiredLang = desiredLanguageForNextSlot(index, session, random)
            val fallback = WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true
            ) ?: break
            val tagged = fallback.copy(smartShuffleReason = "DJ TWOFER • COMPANION")
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    // =========================================================================
    // 5. DJ DOPPELGÄNGER — Strictly Different Artist, Maximum Sonic Twin Match
    // =========================================================================
    private fun generateDoppelgangerBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val emitted = ArrayList<Track>(batchSize)
        var current = session.lastEmittedTrack

        while (emitted.size < batchSize) {
            val desiredLang = desiredLanguageForNextSlot(index, session, random)
            val candidatePool = buildSonicNeighborPool(index, current, null, desiredLang)

            val twin = WholeLibrarySampler.selectBestWithGovernance(
                candidates = candidatePool,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                disallowArtist = current.artist, // HARD EXCLUSION: always a different artist!
                enforceArtistSpacing = true,
                scorer = { cand ->
                    val sim = WholeLibrarySampler.sonicSimilarity(current, cand, index)
                    val curGenres = index.effectiveGenreTokens(current)
                    val candGenres = index.effectiveGenreTokens(cand)
                    val sharedGenreBonus = if (curGenres.isNotEmpty() && curGenres.intersect(candGenres).isNotEmpty()) 0.35 else 0.0
                    val curYear = index.effectiveYear(current)
                    val candYear = index.effectiveYear(cand)
                    val eraBonus = if (curYear in 1900..2100 && candYear in 1900..2100 && abs(curYear - candYear) <= 5) 0.22 else 0.0
                    sim + sharedGenreBonus + eraBonus
                },
                topK = if (index.size <= 16) 1 else 3,
                sampleBudget = 260
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                disallowArtist = current.artist,
                enforceArtistSpacing = false,
                scorer = { cand -> WholeLibrarySampler.sonicSimilarity(current, cand, index) },
                topK = 2,
                sampleBudget = 240
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                enforceArtistSpacing = false
            ) ?: break

            val tagged = twin.copy(smartShuffleReason = "DJ DOPPELGÄNGER • SONIC TWIN")
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
            current = tagged
        }
        return emitted
    }

    // =========================================================================
    // 6. DJ GROUPIE — Curated 3-Track Artist Mini-Sets Across Discography
    // =========================================================================
    private fun generateGroupieBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val emitted = ArrayList<Track>(batchSize)

        // Batch 1: Complete the anchor artist's 3-track mini-set (SET 2/3 & SET 3/3) from across the whole library!
        if (session.batchNumber == 1 && emitted.size < batchSize) {
            val anchorArtist = LibraryCatalogIndex.normalizeArtist(session.anchorTrack.artist)
            val usedAlbums = mutableSetOf(LibraryCatalogIndex.normalizeAlbum(session.anchorTrack.album))
            var setPos = 2
            while (setPos <= 3 && emitted.size < batchSize) {
                val pick = pickSameArtistPartner(
                    artistTracks = index.byArtist[anchorArtist].orEmpty(),
                    avoidAlbums = usedAlbums,
                    session = session,
                    random = random,
                    preferDeepCut = (setPos == 3),
                    index = index
                ) ?: break
                val tagged = pick.copy(smartShuffleReason = "DJ GROUPIE • SET $setPos/3")
                emitted.add(tagged)
                usedAlbums.add(LibraryCatalogIndex.normalizeAlbum(pick.album))
                // Apply artist spacing when the mini-set concludes
                session.recordEmitted(tagged, index, random, countTowardsArtistSpacing = (setPos == 3))
                setPos++
            }
            if (anchorArtist.isNotBlank()) {
                session.featuredBlockArtists.add(anchorArtist)
            }
        }

        // Subsequent spotlights: uniformly select 3+ track artists across the whole library
        while (emitted.size < batchSize) {
            val desiredLang = desiredLanguageForNextSlot(index, session, random)
            val spotlightArtist = selectArtistForBlock(
                candidateArtists = index.artistsWithThreeOrMoreTracks,
                minAvailableTracks = 3,
                index = index,
                session = session,
                desiredLang = desiredLang,
                random = random
            ) ?: selectArtistForBlock(
                candidateArtists = index.artistsWithTwoOrMoreTracks,
                minAvailableTracks = 2,
                index = index,
                session = session,
                desiredLang = desiredLang,
                random = random
            )

            if (spotlightArtist != null) {
                val eligible = index.byArtist[spotlightArtist].orEmpty()
                    .filter { !session.isKeyEmitted(it) }
                val setTotal = minOf(3, eligible.size, batchSize - emitted.size)
                if (setTotal >= 2) {
                    val chosenArc = buildThreeTrackArtistArc(eligible, setTotal, index, random)
                    for ((idxInSet, trk) in chosenArc.withIndex()) {
                        val pos = idxInSet + 1
                        val isLastInSet = (pos == chosenArc.size)
                        val tagged = trk.copy(smartShuffleReason = "DJ GROUPIE • SET $pos/$setTotal")
                        emitted.add(tagged)
                        session.recordEmitted(tagged, index, random, countTowardsArtistSpacing = isLastInSet)
                    }
                    session.featuredBlockArtists.add(spotlightArtist)
                    continue
                }
            }

            // Graceful fallback only if no multi-track artists remain
            val single = WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true
            ) ?: break
            val tagged = single.copy(smartShuffleReason = "DJ GROUPIE • SPOTLIGHT")
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    // =========================================================================
    // 7. DJ CONTEMPO — Strict Era Time Machine (±5 Years, Widening to ±7)
    // =========================================================================
    private fun generateContempoBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        val anchorYear = index.effectiveYear(session.anchorTrack).takeIf { it in 1900..2100 }
            ?: resolveMedianLibraryYear(index)

        var radius = 5
        var eraPool = if (anchorYear in 1900..2100) {
            index.tracksInYearWindow(anchorYear, radius = 5)
        } else {
            emptyList()
        }
        val availableStrict = eraPool.count { !session.isKeyEmitted(it) }
        if (anchorYear in 1900..2100 && availableStrict < 25) {
            val widened = index.tracksInYearWindow(anchorYear, radius = 7)
            if (widened.size > eraPool.size) {
                eraPool = widened
                radius = 7
            }
        }
        session.activeRuleSummary = if (anchorYear in 1900..2100) {
            "${anchorYear - radius}–${anchorYear + radius} Era"
        } else {
            "Era Time Machine"
        }

        val emitted = ArrayList<Track>(batchSize)
        while (emitted.size < batchSize) {
            val desiredLang = desiredLanguageForNextSlot(index, session, random)
            val picked = WholeLibrarySampler.selectBestWithGovernance(
                candidates = eraPool,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                scorer = if (anchorYear in 1900..2100) {
                    { cand ->
                        val yr = index.effectiveYear(cand)
                        val diff = abs(yr - anchorYear)
                        (1.0 - diff / 10.0).coerceIn(0.0, 1.0) + random.nextDouble() * 0.35
                    }
                } else null,
                topK = 8,
                sampleBudget = 280
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                scorer = if (anchorYear in 1900..2100) {
                    { cand ->
                        val yr = index.effectiveYear(cand)
                        if (yr in 1900..2100) 1.0 / (1.0 + abs(yr - anchorYear)) else 0.05
                    }
                } else null,
                topK = 8,
                sampleBudget = 260
            ) ?: break

            val yr = index.effectiveYear(picked)
            val reason = if (yr in 1900..2100) "DJ CONTEMPO • $yr ERA" else "DJ CONTEMPO • ERA FLOW"
            val tagged = picked.copy(smartShuffleReason = reason)
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    // =========================================================================
    // 8. DJ CRATE DIGGER — Unplayed Vault, Deep Album Cuts & Dormant Artists
    // =========================================================================
    private fun generateCrateDiggerBatch(
        index: LibraryCatalogIndex,
        session: MixSessionState,
        batchSize: Int,
        random: Random
    ): List<Track> {
        // Tier 1: Strictly unplayed, non-favorite, deep album tracks (trackIndex >= 4) across whole library
        val deepUnplayedVault = ArrayList<Track>()
        // Tier 2: Any strictly unplayed non-favorite track across whole library
        val unplayedVault = ArrayList<Track>()
        // Tier 3: Low-play non-favorite dormant tracks (playCount <= 2)
        val lowPlayDormant = ArrayList<Track>()

        for (track in index.allTracks) {
            if (session.isKeyEmitted(track)) continue
            val plays = index.effectivePlayCount(track)
            if (plays == 0 && !track.isFavorite) {
                unplayedVault.add(track)
                if (track.trackIndex >= 4) {
                    deepUnplayedVault.add(track)
                }
            } else if (plays <= 2 && !track.isFavorite) {
                lowPlayDormant.add(track)
            }
        }

        val emitted = ArrayList<Track>(batchSize)
        val crateScorer: (Track) -> Double = { cand ->
            val plays = index.effectivePlayCount(cand)
            val skips = index.effectiveSkipCount(cand)
            val deepIndexBonus = when {
                cand.trackIndex >= 7 -> 0.45
                cand.trackIndex >= 4 -> 0.28
                else -> 0.0
            }
            val virginBonus = if (plays == 0) 0.55 else (0.25 / (1 + plays))
            val lowSkipBonus = if (skips == 0) 0.12 else 0.0
            val favPenalty = if (cand.isFavorite) -0.45 else 0.0
            virginBonus + deepIndexBonus + lowSkipBonus + favPenalty + random.nextDouble() * 0.30
        }

        while (emitted.size < batchSize) {
            val desiredLang = desiredLanguageForNextSlot(index, session, random)
            // Prefer deep unplayed cuts 65% of the time when available, otherwise any unplayed vault gem
            val primaryPool = if (deepUnplayedVault.isNotEmpty() && random.nextDouble() < 0.65) {
                deepUnplayedVault
            } else {
                unplayedVault
            }

            val picked = WholeLibrarySampler.selectBestWithGovernance(
                candidates = primaryPool,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                scorer = crateScorer,
                topK = if (index.size <= 16) 1 else 8,
                sampleBudget = 280
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = unplayedVault,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                scorer = crateScorer,
                topK = 8,
                sampleBudget = 280
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = lowPlayDormant,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                scorer = crateScorer,
                topK = 8,
                sampleBudget = 260
            ) ?: WholeLibrarySampler.selectBestWithGovernance(
                candidates = index.allTracks,
                index = index,
                session = session,
                random = random,
                preferredLanguage = desiredLang,
                enforceArtistSpacing = true,
                scorer = crateScorer,
                topK = 8,
                sampleBudget = 240
            ) ?: break

            val plays = index.effectivePlayCount(picked)
            val reason = when {
                plays == 0 && picked.trackIndex >= 4 -> "DJ CRATE • DEEP CUT #${picked.trackIndex}"
                plays == 0 -> "DJ CRATE • UNPLAYED VAULT"
                else -> "DJ CRATE • DORMANT GEM"
            }
            val tagged = picked.copy(smartShuffleReason = reason)
            emitted.add(tagged)
            session.recordEmitted(tagged, index, random)
        }
        return emitted
    }

    // =========================================================================
    // Shared Helpers
    // =========================================================================

    private fun buildLanguageAwarePool(
        index: LibraryCatalogIndex,
        desiredLang: String?
    ): List<Track> {
        if (desiredLang.isNullOrBlank()) return index.allTracks
        val langTracks = index.byLanguage[desiredLang].orEmpty()
        return if (langTracks.size >= 4) langTracks else index.allTracks
    }

    private fun buildSonicNeighborPool(
        index: LibraryCatalogIndex,
        reference: Track,
        target: Track?,
        desiredLang: String?
    ): List<Track> {
        val merged = LinkedHashMap<String, Track>()
        val genres = index.effectiveGenreTokens(reference) +
            (target?.let { index.effectiveGenreTokens(it) }.orEmpty())
        for (token in genres) {
            for (t in index.byGenreToken[token].orEmpty()) {
                merged[LibraryCatalogIndex.trackKey(t)] = t
            }
        }
        val refYear = index.effectiveYear(reference)
        if (refYear in 1900..2100) {
            for (t in index.tracksInYearWindow(refYear, radius = 6)) {
                merged[LibraryCatalogIndex.trackKey(t)] = t
            }
        }
        if (!desiredLang.isNullOrBlank()) {
            for (t in index.byLanguage[desiredLang].orEmpty()) {
                merged[LibraryCatalogIndex.trackKey(t)] = t
            }
        }
        return if (merged.size >= 16) merged.values.toList() else index.allTracks
    }

    private fun pickSameArtistPartner(
        artistTracks: List<Track>,
        avoidAlbums: Set<String>,
        session: MixSessionState,
        random: Random,
        preferDeepCut: Boolean = false,
        index: LibraryCatalogIndex? = null
    ): Track? {
        val eligible = artistTracks.filter { !session.isKeyEmitted(it) }
        if (eligible.isEmpty()) return null

        val fresh = eligible.filter { !session.isKeyOnCrossSessionCooldown(it) }.ifEmpty { eligible }
        val diffAlbum = fresh.filter {
            val alb = LibraryCatalogIndex.normalizeAlbum(it.album)
            alb.isNotBlank() && alb !in avoidAlbums
        }.ifEmpty { fresh }

        if (preferDeepCut && index != null) {
            val unplayed = diffAlbum.filter { index.effectivePlayCount(it) == 0 }
                .ifEmpty { diffAlbum }
            return unplayed.maxByOrNull { it.trackIndex } ?: unplayed[random.nextInt(unplayed.size)]
        }
        return diffAlbum[random.nextInt(diffAlbum.size)]
    }

    private fun selectArtistForBlock(
        candidateArtists: List<String>,
        minAvailableTracks: Int,
        index: LibraryCatalogIndex,
        session: MixSessionState,
        desiredLang: String?,
        random: Random
    ): String? {
        if (candidateArtists.isEmpty()) return null
        val sampled = WholeLibrarySampler.sampleUniform(candidateArtists, 120, random)

        var fallbackArtist: String? = null
        var anyLangArtist: String? = null

        for (artistKey in sampled) {
            if (artistKey in session.featuredBlockArtists || artistKey in session.recentArtists) continue
            val eligible = index.byArtist[artistKey].orEmpty().filter { !session.isKeyEmitted(it) }
            if (eligible.size < minAvailableTracks) continue

            if (fallbackArtist == null) fallbackArtist = artistKey
            val freshCount = eligible.count { !session.isKeyOnCrossSessionCooldown(it) }
            if (freshCount >= minAvailableTracks) {
                if (anyLangArtist == null) anyLangArtist = artistKey
                if (desiredLang.isNullOrBlank() || eligible.any { index.effectiveLanguage(it) == desiredLang }) {
                    return artistKey
                }
            }
        }
        return anyLangArtist ?: fallbackArtist
    }

    private fun buildThreeTrackArtistArc(
        eligible: List<Track>,
        count: Int,
        index: LibraryCatalogIndex,
        random: Random
    ): List<Track> {
        val fresh = eligible.filter { !it.isFavorite }.ifEmpty { eligible }
        val chosen = ArrayList<Track>(count)
        val usedKeys = HashSet<String>()
        val usedAlbums = HashSet<String>()

        // 1. Signature / Favorite / Highest-completion opener
        val signaturePool = eligible.sortedByDescending {
            (if (it.isFavorite) 100 else 0) + index.effectiveCompletionCount(it) * 10 + index.effectivePlayCount(it)
        }
        val opener = signaturePool.take(minOf(3, signaturePool.size)).random(random)
        chosen.add(opener)
        usedKeys.add(LibraryCatalogIndex.trackKey(opener))
        usedAlbums.add(LibraryCatalogIndex.normalizeAlbum(opener.album))

        // 2. Contrasting album cut
        if (chosen.size < count) {
            val remaining = eligible.filter { LibraryCatalogIndex.trackKey(it) !in usedKeys }
            val diffAlbum = remaining.filter {
                val alb = LibraryCatalogIndex.normalizeAlbum(it.album)
                alb.isNotBlank() && alb !in usedAlbums
            }.ifEmpty { remaining }
            if (diffAlbum.isNotEmpty()) {
                val mid = diffAlbum[random.nextInt(diffAlbum.size)]
                chosen.add(mid)
                usedKeys.add(LibraryCatalogIndex.trackKey(mid))
                usedAlbums.add(LibraryCatalogIndex.normalizeAlbum(mid.album))
            }
        }

        // 3. Unplayed or deepest album cut
        if (chosen.size < count) {
            val remaining = eligible.filter { LibraryCatalogIndex.trackKey(it) !in usedKeys }
            val deepPool = remaining.filter { index.effectivePlayCount(it) == 0 }
                .ifEmpty { fresh.filter { LibraryCatalogIndex.trackKey(it) !in usedKeys }.ifEmpty { remaining } }
            val diffAlbumDeep = deepPool.filter {
                val alb = LibraryCatalogIndex.normalizeAlbum(it.album)
                alb.isNotBlank() && alb !in usedAlbums
            }.ifEmpty { deepPool }
            if (diffAlbumDeep.isNotEmpty()) {
                val closer = diffAlbumDeep.sortedByDescending { it.trackIndex }
                    .take(minOf(3, diffAlbumDeep.size))
                    .random(random)
                chosen.add(closer)
            }
        }

        return chosen
    }

    private fun resolveMedianLibraryYear(index: LibraryCatalogIndex): Int {
        val years = index.byYear.keys.sorted()
        return if (years.isNotEmpty()) years[years.size / 2] else 0
    }
}
