package com.example.data.player

import com.example.model.Track
import java.util.Locale
import kotlin.math.abs

/**
 * Lightweight, offline-first song language detection result.
 */
data class DetectedSongLanguage(
    val code: String = "",
    val displayName: String = "",
    val confidence: Float = 0f,
    val source: String = ""
) {
    val isKnown: Boolean get() = code.isNotBlank()
}

/**
 * Fast, zero-cost, offline-first song language detector and language-momentum sequencer.
 *
 * Detection pipeline (ordered from strongest to lightest signal):
 * 1. Unicode script analysis (`Character.UnicodeScript`) on lyrics, title, album, and artist.
 * 2. Genre / folder / file-path / album keyword signals (e.g. Bollywood, Kollywood, K-Pop, J-Pop, Latin).
 * 3. Persisted `track.languageCode` reuse when already stored in Room.
 * 4. Compact romanized / Latin-script lexical scoring on lyrics and titles (Hindi, Tamil, Telugu,
 *    Punjabi, Spanish, French, Portuguese, Italian, German, English).
 * 5. Artist-level language inheritance: once an artist's dominant language is known across catalog
 *    tracks, unlabeled tracks by the same primary artist automatically inherit it.
 */
object SongLanguageDetector {

    private val LRC_TAG_REGEX = Regex("""\[[^\]]*]""")
    private val WORD_SPLIT_REGEX = Regex("""[^\p{L}']+""")
    private val PATH_SPLIT_REGEX = Regex("""[/\\_\-\.\(\)\[\]\s]+""")

    private val LANGUAGE_DISPLAY_NAMES = mapOf(
        "en" to "English",
        "hi" to "Hindi",
        "ta" to "Tamil",
        "te" to "Telugu",
        "ml" to "Malayalam",
        "kn" to "Kannada",
        "bn" to "Bengali",
        "pa" to "Punjabi",
        "gu" to "Gujarati",
        "mr" to "Marathi",
        "ur" to "Urdu",
        "ja" to "Japanese",
        "ko" to "Korean",
        "zh" to "Chinese",
        "es" to "Spanish",
        "fr" to "French",
        "it" to "Italian",
        "de" to "German",
        "pt" to "Portuguese",
        "ar" to "Arabic",
        "ru" to "Russian",
        "tr" to "Turkish",
        "th" to "Thai",
        "vi" to "Vietnamese",
        "el" to "Greek",
        "he" to "Hebrew",
        "instrumental" to "Instrumental"
    )

    // Keyword hints checked against genre, filePath/folder, album, and title
    private val KEYWORD_LANGUAGE_RULES: List<Pair<String, Set<String>>> = listOf(
        "hi" to setOf(
            "hindi", "bollywood", "hindustani", "filmi", "indipop", "desi",
            "ghazal", "qawwali", "sufi", "bhajan", "indian pop", "hindi pop", "bollywood retro"
        ),
        "ta" to setOf("tamil", "kollywood", "carnatic", "tamizh", "kuthu"),
        "te" to setOf("telugu", "tollywood"),
        "ml" to setOf("malayalam", "mollywood"),
        "kn" to setOf("kannada", "sandalwood"),
        "pa" to setOf("punjabi", "bhangra", "gurbani", "panjabi"),
        "bn" to setOf("bengali", "bangla", "rabindra", "rabindrasangeet", "nazrul"),
        "mr" to setOf("marathi", "lavani", "natyasangeet"),
        "gu" to setOf("gujarati", "garba", "dandiya"),
        "ur" to setOf("urdu", "pakistani"),
        "ko" to setOf("k-pop", "kpop", "korean", "k-indie", "k-hip", "k-r&b", "kdrama", "k-drama", "hangul"),
        "ja" to setOf("j-pop", "jpop", "j-rock", "jrock", "japanese", "anime", "enka", "city pop", "shibuya"),
        "zh" to setOf("c-pop", "cpop", "mandopop", "cantopop", "chinese", "mandarin", "cantonese"),
        "es" to setOf(
            "spanish", "espanol", "español", "latin", "reggaeton", "salsa", "bachata",
            "flamenco", "cumbia", "mariachi", "ranchera", "corrido", "urbano latino", "latino", "rock en espanol"
        ),
        "fr" to setOf("french", "francais", "français", "chanson", "variete francaise", "variété française"),
        "it" to setOf("italian", "italiano", "canzone", "italo"),
        "de" to setOf("german", "deutsch", "schlager", "krautrock", "ndw"),
        "pt" to setOf("portuguese", "portugues", "português", "bossa nova", "mpb", "samba", "sertanejo", "fado", "brasileira", "pagode"),
        "ar" to setOf("arabic", "khaliji", "dabke", "chaabi", "levantine"),
        "tr" to setOf("turkish", "turkce", "türkçe", "anatolian"),
        "ru" to setOf("russian", "русский"),
        "vi" to setOf("vietnamese", "v-pop", "vpop"),
        "th" to setOf("thai", "t-pop", "luk thung")
    )

