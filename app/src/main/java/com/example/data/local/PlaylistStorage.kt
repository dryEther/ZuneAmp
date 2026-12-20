package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.example.model.Playlist
import com.example.model.Track
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent SharedPreferences storage for user-created playlists, AI-generated playlists,
 * edits to existing/system playlists, and explicit playlist deletions.
 *
 * Preserves edits and deletions across Room catalog refreshes, sync deltas, and app restarts.
 */
class PlaylistStorage(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    companion object {
        private const val PREFS_NAME = "zune_playlists_storage_v1"
        private const val KEY_SAVED_PLAYLISTS_JSON = "saved_playlists_json"
        private const val KEY_DELETED_PLAYLIST_IDS = "deleted_playlist_ids"
    }

    @Synchronized
    fun getSavedPlaylists(): List<Playlist> {
        val raw = prefs.getString(KEY_SAVED_PLAYLISTS_JSON, null)
        if (raw.isNullOrBlank()) return emptyList()
        val result = mutableListOf<Playlist>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val playlist = obj.toPlaylistOrNull() ?: continue
                result.add(playlist)
            }
        } catch (e: Exception) {
            Log.e("PlaylistStorage", "Failed to read saved playlists", e)
        }
        return result
    }

    @Synchronized
    fun getDeletedPlaylistIds(): Set<String> {
        return prefs.getStringSet(KEY_DELETED_PLAYLIST_IDS, emptySet())
            ?.toSet()
            ?: emptySet()
    }

    @Synchronized
    fun saveOrUpdatePlaylist(playlist: Playlist) {
        val current = getSavedPlaylists().toMutableList()
        val idx = current.indexOfFirst { it.id == playlist.id }
        val normalized = playlist.copy(
            trackCount = playlist.tracks.size,
            durationTotalMs = playlist.tracks.sumOf { it.durationMs },
            thumbUrl = playlist.thumbUrl.ifBlank { playlist.tracks.firstOrNull()?.thumbUrl.orEmpty() },
            updatedAtMs = if (playlist.updatedAtMs > 0L) playlist.updatedAtMs else System.currentTimeMillis()
        )
        if (idx >= 0) {
            current[idx] = normalized
        } else {
            current.add(0, normalized)
        }
        // If user explicitly saved/re-created a playlist with this ID, ensure it is not marked deleted
        val updatedDeleted = getDeletedPlaylistIds().filterNot { it == playlist.id }.toSet()
        persistState(current, updatedDeleted)
    }

    @Synchronized
    fun deletePlaylist(playlistId: String) {
        val remaining = getSavedPlaylists().filterNot { it.id == playlistId }
        val updatedDeleted = getDeletedPlaylistIds().toMutableSet().apply {
            add(playlistId)
        }
        persistState(remaining, updatedDeleted)
    }

    /**
     * Merges persisted user/AI playlists and edits with freshly computed system playlists
     * (`pl-favorites`, `pl-offline-recent-cache`, `pl-recent`), while omitting any playlist IDs
     * the user explicitly deleted.
     */
    @Synchronized
    fun mergeWithSystemPlaylists(systemPlaylists: List<Playlist>): List<Playlist> {
        val saved = getSavedPlaylists()
        val deletedIds = getDeletedPlaylistIds()
        val savedById = saved.associateBy { it.id }

        // User-created & AI-generated playlists (newest/updated first), excluding deleted IDs
        val customAndAi = saved.filter { savedPl ->
            savedPl.id !in deletedIds && systemPlaylists.none { sys -> sys.id == savedPl.id }
        }

        // System playlists: replace with edited version if present in savedById, omit if deleted
        val mergedSystem = systemPlaylists.mapNotNull { sys ->
            if (sys.id in deletedIds) {
                null
            } else {
                savedById[sys.id] ?: sys.copy(isSystemPlaylist = true)
            }
        }

        return customAndAi + mergedSystem
    }

    @Synchronized
    fun clearAll() {
        prefs.edit().clear().apply()
    }

    /**
     * Removes legacy SharedPreferences playlists belonging to [serverId] or whose tracks
     * exclusively came from [exclusiveRemovedTrackKeys] / [removedOrigins].
     */
    @Synchronized
    fun removePlaylistsForServer(
        serverId: String,
        exclusiveRemovedTrackKeys: Set<String>,
        removedOrigins: Set<String>
    ) {
        if (serverId.isBlank() && exclusiveRemovedTrackKeys.isEmpty() && removedOrigins.isEmpty()) return
        val normalizedOrigins = removedOrigins
            .map { it.trim().trimEnd('/').lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
        val current = getSavedPlaylists()
        if (current.isEmpty()) return

        fun trackBelongsToRemoved(track: Track): Boolean {
            val key = track.ratingKey.ifBlank { track.id }
            if (key.isNotBlank() && key in exclusiveRemovedTrackKeys) return true
            if (normalizedOrigins.isNotEmpty()) {
                val streamLower = track.streamUrl.lowercase()
                val thumbLower = track.thumbUrl.lowercase()
                if (normalizedOrigins.any { (streamLower.isNotBlank() && streamLower.contains(it)) || (thumbLower.isNotBlank() && thumbLower.contains(it)) }) {
                    return true
                }
            }
            return false
        }

        val kept = current.mapNotNull { pl ->
            when {
                serverId.isNotBlank() && pl.serverId == serverId -> null
                pl.tracks.isNotEmpty() -> {
                    val remainingTracks = pl.tracks.filterNot(::trackBelongsToRemoved)
                    when {
                        remainingTracks.isEmpty() -> null
                        remainingTracks.size == pl.tracks.size -> pl
                        else -> pl.copy(
                            tracks = remainingTracks,
                            trackCount = remainingTracks.size,
                            durationTotalMs = remainingTracks.sumOf { it.durationMs },
                            thumbUrl = remainingTracks.firstOrNull()?.thumbUrl.orEmpty()
                        )
                    }
                }
                else -> pl
            }
        }
        if (kept.size != current.size || kept != current) {
            persistState(kept, getDeletedPlaylistIds())
        }
    }

    private fun persistState(playlists: List<Playlist>, deletedIds: Set<String>) {
        try {
            val array = JSONArray()
            for (pl in playlists) {
                array.put(pl.toJsonObject())
            }
            prefs.edit()
                .putString(KEY_SAVED_PLAYLISTS_JSON, array.toString())
                .putStringSet(KEY_DELETED_PLAYLIST_IDS, deletedIds)
                .apply()
        } catch (e: Exception) {
            Log.e("PlaylistStorage", "Failed to persist playlists", e)
        }
    }

    private fun Playlist.toJsonObject(): JSONObject {
        val trackArray = JSONArray()
        for (trk in tracks) {
            trackArray.put(trk.toJsonObject())
        }
        return JSONObject().apply {
            put("id", id)
            put("title", title)
            put("description", description)
            put("trackCount", tracks.size)
            put("durationTotalMs", tracks.sumOf { it.durationMs })
            put("thumbUrl", thumbUrl)
            put("isAiGenerated", isAiGenerated)
            put("isSystemPlaylist", isSystemPlaylist)
            put("aiPrompt", aiPrompt)
            put("aiProviderLabel", aiProviderLabel)
            put("updatedAtMs", updatedAtMs)
            put("tracks", trackArray)
        }
    }

    private fun JSONObject.toPlaylistOrNull(): Playlist? {
        val id = optString("id", "").trim()
        if (id.isBlank()) return null
        val tracksJson = optJSONArray("tracks")
        val tracksList = mutableListOf<Track>()
        if (tracksJson != null) {
            for (i in 0 until tracksJson.length()) {
                val tObj = tracksJson.optJSONObject(i) ?: continue
                tObj.toTrackOrNull()?.let { tracksList.add(it) }
            }
        }
        return Playlist(
            id = id,
            title = optString("title", "Untitled Playlist"),
            description = optString("description", ""),
            trackCount = tracksList.size,
            durationTotalMs = tracksList.sumOf { it.durationMs },
            thumbUrl = optString("thumbUrl", "").ifBlank { tracksList.firstOrNull()?.thumbUrl.orEmpty() },
            tracks = tracksList,
            isAiGenerated = optBoolean("isAiGenerated", id.startsWith("ai_")),
            isSystemPlaylist = optBoolean("isSystemPlaylist", false),
            aiPrompt = optString("aiPrompt", ""),
            aiProviderLabel = optString("aiProviderLabel", ""),
            updatedAtMs = optLong("updatedAtMs", 0L)
        )
    }

    private fun Track.toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("ratingKey", ratingKey)
            put("parentRatingKey", parentRatingKey)
            put("title", title)
            put("artist", artist)
            put("album", album)
            put("durationMs", durationMs)
            put("streamUrl", streamUrl)
            put("thumbUrl", thumbUrl)
            put("artistThumbUrl", artistThumbUrl)
            put("year", year)
            put("genre", genre)
            put("bitrate", bitrate)
            put("format", format)
            put("trackIndex", trackIndex)
            put("isFavorite", isFavorite)
            put("lyrics", lyrics)
            put("addedAt", addedAt)
            put("lastViewedAt", lastViewedAt)
            put("viewCount", viewCount)
            put("fileSizeBytes", fileSizeBytes)
            put("filePath", filePath)
            put("languageCode", languageCode)
        }
    }

    private fun JSONObject.toTrackOrNull(): Track? {
        val ratingKey = optString("ratingKey", "")
        val id = optString("id", "").ifBlank { ratingKey }
        if (id.isBlank()) return null
        return Track(
            id = id,
            ratingKey = ratingKey.ifBlank { id },
            parentRatingKey = optString("parentRatingKey", ""),
            title = optString("title", "Unknown Track"),
            artist = optString("artist", "Unknown Artist"),
            album = optString("album", "Unknown Album"),
            durationMs = optLong("durationMs", 0L),
            streamUrl = optString("streamUrl", ""),
            thumbUrl = optString("thumbUrl", ""),
            artistThumbUrl = optString("artistThumbUrl", ""),
            year = optInt("year", 0),
            genre = optString("genre", "Music"),
            bitrate = optString("bitrate", ""),
            format = optString("format", ""),
            trackIndex = optInt("trackIndex", 1),
            isFavorite = optBoolean("isFavorite", false),
            lyrics = optString("lyrics", ""),
            addedAt = optLong("addedAt", 0L),
            lastViewedAt = optLong("lastViewedAt", 0L),
            viewCount = optInt("viewCount", 0),
            fileSizeBytes = optLong("fileSizeBytes", 0L),
            filePath = optString("filePath", ""),
            languageCode = optString("languageCode", "")
        )
    }
}
