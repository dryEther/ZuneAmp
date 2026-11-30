package com.example.data.remote

import android.os.Build
import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Result of scanning lyric text to determine whether it contains non-English font scripts
 * (e.g. Japanese, Korean, Chinese, Devanagari/Hindi, Bengali, Arabic, Cyrillic, etc.).
 */
@Immutable
data class LyricsScriptAnalysis(
    val hasNonEnglishScript: Boolean = false,
    val detectedScriptLabel: String = "",
    val nonLatinLetterCount: Int = 0,
    val totalLetterCount: Int = 0
)

enum class LyricsDisplayMode(val label: String) {
    ORIGINAL("ORIGINAL"),
    BILINGUAL("ORIGINAL + EN"),
    ENGLISH_TRANSLATION("EN FONT")
}

@Immutable
data class LyricsTranslationState(
    val trackKey: String = "",
    val lyricsSignature: String = "",
    val isTranslating: Boolean = false,
    val translatedLines: List<String> = emptyList(),
    val translatedPlainText: String = "",
    val englishSyncedLines: List<SyncedLyricLine> = emptyList(),
    val detectedScript: String = "",
    val displayMode: LyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
    val providerLabel: String = "",
    val errorMessage: String? = null,
    val needsAiProviderConfig: Boolean = false
) {
    val hasTranslation: Boolean
        get() = translatedLines.isNotEmpty() ||
            translatedPlainText.isNotBlank() ||
            englishSyncedLines.isNotEmpty()
}

/**
 * Pure-Kotlin Unicode script detector, English-font lyrics verifier, timestamp aligner,
 * and phonetic English-font (Romanized Latin) transliterator.
 *
 * Strips LRC timestamps and metadata tags, inspects alphabetic code points via
 * [Character.UnicodeScript], ignores standard Latin letters (including European diacritics),
 * and identifies non-English writing systems so the app can search for or transliterate to
 * English-font (Romanized) lyrics when a song is not in English font.
 */
object LyricsScriptDetector {
    private val LRC_META_OR_TIME_REGEX = Regex("""\[[^\]]*]""")