    // Compact, high-signal romanized lexical cues for Latin-script titles & lyrics
    private val ROMANIZED_LEXICON: Map<String, Set<String>> = mapOf(
        "hi" to setOf(
            "tum", "tumhe", "tumhare", "tujhe", "tujhse", "tujhko", "mujhe", "mujhse", "mujhko",
            "mera", "meri", "mere", "tera", "teri", "tere", "hamara", "hum", "humko", "humne",
            "dil", "pyaar", "pyar", "ishq", "mohabbat", "zindagi", "duniya", "khuda", "sanam",
            "yaad", "yaadein", "saath", "saathi", "raat", "chaand", "chand", "chandni", "aankhon",
            "aankhein", "khwab", "sapna", "sapne", "baarish", "barish", "hawa", "lamhe", "pal",
            "nahi", "nahin", "kuch", "kaise", "kabhi", "kyun", "kyon", "haan", "bina", "sirf",
            "deewana", "deewani", "jaane", "jaan", "chahun", "chahoon", "chahta", "intezaar",
            "wafa", "bewafa", "dard", "ashq", "muskurane", "khamoshiyan", "aashiqui", "kesariya",
            "kalank", "gerua", "zaalima", "channa", "mereya", "kabira", "kun", "faya", "agar",
            "raabta", "shayad", "hawaa", "sajni", "piya", "baawra", "bairan", "naina", "saiyaan",
            "hai", "hain", "hoon", "tha", "thi", "thee", "kya", "mein", "main", "aur", "se", "ko", "ka", "ki", "ke"
        ),
        "pa" to setOf(
            "jatt", "sohneya", "sohniye", "mahi", "mahiya", "yaari", "patiala", "pind",
            "mundey", "kudi", "kudiye", "nachle", "dhol", "ranjha", "gallan", "makhna",
            "sajna", "balle", "gabru", "mutiyar", "ve", "ni", "tenu", "mainu", "saanu",
            "tuhada", "channa", "punjab", "chan", "akhiyan", "rabba", "vich", "karda", "kardi"
        ),
        "ta" to setOf(
            "kadhal", "kaadhal", "uyire", "enakkaga", "unakkaga", "kannamma", "nenje", "poove",
            "mazhai", "vaazhkai", "anbe", "munbe", "vaseegara", "ennai", "unnai", "thalli",
            "pogathey", "minnale", "kanmani", "naan", "nee", "azhagiye", "kaatru", "veliyidai",
            "malare", "kannathil", "muthamittal", "venmathiye", "hosanna", "nenjukkul", "peidhidum"
        ),
        "te" to setOf(
            "prema", "nuvvu", "nenu", "manasu", "gunde", "hrudayam", "cheliya", "chitti",
            "pilla", "oka", "neeve", "ninnu", "neetho", "butta", "bomma", "samajavaragamana",
            "undiporaadhey", "inkem", "kaavaale", "srivalli", "naatu", "oo", "antava", "telusa"
        ),
        "ml" to setOf(
            "pranayam", "mazha", "hridayam", "malare", "entammede", "jimikki", "kammal",
            "neelakasham", "pachakadal", "chuvanna", "bhoomi", "aaranne", "karale", "ennum"
        ),
        "es" to setOf(
            "amor", "corazon", "corazón", "noche", "siempre", "contigo", "vida", "quiero",
            "eres", "todo", "nada", "cuando", "donde", "dónde", "tiempo", "alma", "cielo",
            "fuego", "beso", "besos", "llorar", "bailar", "estoy", "tengo", "como", "cómo",
            "porque", "para", "pero", "esta", "está", "este", "esto", "estos", "sin", "por",
            "que", "qué", "mas", "más", "mi", "mis", "tus", "yo", "conmigo", "corazones", "sueno", "sueño"
        ),
        "fr" to setOf(
            "amour", "coeur", "cœur", "nuit", "toujours", "jamais", "avec", "pour", "dans",
            "monde", "temps", "soleil", "reve", "rêve", "moi", "toi", "nous", "vous", "suis",
            "pas", "plus", "mais", "une", "les", "des", "aux", "cette", "tout", "rien",
            "merci", "chanson", "vie", "je", "tu", "elle", "elle", "etre", "être", "sans"
        ),
        "pt" to setOf(
            "saudade", "saudades", "coracao", "coração", "voce", "você", "nao", "não",
            "tudo", "noite", "sempre", "meu", "minha", "teu", "tua", "quero", "estou",
            "muito", "assim", "agora", "olhos", "beijo", "beijos", "tambem", "também", "entao", "então"
        ),
        "it" to setOf(
            "amore", "cuore", "notte", "sempre", "vita", "mondo", "sole", "tempo", "senza",
            "ancora", "quando", "dove", "sono", "sei", "tutto", "niente", "perche", "perché",
            "mio", "mia", "tuo", "tua", "cosa", "vorrei", "bacio", "stelle", "sogno", "insieme"
        ),
        "de" to setOf(
            "liebe", "herz", "nacht", "immer", "leben", "welt", "zeit", "dich", "mich",
            "nicht", "mein", "dein", "sein", "und", "ich", "bin", "wir", "sind", "aber",
            "oder", "auch", "noch", "wenn", "weil", "traum", "schon", "schön", "keine", "wieder"
        )
    )

