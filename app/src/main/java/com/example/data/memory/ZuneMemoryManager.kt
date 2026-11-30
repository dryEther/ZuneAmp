package com.example.data.memory

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Immutable
import coil.Coil
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import leakcanary.AppWatcher

@Immutable
data class MemoryPressureSnapshot(
    val usedHeapMb: Long = 0L,
    val maxHeapMb: Long = 256L,
    val usageFraction: Float = 0f,
    val watchedObjectsCount: Int = 0,
    val retainedSuspectCount: Int = 0,
    val lastTrimLevel: Int = 0,
    val trimEventsCount: Int = 0,
    val isUnderMemoryPressure: Boolean = false,
    val statusSummary: String = "Nominal Heap"
)

/**
 * Custom Memory Management & Leak Detection Strategy powered by Square LeakCanary (`AppWatcher.objectWatcher`)
 * and Android `ComponentCallbacks2` memory pressure trimming.
 *
 * Responsibilities:
 * 1. **Deterministic Leak Watching (`AppWatcher.objectWatcher.expectWeaklyReachable`)**:
 *    Tracks released `ExoPlayer`, `MediaPlayer`, `SoundPool`, `MediaSession`, `ZuneViewModel`,
 *    and `MusicPlayerManager` instances whenever they are torn down during heavy playback sessions.
 * 2. **Retained Reference Verification**:
 *    Maintains lightweight `WeakReference` probes alongside LeakCanary's `ObjectWatcher` so the app
 *    can inspect whether destroyed media players or sessions are still strongly retained after GC.
 * 3. **Proactive Heap Pressure Guard & Cache Eviction**:
 *    Monitors JVM heap utilization and Android OS `onTrimMemory` / `onLowMemory` signals. When heap
 *    usage exceeds 75% (or the OS signals memory pressure), automatically trims in-memory artwork
 *    caches, palette caches, Coil bitmap pools, and expired negative caches to prevent GC thrashing
 *    and UI freezes ("Wait or Exit" ANRs).
 */
object ZuneMemoryManager {
    private const val TAG = "ZuneMemoryManager"
    private const val HIGH_HEAP_PRESSURE_THRESHOLD = 0.78f
    private const val CRITICAL_HEAP_PRESSURE_THRESHOLD = 0.86f
    private const val RETAINED_CHECK_DELAY_MS = 5_000L

    private data class WatchedRefEntry(
        val id: String,
        val description: String,
        val createdAtMs: Long,
        val weakRef: WeakReference<Any>
    )

    private val watchedEntries = ConcurrentHashMap<String, WatchedRefEntry>()
    private val trimListeners = CopyOnWriteArrayList<(Int) -> Unit>()
    private val totalWatchedCounter = AtomicInteger(0)
    private val trimEventsCounter = AtomicInteger(0)

    @Volatile
    private var isInitialized = false

    @Volatile
    private var appContext: Context? = null

    private val _memorySnapshot = MutableStateFlow(sampleCurrentHeapSnapshot(0))
    val memorySnapshot: StateFlow<MemoryPressureSnapshot> = _memorySnapshot.asStateFlow()

    /**
     * Initializes LeakCanary `AppWatcher` (if running on Android runtime) and registers
     * a global `ComponentCallbacks2` listener to respond to system memory trim requests.
     */
    fun initialize(application: Application) {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            appContext = application.applicationContext
            try {
                if (!AppWatcher.isInstalled) {
                    AppWatcher.manualInstall(
                        application = application,
                        retainedDelayMillis = RETAINED_CHECK_DELAY_MS
                    )
                }
            } catch (t: Throwable) {
                try { Log.w(TAG, "AppWatcher initialization skipped or already active: ${t.message}") } catch (_: Throwable) {}
            }

            application.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    handleTrimMemory(level)
                }