    fun analyze(rawOrPlainLyrics: String): LyricsScriptAnalysis {
        if (rawOrPlainLyrics.isBlank()) return LyricsScriptAnalysis()
        val cleaned = LRC_META_OR_TIME_REGEX.replace(rawOrPlainLyrics, " ")
        var totalLetters = 0
        var nonLatinLetters = 0
        val scriptCounts = LinkedHashMap<Character.UnicodeScript, Int>()

        var i = 0
        while (i < cleaned.length) {
            val cp = Character.codePointAt(cleaned, i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            totalLetters++

            val script = Character.UnicodeScript.of(cp)
            if (script != Character.UnicodeScript.LATIN &&
                script != Character.UnicodeScript.COMMON &&
                script != Character.UnicodeScript.INHERITED &&
                script != Character.UnicodeScript.UNKNOWN
            ) {
                nonLatinLetters++
                scriptCounts[script] = (scriptCounts[script] ?: 0) + 1
            }
        }

        if (nonLatinLetters < 2 || scriptCounts.isEmpty()) {
            return LyricsScriptAnalysis(
                hasNonEnglishScript = false,
                detectedScriptLabel = "",
                nonLatinLetterCount = nonLatinLetters,
                totalLetterCount = totalLetters
            )
        }

        val label = resolveFriendlyScriptLabel(scriptCounts)
        return LyricsScriptAnalysis(
            hasNonEnglishScript = true,
            detectedScriptLabel = label,
            nonLatinLetterCount = nonLatinLetters,
            totalLetterCount = totalLetters
        )
    }

    fun analyzeLines(lines: List<SyncedLyricLine>, plainFallback: String): LyricsScriptAnalysis {
        val combined = if (lines.isNotEmpty()) {
            lines.joinToString("\n") { it.text }
        } else {
            plainFallback
        }
        return analyze(combined)
    }

    /**
     * Returns true when [rawOrPlainLyrics] contains meaningful alphabetic lyrics written
     * in English / Latin font (with no non-Latin script characters).
     */
    fun isEnglishFontLyrics(rawOrPlainLyrics: String): Boolean {
        if (rawOrPlainLyrics.isBlank()) return false
        val stripped = LrcParser.stripTimestamps(rawOrPlainLyrics).trim()
        if (stripped.isBlank() || stripped.equals("[Instrumental Track]", ignoreCase = true)) {
            return false
        }
        val analysis = analyze(stripped)
        return analysis.totalLetterCount >= 4 && !analysis.hasNonEnglishScript
    }

    fun buildTrackLyricsSignature(trackKey: String, rawLyrics: String): String {
        val cleanKey = trackKey.trim()
        val hash = rawLyrics.trim().hashCode()
        return "$cleanKey::$hash"
    }

    /**
     * Aligns online English-font lyrics ([englishLyricsRaw]) to [originalSynced] lines:
     * - If [englishLyricsRaw] contains synced LRC timestamps, matches each original line by
     *   exact index (when line counts match) or nearest timestamp within ±3.5s (with proportional
     *   index fallback).
     * - If [englishLyricsRaw] is plain text, aligns non-blank lines 1-to-1 or proportionally.
     */
    fun alignEnglishFontLinesToSynced(
        originalSynced: List<SyncedLyricLine>,
        englishLyricsRaw: String
    ): List<String> {
        if (originalSynced.isEmpty()) return emptyList()
        val englishSynced = LrcParser.parseSyncedLines(englishLyricsRaw)
        if (englishSynced.isNotEmpty()) {
            if (englishSynced.size == originalSynced.size) {
                return englishSynced.map { it.text }
            }
            return originalSynced.mapIndexed { idx, orig ->
                val closestByTime = englishSynced.minByOrNull { abs(it.timestampMs - orig.timestampMs) }
                if (closestByTime != null && abs(closestByTime.timestampMs - orig.timestampMs) <= 3_500L) {
                    closestByTime.text
                } else {
                    val mappedIdx = ((idx.toFloat() / originalSynced.size.coerceAtLeast(1)) * englishSynced.size)
                        .roundToInt()
                        .coerceIn(0, englishSynced.lastIndex)
                    englishSynced[mappedIdx].text
                }
            }
        }

        val plainLines = LrcParser.stripTimestamps(englishLyricsRaw)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (plainLines.isEmpty()) return List(originalSynced.size) { "" }
        if (plainLines.size == originalSynced.size) return plainLines

        return originalSynced.mapIndexed { idx, orig ->
            if (orig.text.isBlank()) {
                ""
            } else {
                val mappedIdx = if (originalSynced.size <= 1) {
                    0
                } else {
                    ((idx.toDouble() / (originalSynced.size - 1).toDouble()) * (plainLines.size - 1).toDouble())
                        .roundToInt()
                        .coerceIn(0, plainLines.lastIndex)
                }
                plainLines[mappedIdx]
            }
        }
    }

    /**
     * Aligns online English-font lyrics to plain (unsynced) original lines.
     */
    fun alignEnglishFontLinesToPlain(
        originalLines: List<String>,
        englishLyricsRaw: String
    ): List<String> {
        if (originalLines.isEmpty()) return emptyList()
        val englishLines = LrcParser.stripTimestamps(englishLyricsRaw)
            .lines()
            .map { it.trim() }
        if (englishLines.size == originalLines.size) return englishLines

        val nonBlankEnglish = englishLines.filter { it.isNotEmpty() }
        if (nonBlankEnglish.isEmpty()) return List(originalLines.size) { "" }

        val nonBlankOrigIndices = originalLines.indices.filter { originalLines[it].isNotBlank() }
        if (nonBlankOrigIndices.isEmpty()) return List(originalLines.size) { "" }

        val result = MutableList(originalLines.size) { "" }
        nonBlankOrigIndices.forEachIndexed { nonBlankPos, origIdx ->
            val mappedIdx = if (nonBlankOrigIndices.size == nonBlankEnglish.size) {
                nonBlankPos
            } else if (nonBlankOrigIndices.size <= 1) {
                0
            } else {
                ((nonBlankPos.toDouble() / (nonBlankOrigIndices.size - 1).toDouble()) * (nonBlankEnglish.size - 1).toDouble())
                    .roundToInt()
                    .coerceIn(0, nonBlankEnglish.lastIndex)
            }
            result[origIdx] = nonBlankEnglish[mappedIdx]
        }
        return result
    }

    /**
     * Converts non-English script text into readable English-font (Romanized Latin) text
     * using Android's ICU Transliterator when available (API 29+) and a deterministic
     * multi-script phonetic transliterator (Devanagari/Hindi, Bengali, Hangul/Korean,
     * Hiragana/Katakana/Japanese, Cyrillic, Greek) as a fast local fallback.
     */
    fun transliterateToEnglishFont(text: String): String {
        if (text.isBlank()) return text
        if (!analyze(text).hasNonEnglishScript) return text

        // 1. Try Android ICU Transliterator on API 29+ if running on Android runtime
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val icuResult = runCatching {
                val cls = Class.forName("android.icu.text.Transliterator")
                val getInstance = cls.getMethod("getInstance", String::class.java)
                val transliterator = getInstance.invoke(
                    null,
                    "Any-Latin; Latin-ASCII"
                )
                val transliterateMethod = cls.getMethod("transliterate", String::class.java)
                transliterateMethod.invoke(transliterator, text) as? String
            }.getOrNull()
            if (!icuResult.isNullOrBlank() && !analyze(icuResult).hasNonEnglishScript) {
                return icuResult.replace(Regex("""\s+"""), " ").trim()
            }
        }

        // 2. Pure-Kotlin multi-script phonetic romanizer fallback (JVM & API 24+)
        return transliteratePhoneticFallback(text)
    }

