package com.example.data.local

import android.content.Context
import com.example.model.PlexRating
import org.json.JSONArray
import org.json.JSONObject

enum class PlexRatedItemType {
    TRACK,
    ALBUM,
    ARTIST
}

data class PendingRatingSync(
    val serverId: String,
    val ratingKey: String,
    val itemType: PlexRatedItemType,
    val userRating: Float,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Pure coalescing queue helper (unit-testable without Android dependencies) that ensures
 * rapid repeated rating changes for the same `(serverId, ratingKey)` collapse into a single
 * latest sync operation.
 */
object PendingRatingQueueCoalescer {
    fun upsert(
        existing: List<PendingRatingSync>,
        incoming: PendingRatingSync
    ): List<PendingRatingSync> {
        val normalized = incoming.copy(
            userRating = PlexRating.normalizePlexRating(incoming.userRating)
        )
        val filtered = existing.filterNot {
            it.serverId == normalized.serverId && it.ratingKey == normalized.ratingKey
        }
        return filtered + normalized
    }

    fun remove(
        existing: List<PendingRatingSync>,
        serverId: String,
        ratingKey: String
    ): List<PendingRatingSync> {
        return existing.filterNot { it.serverId == serverId && it.ratingKey == ratingKey }
    }
}

/**
 * Persistent offline-first retry queue for Plex ratings.
 * When a user rates a track, album, or artist while offline or when the Plex server is
 * temporarily unreachable, the rating is saved locally and flushed automatically once
 * the server is reachable again.
 */
class PlexRatingSyncQueue(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun enqueue(item: PendingRatingSync): Int {
        val updated = PendingRatingQueueCoalescer.upsert(loadAllLocked(), item)
        saveAllLocked(updated)
        return updated.size
    }

    @Synchronized
    fun remove(serverId: String, ratingKey: String): Int {
        val updated = PendingRatingQueueCoalescer.remove(loadAllLocked(), serverId, ratingKey)
        saveAllLocked(updated)
        return updated.size
    }

    @Synchronized
    fun getPendingForServer(serverId: String): List<PendingRatingSync> {
        if (serverId.isBlank()) return emptyList()
        return loadAllLocked().filter { it.serverId == serverId }.sortedBy { it.updatedAtMs }
    }

    @Synchronized
    fun getAllPending(): List<PendingRatingSync> = loadAllLocked().sortedBy { it.updatedAtMs }

    @Synchronized
    fun count(): Int = loadAllLocked().size

    @Synchronized
    fun clearForServer(serverId: String): Int {
        if (serverId.isBlank()) return loadAllLocked().size
        val updated = loadAllLocked().filterNot { it.serverId == serverId }
        saveAllLocked(updated)
        return updated.size
    }

    private fun loadAllLocked(): List<PendingRatingSync> {
        val raw = prefs.getString(KEY_PENDING_LIST, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<PendingRatingSync>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val serverId = obj.optString("serverId", "").trim()
                val ratingKey = obj.optString("ratingKey", "").trim()
                if (serverId.isEmpty() || ratingKey.isEmpty()) continue
                val typeName = obj.optString("itemType", PlexRatedItemType.TRACK.name)
                val type = runCatching { PlexRatedItemType.valueOf(typeName) }
                    .getOrDefault(PlexRatedItemType.TRACK)
                val rating = PlexRating.normalizePlexRating(obj.optDouble("userRating", 0.0).toFloat())
                val updatedAt = obj.optLong("updatedAtMs", 0L)
                result.add(
                    PendingRatingSync(
                        serverId = serverId,
                        ratingKey = ratingKey,
                        itemType = type,
                        userRating = rating,
                        updatedAtMs = updatedAt
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveAllLocked(items: List<PendingRatingSync>) {
        val array = JSONArray()
        items.forEach { item ->
            val obj = JSONObject()
            obj.put("serverId", item.serverId)
            obj.put("ratingKey", item.ratingKey)
            obj.put("itemType", item.itemType.name)
            obj.put("userRating", item.userRating.toDouble())
            obj.put("updatedAtMs", item.updatedAtMs)
            array.put(obj)
        }
        prefs.edit().putString(KEY_PENDING_LIST, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "zune_plex_pending_ratings_v1"
        private const val KEY_PENDING_LIST = "pending_ratings_json"
    }
}
