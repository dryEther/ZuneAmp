package com.example.data.remote

import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import java.io.IOException
import java.io.Reader
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

open class PlexApiClient {

    private val client: OkHttpClient = buildOkHttpClient(connectTimeoutSec = 15L, readTimeoutSec = 60L)
    private val probeClient: OkHttpClient = buildOkHttpClient(connectTimeoutSec = 4L, readTimeoutSec = 8L)
    private val plexTvClient: OkHttpClient = buildPlexTvOkHttpClient(connectTimeoutSec = 10L, readTimeoutSec = 20L)
    private val sonicNearestCache = java.util.concurrent.ConcurrentHashMap<String, List<Track>>()
    private val sonicPathCache = java.util.concurrent.ConcurrentHashMap<String, List<Track>>()
    private val sonicUnsupportedServers = java.util.Collections.synchronizedSet(HashSet<String>())
    private val sonicVerifiedServers = java.util.Collections.synchronizedSet(HashSet<String>())
    private val machineIdCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    val clientIdentifier: String
        get() = com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier()

    val deviceName: String
        get() = com.example.data.local.PlexServerStorage.getOrCreatePersistentDeviceName()

    companion object {
        fun normalizeServerUrl(rawUrl: String): String {
            var trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            // Strip any accidental query string, fragment, or /web /library suffix pasted from browser
            val hashIdx = trimmed.indexOf('#')
            if (hashIdx >= 0) trimmed = trimmed.substring(0, hashIdx)
            val qIdx = trimmed.indexOf('?')
            if (qIdx >= 0) trimmed = trimmed.substring(0, qIdx)
            trimmed = trimmed.trimEnd('/')

            val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "http://$trimmed"
            }

            // Strip known Plex web paths if the user pasted a full web URL
            return try {
                val uri = java.net.URI(withScheme)
                val scheme = uri.scheme ?: "http"
                val host = uri.host
                val port = uri.port
                if (!host.isNullOrBlank()) {
                    if (port > 0) "$scheme://$host:$port" else "$scheme://$host"
                } else {
                    withScheme.trimEnd('/')
                }
            } catch (_: Exception) {
                withScheme
                    .substringBefore("/web")
                    .substringBefore("/library")
                    .trimEnd('/')
            }
        }

        /**
         * Extracts a clean server base URL and tokeneven if the user pasted a full Plex URL
         * containing `?X-Plex-Token=...` into either field.
         */
        fun extractUrlAndToken(rawUrl: String, rawToken: String): Pair<String, String> {
            var extractedToken = rawToken.trim()
            val tokenRegex = Regex("""[?&]X-Plex-Token=([^&#\s]+)""", RegexOption.IGNORE_CASE)

            if (extractedToken.contains("X-Plex-Token=", ignoreCase = true)) {
                tokenRegex.find(extractedToken)?.groupValues?.getOrNull(1)?.let {
                    if (it.isNotBlank()) extractedToken = it.trim()
                }
            }
            if (extractedToken.isBlank() && rawUrl.contains("X-Plex-Token=", ignoreCase = true)) {
                tokenRegex.find(rawUrl)?.groupValues?.getOrNull(1)?.let {
                    if (it.isNotBlank()) extractedToken = it.trim()
                }
            }

            val cleanUrl = normalizeServerUrl(rawUrl)
            return cleanUrl to extractedToken
        }

        /**
         * Generates ordered candidate URLs for a user-supplied address, automatically adding
         * `:32400` if no port was specified and testing both HTTP and HTTPS.
         */
        fun buildCandidateUrls(rawUrl: String): List<String> {
            val base = normalizeServerUrl(rawUrl)
            if (base.isBlank()) return emptyList()
            val candidates = LinkedHashSet<String>()
            try {
                val uri = java.net.URI(base)
                val scheme = (uri.scheme ?: "http").lowercase()
                val host = uri.host ?: return listOf(base)
                val port = uri.port
                if (port <= 0) {
                    // No port specified: try standard Plex port 32400 first, then default port
                    candidates.add("$scheme://$host:32400")
                    candidates.add("$scheme://$host")
                    val altScheme = if (scheme == "http") "https" else "http"
                    candidates.add("$altScheme://$host:32400")
                } else {
                    candidates.add("$scheme://$host:$port")
                    val altScheme = if (scheme == "http") "https" else "http"
                    candidates.add("$altScheme://$host:$port")
                }
            } catch (_: Exception) {
                candidates.add(base)
                if (!base.substringAfter("://").contains(":")) {
                    candidates.add("$base:32400")
                }
            }
            return candidates.toList()
        }

        private fun OkHttpClient.Builder.withStandardPlexHeaders(): OkHttpClient.Builder {
            return addInterceptor { chain ->
                val original = chain.request()
                val updated = original.newBuilder()
                for ((headerName, headerValue) in com.example.data.local.PlexServerStorage.buildStandardPlexHeaders()) {
                    if (original.header(headerName).isNullOrBlank() && headerValue.isNotBlank()) {
                        updated.header(headerName, headerValue)
                    }
                }
                chain.proceed(updated.build())
            }
        }

        private fun buildOkHttpClient(
            connectTimeoutSec: Long = 15L,
            readTimeoutSec: Long = 60L
        ): OkHttpClient {
            return ZuneHttpClientProvider.plexClientBuilder()
                .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .withStandardPlexHeaders()
                .build()
        }

