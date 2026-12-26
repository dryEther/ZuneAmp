package com.example.model

import android.media.AudioDeviceInfo
import android.os.Build
import androidx.compose.runtime.Immutable
import com.example.data.player.ReplayGainMode
import org.json.JSONObject
import java.util.Locale

/**
 * Snapshot of the 4 core per-device audio settings automatically saved and restored when
 * "Auto EQ per Device" is enabled in Settings:
 * 1. 8-Band Parametric EQ (enabled state, bands, preamp, anti-clip, preset)
 * 2. The Zune Effect (0 = Off, 1 = Zune Effect, 2 = Zune Effect +)
 * 3. ReplayGain loudness normalization mode
 * 4. Bit-Perfect Streaming state
 */
@Immutable
data class DeviceAudioProfile(
    val deviceKey: String,
    val displayName: String,
    val deviceTypeLabel: String,
    val parametricEq: ParametricEqConfig = ParametricEqConfig(),
    val zuneEffectLevel: Int = 0,
    val vinylFilter: VinylFilterConfig = VinylFilterConfig(),
    val replayGainMode: ReplayGainMode = ReplayGainMode.TRACK,
    val bitPerfectEnabled: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toSummaryLabel(): String {
        val dspPart = when {
            bitPerfectEnabled -> "Bit-Perfect"
            zuneEffectLevel == 2 -> "Zune Effect +"
            zuneEffectLevel == 1 -> "Zune Effect"
            vinylFilter.enabled -> "Vinyl (${vinylFilter.statusBadgeLabel()})"
            parametricEq.enabled -> {
                val presetId = parametricEq.activePresetId.trim()
                val preset = presetId
                    .takeIf { it.isNotBlank() && !it.equals("flat", ignoreCase = true) && !it.equals("custom", ignoreCase = true) }
                    ?.replace('_', ' ')
                    ?.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
                if (preset != null) "PEQ ($preset)" else "PEQ Active"
            }
            else -> "Flat / Bypass"
        }
        val rgPart = when (replayGainMode) {
            ReplayGainMode.OFF -> "RG Off"
            ReplayGainMode.TRACK -> "RG Track"
            ReplayGainMode.ALBUM -> "RG Album"
        }
        return "$dspPart • $rgPart"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceKey", deviceKey)
        put("displayName", displayName)
        put("deviceTypeLabel", deviceTypeLabel)
        put("parametricEq", parametricEq.serialize())
        put("zuneEffectLevel", zuneEffectLevel.coerceIn(0, 2))
        put("vinylFilter", vinylFilter.serialize())
        put("replayGainMode", replayGainMode.id)
        put("bitPerfectEnabled", bitPerfectEnabled)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

        fun fromJson(json: JSONObject?): DeviceAudioProfile? {
            if (json == null) return null
            val key = json.optString("deviceKey", "").trim()
            if (key.isBlank()) return null
            val name = json.optString("displayName", "Audio Output").ifBlank { "Audio Output" }
            val typeLabel = json.optString("deviceTypeLabel", "Audio Output").ifBlank { "Audio Output" }
            val rawPeq = ParametricEqConfig.deserialize(json.optString("parametricEq", ""))
            val zuneLevel = json.optInt("zuneEffectLevel", 0).coerceIn(0, 2)
            val rawVinyl = VinylFilterConfig.deserialize(json.optString("vinylFilter", ""))
            val rgMode = ReplayGainMode.fromId(json.optString("replayGainMode", ReplayGainMode.TRACK.id))
            val bitPerfect = json.optBoolean("bitPerfectEnabled", false)
            val updatedAt = json.optLong("updatedAtMs", 0L)

            // Enforce mutual exclusion invariant on deserialization
            val normalizedZune = if (bitPerfect) 0 else zuneLevel
            val normalizedVinyl = if (bitPerfect || normalizedZune > 0) rawVinyl.copy(enabled = false) else rawVinyl
            val normalizedPeq = if (bitPerfect || normalizedZune > 0 || normalizedVinyl.enabled) {
                rawPeq.copy(enabled = false)
            } else {
                rawPeq
            }

            return DeviceAudioProfile(
                deviceKey = key,
                displayName = name,
                deviceTypeLabel = typeLabel,
                parametricEq = normalizedPeq,
                zuneEffectLevel = normalizedZune,
                vinylFilter = normalizedVinyl,
                replayGainMode = rgMode,
                bitPerfectEnabled = bitPerfect,
                updatedAtMs = updatedAt
            )
        }

        /**
         * Generates a stable, reboot-proof identifier for a physical Android audio output
         * (distinct Bluetooth headphones/car stereos, USB DACs, wired headphones, built-in speaker)
         * using only `AudioDeviceInfo` metadata (zero dangerous runtime permissions).
         */
        fun buildStableAudioDeviceKey(
            deviceType: Int,
            productName: String,
            address: String = ""
        ): String {
            val category = when {
                deviceType == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    deviceType == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    deviceType == AudioDeviceInfo.TYPE_USB_ACCESSORY -> "usb_dac"

                deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (deviceType == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            deviceType == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                            deviceType == AudioDeviceInfo.TYPE_BLE_BROADCAST)) ||
                    deviceType == AudioDeviceInfo.TYPE_HEARING_AID -> "bluetooth"

                deviceType == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    deviceType == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    deviceType == AudioDeviceInfo.TYPE_AUX_LINE -> "wired"

                deviceType == AudioDeviceInfo.TYPE_HDMI ||
                    deviceType == AudioDeviceInfo.TYPE_HDMI_ARC ||
                    deviceType == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                    deviceType == AudioDeviceInfo.TYPE_LINE_DIGITAL -> "line_out"

                deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    deviceType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "builtin_speaker"

                else -> "output_$deviceType"
            }

            if (category == "builtin_speaker") {
                return "builtin_speaker::device"
            }

            val cleanName = normalizeToken(productName)
            val cleanAddr = normalizeToken(address)
            val suffix = when {
                cleanName.isNotBlank() && cleanName !in GENERIC_DEVICE_NAMES -> cleanName
                cleanAddr.isNotBlank() -> cleanAddr
                else -> "default"
            }
            return "$category::$suffix"
        }

        private val GENERIC_DEVICE_NAMES = setOf(
            "system_audio_output",
            "audio_output",
            "usb_audio_device",
            "wired_headphones",
            "wired_headset",
            "built_in_speaker",
            "builtin_speaker",
            "phone",
            "android"
        )

        private fun normalizeToken(raw: String): String =
            NON_ALNUM_REGEX.replace(raw.trim().lowercase(Locale.US), "_").trim('_')

        /**
         * Extracts the 4 managed per-device audio properties from [settings].
         */
        fun fromPlaybackSettings(
            deviceKey: String,
            displayName: String,
            deviceTypeLabel: String,
            settings: PlaybackSettings,
            nowMs: Long = System.currentTimeMillis()
        ): DeviceAudioProfile = DeviceAudioProfile(
            deviceKey = deviceKey,
            displayName = displayName.ifBlank { "Audio Output" },
            deviceTypeLabel = deviceTypeLabel.ifBlank { "Audio Output" },
            parametricEq = settings.parametricEq,
            zuneEffectLevel = settings.zuneEffectLevel.coerceIn(0, 2),
            vinylFilter = settings.vinylFilter.normalized(),
            replayGainMode = settings.replayGainMode,
            bitPerfectEnabled = settings.bitPerfectStreamingEnabled,
            updatedAtMs = nowMs
        )

        /**
         * Applies a saved [profile] onto [current] playback settings while strictly preserving
         * 4-way mutual exclusivity between Bit-Perfect, The Zune Effect, Vinyl Warmth, and PEQ.
         */
        fun applyToPlaybackSettings(
            current: PlaybackSettings,
            profile: DeviceAudioProfile
        ): PlaybackSettings {
            val base = current.copy(replayGainMode = profile.replayGainMode)
            return when {
                profile.bitPerfectEnabled -> base.copy(
                    bitPerfectStreamingEnabled = true,
                    zuneEffectLevel = 0,
                    vinylFilter = profile.vinylFilter.copy(enabled = false),
                    parametricEq = profile.parametricEq.copy(enabled = false)
                )
                profile.zuneEffectLevel > 0 -> base.copy(
                    bitPerfectStreamingEnabled = false,
                    zuneEffectLevel = profile.zuneEffectLevel.coerceIn(0, 2),
                    vinylFilter = profile.vinylFilter.copy(enabled = false),
                    parametricEq = profile.parametricEq.copy(enabled = false)
                )
                profile.vinylFilter.enabled -> base.copy(
                    bitPerfectStreamingEnabled = false,
                    zuneEffectLevel = 0,
                    vinylFilter = profile.vinylFilter.normalized(),
                    parametricEq = profile.parametricEq.copy(enabled = false)
                )
                profile.parametricEq.enabled -> base.copy(
                    bitPerfectStreamingEnabled = false,
                    zuneEffectLevel = 0,
                    vinylFilter = profile.vinylFilter.copy(enabled = false),
                    parametricEq = profile.parametricEq.copy(enabled = true)
                )
                else -> base.copy(
                    bitPerfectStreamingEnabled = false,
                    zuneEffectLevel = 0,
                    vinylFilter = profile.vinylFilter.copy(enabled = false),
                    parametricEq = profile.parametricEq.copy(enabled = false)
                )
            }
        }

        /**
         * Returns true if any per-device audio settings changed between [old] and [updated].
         */
        fun hasManagedAudioSettingsChanged(
            old: PlaybackSettings,
            updated: PlaybackSettings
        ): Boolean = old.parametricEq != updated.parametricEq ||
            old.zuneEffectLevel != updated.zuneEffectLevel ||
            old.vinylFilter != updated.vinylFilter ||
            old.replayGainMode != updated.replayGainMode ||
            old.bitPerfectStreamingEnabled != updated.bitPerfectStreamingEnabled
    }
}
