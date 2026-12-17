package com.example.data.remote

import com.example.data.player.LibraryDistributionDigest
import com.example.data.player.OpenAiPlaylistFilterPlan
import com.example.model.OpenAiProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class OpenAiConnectionTestResult(
    val success: Boolean,
    val message: String,
    val latencyMs: Long = 0L
)

data class ParsedLyricsTranslation(
    val detectedLanguage: String,
    val translatedLines: List<String>
)

/**
 * Pure OkHttp client for any OpenAI-compatible Chat Completions API endpoint
 * (OpenAI, OpenRouter, Groq, Together, Mistral, Ollama, LM Studio, vLLM, or custom reverse proxies).
 * Uses ONLY the user-configured API base URL, API key, and model from Settings — never Google APIs/keys.
 */
class OpenAiCompatibleClient(
    private val httpClient: OkHttpClient = ZuneHttpClientProvider.publicHttpsClientBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Resolves a user-entered OpenAI-compatible base URL into a `/chat/completions` endpoint URL.
         */
        fun resolveChatCompletionsUrl(rawBaseUrl: String): String {
            val trimmed = rawBaseUrl.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
                return trimmed
            }
            if (trimmed.endsWith("/completions", ignoreCase = true)) {
                return trimmed
            }
            // Common versioned bases like /v1, /api/v1, /openai/v1
            if (Regex(""".*/v\d+(?:alpha|beta)?$""", RegexOption.IGNORE_CASE).matches(trimmed)) {
                return "$trimmed/chat/completions"
            }
            return "$trimmed/v1/chat/completions"
        }

        /**
         * Resolves a user-entered base URL into a `/models` endpoint URL for fallback verification.
         */
        fun resolveModelsUrl(rawBaseUrl: String): String {
            val trimmed = rawBaseUrl.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
                return trimmed.removeSuffix("/chat/completions") + "/models"
            }
            if (Regex(""".*/v\d+(?:alpha|beta)?$""", RegexOption.IGNORE_CASE).matches(trimmed)) {
                return "$trimmed/models"
            }
            return "$trimmed/v1/models"
        }

        /**
         * Builds the OpenAI Chat Completions JSON request payload embedding the compressed
         * `CLDD/1` library distribution digest and user request.
         */
        fun buildPlaylistChatCompletionPayload(
            model: String,
            userQuery: String,
            digest: LibraryDistributionDigest,
            maxTracks: Int = 35
        ): JSONObject {
            val cleanQuery = userQuery.trim().ifBlank {
                digest.suggestedPrompts.firstOrNull() ?: "Balanced library mix"
            }
            val systemPrompt = buildString {
                appendLine("You are a music playlist filter planner.")
                appendLine("Analyze the compressed library distribution digest (CLDD/1) and user request.")
                appendLine("Return ONLY a valid JSON object (no markdown commentary) matching this schema:")
                appendLine("""{"title":"string","description":"string","artists":["string"],"include_multi_artist_credits":true,"genres":["string"],"decades":[2000],"mood_keywords":["string"],"prefer_favorites":false,"max_tracks":$maxTracks}""")
                appendLine("Rules:")
                appendLine("1. If the user asks for an artist, include that artist in 'artists' and keep 'include_multi_artist_credits': true so featured & co-artist collaborations are included alongside solo tracks.")
                appendLine("2. Only reference artists or genres plausibly present in the digest when possible.")
                appendLine("3. Keep 'title' concise (2-6 words).")
            }.trim()

            val userMessage = buildString {
                appendLine("LIBRARY_DISTRIBUTION_DIGEST:")
                appendLine(digest.compressedMachineReadableDigest)
                if (digest.genreDistribution.isNotEmpty()) {
                    appendLine("AVAILABLE_TOP_GENRES: ${digest.genreDistribution.joinToString(", ") { it.first }}")
                }
                if (digest.languageDistribution.isNotEmpty()) {
                    appendLine("AVAILABLE_LANGUAGES: ${digest.languageDistribution.joinToString(", ") { "${it.first} (${it.second}%)" }}")
                }
                if (digest.topArtistNodes.isNotEmpty()) {
                    appendLine("TOP_ARTISTS: ${digest.topArtistNodes.take(15).joinToString(", ") { it.canonicalName }}")
                }
                appendLine("USER_REQUEST: $cleanQuery")
            }.trim()

            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userMessage))
            }

            return JSONObject().apply {
                put("model", model.trim())
                put("messages", messages)
                put("temperature", 0.35)
                put("max_tokens", 380)
            }
        }

        /**
         * Extracts the assistant text `content` from an OpenAI-compatible Chat Completions JSON response.
         */
        fun extractAssistantMessageContent(responseBody: String): String? {
            return runCatching {
                val root = JSONObject(responseBody)
                val choices = root.optJSONArray("choices") ?: return null
                if (choices.length() == 0) return null
                val firstChoice = choices.optJSONObject(0) ?: return null
                val message = firstChoice.optJSONObject("message")
                val rawContent = message?.optString("content", "")?.takeIf { it.isNotBlank() }
                    ?: firstChoice.optString("text", "").takeIf { it.isNotBlank() }
                rawContent?.trim()
            }.getOrNull()
        }

        /**
         * Extracts the first balanced JSON object `{ ... }` from raw LLM text (handling ```json fences).
         */
        fun extractJsonObject(rawText: String): JSONObject? {
            val cleaned = rawText
                .replace(Regex("""```json\s*""", RegexOption.IGNORE_CASE), "")
                .replace("```", "")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val slice = cleaned.substring(start, end + 1)
            return runCatching { JSONObject(slice) }.getOrNull()
        }

        /**
         * Parses an OpenAI-compatible JSON completion into a typed [OpenAiPlaylistFilterPlan].
         */
        fun parseAiFilterPlan(responseBody: String): OpenAiPlaylistFilterPlan? {
            val content = extractAssistantMessageContent(responseBody) ?: return null
            val json = extractJsonObject(content) ?: return null

            fun JSONObject.optStringList(key: String): List<String> {
                val arr = optJSONArray(key) ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotBlank()) add(s)
                    }
                }
            }

            fun JSONObject.optDecadeList(key: String): List<Int> {
                val arr = optJSONArray(key) ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val num = arr.optInt(i, -1)
                        if (num in 1900..2099) {
                            add((num / 10) * 10)
                        } else {
                            val str = arr.optString(i, "").trim().removeSuffix("s")
                            val parsed = str.toIntOrNull()
                            if (parsed != null) {
                                val normalized = when {
                                    parsed in 1900..2099 -> (parsed / 10) * 10
                                    parsed in 40..99 -> 1900 + ((parsed / 10) * 10)
                                    parsed in 0..39 -> 2000 + ((parsed / 10) * 10)
                                    else -> -1
                                }
                                if (normalized > 0) add(normalized)
                            }
                        }
                    }
                }.distinct()
            }

            return OpenAiPlaylistFilterPlan(
                title = json.optString("title", "").trim(),
                description = json.optString("description", "").trim(),
                artists = json.optStringList("artists"),
                includeMultiArtistCredits = json.optBoolean("include_multi_artist_credits", true),
                genres = json.optStringList("genres"),
                decades = json.optDecadeList("decades"),
                languages = json.optStringList("languages"),
                moodKeywords = json.optStringList("mood_keywords"),
                preferFavorites = json.optBoolean("prefer_favorites", false),
                maxTracks = json.optInt("max_tracks", 35).coerceIn(5, 100)
            )
        }

        /**
         * Builds an OpenAI Chat Completions JSON payload instructing the model to perform a
         * natural, idiomatic, poetic English song lyric translation while preserving exact
         * 1-to-1 line count and order for synced LRC timestamp alignment.
         */
        fun buildLyricsTranslationPayload(
            model: String,
            trackTitle: String,
            artistName: String,
            detectedScript: String,
            lines: List<String>
        ): JSONObject {
            val systemPrompt = buildString {
                appendLine("You are an expert musical lyric romanizer and transliterator.")
                appendLine("Convert non-English-script song lyrics into natural, singable English-font (Romanized Latin alphabet) lyrics.")
                appendLine("Rules:")
                appendLine("1. Romanize/transliterate non-Latin script phonetically into standard English alphabet (e.g., Romaji for Japanese, Revised Romanization for Korean, Hinglish/Banglish Latin script for Hindi/Bengali, Pinyin for Chinese) so the listener can sing along in English font.")
                appendLine("2. Preserve existing English words/lines or instrumental/ad-lib markers cleanly.")
                appendLine("3. Output ONLY a valid JSON object (no markdown commentary) with schema:")
                appendLine("""{"detected_language":"string","translations":["string",...]}""")
                appendLine("4. The 'translations' array MUST have EXACTLY ${lines.size} items matching the input 'lines' array 1-for-1 in order. Empty input lines must remain empty strings \"\".")
            }.trim()

            val numberedLines = JSONArray().apply {
                lines.forEach { put(it) }
            }
            val userPayload = JSONObject().apply {
                put("track", trackTitle.trim())
                put("artist", artistName.trim())
                if (detectedScript.isNotBlank()) {
                    put("script_hint", detectedScript.trim())
                }
                put("line_count", lines.size)
                put("lines", numberedLines)
            }

            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userPayload.toString()))
            }

            return JSONObject().apply {
                put("model", model.trim())
                put("messages", messages)
                put("temperature", 0.25)
                put("max_tokens", 2400)
            }
        }

        /**
         * Parses an OpenAI-compatible lyric translation completion into [ParsedLyricsTranslation],
         * preserving exact line alignment with [expectedLineCount].
         */
        fun parseLyricsTranslationResponse(
            responseBody: String,
            expectedLineCount: Int
        ): ParsedLyricsTranslation? {
            if (expectedLineCount <= 0) return ParsedLyricsTranslation("", emptyList())
            val content = extractAssistantMessageContent(responseBody) ?: return null
            val json = extractJsonObject(content)
            if (json != null) {
                val lang = json.optString("detected_language", "").trim()
                val arr = json.optJSONArray("translations")
                if (arr != null && arr.length() > 0) {
                    val rawList = buildList {
                        for (i in 0 until arr.length()) {
                            add(arr.optString(i, "").trim())
                        }
                    }
                    val aligned = MutableList(expectedLineCount) { idx ->
                        rawList.getOrNull(idx).orEmpty()
                    }
                    return ParsedLyricsTranslation(
                        detectedLanguage = lang,
                        translatedLines = aligned
                    )
                }
            }

            // Tolerant fallback if an open-weight model returned plain numbered lines
            val fallbackLines = content.lines()
                .map { it.replace(Regex("""^\s*\d+[.)\]:-]\s*"""), "").trim() }
                .filter { it.isNotBlank() && !it.startsWith("{") && !it.startsWith("}") && !it.startsWith("```") }
            if (fallbackLines.isNotEmpty()) {
                val aligned = MutableList(expectedLineCount) { idx ->
                    fallbackLines.getOrNull(idx).orEmpty()
                }
                return ParsedLyricsTranslation(
                    detectedLanguage = "",
                    translatedLines = aligned
                )
            }
            return null
        }
    }

    suspend fun requestPlaylistFilterPlan(
        config: OpenAiProviderConfig,
        userQuery: String,
        digest: LibraryDistributionDigest,
        maxTracks: Int = 35
    ): Result<OpenAiPlaylistFilterPlan> = withContext(Dispatchers.IO) {
        if (!config.isReadyForRequests()) {
            return@withContext Result.failure(
                IllegalStateException("OpenAI-compatible provider is disabled or missing API URL / key / model.")
            )
        }
        val endpoint = resolveChatCompletionsUrl(config.apiBaseUrl)
        if (endpoint.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid API Base URL."))
        }

        val payload = buildPlaylistChatCompletionPayload(
            model = config.model,
            userQuery = userQuery,
            digest = digest,
            maxTracks = maxTracks
        )

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")

        val trimmedKey = config.apiKey.trim()
        if (trimmedKey.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $trimmedKey")
        }

        return@withContext runCatching {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = runCatching {
                        JSONObject(bodyStr).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty().ifBlank { "HTTP ${response.code} ${response.message}".trim() }
                    throw IllegalStateException(errMsg)
                }
                parseAiFilterPlan(bodyStr)
                    ?: throw IllegalStateException("Provider response did not contain a valid JSON filter plan.")
            }
        }
    }

    suspend fun translateLyricsToEnglish(
        config: OpenAiProviderConfig,
        trackTitle: String,
        artistName: String,
        detectedScript: String,
        lines: List<String>
    ): Result<ParsedLyricsTranslation> = withContext(Dispatchers.IO) {
        if (!config.isReadyForRequests()) {
            return@withContext Result.failure(
                IllegalStateException("OpenAI-compatible AI provider is not enabled or configured.")
            )
        }
        if (lines.isEmpty()) {
            return@withContext Result.success(ParsedLyricsTranslation("", emptyList()))
        }
        val endpoint = resolveChatCompletionsUrl(config.apiBaseUrl)
        if (endpoint.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid API Base URL."))
        }

        return@withContext runCatching {
            val batchSize = 50
            val outLines = MutableList(lines.size) { "" }
            var detectedLang = detectedScript

            var start = 0
            while (start < lines.size) {
                val end = (start + batchSize).coerceAtMost(lines.size)
                val chunk = lines.subList(start, end)
                if (chunk.all { it.isBlank() }) {
                    start = end
                    continue
                }

                val payload = buildLyricsTranslationPayload(
                    model = config.model,
                    trackTitle = trackTitle,
                    artistName = artistName,
                    detectedScript = detectedScript,
                    lines = chunk
                )
                val requestBuilder = Request.Builder()
                    .url(endpoint)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")

                val trimmedKey = config.apiKey.trim()
                if (trimmedKey.isNotEmpty()) {
                    requestBuilder.header("Authorization", "Bearer $trimmedKey")
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val errMsg = runCatching {
                            JSONObject(bodyStr).optJSONObject("error")?.optString("message")
                        }.getOrNull().orEmpty().ifBlank { "HTTP ${response.code} ${response.message}".trim() }
                        throw IllegalStateException(errMsg)
                    }
                    val parsed = parseLyricsTranslationResponse(bodyStr, chunk.size)
                        ?: throw IllegalStateException("Provider did not return a structured lyric translation.")
                    if (parsed.detectedLanguage.isNotBlank()) {
                        detectedLang = parsed.detectedLanguage
                    }
                    for (idx in chunk.indices) {
                        val translated = parsed.translatedLines.getOrNull(idx).orEmpty()
                        outLines[start + idx] = if (chunk[idx].isBlank()) "" else translated.ifBlank { chunk[idx] }
                    }
                }
                start = end
            }

            ParsedLyricsTranslation(
                detectedLanguage = detectedLang,
                translatedLines = outLines
            )
        }
    }

    suspend fun testConnection(config: OpenAiProviderConfig): OpenAiConnectionTestResult = withContext(Dispatchers.IO) {
        val url = resolveChatCompletionsUrl(config.apiBaseUrl)
        if (url.isBlank()) {
            return@withContext OpenAiConnectionTestResult(
                success = false,
                message = "Enter a valid OpenAI-compatible API Base URL first."
            )
        }
        if (config.model.isBlank()) {
            return@withContext OpenAiConnectionTestResult(
                success = false,
                message = "Enter a model name (e.g. gpt-4o-mini or llama-3.3-70b-versatile)."
            )
        }
        val isLocalHost = config.apiBaseUrl.contains("://localhost", ignoreCase = true) ||
            config.apiBaseUrl.contains("://127.0.0.1") ||
            config.apiBaseUrl.contains("://10.") ||
            config.apiBaseUrl.contains("://192.168.")
        if (!isLocalHost && config.apiKey.isBlank()) {
            return@withContext OpenAiConnectionTestResult(
                success = false,
                message = "Enter an API key for ${config.providerLabel.ifBlank { "this provider" }}."
            )
        }

        val startMs = System.currentTimeMillis()
        val pingPayload = JSONObject().apply {
            put("model", config.model.trim())
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "user").put("content", "Reply with OK"))
                }
            )
            put("max_tokens", 8)
            put("temperature", 0.0)
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .post(pingPayload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")

        val trimmedKey = config.apiKey.trim()
        if (trimmedKey.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $trimmedKey")
        }

        val attempt = runCatching {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val reply = extractAssistantMessageContent(body)?.take(32).orEmpty()
                    OpenAiConnectionTestResult(
                        success = true,
                        message = "Connected to ${config.model.trim()} (${elapsed}ms)${if (reply.isNotBlank()) " • \"$reply\"" else ""}",
                        latencyMs = elapsed
                    )
                } else {
                    val errMsg = runCatching {
                        JSONObject(body).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty().ifBlank { "HTTP ${response.code}" }
                    OpenAiConnectionTestResult(
                        success = false,
                        message = "Provider error: $errMsg",
                        latencyMs = elapsed
                    )
                }
            }
        }

        return@withContext attempt.getOrElse { ex ->
            OpenAiConnectionTestResult(
                success = false,
                message = "Connection failed: ${ex.message ?: ex.javaClass.simpleName}"
            )
        }
    }
}
