package com.example.data.player

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.model.PlaybackSettings
import com.example.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Describes a real Android audio output device discovered via [AudioManager.getDevices].
 */
data class AudioOutputDeviceDescriptor(
    val id: Int,
    val productName: String,
    val deviceType: Int,
    val deviceTypeLabel: String,
    val isUsbDac: Boolean,
    val supportedSampleRates: List<Int>,
    val maxSampleRateHz: Int,
    val supportedBitDepths: List<String>,
    val supportsAndroid14BitPerfectMixer: Boolean,
    val stableDeviceKey: String = ""
) {
    val sampleRatesFormatted: String
        get() = if (supportedSampleRates.isEmpty()) {
            "44.1 / 48 kHz (Adaptive)"
        } else {
            supportedSampleRates
                .sorted()
                .distinct()
                .map { hz ->
                    val khz = hz / 1000.0
                    if (hz % 1000 == 0) "${hz / 1000}" else String.format(Locale.US, "%.1f", khz)
                }
                .joinToString(" / ") + " kHz"
        }

    val bitDepthsFormatted: String
        get() = if (supportedBitDepths.isEmpty()) {
            "16 / 24-bit PCM"
        } else {
            supportedBitDepths.joinToString(" • ")
        }
}

/**
 * Reactive snapshot of the active Bit-Perfect Streaming & USB DAC hardware signal chain.
 */
data class UsbDacSignalSnapshot(
    val bitPerfectStreamingEnabled: Boolean = false,
    val usbDacSupportEnabled: Boolean = true,
    val usbDacAutoBitPerfect: Boolean = true,
    val usbDacUnplugAutoPause: Boolean = true,
    val isEffectiveBitPerfect: Boolean = false,
    val isUsbDacConnected: Boolean = false,
    val isUsbDacRouted: Boolean = false,
    val isAndroid14BitPerfectMixerActive: Boolean = false,
    val activeDeviceId: Int? = null,
    val activeDeviceKey: String = "builtin_speaker::device",
    val activeDeviceName: String = "System Audio Output",
    val activeDeviceTypeLabel: String = "Built-in Speaker",
    val supportedSampleRatesLabel: String = "44.1 / 48 kHz",
    val supportedBitDepthsLabel: String = "16 / 24-bit PCM",
    val sourceStreamModeLabel: String = "STANDARD STREAM",
    val digitalGainLabel: String = "VARIABLE (DSP / XFADE)",
    val dspBypassStatusLabel: String = "CROSSFADE & ATMOSPHERE DSP ACTIVE",
    val mixerModeLabel: String = "ANDROID AUDIOFLINGER MIXER",
    val signalPathSummary: String = "Plex Stream → Android AudioFlinger → System Output",
    val usbHardwareInterfaceSummary: String = "No external USB Audio Class device detected",
    val availableOutputs: List<AudioOutputDeviceDescriptor> = emptyList(),
    val selectedPreferredDeviceId: Int? = null,
    val activeOutputAcousticProfile: AudioOutputAcousticProfile = AudioOutputAcousticProfile.HEADPHONES_OR_DAC
)

/**
 * Manages optional Bit-Perfect Streaming and external USB DAC hardware routing:
 * - Discovers connected audio outputs via [AudioManager.getDevices] and [UsbManager.getDeviceList].
 * - Monitors real-time USB DAC hot-plug and unplug events via [AudioDeviceCallback].
 * - Routes [MediaPlayer] directly to external USB Audio Class DACs via [MediaPlayer.setPreferredDevice].
 * - Configures Android 14+ (API 34+) bit-perfect USB mixer attributes ([AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT])
 *   when supported by the connected USB DAC and device kernel.
 */