    // Unambiguous non-English words where even 1 hit in a short title is strongly indicative
    private val HIGH_SIGNAL_SINGLE_WORDS: Map<String, Set<String>> = mapOf(
        "hi" to setOf(
            "zindagi", "mohabbat", "ishq", "aashiqui", "khamoshiyan", "muskurane", "kesariya",
            "channa", "mereya", "kabira", "raabta", "deewana", "deewani", "intezaar", "khuda",
            "pyaar", "tumhare", "tujhe", "mujhe", "aankhon", "baarish", "sajni", "saiyaan", "zaalima"
        ),
        "pa" to setOf("sohneya", "sohniye", "bhangra", "patiala", "makhna", "mutiyar", "gabru", "akhiyan"),
        "ta" to setOf("vaseegara", "kannamma", "vaazhkai", "enakkaga", "unakkaga", "pogathey", "minnale", "azhagiye"),
        "te" to setOf("samajavaragamana", "undiporaadhey", "hrudayam", "cheliya", "nuvvu", "srivalli"),
        "es" to setOf("corazón", "reggaeton", "contigo", "conmigo", "quiero", "siempre"),
        "fr" to setOf("toujours", "chanson", "cœur", "soleil", "jamais"),
        "pt" to setOf("saudade", "saudades", "coração", "você"),
        "it" to setOf("perché", "vorrei", "insieme", "cuore"),
        "de" to setOf("schön", "liebe", "nicht", "wieder")
    )

    private val ENGLISH_CUES = setOf(
        "the", "and", "you", "your", "that", "this", "with", "from", "have", "been",
        "will", "would", "could", "should", "just", "like", "what", "when", "where",
        "never", "always", "about", "around", "through", "before", "after", "night",
        "heart", "love", "baby", "yeah", "gonna", "wanna", "don't", "can't", "won't",
        "i'm", "you're", "it's", "that's", "we're", "they're", "there", "their", "here",
        "know", "feel", "want", "need", "time", "world", "away", "back", "down", "into",
        "over", "under", "again", "still", "every", "little", "because", "something", "nothing",
        "everything", "someone", "tonight", "forever", "together", "without", "within", "myself"
    )

    private val WESTERN_ENGLISH_GENRES = setOf(
        "rock", "classic rock", "alternative", "alternative rock", "indie", "indie rock",
        "indie pop", "country", "blues", "folk", "americana", "bluegrass", "punk",
        "grunge", "metal", "heavy metal", "hard rock", "hip-hop", "hip hop", "rap",
        "r&b", "soul", "funk", "disco", "synthpop", "new wave", "post-punk", "britpop"
    )

    private val INSTRUMENTAL_GENRES = setOf(
        "classical", "orchestral", "instrumental", "ambient", "new age", "chamber", "baroque"
    )

