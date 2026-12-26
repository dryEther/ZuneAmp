package com.example.data.sync

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.AppDatabase
import com.example.data.local.TrackSonicProfileEntity
import com.example.data.player.sonic.OnDeviceAcousticAnalyzer
import com.example.model.LibrarySourceConstants
import com.example.model.Track
import com.example.model.TrackSonicFeatures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live runtime telemetry published by [LocalSonicAnalysisWorker] so Settings & Home can display
 * real-time sonic indexing progress and allow the user to pause/resume cleanly.
 */
data class LocalSonicWorkerProgress(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val currentTrackTitle: String = "",
    val processedInBatch: Int = 0,
    val totalPendingInBatch: Int = 0
)

/**
 * Battery-aware WorkManager background worker that computes on-device acoustic Sonic Analysis
 * fingerprints for all pending local SAF tracks (and optionally cached offline streams) and
 * stores them durably in Room (`track_sonic_profiles`).
 */
class LocalSonicAnalysisWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (pauseRequested.get()) {
            _progress.update { it.copy(isRunning = false, isPaused = true) }
            return@withContext Result.success()
        }

        val db = AppDatabase.getDatabase(applicationContext)
        val localDao = db.localLibraryDao()
        val allLocalTracks = localDao.getAllLocalIndexedTracks(LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID)
        if (allLocalTracks.isEmpty()) {
            _progress.update { LocalSonicWorkerProgress() }
            return@withContext Result.success()
        }

        val alreadyAnalyzed = localDao.getAnalyzedRatingKeysForSource(
            sourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            minVersion = TrackSonicFeatures.CURRENT_ANALYZER_VERSION
        ).toHashSet()

        val pending = allLocalTracks.filter { it.ratingKey !in alreadyAnalyzed && it.streamUrl.isNotBlank() }
        if (pending.isEmpty()) {
            _progress.update { LocalSonicWorkerProgress() }
            return@withContext Result.success()
        }

        _progress.value = LocalSonicWorkerProgress(
            isRunning = true,
            isPaused = false,
            currentTrackTitle = pending.first().title,
            processedInBatch = 0,
            totalPendingInBatch = pending.size
        )

        var processed = 0
        try {
            for (entity in pending) {
                if (isStopped || pauseRequested.get()) {
                    _progress.update {
                        it.copy(
                            isRunning = false,
                            isPaused = pauseRequested.get(),
                            currentTrackTitle = ""
                        )
                    }
                    return@withContext Result.success()
                }

                _progress.update {
                    it.copy(
                        isRunning = true,
                        isPaused = false,
                        currentTrackTitle = entity.title,
                        processedInBatch = processed,
                        totalPendingInBatch = pending.size
                    )
                }

                val uri = try {
                    Uri.parse(entity.streamUrl)
                } catch (_: Exception) {
                    null
                }
                if (uri != null) {
                    val features = OnDeviceAcousticAnalyzer.analyzeUri(
                        context = applicationContext,
                        uri = uri,
                        sourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
                        ratingKey = entity.ratingKey,
                        origin = TrackSonicFeatures.ORIGIN_LOCAL_DSP
                    )
                    if (features != null) {
                        val sig = "${entity.fileSizeBytes}:${entity.addedAt}"
                        localDao.upsertSonicProfile(
                            TrackSonicProfileEntity.fromModel(features, fileSignature = sig)
                        )
                    }
                }
                processed++
                // Cooperative yield so active audio playback and UI stay silky smooth
                delay(45L)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "LocalSonicAnalysisWorker stopped early: ${t.message}")
        } finally {
            _progress.update {
                it.copy(
                    isRunning = false,
                    isPaused = pauseRequested.get(),
                    currentTrackTitle = ""
                )
            }
        }
        Result.success()
    }

    companion object {
        private const val TAG = "LocalSonicWorker"
        private const val UNIQUE_WORK_NAME = "zuneamp_local_sonic_analysis"

        private val pauseRequested = AtomicBoolean(false)
        private val _progress = MutableStateFlow(LocalSonicWorkerProgress())
        val progress: StateFlow<LocalSonicWorkerProgress> = _progress.asStateFlow()

        fun enqueue(context: Context, ignoreBatteryLow: Boolean = false) {
            pauseRequested.set(false)
            _progress.update { it.copy(isPaused = false) }
            try {
                val constraints = Constraints.Builder()
                    .setRequiresBatteryNotLow(!ignoreBatteryLow)
                    .build()
                val req = OneTimeWorkRequestBuilder<LocalSonicAnalysisWorker>()
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, req)
            } catch (e: Exception) {
                Log.w(TAG, "WorkManager unavailable in current context", e)
            }
        }

        fun pause(context: Context) {
            pauseRequested.set(true)
            _progress.update { it.copy(isRunning = false, isPaused = true, currentTrackTitle = "") }
            try {
                WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            } catch (_: Exception) {
            }
        }

        /**
         * On-demand analyzer for a single track (either a local SAF track played before background
         * indexing finishes, or a cached/downloaded remote track on a non-Sonic server).
         */
        suspend fun analyzeTrackOnDemandIfMissing(
            context: Context,
            track: Track,
            cachedAudioFile: File? = null
        ): TrackSonicFeatures? = withContext(Dispatchers.IO) {
            val ratingKey = track.ratingKey.ifBlank { track.id }.trim()
            if (ratingKey.isBlank()) return@withContext null

            val sourceId = if (track.isLocalDevice) {
                LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID
            } else {
                track.sourceId.ifBlank { "remote" }
            }

            val localDao = AppDatabase.getDatabase(context.applicationContext).localLibraryDao()
            val existing = localDao.getSonicProfile(sourceId, ratingKey)
            if (existing != null && existing.analyzerVersion >= TrackSonicFeatures.CURRENT_ANALYZER_VERSION) {
                return@withContext existing.toModel()
            }

            val analyzed = when {
                track.isLocalDevice && track.streamUrl.isNotBlank() -> {
                    OnDeviceAcousticAnalyzer.analyzeUri(
                        context = context.applicationContext,
                        uri = Uri.parse(track.streamUrl),
                        sourceId = sourceId,
                        ratingKey = ratingKey,
                        origin = TrackSonicFeatures.ORIGIN_LOCAL_DSP
                    )
                }
                cachedAudioFile != null && cachedAudioFile.exists() -> {
                    OnDeviceAcousticAnalyzer.analyzeFile(
                        file = cachedAudioFile,
                        sourceId = sourceId,
                        ratingKey = ratingKey,
                        origin = TrackSonicFeatures.ORIGIN_CACHED_STREAM_DSP
                    )
                }
                else -> null
            } ?: return@withContext null

            localDao.upsertSonicProfile(
                TrackSonicProfileEntity.fromModel(
                    analyzed,
                    fileSignature = "${track.fileSizeBytes}:${track.addedAt}"
                )
            )
            analyzed
        }
    }
}
