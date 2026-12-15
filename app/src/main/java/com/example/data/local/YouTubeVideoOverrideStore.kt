package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.data.remote.YouTubeVideoResult
import com.example.data.remote.YouTubeVideoSearchClient
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists user-selected default YouTube music videos per song so that the next time
 * the user opens the Video tab (or Immersive Video mode) for that track, their chosen
 * video loads directly without needing to re-search or pick it again.
 */
class YouTubeVideoOverrideStore(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val lock = Any()

    fun getSavedVideo(
        trackKey: String,
        title: String,
        artist: String
    ): YouTubeVideoResult? = synchronized(lock) {
        val records = loadAllLocked()
        val normalizedTrackKey = trackKey.trim()
        val songSig = buildSongSignature(title, artist)

        val match = records.firstOrNull { rec ->
            normalizedTrackKey.isNotEmpty() && rec.trackKey == normalizedTrackKey
        } ?: records.firstOrNull { rec ->
            songSig.isNotEmpty() && rec.songSignature == songSig
        }

        match?.toVideoResult()
    }

    fun saveDefaultVideo(
        trackKey: String,
        title: String,
        artist: String,
        video: YouTubeVideoResult
    ) = synchronized(lock) {
        if (!YouTubeVideoSearchClient.isValidVideoId(video.videoId)) return@synchronized
        val normalizedTrackKey = trackKey.trim()
        val songSig = buildSongSignature(title, artist)
        if (normalizedTrackKey.isEmpty() && songSig.isEmpty()) return@synchronized

        val records = loadAllLocked().toMutableList()
        records.removeAll { rec ->
            (normalizedTrackKey.isNotEmpty() && rec.trackKey == normalizedTrackKey) ||
                (songSig.isNotEmpty() && rec.songSignature == songSig)
        }

        records.add(
            0,
            SavedRecord(
                trackKey = normalizedTrackKey,
                songSignature = songSig,
                videoId = video.videoId,
                title = video.title,
                channelName = video.channelName,
                durationLabel = video.durationLabel,
                viewCountText = video.viewCountText,
                viewCount = video.viewCount.takeIf { it > 0L }
                    ?: YouTubeVideoSearchClient.parseViewCount(video.viewCountText),
                thumbnailUrl = video.thumbnailUrl.ifBlank {
                    "https://i.ytimg.com/vi/${video.videoId}/hqdefault.jpg"
                },
                savedAtMs = System.currentTimeMillis()
            )
        )

        val trimmed = records.sortedByDescending { it.savedAtMs }.take(MAX_SAVED_OVERRIDES)
        saveAllLocked(trimmed)
    }

    private fun loadAllLocked(): List<SavedRecord> {
        val raw = prefs.getString(KEY_OVERRIDES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val videoId = obj.optString("videoId", "").trim()
                    if (!YouTubeVideoSearchClient.isValidVideoId(videoId)) continue
                    add(
                        SavedRecord(
                            trackKey = obj.optString("trackKey", ""),
                            songSignature = obj.optString("songSignature", ""),
                            videoId = videoId,
                            title = obj.optString("title", ""),
                            channelName = obj.optString("channelName", ""),
                            durationLabel = obj.optString("durationLabel", ""),
                            viewCountText = obj.optString("viewCountText", ""),
                            viewCount = obj.optLong("viewCount", 0L),
                            thumbnailUrl = obj.optString("thumbnailUrl", ""),
                            savedAtMs = obj.optLong("savedAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAllLocked(records: List<SavedRecord>) {
        val arr = JSONArray()
        records.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("trackKey", rec.trackKey)
                    put("songSignature", rec.songSignature)
                    put("videoId", rec.videoId)
                    put("title", rec.title)
                    put("channelName", rec.channelName)
                    put("durationLabel", rec.durationLabel)
                    put("viewCountText", rec.viewCountText)
                    put("viewCount", rec.viewCount)
                    put("thumbnailUrl", rec.thumbnailUrl)
                    put("savedAtMs", rec.savedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_OVERRIDES_JSON, arr.toString()).apply()
    }

    private data class SavedRecord(
        val trackKey: String,
        val songSignature: String,
        val videoId: String,
        val title: String,
        val channelName: String,
        val durationLabel: String,
        val viewCountText: String,
        val viewCount: Long,
        val thumbnailUrl: String,
        val savedAtMs: Long
    ) {
        fun toVideoResult(): YouTubeVideoResult = YouTubeVideoResult(
            videoId = videoId,
            title = title.ifBlank { "Saved Music Video" },
            channelName = channelName,
            durationLabel = durationLabel,
            viewCountText = viewCountText,
            viewCount = viewCount,
            thumbnailUrl = thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
            relevanceScore = 1000,
            isEmbeddable = true
        )
    }

    companion object {
        private const val PREFS_NAME = "zune_youtube_video_overrides"
        private const val KEY_OVERRIDES_JSON = "saved_video_overrides_v1"
        private const val MAX_SAVED_OVERRIDES = 500
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

        fun buildSongSignature(title: String, artist: String): String {
            val cleanTitle = NON_ALNUM_REGEX.replace(
                YouTubeVideoSearchClient.cleanMusicMetadata(title).lowercase(Locale.US),
                " "
            ).trim()
            val primaryArtist = YouTubeVideoSearchClient.cleanMusicMetadata(artist)
                .split(",", "&", ";", " x ", " X ")
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
            val cleanArtist = NON_ALNUM_REGEX.replace(
                primaryArtist.lowercase(Locale.US),
                " "
            ).trim()
            if (cleanTitle.isEmpty()) return ""
            return "$cleanTitle|$cleanArtist"
        }
    }
}