    fun transliterateLinesToEnglishFont(lines: List<String>): List<String> {
        return lines.map { line ->
            if (line.isBlank()) "" else transliterateToEnglishFont(line)
        }
    }

    private fun transliteratePhoneticFallback(input: String): String {
        val sb = StringBuilder(input.length * 2)
        var i = 0
        while (i < input.length) {
            val cp = Character.codePointAt(input, i)
            val charCount = Character.charCount(cp)

            when {
                // Korean Hangul Syllables (U+AC00..U+D7A3)
                cp in 0xAC00..0xD7A3 -> {
                    val syllableIndex = cp - 0xAC00
                    val initialIdx = syllableIndex / (21 * 28)
                    val medialIdx = (syllableIndex % (21 * 28)) / 28
                    val finalIdx = syllableIndex % 28
                    sb.append(HANGUL_INITIALS[initialIdx])
                    sb.append(HANGUL_MEDIALS[medialIdx])
                    sb.append(HANGUL_FINALS[finalIdx])
                }

                // Devanagari (Hindi / Marathi / Sanskrit: U+0900..U+097F)
                cp in 0x0900..0x097F -> {
                    val consonant = DEVANAGARI_CONSONANTS[cp]
                    if (consonant != null) {
                        sb.append(consonant)
                        val nextCp = if (i + charCount < input.length) Character.codePointAt(input, i + charCount) else -1
                        val isNextVirama = nextCp == 0x094D
                        val isNextMatra = nextCp in DEVANAGARI_MATRAS
                        val isWordEnd = nextCp == -1 || !Character.isLetter(nextCp)
                        if (!isNextVirama && !isNextMatra && !isWordEnd) {
                            sb.append("a")
                        }
                    } else {
                        val mapped = DEVANAGARI_VOWELS_AND_SIGNS[cp] ?: DEVANAGARI_MATRAS[cp]
                        if (mapped != null) sb.append(mapped)
                    }
                }

                // Bengali (U+0980..U+09FF)
                cp in 0x0980..0x09FF -> {
                    val consonant = BENGALI_CONSONANTS[cp]
                    if (consonant != null) {
                        sb.append(consonant)
                        val nextCp = if (i + charCount < input.length) Character.codePointAt(input, i + charCount) else -1
                        val isNextHasanta = nextCp == 0x09CD
                        val isNextMatra = nextCp in BENGALI_MATRAS
                        val isWordEnd = nextCp == -1 || !Character.isLetter(nextCp)
                        if (!isNextHasanta && !isNextMatra && !isWordEnd) {
                            sb.append("o")
                        }
                    } else {
                        val mapped = BENGALI_VOWELS_AND_SIGNS[cp] ?: BENGALI_MATRAS[cp]
                        if (mapped != null) sb.append(mapped)
                    }
                }

                // Japanese Hiragana (U+3040..U+309F) & Katakana (U+30A0..U+30FF)
                cp in 0x3040..0x30FF -> {
                    // Normalize Katakana to Hiragana offset where applicable
                    val normCp = if (cp in 0x30A1..0x30F6) cp - 0x60 else cp
                    val nextCpRaw = if (i + charCount < input.length) Character.codePointAt(input, i + charCount) else -1
                    val nextNormCp = if (nextCpRaw in 0x30A1..0x30F6) nextCpRaw - 0x60 else nextCpRaw

                    // Check digraph (e.g. きゃ -> kya, しゃ -> sha, ちゃ -> cha)
                    val digraph = KANA_DIGRAPHS[normCp to nextNormCp]
                    if (digraph != null) {
                        sb.append(digraph)
                        i += Character.charCount(nextCpRaw)
                    } else if (normCp == 0x3063) {
                        // Sokuon (っ/ッ): double next consonant
                        val nextRoma = KANA_MONOGRAPHS[nextNormCp]
                        if (!nextRoma.isNullOrEmpty()) {
                            sb.append(nextRoma.first())
                        }
                    } else if (cp == 0x30FC) {
                        // Prolonged sound mark (ー)
                        if (sb.isNotEmpty() && sb.last() in "aeiou") {
                            sb.append(sb.last())
                        }
                    } else {
                        val mono = KANA_MONOGRAPHS[normCp]
                        if (mono != null) sb.append(mono)
                    }
                }

                // Cyrillic (U+0400..U+04FF)
                cp in 0x0400..0x04FF -> {
                    val lower = Character.toLowerCase(cp)
                    val mapped = CYRILLIC_MAP[lower]
                    if (mapped != null) {
                        sb.append(if (Character.isUpperCase(cp)) mapped.replaceFirstChar { it.uppercase() } else mapped)
                    } else {
                        sb.appendCodePoint(cp)
                    }
                }

                // Greek (U+0370..U+03FF)
                cp in 0x0370..0x03FF -> {
                    val lower = Character.toLowerCase(cp)
                    val mapped = GREEK_MAP[lower]
                    if (mapped != null) {
                        sb.append(if (Character.isUpperCase(cp)) mapped.replaceFirstChar { it.uppercase() } else mapped)
                    } else {
                        sb.appendCodePoint(cp)
                    }
                }

                else -> {
                    val script = Character.UnicodeScript.of(cp)
                    if (script == Character.UnicodeScript.LATIN ||
                        script == Character.UnicodeScript.COMMON ||
                        script == Character.UnicodeScript.INHERITED
                    ) {
                        sb.appendCodePoint(cp)
                    } else {
                        // For CJK Han or other scripts without 1-to-1 phonetic table in fallback mode,
                        // map common CJK lyric characters or space cleanly
                        val hanRoma = COMMON_CJK_ROMAJI[cp]
                        if (hanRoma != null) {
                            if (sb.isNotEmpty() && sb.last().isLetterOrDigit()) sb.append(' ')
                            sb.append(hanRoma)
                        }
                    }
                }
            }
            i += charCount
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    private fun resolveFriendlyScriptLabel(counts: Map<Character.UnicodeScript, Int>): String {
        val hasKana = (counts[Character.UnicodeScript.HIRAGANA] ?: 0) > 0 ||
            (counts[Character.UnicodeScript.KATAKANA] ?: 0) > 0
        if (hasKana) return "Japanese"

        val topScript = counts.maxByOrNull { it.value }?.key
        return when (topScript) {
            Character.UnicodeScript.HAN -> "Chinese"
            Character.UnicodeScript.HANGUL -> "Korean"
            Character.UnicodeScript.DEVANAGARI -> "Hindi"
            Character.UnicodeScript.BENGALI -> "Bengali"
            Character.UnicodeScript.TAMIL -> "Tamil"
            Character.UnicodeScript.TELUGU -> "Telugu"
            Character.UnicodeScript.KANNADA -> "Kannada"
            Character.UnicodeScript.MALAYALAM -> "Malayalam"
            Character.UnicodeScript.GUJARATI -> "Gujarati"
            Character.UnicodeScript.GURMUKHI -> "Punjabi"
            Character.UnicodeScript.ARABIC -> "Arabic"
            Character.UnicodeScript.CYRILLIC -> "Cyrillic"
            Character.UnicodeScript.GREEK -> "Greek"
            Character.UnicodeScript.THAI -> "Thai"
            Character.UnicodeScript.HEBREW -> "Hebrew"
            else -> "Non-English"
        }
    }

    private val HANGUL_INITIALS = arrayOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s",
        "ss", "", "j", "jj", "ch", "k", "t", "p", "h"
    )
    private val HANGUL_MEDIALS = arrayOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa",
        "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i"
    )
    private val HANGUL_FINALS = arrayOf(
        "", "k", "k", "ks", "n", "nj", "nh", "t", "l", "lg",
        "lm", "lb", "ls", "lt", "lp", "lh", "m", "p", "bs", "t",
        "t", "ng", "t", "t", "k", "t", "p", "t"
    )

