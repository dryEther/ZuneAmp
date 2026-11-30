package com.example

import android.app.Application
import com.example.data.memory.ZuneMemoryManager
import com.example.data.remote.OnlineArtworkClient
import com.example.ui.theme.ZuneThemeColorController

/**
 * Custom Application class that initializes:
 * 1. [ZuneMemoryManager] with Square LeakCanary `AppWatcher` object tracking and
 *    proactive `ComponentCallbacks2` memory pressure trimming.
 * 2. [OnlineArtworkClient] singleton disk/memory caches and memory trim hooks.
 * 3. [ZuneThemeColorController] bounded LRU palette cache trim hooks.
 */
class ZuneApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ZuneMemoryManager.initialize(this)
        OnlineArtworkClient.initialize(this)
        ZuneMemoryManager.registerTrimListener { level ->
            OnlineArtworkClient.trimMemory(level)
            ZuneThemeColorController.trimMemory(level)
        }
    }
}