                override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}

                override fun onLowMemory() {
                    handleTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
                }
            })

            isInitialized = true
            refreshHeapSnapshot()
        }
    }

    /**
     * Registers a custom cache-trimming callback invoked when memory pressure is detected.
     */
    fun registerTrimListener(listener: (Int) -> Unit) {
        if (!trimListeners.contains(listener)) {
            trimListeners.add(listener)
        }
    }

    fun unregisterTrimListener(listener: (Int) -> Unit) {
        trimListeners.remove(listener)
    }

    /**
     * Watches a destroyed or released object (such as an `ExoPlayer`, `MediaPlayer`, `SoundPool`,
     * `MediaSession`, or `ZuneViewModel`) using LeakCanary's `AppWatcher.objectWatcher` and a
     * local `WeakReference` tracker to detect potential memory leaks during heavy playback sessions.
     */
    fun watchReleasedObject(target: Any?, description: String) {
        if (target == null) return
        val count = totalWatchedCounter.incrementAndGet()
        val key = "${target.javaClass.simpleName}@${System.identityHashCode(target)}#$count"
        watchedEntries[key] = WatchedRefEntry(
            id = key,
            description = description,
            createdAtMs = System.currentTimeMillis(),
            weakRef = WeakReference(target)
        )

        // Forward to Square LeakCanary ObjectWatcher when installed
        try {
            if (AppWatcher.isInstalled) {
                AppWatcher.objectWatcher.expectWeaklyReachable(target, description)
            }
        } catch (t: Throwable) {
            try { Log.d(TAG, "ObjectWatcher fallback for $description: ${t.message}") } catch (_: Throwable) {}
        }

        pruneCollectedEntries()
        refreshHeapSnapshot()
    }

    /**
     * Evaluates current heap pressure and proactively trims caches if JVM memory usage
     * exceeds [HIGH_HEAP_PRESSURE_THRESHOLD] (e.g., during rapid track skipping or large syncs).
     */
    fun checkAndMitigateMemoryPressure(): MemoryPressureSnapshot {
        pruneCollectedEntries()
        val snap = sampleCurrentHeapSnapshot()
        _memorySnapshot.value = snap
        if (snap.usageFraction >= CRITICAL_HEAP_PRESSURE_THRESHOLD) {
            handleTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        } else if (snap.usageFraction >= HIGH_HEAP_PRESSURE_THRESHOLD) {
            handleTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        }
        return _memorySnapshot.value
    }

    /**
     * Executes an immediate memory trim across Coil bitmap pools and registered app caches.
     */
    fun handleTrimMemory(level: Int) {
        val trimCount = trimEventsCounter.incrementAndGet()
        try { Log.i(TAG, "Executing memory trim (level=$level, event=#$trimCount)") } catch (_: Throwable) {}

        // 1. Trim Coil in-memory bitmap cache
        try {
            val ctx = appContext
            if (ctx != null) {
                val loader = Coil.imageLoader(ctx)
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                ) {
                    loader.memoryCache?.clear()
                } else {
                    val currentMax = loader.memoryCache?.maxSize ?: 0
                    if (currentMax > 0) {
                        loader.memoryCache?.clear()
                    }
                }
            }
        } catch (_: Throwable) {}

        // 2. Notify all registered components (OnlineArtworkClient, ZuneThemeColorController, SystemMediaSessionController)
        for (listener in trimListeners) {
            try {
                listener.invoke(level)
            } catch (e: Exception) {
                Log.w(TAG, "Error in memory trim listener", e)
            }
        }

        pruneCollectedEntries()
        val updated = sampleCurrentHeapSnapshot(lastTrimLevel = level)
        _memorySnapshot.value = updated
    }

    /**
     * Removes any watched entries whose `WeakReference` referent has already been garbage-collected.
     */
    fun pruneCollectedEntries(): Int {
        val iterator = watchedEntries.entries.iterator()
        var surviving = 0
        val now = System.currentTimeMillis()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (entry.weakRef.get() == null) {
                iterator.remove()
            } else if (now - entry.createdAtMs >= RETAINED_CHECK_DELAY_MS) {
                surviving++
            }
        }
        return surviving
    }

    fun refreshHeapSnapshot(): MemoryPressureSnapshot {
        pruneCollectedEntries()
        val snap = sampleCurrentHeapSnapshot()
        _memorySnapshot.value = snap
        return snap
    }

    fun getActiveWatchedCount(): Int {
        pruneCollectedEntries()
        return watchedEntries.size
    }

    fun clearWatchedEntriesForTest() {
        watchedEntries.clear()
        totalWatchedCounter.set(0)
        refreshHeapSnapshot()
    }

    private fun sampleCurrentHeapSnapshot(lastTrimLevel: Int = _memorySnapshot?.value?.lastTrimLevel ?: 0): MemoryPressureSnapshot {
        val runtime = Runtime.getRuntime()
        val usedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val maxBytes = runtime.maxMemory().coerceAtLeast(1L)
        val usedMb = usedBytes / (1024L * 1024L)
        val maxMb = maxBytes / (1024L * 1024L)
        val fraction = (usedBytes.toFloat() / maxBytes.toFloat()).coerceIn(0f, 1f)

        val now = System.currentTimeMillis()
        val retainedCount = watchedEntries.values.count {
            it.weakRef.get() != null && (now - it.createdAtMs) >= RETAINED_CHECK_DELAY_MS
        }
        val totalWatched = totalWatchedCounter.get()
        val isPressure = fraction >= HIGH_HEAP_PRESSURE_THRESHOLD
        val status = when {
            fraction >= CRITICAL_HEAP_PRESSURE_THRESHOLD -> "Critical Heap (${(fraction * 100).toInt()}%) - Auto-Trimming"
            isPressure -> "Elevated Heap (${(fraction * 100).toInt()}%) - Guard Active"
            retainedCount > 0 -> "$retainedCount Retained Object(s) Under Inspection"
            else -> "Healthy (${usedMb}MB / ${maxMb}MB)"
        }

        return MemoryPressureSnapshot(
            usedHeapMb = usedMb,
            maxHeapMb = maxMb,
            usageFraction = fraction,
            watchedObjectsCount = totalWatched,
            retainedSuspectCount = retainedCount,
            lastTrimLevel = lastTrimLevel,
            trimEventsCount = trimEventsCounter.get(),
            isUnderMemoryPressure = isPressure,
            statusSummary = status
        )
    }
}
