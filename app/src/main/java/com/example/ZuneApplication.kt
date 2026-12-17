package com.example

import android.app.Application
import com.example.data.local.PlexServerStorage
import com.example.data.memory.ZuneMemoryManager
import com.example.data.remote.OnlineArtworkClient
import com.example.ui.theme.ZuneThemeColorController

/**
 * Custom Application class that initializes:
 * 1. [PlexServerStorage] persistent client identifier & unique Plex device name before any
 *    WorkManager sync or background media session request runs.
 * 2. [ZuneMemoryManager] memory tracking and proactive `ComponentCallbacks2` memory pressure trimming.
 * 3. [OnlineArtworkClient] singleton disk/memory caches and memory trim hooks.
 * 4. [ZuneThemeColorController] bounded LRU palette cache trim hooks.
 */
class ZuneApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PlexServerStorage.getOrCreatePersistentClientIdentifier(this)
        PlexServerStorage.getOrCreatePersistentDeviceName(this)
        ZuneMemoryManager.initialize(this)
        OnlineArtworkClient.initialize(this)
        ZuneMemoryManager.registerTrimListener { level ->
            OnlineArtworkClient.trimMemory(level)
            ZuneThemeColorController.trimMemory(level)
        }
    }
}