    fun displayNameForCode(code: String): String {
        val normalized = normalizeCode(code)
        if (normalized.isBlank()) return ""
        return LANGUAGE_DISPLAY_NAMES[normalized] ?: normalized.uppercase(Locale.ROOT)
    }

    fun normalizeCode(raw: String): String {
        val clean = raw.trim().lowercase(Locale.ROOT)
        if (clean.isBlank()) return ""
        if (clean in LANGUAGE_DISPLAY_NAMES) return clean
        // Map full language names back to canonical codes
        LANGUAGE_DISPLAY_NAMES.entries.firstOrNull { it.value.equals(clean, ignoreCase = true) }
            ?.let { return it.key }
        return when (clean) {
            "eng", "english" -> "en"
            "hin", "hindi", "bollywood", "hinglish" -> "hi"
            "tam", "tamil" -> "ta"
            "tel", "telugu" -> "te"
            "mal", "malayalam" -> "ml"
            "kan", "kannada" -> "kn"
            "ben", "bengali", "bangla" -> "bn"
            "pan", "punjabi" -> "pa"
            "guj", "gujarati" -> "gu"
            "mar", "marathi" -> "mr"
            "urd", "urdu" -> "ur"
            "jpn", "japanese", "jpop", "j-pop" -> "ja"
            "kor", "korean", "kpop", "k-pop" -> "ko"
            "zho", "chi", "chinese", "mandarin", "cantonese" -> "zh"
            "spa", "spanish", "latin", "español", "espanol" -> "es"
            "fra", "fre", "french", "français", "francais" -> "fr"
            "ita", "italian", "italiano" -> "it"
            "deu", "ger", "german", "deutsch" -> "de"
            "por", "portuguese", "português", "portugues" -> "pt"
            "ara", "arabic" -> "ar"
            "rus", "russian" -> "ru"
            "tur", "turkish" -> "tr"
            "tha", "thai" -> "th"
            "vie", "vietnamese" -> "vi"
            "ell", "gre", "greek" -> "el"
            "heb", "hebrew" -> "he"
            "inst", "instrumental" -> "instrumental"
            else -> ""
        }
    }

    /**
     * Detects the most likely language for [track], optionally incorporating newly loaded
     * [extraLyrics] (e.g., once synced/plain lyrics are fetched).
     */
    fun detectFromTrack(track: Track, extraLyrics: String = ""): DetectedSongLanguage {
        val effectiveLyrics = extraLyrics.ifBlank { track.lyrics }
        val existingCode = normalizeCode(track.languageCode)

        // 1. Strongest signal: non-Latin Unicode script in lyrics
        if (effectiveLyrics.isNotBlank()) {
            detectFromUnicodeScript(
                text = effectiveLyrics,
                genreAndPathHint = "${track.genre} ${track.filePath} ${track.album}"
            )?.let { scriptLang ->
                return scriptLang.copy(confidence = 0.98f, source = "lyrics_script")
            }
        }

        // 2. Non-Latin Unicode script in title, album, or artist
        val metadataText = "${track.title} ${track.album} ${track.artist}"
        detectFromUnicodeScript(
            text = metadataText,
            genreAndPathHint = "${track.genre} ${track.filePath}"
        )?.let { scriptLang ->
            return scriptLang.copy(confidence = 0.94f, source = "metadata_script")
        }

        // 3. Explicit instrumental lyrics marker
        if (effectiveLyrics.trim().equals("[Instrumental Track]", ignoreCase = true)) {
            return DetectedSongLanguage("instrumental", "Instrumental", 0.92f, "lyrics_marker")
        }

        // 4. Genre, folder/file path, and album keyword hints
        val genreHint = detectFromKeywordHints(track.genre)
        if (genreHint != null) {
            return DetectedSongLanguage(genreHint, displayNameForCode(genreHint), 0.88f, "genre_hint")
        }
        val pathHint = detectFromKeywordHints(track.filePath)
        if (pathHint != null) {
            return DetectedSongLanguage(pathHint, displayNameForCode(pathHint), 0.86f, "path_hint")
        }
        val albumHint = detectFromKeywordHints(track.album)
        if (albumHint != null) {
            return DetectedSongLanguage(albumHint, displayNameForCode(albumHint), 0.82f, "album_hint")
        }

        // 5. Romanized / Latin-script lexical scoring on lyrics (much richer than title alone)
        if (effectiveLyrics.isNotBlank()) {
            val cleanedLyrics = LRC_TAG_REGEX.replace(effectiveLyrics, " ")
            detectFromLatinLexicon(cleanedLyrics, isLongText = true)?.let { lexLang ->
                return lexLang.copy(source = "lyrics_lexicon")
            }
        }

        // 6. If Room already has a persisted languageCode and no stronger lyrics evidence overrode it, keep it
        if (existingCode.isNotBlank()) {
            return DetectedSongLanguage(existingCode, displayNameForCode(existingCode), 0.80f, "persisted")
        }

        // 7. Romanized / Latin-script lexical scoring on title + album
        val titleAlbumText = "${track.title} ${track.album}"
        detectFromLatinLexicon(titleAlbumText, isLongText = false)?.let { lexLang ->
            return lexLang.copy(source = "title_lexicon")
        }

        // 8. Genre-based instrumental or Western English fallback
        val cleanGenre = track.genre.trim().lowercase(Locale.ROOT)
        if (cleanGenre in INSTRUMENTAL_GENRES && effectiveLyrics.isBlank()) {
            return DetectedSongLanguage("instrumental", "Instrumental", 0.68f, "genre_instrumental")
        }
        if (cleanGenre in WESTERN_ENGLISH_GENRES && looksLikeLatinAscii(track.title)) {
            return DetectedSongLanguage("en", "English", 0.62f, "genre_western")
        }

        return DetectedSongLanguage()
    }

