package com.example.data.memory

import android.app.Application

/**
 * Release no-op implementation of [LeakWatcherBridge] so LeakCanary watcher bytecode and
 * runtime overhead are completely excluded from production release builds.
 */
internal object LeakWatcherBridge {
    fun install(application: Application, retainedDelayMillis: Long) = Unit
    fun watch(target: Any, description: String) = Unit
}
