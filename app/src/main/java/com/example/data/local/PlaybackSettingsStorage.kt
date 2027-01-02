package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.data.player.ReplayGainMode
import com.example.model.AppSkinMode
import com.example.model.AtmosphereType
import com.example.model.DjMode
import com.example.model.OpenAiProviderConfig
import com.example.model.ParametricEqConfig
import com.example.model.PlaybackSettings
import com.example.model.ProgressBarStyle
import com.example.model.RepeatMode
import com.example.model.VinylFilterConfig

/**
 * Permanent SharedPreferences storage for Playback Settings, including Shuffle, Repeat,
 * Crossfade duration, Guest DJ mode, background Atmosphere selection, active Skin Mode,
 * and downloaded Customization Pack IDs. Preserved across app restarts.
 */
class PlaybackSettingsStorage(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    companion object {
        private const val PREFS_NAME = "zune_playback_settings_v1"
        private const val KEY_CROSSFADE_ENABLED = "crossfade_enabled"
        private const val KEY_CROSSFADE_DURATION = "crossfade_duration"
        private const val KEY_ATMOSPHERE_TYPE = "atmosphere_type"
        private const val KEY_ATMOSPHERE_VOLUME = "atmosphere_volume"
        private const val KEY_DYNAMIC_EFFECTS = "dynamic_effects_enabled"
        private const val KEY_DYNAMIC_BACKDROP_BLUR = "dynamic_backdrop_blur_enabled"
        private const val KEY_BACKDROP_BLUR_SCALE = "backdrop_blur_scale"
        private const val KEY_SHUFFLE_ENABLED = "shuffle_enabled"
        private const val KEY_REPEAT_MODE = "repeat_mode"
        private const val KEY_SMART_SHUFFLE_ENABLED = "smart_shuffle_enabled"
        private const val KEY_DJ_MODE = "dj_mode"
        private const val KEY_NOTIFICATION_PLAYER_ENABLED = "notification_player_enabled"
        private const val KEY_LOCK_SCREEN_INFO_ENABLED = "lock_screen_info_enabled"
        private const val KEY_KEEP_SCREEN_ON_NOW_PLAYING = "keep_screen_on_now_playing"
        private const val KEY_KEEP_SCREEN_ON_DOCK_MODE = "keep_screen_on_dock_mode_v1"
        private const val KEY_TABLET_PERSISTENT_NP_PANE = "tablet_persistent_now_playing_pane_v1"
        private const val KEY_WIDGET_SHOW_AUDIO_BADGE = "widget_show_audio_mode_badge_v1"
        private const val KEY_WIDGET_SHOW_CAR_MODE = "widget_show_car_mode_action_v1"
        private const val KEY_WATCH_CONTROL_ENABLED = "watch_control_enabled"
        private const val KEY_BIT_PERFECT_STREAMING_ENABLED = "bit_perfect_streaming_enabled"
        private const val KEY_ADAPTIVE_AUDIO_STREAMING_ENABLED = "adaptive_audio_streaming_enabled"
        private const val KEY_ALWAYS_TRANSCODE_ON_MOBILE_DATA = "always_transcode_on_mobile_data"
        private const val KEY_MOBILE_DATA_MAX_BITRATE_KBPS = "mobile_data_max_bitrate_kbps"
        private const val KEY_USB_DAC_SUPPORT_ENABLED = "usb_dac_support_enabled"
        private const val KEY_USB_DAC_AUTO_BIT_PERFECT = "usb_dac_auto_bit_perfect"
        private const val KEY_USB_DAC_UNPLUG_AUTO_PAUSE = "usb_dac_unplug_auto_pause"
        private const val KEY_PROGRESS_BAR_STYLE = "progress_bar_style"
        private const val KEY_OPENAI_ENABLED = "openai_provider_enabled"
        private const val KEY_OPENAI_LABEL = "openai_provider_label"
        private const val KEY_OPENAI_BASE_URL = "openai_provider_base_url"
        private const val KEY_OPENAI_API_KEY = "openai_provider_api_key"
        private const val KEY_OPENAI_MODEL = "openai_provider_model"
        private const val KEY_ACTIVE_SKIN_MODE = "active_skin_mode"
        private const val KEY_INSTALLED_SKIN_PACK_IDS = "installed_skin_pack_ids"
        private const val KEY_PARAMETRIC_EQ_CONFIG = "parametric_eq_config_v1"
        private const val KEY_ZUNE_EFFECT_ENABLED = "zune_effect_enabled_v1"
        private const val KEY_ZUNE_EFFECT_LEVEL = "zune_effect_level_v1"
        private const val KEY_VINYL_FILTER_CONFIG = "vinyl_filter_config_v1"
        private const val KEY_REPLAY_GAIN_MODE = "replay_gain_mode_v1"
        private const val KEY_AUTO_EQ_PER_DEVICE_ENABLED = "auto_eq_per_device_enabled_v1"
        private const val KEY_MIGRATED_SMART_MOBILE_ABR_V1 = "migrated_smart_mobile_abr_v1"
        private const val KEY_MIGRATED_SERVER_TRANSCODE_DEFAULT_V2 = "migrated_server_transcode_default_v2"
        private const val KEY_PREDICTIVE_RADIO_CACHE_ENABLED = "predictive_radio_cache_enabled_v1"
        private const val KEY_PREDICTIVE_CACHE_WIFI_ONLY = "predictive_cache_wifi_only_v1"
        private const val KEY_PREDICTIVE_QUEUE_LOOKAHEAD = "predictive_queue_lookahead_v1"
        private const val KEY_PREDICTIVE_LYRICS_PREFETCH = "predictive_lyrics_prefetch_v1"
    }

    @Synchronized
    fun getSettings(): PlaybackSettings {
        val crossfadeEnabled = prefs.getBoolean(KEY_CROSSFADE_ENABLED, true)
        val crossfadeDuration = prefs.getInt(KEY_CROSSFADE_DURATION, 6)
        val activeSkinId = prefs.getString(KEY_ACTIVE_SKIN_MODE, AppSkinMode.ZUNE_CLASSIC.id).orEmpty()
        val activeSkinMode = AppSkinMode.fromId(activeSkinId)
        val installedPackIds = prefs.getStringSet(KEY_INSTALLED_SKIN_PACK_IDS, emptySet())
            ?.toSet()
            ?: emptySet()

        val atmosphereId = prefs.getString(KEY_ATMOSPHERE_TYPE, AtmosphereType.NONE.id).orEmpty()
        val rawAtmosphereType = AtmosphereType.entries.find { it.id == atmosphereId } ?: AtmosphereType.NONE
        val atmosphereType = rawAtmosphereType.mapToSkin(activeSkinMode)
        val volume = prefs.getFloat(KEY_ATMOSPHERE_VOLUME, 0.35f)
        val dynamicEffects = prefs.getBoolean(KEY_DYNAMIC_EFFECTS, true)
        val dynamicBackdropBlur = prefs.getBoolean(KEY_DYNAMIC_BACKDROP_BLUR, true)
        val backdropBlurScale = prefs.getFloat(KEY_BACKDROP_BLUR_SCALE, 1.0f)
        val shuffleEnabled = prefs.getBoolean(KEY_SHUFFLE_ENABLED, false)
        val repeatModeStr = prefs.getString(KEY_REPEAT_MODE, RepeatMode.OFF.name).orEmpty()
        val repeatMode = RepeatMode.entries.find { it.name == repeatModeStr } ?: RepeatMode.OFF
        val smartShuffleEnabled = prefs.getBoolean(KEY_SMART_SHUFFLE_ENABLED, true)
        val djModeId = prefs.getString(KEY_DJ_MODE, DjMode.OFF.id).orEmpty()
        val djMode = DjMode.fromId(djModeId)
        val notificationPlayerEnabled = prefs.getBoolean(KEY_NOTIFICATION_PLAYER_ENABLED, true)
        val lockScreenInfoEnabled = prefs.getBoolean(KEY_LOCK_SCREEN_INFO_ENABLED, true)
        val keepScreenOnNowPlaying = prefs.getBoolean(KEY_KEEP_SCREEN_ON_NOW_PLAYING, false)
        val keepScreenOnDockMode = prefs.getBoolean(KEY_KEEP_SCREEN_ON_DOCK_MODE, true)
        val tabletPersistentNowPlayingPaneEnabled = prefs.getBoolean(KEY_TABLET_PERSISTENT_NP_PANE, true)
        val widgetShowAudioModeBadge = prefs.getBoolean(KEY_WIDGET_SHOW_AUDIO_BADGE, true)
        val widgetShowCarModeAction = prefs.getBoolean(KEY_WIDGET_SHOW_CAR_MODE, true)
        val watchControlEnabled = prefs.getBoolean(KEY_WATCH_CONTROL_ENABLED, true)
        val bitPerfectStreamingEnabled = prefs.getBoolean(KEY_BIT_PERFECT_STREAMING_ENABLED, false)
        var adaptiveAudioStreamingEnabled = prefs.getBoolean(KEY_ADAPTIVE_AUDIO_STREAMING_ENABLED, false)
        if (!prefs.getBoolean(KEY_MIGRATED_SERVER_TRANSCODE_DEFAULT_V2, false)) {
            // One-time upgrade from legacy adaptiveAudioStreamingEnabled=true default so Wi-Fi always
            // streams Original directly without mid-song transcode rate cycling unless explicitly opted in.
            adaptiveAudioStreamingEnabled = false
            prefs.edit()
                .putBoolean(KEY_ADAPTIVE_AUDIO_STREAMING_ENABLED, false)
                .putBoolean(KEY_MIGRATED_SERVER_TRANSCODE_DEFAULT_V2, true)
                .apply()
        }
        val mobileDataMaxBitrateKbps = prefs.getInt(KEY_MOBILE_DATA_MAX_BITRATE_KBPS, 128).coerceIn(64, 320)
        var alwaysTranscodeOnMobileData = prefs.getBoolean(KEY_ALWAYS_TRANSCODE_ON_MOBILE_DATA, false)
        if (!prefs.getBoolean(KEY_MIGRATED_SMART_MOBILE_ABR_V1, false)) {
            // One-time upgrade from legacy hardcoded default (true @ 128 kbps) so 5G+/LTE uses Smart Adaptive up to Original FLAC
            if (alwaysTranscodeOnMobileData && mobileDataMaxBitrateKbps == 128) {
                alwaysTranscodeOnMobileData = false
                prefs.edit()
                    .putBoolean(KEY_ALWAYS_TRANSCODE_ON_MOBILE_DATA, false)
                    .putBoolean(KEY_MIGRATED_SMART_MOBILE_ABR_V1, true)
                    .apply()
            } else {
                prefs.edit().putBoolean(KEY_MIGRATED_SMART_MOBILE_ABR_V1, true).apply()
            }
        }
        val usbDacSupportEnabled = prefs.getBoolean(KEY_USB_DAC_SUPPORT_ENABLED, true)
        val usbDacAutoBitPerfect = prefs.getBoolean(KEY_USB_DAC_AUTO_BIT_PERFECT, true)
        val usbDacUnplugAutoPause = prefs.getBoolean(KEY_USB_DAC_UNPLUG_AUTO_PAUSE, true)
        val progressBarStyleId = prefs.getString(KEY_PROGRESS_BAR_STYLE, ProgressBarStyle.SIMPLE.id).orEmpty()
        val progressBarStyle = ProgressBarStyle.entries.find { it.id == progressBarStyleId } ?: ProgressBarStyle.SIMPLE

        val openAiEnabled = prefs.getBoolean(KEY_OPENAI_ENABLED, false)
        val openAiLabel = prefs.getString(KEY_OPENAI_LABEL, "OpenAI Compatible").orEmpty().ifBlank { "OpenAI Compatible" }
        val openAiBaseUrl = prefs.getString(KEY_OPENAI_BASE_URL, "https://api.openai.com/v1").orEmpty().ifBlank { "https://api.openai.com/v1" }
        val rawOpenAiApiKey = prefs.getString(KEY_OPENAI_API_KEY, "").orEmpty()
        val decryptedOpenAiKey = KeystoreSecretVault.decrypt(rawOpenAiApiKey)
        if (decryptedOpenAiKey.needsMigration && decryptedOpenAiKey.value.isNotEmpty()) {
            prefs.edit()
                .putString(KEY_OPENAI_API_KEY, KeystoreSecretVault.encrypt(decryptedOpenAiKey.value))
                .apply()
        }
        val openAiApiKey = decryptedOpenAiKey.value
        val openAiModel = prefs.getString(KEY_OPENAI_MODEL, "gpt-4o-mini").orEmpty().ifBlank { "gpt-4o-mini" }
        val rawParametricEq = ParametricEqConfig.deserialize(prefs.getString(KEY_PARAMETRIC_EQ_CONFIG, null))
        val zuneEffectLevel = if (prefs.contains(KEY_ZUNE_EFFECT_LEVEL)) {
            prefs.getInt(KEY_ZUNE_EFFECT_LEVEL, 0).coerceIn(0, 2)
        } else if (prefs.getBoolean(KEY_ZUNE_EFFECT_ENABLED, false)) {
            1
        } else {
            0
        }
        val rawVinylFilter = VinylFilterConfig.deserialize(prefs.getString(KEY_VINYL_FILTER_CONFIG, null))
        val vinylFilter = if ((bitPerfectStreamingEnabled || zuneEffectLevel > 0) && rawVinylFilter.enabled) {
            rawVinylFilter.copy(enabled = false)
        } else {
            rawVinylFilter
        }
        val parametricEq = if ((bitPerfectStreamingEnabled || zuneEffectLevel > 0 || vinylFilter.enabled) && rawParametricEq.enabled) {
            rawParametricEq.copy(enabled = false)
        } else {
            rawParametricEq
        }

        val replayGainMode = ReplayGainMode.fromId(
            prefs.getString(KEY_REPLAY_GAIN_MODE, ReplayGainMode.TRACK.id)
        )
        val autoEqPerDeviceEnabled = prefs.getBoolean(KEY_AUTO_EQ_PER_DEVICE_ENABLED, false)
        val predictiveRadioCacheEnabled = prefs.getBoolean(KEY_PREDICTIVE_RADIO_CACHE_ENABLED, true)
        val predictiveCacheWifiOnly = prefs.getBoolean(KEY_PREDICTIVE_CACHE_WIFI_ONLY, true)
        val predictiveQueueLookaheadTracks = prefs.getInt(KEY_PREDICTIVE_QUEUE_LOOKAHEAD, 6).coerceIn(3, 10)
        val predictiveLyricsPrefetchEnabled = prefs.getBoolean(KEY_PREDICTIVE_LYRICS_PREFETCH, true)

        return PlaybackSettings(
            crossfadeEnabled = crossfadeEnabled,
            crossfadeDurationSeconds = crossfadeDuration.coerceIn(2, 12),
            selectedAtmosphere = atmosphereType,
            atmosphereVolume = volume.coerceIn(0.0f, 1.0f),
            dynamicEffectsEnabled = dynamicEffects,
            dynamicBackdropBlurEnabled = dynamicBackdropBlur,
            backdropBlurScale = backdropBlurScale.coerceIn(0.25f, 2.0f),
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeatMode,
            smartShuffleEnabled = smartShuffleEnabled,
            djMode = djMode,
            notificationPlayerEnabled = notificationPlayerEnabled,
            lockScreenInfoEnabled = lockScreenInfoEnabled,
            keepScreenOnNowPlaying = keepScreenOnNowPlaying,
            keepScreenOnDockMode = keepScreenOnDockMode,
            tabletPersistentNowPlayingPaneEnabled = tabletPersistentNowPlayingPaneEnabled,
            widgetShowAudioModeBadge = widgetShowAudioModeBadge,
            widgetShowCarModeAction = widgetShowCarModeAction,
            watchControlEnabled = watchControlEnabled,
            bitPerfectStreamingEnabled = bitPerfectStreamingEnabled,
            adaptiveAudioStreamingEnabled = adaptiveAudioStreamingEnabled,
            alwaysTranscodeOnMobileData = alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = mobileDataMaxBitrateKbps,
            usbDacSupportEnabled = usbDacSupportEnabled,
            usbDacAutoBitPerfect = usbDacAutoBitPerfect,
            usbDacUnplugAutoPause = usbDacUnplugAutoPause,
            progressBarStyle = progressBarStyle,
            openAiProvider = OpenAiProviderConfig(
                enabled = openAiEnabled,
                providerLabel = openAiLabel,
                apiBaseUrl = openAiBaseUrl,
                apiKey = openAiApiKey,
                model = openAiModel
            ),
            activeSkinMode = activeSkinMode,
            installedSkinPackIds = installedPackIds,
            parametricEq = parametricEq,
            zuneEffectLevel = zuneEffectLevel,
            vinylFilter = vinylFilter,
            replayGainMode = replayGainMode,
            autoEqPerDeviceEnabled = autoEqPerDeviceEnabled,
            predictiveRadioCacheEnabled = predictiveRadioCacheEnabled,
            predictiveCacheWifiOnly = predictiveCacheWifiOnly,
            predictiveQueueLookaheadTracks = predictiveQueueLookaheadTracks,
            predictiveLyricsPrefetchEnabled = predictiveLyricsPrefetchEnabled
        )
    }

    @Synchronized
    fun saveSettings(settings: PlaybackSettings) {
        prefs.edit()
            .putBoolean(KEY_CROSSFADE_ENABLED, settings.crossfadeEnabled)
            .putInt(KEY_CROSSFADE_DURATION, settings.crossfadeDurationSeconds)
            .putString(KEY_ATMOSPHERE_TYPE, settings.selectedAtmosphere.id)
            .putFloat(KEY_ATMOSPHERE_VOLUME, settings.atmosphereVolume)
            .putBoolean(KEY_DYNAMIC_EFFECTS, settings.dynamicEffectsEnabled)
            .putBoolean(KEY_DYNAMIC_BACKDROP_BLUR, settings.dynamicBackdropBlurEnabled)
            .putFloat(KEY_BACKDROP_BLUR_SCALE, settings.backdropBlurScale.coerceIn(0.25f, 2.0f))
            .putBoolean(KEY_SHUFFLE_ENABLED, settings.shuffleEnabled)
            .putString(KEY_REPEAT_MODE, settings.repeatMode.name)
            .putBoolean(KEY_SMART_SHUFFLE_ENABLED, settings.smartShuffleEnabled)
            .putString(KEY_DJ_MODE, settings.djMode.id)
            .putBoolean(KEY_NOTIFICATION_PLAYER_ENABLED, settings.notificationPlayerEnabled)
            .putBoolean(KEY_LOCK_SCREEN_INFO_ENABLED, settings.lockScreenInfoEnabled)
            .putBoolean(KEY_KEEP_SCREEN_ON_NOW_PLAYING, settings.keepScreenOnNowPlaying)
            .putBoolean(KEY_KEEP_SCREEN_ON_DOCK_MODE, settings.keepScreenOnDockMode)
            .putBoolean(KEY_TABLET_PERSISTENT_NP_PANE, settings.tabletPersistentNowPlayingPaneEnabled)
            .putBoolean(KEY_WIDGET_SHOW_AUDIO_BADGE, settings.widgetShowAudioModeBadge)
            .putBoolean(KEY_WIDGET_SHOW_CAR_MODE, settings.widgetShowCarModeAction)
            .putBoolean(KEY_WATCH_CONTROL_ENABLED, settings.watchControlEnabled)
            .putBoolean(KEY_BIT_PERFECT_STREAMING_ENABLED, settings.bitPerfectStreamingEnabled)
            .putBoolean(KEY_ADAPTIVE_AUDIO_STREAMING_ENABLED, settings.adaptiveAudioStreamingEnabled)
            .putBoolean(KEY_ALWAYS_TRANSCODE_ON_MOBILE_DATA, settings.alwaysTranscodeOnMobileData)
            .putInt(KEY_MOBILE_DATA_MAX_BITRATE_KBPS, settings.mobileDataMaxBitrateKbps.coerceIn(64, 320))
            .putBoolean(KEY_USB_DAC_SUPPORT_ENABLED, settings.usbDacSupportEnabled)
            .putBoolean(KEY_USB_DAC_AUTO_BIT_PERFECT, settings.usbDacAutoBitPerfect)
            .putBoolean(KEY_USB_DAC_UNPLUG_AUTO_PAUSE, settings.usbDacUnplugAutoPause)
            .putString(KEY_PROGRESS_BAR_STYLE, settings.progressBarStyle.id)
            .putBoolean(KEY_OPENAI_ENABLED, settings.openAiProvider.enabled)
            .putString(KEY_OPENAI_LABEL, settings.openAiProvider.providerLabel.trim())
            .putString(KEY_OPENAI_BASE_URL, settings.openAiProvider.apiBaseUrl.trim())
            .putString(KEY_OPENAI_API_KEY, KeystoreSecretVault.encrypt(settings.openAiProvider.apiKey.trim()))
            .putString(KEY_OPENAI_MODEL, settings.openAiProvider.model.trim())
            .putString(KEY_ACTIVE_SKIN_MODE, settings.activeSkinMode.id)
            .putStringSet(KEY_INSTALLED_SKIN_PACK_IDS, settings.installedSkinPackIds)
            .putString(KEY_PARAMETRIC_EQ_CONFIG, settings.parametricEq.serialize())
            .putInt(KEY_ZUNE_EFFECT_LEVEL, settings.zuneEffectLevel.coerceIn(0, 2))
            .putBoolean(KEY_ZUNE_EFFECT_ENABLED, settings.zuneEffectLevel > 0)
            .putString(KEY_VINYL_FILTER_CONFIG, settings.vinylFilter.serialize())
            .putString(KEY_REPLAY_GAIN_MODE, settings.replayGainMode.id)
            .putBoolean(KEY_AUTO_EQ_PER_DEVICE_ENABLED, settings.autoEqPerDeviceEnabled)
            .putBoolean(KEY_PREDICTIVE_RADIO_CACHE_ENABLED, settings.predictiveRadioCacheEnabled)
            .putBoolean(KEY_PREDICTIVE_CACHE_WIFI_ONLY, settings.predictiveCacheWifiOnly)
            .putInt(KEY_PREDICTIVE_QUEUE_LOOKAHEAD, settings.predictiveQueueLookaheadTracks.coerceIn(3, 10))
            .putBoolean(KEY_PREDICTIVE_LYRICS_PREFETCH, settings.predictiveLyricsPrefetchEnabled)
            .apply()
    }

    @Synchronized
    fun saveShuffleAndRepeat(shuffleEnabled: Boolean, repeatMode: RepeatMode) {
        prefs.edit()
            .putBoolean(KEY_SHUFFLE_ENABLED, shuffleEnabled)
            .putString(KEY_REPEAT_MODE, repeatMode.name)
            .apply()
    }
}