class UsbDacAudioRouter(
    private val context: Context,
    private val onUsbDacHotPlugChanged: ((isUsbDacConnected: Boolean, wasUsbDacUnplugged: Boolean) -> Unit)? = null
) {

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentSettings: PlaybackSettings = PlaybackSettings()
    private var currentTrack: Track? = null
    private var currentStreamUrl: String = ""
    private var selectedPreferredDeviceId: Int? = null
    private var previouslyHadUsbDac: Boolean = false

    private val _signalSnapshot = MutableStateFlow(UsbDacSignalSnapshot())
    val signalSnapshot: StateFlow<UsbDacSignalSnapshot> = _signalSnapshot.asStateFlow()

    val playbackAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .build()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            val addedExternalSink = addedDevices?.any {
                it.isSink && (isBluetoothAudioDeviceType(it.type) || isUsbAudioDeviceType(it.type) || isHighFidelityWiredType(it.type))
            } == true
            if (addedExternalSink && selectedPreferredDeviceId != null) {
                // Clear stale manual pin when a new Bluetooth earphone, wired headset, or USB DAC is connected
                selectedPreferredDeviceId = null
            }
            refreshDevicesAndNotify(wasRemovalEvent = false, forceNotify = addedExternalSink)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val removedUsb = removedDevices?.any { isUsbAudioDeviceType(it.type) } == true
            val removedAnySink = removedDevices?.any { it.isSink } == true
            if (selectedPreferredDeviceId != null && removedDevices?.any { it.id == selectedPreferredDeviceId } == true) {
                selectedPreferredDeviceId = null
            }
            refreshDevicesAndNotify(wasRemovalEvent = removedUsb, forceNotify = removedAnySink)
        }
    }

    init {
        refreshDevicesAndNotify(wasRemovalEvent = false, forceNotify = false, notifyListeners = false)
        try {
            audioManager?.registerAudioDeviceCallback(deviceCallback, mainHandler)
        } catch (e: Exception) {
            Log.w("UsbDacAudioRouter", "Could not register AudioDeviceCallback", e)
        }
    }

    fun selectPreferredOutputDevice(deviceId: Int?) {
        selectedPreferredDeviceId = deviceId
        refreshDevicesAndNotify(wasRemovalEvent = false, forceNotify = true)
    }

    fun rescanOutputs(): UsbDacSignalSnapshot {
        refreshDevicesAndNotify(wasRemovalEvent = false, forceNotify = true)
        return _signalSnapshot.value
    }

    private fun refreshDevicesAndNotify(
        wasRemovalEvent: Boolean,
        forceNotify: Boolean = false,
        notifyListeners: Boolean = true
    ) {
        val rawDevices = queryRawOutputDevices()
        val descriptors = rawDevices.map { toDescriptor(it) }
        val hasUsbDacNow = descriptors.any { it.isUsbDac }
        val wasUsbDacUnplugged = (previouslyHadUsbDac && !hasUsbDacNow) || (wasRemovalEvent && !hasUsbDacNow)
        val hasChangedUsbState = previouslyHadUsbDac != hasUsbDacNow
        previouslyHadUsbDac = hasUsbDacNow

        val previousActiveDeviceId = _signalSnapshot.value.activeDeviceId
        val updatedSnapshot = updateSnapshotInternal(rawDevices, descriptors)
        val hasChangedActiveDevice = previousActiveDeviceId != updatedSnapshot.activeDeviceId

        if (notifyListeners && (hasChangedUsbState || wasUsbDacUnplugged || hasChangedActiveDevice || forceNotify)) {
            onUsbDacHotPlugChanged?.invoke(hasUsbDacNow, wasUsbDacUnplugged)
        }
    }

    /**
     * Applies USB DAC preferred device routing and Android 14+ Bit-Perfect mixer attributes
     * to the active [MediaPlayer] and updates the reactive [signalSnapshot].
     *
     * When no USB DAC is connected and no manual device override is pinned, calls
     * `mediaPlayer.setPreferredDevice(null)` so Android's system audio policy routes naturally
     * to connected Bluetooth earphones (A2DP / BLE Audio / Hearing Aid) or wired headphones.
     */
    fun applyRoutingToPlayer(
        exoPlayer: androidx.media3.exoplayer.ExoPlayer?,
        settings: PlaybackSettings,
        track: Track?,
        resolvedStreamUrl: String = ""
    ): UsbDacSignalSnapshot {
        currentSettings = settings
        currentTrack = track
        if (resolvedStreamUrl.isNotBlank()) {
            currentStreamUrl = resolvedStreamUrl
        } else if (track != null) {
            currentStreamUrl = track.streamUrl
        }

        val rawDevices = queryRawOutputDevices()
        val descriptors = rawDevices.map { toDescriptor(it) }
        val targetRawDevice = selectTargetAudioDevice(rawDevices, settings)

        var routedToUsb = false
        var bitPerfectMixerConfigured = false

        if (exoPlayer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                if (targetRawDevice != null) {
                    exoPlayer.setPreferredAudioDevice(targetRawDevice)
                    routedToUsb = isUsbAudioDeviceType(targetRawDevice.type)
                } else {
                    exoPlayer.setPreferredAudioDevice(null)
                }
            } catch (e: Exception) {
                Log.w("UsbDacAudioRouter", "ExoPlayer.setPreferredAudioDevice failed", e)
            }
        }

        val usbConnected = descriptors.any { it.isUsbDac }
        val effectiveBitPerfect = settings.isEffectiveBitPerfect(usbConnected)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            targetRawDevice != null &&
            isUsbAudioDeviceType(targetRawDevice.type) &&
            hasPhysicalUsbAudioClassDevice()
        ) {
            bitPerfectMixerConfigured = configureAndroid14BitPerfectMixer(
                deviceInfo = targetRawDevice,
                enableBitPerfect = effectiveBitPerfect && settings.usbDacSupportEnabled
            )
        }

        return updateSnapshotInternal(
            rawDevices = rawDevices,
            descriptors = descriptors,
            routedOverride = routedToUsb,
            bitPerfectMixerActiveOverride = bitPerfectMixerConfigured
        )
    }

    fun applyRoutingToPlayer(
        mediaPlayer: MediaPlayer?,
        settings: PlaybackSettings,
        track: Track?,
        resolvedStreamUrl: String = ""
    ): UsbDacSignalSnapshot {
        currentSettings = settings
        currentTrack = track
        if (resolvedStreamUrl.isNotBlank()) {
            currentStreamUrl = resolvedStreamUrl
        } else if (track != null) {
            currentStreamUrl = track.streamUrl
        }

        val rawDevices = queryRawOutputDevices()
        val descriptors = rawDevices.map { toDescriptor(it) }
        val targetRawDevice = selectTargetAudioDevice(rawDevices, settings)

        var routedToUsb = false
        var bitPerfectMixerConfigured = false

        if (mediaPlayer != null) {
            try {
                if (targetRawDevice != null) {
                    val routed = mediaPlayer.setPreferredDevice(targetRawDevice)
                    routedToUsb = routed && isUsbAudioDeviceType(targetRawDevice.type)
                } else {
                    mediaPlayer.setPreferredDevice(null)
                }
            } catch (e: Exception) {
                Log.w("UsbDacAudioRouter", "MediaPlayer.setPreferredDevice failed", e)
            }
        }

        val usbConnected = descriptors.any { it.isUsbDac }
        val effectiveBitPerfect = settings.isEffectiveBitPerfect(usbConnected)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            targetRawDevice != null &&
            isUsbAudioDeviceType(targetRawDevice.type) &&
            hasPhysicalUsbAudioClassDevice()
        ) {
            bitPerfectMixerConfigured = configureAndroid14BitPerfectMixer(
                deviceInfo = targetRawDevice,
                enableBitPerfect = effectiveBitPerfect && settings.usbDacSupportEnabled
            )
        }

        return updateSnapshotInternal(
            rawDevices = rawDevices,
            descriptors = descriptors,
            routedOverride = routedToUsb,
            bitPerfectMixerActiveOverride = bitPerfectMixerConfigured
        )
    }

    private var hasAppliedBitPerfectMixerAttributes: Boolean = false

    private fun configureAndroid14BitPerfectMixer(
        deviceInfo: AudioDeviceInfo,
        enableBitPerfect: Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        if (!isUsbAudioDeviceType(deviceInfo.type) || !hasPhysicalUsbAudioClassDevice()) return false
        val am = audioManager ?: return false
        return try {
            if (!enableBitPerfect) {
                if (hasAppliedBitPerfectMixerAttributes) {
                    am.clearPreferredMixerAttributes(playbackAudioAttributes, deviceInfo)
                    hasAppliedBitPerfectMixerAttributes = false
                }
                false
            } else {
                val supportedMixers = am.getSupportedMixerAttributes(deviceInfo)
                val bitPerfectAttr = supportedMixers.firstOrNull { attr ->
                    attr.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
                }
                if (bitPerfectAttr != null) {
                    val applied = am.setPreferredMixerAttributes(
                        playbackAudioAttributes,
                        deviceInfo,
                        bitPerfectAttr
                    )
                    hasAppliedBitPerfectMixerAttributes = applied
                    applied
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            Log.w("UsbDacAudioRouter", "Android 14 setPreferredMixerAttributes failed", e)
            false
        }
    }

    private fun updateSnapshotInternal(
        rawDevices: List<AudioDeviceInfo>,
        descriptors: List<AudioOutputDeviceDescriptor>,
        routedOverride: Boolean? = null,
        bitPerfectMixerActiveOverride: Boolean? = null
    ): UsbDacSignalSnapshot {
        val usbDescriptor = descriptors.firstOrNull { it.isUsbDac && it.id == selectedPreferredDeviceId }
            ?: descriptors.firstOrNull { it.isUsbDac }
        val manualDescriptor = selectedPreferredDeviceId?.let { prefId ->
            descriptors.firstOrNull { it.id == prefId }
        }
        val activeDescriptor = when {
            manualDescriptor != null -> manualDescriptor
            currentSettings.usbDacSupportEnabled && usbDescriptor != null -> usbDescriptor
            else -> descriptors.firstOrNull { !it.isUsbDac } ?: descriptors.firstOrNull()
        }

        val usbConnected = descriptors.any { it.isUsbDac }
        val effectiveBitPerfect = currentSettings.isEffectiveBitPerfect(usbConnected)
        val isUsbRouted = routedOverride ?: (currentSettings.usbDacSupportEnabled && activeDescriptor?.isUsbDac == true)
        val isAndroid14Mixer = bitPerfectMixerActiveOverride
            ?: (effectiveBitPerfect && isUsbRouted && activeDescriptor?.supportsAndroid14BitPerfectMixer == true)

        val isDirectLosslessStream = currentStreamUrl.contains("/library/parts/") ||
            (!currentStreamUrl.contains("/music/:/transcode/") && currentTrack?.format != "Transcode")

        val trackQualityLabel = currentTrack?.bitrate?.takeIf { it.isNotBlank() } ?: "FLAC / Lossless PCM"

        val sourceStreamMode = when {
            effectiveBitPerfect && isDirectLosslessStream ->
                "BIT-PERFECT 1:1 DIRECT SOURCE ($trackQualityLabel)"
            effectiveBitPerfect ->
                "BIT-PERFECT DIRECT REQUEST ($trackQualityLabel)"
            isDirectLosslessStream ->
                "DIRECT PLAY ($trackQualityLabel)"
            else ->
                "UNIVERSAL TRANSCODE STREAM"
        }

        val digitalGain = if (effectiveBitPerfect) {
            "0.0 dB UNITY GAIN (FIXED 100%)"
        } else {
            "VARIABLE GAIN (CROSSFADE / DSP)"
        }

        val dspStatus = if (effectiveBitPerfect) {
            "BIT-PERFECT BYPASS (CROSSFADE & ATMOSPHERE OFF)"
        } else {
            buildString {
                append("DSP ACTIVE")
                if (currentSettings.crossfadeEnabled) {
                    append(" • XFADE ${currentSettings.crossfadeDurationSeconds}S")
                }
                if (currentSettings.selectedAtmosphere.id != "none") {
                    append(" • ${currentSettings.selectedAtmosphere.tag.uppercase()}")
                }
            }
        }

        val mixerMode = when {
            isAndroid14Mixer -> "ANDROID 14+ BIT-PERFECT USB MIXER"
            isUsbRouted && effectiveBitPerfect -> "USB DAC DIRECT HARDWARE STREAM (1:1 PCM)"
            isUsbRouted -> "USB DAC HARDWARE ROUTED"
            effectiveBitPerfect -> "UNITY BIT-PERFECT STREAM (NO RESAMPLING)"
            else -> "ANDROID SYSTEM AUDIOFLINGER"
        }

        val deviceName = activeDescriptor?.productName?.takeIf { it.isNotBlank() }
            ?: "System Audio Output"
        val deviceTypeLabel = activeDescriptor?.deviceTypeLabel ?: "Built-in Audio"
        val sampleRatesLabel = activeDescriptor?.sampleRatesFormatted ?: "44.1 / 48 kHz"
        val bitDepthsLabel = activeDescriptor?.bitDepthsFormatted ?: "16 / 24-bit PCM"

        val signalSummary = buildString {
            append(if (effectiveBitPerfect) "1:1 Direct Source" else "Plex Stream")
            append(" → ")
            append(if (effectiveBitPerfect) "0.0 dB Unity Bypass" else "DSP / Xfade")
            append(" → ")
            append(if (isUsbRouted) "USB DAC ($deviceName)" else deviceName)
        }

        val usbBusSummary = queryUsbAudioBusSummary(usbDescriptor)

        val snapshot = UsbDacSignalSnapshot(
            bitPerfectStreamingEnabled = currentSettings.bitPerfectStreamingEnabled,
            usbDacSupportEnabled = currentSettings.usbDacSupportEnabled,
            usbDacAutoBitPerfect = currentSettings.usbDacAutoBitPerfect,
            usbDacUnplugAutoPause = currentSettings.usbDacUnplugAutoPause,
            isEffectiveBitPerfect = effectiveBitPerfect,
            isUsbDacConnected = usbConnected,
            isUsbDacRouted = isUsbRouted,
            isAndroid14BitPerfectMixerActive = isAndroid14Mixer,
            activeDeviceId = activeDescriptor?.id,
            activeDeviceKey = activeDescriptor?.stableDeviceKey?.takeIf { it.isNotBlank() }
                ?: "builtin_speaker::device",
            activeDeviceName = deviceName,
            activeDeviceTypeLabel = deviceTypeLabel,
            supportedSampleRatesLabel = sampleRatesLabel,
            supportedBitDepthsLabel = bitDepthsLabel,
            sourceStreamModeLabel = sourceStreamMode,
            digitalGainLabel = digitalGain,
            dspBypassStatusLabel = dspStatus,
            mixerModeLabel = mixerMode,
            signalPathSummary = signalSummary,
            usbHardwareInterfaceSummary = usbBusSummary,
            availableOutputs = descriptors,
            selectedPreferredDeviceId = selectedPreferredDeviceId,
            activeOutputAcousticProfile = mapOutputAcousticProfile(
                deviceType = activeDescriptor?.deviceType,
                productName = deviceName
            )
        )
        _signalSnapshot.value = snapshot
        return snapshot
    }

    private fun queryUsbAudioBusSummary(usbDescriptor: AudioOutputDeviceDescriptor?): String {
        val manager = usbManager
        val audioUsbDevices = try {
            manager?.deviceList?.values?.filter { device ->
                (0 until device.interfaceCount).any { idx ->
                    device.getInterface(idx).interfaceClass == UsbConstants.USB_CLASS_AUDIO
                }
            }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        return when {
            audioUsbDevices.isNotEmpty() -> {
                val first = audioUsbDevices.first()
                val prod = first.productName?.takeIf { it.isNotBlank() } ?: first.deviceName
                "USB Audio Class Connected: $prod (VID:0x${first.vendorId.toString(16).uppercase()} PID:0x${first.productId.toString(16).uppercase()})"
            }
            usbDescriptor != null -> {
                "USB Audio Output Active: ${usbDescriptor.productName} • Max ${usbDescriptor.maxSampleRateHz / 1000} kHz (${usbDescriptor.bitDepthsFormatted})"
            }
            else -> {
                "Standby — Plug in any USB-C / OTG Audio Class 1.0/2.0 DAC for automatic hardware routing"
            }
        }
    }

    private fun queryRawOutputDevices(): List<AudioDeviceInfo> {
        val am = audioManager ?: return emptyList()
        return try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter { it.isSink && !isVoiceCallOnlySink(it.type) }
                .sortedWith(
                    compareByDescending<AudioDeviceInfo> { isUsbAudioDeviceType(it.type) }
                        .thenByDescending { isBluetoothAudioDeviceType(it.type) }
                        .thenByDescending { isHighFidelityWiredType(it.type) }
                        .thenByDescending { it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        .thenBy { it.id }
                )
        } catch (e: Exception) {
            Log.w("UsbDacAudioRouter", "Failed to query audio output devices", e)
            emptyList()
        }
    }

    internal fun selectTargetAudioDevice(
        rawDevices: List<AudioDeviceInfo>,
        settings: PlaybackSettings
    ): AudioDeviceInfo? {
        val preferredId = selectedPreferredDeviceId
        if (preferredId != null) {
            val matched = rawDevices.firstOrNull { it.id == preferredId }
            if (matched != null) return matched
        }
        if (settings.usbDacSupportEnabled) {
            val usbDevice = rawDevices.firstOrNull { isUsbAudioDeviceType(it.type) }
            if (usbDevice != null) return usbDevice
        }
        // Return null when no USB DAC or manual override is selected so MediaPlayer.setPreferredDevice(null)
        // allows Android's system audio router to deliver audio to connected Bluetooth earphones or wired outputs.
        return null
    }

    private fun toDescriptor(info: AudioDeviceInfo): AudioOutputDeviceDescriptor {
        val isUsb = isUsbAudioDeviceType(info.type)
        val typeLabel = mapDeviceTypeLabel(info.type)
        val rawName = info.productName?.toString()?.trim().orEmpty()
        val displayName = if (rawName.isNotBlank()) rawName else typeLabel

        val sampleRates = try {
            info.sampleRates?.toList()?.filter { it > 0 }?.sorted()?.distinct().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val maxRate = sampleRates.maxOrNull() ?: if (isUsb) 192000 else 48000

        val encodings = try {
            info.encodings?.toList()?.distinct().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val bitDepthLabels = encodings.mapNotNull { mapEncodingLabel(it) }.distinct()

        val supportsAndroid14BitPerfect = isUsb &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            hasPhysicalUsbAudioClassDevice()

        val rawAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { info.address.orEmpty() }.getOrDefault("")
        } else {
            ""
        }
        val stableKey = com.example.model.DeviceAudioProfile.buildStableAudioDeviceKey(
            deviceType = info.type,
            productName = displayName,
            address = rawAddress
        )

        return AudioOutputDeviceDescriptor(
            id = info.id,
            productName = displayName,
            deviceType = info.type,
            deviceTypeLabel = typeLabel,
            isUsbDac = isUsb,
            supportedSampleRates = sampleRates,
            maxSampleRateHz = maxRate,
            supportedBitDepths = bitDepthLabels,
            supportsAndroid14BitPerfectMixer = supportsAndroid14BitPerfect,
            stableDeviceKey = stableKey
        )
    }

    private fun hasPhysicalUsbAudioClassDevice(): Boolean {
        val manager = usbManager ?: return false
        return try {
            manager.deviceList?.values?.any { device ->
                (0 until device.interfaceCount).any { idx ->
                    device.getInterface(idx).interfaceClass == UsbConstants.USB_CLASS_AUDIO
                }
            } == true
        } catch (_: Exception) {
            false
        }
    }

    fun release() {
        try {
            audioManager?.unregisterAudioDeviceCallback(deviceCallback)
        } catch (_: Exception) {}
    }

    companion object {
        fun isUsbAudioDeviceType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }

        fun isBluetoothAudioDeviceType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                type == AudioDeviceInfo.TYPE_HEARING_AID ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
                    type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                    )) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    type == AudioDeviceInfo.TYPE_BLE_BROADCAST)
        }

        fun isVoiceCallOnlySink(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ||
                type == AudioDeviceInfo.TYPE_TELEPHONY ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        }

        private fun isHighFidelityWiredType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                type == AudioDeviceInfo.TYPE_LINE_DIGITAL ||
                type == AudioDeviceInfo.TYPE_HDMI
        }

        fun mapDeviceTypeLabel(type: Int): String {
            return when {
                type == AudioDeviceInfo.TYPE_USB_DEVICE -> "External USB DAC"
                type == AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C DAC Headset"
                type == AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB Audio Dock"
                type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired Headphones (3.5mm/Line)"
                type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headset"
                type == AudioDeviceInfo.TYPE_LINE_ANALOG -> "Line-Out Analog"
                type == AudioDeviceInfo.TYPE_LINE_DIGITAL -> "S/PDIF Coax/Optical"
                type == AudioDeviceInfo.TYPE_HDMI -> "HDMI Digital Audio"
                type == AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth Earphones (A2DP)"
                type == AudioDeviceInfo.TYPE_HEARING_AID -> "Bluetooth Hearing Aid"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE Audio Earphones"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE Audio Speaker"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && type == AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Bluetooth LE Auracast"
                type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Built-in Speaker"
                type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Built-in Earpiece"
                else -> "System Audio Sink"
            }
        }

        fun mapEncodingLabel(encoding: Int): String? {
            return when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit PCM"
                AudioFormat.ENCODING_PCM_32BIT -> "32-bit PCM"
                AudioFormat.ENCODING_PCM_FLOAT -> "32-bit Float PCM"
                AudioFormat.ENCODING_DSD -> "Native DSD"
                AudioFormat.ENCODING_IEC61937 -> "IEC61937 Bitstream"
                else -> null
            }
        }
        fun mapOutputAcousticProfile(
            deviceType: Int?,
            productName: String = ""
        ): AudioOutputAcousticProfile {
            val type = deviceType ?: return AudioOutputAcousticProfile.HEADPHONES_OR_DAC
            val lowerName = productName.lowercase(Locale.US)
            val looksLikeSpeakerOrCar = lowerName.contains("car") ||
                lowerName.contains("auto") ||
                lowerName.contains("speaker") ||
                lowerName.contains("soundbar") ||
                lowerName.contains("homepod") ||
                lowerName.contains("sonos") ||
                lowerName.contains("jbl")
            return when {
                type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ->
                    AudioOutputAcousticProfile.BUILTIN_SPEAKER
                type == AudioDeviceInfo.TYPE_HDMI ||
                    type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_SPEAKER) ->
                    AudioOutputAcousticProfile.EXTERNAL_SPEAKER_OR_CAR
                isBluetoothAudioDeviceType(type) && looksLikeSpeakerOrCar ->
                    AudioOutputAcousticProfile.EXTERNAL_SPEAKER_OR_CAR
                else -> AudioOutputAcousticProfile.HEADPHONES_OR_DAC
            }
        }
    }
}
