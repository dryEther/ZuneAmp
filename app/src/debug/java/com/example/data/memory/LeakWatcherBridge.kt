package com.example.data.memory

import android.app.Application
import android.util.Log
import leakcanary.AppWatcher

/**
 * Debug-only LeakCanary ObjectWatcher bridge.
 * Release builds use the no-op implementation in `src/release` so LeakCanary is completely
 * excluded from production APKs.
 */
internal object LeakWatcherBridge {
    private const val TAG = "LeakWatcherBridge"

    fun install(application: Application, retainedDelayMillis: Long) {
        try {
            if (!AppWatcher.isInstalled) {
                AppWatcher.manualInstall(
                    application = application,
                    retainedDelayMillis = retainedDelayMillis
                )
            }
        } catch (t: Throwable) {
            try {
                Log.w(TAG, "AppWatcher initialization skipped or already active: ${t.message}")
            } catch (_: Throwable) {}
        }
    }

    fun watch(target: Any, description: String) {
        try {
            if (AppWatcher.isInstalled) {
                AppWatcher.objectWatcher.expectWeaklyReachable(target, description)
            }
        } catch (t: Throwable) {
            try {
                Log.d(TAG, "ObjectWatcher fallback for $description: ${t.message}")
            } catch (_: Throwable) {}
        }
    }
}