    private val DEVANAGARI_VOWELS_AND_SIGNS = mapOf(
        0x0901 to "n", 0x0902 to "n", 0x0903 to "h",
        0x0905 to "a", 0x0906 to "aa", 0x0907 to "i", 0x0908 to "ee",
        0x0909 to "u", 0x090A to "oo", 0x090B to "ri", 0x090F to "e",
        0x0910 to "ai", 0x0913 to "o", 0x0914 to "au"
    )
    private val DEVANAGARI_MATRAS = mapOf(
        0x093E to "aa", 0x093F to "i", 0x0940 to "ee", 0x0941 to "u",
        0x0942 to "oo", 0x0943 to "ri", 0x0947 to "e", 0x0948 to "ai",
        0x094B to "o", 0x094C to "au", 0x0945 to "e", 0x0949 to "o"
    )
    private val DEVANAGARI_CONSONANTS = mapOf(
        0x0915 to "k", 0x0916 to "kh", 0x0917 to "g", 0x0918 to "gh", 0x0919 to "ng",
        0x091A to "ch", 0x091B to "chh", 0x091C to "j", 0x091D to "jh", 0x091E to "ny",
        0x091F to "t", 0x0920 to "th", 0x0921 to "d", 0x0922 to "dh", 0x0923 to "n",
        0x0924 to "t", 0x0925 to "th", 0x0926 to "d", 0x0927 to "dh", 0x0928 to "n",
        0x092A to "p", 0x092B to "ph", 0x092C to "b", 0x092D to "bh", 0x092E to "m",
        0x092F to "y", 0x0930 to "r", 0x0932 to "l", 0x0933 to "l", 0x0935 to "v",
        0x0936 to "sh", 0x0937 to "sh", 0x0938 to "s", 0x0939 to "h",
        0x0958 to "q", 0x0959 to "kh", 0x095A to "gh", 0x095B to "z",
        0x095C to "r", 0x095D to "rh", 0x095E to "f"
    )

