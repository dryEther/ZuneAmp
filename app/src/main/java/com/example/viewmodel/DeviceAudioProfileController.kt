package com.example.viewmodel

import com.example.data.local.DeviceAudioProfileStore
import com.example.data.player.UsbDacSignalSnapshot
import com.example.model.DeviceAudioProfile
import com.example.model.PlaybackSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages automatic per-output-device EQ/DSP profile saving, debounced restoration on output route
 * changes (e.g., Bluetooth headphones vs USB DAC vs phone speaker), and profile deletion.
 */
class DeviceAudioProfileController(
    private val scope: CoroutineScope,
    private val store: DeviceAudioProfileStore,
    private val usbDacSnapshot: StateFlow<UsbDacSignalSnapshot>,
    private val getCurrentPlaybackSettings: () -> PlaybackSettings,
    private val onApplyRestoredSettings: suspend (PlaybackSettings) -> Unit,
    private val onFeedback: (String) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val settleDelayMs: Long = 450L
) {
    private val _savedProfiles = MutableStateFlow(store.getAllProfiles())
    val savedProfiles: StateFlow<List<DeviceAudioProfile>> = _savedProfiles.asStateFlow()

    @Volatile
    private var isRestoringProfile: Boolean = false
    private var lastSettledAudioDeviceKey: String? = null
    private var settleJob: Job? = null

    fun startObservingOutputDevices() {
        scope.launch {
            usbDacSnapshot
                .distinctUntilChangedBy { it.activeDeviceKey }
                .collect { snapshot ->
                    val targetKey = snapshot.activeDeviceKey
                    if (targetKey.isBlank()) return@collect
                    settleJob?.cancel()
                    settleJob = scope.launch {
                        // Debounce brief Android audio routing transitions (e.g. Bluetooth SCO -> A2DP)
                        if (settleDelayMs > 0L) delay(settleDelayMs)
                        val settled = usbDacSnapshot.value
                        val settledKey = settled.activeDeviceKey
                        if (settledKey.isBlank()) return@launch
                        val isFirstObservation = lastSettledAudioDeviceKey == null
                        val deviceChanged = settledKey != lastSettledAudioDeviceKey
                        lastSettledAudioDeviceKey = settledKey
                        if (!deviceChanged && !isFirstObservation) return@launch
                        val currentSettings = getCurrentPlaybackSettings()
                        if (!currentSettings.autoEqPerDeviceEnabled) return@launch

                        val savedProfile = withContext(ioDispatcher) {
                            store.getProfile(settledKey)
                        }
                        if (savedProfile != null) {
                            val restored = DeviceAudioProfile.applyToPlaybackSettings(
                                current = currentSettings,
                                profile = savedProfile
                            )
                            if (DeviceAudioProfile.hasManagedAudioSettingsChanged(currentSettings, restored)) {
                                isRestoringProfile = true
                                try {
                                    onApplyRestoredSettings(restored)
                                    if (!isFirstObservation) {
                                        onFeedback("Auto EQ • ${savedProfile.displayName} (${savedProfile.toSummaryLabel()})")
                                    }
                                } finally {
                                    isRestoringProfile = false
                                }
                            }
                        }
                    }
                }
        }
    }

    /**
     * Persists a device audio profile when Auto EQ per device is enabled and managed audio settings
     * changed outside of an automatic restoration pass.
     */
    suspend fun persistIfNeeded(
        oldSettings: PlaybackSettings,
        normalizedSettings: PlaybackSettings
    ) {
        val autoEqJustTurnedOn = normalizedSettings.autoEqPerDeviceEnabled && !oldSettings.autoEqPerDeviceEnabled
        val shouldPersist = normalizedSettings.autoEqPerDeviceEnabled &&
            !isRestoringProfile &&
            (autoEqJustTurnedOn ||
                DeviceAudioProfile.hasManagedAudioSettingsChanged(oldSettings, normalizedSettings))
        if (!shouldPersist) return

        val activeOutput = usbDacSnapshot.value
        val deviceKey = activeOutput.activeDeviceKey.ifBlank { "builtin_speaker::device" }
        val profile = DeviceAudioProfile.fromPlaybackSettings(
            deviceKey = deviceKey,
            displayName = activeOutput.activeDeviceName.ifBlank { "Phone Speaker" },
            deviceTypeLabel = activeOutput.activeDeviceTypeLabel.ifBlank { "Built-in Speaker" },
            settings = normalizedSettings
        )
        store.saveProfile(profile)
        val updatedList = store.getAllProfiles()
        withContext(mainDispatcher) {
            _savedProfiles.value = updatedList
        }
    }

    fun deleteProfile(deviceKey: String) {
        scope.launch(ioDispatcher) {
            store.deleteProfile(deviceKey)
            val updated = store.getAllProfiles()
            withContext(mainDispatcher) {
                _savedProfiles.value = updated
            }
        }
    }

    fun clearAllProfiles() {
        scope.launch(ioDispatcher) {
            store.clearAll()
            withContext(mainDispatcher) {
                _savedProfiles.value = emptyList()
            }
        }
    }
}
