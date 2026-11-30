package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Coordinates WorkManager background pre-fetching jobs for caching synchronized LRC lyrics
 * across the user's favorite albums (`FavoriteAlbumsLyricsPrefetchWorker`).
 */
object LyricsPrefetchScheduler {

    const val UNIQUE_IMMEDIATE_LYRICS_PREFETCH_WORK = "zune_favorite_albums_lyrics_prefetch_immediate"
    const val UNIQUE_PERIODIC_LYRICS_PREFETCH_WORK = "zune_favorite_albums_lyrics_prefetch_periodic"
    const val TAG_LYRICS_PREFETCH = "zune_favorite_albums_lyrics_prefetch_tag"

    const val INITIAL_BACKOFF_DELAY_SECONDS = 20L
    const val PERIODIC_INTERVAL_HOURS = 12L

    fun buildLyricsPrefetchConstraints(requiresBatteryNotLow: Boolean = false): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(requiresBatteryNotLow)
            .build()
    }

    /**
     * Builds a [OneTimeWorkRequest] to pre-fetch synced lyrics for all favorite albums or a
     * specific [albumRatingKey] / [albumTitle].
     */
    fun createImmediatePrefetchWorkRequest(
        albumRatingKey: String = "",
        albumTitle: String = "",
        artistName: String = "",
        upgradePlainToSynced: Boolean = true,
        maxTracks: Int = FavoriteAlbumsLyricsPrefetchWorker.DEFAULT_MAX_PREFETCH_TRACKS
    ): OneTimeWorkRequest {
        val inputData = workDataOf(
            FavoriteAlbumsLyricsPrefetchWorker.KEY_ALBUM_RATING_KEY to albumRatingKey,
            FavoriteAlbumsLyricsPrefetchWorker.KEY_ALBUM_TITLE to albumTitle,
            FavoriteAlbumsLyricsPrefetchWorker.KEY_ARTIST_NAME to artistName,
            FavoriteAlbumsLyricsPrefetchWorker.KEY_UPGRADE_PLAIN_TO_SYNCED to upgradePlainToSynced,
            FavoriteAlbumsLyricsPrefetchWorker.KEY_MAX_TRACKS to maxTracks
        )

        return OneTimeWorkRequestBuilder<FavoriteAlbumsLyricsPrefetchWorker>()
            .setInputData(inputData)
            .setConstraints(buildLyricsPrefetchConstraints(requiresBatteryNotLow = false))
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                INITIAL_BACKOFF_DELAY_SECONDS,
                TimeUnit.SECONDS
            )
            .addTag(TAG_LYRICS_PREFETCH)
            .build()
    }

    /**
     * Builds a [PeriodicWorkRequest] for recurring background pre-fetching of synced lyrics
     * for the user's favorite albums.
     */
    fun createPeriodicPrefetchWorkRequest(
        intervalHours: Long = PERIODIC_INTERVAL_HOURS
    ): PeriodicWorkRequest {
        return PeriodicWorkRequestBuilder<FavoriteAlbumsLyricsPrefetchWorker>(
            intervalHours,
            TimeUnit.HOURS
        )
            .setConstraints(buildLyricsPrefetchConstraints(requiresBatteryNotLow = true))
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                1L,
                TimeUnit.MINUTES
            )
            .addTag(TAG_LYRICS_PREFETCH)
            .build()
    }

    /**
     * Enqueues an immediate background WorkManager job to pre-fetch and cache synced lyrics
     * for the user's favorite albums (or a specific newly favorited/pinned album).
     */
    fun enqueueFavoriteAlbumsLyricsPrefetch(
        context: Context,
        albumRatingKey: String = "",
        albumTitle: String = "",
        artistName: String = "",
        upgradePlainToSynced: Boolean = true,
        maxTracks: Int = FavoriteAlbumsLyricsPrefetchWorker.DEFAULT_MAX_PREFETCH_TRACKS
    ) {
        val request = createImmediatePrefetchWorkRequest(
            albumRatingKey = albumRatingKey,
            albumTitle = albumTitle,
            artistName = artistName,
            upgradePlainToSynced = upgradePlainToSynced,
            maxTracks = maxTracks
        )
        val uniqueWorkName = if (albumRatingKey.isNotBlank() || albumTitle.isNotBlank()) {
            "${UNIQUE_IMMEDIATE_LYRICS_PREFETCH_WORK}_${albumRatingKey.ifBlank { albumTitle.lowercase() }}"
        } else {
            UNIQUE_IMMEDIATE_LYRICS_PREFETCH_WORK
        }

        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueWorkName,
                ExistingWorkPolicy.REPLACE,
                request
            )
        } catch (e: Exception) {
            Log.w("LyricsPrefetchScheduler", "Could not enqueue lyrics pre-fetch work: ${e.message}")
        }
    }

    /**
     * Schedules periodic background WorkManager pre-fetching so any favorite albums added or updated
     * have their synced lyrics cached automatically.
     */
    fun schedulePeriodicFavoriteAlbumsLyricsPrefetch(
        context: Context,
        intervalHours: Long = PERIODIC_INTERVAL_HOURS
    ) {
        val periodicRequest = createPeriodicPrefetchWorkRequest(intervalHours)
        try {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_LYRICS_PREFETCH_WORK,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodicRequest
            )
        } catch (e: Exception) {
            Log.w("LyricsPrefetchScheduler", "Could not schedule periodic lyrics pre-fetch: ${e.message}")
        }
    }

    /**
     * Cancels all scheduled and running favorite-album lyrics pre-fetch jobs.
     */
    fun cancelAllLyricsPrefetchWork(context: Context) {
        try {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(UNIQUE_IMMEDIATE_LYRICS_PREFETCH_WORK)
            wm.cancelUniqueWork(UNIQUE_PERIODIC_LYRICS_PREFETCH_WORK)
            wm.cancelAllWorkByTag(TAG_LYRICS_PREFETCH)
        } catch (_: Exception) {
        }
    }

    /**
     * Observes live [WorkInfo] updates for all favorite-album lyrics pre-fetch workers.
     */
    fun observeLyricsPrefetchWorkInfos(context: Context): Flow<List<WorkInfo>> {
        return try {
            WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG_LYRICS_PREFETCH)
        } catch (_: Exception) {
            emptyFlow()
        }
    }
}