    /**
     * Convenience helper returning just the normalized language code for [track] (e.g. `"en"`, `"hi"`, `""`).
     */
    fun detectLanguageCode(track: Track, extraLyrics: String = ""): String {
        return detectFromTrack(track, extraLyrics).code
    }

    /**
     * Enriches a list of tracks with detected language codes and performs artist-level language
     * inheritance so unlabeled tracks by an artist whose dominant language is known receive that
     * language automatically (for example, an English-titled track on a Hindi artist's album).
     */
    fun enrichTracksWithLanguage(tracks: List<Track>): List<Track> {
        if (tracks.isEmpty()) return tracks

        // Pass 1: direct detection (preserving persisted codes)
        val firstPass = tracks.map { track ->
            val current = normalizeCode(track.languageCode)
            if (current.isNotBlank()) {
                if (current == track.languageCode) track else track.copy(languageCode = current)
            } else {
                val detected = detectFromTrack(track)
                if (detected.isKnown) track.copy(languageCode = detected.code) else track
            }
        }

        // Pass 2: build artist majority language map from known tracks
        val artistLangCounts = HashMap<String, HashMap<String, Int>>()
        for (track in firstPass) {
            val lang = normalizeCode(track.languageCode)
            if (lang.isBlank() || lang == "instrumental") continue
            val primaryArtist = LibraryDistributionPromptEngine.normalizeArtistKey(
                LibraryDistributionPromptEngine.extractArtistCredits(track).primaryArtist
            )
            if (primaryArtist.isBlank() || primaryArtist == "unknown artist" || primaryArtist == "various artists") {
                continue
            }
            val map = artistLangCounts.getOrPut(primaryArtist) { HashMap() }
            map[lang] = (map[lang] ?: 0) + 1
        }

        val dominantLangByArtist = HashMap<String, String>(artistLangCounts.size)
        for ((artistKey, langMap) in artistLangCounts) {
            val total = langMap.values.sum()
            if (total <= 0) continue
            val top = langMap.entries.maxByOrNull { it.value } ?: continue
            // Require >= 60% dominance so bilingual artists aren't forced onto the wrong language
            if (top.value.toFloat() / total.toFloat() >= 0.60f) {
                dominantLangByArtist[artistKey] = top.key
            }
        }

        if (dominantLangByArtist.isEmpty()) return firstPass

        // Pass 3: inherit artist dominant language for tracks whose language is still blank
        return firstPass.map { track ->
            if (track.languageCode.isNotBlank()) {
                track
            } else {
                val primaryArtist = LibraryDistributionPromptEngine.normalizeArtistKey(
                    LibraryDistributionPromptEngine.extractArtistCredits(track).primaryArtist
                )
                val inherited = dominantLangByArtist[primaryArtist]
                if (!inherited.isNullOrBlank()) {
                    track.copy(languageCode = inherited)
                } else {
                    track
                }
            }
        }
    }

