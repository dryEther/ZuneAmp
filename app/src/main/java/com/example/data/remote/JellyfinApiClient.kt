package com.example.data.remote

import android.net.Uri
import com.example.model.Album
import com.example.model.Artist
import com.example.model.JellyfinAccount
import com.example.model.JellyfinServerInfo
import com.example.model.LibrarySourceConstants
import com.example.model.Playlist
import com.example.model.Track
import com.example.model.TrackSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class JellyfinAuthResult(
    val serverId: String,
    val serverName: String,
    val userId: String,
    val userName: String,
    val accessToken: String
)

data class JellyfinQuickConnectSession(
    val secret: String,
    val code: String
)

/**
 * Lightweight, zero-extra-dependency Jellyfin REST API client built on OkHttp + org.json.
 *
 * Implements standard `MediaBrowser` authorization headers, Quick Connect 6-digit flow,
 * username/password authentication, paginated music library indexing, favorite sync,
 * and direct/universal audio stream URL generation.
 */
class JellyfinApiClient(
    private val deviceId: String,
    private val deviceName: String = "ZuneAmp Android",
    private val clientVersion: String = "1.0.0",
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val CLIENT_NAME = "ZuneAmp"
        private const val PAGE_SIZE = 500

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        fun normalizeServerUrl(rawUrl: String): String {
            var trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return ""
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed = "https://$trimmed"
            }
            return trimmed.trimEnd('/')
        }

        fun buildAuthorizationHeader(
            clientName: String = CLIENT_NAME,
            deviceName: String = "ZuneAmp Android",
            deviceId: String,
            version: String = "1.0.0",
            token: String? = null
        ): String {
            val safeDevice = deviceName.replace("\"", "").ifBlank { "Android" }
            val safeId = deviceId.replace("\"", "").ifBlank { "zuneamp_device" }
            val base = "MediaBrowser Client=\"$clientName\", Device=\"$safeDevice\", DeviceId=\"$safeId\", Version=\"$version\""
            return if (!token.isNullOrBlank()) {
                "$base, Token=\"${token.replace("\"", "")}\""
            } else {
                base
            }
        }

        fun buildAudioStreamUrl(
            baseUrl: String,
            rawItemId: String,
            accessToken: String,
            userId: String = "",
            deviceId: String = "",
            maxBitrateKbps: Int = 0
        ): String {
            val cleanBase = normalizeServerUrl(baseUrl)
            val cleanId = LibrarySourceConstants.stripJellyfinPrefix(rawItemId)
            if (cleanBase.isBlank() || cleanId.isBlank()) return ""
            val encodedToken = Uri.encode(accessToken)
            return if (maxBitrateKbps > 0) {
                val bps = maxBitrateKbps.coerceIn(64, 320) * 1000
                buildString {
                    append("$cleanBase/Audio/$cleanId/universal?")
                    if (userId.isNotBlank()) append("UserId=${Uri.encode(userId)}&")
                    if (deviceId.isNotBlank()) append("DeviceId=${Uri.encode(deviceId)}&")
                    append("Container=opus,ogg,mp3,aac,flac&AudioCodec=opus&MaxStreamingBitrate=$bps&api_key=$encodedToken")
                }
            } else {
                "$cleanBase/Audio/$cleanId/stream?static=true&api_key=$encodedToken"
            }
        }

        fun buildPrimaryImageUrl(
            baseUrl: String,
            rawItemId: String,
            imageTag: String? = null,
            maxWidth: Int = 600
        ): String {
            val cleanBase = normalizeServerUrl(baseUrl)
            val cleanId = LibrarySourceConstants.stripJellyfinPrefix(rawItemId)
            if (cleanBase.isBlank() || cleanId.isBlank()) return ""
            return buildString {
                append("$cleanBase/Items/$cleanId/Images/Primary?fillWidth=$maxWidth&quality=90")
                if (!imageTag.isNullOrBlank()) {
                    append("&tag=${Uri.encode(imageTag)}")
                }
            }
        }

        internal fun parseIsoTimestampMillis(raw: String?): Long {
            if (raw.isNullOrBlank()) return 0L
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSSSSSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'"
            )
            for (pattern in patterns) {
                try {
                    val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val trimmed = if (raw.length > 24 && raw.endsWith("Z")) {
                        val dotIdx = raw.indexOf('.')
                        if (dotIdx > 0) raw.substring(0, (dotIdx + 4).coerceAtMost(raw.length - 1)) + "Z" else raw
                    } else raw
                    fmt.parse(trimmed)?.let { return it.time }
                } catch (_: Exception) {
                }
            }
            return 0L
        }

        internal fun parseAudioItem(
            obj: JSONObject,
            account: JellyfinAccount,
            deviceId: String
        ): Track? {
            val rawId = obj.optString("Id", "").trim()
            if (rawId.isEmpty()) return null
            val title = obj.optString("Name", "").ifBlank { "Untitled" }

            val artistsArray = obj.optJSONArray("Artists")
            val artistFromArray = if (artistsArray != null && artistsArray.length() > 0) {
                artistsArray.optString(0, "").trim()
            } else ""
            val artist = artistFromArray
                .ifBlank { obj.optString("AlbumArtist", "").trim() }
                .ifBlank { "Unknown Artist" }

            val album = obj.optString("Album", "").ifBlank { "Unknown Album" }
            val rawAlbumId = obj.optString("AlbumId", "").trim()
            val albumKey = if (rawAlbumId.isNotEmpty()) {
                "${LibrarySourceConstants.JELLYFIN_ALBUM_KEY_PREFIX}$rawAlbumId"
            } else ""

            val runTimeTicks = obj.optLong("RunTimeTicks", 0L)
            val durationMs = (runTimeTicks / 10_000L).coerceAtLeast(0L)
            val trackIndex = obj.optInt("IndexNumber", 1).coerceAtLeast(1)
            val year = obj.optInt("ProductionYear", 0)

            val genresArray = obj.optJSONArray("Genres")
            val genre = if (genresArray != null && genresArray.length() > 0) {
                genresArray.optString(0, "Music").ifBlank { "Music" }
            } else "Music"

            val imageTags = obj.optJSONObject("ImageTags")
            val primaryTag = imageTags?.optString("Primary", "").orEmpty()
            val albumPrimaryTag = obj.optString("AlbumPrimaryImageTag", "").trim()
            val thumbUrl = when {
                primaryTag.isNotEmpty() -> buildPrimaryImageUrl(account.baseUrl, rawId, primaryTag)
                rawAlbumId.isNotEmpty() && albumPrimaryTag.isNotEmpty() ->
                    buildPrimaryImageUrl(account.baseUrl, rawAlbumId, albumPrimaryTag)
                rawAlbumId.isNotEmpty() -> buildPrimaryImageUrl(account.baseUrl, rawAlbumId)
                else -> ""
            }

            val artistItems = obj.optJSONArray("ArtistItems")
            val primaryArtistId = if (artistItems != null && artistItems.length() > 0) {
                artistItems.optJSONObject(0)?.optString("Id", "").orEmpty()
            } else ""
            val artistThumbUrl = if (primaryArtistId.isNotEmpty()) {
                buildPrimaryImageUrl(account.baseUrl, primaryArtistId, maxWidth = 400)
            } else ""

            var format = "DIRECT"
            var bitrate = "Direct Play"
            var fileSizeBytes = 0L
            val mediaSources = obj.optJSONArray("MediaSources")
            if (mediaSources != null && mediaSources.length() > 0) {
                val src = mediaSources.optJSONObject(0)
                if (src != null) {
                    val container = src.optString("Container", "").uppercase(Locale.US)
                    if (container.isNotBlank()) format = container
                    val bps = src.optInt("Bitrate", 0)
                    if (bps > 0) bitrate = "${bps / 1000} kbps"
                    fileSizeBytes = src.optLong("Size", 0L)
                }
            }

            val userData = obj.optJSONObject("UserData")
            val isFavorite = userData?.optBoolean("IsFavorite", false) == true
            val playCount = userData?.optInt("PlayCount", 0) ?: 0
            val lastPlayedAt = parseIsoTimestampMillis(userData?.optString("LastPlayedDate", ""))
            val addedAt = parseIsoTimestampMillis(obj.optString("DateCreated", ""))

            val prefixedKey = "${LibrarySourceConstants.JELLYFIN_TRACK_KEY_PREFIX}$rawId"
            return Track(
                id = prefixedKey,
                ratingKey = prefixedKey,
                parentRatingKey = albumKey,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                streamUrl = buildAudioStreamUrl(
                    baseUrl = account.baseUrl,
                    rawItemId = rawId,
                    accessToken = account.accessToken,
                    userId = account.userId,
                    deviceId = deviceId
                ),
                thumbUrl = thumbUrl,
                artistThumbUrl = artistThumbUrl,
                year = year,
                genre = genre,
                bitrate = bitrate,
                format = format,
                trackIndex = trackIndex,
                isFavorite = isFavorite,
                addedAt = addedAt,
                lastViewedAt = lastPlayedAt,
                viewCount = playCount,
                fileSizeBytes = fileSizeBytes,
                userRating = if (isFavorite) 10f else 0f,
                sourceType = TrackSourceType.JELLYFIN,
                sourceId = account.sourceId
            )
        }

        internal fun parseAlbumItem(obj: JSONObject, account: JellyfinAccount): Album? {
            val rawId = obj.optString("Id", "").trim()
            if (rawId.isEmpty()) return null
            val title = obj.optString("Name", "").ifBlank { "Unknown Album" }
            val artist = obj.optString("AlbumArtist", "").trim().ifBlank {
                obj.optJSONArray("Artists")?.optString(0, "")?.trim().orEmpty()
            }.ifBlank { "Unknown Artist" }
            val year = obj.optInt("ProductionYear", 0)
            val genresArray = obj.optJSONArray("Genres")
            val genre = if (genresArray != null && genresArray.length() > 0) {
                genresArray.optString(0, "Music").ifBlank { "Music" }
            } else "Music"
            val imageTag = obj.optJSONObject("ImageTags")?.optString("Primary", "").orEmpty()
            val thumbUrl = if (imageTag.isNotEmpty()) {
                buildPrimaryImageUrl(account.baseUrl, rawId, imageTag)
            } else {
                buildPrimaryImageUrl(account.baseUrl, rawId)
            }
            val addedAt = parseIsoTimestampMillis(obj.optString("DateCreated", ""))
            val trackCount = obj.optInt("ChildCount", 0)
            val isFavorite = obj.optJSONObject("UserData")?.optBoolean("IsFavorite", false) == true
            val prefixedKey = "${LibrarySourceConstants.JELLYFIN_ALBUM_KEY_PREFIX}$rawId"
            return Album(
                id = prefixedKey,
                ratingKey = prefixedKey,
                title = title,
                artist = artist,
                year = year,
                thumbUrl = thumbUrl,
                trackCount = trackCount,
                genre = genre,
                addedAt = addedAt,
                userRating = if (isFavorite) 10f else 0f,
                sourceType = TrackSourceType.JELLYFIN,
                sourceId = account.sourceId
            )
        }

        internal fun parseArtistItem(obj: JSONObject, account: JellyfinAccount): Artist? {
            val rawId = obj.optString("Id", "").trim()
            if (rawId.isEmpty()) return null
            val name = obj.optString("Name", "").ifBlank { return null }
            val imageTag = obj.optJSONObject("ImageTags")?.optString("Primary", "").orEmpty()
            val thumbUrl = if (imageTag.isNotEmpty()) {
                buildPrimaryImageUrl(account.baseUrl, rawId, imageTag, maxWidth = 500)
            } else ""
            val albumCount = obj.optInt("AlbumCount", 0)
            val songCount = obj.optInt("SongCount", 0)
            val isFavorite = obj.optJSONObject("UserData")?.optBoolean("IsFavorite", false) == true
            val prefixedKey = "${LibrarySourceConstants.JELLYFIN_ARTIST_KEY_PREFIX}$rawId"
            return Artist(
                id = prefixedKey,
                ratingKey = prefixedKey,
                name = name,
                thumbUrl = thumbUrl,
                albumCount = albumCount,
                trackCount = songCount,
                userRating = if (isFavorite) 10f else 0f,
                sourceType = TrackSourceType.JELLYFIN,
                sourceId = account.sourceId
            )
        }
    }

    private fun authHeader(token: String? = null): String = buildAuthorizationHeader(
        clientName = CLIENT_NAME,
        deviceName = deviceName,
        deviceId = deviceId,
        version = clientVersion,
        token = token
    )

    suspend fun fetchPublicServerInfo(rawBaseUrl: String): Result<JellyfinServerInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(rawBaseUrl)
            require(base.isNotBlank()) { "Enter a Jellyfin server URL" }

            val infoReq = Request.Builder()
                .url("$base/System/Info/Public")
                .header("Authorization", authHeader())
                .get()
                .build()
            val infoBody = httpClient.newCall(infoReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Server returned HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            val json = JSONObject(infoBody)
            val id = json.optString("Id", "").ifBlank { base.hashCode().toUInt().toString(16) }
            val name = json.optString("ServerName", "").ifBlank { "Jellyfin" }
            val version = json.optString("Version", "")

            val qcEnabled = runCatching {
                val qcReq = Request.Builder()
                    .url("$base/QuickConnect/Enabled")
                    .header("Authorization", authHeader())
                    .get()
                    .build()
                httpClient.newCall(qcReq).execute().use { resp ->
                    resp.isSuccessful && resp.body?.string()?.trim().equals("true", ignoreCase = true)
                }
            }.getOrDefault(false)

            JellyfinServerInfo(
                id = id,
                serverName = name,
                version = version,
                quickConnectEnabled = qcEnabled
            )
        }
    }

    suspend fun initiateQuickConnect(rawBaseUrl: String): Result<JellyfinQuickConnectSession> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(rawBaseUrl)
            val req = Request.Builder()
                .url("$base/QuickConnect/Initiate")
                .header("Authorization", authHeader())
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException(
                        if (resp.code == 401 || resp.code == 404) {
                            "Quick Connect is disabled on this Jellyfin server"
                        } else {
                            "Quick Connect failed (HTTP ${resp.code})"
                        }
                    )
                }
                resp.body?.string().orEmpty()
            }
            val json = JSONObject(body)
            val secret = json.optString("Secret", "").trim()
            val code = json.optString("Code", "").trim()
            require(secret.isNotBlank() && code.isNotBlank()) { "Invalid Quick Connect response" }
            JellyfinQuickConnectSession(secret = secret, code = code)
        }
    }

    suspend fun pollQuickConnect(rawBaseUrl: String, secret: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(rawBaseUrl)
            val req = Request.Builder()
                .url("$base/QuickConnect/Connect?secret=${Uri.encode(secret)}")
                .header("Authorization", authHeader())
                .get()
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching false
                resp.body?.string().orEmpty()
            }
            val json = JSONObject(body)
            json.optBoolean("Authenticated", false)
        }
    }

    suspend fun authenticateWithQuickConnect(
        rawBaseUrl: String,
        secret: String,
        fallbackServerName: String = "Jellyfin"
    ): Result<JellyfinAuthResult> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(rawBaseUrl)
            val payload = JSONObject().put("Secret", secret).toString()
            val req = Request.Builder()
                .url("$base/Users/AuthenticateWithQuickConnect")
                .header("Authorization", authHeader())
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            parseAuthResponse(req, fallbackServerName, base)
        }
    }

    suspend fun authenticateByName(
        rawBaseUrl: String,
        username: String,
        password: String,
        fallbackServerName: String = "Jellyfin"
    ): Result<JellyfinAuthResult> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(rawBaseUrl)
            require(base.isNotBlank()) { "Enter a Jellyfin server URL" }
            require(username.isNotBlank()) { "Enter a username" }
            val payload = JSONObject()
                .put("Username", username.trim())
                .put("Pw", password)
                .toString()
            val req = Request.Builder()
                .url("$base/Users/AuthenticateByName")
                .header("Authorization", authHeader())
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            parseAuthResponse(req, fallbackServerName, base)
        }
    }

    private fun parseAuthResponse(
        request: Request,
        fallbackServerName: String,
        normalizedBaseUrl: String
    ): JellyfinAuthResult {
        val body = httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException(
                    if (resp.code == 401) "Invalid Jellyfin username or password"
                    else "Sign-in failed (HTTP ${resp.code})"
                )
            }
            resp.body?.string().orEmpty()
        }
        val json = JSONObject(body)
        val token = json.optString("AccessToken", "").trim()
        val serverId = json.optString("ServerId", "").trim()
            .ifBlank { normalizedBaseUrl.hashCode().toUInt().toString(16) }
        val userObj = json.optJSONObject("User")
        val userId = userObj?.optString("Id", "").orEmpty().trim()
        val userName = userObj?.optString("Name", "").orEmpty().trim()
        require(token.isNotBlank() && userId.isNotBlank()) { "Missing token or user ID from Jellyfin" }
        return JellyfinAuthResult(
            serverId = serverId,
            serverName = fallbackServerName.ifBlank { "Jellyfin" },
            userId = userId,
            userName = userName,
            accessToken = token
        )
    }

    suspend fun fetchAllAudioTracks(
        account: JellyfinAccount,
        onProgress: ((indexed: Int, total: Int) -> Unit)? = null
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(account.baseUrl)
            val tracks = ArrayList<Track>()
            var startIndex = 0
            var totalRecords = Int.MAX_VALUE

            while (startIndex < totalRecords) {
                val url = "$base/Users/${Uri.encode(account.userId)}/Items" +
                    "?IncludeItemTypes=Audio&Recursive=true" +
                    "&Fields=MediaSources,Genres,DateCreated,UserData,Artists,AlbumArtist,ProductionYear" +
                    "&SortBy=SortName&SortOrder=Ascending" +
                    "&StartIndex=$startIndex&Limit=$PAGE_SIZE"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", authHeader(account.accessToken))
                    .get()
                    .build()
                val body = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Jellyfin track fetch failed (HTTP ${resp.code})")
                    resp.body?.string().orEmpty()
                }
                val json = JSONObject(body)
                totalRecords = json.optInt("TotalRecordCount", 0)
                val items = json.optJSONArray("Items") ?: break
                if (items.length() == 0) break

                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    parseAudioItem(obj, account, deviceId)?.let { tracks.add(it) }
                }
                startIndex += items.length()
                onProgress?.invoke(tracks.size, totalRecords.coerceAtLeast(tracks.size))
                if (items.length() < PAGE_SIZE) break
            }
            tracks
        }
    }

    suspend fun fetchAllMusicAlbums(account: JellyfinAccount): Result<List<Album>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(account.baseUrl)
            val albums = ArrayList<Album>()
            var startIndex = 0
            var totalRecords = Int.MAX_VALUE

            while (startIndex < totalRecords) {
                val url = "$base/Users/${Uri.encode(account.userId)}/Items" +
                    "?IncludeItemTypes=MusicAlbum&Recursive=true" +
                    "&Fields=Genres,DateCreated,UserData,Artists,AlbumArtist,ProductionYear,ChildCount" +
                    "&SortBy=SortName&SortOrder=Ascending" +
                    "&StartIndex=$startIndex&Limit=$PAGE_SIZE"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", authHeader(account.accessToken))
                    .get()
                    .build()
                val body = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Jellyfin album fetch failed (HTTP ${resp.code})")
                    resp.body?.string().orEmpty()
                }
                val json = JSONObject(body)
                totalRecords = json.optInt("TotalRecordCount", 0)
                val items = json.optJSONArray("Items") ?: break
                if (items.length() == 0) break

                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    parseAlbumItem(obj, account)?.let { albums.add(it) }
                }
                startIndex += items.length()
                if (items.length() < PAGE_SIZE) break
            }
            albums
        }
    }

    suspend fun fetchAllMusicArtists(account: JellyfinAccount): Result<List<Artist>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(account.baseUrl)
            val artists = ArrayList<Artist>()
            var startIndex = 0
            var totalRecords = Int.MAX_VALUE

            while (startIndex < totalRecords) {
                val url = "$base/Artists/AlbumArtists" +
                    "?UserId=${Uri.encode(account.userId)}" +
                    "&Fields=UserData&SortBy=SortName&SortOrder=Ascending" +
                    "&StartIndex=$startIndex&Limit=$PAGE_SIZE"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", authHeader(account.accessToken))
                    .get()
                    .build()
                val body = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Jellyfin artist fetch failed (HTTP ${resp.code})")
                    resp.body?.string().orEmpty()
                }
                val json = JSONObject(body)
                totalRecords = json.optInt("TotalRecordCount", 0)
                val items = json.optJSONArray("Items") ?: break
                if (items.length() == 0) break

                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    parseArtistItem(obj, account)?.let { artists.add(it) }
                }
                startIndex += items.length()
                if (items.length() < PAGE_SIZE) break
            }
            artists
        }
    }

    suspend fun fetchAllPlaylists(account: JellyfinAccount): Result<List<Playlist>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(account.baseUrl)
            val url = "$base/Users/${Uri.encode(account.userId)}/Items" +
                "?IncludeItemTypes=Playlist&Recursive=true&Fields=DateCreated,ChildCount"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", authHeader(account.accessToken))
                .get()
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                resp.body?.string().orEmpty()
            }
            val items = JSONObject(body).optJSONArray("Items") ?: return@runCatching emptyList()
            val playlists = ArrayList<Playlist>()
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val rawId = obj.optString("Id", "").trim()
                if (rawId.isEmpty()) continue
                val mediaType = obj.optString("MediaType", "")
                if (mediaType.isNotBlank() && !mediaType.equals("Audio", ignoreCase = true)) continue
                val title = obj.optString("Name", "").ifBlank { "Playlist" }
                val imageTag = obj.optJSONObject("ImageTags")?.optString("Primary", "").orEmpty()
                val thumbUrl = if (imageTag.isNotEmpty()) {
                    buildPrimaryImageUrl(account.baseUrl, rawId, imageTag)
                } else ""
                val playlistTracks = fetchPlaylistTracks(account, rawId).getOrDefault(emptyList())
                if (playlistTracks.isNotEmpty()) {
                    val prefixedId = "${LibrarySourceConstants.JELLYFIN_PLAYLIST_KEY_PREFIX}$rawId"
                    playlists.add(
                        Playlist(
                            id = prefixedId,
                            title = title,
                            description = account.serverName,
                            trackCount = playlistTracks.size,
                            durationTotalMs = playlistTracks.sumOf { it.durationMs },
                            thumbUrl = thumbUrl.ifBlank { playlistTracks.firstOrNull()?.thumbUrl.orEmpty() },
                            tracks = playlistTracks,
                            plexRatingKey = prefixedId,
                            serverId = account.sourceId,
                            syncState = Playlist.SYNC_STATE_SYNCED
                        )
                    )
                }
            }
            playlists
        }
    }

    suspend fun fetchPlaylistTracks(
        account: JellyfinAccount,
        rawPlaylistId: String
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(account.baseUrl)
            val cleanId = LibrarySourceConstants.stripJellyfinPrefix(rawPlaylistId)
            val url = "$base/Playlists/${Uri.encode(cleanId)}/Items" +
                "?UserId=${Uri.encode(account.userId)}" +
                "&Fields=MediaSources,Genres,DateCreated,UserData,Artists,AlbumArtist,ProductionYear"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", authHeader(account.accessToken))
                .get()
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                resp.body?.string().orEmpty()
            }
            val items = JSONObject(body).optJSONArray("Items") ?: return@runCatching emptyList()
            val tracks = ArrayList<Track>(items.length())
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                parseAudioItem(obj, account, deviceId)?.let { tracks.add(it) }
            }
            tracks
        }
    }

    suspend fun setFavorite(
        account: JellyfinAccount,
        itemKey: String,
        isFavorite: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeServerUrl(account.baseUrl)
            val cleanId = LibrarySourceConstants.stripJellyfinPrefix(itemKey)
            if (base.isBlank() || cleanId.isBlank()) return@runCatching false
            val url = "$base/Users/${Uri.encode(account.userId)}/FavoriteItems/${Uri.encode(cleanId)}"
            val builder = Request.Builder()
                .url(url)
                .header("Authorization", authHeader(account.accessToken))
            val req = if (isFavorite) {
                builder.post("".toRequestBody(JSON_MEDIA_TYPE)).build()
            } else {
                builder.delete().build()
            }
            httpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}
