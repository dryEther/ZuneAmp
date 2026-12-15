package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.model.DeviceAudioProfile
import org.json.JSONArray

/**
 * Persistent local storage for automatic per-device audio profiles (Parametric EQ, Zune Effect,
 * ReplayGain, and Bit-Perfect state), keyed by each physical output's stable fingerprint.
 */
class DeviceAudioProfileStore(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    companion object {
        private const val PREFS_NAME = "zune_device_audio_profiles_v1"
        private const val KEY_PROFILES_JSON = "saved_device_profiles_json"
        private const val MAX_SAVED_DEVICES = 32
    }

    @Synchronized
    fun getAllProfiles(): List<DeviceAudioProfile> {
        val raw = prefs.getString(KEY_PROFILES_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = DeviceAudioProfile.fromJson(array.optJSONObject(i))
                    if (item != null) add(item)
                }
            }.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun getProfile(deviceKey: String): DeviceAudioProfile? {
        if (deviceKey.isBlank()) return null
        return getAllProfiles().firstOrNull { it.deviceKey == deviceKey }
    }

    @Synchronized
    fun saveProfile(profile: DeviceAudioProfile): List<DeviceAudioProfile> {
        if (profile.deviceKey.isBlank()) return getAllProfiles()
        val map = LinkedHashMap<String, DeviceAudioProfile>()
        getAllProfiles().forEach { map[it.deviceKey] = it }
        map[profile.deviceKey] = profile
        val trimmed = map.values
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_SAVED_DEVICES)
        persistList(trimmed)
        return trimmed
    }

    @Synchronized
    fun deleteProfile(deviceKey: String): List<DeviceAudioProfile> {
        val remaining = getAllProfiles().filterNot { it.deviceKey == deviceKey }
        persistList(remaining)
        return remaining
    }

    @Synchronized
    fun clearAll(): List<DeviceAudioProfile> {
        prefs.edit().remove(KEY_PROFILES_JSON).apply()
        return emptyList()
    }

    private fun persistList(profiles: List<DeviceAudioProfile>) {
        val array = JSONArray()
        profiles.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_PROFILES_JSON, array.toString()).apply()
    }
}