        private fun buildPlexTvOkHttpClient(
            connectTimeoutSec: Long = 10L,
            readTimeoutSec: Long = 20L
        ): OkHttpClient {
            return ZuneHttpClientProvider.publicHttpsClientBuilder()
                .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .withStandardPlexHeaders()
                .build()
        }
    }

    fun normalizeUrl(rawUrl: String): String = normalizeServerUrl(rawUrl)

    data class ConnectionResult(
        val success: Boolean,
        val serverName: String = "",
        val musicSections: List<Pair<String, String>> = emptyList(), // id to title (strictly music libraries only)
        val nonMusicSections: List<Pair<String, String>> = emptyList(), // id to title (movies, TV, photos, etc.)
        val errorMessage: String? = null,
        val resolvedUrl: String = ""
    ) {
        val hasMusicLibraries: Boolean
            get() = musicSections.isNotEmpty()
    }

    data class PlexPin(
        val id: Long,
        val code: String,
        val expiresIn: Int,
        val authToken: String? = null
    )

    data class PlexServerResource(
        val name: String,
        val clientIdentifier: String,
        val candidateUris: List<String>,
        val accessToken: String
    )

    data class DeltaTrackSyncResult(
        val newOrUpdatedTracks: List<Track>,
        val serverTotalTracks: Int,
        val reachedWatermark: Boolean
    )

    /**
     * Probes multiple candidate URLs concurrently using a short timeout so unreachable LAN/Docker
     * IPs never block discovery or manual connection.
     */
    open suspend fun probeCandidateUrls(
        candidateUris: List<String>,
        token: String
    ): Pair<String, ConnectionResult>? = withContext(Dispatchers.IO) {
        val distinctCandidates = candidateUris.map { normalizeServerUrl(it) }.filter { it.isNotBlank() }.distinct()
        if (distinctCandidates.isEmpty()) return@withContext null

        val results = coroutineScope {
            distinctCandidates.map { candidate ->
                async {
                    candidate to testConnectionSingle(candidate, token, useFastClient = true)
                }
            }.awaitAll()
        }

        // Prefer first reachable candidate that has music sections, else first reachable candidate
        results.firstOrNull { (_, res) -> res.success && res.musicSections.isNotEmpty() }
            ?: results.firstOrNull { (_, res) -> res.success }
    }

    open suspend fun testConnection(serverUrl: String, token: String): ConnectionResult = withContext(Dispatchers.IO) {
        val (cleanUrl, cleanToken) = extractUrlAndToken(serverUrl, token)
        if (cleanUrl.isBlank()) {
            return@withContext ConnectionResult(
                success = false,
                errorMessage = "Server URL is empty"
            )
        }
        val candidates = buildCandidateUrls(cleanUrl)
        if (candidates.size == 1) {
            return@withContext testConnectionSingle(candidates.first(), cleanToken, useFastClient = true)
        }

        val results = coroutineScope {
            candidates.map { candidate ->
                async {
                    candidate to testConnectionSingle(candidate, cleanToken, useFastClient = true)
                }
            }.awaitAll()
        }

        val bestSuccess = results.firstOrNull { (_, res) -> res.success && res.musicSections.isNotEmpty() }
            ?: results.firstOrNull { (_, res) -> res.success }

        if (bestSuccess != null) {
            return@withContext bestSuccess.second.copy(resolvedUrl = bestSuccess.first)
        }

        results.firstOrNull()?.second ?: ConnectionResult(
            success = false,
            errorMessage = "Failed to connect to Plex Server"
        )
    }

    private fun testConnectionSingle(
        cleanUrl: String,
        token: String,
        useFastClient: Boolean
    ): ConnectionResult {
        try {
            val cleanToken = token.trim()
            val request = Request.Builder()
                .url("$cleanUrl/library/sections?X-Plex-Token=$cleanToken")
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            val httpClient = if (useFastClient) probeClient else client
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val codeMsg = if (response.code == 401) {
                        "Unauthorized (HTTP 401): Check your Plex Access Token"
                    } else {
                        "Server returned HTTP ${response.code}: ${response.message}"
                    }
                    return ConnectionResult(
                        success = false,
                        errorMessage = codeMsg,
                        resolvedUrl = cleanUrl
                    )
                }

                val body = response.body?.string().orEmpty().trim()
                if (body.startsWith("<")) {
                    return parseSectionsXml(body, cleanUrl)
                }

                return parseSectionsJson(body, cleanUrl)
            }
        } catch (e: Exception) {
            return ConnectionResult(
                success = false,
                errorMessage = e.localizedMessage ?: "Failed to connect to Plex Server",
                resolvedUrl = cleanUrl
            )
        }
    }

    internal fun isMusicLibraryDirectory(
        type: String,
        scanner: String,
        agent: String,
        title: String
    ): Boolean {
        val normalizedType = type.trim().lowercase()
        // Explicitly reject non-music Plex library types (Movies, TV Shows, Photos, Video Clips)
        if (
            normalizedType == "movie" ||
            normalizedType == "show" ||
            normalizedType == "photo" ||
            normalizedType == "clip"
        ) {
            return false
        }
        // Standard Plex Music libraries always report type="artist" regardless of server locale
        if (normalizedType == "artist" || normalizedType == "music" || normalizedType == "audio") {
            return true
        }
        if (scanner.contains("Music", ignoreCase = true) || agent.contains("music", ignoreCase = true)) {
            return true
        }
        return normalizedType.isBlank() && (
            title.contains("music", ignoreCase = true) ||
                title.contains("audio", ignoreCase = true)
            )
    }

    internal fun parseSectionsJson(body: String, cleanUrl: String): ConnectionResult {
        val json = JSONObject(body)
        val mediaContainer = json.optJSONObject("MediaContainer")
        val serverName = mediaContainer?.optString("friendlyName")
            ?.ifEmpty { mediaContainer.optString("title1") }
            ?.ifEmpty { "Plex Media Server" }
            ?: "Plex Media Server"

        val musicSections = mutableListOf<Pair<String, String>>()
        val nonMusicSections = mutableListOf<Pair<String, String>>()
        val directoryArray = mediaContainer?.optJSONArray("Directory")
        if (directoryArray != null) {
            for (i in 0 until directoryArray.length()) {
                val dir = directoryArray.getJSONObject(i)
                val type = dir.optString("type")
                val scanner = dir.optString("scanner")
                val agent = dir.optString("agent")
                val key = dir.optString("key")
                val title = dir.optString("title").ifBlank { "Library $key" }
                if (key.isNotEmpty()) {
                    if (isMusicLibraryDirectory(type, scanner, agent, title)) {
                        musicSections.add(key to title)
                    } else {
                        nonMusicSections.add(key to title)
                    }
                }
            }
        }

        return ConnectionResult(
            success = true,
            serverName = serverName,
            musicSections = musicSections,
            nonMusicSections = nonMusicSections,
            resolvedUrl = cleanUrl
        )
    }

    internal fun parseSectionsXml(xmlBody: String, cleanUrl: String): ConnectionResult {
        val friendlyName = Regex("""friendlyName="([^"]+)"""").find(xmlBody)?.groupValues?.getOrNull(1)
            ?: Regex("""title1="([^"]+)"""").find(xmlBody)?.groupValues?.getOrNull(1)
            ?: "Plex Media Server"
        val musicSections = mutableListOf<Pair<String, String>>()
        val nonMusicSections = mutableListOf<Pair<String, String>>()
        val dirRegex = Regex("""<Directory\b([^>]+)/?>""")
        val attrRegex = Regex("""(\w+)="([^"]*)"""")
        for (match in dirRegex.findAll(xmlBody)) {
            val attrs = mutableMapOf<String, String>()
            for (attr in attrRegex.findAll(match.groupValues[1])) {
                attrs[attr.groupValues[1]] = attr.groupValues[2]
            }
            val key = attrs["key"].orEmpty()
            val title = attrs["title"]?.ifBlank { "Library $key" } ?: "Library $key"
            val type = attrs["type"].orEmpty()
            val scanner = attrs["scanner"].orEmpty()
            val agent = attrs["agent"].orEmpty()
            if (key.isNotEmpty()) {
                if (isMusicLibraryDirectory(type, scanner, agent, title)) {
                    musicSections.add(key to title)
                } else {
                    nonMusicSections.add(key to title)
                }
            }
        }
        return ConnectionResult(
            success = true,
            serverName = friendlyName,
            musicSections = musicSections,
            nonMusicSections = nonMusicSections,
            resolvedUrl = cleanUrl
        )
    }

    @Volatile
    var lastTrackScanWasPartial: Boolean = false

    open suspend fun getArtists(
        serverUrl: String,
        token: String,
        sectionId: String,
        pageSize: Int = 500
    ): List<Artist> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val allArtists = LinkedHashMap<String, Artist>()
        try {
            var start = 0
            var activePageSize = pageSize.coerceAtLeast(50)
            while (true) {
                currentCoroutineContext().ensureActive()
                val url = "$cleanUrl/library/sections/$sectionId/all?type=8&excludeFields=summary&X-Plex-Container-Start=$start&X-Plex-Container-Size=$activePageSize"
                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("X-Plex-Container-Start", start.toString())
                    .header("X-Plex-Container-Size", activePageSize.toString())
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()

                var fetchedInBatch = 0
                var explicitTotalSize = -1
                val sizeBefore = allArtists.size
                var requestSucceeded = false

                for (attempt in 1..3) {
                    currentCoroutineContext().ensureActive()
                    try {
                        client.newCall(request).execute().use { response ->
                            if (response.isSuccessful) {
                                val charStream = response.body?.charStream()
                                if (charStream != null) {
                                    val parsed = parseArtistsStreaming(charStream, cleanUrl, cleanToken)
                                    explicitTotalSize = parsed.totalSize
                                    fetchedInBatch = parsed.items.size
                                    for (artist in parsed.items) {
                                        allArtists[artist.ratingKey] = artist
                                    }
                                    requestSucceeded = true
                                }
                            }
                        }
                        if (requestSucceeded) break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        if (attempt < 3) {
                            delay(500L * attempt)
                        }
                    }
                }

                if (!requestSucceeded && activePageSize > 150) {
                    activePageSize = 150
                    continue
                }

                val newlyAdded = allArtists.size - sizeBefore
                if (!requestSucceeded || fetchedInBatch <= 0 || newlyAdded <= 0) break
                start += fetchedInBatch
                if (explicitTotalSize > 0 && start >= explicitTotalSize) break
            }
            allArtists.values.toList()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            allArtists.values.toList()
        }
    }

    open suspend fun getAlbums(
        serverUrl: String,
        token: String,
        sectionId: String,
        artistRatingKey: String? = null,
        pageSize: Int = 500
    ): List<Album> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val allAlbums = LinkedHashMap<String, Album>()
        try {
            var start = 0
            var activePageSize = pageSize.coerceAtLeast(50)
            while (true) {
                currentCoroutineContext().ensureActive()
                val url = if (artistRatingKey != null) {
                    "$cleanUrl/library/metadata/$artistRatingKey/children?excludeFields=summary&X-Plex-Container-Start=$start&X-Plex-Container-Size=$activePageSize"
                } else {
                    "$cleanUrl/library/sections/$sectionId/all?type=9&excludeFields=summary&X-Plex-Container-Start=$start&X-Plex-Container-Size=$activePageSize"
                }

                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("X-Plex-Container-Start", start.toString())
                    .header("X-Plex-Container-Size", activePageSize.toString())
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()

                var fetchedInBatch = 0
                var explicitTotalSize = -1
                val sizeBefore = allAlbums.size
                var requestSucceeded = false

                for (attempt in 1..3) {
                    currentCoroutineContext().ensureActive()
                    try {
                        client.newCall(request).execute().use { response ->
                            if (response.isSuccessful) {
                                val charStream = response.body?.charStream()
                                if (charStream != null) {
                                    val parsed = parseAlbumsStreaming(charStream, cleanUrl, cleanToken)
                                    explicitTotalSize = parsed.totalSize
                                    fetchedInBatch = parsed.items.size
                                    for (album in parsed.items) {
                                        allAlbums[album.ratingKey] = album
                                    }
                                    requestSucceeded = true
                                }
                            }
                        }
                        if (requestSucceeded) break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        if (attempt < 3) {
                            delay(500L * attempt)
                        }
                    }
                }

                if (!requestSucceeded && activePageSize > 150) {
                    activePageSize = 150
                    continue
                }

                val newlyAdded = allAlbums.size - sizeBefore
                if (!requestSucceeded || fetchedInBatch <= 0 || newlyAdded <= 0 || artistRatingKey != null) break
                start += fetchedInBatch
                if (explicitTotalSize > 0 && start >= explicitTotalSize) break
            }

            // Fallback endpoint if /all?type=9 returned empty for a music section
            if (allAlbums.isEmpty() && artistRatingKey == null) {
                val fallbackUrl = "$cleanUrl/library/sections/$sectionId/albums?excludeFields=summary"
                val fallbackReq = Request.Builder()
                    .url(fallbackUrl)
                    .header("X-Plex-Token", cleanToken)
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()
                client.newCall(fallbackReq).execute().use { response ->
                    if (response.isSuccessful) {
                        response.body?.charStream()?.let { stream ->
                            val parsed = parseAlbumsStreaming(stream, cleanUrl, cleanToken)
                            for (album in parsed.items) {
                                allAlbums[album.ratingKey] = album
                            }
                        }
                    }
                }
            }

            allAlbums.values.toList()
        } catch (t: Throwable) {
            allAlbums.values.toList()
        }
    }

    /**
     * Triggers a non-blocking library section scan/refresh on the Plex Media Server so newly
     * added or modified audio files on disk are indexed by Plex before or during sync.
     */
    open suspend fun refreshLibrarySection(
        serverUrl: String,
        token: String,
        sectionId: String
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || sectionId.isBlank()) return@withContext false
        try {
            val url = "$cleanUrl/library/sections/$sectionId/refresh?X-Plex-Token=$cleanToken"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (_: Throwable) {
            false
        }
    }

    open suspend fun getRecentlyAddedArtists(
        serverUrl: String,
        token: String,
        sectionId: String,
        limit: Int = 60
    ): List<Artist> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        try {
            val url = "$cleanUrl/library/sections/$sectionId/all?type=8&sort=addedAt:desc&excludeFields=summary&X-Plex-Container-Start=0&X-Plex-Container-Size=$limit"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Container-Start", "0")
                .header("X-Plex-Container-Size", limit.toString())
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val charStream = response.body?.charStream() ?: return@use emptyList()
                parseArtistsStreaming(charStream, cleanUrl, cleanToken).items
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Fetches a high-resolution artist backdrop fan art image URL from the Plex API:
     * 1. Checks `/library/metadata/{trackRatingKey}?includeChildren=0` for `art` or `grandparentArt`.
     * 2. Checks `/library/sections/{sectionId}/all?type=8&title={artistName}` or `/search?type=8&query={artistName}`
     *    for the artist's high-res `art` backdrop.
     * Returns the fully qualified Plex URL with token or null.
     */
    private fun sanitizePlexHeader(raw: String?, fallback: String = ""): String {
        val cleaned = raw
            ?.trim()
            ?.filter { it == '\t' || it in '\u0020'..'\u007e' }
            .orEmpty()
        return cleaned.ifEmpty { fallback }
    }

    open suspend fun fetchArtistBackdrop(
        serverUrl: String,
        token: String,
        artistName: String,
        trackRatingKey: String = "",
        sectionId: String = ""
    ): String? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = sanitizePlexHeader(token)
        if (cleanUrl.isEmpty() || cleanToken.isEmpty()) return@withContext null
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return@withContext null
        val safeClientId = sanitizePlexHeader(
            clientIdentifier,
            com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID
        )

        // 1. Try track metadata if trackRatingKey is provided
        val cleanTrackKey = trackRatingKey.trim()
        if (cleanTrackKey.isNotEmpty()) {
            try {
                val trackMetaUrl = "$cleanUrl/library/metadata/${Uri.encode(cleanTrackKey)}?includeChildren=0"
                val request = Request.Builder()
                    .url(trackMetaUrl)
                    .header("X-Plex-Token", cleanToken)
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", safeClientId)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        val parsedArt = extractArtFromPlexJson(body)
                        if (!parsedArt.isNullOrBlank()) {
                            return@withContext toFullPlexImageUrl(cleanUrl, cleanToken, parsedArt)
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        // 2. Query Plex library for the artist by name to extract the artist's high-res backdrop ('art')
        val trimmedArtist = artistName.trim()
        if (trimmedArtist.isNotEmpty() && !isGenericPlaceholderName(trimmedArtist)) {
            val candidateUrls = mutableListOf<String>()
            val encodedName = Uri.encode(trimmedArtist)
            val cleanSectionId = sectionId.trim()
            if (cleanSectionId.isNotEmpty()) {
                candidateUrls.add("$cleanUrl/library/sections/${Uri.encode(cleanSectionId)}/all?type=8&title=$encodedName&X-Plex-Container-Start=0&X-Plex-Container-Size=5")
            }
            candidateUrls.add("$cleanUrl/search?type=8&query=$encodedName&X-Plex-Container-Start=0&X-Plex-Container-Size=5")

            for (queryUrl in candidateUrls) {
                try {
                    val request = Request.Builder()
                        .url(queryUrl)
                        .header("X-Plex-Token", cleanToken)
                        .header("Accept", "application/json")
                        .header("X-Plex-Client-Identifier", safeClientId)
                        .build()
                    client.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            val body = response.body?.string().orEmpty()
                            val parsedArt = extractArtFromPlexJson(body)
                            if (!parsedArt.isNullOrBlank()) {
                                return@withContext toFullPlexImageUrl(cleanUrl, cleanToken, parsedArt)
                            }
                        }
                    }
                } catch (_: Throwable) {}
            }
        }

        null
    }

    private fun extractArtFromPlexJson(jsonString: String): String? {
        if (jsonString.isBlank()) return null
        return try {
            val root = org.json.JSONObject(jsonString)
            val container = root.optJSONObject("MediaContainer") ?: return null
            val metadataArray = container.optJSONArray("Metadata")
            if (metadataArray != null && metadataArray.length() > 0) {
                for (i in 0 until metadataArray.length()) {
                    val item = metadataArray.optJSONObject(i) ?: continue
                    val art = item.optString("art", "")
                    if (art.isNotBlank()) return art
                    val gpArt = item.optString("grandparentArt", "")
                    if (gpArt.isNotBlank()) return gpArt
                    val gpThumb = item.optString("grandparentThumb", "")
                    if (gpThumb.isNotBlank()) return gpThumb
                }
            }
            val hubArray = container.optJSONArray("Hub")
            if (hubArray != null) {
                for (i in 0 until hubArray.length()) {
                    val hub = hubArray.optJSONObject(i)
                    val hubMetadata = hub?.optJSONArray("Metadata") ?: continue
                    for (j in 0 until hubMetadata.length()) {
                        val item = hubMetadata.optJSONObject(j) ?: continue
                        val art = item.optString("art", "")
                        if (art.isNotBlank()) return art
                        val gpArt = item.optString("grandparentArt", "")
                        if (gpArt.isNotBlank()) return gpArt
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    data class ArtistBioResult(
        val bio: String,
        val tagline: String = "",
        val genres: List<String> = emptyList(),
        val country: String = "",
        val source: String = "Plex Server"
    )

    /**
     * Fetches the artist's biography & editorial metadata:
     * 1. Queries Plex `/library/metadata/{trackRatingKey}` -> `grandparentRatingKey` ->
     *    `/library/metadata/{artistRatingKey}` (with `summary` included!) for full bio, genres, and country.
     * 2. If not found via track key, searches Plex artist library (`type=8`) by [artistName] and fetches
     *    `/library/metadata/{artistRatingKey}`.
     * 3. If Plex has no biography (`summary` empty), falls back to the public Wikipedia REST API
     *    (`en.wikipedia.org/api/rest_v1/page/summary/...`) so users always get real artist biographies.
     */
    open suspend fun fetchArtistBio(
        serverUrl: String,
        token: String,
        artistName: String,
        trackRatingKey: String = "",
        sectionId: String = ""
    ): ArtistBioResult? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = sanitizePlexHeader(token)
        val trimmedArtist = artistName.trim()
        if (trimmedArtist.isEmpty() || isGenericPlaceholderName(trimmedArtist)) return@withContext null
        val safeClientId = sanitizePlexHeader(
            clientIdentifier,
            com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID
        )

        var plexGenres: List<String> = emptyList()
        var plexCountry = ""

        if (cleanUrl.isNotEmpty() && cleanToken.isNotEmpty() &&
            (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://"))
        ) {
            // 1. Resolve artistRatingKey (grandparentRatingKey) from track metadata
            var artistRatingKey = ""
            val cleanTrackKey = trackRatingKey.trim()
            if (cleanTrackKey.isNotBlank()) {
                try {
                    val trackMetaUrl = "$cleanUrl/library/metadata/${Uri.encode(cleanTrackKey)}?includeChildren=0"
                    val req = Request.Builder()
                        .url(trackMetaUrl)
                        .header("X-Plex-Token", cleanToken)
                        .header("Accept", "application/json")
                        .header("X-Plex-Client-Identifier", safeClientId)
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            val root = org.json.JSONObject(body)
                            val item = root.optJSONObject("MediaContainer")
                                ?.optJSONArray("Metadata")
                                ?.optJSONObject(0)
                            if (item != null) {
                                artistRatingKey = item.optString("grandparentRatingKey", "").trim()
                            }
                        }
                    }
                } catch (_: Throwable) {}
            }

            // 2. If we have an artist ratingKey, fetch full Plex artist metadata (summary included)
            if (artistRatingKey.isNotBlank()) {
                val plexResult = fetchPlexArtistMetadataByKey(cleanUrl, cleanToken, artistRatingKey)
                if (plexResult != null) {
                    if (plexResult.bio.isNotBlank()) return@withContext plexResult
                    plexGenres = plexResult.genres
                    plexCountry = plexResult.country
                }
            }

            // 3. Fallback Plex search by artist name (type=8)
            val encodedName = Uri.encode(trimmedArtist)
            val cleanSectionId = sectionId.trim()
            val searchUrls = buildList {
                if (cleanSectionId.isNotBlank()) {
                    add("$cleanUrl/library/sections/${Uri.encode(cleanSectionId)}/all?type=8&title=$encodedName&X-Plex-Container-Start=0&X-Plex-Container-Size=5")
                }
                add("$cleanUrl/search?type=8&query=$encodedName&X-Plex-Container-Start=0&X-Plex-Container-Size=5")
            }
            for (url in searchUrls) {
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("X-Plex-Token", cleanToken)
                        .header("Accept", "application/json")
                        .header("X-Plex-Client-Identifier", safeClientId)
                        .build()
                    val matchedKey = client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val body = resp.body?.string().orEmpty()
                        extractArtistBioOrKeyFromPlexSearch(body, trimmedArtist)
                    }
                    if (matchedKey != null) {
                        if (matchedKey.bio.isNotBlank()) {
                            return@withContext matchedKey
                        }
                        if (matchedKey.tagline.isNotBlank() && matchedKey.tagline != artistRatingKey) {
                            val detailed = fetchPlexArtistMetadataByKey(cleanUrl, cleanToken, matchedKey.tagline)
                            if (detailed != null) {
                                if (detailed.bio.isNotBlank()) return@withContext detailed
                                if (plexGenres.isEmpty()) plexGenres = detailed.genres
                                if (plexCountry.isBlank()) plexCountry = detailed.country
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        // 4. Wikipedia REST API fallback when Plex artist summary is unavailable
        val wikiResult = fetchWikipediaArtistBio(trimmedArtist)
        if (wikiResult != null && wikiResult.bio.isNotBlank()) {
            return@withContext wikiResult.copy(
                genres = if (plexGenres.isNotEmpty()) plexGenres else wikiResult.genres,
                country = plexCountry.ifBlank { wikiResult.country }
            )
        }

        if (plexGenres.isNotEmpty() || plexCountry.isNotBlank()) {
            return@withContext ArtistBioResult(
                bio = "",
                genres = plexGenres,
                country = plexCountry,
                source = "Plex Server"
            )
        }
        null
    }

    private fun fetchPlexArtistMetadataByKey(
        cleanUrl: String,
        cleanToken: String,
        artistRatingKey: String
    ): ArtistBioResult? {
        return try {
            val url = "$cleanUrl/library/metadata/$artistRatingKey"
            val req = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                parsePlexArtistMetadataJson(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parsePlexArtistMetadataJson(jsonString: String): ArtistBioResult? {
        if (jsonString.isBlank()) return null
        return try {
            val root = org.json.JSONObject(jsonString)
            val item = root.optJSONObject("MediaContainer")
                ?.optJSONArray("Metadata")
                ?.optJSONObject(0) ?: return null
            val summary = item.optString("summary", "").trim()
            val genres = mutableListOf<String>()
            item.optJSONArray("Genre")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val tag = arr.optJSONObject(i)?.optString("tag", "")?.trim().orEmpty()
                    if (tag.isNotBlank() && tag !in genres) genres.add(tag)
                }
            }
            item.optJSONArray("Style")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val tag = arr.optJSONObject(i)?.optString("tag", "")?.trim().orEmpty()
                    if (tag.isNotBlank() && tag !in genres && genres.size < 5) genres.add(tag)
                }
            }
            val country = item.optJSONArray("Country")
                ?.optJSONObject(0)
                ?.optString("tag", "")
                ?.trim()
                .orEmpty()
            ArtistBioResult(
                bio = summary,
                genres = genres.take(4),
                country = country,
                source = "Plex Server"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun extractArtistBioOrKeyFromPlexSearch(jsonString: String, targetArtist: String): ArtistBioResult? {
        if (jsonString.isBlank()) return null
        return try {
            val root = org.json.JSONObject(jsonString)
            val items = root.optJSONObject("MediaContainer")?.optJSONArray("Metadata") ?: return null
            val normalizedTarget = targetArtist.lowercase().trim()
            var fallbackItem: org.json.JSONObject? = null
            var bestItem: org.json.JSONObject? = null
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (fallbackItem == null) fallbackItem = item
                val title = item.optString("title", "").lowercase().trim()
                if (title == normalizedTarget) {
                    bestItem = item
                    break
                }
            }
            val chosen = bestItem ?: fallbackItem ?: return null
            val summary = chosen.optString("summary", "").trim()
            val ratingKey = chosen.optString("ratingKey", "").trim()
            val genres = mutableListOf<String>()
            chosen.optJSONArray("Genre")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val tag = arr.optJSONObject(i)?.optString("tag", "")?.trim().orEmpty()
                    if (tag.isNotBlank() && tag !in genres) genres.add(tag)
                }
            }
            val country = chosen.optJSONArray("Country")
                ?.optJSONObject(0)
                ?.optString("tag", "")
                ?.trim()
                .orEmpty()
            ArtistBioResult(
                bio = summary,
                tagline = ratingKey, // Carries artist ratingKey when summary was omitted by search endpoint
                genres = genres.take(4),
                country = country,
                source = "Plex Server"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchWikipediaArtistBio(artistName: String): ArtistBioResult? {
        val candidates = listOf(
            artistName,
            "$artistName (band)",
            "$artistName (musician)",
            "$artistName (singer)"
        )
        val musicKeywords = listOf(
            "band", "musician", "singer", "rapper", "songwriter", "composer",
            "album", "music", "vocalist", "guitarist", "pianist", "dj", "producer",
            "duo", "trio", "quartet", "orchestra", "recording artist", "rock", "pop",
            "jazz", "hip hop", "electronic", "metal", "folk", "indie", "soundtrack"
        )
        var nonMusicFallback: ArtistBioResult? = null
        for ((index, candidate) in candidates.withIndex()) {
            try {
                val slug = Uri.encode(candidate.replace(' ', '_'))
                val url = "https://en.wikipedia.org/api/rest_v1/page/summary/$slug"
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "ZuneAmp/1.0 (Android Music Player)")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use
                    val json = org.json.JSONObject(body)
                    val type = json.optString("type", "")
                    if (type.equals("disambiguation", ignoreCase = true)) return@use
                    val extract = json.optString("extract", "").trim()
                    if (extract.length < 40) return@use
                    val description = json.optString("description", "").trim()
                    val haystack = "$description $extract".lowercase()
                    val looksLikeMusic = musicKeywords.any { haystack.contains(it) }
                    val result = ArtistBioResult(
                        bio = extract,
                        tagline = description,
                        source = "Wikipedia"
                    )
                    if (looksLikeMusic) {
                        return result
                    } else if (index == 0 && nonMusicFallback == null) {
                        nonMusicFallback = result
                    }
                }
            } catch (_: Exception) {}
        }
        return nonMusicFallback
    }

    private fun toFullPlexImageUrl(cleanUrl: String, cleanToken: String, path: String): String {
        return if (path.startsWith("http://") || path.startsWith("https://")) {
            path
        } else {
            val normalizedPath = if (path.startsWith("/")) path else "/$path"
            "$cleanUrl$normalizedPath?X-Plex-Token=$cleanToken"
        }
    }

    private fun isGenericPlaceholderName(name: String): Boolean {
        val lower = name.trim().lowercase()
        return lower.isEmpty() ||
            lower == "unknown artist" ||
            lower == "unknown" ||
            lower == "various artists" ||
            lower == "various" ||
            lower == "track" ||
            lower == "untitled"
    }

    open suspend fun getRecentlyAddedAlbums(
        serverUrl: String,
        token: String,
        sectionId: String,
        limit: Int = 30
    ): List<Album> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        try {
            val url = "$cleanUrl/library/sections/$sectionId/all?type=9&sort=addedAt:desc&excludeFields=summary&X-Plex-Container-Start=0&X-Plex-Container-Size=$limit"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Container-Start", "0")
                .header("X-Plex-Container-Size", limit.toString())
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val charStream = response.body?.charStream() ?: return@use emptyList()
                parseAlbumsStreaming(charStream, cleanUrl, cleanToken).items
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    open suspend fun getRecentlyAddedTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        limit: Int = 50
    ): List<Track> = fetchSortedTracks(
        serverUrl = serverUrl,
        token = token,
        sectionId = sectionId,
        sortQuery = "sort=addedAt:desc",
        limit = limit
    )

    open suspend fun getRecentlyPlayedTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        limit: Int = 50
    ): List<Track> = fetchSortedTracks(
        serverUrl = serverUrl,
        token = token,
        sectionId = sectionId,
        sortQuery = "sort=lastViewedAt:desc&viewCount>=1",
        limit = limit
    ).filter { it.lastViewedAt > 0L && it.viewCount > 0 }

    private suspend fun fetchSortedTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        sortQuery: String,
        limit: Int
    ): List<Track> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        try {
            val url = "$cleanUrl/library/sections/$sectionId/all?type=10&$sortQuery&excludeFields=summary,lyrics&X-Plex-Container-Start=0&X-Plex-Container-Size=$limit"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Container-Start", "0")
                .header("X-Plex-Container-Size", limit.toString())
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val charStream = response.body?.charStream() ?: return@use emptyList()
                parseTracksStreaming(charStream, cleanUrl, cleanToken, 0).items
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    /**
     * Queries Plex Sonic Analysis for tracks that are acoustically nearest to [ratingKey]
     * via `GET /library/metadata/{ratingKey}/nearest`.
     *
     * Gracefully returns an empty list if the server does not have Sonic Analysis enabled
     * (e.g., non-Plex-Pass server or un-analyzed library), caching negative capability per
     * server session so fallback to local + ListenBrainz intelligence stays instantaneous.
     */
    open suspend fun fetchSonicallySimilarTracks(
        serverUrl: String,
        token: String,
        ratingKey: String,
        limit: Int = 25,
        maxDistance: Float? = null
    ): List<Track> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = ratingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank()) {
            return@withContext emptyList()
        }
        val cacheKey = "$cleanUrl::$cleanKey::$limit"
        sonicNearestCache[cacheKey]?.let { return@withContext it }
        if (sonicUnsupportedServers.contains(cleanUrl)) {
            return@withContext emptyList()
        }

        try {
            val clampedLimit = limit.coerceIn(5, 60)
            val distanceParam = if (maxDistance != null && maxDistance > 0f) {
                "&maxDistance=${"%.2f".format(java.util.Locale.US, maxDistance)}"
            } else {
                ""
            }
            val url = "$cleanUrl/library/metadata/$cleanKey/nearest?limit=$clampedLimit$distanceParam&excludeFields=summary,lyrics"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            probeClient.newCall(request).execute().use { response ->
                when {
                    response.code == 404 || response.code == 400 || response.code == 501 -> {
                        // Server endpoint unavailable or Sonic Analysis not enabled
                        sonicUnsupportedServers.add(cleanUrl)
                        emptyList()
                    }
                    !response.isSuccessful -> emptyList()
                    else -> {
                        val charStream = response.body?.charStream() ?: return@use emptyList()
                        val tracks = parseTracksStreaming(charStream, cleanUrl, cleanToken, 0).items
                            .filter { it.ratingKey.ifBlank { it.id } != cleanKey }
                        if (sonicNearestCache.size > 120) {
                            sonicNearestCache.clear()
                        }
                        sonicNearestCache[cacheKey] = tracks
                        tracks
                    }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Probes whether Plex Sonic Analysis is enabled and has analyzed data on the target Plex Media Server.
     *
     * Strategy:
     * 1. Checks section preferences (`GET /library/sections/{sectionId}/prefs`) when available to detect
     *    explicitly disabled `musicAnalysis = "0"`.
     * 2. Probes `GET /library/metadata/{ratingKey}/nearest?limit=5&maxDistance=0.90` on up to 3 sample tracks
     *    from the library (in case 1 newly added track has not yet been analyzed).
     * 3. Returns [com.example.model.PlexSonicAnalysisStatus.ENABLED] ONLY when the server responds with
     *    analyzed sonic neighbors; otherwise returns [com.example.model.PlexSonicAnalysisStatus.DISABLED]
     *    with a clear human-readable reason.
     */
    open suspend fun probeSonicAnalysisEnabled(
        serverUrl: String,
        token: String,
        sectionId: String,
        sampleRatingKeys: List<String>,
        forceRefresh: Boolean = false
    ): com.example.model.PlexSonicCapabilityState = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank()) {
            return@withContext com.example.model.PlexSonicCapabilityState(
                status = com.example.model.PlexSonicAnalysisStatus.DISABLED,
                detailMessage = "Connect to a Plex server with Sonic Analysis enabled to use Guest DJ.",
                checkedServerUrl = cleanUrl
            )
        }
        if (forceRefresh) {
            sonicUnsupportedServers.remove(cleanUrl)
            sonicVerifiedServers.remove(cleanUrl)
            sonicNearestCache.keys.removeIf { it.startsWith("$cleanUrl::") }
            sonicPathCache.keys.removeIf { it.startsWith("$cleanUrl::") }
        } else {
            if (sonicVerifiedServers.contains(cleanUrl)) {
                return@withContext com.example.model.PlexSonicCapabilityState(
                    status = com.example.model.PlexSonicAnalysisStatus.ENABLED,
                    detailMessage = "Plex Sonic Analysis active on server",
                    checkedServerUrl = cleanUrl
                )
            }
            if (sonicUnsupportedServers.contains(cleanUrl)) {
                return@withContext com.example.model.PlexSonicCapabilityState(
                    status = com.example.model.PlexSonicAnalysisStatus.DISABLED,
                    detailMessage = "Sonic Analysis is not enabled on this Plex server.",
                    checkedServerUrl = cleanUrl
                )
            }
        }

        // 1. Check section preference `musicAnalysis` if a sectionId is known (best-effort; non-admin tokens may get 401/403).
        var prefExplicitlyDisabled = false
        if (sectionId.isNotBlank()) {
            try {
                val prefReq = Request.Builder()
                    .url("$cleanUrl/library/sections/${sectionId.trim()}/prefs")
                    .header("X-Plex-Token", cleanToken)
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()
                probeClient.newCall(prefReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bodyStr = resp.body?.string().orEmpty()
                        if (bodyStr.isNotBlank()) {
                            val root = JSONObject(bodyStr).optJSONObject("MediaContainer")
                            val settings = root?.optJSONArray("Setting")
                            if (settings != null) {
                                for (i in 0 until settings.length()) {
                                    val s = settings.optJSONObject(i) ?: continue
                                    val id = s.optString("id", "")
                                    if (id.equals("musicAnalysis", ignoreCase = true) ||
                                        id.equals("sonicAnalysis", ignoreCase = true)
                                    ) {
                                        val value = s.optString("value", s.optString("default", "")).trim()
                                        if (value == "0" || value.equals("false", ignoreCase = true) || value.equals("never", ignoreCase = true)) {
                                            prefExplicitlyDisabled = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Non-fatal: continue to live /nearest probe
            }
        }

        // 2. Resolve up to 3 sample track ratingKeys (from caller or quick server fetch).
        val probeKeys = sampleRatingKeys
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(3)
            .ifEmpty {
                if (sectionId.isNotBlank()) {
                    fetchSortedTracks(cleanUrl, cleanToken, sectionId.trim(), "sort=viewCount:desc", limit = 3)
                        .map { it.ratingKey.ifBlank { it.id } }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(3)
                } else {
                    emptyList()
                }
            }

        if (probeKeys.isEmpty()) {
            val msg = if (prefExplicitlyDisabled) {
                "Sonic Analysis is turned off in your Plex music library settings."
            } else {
                "No music tracks available on this Plex server to verify Sonic Analysis."
            }
            return@withContext com.example.model.PlexSonicCapabilityState(
                status = com.example.model.PlexSonicAnalysisStatus.DISABLED,
                detailMessage = msg,
                checkedServerUrl = cleanUrl
            )
        }

        var sawUnsupportedHttpCode = false
        var sawNetworkError = false
        for (key in probeKeys) {
            try {
                val url = "$cleanUrl/library/metadata/$key/nearest?limit=5&maxDistance=0.90&excludeFields=summary,lyrics"
                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()

                probeClient.newCall(request).execute().use { response ->
                    when {
                        response.code == 400 || response.code == 404 || response.code == 501 -> {
                            sawUnsupportedHttpCode = true
                        }
                        response.isSuccessful -> {
                            val charStream = response.body?.charStream()
                            if (charStream != null) {
                                val tracks = parseTracksStreaming(charStream, cleanUrl, cleanToken, 0).items
                                    .filter { it.ratingKey.ifBlank { it.id } != key }
                                if (tracks.isNotEmpty()) {
                                    sonicUnsupportedServers.remove(cleanUrl)
                                    sonicVerifiedServers.add(cleanUrl)
                                    sonicNearestCache["$cleanUrl::$key::5"] = tracks
                                    return@withContext com.example.model.PlexSonicCapabilityState(
                                        status = com.example.model.PlexSonicAnalysisStatus.ENABLED,
                                        detailMessage = "Plex Sonic Analysis active on server",
                                        checkedServerUrl = cleanUrl
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                sawNetworkError = true
            }
            if (sawUnsupportedHttpCode) break
        }

        sonicVerifiedServers.remove(cleanUrl)
        if (sawUnsupportedHttpCode || prefExplicitlyDisabled) {
            sonicUnsupportedServers.add(cleanUrl)
        }
        val reason = when {
            prefExplicitlyDisabled ->
                "Sonic Analysis is disabled in your Plex music library settings."
            sawUnsupportedHttpCode ->
                "Sonic Analysis is not enabled on this Plex server (requires Plex Pass & Sonic Analysis)."
            sawNetworkError ->
                "Could not reach Plex Sonic Analysis endpoint on this server."
            else ->
                "No Sonic Analysis fingerprints found on this Plex server yet. Enable and run Sonic Analysis on your music library."
        }
        com.example.model.PlexSonicCapabilityState(
            status = com.example.model.PlexSonicAnalysisStatus.DISABLED,
            detailMessage = reason,
            checkedServerUrl = cleanUrl
        )
    }

    /**
     * Computes a Plex Sonic Adventure bridge path between [startRatingKey] and [endRatingKey]
     * using Plex Media Server's `GET /library/sections/{sectionId}/computePath` endpoint
     * (the exact server API behind Plexamp's DJ Stretch & Sonic Adventure).
     */
    open suspend fun fetchSonicPath(
        serverUrl: String,
        token: String,
        sectionId: String,
        startRatingKey: String,
        endRatingKey: String,
        maxBridgeTracks: Int = 3
    ): List<Track> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        val cleanStart = startRatingKey.trim()
        val cleanEnd = endRatingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanSection.isBlank() ||
            cleanStart.isBlank() || cleanEnd.isBlank() || cleanStart == cleanEnd
        ) {
            return@withContext emptyList()
        }
        if (sonicUnsupportedServers.contains(cleanUrl)) {
            return@withContext emptyList()
        }
        val cacheKey = "$cleanUrl::$cleanSection::$cleanStart->$cleanEnd::$maxBridgeTracks"
        sonicPathCache[cacheKey]?.let { return@withContext it }

        try {
            val encodedStartId = java.net.URLEncoder.encode(cleanStart, "UTF-8")
            val encodedEndId = java.net.URLEncoder.encode(cleanEnd, "UTF-8")
            val encodedStartMeta = java.net.URLEncoder.encode("/library/metadata/$cleanStart", "UTF-8")
            val encodedEndMeta = java.net.URLEncoder.encode("/library/metadata/$cleanEnd", "UTF-8")

            // Primary official Plex Media Server / Plexamp Sonic Adventure contract: startID & endID
            // Fallback for older PMS builds that accept /library/metadata/{key} in start & end
            val candidateUrls = listOf(
                "$cleanUrl/library/sections/$cleanSection/computePath?startID=$encodedStartId&endID=$encodedEndId&excludeFields=summary,lyrics",
                "$cleanUrl/library/sections/$cleanSection/computePath?start=$encodedStartMeta&end=$encodedEndMeta&excludeFields=summary,lyrics"
            )

            var bridge: List<Track> = emptyList()
            for (url in candidateUrls) {
                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()

                val parsed = probeClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use emptyList()
                    val charStream = response.body?.charStream() ?: return@use emptyList()
                    parseTracksStreaming(charStream, cleanUrl, cleanToken, 0).items
                }
                if (parsed.isNotEmpty()) {
                    bridge = parsed
                        .filter { trk ->
                            val k = trk.ratingKey.ifBlank { trk.id }
                            k != cleanStart && k != cleanEnd
                        }
                        .distinctBy { it.ratingKey.ifBlank { it.id } }
                        .take(maxBridgeTracks.coerceIn(1, 24))
                    break
                }
            }

            if (sonicPathCache.size > 120) {
                sonicPathCache.clear()
            }
            if (bridge.isNotEmpty()) {
                sonicPathCache[cacheKey] = bridge
            }
            bridge
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Queries tracks by a specific artist directly from the Plex music library section.
     * Used by Plexamp Guest DJ modes (DJ Twofer, DJ Groupie) when Sonic Analysis is active.
     */
    open suspend fun fetchArtistTracksFromServer(
        serverUrl: String,
        token: String,
        sectionId: String,
        artistName: String,
        limit: Int = 40
    ): List<Track> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        val cleanArtist = artistName.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanSection.isBlank() || cleanArtist.isBlank()) {
            return@withContext emptyList()
        }
        try {
            val encodedArtist = java.net.URLEncoder.encode(cleanArtist, "UTF-8")
            val clampedLimit = limit.coerceIn(5, 80)
            val url = "$cleanUrl/library/sections/$cleanSection/all?type=10&artist.title=$encodedArtist&excludeFields=summary,lyrics&X-Plex-Container-Start=0&X-Plex-Container-Size=$clampedLimit"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()
            probeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val charStream = response.body?.charStream() ?: return@use emptyList()
                parseTracksStreaming(charStream, cleanUrl, cleanToken, 0).items
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Queries tracks released within [targetYear] ± [spanYears] directly from the Plex music library section.
     * Used by Plexamp's DJ Contempo when Sonic Analysis is active.
     */
    open suspend fun fetchEraTracksFromServer(
        serverUrl: String,
        token: String,
        sectionId: String,
        targetYear: Int,
        spanYears: Int = 5,
        limit: Int = 40
    ): List<Track> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanSection.isBlank() || targetYear !in 1900..2100) {
            return@withContext emptyList()
        }
        try {
            val minYear = (targetYear - spanYears).coerceAtLeast(1900)
            val maxYear = (targetYear + spanYears).coerceAtMost(2100)
            val clampedLimit = limit.coerceIn(5, 80)
            val url = "$cleanUrl/library/sections/$cleanSection/all?type=10&album.year%3E%3D$minYear&album.year%3C%3D$maxYear&excludeFields=summary,lyrics&X-Plex-Container-Start=0&X-Plex-Container-Size=$clampedLimit"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()
            probeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val charStream = response.body?.charStream() ?: return@use emptyList()
                parseTracksStreaming(charStream, cleanUrl, cleanToken, 0).items
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun isSonicLikelySupported(serverUrl: String): Boolean {
        val cleanUrl = normalizeServerUrl(serverUrl)
        return cleanUrl.isNotBlank() && !sonicUnsupportedServers.contains(cleanUrl)
    }

    fun resetSonicCapabilityCache() {
        sonicUnsupportedServers.clear()
        sonicVerifiedServers.clear()
        sonicNearestCache.clear()
        sonicPathCache.clear()
    }

    data class PlexPagedTracksResult(
        val items: List<Track>,
        val totalSize: Int,
        val hasMore: Boolean
    )

    /**
     * Executes an OkHttp [Request] asynchronously so coroutine cancellation or `withTimeoutOrNull`
     * immediately aborts the underlying HTTP socket instead of blocking a worker thread.
     */
    private suspend fun executeCallCancellable(
        httpClient: OkHttpClient,
        request: Request
    ): Response = suspendCancellableCoroutine { cont ->
        val call = httpClient.newCall(request)
        cont.invokeOnCancellation {
            try {
                call.cancel()
            } catch (_: Throwable) {
            }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    try {
                        response.close()
                    } catch (_: Throwable) {
                    }
                }
            }
        })
    }

    /**
     * Fetches a single paginated slice of tracks directly from Plex Media Server using
     * `X-Plex-Container-Start` and `X-Plex-Container-Size`, matching Plexamp's library browser.
     */
    open suspend fun fetchTracksPage(
        serverUrl: String,
        token: String,
        sectionId: String,
        start: Int = 0,
        pageSize: Int = 100
    ): PlexPagedTracksResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        val safeStart = start.coerceAtLeast(0)
        val safeSize = pageSize.coerceIn(10, 250)
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanSection.isBlank()) {
            return@withContext PlexPagedTracksResult(emptyList(), 0, false)
        }
        try {
            val url = "$cleanUrl/library/sections/$cleanSection/all?type=10&sort=titleSort:asc&excludeFields=summary,lyrics&X-Plex-Container-Start=$safeStart&X-Plex-Container-Size=$safeSize"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Container-Start", safeStart.toString())
                .header("X-Plex-Container-Size", safeSize.toString())
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            executeCallCancellable(probeClient, request).use { response ->
                if (!response.isSuccessful) {
                    return@use PlexPagedTracksResult(emptyList(), 0, false)
                }
                val charStream = response.body?.charStream()
                    ?: return@use PlexPagedTracksResult(emptyList(), 0, false)
                val parsed = parseTracksStreaming(charStream, cleanUrl, cleanToken, safeStart)
                val total = if (parsed.totalSize >= 0) parsed.totalSize else (safeStart + parsed.items.size)
                val hasMore = parsed.items.isNotEmpty() && (safeStart + parsed.items.size) < total
                PlexPagedTracksResult(
                    items = parsed.items,
                    totalSize = total,
                    hasMore = hasMore
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PlexPagedTracksResult(emptyList(), 0, false)
        }
    }

    /**
     * Searches tracks across the Plex Media Server using Plexamp's fast, cancellable endpoints:
     * - Page 0 combines `/hubs/search` (cross-field relevance search across title, artist, album)
     *   with paginated `/library/sections/{sectionId}/all?type=10&title=...`.
     * - Subsequent pages (`start > 0`) stream additional pages via `X-Plex-Container-Start` / `Size`.
     */
    open suspend fun searchTracksOnServer(
        serverUrl: String,
        token: String,
        sectionId: String,
        query: String,
        start: Int = 0,
        pageSize: Int = 100
    ): PlexPagedTracksResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        val cleanQuery = query.trim()
        val safeStart = start.coerceAtLeast(0)
        val safeSize = pageSize.coerceIn(10, 200)
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanQuery.isBlank()) {
            return@withContext PlexPagedTracksResult(emptyList(), 0, false)
        }
        val encodedQuery = java.net.URLEncoder.encode(cleanQuery, "UTF-8")

        try {
            coroutineScope {
                val hubJob: kotlinx.coroutines.Deferred<List<Track>>? = if (safeStart == 0) {
                    async<List<Track>>(Dispatchers.IO) {
                        val sectionSuffix = if (cleanSection.isNotBlank()) "&sectionId=$cleanSection" else ""
                        val hubUrl = "$cleanUrl/hubs/search?query=$encodedQuery&limit=$safeSize$sectionSuffix&excludeFields=summary,lyrics"
                        val request = Request.Builder()
                            .url(hubUrl)
                            .header("X-Plex-Token", cleanToken)
                            .header("Accept", "application/json")
                            .header("X-Plex-Client-Identifier", clientIdentifier)
                            .build()
                        try {
                            executeCallCancellable(probeClient, request).use { response ->
                                if (!response.isSuccessful) return@use emptyList<Track>()
                                val charStream = response.body?.charStream() ?: return@use emptyList<Track>()
                                parseHubSearchTracks(charStream, cleanUrl, cleanToken)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                } else null

                val titleJob: kotlinx.coroutines.Deferred<PlexPagedTracksResult>? = if (cleanSection.isNotBlank()) {
                    async(Dispatchers.IO) {
                        fetchFilteredTracksPage(
                            cleanUrl, cleanToken, cleanSection,
                            filterParam = "title=$encodedQuery",
                            start = safeStart,
                            pageSize = safeSize
                        )
                    }
                } else null

                val hubTracks = hubJob?.await().orEmpty()
                val titlePage = titleJob?.await() ?: PlexPagedTracksResult(emptyList(), 0, false)

                val merged = LinkedHashMap<String, Track>()
                fun addAllUnique(list: List<Track>) {
                    for (trk in list) {
                        val key = trk.ratingKey.ifBlank { trk.id }
                        if (key.isNotBlank()) {
                            merged.putIfAbsent(key, trk)
                        }
                    }
                }
                // Preserve Plex /hubs/search top relevance first on page 0, then section title matches
                addAllUnique(hubTracks)
                addAllUnique(titlePage.items)

                val items = merged.values.toList()
                val hasMore = titlePage.hasMore
                val estimatedTotal = maxOf(
                    safeStart + items.size,
                    titlePage.totalSize
                )
                PlexPagedTracksResult(
                    items = items,
                    totalSize = estimatedTotal,
                    hasMore = hasMore
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PlexPagedTracksResult(emptyList(), 0, false)
        }
    }

    private suspend fun fetchFilteredTracksPage(
        cleanUrl: String,
        cleanToken: String,
        cleanSection: String,
        filterParam: String,
        start: Int,
        pageSize: Int
    ): PlexPagedTracksResult {
        val url = "$cleanUrl/library/sections/$cleanSection/all?type=10&$filterParam&sort=titleSort:asc&excludeFields=summary,lyrics&X-Plex-Container-Start=$start&X-Plex-Container-Size=$pageSize"
        val request = Request.Builder()
            .url(url)
            .header("X-Plex-Token", cleanToken)
            .header("X-Plex-Container-Start", start.toString())
            .header("X-Plex-Container-Size", pageSize.toString())
            .header("Accept", "application/json")
            .header("X-Plex-Client-Identifier", clientIdentifier)
            .build()
        return try {
            executeCallCancellable(probeClient, request).use { response ->
                if (!response.isSuccessful) return@use PlexPagedTracksResult(emptyList(), 0, false)
                val charStream = response.body?.charStream()
                    ?: return@use PlexPagedTracksResult(emptyList(), 0, false)
                val parsed = parseTracksStreaming(charStream, cleanUrl, cleanToken, start)
                val total = if (parsed.totalSize >= 0) parsed.totalSize else (start + parsed.items.size)
                val hasMore = parsed.items.isNotEmpty() && (start + parsed.items.size) < total
                PlexPagedTracksResult(parsed.items, total, hasMore)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PlexPagedTracksResult(emptyList(), 0, false)
        }
    }

    private fun parseHubSearchTracks(
        charStream: Reader,
        cleanUrl: String,
        cleanToken: String
    ): List<Track> {
        val items = ArrayList<Track>()
        var indexCounter = 0
        JsonReader(charStream).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return items
            reader.beginObject()
            while (reader.hasNext()) {
                val rootName = reader.nextName()
                if (rootName == "MediaContainer" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        if (reader.nextName() == "Hub" && reader.peek() == JsonToken.BEGIN_ARRAY) {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    var hubType = ""
                                    val hubTracks = ArrayList<Track>()
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "type" -> hubType = nextStringSafe(reader)
                                            "Metadata" -> {
                                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                                    reader.beginArray()
                                                    while (reader.hasNext()) {
                                                        indexCounter++
                                                        parseSingleTrack(reader, cleanUrl, cleanToken, indexCounter)?.let {
                                                            hubTracks.add(it)
                                                        }
                                                    }
                                                    reader.endArray()
                                                } else {
                                                    reader.skipValue()
                                                }
                                            }
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                    if (hubType.equals("track", ignoreCase = true)) {
                                        items.addAll(hubTracks)
                                    }
                                } else {
                                    reader.skipValue()
                                }
                            }
                            reader.endArray()
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endObject()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return items
    }

    data class PlexLibrarySearchResult(
        val tracks: List<Track> = emptyList(),
        val albums: List<Album> = emptyList(),
        val artists: List<Artist> = emptyList()
    )

    /**
     * Queries Plex `/hubs/search` across the entire server library and extracts matching
     * tracks, albums, and artists in a single fast streaming pass.
     */
    open suspend fun searchLibraryHubsOnServer(
        serverUrl: String,
        token: String,
        sectionId: String,
        query: String,
        limit: Int = 80
    ): PlexLibrarySearchResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        val cleanQuery = query.trim()
        val safeLimit = limit.coerceIn(10, 150)
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanQuery.isBlank()) {
            return@withContext PlexLibrarySearchResult()
        }
        val encodedQuery = java.net.URLEncoder.encode(cleanQuery, "UTF-8")
        val sectionSuffix = if (cleanSection.isNotBlank()) "&sectionId=$cleanSection" else ""
        val hubUrl = "$cleanUrl/hubs/search?query=$encodedQuery&limit=$safeLimit$sectionSuffix&excludeFields=summary,lyrics"
        val request = Request.Builder()
            .url(hubUrl)
            .header("X-Plex-Token", cleanToken)
            .header("Accept", "application/json")
            .header("X-Plex-Client-Identifier", clientIdentifier)
            .build()
        try {
            executeCallCancellable(probeClient, request).use { response ->
                if (!response.isSuccessful) return@use PlexLibrarySearchResult()
                val charStream = response.body?.charStream() ?: return@use PlexLibrarySearchResult()
                parseHubSearchAll(charStream, cleanUrl, cleanToken)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PlexLibrarySearchResult()
        }
    }

    /**
     * Searches albums directly on Plex Media Server across the entire library using `/hubs/search`
     * combined with section `type=9&title=` matching.
     */
    open suspend fun searchAlbumsOnServer(
        serverUrl: String,
        token: String,
        sectionId: String,
        query: String,
        limit: Int = 80
    ): List<Album> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        val cleanQuery = query.trim()
        val safeLimit = limit.coerceIn(10, 150)
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanQuery.isBlank()) {
            return@withContext emptyList()
        }
        val encodedQuery = java.net.URLEncoder.encode(cleanQuery, "UTF-8")
        try {
            coroutineScope {
                val hubDeferred = async(Dispatchers.IO) {
                    searchLibraryHubsOnServer(cleanUrl, cleanToken, cleanSection, cleanQuery, safeLimit).albums
                }
                val sectionDeferred = if (cleanSection.isNotBlank()) {
                    async<List<Album>>(Dispatchers.IO) {
                        val url = "$cleanUrl/library/sections/$cleanSection/all?type=9&title=$encodedQuery&excludeFields=summary&X-Plex-Container-Start=0&X-Plex-Container-Size=$safeLimit"
                        val req = Request.Builder()
                            .url(url)
                            .header("X-Plex-Token", cleanToken)
                            .header("Accept", "application/json")
                            .header("X-Plex-Client-Identifier", clientIdentifier)
                            .build()
                        try {
                            executeCallCancellable(probeClient, req).use { resp ->
                                if (!resp.isSuccessful) return@use emptyList<Album>()
                                val stream = resp.body?.charStream() ?: return@use emptyList<Album>()
                                parseAlbumsStreaming(stream, cleanUrl, cleanToken).items
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                } else null

                val merged = LinkedHashMap<String, Album>()
                for (alb in hubDeferred.await()) {
                    val key = alb.ratingKey.ifBlank { alb.id }
                    if (key.isNotBlank()) merged.putIfAbsent(key, alb)
                }
                for (alb in sectionDeferred?.await().orEmpty()) {
                    val key = alb.ratingKey.ifBlank { alb.id }
                    if (key.isNotBlank()) merged.putIfAbsent(key, alb)
                }
                merged.values.toList()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Searches artists directly on Plex Media Server across the entire library using `/hubs/search`
     * combined with section `type=8&title=` matching.
     */
    open suspend fun searchArtistsOnServer(
        serverUrl: String,
        token: String,
        sectionId: String,
        query: String,
        limit: Int = 80
    ): List<Artist> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanSection = sectionId.trim()
        val cleanQuery = query.trim()
        val safeLimit = limit.coerceIn(10, 150)
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanQuery.isBlank()) {
            return@withContext emptyList()
        }
        val encodedQuery = java.net.URLEncoder.encode(cleanQuery, "UTF-8")
        try {
            coroutineScope {
                val hubDeferred = async(Dispatchers.IO) {
                    searchLibraryHubsOnServer(cleanUrl, cleanToken, cleanSection, cleanQuery, safeLimit).artists
                }
                val sectionDeferred = if (cleanSection.isNotBlank()) {
                    async<List<Artist>>(Dispatchers.IO) {
                        val url = "$cleanUrl/library/sections/$cleanSection/all?type=8&title=$encodedQuery&excludeFields=summary&X-Plex-Container-Start=0&X-Plex-Container-Size=$safeLimit"
                        val req = Request.Builder()
                            .url(url)
                            .header("X-Plex-Token", cleanToken)
                            .header("Accept", "application/json")
                            .header("X-Plex-Client-Identifier", clientIdentifier)
                            .build()
                        try {
                            executeCallCancellable(probeClient, req).use { resp ->
                                if (!resp.isSuccessful) return@use emptyList<Artist>()
                                val stream = resp.body?.charStream() ?: return@use emptyList<Artist>()
                                parseArtistsStreaming(stream, cleanUrl, cleanToken).items
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                } else null

                val merged = LinkedHashMap<String, Artist>()
                for (art in hubDeferred.await()) {
                    val key = art.ratingKey.ifBlank { art.id }
                    if (key.isNotBlank()) merged.putIfAbsent(key, art)
                }
                for (art in sectionDeferred?.await().orEmpty()) {
                    val key = art.ratingKey.ifBlank { art.id }
                    if (key.isNotBlank()) merged.putIfAbsent(key, art)
                }
                merged.values.toList()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseHubSearchAll(
        charStream: Reader,
        cleanUrl: String,
        cleanToken: String
    ): PlexLibrarySearchResult {
        val tracks = ArrayList<Track>()
        val albums = ArrayList<Album>()
        val artists = ArrayList<Artist>()
        var trackIndexCounter = 0
        JsonReader(charStream).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return PlexLibrarySearchResult()
            reader.beginObject()
            while (reader.hasNext()) {
                val rootName = reader.nextName()
                if (rootName == "MediaContainer" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        if (reader.nextName() == "Hub" && reader.peek() == JsonToken.BEGIN_ARRAY) {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    var hubType = ""
                                    val hubTracks = ArrayList<Track>()
                                    val hubAlbums = ArrayList<Album>()
                                    val hubArtists = ArrayList<Artist>()
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "type" -> hubType = nextStringSafe(reader)
                                            "Metadata" -> {
                                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                                    reader.beginArray()
                                                    while (reader.hasNext()) {
                                                        when {
                                                            hubType.equals("track", ignoreCase = true) -> {
                                                                trackIndexCounter++
                                                                parseSingleTrack(reader, cleanUrl, cleanToken, trackIndexCounter)?.let { hubTracks.add(it) }
                                                            }
                                                            hubType.equals("album", ignoreCase = true) -> {
                                                                parseSingleAlbum(reader, cleanUrl, cleanToken)?.let { hubAlbums.add(it) }
                                                            }
                                                            hubType.equals("artist", ignoreCase = true) -> {
                                                                parseSingleArtist(reader, cleanUrl, cleanToken)?.let { hubArtists.add(it) }
                                                            }
                                                            else -> reader.skipValue()
                                                        }
                                                    }
                                                    reader.endArray()
                                                } else {
                                                    reader.skipValue()
                                                }
                                            }
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                    if (hubTracks.isNotEmpty()) tracks.addAll(hubTracks)
                                    if (hubAlbums.isNotEmpty()) albums.addAll(hubAlbums)
                                    if (hubArtists.isNotEmpty()) artists.addAll(hubArtists)
                                } else {
                                    reader.skipValue()
                                }
                            }
                            reader.endArray()
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endObject()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return PlexLibrarySearchResult(
            tracks = tracks.distinctBy { it.ratingKey.ifBlank { it.id } },
            albums = albums.distinctBy { it.ratingKey.ifBlank { it.id } },
            artists = artists.distinctBy { it.ratingKey.ifBlank { it.id } }
        )
    }

    /**
     * Fast incremental delta sync for tracks in a Plex library section:
     * Queries tracks ordered by `addedAt:desc` (newest additions first) so newly added music on
     * the Plex server is picked up on the very first page without scanning the entire catalog.
     *
     * Stops paging early as soon as we have accounted for the server's reported total track count
     * and reached tracks already indexed at or before [sinceAddedAt].
     */
    open suspend fun getDeltaTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        sinceAddedAt: Long,
        existingRatingKeys: Set<String>,
        pageSize: Int = 250,
        onDeltaBatch: (suspend (deltaBatch: List<Track>, totalNewSoFar: Int, serverTotalCount: Int) -> Unit)? = null
    ): DeltaTrackSyncResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val discoveredNew = LinkedHashMap<String, Track>()
        var knownTotalSize = -1
        var reachedWatermark = false

        try {
            var start = 0
            var consecutiveKnownOldTracks = 0
            val seenPageKeys = HashSet<String>()
            var useSortedQuery = true

            while (true) {
                currentCoroutineContext().ensureActive()
                val sortParam = if (useSortedQuery) "&sort=addedAt:desc" else ""
                val url = "$cleanUrl/library/sections/$sectionId/all?type=10$sortParam&excludeFields=summary,lyrics&X-Plex-Container-Start=$start&X-Plex-Container-Size=$pageSize"
                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("X-Plex-Container-Start", start.toString())
                    .header("X-Plex-Container-Size", pageSize.toString())
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()

                var batchItems: List<Track> = emptyList()
                var batchTotalSize = -1
                var requestSucceeded = false

                for (attempt in 1..3) {
                    currentCoroutineContext().ensureActive()
                    try {
                        client.newCall(request).execute().use { response ->
                            if (response.isSuccessful) {
                                val charStream = response.body?.charStream()
                                if (charStream != null) {
                                    val parsed = parseTracksStreaming(charStream, cleanUrl, cleanToken, start)
                                    batchItems = parsed.items
                                    batchTotalSize = parsed.totalSize
                                    requestSucceeded = true
                                }
                            }
                        }
                        if (requestSucceeded) break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        if (attempt < 3) delay(400L * attempt)
                    }
                }

                // If server rejected sort=addedAt:desc on page 0 (or returned empty despite non-zero section), retry once unsorted
                if (start == 0 && useSortedQuery && (!requestSucceeded || (batchItems.isEmpty() && batchTotalSize != 0))) {
                    useSortedQuery = false
                    continue
                }

                if (!requestSucceeded) {
                    reachedWatermark = false
                    break
                }
                if (batchItems.isEmpty()) {
                    // Reached end of section track stream
                    if (start > 0 || knownTotalSize == 0) {
                        reachedWatermark = true
                    }
                    break
                }

                if (batchTotalSize > knownTotalSize) {
                    knownTotalSize = batchTotalSize
                }

                val seenBeforePage = seenPageKeys.size
                val newlyDiscoveredInPage = ArrayList<Track>()
                for (track in batchItems) {
                    seenPageKeys.add(track.ratingKey)
                    val isMissingFromLocal = !existingRatingKeys.contains(track.ratingKey)
                    val isNewerThanWatermark = sinceAddedAt > 0L && track.addedAt > sinceAddedAt
                    if ((isMissingFromLocal || isNewerThanWatermark) && !discoveredNew.containsKey(track.ratingKey)) {
                        discoveredNew[track.ratingKey] = track
                        newlyDiscoveredInPage.add(track)
                        consecutiveKnownOldTracks = 0
                    } else if (!isMissingFromLocal && (sinceAddedAt == 0L || track.addedAt <= sinceAddedAt)) {
                        consecutiveKnownOldTracks++
                    }
                }

                val uniqueNewKeysCount = discoveredNew.count { !existingRatingKeys.contains(it.key) }
                val totalAccountedFor = existingRatingKeys.size + uniqueNewKeysCount
                val effectiveServerTotal = if (knownTotalSize > 0) {
                    knownTotalSize.coerceAtLeast(totalAccountedFor)
                } else {
                    totalAccountedFor
                }

                if (onDeltaBatch != null && (newlyDiscoveredInPage.isNotEmpty() || start > 0)) {
                    onDeltaBatch(newlyDiscoveredInPage, discoveredNew.size, effectiveServerTotal)
                }

                start += batchItems.size

                // Allow early watermark exit when total count is satisfied, OR when we have scanned at least 2 full pages
                // of consecutive known old tracks and local + new tracks already account for >= 95% of knownTotalSize
                val countSatisfied = knownTotalSize > 0 && totalAccountedFor >= knownTotalSize
                val deepWatermarkSatisfied = useSortedQuery &&
                    knownTotalSize > 0 &&
                    consecutiveKnownOldTracks >= (pageSize * 2).coerceAtLeast(100) &&
                    totalAccountedFor >= (knownTotalSize * 95) / 100
                val passedWatermark = (sinceAddedAt > 0L && consecutiveKnownOldTracks >= 8) ||
                    (newlyDiscoveredInPage.isEmpty() && existingRatingKeys.isNotEmpty())

                if ((countSatisfied && passedWatermark) || deepWatermarkSatisfied) {
                    reachedWatermark = true
                    break
                }

                if (seenPageKeys.size == seenBeforePage) {
                    reachedWatermark = countSatisfied || deepWatermarkSatisfied || batchItems.size < pageSize
                    break
                }
                if (knownTotalSize > 0 && start >= knownTotalSize) {
                    reachedWatermark = true
                    break
                }
                if (knownTotalSize <= 0 && batchItems.size < pageSize) {
                    reachedWatermark = true
                    break
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }

        val uniqueNewCount = discoveredNew.count { !existingRatingKeys.contains(it.key) }
        val accountedTotal = existingRatingKeys.size + uniqueNewCount
        val finalTotal = when {
            knownTotalSize <= 0 -> accountedTotal
            reachedWatermark && accountedTotal >= (knownTotalSize * 95) / 100 -> minOf(knownTotalSize, accountedTotal)
            else -> knownTotalSize
        }
        DeltaTrackSyncResult(
            newOrUpdatedTracks = discoveredNew.values.toList(),
            serverTotalTracks = finalTotal,
            reachedWatermark = reachedWatermark
        )
    }

    /**
     * Scans and streams ALL tracks from a Plex library section (or album/artist) using
     * low-memory streaming JsonReader and multi-page pagination with retry resilience.
     *
     * Calls [onBatchStep] with each newly scanned batch of tracks along with the running count
     * and total estimated count so the caller can index batches into Room SQLite in real time.
     */
    open suspend fun getTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        albumRatingKey: String? = null,
        artistRatingKey: String? = null,
        pageSize: Int = 500,
        onBatchLoaded: (suspend (loadedTracks: List<Track>, totalCount: Int) -> Unit)? = null,
        onBatchStep: (suspend (newBatch: List<Track>, loadedCount: Int, totalCount: Int) -> Unit)? = null
    ): List<Track> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val allTracks = LinkedHashMap<String, Track>()
        lastTrackScanWasPartial = false
        try {
            var start = 0
            var knownTotalSize = -1
            var activePageSize = pageSize.coerceAtLeast(50)

            while (true) {
                currentCoroutineContext().ensureActive()
                val url = when {
                    albumRatingKey != null -> {
                        "$cleanUrl/library/metadata/$albumRatingKey/children?excludeFields=summary,lyrics&X-Plex-Container-Start=$start&X-Plex-Container-Size=$activePageSize"
                    }
                    artistRatingKey != null -> {
                        "$cleanUrl/library/sections/$sectionId/all?type=10&grandparentRatingKey=$artistRatingKey&excludeFields=summary,lyrics&X-Plex-Container-Start=$start&X-Plex-Container-Size=$activePageSize"
                    }
                    sectionId == "all" -> {
                        "$cleanUrl/library/all?type=10&excludeFields=summary,lyrics&X-Plex-Container-Start=$start&X-Plex-Container-Size=$activePageSize"
                    }
                    else -> {
                        "$cleanUrl/library/sections/$sectionId/all?type=10&excludeFields=summary,lyrics&X-Plex-Container-Start=$start&X-Plex-Container-Size=$activePageSize"
                    }
                }

                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("X-Plex-Container-Start", start.toString())
                    .header("X-Plex-Container-Size", activePageSize.toString())
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .build()

                var batchItems: List<Track> = emptyList()
                var batchTotalSize = -1
                var requestSucceeded = false

                // Retry up to 3 times on transient network timeouts during large library scans
                for (attempt in 1..3) {
                    currentCoroutineContext().ensureActive()
                    try {
                        client.newCall(request).execute().use { response ->
                            if (response.isSuccessful) {
                                val charStream = response.body?.charStream()
                                if (charStream != null) {
                                    val parsed = parseTracksStreaming(charStream, cleanUrl, cleanToken, start)
                                    batchItems = parsed.items
                                    batchTotalSize = parsed.totalSize
                                    requestSucceeded = true
                                }
                            }
                        }
                        if (requestSucceeded) break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        if (attempt < 3) {
                            delay(500L * attempt)
                        }
                    }
                }

                // If a large page timed out, step down to a smaller page size and retry once
                if (!requestSucceeded && activePageSize > 150) {
                    activePageSize = 150
                    continue
                }

                if (!requestSucceeded) {
                    lastTrackScanWasPartial = true
                    break
                }
                if (batchItems.isEmpty()) break

                if (batchTotalSize > knownTotalSize) {
                    knownTotalSize = batchTotalSize
                }

                val sizeBefore = allTracks.size
                val newlyDiscovered = ArrayList<Track>(batchItems.size)
                for (track in batchItems) {
                    if (!allTracks.containsKey(track.ratingKey)) {
                        newlyDiscovered.add(track)
                    }
                    allTracks[track.ratingKey] = track
                }

                val newlyAddedCount = allTracks.size - sizeBefore
                start += batchItems.size

                val estimatedTotal = if (knownTotalSize > 0) {
                    knownTotalSize.coerceAtLeast(allTracks.size)
                } else {
                    allTracks.size
                }

                // Stream chunks of 500 to the callback even if the server returned a giant single page
                if (newlyDiscovered.isNotEmpty()) {
                    if (onBatchStep != null) {
                        val chunks = newlyDiscovered.chunked(500)
                        var runningCount = sizeBefore
                        for (chunk in chunks) {
                            runningCount += chunk.size
                            onBatchStep(chunk, runningCount, estimatedTotal.coerceAtLeast(runningCount))
                        }
                    }
                    if (onBatchLoaded != null) {
                        onBatchLoaded(allTracks.values.toList(), estimatedTotal)
                    }
                }

                // Stop conditions:
                // 1. No new unique tracks were added (e.g. server ignored X-Plex-Container-Start and returned the entire list on page 1)
                if (newlyAddedCount <= 0) break
                // 2. Album children endpoint returns all tracks in one call
                if (albumRatingKey != null) break
                // 3. Reached or exceeded the server's reported totalSize
                if (knownTotalSize > 0 && start >= knownTotalSize) break
            }

            if (albumRatingKey == null && knownTotalSize > 0 && allTracks.size < (knownTotalSize * 98) / 100) {
                lastTrackScanWasPartial = true
            }

            allTracks.values.toList()
        } catch (ce: CancellationException) {
            lastTrackScanWasPartial = true
            throw ce
        } catch (t: Throwable) {
            lastTrackScanWasPartial = true
            allTracks.values.toList()
        }
    }

    private data class StreamingResult<T>(
        val items: List<T>,
        val totalSize: Int
    )

    private fun parseArtistsStreaming(
        charStream: Reader,
        cleanUrl: String,
        cleanToken: String
    ): StreamingResult<Artist> {
        val items = ArrayList<Artist>()
        var totalSize = -1
        JsonReader(charStream).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return StreamingResult(items, totalSize)
            reader.beginObject()
            while (reader.hasNext()) {
                val rootName = reader.nextName()
                if (rootName == "MediaContainer" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "totalSize" -> totalSize = nextIntSafe(reader, -1)
                            "Metadata", "Directory" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        parseSingleArtist(reader, cleanUrl, cleanToken)?.let { items.add(it) }
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return StreamingResult(items, totalSize)
    }

    private fun parseSingleArtist(
        reader: JsonReader,
        cleanUrl: String,
        cleanToken: String
    ): Artist? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var ratingKey = ""
        var key = ""
        var name = ""
        var thumb = ""
        var art = ""
        var childCount = 1
        var leafCount = 0
        var userRating = 0f

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "ratingKey" -> ratingKey = nextStringSafe(reader)
                "key" -> key = nextStringSafe(reader)
                "title" -> name = nextStringSafe(reader)
                "thumb" -> thumb = nextStringSafe(reader)
                "art" -> art = nextStringSafe(reader)
                "childCount" -> childCount = nextIntSafe(reader, 1)
                "leafCount" -> leafCount = nextIntSafe(reader, 0)
                "userRating" -> {
                    val parsed = nextStringSafe(reader).toFloatOrNull() ?: 0f
                    userRating = com.example.model.PlexRating.normalizePlexRating(parsed)
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (ratingKey.isEmpty() && name.isEmpty()) return null
        val effectiveKey = ratingKey.ifEmpty {
            key.trim('/').substringAfterLast('/').ifEmpty { name }
        }
        val chosenThumb = thumb.ifEmpty { art }
        val thumbUrl = when {
            chosenThumb.isEmpty() -> ""
            chosenThumb.startsWith("http://") || chosenThumb.startsWith("https://") -> chosenThumb
            else -> "$cleanUrl$chosenThumb?X-Plex-Token=$cleanToken"
        }
        return Artist(
            id = effectiveKey,
            ratingKey = effectiveKey,
            name = name.ifEmpty { "Unknown Artist" },
            thumbUrl = thumbUrl,
            bio = "",
            albumCount = childCount.coerceAtLeast(1),
            trackCount = leafCount,
            userRating = userRating
        )
    }

    private fun parseAlbumsStreaming(
        charStream: Reader,
        cleanUrl: String,
        cleanToken: String
    ): StreamingResult<Album> {
        val items = ArrayList<Album>()
        var totalSize = -1
        JsonReader(charStream).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return StreamingResult(items, totalSize)
            reader.beginObject()
            while (reader.hasNext()) {
                val rootName = reader.nextName()
                if (rootName == "MediaContainer" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "totalSize" -> totalSize = nextIntSafe(reader, -1)
                            "Metadata", "Directory" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        parseSingleAlbum(reader, cleanUrl, cleanToken)?.let { items.add(it) }
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return StreamingResult(items, totalSize)
    }

    private fun parseSingleAlbum(
        reader: JsonReader,
        cleanUrl: String,
        cleanToken: String
    ): Album? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var ratingKey = ""
        var key = ""
        var title = ""
        var parentTitle = ""
        var grandparentTitle = ""
        var year = 0
        var thumb = ""
        var parentThumb = ""
        var art = ""
        var leafCount = 0
        var childCount = 0
        var genre = "Music"
        var addedAt = 0L
        var lastViewedAt = 0L
        var userRating = 0f

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "ratingKey" -> ratingKey = nextStringSafe(reader)
                "key" -> key = nextStringSafe(reader)
                "title" -> title = nextStringSafe(reader)
                "parentTitle" -> parentTitle = nextStringSafe(reader)
                "grandparentTitle" -> grandparentTitle = nextStringSafe(reader)
                "year" -> year = nextIntSafe(reader, 0)
                "thumb" -> thumb = nextStringSafe(reader)
                "parentThumb" -> parentThumb = nextStringSafe(reader)
                "art" -> art = nextStringSafe(reader)
                "leafCount" -> leafCount = nextIntSafe(reader, 0)
                "childCount" -> childCount = nextIntSafe(reader, 0)
                "genre" -> genre = nextStringSafe(reader, "Music")
                "Genre" -> {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "tag" -> {
                                            val tag = nextStringSafe(reader)
                                            if (tag.isNotEmpty() && genre == "Music") {
                                                genre = tag
                                            }
                                        }
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endArray()
                    } else {
                        reader.skipValue()
                    }
                }
                "addedAt" -> addedAt = nextLongSafe(reader, 0L)
                "lastViewedAt" -> lastViewedAt = nextLongSafe(reader, 0L)
                "userRating" -> {
                    val parsed = nextStringSafe(reader).toFloatOrNull() ?: 0f
                    userRating = com.example.model.PlexRating.normalizePlexRating(parsed)
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (ratingKey.isEmpty() && title.isEmpty()) return null
        val effectiveKey = ratingKey.ifEmpty {
            key.trim('/').substringAfterLast('/').ifEmpty { "$title-$parentTitle" }
        }
        val artist = parentTitle.ifEmpty { grandparentTitle.ifEmpty { "Unknown Artist" } }
        val chosenThumb = thumb.ifEmpty { parentThumb.ifEmpty { art } }
        val thumbUrl = when {
            chosenThumb.isEmpty() -> ""
            chosenThumb.startsWith("http://") || chosenThumb.startsWith("https://") -> chosenThumb
            else -> "$cleanUrl$chosenThumb?X-Plex-Token=$cleanToken"
        }
        val trackCount = if (leafCount > 0) leafCount else childCount.coerceAtLeast(1)

        return Album(
            id = effectiveKey,
            ratingKey = effectiveKey,
            title = title.ifEmpty { "Unknown Album" },
            artist = artist,
            year = year,
            thumbUrl = thumbUrl,
            trackCount = trackCount,
            genre = genre,
            addedAt = addedAt,
            lastViewedAt = lastViewedAt,
            userRating = userRating
        )
    }

    private fun parseTracksStreaming(
        charStream: Reader,
        cleanUrl: String,
        cleanToken: String,
        startOffset: Int
    ): StreamingResult<Track> {
        val items = ArrayList<Track>()
        var totalSize = -1
        var indexCounter = startOffset
        JsonReader(charStream).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return StreamingResult(items, totalSize)
            reader.beginObject()
            while (reader.hasNext()) {
                val rootName = reader.nextName()
                if (rootName == "MediaContainer" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "totalSize" -> totalSize = nextIntSafe(reader, -1)
                            "size" -> {
                                val sz = nextIntSafe(reader, -1)
                                if (totalSize < 0) totalSize = sz
                            }
                            "Metadata" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        indexCounter++
                                        parseSingleTrack(reader, cleanUrl, cleanToken, indexCounter)?.let {
                                            items.add(it)
                                        }
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return StreamingResult(items, totalSize)
    }

    private fun parseSingleTrack(
        reader: JsonReader,
        cleanUrl: String,
        cleanToken: String,
        defaultIndex: Int,
        onPlaylistItemId: ((String) -> Unit)? = null
    ): Track? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }

        var ratingKey = ""
        var parentRatingKey = ""
        var title = ""
        var grandparentTitle = ""
        var originalTitle = ""
        var parentTitle = ""
        var durationMs = 180000L
        var trackIndex = defaultIndex
        var year = 0
        var addedAt = 0L
        var lastViewedAt = 0L
        var viewCount = 0
        var thumb = ""
        var parentThumb = ""
        var art = ""
        var grandparentArt = ""
        var grandparentThumb = ""
        var genre = "Music"
        var partKey = ""
        var fileSizeBytes = 0L
        var filePath = ""
        var audioCodec = ""
        var bitRateVal = 0
        var bitDepthVal = 0
        var samplingRateVal = 0
        var streamGainDb: Float? = null
        var streamAlbumGainDb: Float? = null
        var streamLoudnessLufs: Float? = null
        var streamPeakAmplitude: Float? = null
        var userRating = 0f

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "ratingKey" -> ratingKey = nextStringSafe(reader)
                "playlistItemID" -> {
                    val itemId = nextStringSafe(reader)
                    if (itemId.isNotEmpty()) onPlaylistItemId?.invoke(itemId)
                }
                "parentRatingKey" -> parentRatingKey = nextStringSafe(reader)
                "title" -> title = nextStringSafe(reader)
                "grandparentTitle" -> grandparentTitle = nextStringSafe(reader)
                "originalTitle" -> originalTitle = nextStringSafe(reader)
                "parentTitle" -> parentTitle = nextStringSafe(reader)
                "duration" -> durationMs = nextLongSafe(reader, 180000L)
                "index" -> trackIndex = nextIntSafe(reader, defaultIndex)
                "year" -> year = nextIntSafe(reader, 0)
                "addedAt" -> addedAt = nextLongSafe(reader, 0L)
                "lastViewedAt" -> lastViewedAt = nextLongSafe(reader, 0L)
                "viewCount" -> viewCount = nextIntSafe(reader, 0)
                "userRating" -> {
                    val parsed = nextStringSafe(reader).toFloatOrNull() ?: 0f
                    userRating = com.example.model.PlexRating.normalizePlexRating(parsed)
                }
                "thumb" -> thumb = nextStringSafe(reader)
                "parentThumb" -> parentThumb = nextStringSafe(reader)
                "art" -> art = nextStringSafe(reader)
                "grandparentArt" -> grandparentArt = nextStringSafe(reader)
                "grandparentThumb" -> grandparentThumb = nextStringSafe(reader)
                "genre" -> genre = nextStringSafe(reader, "Music")
                "Media" -> {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "audioCodec" -> audioCodec = nextStringSafe(reader, "mp3").uppercase()
                                        "bitrate" -> bitRateVal = nextIntSafe(reader, 320)
                                        "bitDepth" -> bitDepthVal = nextIntSafe(reader, 0)
                                        "samplingRate" -> samplingRateVal = nextIntSafe(reader, 0)
                                        "Part" -> {
                                            if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                                reader.beginArray()
                                                while (reader.hasNext()) {
                                                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                                        reader.beginObject()
                                                        while (reader.hasNext()) {
                                                            when (reader.nextName()) {
                                                                "key" -> {
                                                                    val k = nextStringSafe(reader)
                                                                    if (partKey.isEmpty() && k.isNotEmpty()) {
                                                                        partKey = k
                                                                    }
                                                                }
                                                                "size" -> {
                                                                    val sz = nextLongSafe(reader, 0L)
                                                                    if (sz > fileSizeBytes) {
                                                                        fileSizeBytes = sz
                                                                    }
                                                                }
                                                                "file" -> {
                                                                    val fp = nextStringSafe(reader)
                                                                    if (filePath.isEmpty() && fp.isNotEmpty()) {
                                                                        filePath = fp
                                                                    }
                                                                }
                                                                "Stream" -> {
                                                                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                                                        reader.beginArray()
                                                                        while (reader.hasNext()) {
                                                                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                                                                reader.beginObject()
                                                                                while (reader.hasNext()) {
                                                                                    when (reader.nextName()) {
                                                                                        "bitDepth" -> {
                                                                                            val bd = nextIntSafe(reader, 0)
                                                                                            if (bd > 0) bitDepthVal = bd
                                                                                        }
                                                                                        "samplingRate" -> {
                                                                                            val sr = nextIntSafe(reader, 0)
                                                                                            if (sr > 0) samplingRateVal = sr
                                                                                        }
                                                                                        "bitrate" -> {
                                                                                            val br = nextIntSafe(reader, 0)
                                                                                            if (bitRateVal <= 0 && br > 0) bitRateVal = br
                                                                                        }
                                                                                        "gain" -> {
                                                                                            val parsed = nextStringSafe(reader).toFloatOrNull()
                                                                                            if (parsed != null && parsed.isFinite()) streamGainDb = parsed
                                                                                        }
                                                                                        "albumGain" -> {
                                                                                            val parsed = nextStringSafe(reader).toFloatOrNull()
                                                                                            if (parsed != null && parsed.isFinite()) streamAlbumGainDb = parsed
                                                                                        }
                                                                                        "loudness" -> {
                                                                                            val parsed = nextStringSafe(reader).toFloatOrNull()
                                                                                            if (parsed != null && parsed.isFinite()) streamLoudnessLufs = parsed
                                                                                        }
                                                                                        "peak" -> {
                                                                                            val parsed = nextStringSafe(reader).toFloatOrNull()
                                                                                            if (parsed != null && parsed.isFinite()) streamPeakAmplitude = parsed
                                                                                        }
                                                                                        else -> reader.skipValue()
                                                                                    }
                                                                                }
                                                                                reader.endObject()
                                                                            } else {
                                                                                reader.skipValue()
                                                                            }
                                                                        }
                                                                        reader.endArray()
                                                                    } else {
                                                                        reader.skipValue()
                                                                    }
                                                                }
                                                                else -> reader.skipValue()
                                                            }
                                                        }
                                                        reader.endObject()
                                                    } else {
                                                        reader.skipValue()
                                                    }
                                                }
                                                reader.endArray()
                                            } else {
                                                reader.skipValue()
                                            }
                                        }
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endArray()
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (ratingKey.isEmpty() && title.isEmpty()) return null
        val effectiveKey = ratingKey.ifEmpty { "trk_$defaultIndex" }
        val artist = originalTitle.ifEmpty { grandparentTitle.ifEmpty { "Unknown Artist" } }
        val album = parentTitle.ifEmpty { "Unknown Album" }
        val chosenThumb = thumb.ifEmpty { parentThumb }
        val thumbUrl = when {
            chosenThumb.isEmpty() -> ""
            chosenThumb.startsWith("http://") || chosenThumb.startsWith("https://") -> chosenThumb
            else -> "$cleanUrl$chosenThumb?X-Plex-Token=$cleanToken"
        }
        val chosenArt = art.ifEmpty { grandparentArt.ifEmpty { grandparentThumb } }
        val artistThumbUrl = when {
            chosenArt.isEmpty() -> thumbUrl
            chosenArt.startsWith("http://") || chosenArt.startsWith("https://") -> chosenArt
            else -> "$cleanUrl$chosenArt?X-Plex-Token=$cleanToken"
        }

        val safePartKey = if (partKey.isNotEmpty()) Uri.encode(partKey, "/:") else ""

        val safeClientId = sanitizePlexHeader(
            clientIdentifier,
            com.example.data.local.PlexServerStorage.DEFAULT_FALLBACK_CLIENT_ID
        )
        val encodedDeviceName = Uri.encode(deviceName)
        val persistentSessionId = "${safeClientId}_media_session"
        val encodedKey = Uri.encode(effectiveKey)
        val universalTranscodeUrl = if (cleanUrl.isNotEmpty()) {
            "$cleanUrl/music/:/transcode/universal/start.mp3?path=%2Flibrary%2Fmetadata%2F$encodedKey&mediaIndex=0&partIndex=0&protocol=http&fastSeek=1&directPlay=0&directStream=1&maxAudioBitrate=320&audioCodec=mp3&session=$persistentSessionId&X-Plex-Session-Identifier=$persistentSessionId&X-Plex-Platform=Chrome&X-Plex-Product=Plex%20Web&X-Plex-Version=4.0&X-Plex-Device=Android&X-Plex-Device-Name=$encodedDeviceName&X-Plex-Token=$cleanToken&X-Plex-Client-Identifier=$safeClientId"
        } else {
            ""
        }

        val streamUrl = if (safePartKey.isNotEmpty() && cleanUrl.isNotEmpty()) {
            "$cleanUrl$safePartKey?X-Plex-Token=$cleanToken"
        } else {
            universalTranscodeUrl
        }

        val format = when {
            audioCodec == "FLAC" || audioCodec == "ALAC" || audioCodec == "WAV" -> "Lossless"
            audioCodec == "MP3" -> "MP3"
            audioCodec == "AAC" || audioCodec == "M4A" -> "AAC"
            audioCodec.isNotEmpty() -> audioCodec
            else -> "Direct Play"
        }
        val sampleRateKhzPart = if (samplingRateVal > 0) {
            val khz = samplingRateVal / 1000.0
            if (samplingRateVal % 1000 == 0) "${samplingRateVal / 1000} kHz" else String.format(java.util.Locale.US, "%.1f kHz", khz)
        } else ""
        val depthAndRatePrefix = when {
            bitDepthVal > 0 && sampleRateKhzPart.isNotEmpty() -> "${bitDepthVal}-bit / $sampleRateKhzPart • "
            bitDepthVal > 0 -> "${bitDepthVal}-bit • "
            sampleRateKhzPart.isNotEmpty() -> "$sampleRateKhzPart • "
            else -> ""
        }
        val baseBitrate = if (audioCodec.isNotEmpty() && bitRateVal > 0) {
            "$audioCodec • ${bitRateVal}kbps"
        } else if (audioCodec.isNotEmpty()) {
            audioCodec
        } else {
            ""
        }
        val bitrate = if (baseBitrate.isNotEmpty()) "$depthAndRatePrefix$baseBitrate" else depthAndRatePrefix.removeSuffix(" • ")

        val parsedTrack = Track(
            id = effectiveKey,
            ratingKey = effectiveKey,
            parentRatingKey = parentRatingKey,
            title = title.ifEmpty { "Track $defaultIndex" },
            artist = artist,
            album = album,
            durationMs = durationMs,
            streamUrl = streamUrl,
            thumbUrl = thumbUrl,
            artistThumbUrl = artistThumbUrl,
            year = year,
            genre = genre,
            bitrate = bitrate,
            format = format,
            trackIndex = trackIndex,
            lyrics = "",
            addedAt = addedAt,
            lastViewedAt = lastViewedAt,
            viewCount = viewCount,
            fileSizeBytes = fileSizeBytes,
            filePath = filePath,
            gainDb = streamGainDb,
            albumGainDb = streamAlbumGainDb,
            loudnessLufs = streamLoudnessLufs,
            peakAmplitude = streamPeakAmplitude,
            userRating = userRating
        )
        val detectedLang = com.example.data.player.SongLanguageDetector.detectLanguageCode(parsedTrack)
        return if (detectedLang.isNotBlank()) {
            parsedTrack.copy(languageCode = detectedLang)
        } else {
            parsedTrack
        }
    }

    private fun nextStringSafe(reader: JsonReader, defaultVal: String = ""): String {
        return try {
            when (reader.peek()) {
                JsonToken.STRING -> reader.nextString()
                JsonToken.NUMBER -> reader.nextString()
                JsonToken.BOOLEAN -> reader.nextBoolean().toString()
                JsonToken.NULL -> {
                    reader.nextNull()
                    defaultVal
                }
                else -> {
                    reader.skipValue()
                    defaultVal
                }
            }
        } catch (e: Exception) {
            try {
                reader.skipValue()
            } catch (_: Exception) {
            }
            defaultVal
        }
    }

    private fun nextIntSafe(reader: JsonReader, defaultVal: Int = 0): Int {
        return try {
            when (reader.peek()) {
                JsonToken.NUMBER -> {
                    val raw = reader.nextString()
                    raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt() ?: defaultVal
                }
                JsonToken.STRING -> {
                    val raw = reader.nextString()
                    raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt() ?: defaultVal
                }
                JsonToken.NULL -> {
                    reader.nextNull()
                    defaultVal
                }
                else -> {
                    reader.skipValue()
                    defaultVal
                }
            }
        } catch (e: Exception) {
            try {
                reader.skipValue()
            } catch (_: Exception) {
            }
            defaultVal
        }
    }

    private fun nextLongSafe(reader: JsonReader, defaultVal: Long = 0L): Long {
        return try {
            when (reader.peek()) {
                JsonToken.NUMBER -> {
                    val raw = reader.nextString()
                    raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong() ?: defaultVal
                }
                JsonToken.STRING -> {
                    val raw = reader.nextString()
                    raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong() ?: defaultVal
                }
                JsonToken.NULL -> {
                    reader.nextNull()
                    defaultVal
                }
                else -> {
                    reader.skipValue()
                    defaultVal
                }
            }
        } catch (e: Exception) {
            try {
                reader.skipValue()
            } catch (_: Exception) {
            }
            defaultVal
        }
    }

    // Plex.tv PIN OAuth Flow (strong=false generates a 4-character TV link code for plex.tv/link)
    open suspend fun createPlexPin(): PlexPin? = withContext(Dispatchers.IO) {
        try {
            val requestBody = "".toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("https://plex.tv/api/v2/pins?strong=false")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("X-Plex-Device-Name", deviceName)
                .header("X-Plex-Product", com.example.data.local.PlexServerStorage.PLEX_PRODUCT_NAME)
                .header("X-Plex-Version", com.example.data.local.PlexServerStorage.PLEX_APP_VERSION)
                .header("X-Plex-Platform", "Android")
                .header("X-Plex-Device", "Android")
                .header("Accept", "application/json")
                .post(requestBody)
                .build()

            plexTvClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    android.util.Log.w("PlexApiClient", "createPlexPin failed: HTTP ${response.code}")
                    return@withContext null
                }

                val json = JSONObject(response.body?.string().orEmpty())
                val token = if (json.isNull("authToken")) "" else json.optString("authToken", "")
                PlexPin(
                    id = json.getLong("id"),
                    code = json.getString("code"),
                    expiresIn = json.optInt("expiresIn", 900),
                    authToken = if (token.isNotEmpty() && token != "null") token else null
                )
            }
        } catch (e: Exception) {
            android.util.Log.w("PlexApiClient", "createPlexPin failed: ${e::class.java.simpleName}: ${e.message}")
            null
        }
    }

    open suspend fun checkPlexPin(pinId: Long, code: String = ""): PlexPin? = withContext(Dispatchers.IO) {
        try {
            val url = if (code.isNotEmpty()) {
                "https://plex.tv/api/v2/pins/$pinId?code=$code"
            } else {
                "https://plex.tv/api/v2/pins/$pinId"
            }
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("X-Plex-Device-Name", deviceName)
                .header("X-Plex-Product", com.example.data.local.PlexServerStorage.PLEX_PRODUCT_NAME)
                .header("X-Plex-Version", com.example.data.local.PlexServerStorage.PLEX_APP_VERSION)
                .header("X-Plex-Platform", "Android")
                .header("X-Plex-Device", "Android")
                .header("Accept", "application/json")
                .build()

            plexTvClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    android.util.Log.w("PlexApiClient", "checkPlexPin failed: HTTP ${response.code}")
                    return@withContext null
                }

                val json = JSONObject(response.body?.string().orEmpty())
                val token = if (json.isNull("authToken")) "" else json.optString("authToken", "")
                PlexPin(
                    id = json.getLong("id"),
                    code = json.getString("code"),
                    expiresIn = json.optInt("expiresIn", 900),
                    authToken = if (token.isNotEmpty() && token != "null") token else null
                )
            }
        } catch (e: Exception) {
            android.util.Log.w("PlexApiClient", "checkPlexPin failed: ${e::class.java.simpleName}: ${e.message}")
            null
        }
    }

    /**
     * Automatically discovers the user's Plex Media Servers via plex.tv/api/v2/resources
     * using the authenticated token from the TV link flow.
     * Includes raw `http://address:port` fallbacks alongside `.plex.direct` URIs so routers
     * with DNS rebinding protection never block local LAN connections.
     */
    open suspend fun discoverPlexServers(authToken: String): List<PlexServerResource> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1&includeIPv6=1")
                .header("X-Plex-Token", authToken.trim())
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("X-Plex-Device-Name", deviceName)
                .header("X-Plex-Product", com.example.data.local.PlexServerStorage.PLEX_PRODUCT_NAME)
                .header("X-Plex-Version", com.example.data.local.PlexServerStorage.PLEX_APP_VERSION)
                .header("X-Plex-Platform", "Android")
                .header("Accept", "application/json")
                .build()

            plexTvClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    android.util.Log.w("PlexApiClient", "discoverPlexServers failed: HTTP ${response.code}")
                    return@withContext emptyList()
                }

                val body = response.body?.string().orEmpty()
                val array = JSONArray(body)
                val servers = mutableListOf<PlexServerResource>()

                for (i in 0 until array.length()) {
                    val res = array.getJSONObject(i)
                    val provides = res.optString("provides", "")
                    if (!provides.contains("server", ignoreCase = true)) continue

                    val name = res.optString("name", "Plex Media Server")
                    val resourceId = res.optString("clientIdentifier", "")
                    val serverToken = res.optString("accessToken", "").ifEmpty { authToken }

                    val connections = res.optJSONArray("connections")
                    val localNonRelayUris = mutableListOf<String>()
                    val remoteNonRelayUris = mutableListOf<String>()
                    val relayUris = mutableListOf<String>()

                    if (connections != null) {
                        for (j in 0 until connections.length()) {
                            val conn = connections.getJSONObject(j)
                            val uri = conn.optString("uri", "").trim()
                            val address = conn.optString("address", "").trim()
                            val port = conn.optInt("port", 32400)
                            val isLocal = conn.optBoolean("local", false)
                            val isRelay = conn.optBoolean("relay", false)

                            when {
                                isRelay -> {
                                    if (uri.isNotEmpty()) relayUris.add(uri)
                                }
                                isLocal -> {
                                    // Add direct LAN IP HTTP URL first to bypass router DNS rebinding blocks on .plex.direct
                                    if (address.isNotEmpty() && !address.contains(":")) {
                                        localNonRelayUris.add("http://$address:$port")
                                    }
                                    if (uri.isNotEmpty()) localNonRelayUris.add(uri)
                                }
                                else -> {
                                    if (uri.isNotEmpty()) remoteNonRelayUris.add(uri)
                                    if (address.isNotEmpty() && !address.contains(":")) {
                                        remoteNonRelayUris.add("http://$address:$port")
                                        remoteNonRelayUris.add("https://$address:$port")
                                    }
                                }
                            }
                        }
                    }

                    val orderedUris = (localNonRelayUris + remoteNonRelayUris + relayUris).distinct()
                    if (orderedUris.isNotEmpty()) {
                        servers.add(
                            PlexServerResource(
                                name = name,
                                clientIdentifier = resourceId,
                                candidateUris = orderedUris,
                                accessToken = serverToken
                            )
                        )
                    }
                }
                servers
            }
        } catch (e: Exception) {
            android.util.Log.w("PlexApiClient", "discoverPlexServers failed: ${e::class.java.simpleName}: ${e.message}")
            emptyList()
        }
    }

    /**
     * Resolves the direct static part stream URL (/library/parts/...) for a given track ratingKey.
     * Direct part streaming bypasses transcoding engines and streams audio directly from Plex.
     */
    suspend fun resolveDirectStreamUrl(serverUrl: String, token: String, ratingKey: String): String? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanRatingKey = ratingKey.trim()
        if (cleanUrl.isBlank() || cleanRatingKey.isBlank()) return@withContext null

        try {
            val url = "$cleanUrl/library/metadata/$cleanRatingKey"
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string().orEmpty()
                val json = JSONObject(body)
                val mediaContainer = json.optJSONObject("MediaContainer") ?: return@withContext null
                val metadataArray = mediaContainer.optJSONArray("Metadata") ?: return@withContext null
                if (metadataArray.length() == 0) return@withContext null
                val item = metadataArray.getJSONObject(0)
                val mediaArray = item.optJSONArray("Media") ?: return@withContext null
                if (mediaArray.length() == 0) return@withContext null
                val media = mediaArray.getJSONObject(0)
                val partArray = media.optJSONArray("Part") ?: return@withContext null
                if (partArray.length() == 0) return@withContext null
                val part = partArray.getJSONObject(0)
                val partKey = part.optString("key")
                if (partKey.isNotEmpty()) {
                    val safePart = if (partKey.startsWith("/")) partKey else "/$partKey"
                    val encodedPart = Uri.encode(safePart, "/:")
                    return@withContext "$cleanUrl$encodedPart?X-Plex-Token=$cleanToken"
                }
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Checks if the Plex Media Server has an attached or sidecar lyrics stream (streamType == 4, LRC or TXT)
     * for [ratingKey] and downloads the lyrics text directly from the server.
     */
    open suspend fun fetchServerLyrics(
        serverUrl: String,
        token: String,
        ratingKey: String
    ): ResolvedLyrics? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanRatingKey = ratingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanRatingKey.isBlank()) return@withContext null

        try {
            val metadataUrl = "$cleanUrl/library/metadata/$cleanRatingKey"
            val metaReq = Request.Builder()
                .url(metadataUrl)
                .header("X-Plex-Token", cleanToken)
                .header("Accept", "application/json")
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            var lyricStreamKey: String? = null
            var lyricCodec: String = "txt"

            client.newCall(metaReq).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string().orEmpty()
                val json = JSONObject(body)
                val mediaContainer = json.optJSONObject("MediaContainer") ?: return@withContext null
                val metadataArray = mediaContainer.optJSONArray("Metadata") ?: return@withContext null
                if (metadataArray.length() == 0) return@withContext null
                val item = metadataArray.getJSONObject(0)
                val mediaArray = item.optJSONArray("Media") ?: return@withContext null
                for (m in 0 until mediaArray.length()) {
                    val media = mediaArray.getJSONObject(m)
                    val partArray = media.optJSONArray("Part") ?: continue
                    for (p in 0 until partArray.length()) {
                        val part = partArray.getJSONObject(p)
                        val streamArray = part.optJSONArray("Stream") ?: continue
                        for (s in 0 until streamArray.length()) {
                            val stream = streamArray.getJSONObject(s)
                            val streamType = stream.optInt("streamType", 0)
                            val codec = stream.optString("codec", "").lowercase()
                            val key = stream.optString("key", "").trim()
                            if (key.isNotEmpty() && (streamType == 4 || codec == "lrc" || codec == "txt")) {
                                lyricStreamKey = key
                                lyricCodec = codec
                                break
                            }
                        }
                        if (lyricStreamKey != null) break
                    }
                    if (lyricStreamKey != null) break
                }
            }

            val resolvedKey = lyricStreamKey ?: return@withContext null
            val safeKey = if (resolvedKey.startsWith("/")) resolvedKey else "/$resolvedKey"
            val streamUrl = "$cleanUrl$safeKey?X-Plex-Token=$cleanToken"
            val lyricReq = Request.Builder()
                .url(streamUrl)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .build()

            client.newCall(lyricReq).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val rawLyrics = response.body?.string()?.trim().orEmpty()
                if (rawLyrics.isNotBlank()) {
                    val isSynced = lyricCodec == "lrc" || LrcParser.containsLrcTimestamps(rawLyrics)
                    ResolvedLyrics(
                        text = rawLyrics,
                        syncedLrc = if (isSynced) rawLyrics else "",
                        source = if (isSynced) "Plex Server (Synced)" else "Plex Server"
                    )
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Syncs a user rating (0..10 scale; <= 0 clears rating via `-1`) to the Plex Media Server
     * using the official Plex `/:/rate` endpoint for Tracks, Albums, or Artists.
     */
    open suspend fun setItemRating(
        serverUrl: String,
        token: String,
        ratingKey: String,
        userRating: Float
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = ratingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank()) return@withContext false

        val endpointUrl = com.example.model.PlexRating.buildRateEndpointUrl(
            cleanServerUrl = cleanUrl,
            ratingKey = cleanKey,
            plexRating = userRating
        )

        try {
            val emptyBody = ByteArray(0).toRequestBody(null)
            val putRequest = Request.Builder()
                .url(endpointUrl)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("X-Plex-Product", "Zune for Plexamp")
                .header("X-Plex-Device", "Android")
                .header("Accept", "application/json")
                .put(emptyBody)
                .build()

            probeClient.newCall(putRequest).execute().use { response ->
                if (response.isSuccessful) return@withContext true
                // Older Plex Media Server builds sometimes accept GET on /:/rate if PUT returns 405
                if (response.code == 405) {
                    val getRequest = Request.Builder()
                        .url(endpointUrl)
                        .header("X-Plex-Token", cleanToken)
                        .header("X-Plex-Client-Identifier", clientIdentifier)
                        .header("X-Plex-Product", "Zune for Plexamp")
                        .header("X-Plex-Device", "Android")
                        .header("Accept", "application/json")
                        .get()
                        .build()
                    probeClient.newCall(getRequest).execute().use { fallbackResponse ->
                        return@withContext fallbackResponse.isSuccessful
                    }
                }
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Fetches the live [userRating] (0..10 scale, 0f if unrated) for a single Plex metadata item
     * directly from `/library/metadata/{ratingKey}`. Returns null if unreachable.
     */
    open suspend fun fetchItemUserRating(
        serverUrl: String,
        token: String,
        ratingKey: String
    ): Float? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = ratingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank()) return@withContext null

        try {
            val request = Request.Builder()
                .url("$cleanUrl/library/metadata/$cleanKey")
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("Accept", "application/json")
                .build()

            probeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string().orEmpty()
                val json = JSONObject(body)
                val mc = json.optJSONObject("MediaContainer") ?: return@withContext null
                val arr = mc.optJSONArray("Metadata") ?: return@withContext null
                if (arr.length() == 0) return@withContext null
                val item = arr.getJSONObject(0)
                val rawRating = if (item.has("userRating") && !item.isNull("userRating")) {
                    item.optDouble("userRating", 0.0).toFloat()
                } else {
                    0f
                }
                com.example.model.PlexRating.normalizePlexRating(rawRating)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Resolves and caches the Plex Media Server `machineIdentifier` needed to build
     * `server://{machineIdentifier}/com.plexapp.plugins.library/library/metadata/...` URIs
     * when creating or appending tracks to playlists on Plex.
     */
    open suspend fun getServerMachineIdentifier(
        serverUrl: String,
        token: String
    ): String? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank()) return@withContext null

        machineIdCache[cleanUrl]?.takeIf { it.isNotBlank() }?.let { return@withContext it }

        val candidateEndpoints = listOf("$cleanUrl/identity", "$cleanUrl/")
        for (url in candidateEndpoints) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("Accept", "application/json")
                    .build()
                probeClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) return@use
                    val id = try {
                        JSONObject(body)
                            .optJSONObject("MediaContainer")
                            ?.optString("machineIdentifier", "")
                            ?.trim()
                            .orEmpty()
                    } catch (_: Exception) {
                        Regex("""machineIdentifier="([^"]+)"""").find(body)?.groupValues?.getOrNull(1).orEmpty()
                    }
                    if (id.isNotBlank()) {
                        machineIdCache[cleanUrl] = id
                        return@withContext id
                    }
                }
            } catch (_: Exception) {
                // Try next endpoint
            }
        }
        null
    }

    /**
     * Fetches all audio playlists from the Plex Media Server (`GET /playlists?playlistType=audio`).
     * Returns `null` when the server is unreachable or returns an error so callers can
     * distinguish an offline failure from an intentionally empty playlist list.
     */
    open suspend fun getAudioPlaylists(
        serverUrl: String,
        token: String
    ): List<PlexRemotePlaylist>? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank()) return@withContext null

        try {
            val request = Request.Builder()
                .url("$cleanUrl/playlists?playlistType=audio")
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@withContext emptyList()
                val mc = JSONObject(body).optJSONObject("MediaContainer") ?: return@withContext emptyList()
                val arr = mc.optJSONArray("Metadata") ?: return@withContext emptyList()
                val out = ArrayList<PlexRemotePlaylist>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val parsed = parseRemotePlaylistObject(obj, cleanUrl, cleanToken) ?: continue
                    out.add(parsed)
                }
                out
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetches all ordered audio track items for a Plex playlist (`GET /playlists/{ratingKey}/items`),
     * preserving both full [Track] metadata and the server-assigned `playlistItemID`.
     * Returns `null` on network/HTTP failure.
     */
    open suspend fun getPlaylistItems(
        serverUrl: String,
        token: String,
        playlistRatingKey: String
    ): List<PlexRemotePlaylistItem>? = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = playlistRatingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank()) return@withContext null

        try {
            val allItems = ArrayList<PlexRemotePlaylistItem>()
            var start = 0
            val pageSize = 250
            while (true) {
                val request = Request.Builder()
                    .url("$cleanUrl/playlists/${Uri.encode(cleanKey)}/items?X-Plex-Container-Start=$start&X-Plex-Container-Size=$pageSize")
                    .header("X-Plex-Token", cleanToken)
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("Accept", "application/json")
                    .build()

                val page = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val body = response.body ?: return@withContext null
                    parsePlaylistItemsStreaming(body.charStream(), cleanUrl, cleanToken, start)
                }
                allItems.addAll(page.items)
                if (page.items.size < pageSize || (page.totalSize >= 0 && allItems.size >= page.totalSize)) {
                    break
                }
                start += page.items.size
                if (start > 20_000) break
            }
            allItems
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Creates a new non-smart audio playlist on Plex Media Server (`POST /playlists`).
     * Plex requires at least one valid library track ratingKey in the `uri` parameter.
     */
    @Volatile
    protected var lastPlaylistHttpStatusCode: Int = 0

    open fun consumeLastPlaylistHttpStatusCode(): Int {
        val code = lastPlaylistHttpStatusCode
        lastPlaylistHttpStatusCode = 0
        return code
    }

    open suspend fun createAudioPlaylist(
        serverUrl: String,
        token: String,
        machineIdentifier: String,
        title: String,
        trackRatingKeys: List<String>,
        summary: String = ""
    ): PlexRemotePlaylist? = withContext(Dispatchers.IO) {
        lastPlaylistHttpStatusCode = 0
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanMachine = machineIdentifier.trim()
        val cleanTitle = title.trim()
        val validKeys = trackRatingKeys.map { it.trim() }.filter { it.isNotBlank() && it.all(Char::isDigit) }.distinct()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanMachine.isBlank() || cleanTitle.isBlank() || validKeys.isEmpty()) {
            lastPlaylistHttpStatusCode = 400
            return@withContext null
        }

        val initialBatch = validKeys.take(80)
        val remainingKeys = validKeys.drop(80)
        val uriParam = buildPlexLibraryItemsUri(cleanMachine, initialBatch)
        val createUrl = "$cleanUrl/playlists?type=audio&title=${Uri.encode(cleanTitle)}&smart=0&uri=${Uri.encode(uriParam)}"

        try {
            val emptyBody = ByteArray(0).toRequestBody(null)
            val request = Request.Builder()
                .url(createUrl)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("Accept", "application/json")
                .post(emptyBody)
                .build()

            val created = client.newCall(request).execute().use { response ->
                lastPlaylistHttpStatusCode = response.code
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@withContext null
                val mc = JSONObject(body).optJSONObject("MediaContainer") ?: return@withContext null
                val arr = mc.optJSONArray("Metadata") ?: return@withContext null
                if (arr.length() == 0) return@withContext null
                parseRemotePlaylistObject(arr.getJSONObject(0), cleanUrl, cleanToken)
            } ?: return@withContext null

            if (summary.isNotBlank()) {
                updatePlaylistMetadata(cleanUrl, cleanToken, created.ratingKey, cleanTitle, summary)
            }
            if (remainingKeys.isNotEmpty()) {
                addTracksToPlaylist(cleanUrl, cleanToken, cleanMachine, created.ratingKey, remainingKeys)
            }
            created.copy(summary = summary.ifBlank { created.summary })
        } catch (_: Exception) {
            lastPlaylistHttpStatusCode = 0
            null
        }
    }

    /**
     * Updates the title and/or summary of an existing Plex playlist (`PUT /playlists/{ratingKey}`).
     */
    open suspend fun updatePlaylistMetadata(
        serverUrl: String,
        token: String,
        playlistRatingKey: String,
        title: String,
        summary: String
    ): Boolean = withContext(Dispatchers.IO) {
        lastPlaylistHttpStatusCode = 0
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = playlistRatingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank()) {
            lastPlaylistHttpStatusCode = 400
            return@withContext false
        }

        val queryParts = buildList {
            if (title.isNotBlank()) add("title=${Uri.encode(title.trim())}")
            add("summary=${Uri.encode(summary.trim())}")
        }
        val url = "$cleanUrl/playlists/${Uri.encode(cleanKey)}?${queryParts.joinToString("&")}"
        try {
            val emptyBody = ByteArray(0).toRequestBody(null)
            val request = Request.Builder()
                .url(url)
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("Accept", "application/json")
                .put(emptyBody)
                .build()
            probeClient.newCall(request).execute().use { response ->
                lastPlaylistHttpStatusCode = response.code
                response.isSuccessful
            }
        } catch (_: Exception) {
            lastPlaylistHttpStatusCode = 0
            false
        }
    }

    /**
     * Appends one or more tracks to a Plex playlist (`PUT /playlists/{ratingKey}/items?uri=...`).
     */
    open suspend fun addTracksToPlaylist(
        serverUrl: String,
        token: String,
        machineIdentifier: String,
        playlistRatingKey: String,
        trackRatingKeys: List<String>
    ): Boolean = withContext(Dispatchers.IO) {
        lastPlaylistHttpStatusCode = 0
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanMachine = machineIdentifier.trim()
        val cleanKey = playlistRatingKey.trim()
        val validKeys = trackRatingKeys.map { it.trim() }.filter { it.isNotBlank() && it.all(Char::isDigit) }
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanMachine.isBlank() || cleanKey.isBlank()) {
            lastPlaylistHttpStatusCode = 400
            return@withContext false
        }
        if (validKeys.isEmpty()) return@withContext true

        try {
            val emptyBody = ByteArray(0).toRequestBody(null)
            for (chunk in validKeys.chunked(80)) {
                val uriParam = buildPlexLibraryItemsUri(cleanMachine, chunk)
                val url = "$cleanUrl/playlists/${Uri.encode(cleanKey)}/items?uri=${Uri.encode(uriParam)}"
                val request = Request.Builder()
                    .url(url)
                    .header("X-Plex-Token", cleanToken)
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("Accept", "application/json")
                    .put(emptyBody)
                    .build()
                val ok = client.newCall(request).execute().use { response ->
                    lastPlaylistHttpStatusCode = response.code
                    response.isSuccessful
                }
                if (!ok) return@withContext false
            }
            true
        } catch (_: Exception) {
            lastPlaylistHttpStatusCode = 0
            false
        }
    }

    /**
     * Removes a single item from a Plex playlist (`DELETE /playlists/{ratingKey}/items/{playlistItemId}`).
     */
    open suspend fun removeItemFromPlaylist(
        serverUrl: String,
        token: String,
        playlistRatingKey: String,
        playlistItemId: String
    ): Boolean = withContext(Dispatchers.IO) {
        lastPlaylistHttpStatusCode = 0
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = playlistRatingKey.trim()
        val cleanItemId = playlistItemId.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank() || cleanItemId.isBlank()) {
            lastPlaylistHttpStatusCode = 400
            return@withContext false
        }
        try {
            val request = Request.Builder()
                .url("$cleanUrl/playlists/${Uri.encode(cleanKey)}/items/${Uri.encode(cleanItemId)}")
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("Accept", "application/json")
                .delete()
                .build()
            probeClient.newCall(request).execute().use { response ->
                lastPlaylistHttpStatusCode = response.code
                response.isSuccessful || response.code == 404
            }
        } catch (_: Exception) {
            lastPlaylistHttpStatusCode = 0
            false
        }
    }

    /**
     * Clears all items from a Plex playlist (`DELETE /playlists/{ratingKey}/items`), used before
     * re-uploading a reordered or bulk-edited tracklist.
     */
    open suspend fun clearPlaylistItems(
        serverUrl: String,
        token: String,
        playlistRatingKey: String
    ): Boolean = withContext(Dispatchers.IO) {
        lastPlaylistHttpStatusCode = 0
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = playlistRatingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank()) {
            lastPlaylistHttpStatusCode = 400
            return@withContext false
        }
        try {
            val request = Request.Builder()
                .url("$cleanUrl/playlists/${Uri.encode(cleanKey)}/items")
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("Accept", "application/json")
                .delete()
                .build()
            probeClient.newCall(request).execute().use { response ->
                lastPlaylistHttpStatusCode = response.code
                response.isSuccessful
            }
        } catch (_: Exception) {
            lastPlaylistHttpStatusCode = 0
            false
        }
    }

    /**
     * Deletes a playlist on Plex Media Server (`DELETE /playlists/{ratingKey}`).
     */
    open suspend fun deletePlaylist(
        serverUrl: String,
        token: String,
        playlistRatingKey: String
    ): Boolean = withContext(Dispatchers.IO) {
        lastPlaylistHttpStatusCode = 0
        val cleanUrl = normalizeServerUrl(serverUrl)
        val cleanToken = token.trim()
        val cleanKey = playlistRatingKey.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || cleanKey.isBlank()) {
            lastPlaylistHttpStatusCode = 400
            return@withContext false
        }
        try {
            val request = Request.Builder()
                .url("$cleanUrl/playlists/${Uri.encode(cleanKey)}")
                .header("X-Plex-Token", cleanToken)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("Accept", "application/json")
                .delete()
                .build()
            probeClient.newCall(request).execute().use { response ->
                lastPlaylistHttpStatusCode = response.code
                response.isSuccessful || response.code == 404
            }
        } catch (_: Exception) {
            lastPlaylistHttpStatusCode = 0
            false
        }
    }

    private fun buildPlexLibraryItemsUri(machineIdentifier: String, ratingKeys: List<String>): String {
        val joinedKeys = ratingKeys.joinToString(",")
        return "server://$machineIdentifier/com.plexapp.plugins.library/library/metadata/$joinedKeys"
    }

    private fun parseRemotePlaylistObject(
        obj: JSONObject,
        cleanUrl: String,
        cleanToken: String
    ): PlexRemotePlaylist? {
        val ratingKey = obj.optString("ratingKey", "").trim()
        val title = obj.optString("title", "").trim()
        if (ratingKey.isBlank() || title.isBlank()) return null
        val playlistType = obj.optString("playlistType", "audio").trim()
        if (playlistType.isNotBlank() && !playlistType.equals("audio", ignoreCase = true)) return null

        val rawThumb = obj.optString("composite", "").ifBlank { obj.optString("thumb", "") }.trim()
        val thumbUrl = when {
            rawThumb.isBlank() -> ""
            rawThumb.startsWith("http://") || rawThumb.startsWith("https://") -> rawThumb
            else -> "$cleanUrl$rawThumb?X-Plex-Token=$cleanToken"
        }
        val smartFlag = obj.optBoolean("smart", false) || obj.optInt("smart", 0) == 1
        val updatedAtSec = obj.optLong("updatedAt", 0L)
        return PlexRemotePlaylist(
            ratingKey = ratingKey,
            title = title,
            summary = obj.optString("summary", "").trim(),
            isSmart = smartFlag,
            leafCount = obj.optInt("leafCount", 0),
            durationMs = obj.optLong("duration", 0L),
            thumbUrl = thumbUrl,
            updatedAtMs = if (updatedAtSec > 0L) updatedAtSec * 1000L else System.currentTimeMillis()
        )
    }

    private fun parsePlaylistItemsStreaming(
        charStream: Reader,
        cleanUrl: String,
        cleanToken: String,
        startOffset: Int
    ): StreamingResult<PlexRemotePlaylistItem> {
        val items = ArrayList<PlexRemotePlaylistItem>()
        var totalSize = -1
        var indexCounter = startOffset
        JsonReader(charStream).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return StreamingResult(items, totalSize)
            reader.beginObject()
            while (reader.hasNext()) {
                val rootName = reader.nextName()
                if (rootName == "MediaContainer" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "totalSize" -> totalSize = nextIntSafe(reader, -1)
                            "size" -> {
                                val sz = nextIntSafe(reader, -1)
                                if (totalSize < 0) totalSize = sz
                            }
                            "Metadata" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        indexCounter++
                                        var itemId = ""
                                        val track = parseSingleTrack(
                                            reader = reader,
                                            cleanUrl = cleanUrl,
                                            cleanToken = cleanToken,
                                            defaultIndex = indexCounter,
                                            onPlaylistItemId = { captured -> itemId = captured }
                                        )
                                        if (track != null) {
                                            items.add(PlexRemotePlaylistItem(playlistItemId = itemId, track = track))
                                        }
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return StreamingResult(items, totalSize)
    }
}