    private val BENGALI_VOWELS_AND_SIGNS = mapOf(
        0x0981 to "n", 0x0982 to "ng", 0x0983 to "h",
        0x0985 to "o", 0x0986 to "a", 0x0987 to "i", 0x0988 to "ee",
        0x0989 to "u", 0x098A to "oo", 0x098B to "ri", 0x098F to "e",
        0x0990 to "oi", 0x0993 to "o", 0x0994 to "ou", 0x09CE to "t"
    )
    private val BENGALI_MATRAS = mapOf(
        0x09BE to "a", 0x09BF to "i", 0x09C0 to "ee", 0x09C1 to "u",
        0x09C2 to "oo", 0x09C3 to "ri", 0x09C7 to "e", 0x09C8 to "oi",
        0x09CB to "o", 0x09CC to "ou"
    )
    private val BENGALI_CONSONANTS = mapOf(
        0x0995 to "k", 0x0996 to "kh", 0x0997 to "g", 0x0998 to "gh", 0x0999 to "ng",
        0x099A to "ch", 0x099B to "chh", 0x099C to "j", 0x099D to "jh", 0x099E to "n",
        0x099F to "t", 0x09A0 to "th", 0x09A1 to "d", 0x09A2 to "dh", 0x09A3 to "n",
        0x09A4 to "t", 0x09A5 to "th", 0x09A6 to "d", 0x09A7 to "dh", 0x09A8 to "n",
        0x09AA to "p", 0x09AB to "ph", 0x09AC to "b", 0x09AD to "bh", 0x09AE to "m",
        0x09AF to "j", 0x09B0 to "r", 0x09B2 to "l", 0x09B6 to "sh", 0x09B7 to "sh",
        0x09B8 to "s", 0x09B9 to "h", 0x09DC to "r", 0x09DD to "rh", 0x09DF to "y"
    )