    /**
     * Extracts explicit language codes requested in a natural-language playlist prompt
     * (e.g. `"late night hindi chill"` -> `["hi"]`, `"japanese city pop"` -> `["ja"]`).
     */
    fun extractRequestedLanguages(query: String): List<String> {
        val lower = query.trim().lowercase(Locale.ROOT)
        if (lower.isBlank()) return emptyList()
        val tokens = lower.split(Regex("""[^a-z0-9\p{L}\-]+""")).filter { it.isNotBlank() }.toSet()
        val matched = LinkedHashSet<String>()

        // Check direct language display names and codes (e.g., "english", "hindi", "spanish")
        for ((code, displayName) in LANGUAGE_DISPLAY_NAMES) {
            val lowerName = displayName.lowercase(Locale.ROOT)
            if (lowerName in tokens || (lowerName.contains(' ') && lower.contains(lowerName))) {
                matched.add(code)
            }
        }
        // Check keyword rules (e.g., "bollywood", "kollywood", "kpop", "anime", "reggaeton")
        for ((code, keywords) in KEYWORD_LANGUAGE_RULES) {
            if (keywords.any { kw ->
                    if (kw.contains(' ') || kw.contains('-')) {
                        lower.contains(kw)
                    } else {
                        kw in tokens
                    }
                }
            ) {
                matched.add(code)
            }
        }
        return matched.toList()
    }

    /**
     * Reorders an already priority-sorted track list to introduce natural **same-language streaks**
     * ("Language Momentum") so listeners enjoy cohesive runs of 3–6 songs in the same language
     * before transitioning smoothly to the next language — while still preserving high priority
     * tracks near the front and avoiding consecutive same-artist clumping.
     *
     * @param orderedTracks Priority-ordered candidate tracks (index 0 is highest priority).
     * @param keepFirstTrackLocked When true (e.g. user tapped an anchor track), index 0 stays pinned at position 0.
     * @param preferredStartLanguage Optional anchor language to start the first streak with.
     * @param minStreak Minimum desired consecutive tracks of the same language before transitioning.
     * @param maxStreak Maximum consecutive tracks of the same language before inviting a natural transition.
     * @param lookaheadWindow Maximum forward lookahead within the priority list so low-priority tracks
     *                        aren't pulled from the very bottom just to match language.
     */
    fun applyLanguageMomentumSequencing(
        orderedTracks: List<Track>,
        keepFirstTrackLocked: Boolean = false,
        preferredStartLanguage: String = "",
        minStreak: Int = 3,
        maxStreak: Int = 5,
        lookaheadWindow: Int = 28
    ): List<Track> {
        if (orderedTracks.size <= 2) return orderedTracks

        val enriched = enrichTracksWithLanguage(orderedTracks)
        val distinctKnownLanguages = enriched.mapNotNull {
            normalizeCode(it.languageCode).takeIf { code -> code.isNotBlank() }
        }.toSet()
        // If the queue is monolingual (or all unknown), no language re-sequencing is needed
        if (distinctKnownLanguages.size <= 1) return enriched

        val remaining = enriched.toMutableList()
        val result = ArrayList<Track>(enriched.size)

        var activeLanguage = normalizeCode(preferredStartLanguage)
        var currentStreak = 0
        var waveCounter = 0

        fun targetStreakForWave(wave: Int): Int {
            val span = (maxStreak - minStreak).coerceAtLeast(0)
            if (span == 0) return minStreak.coerceAtLeast(1)
            // Deterministic gentle variation (e.g. 4, 5, 3, 4, ...) so blocks feel curated, not mechanical
            val offset = abs((wave * 7 + 1)) % (span + 1)
            return (minStreak + offset).coerceAtLeast(1)
        }

        if (keepFirstTrackLocked && remaining.isNotEmpty()) {
            val anchor = remaining.removeAt(0)
            result.add(anchor)
            val anchorLang = normalizeCode(anchor.languageCode)
            if (anchorLang.isNotBlank()) {
                activeLanguage = anchorLang
                currentStreak = 1
            }
        }

        while (remaining.isNotEmpty()) {
            val lastArtistKey = result.lastOrNull()?.let {
                LibraryDistributionPromptEngine.normalizeArtistKey(it.artist)
            }.orEmpty()
            val windowLimit = remaining.size.coerceAtMost(lookaheadWindow.coerceAtLeast(6))
            val streakTarget = targetStreakForWave(waveCounter)

            var chosenIdx = -1

            if (activeLanguage.isNotBlank() && currentStreak < streakTarget) {
                // Stay in the current language streak: prefer highest-priority same-language track
                // from a different artist first, then allow same artist if necessary.
                for (i in 0 until windowLimit) {
                    val candidate = remaining[i]
                    if (normalizeCode(candidate.languageCode) == activeLanguage) {
                        val candArtist = LibraryDistributionPromptEngine.normalizeArtistKey(candidate.artist)
                        if (lastArtistKey.isBlank() || candArtist != lastArtistKey) {
                            chosenIdx = i
                            break
                        } else if (chosenIdx < 0) {
                            chosenIdx = i
                        }
                    }
                }
            } else if (activeLanguage.isNotBlank() && currentStreak >= streakTarget) {
                // Streak completed — prefer transitioning organically to a different language if one
                // exists within the lookahead window (otherwise gracefully continue).
                for (i in 0 until windowLimit) {
                    val candidate = remaining[i]
                    val candLang = normalizeCode(candidate.languageCode)
                    if (candLang.isNotBlank() && candLang != activeLanguage) {
                        val candArtist = LibraryDistributionPromptEngine.normalizeArtistKey(candidate.artist)
                        if (lastArtistKey.isBlank() || candArtist != lastArtistKey) {
                            chosenIdx = i
                            break
                        } else if (chosenIdx < 0) {
                            chosenIdx = i
                        }
                    }
                }
            }

            // Fallback: pick the highest-priority remaining track avoiding immediate artist repeat
            if (chosenIdx < 0) {
                for (i in 0 until remaining.size.coerceAtMost(10)) {
                    val candArtist = LibraryDistributionPromptEngine.normalizeArtistKey(remaining[i].artist)
                    if (lastArtistKey.isBlank() || candArtist != lastArtistKey) {
                        chosenIdx = i
                        break
                    }
                }
                if (chosenIdx < 0) chosenIdx = 0
            }

            val picked = remaining.removeAt(chosenIdx)
            result.add(picked)

            val pickedLang = normalizeCode(picked.languageCode)
            if (pickedLang.isNotBlank()) {
                if (pickedLang == activeLanguage) {
                    currentStreak++
                } else {
                    activeLanguage = pickedLang
                    currentStreak = 1
                    waveCounter++
                }
            }
        }

        return result
    }

