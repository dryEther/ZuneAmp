package com.example.data.memory

import android.app.Application

/**
 * Lightweight no-op LeakWatcherBridge for debug builds.
 * ZuneMemoryManager continues to monitor released components via its own non-blocking
 * WeakReference registry and ComponentCallbacks2 memory-pressure trimming without triggering
 * LeakCanary heap-dump freezes or OOM crashes during audio playback.
 */
internal object LeakWatcherBridge {
    fun install(application: Application, retainedDelayMillis: Long) {
        // Intentionally no-op to avoid foreground heap-dump freezes/OOMs during playback.
    }

    fun watch(target: Any, description: String) {
        // Handled by ZuneMemoryManager's lightweight WeakReference tracker.
    }
}