    private val KANA_MONOGRAPHS = mapOf(
        0x3042 to "a", 0x3044 to "i", 0x3046 to "u", 0x3048 to "e", 0x304A to "o",
        0x304B to "ka", 0x304D to "ki", 0x304F to "ku", 0x3051 to "ke", 0x3053 to "ko",
        0x304C to "ga", 0x304E to "gi", 0x3050 to "gu", 0x3052 to "ge", 0x3054 to "go",
        0x3055 to "sa", 0x3057 to "shi", 0x3059 to "su", 0x305B to "se", 0x305D to "so",
        0x3056 to "za", 0x3058 to "ji", 0x305A to "zu", 0x305C to "ze", 0x305E to "zo",
        0x305F to "ta", 0x3061 to "chi", 0x3064 to "tsu", 0x3066 to "te", 0x3068 to "to",
        0x3060 to "da", 0x3062 to "ji", 0x3065 to "zu", 0x3067 to "de", 0x3069 to "do",
        0x306A to "na", 0x306B to "ni", 0x306C to "nu", 0x306D to "ne", 0x306E to "no",
        0x306F to "ha", 0x3072 to "hi", 0x3075 to "fu", 0x3078 to "he", 0x307B to "ho",
        0x3070 to "ba", 0x3073 to "bi", 0x3076 to "bu", 0x3079 to "be", 0x307C to "bo",
        0x3071 to "pa", 0x3074 to "pi", 0x3077 to "pu", 0x307A to "pe", 0x307D to "po",
        0x307E to "ma", 0x307F to "mi", 0x3080 to "mu", 0x3081 to "me", 0x3082 to "mo",
        0x3084 to "ya", 0x3086 to "yu", 0x3088 to "yo",
        0x3089 to "ra", 0x308A to "ri", 0x308B to "ru", 0x308C to "re", 0x308D to "ro",
        0x308F to "wa", 0x3092 to "o", 0x3093 to "n"
    )
    private val KANA_DIGRAPHS = mapOf(
        (0x304D to 0x3083) to "kya", (0x304D to 0x3085) to "kyu", (0x304D to 0x3087) to "kyo",
        (0x3057 to 0x3083) to "sha", (0x3057 to 0x3085) to "shu", (0x3057 to 0x3087) to "sho",
        (0x3061 to 0x3083) to "cha", (0x3061 to 0x3085) to "chu", (0x3061 to 0x3087) to "cho",
        (0x306B to 0x3083) to "nya", (0x306B to 0x3085) to "nyu", (0x306B to 0x3087) to "nyo",
        (0x3072 to 0x3083) to "hya", (0x3072 to 0x3085) to "hyu", (0x3072 to 0x3087) to "hyo",
        (0x307F to 0x3083) to "mya", (0x307F to 0x3085) to "myu", (0x307F to 0x3087) to "myo",
        (0x308A to 0x3083) to "rya", (0x308A to 0x3085) to "ryu", (0x308A to 0x3087) to "ryo",
        (0x304E to 0x3083) to "gya", (0x304E to 0x3085) to "gyu", (0x304E to 0x3087) to "gyo",
        (0x3058 to 0x3083) to "ja", (0x3058 to 0x3085) to "ju", (0x3058 to 0x3087) to "jo",
        (0x3073 to 0x3083) to "bya", (0x3073 to 0x3085) to "byu", (0x3073 to 0x3087) to "byo",
        (0x3074 to 0x3083) to "pya", (0x3074 to 0x3085) to "pyu", (0x3074 to 0x3087) to "pyo"
    )