    private fun detectFromUnicodeScript(
        text: String,
        genreAndPathHint: String
    ): DetectedSongLanguage? {
        if (text.isBlank()) return null
        val cleaned = LRC_TAG_REGEX.replace(text, " ")
        val counts = HashMap<Character.UnicodeScript, Int>()
        var nonLatinTotal = 0

        var i = 0
        while (i < cleaned.length) {
            val cp = Character.codePointAt(cleaned, i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            val script = Character.UnicodeScript.of(cp)
            if (script != Character.UnicodeScript.LATIN &&
                script != Character.UnicodeScript.COMMON &&
                script != Character.UnicodeScript.INHERITED &&
                script != Character.UnicodeScript.UNKNOWN
            ) {
                counts[script] = (counts[script] ?: 0) + 1
                nonLatinTotal++
            }
        }

        if (nonLatinTotal < 2 || counts.isEmpty()) return null

        val lowerHint = genreAndPathHint.lowercase(Locale.ROOT)
        // Japanese uses Hiragana/Katakana + Han (Kanji); if any kana exists, it's Japanese
        val kanaCount = (counts[Character.UnicodeScript.HIRAGANA] ?: 0) +
            (counts[Character.UnicodeScript.KATAKANA] ?: 0)
        if (kanaCount >= 2) {
            return DetectedSongLanguage("ja", "Japanese", 0.98f, "script")
        }

        val dominantScript = counts.entries.maxByOrNull { it.value }?.key ?: return null
        val code = when (dominantScript) {
            Character.UnicodeScript.DEVANAGARI ->
                if (lowerHint.contains("marathi")) "mr" else "hi"
            Character.UnicodeScript.TAMIL -> "ta"
            Character.UnicodeScript.TELUGU -> "te"
            Character.UnicodeScript.MALAYALAM -> "ml"
            Character.UnicodeScript.KANNADA -> "kn"
            Character.UnicodeScript.BENGALI -> "bn"
            Character.UnicodeScript.GURMUKHI -> "pa"
            Character.UnicodeScript.GUJARATI -> "gu"
            Character.UnicodeScript.HANGUL -> "ko"
            Character.UnicodeScript.HAN ->
                if (lowerHint.contains("japan") || lowerHint.contains("j-pop") || lowerHint.contains("anime")) "ja" else "zh"
            Character.UnicodeScript.ARABIC ->
                if (lowerHint.contains("urdu") || lowerHint.contains("ghazal") || lowerHint.contains("qawwali")) "ur" else "ar"
            Character.UnicodeScript.CYRILLIC -> "ru"
            Character.UnicodeScript.GREEK -> "el"
            Character.UnicodeScript.HEBREW -> "he"
            Character.UnicodeScript.THAI -> "th"
            else -> ""
        }
        if (code.isBlank()) return null
        return DetectedSongLanguage(code, displayNameForCode(code), 0.96f, "script")
    }

    private fun detectFromKeywordHints(raw: String): String? {
        if (raw.isBlank()) return null
        val lower = raw.trim().lowercase(Locale.ROOT)
        val tokens = lower.split(PATH_SPLIT_REGEX).filter { it.isNotBlank() }.toSet()
        for ((code, keywords) in KEYWORD_LANGUAGE_RULES) {
            for (kw in keywords) {
                if (kw.contains(' ') || kw.contains('-')) {
                    if (lower.contains(kw)) return code
                } else if (kw in tokens) {
                    return code
                }
            }
        }
        return null
    }

    private fun detectFromLatinLexicon(text: String, isLongText: Boolean): DetectedSongLanguage? {
        if (text.isBlank()) return null
        val words = text.lowercase(Locale.ROOT)
            .split(WORD_SPLIT_REGEX)
            .filter { it.length >= 2 }
        if (words.isEmpty()) return null

        var englishHits = 0
        val langHits = HashMap<String, Int>()
        val highSignalHits = HashMap<String, Int>()

        for (w in words) {
            if (w in ENGLISH_CUES) englishHits++
            for ((code, lexicon) in ROMANIZED_LEXICON) {
                if (w in lexicon) {
                    langHits[code] = (langHits[code] ?: 0) + 1
                }
            }
            for ((code, strongWords) in HIGH_SIGNAL_SINGLE_WORDS) {
                if (w in strongWords) {
                    highSignalHits[code] = (highSignalHits[code] ?: 0) + 1
                }
            }
        }

        val bestNonEnglish = langHits.entries.maxByOrNull { it.value }
        val bestHighSignal = highSignalHits.entries.maxByOrNull { it.value }

        // If a high-signal unambiguous non-English word is present and English isn't dominant
        if (bestHighSignal != null && bestHighSignal.value >= 1) {
            val code = bestHighSignal.key
            val totalForCode = (langHits[code] ?: 0) + bestHighSignal.value
            if (totalForCode >= englishHits || !isLongText) {
                return DetectedSongLanguage(
                    code = code,
                    displayName = displayNameForCode(code),
                    confidence = if (isLongText) 0.84f else 0.76f,
                    source = "lexicon"
                )
            }
        }

        // Standard lexicon threshold
        val minNonEnglishHits = if (isLongText) 3 else 2
        if (bestNonEnglish != null && bestNonEnglish.value >= minNonEnglishHits && bestNonEnglish.value > englishHits) {
            return DetectedSongLanguage(
                code = bestNonEnglish.key,
                displayName = displayNameForCode(bestNonEnglish.key),
                confidence = if (isLongText) 0.80f else 0.72f,
                source = "lexicon"
            )
        }

        // English lexicon threshold
        val minEnglishHits = if (isLongText) 4 else 2
        if (englishHits >= minEnglishHits && (bestNonEnglish == null || englishHits >= bestNonEnglish.value * 2)) {
            return DetectedSongLanguage(
                code = "en",
                displayName = "English",
                confidence = if (isLongText) 0.84f else 0.70f,
                source = "lexicon"
            )
        }

        return null
    }

    private fun looksLikeLatinAscii(text: String): Boolean {
        if (text.isBlank()) return false
        var letters = 0
        var latinLetters = 0
        for (ch in text) {
            if (ch.isLetter()) {
                letters++
                if (ch.code <= 0x024F) latinLetters++
            }
        }
        return letters >= 2 && latinLetters == letters
    }
}