    private val COMMON_CJK_ROMAJI = mapOf(
        0x591C to "yoru", 0x99C6 to "ka", 0x6C88 to "shizu", 0x6EB6 to "to",
        0x4E8C to "futa", 0x4EBA to "ri", 0x7A7A to "sora", 0x5E83 to "hiro",
        0x9A12 to "sawa", 0x65E5 to "hi", 0x3005 to "bi", 0x7B11 to "wara",
        0x541B to "kimi", 0x601D to "omo", 0x4ED8 to "tsu", 0x9650 to "kagi",
        0x7729 to "mabu", 0x660E to "asu", 0x611B to "ai", 0x5FC3 to "kokoro",
        0x5922 to "yume", 0x98A8 to "kaze", 0x5149 to "hikari", 0x96E8 to "ame"
    )

    private val CYRILLIC_MAP = mapOf(
        'а'.code to "a", 'б'.code to "b", 'в'.code to "v", 'г'.code to "g",
        'д'.code to "d", 'е'.code to "e", 'ё'.code to "yo", 'ж'.code to "zh",
        'з'.code to "z", 'и'.code to "i", 'й'.code to "y", 'к'.code to "k",
        'л'.code to "l", 'м'.code to "m", 'н'.code to "n", 'о'.code to "o",
        'п'.code to "p", 'р'.code to "r", 'с'.code to "s", 'т'.code to "t",
        'у'.code to "u", 'ф'.code to "f", 'х'.code to "kh", 'ц'.code to "ts",
        'ч'.code to "ch", 'ш'.code to "sh", 'щ'.code to "shch", 'ъ'.code to "",
        'ы'.code to "y", 'ь'.code to "", 'э'.code to "e", 'ю'.code to "yu",
        'я'.code to "ya"
    )

    private val GREEK_MAP = mapOf(
        'α'.code to "a", 'β'.code to "v", 'γ'.code to "g", 'δ'.code to "d",
        'ε'.code to "e", 'ζ'.code to "z", 'η'.code to "i", 'θ'.code to "th",
        'ι'.code to "i", 'κ'.code to "k", 'λ'.code to "l", 'μ'.code to "m",
        'ν'.code to "n", 'ξ'.code to "x", 'ο'.code to "o", 'π'.code to "p",
        'ρ'.code to "r", 'σ'.code to "s", 'ς'.code to "s", 'τ'.code to "t",
        'υ'.code to "y", 'φ'.code to "f", 'χ'.code to "ch", 'ψ'.code to "ps",
        'ω'.code to "o"
    )
}
