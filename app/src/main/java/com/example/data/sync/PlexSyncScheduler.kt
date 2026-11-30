package com.example.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
 * Coordinates WorkManager background synchronization jobs for the Plex music catalog.
 * Supports:
 * 1. Immediate background one-time full or delta library scans with `NetworkType.CONNECTED`
 *    constraint and `BackoffPolicy.EXPONENTIAL` retry policy.
 * 2. Periodic background sync every 6 hours while connected to a network with exponential backoff.
 * 3. Explicit active internet connectivity verification before attempting a sync.
 */
object PlexSyncScheduler {

    const val UNIQUE_IMMEDIATE_SYNC_WORK = "zune_plex_immediate_library_sync"
    const val UNIQUE_PERIODIC_SYNC_WORK = "zune_plex_periodic_library_sync"
    const val TAG_LIBRARY_SYNC = "zune_plex_library_sync_tag"

    const val INITIAL_BACKOFF_DELAY_SECONDS = 30L
    const val PERIODIC_BACKOFF_DELAY_MINUTES = 1L

    /** Night window for automatic background library sync: 12:00 AM (00:00) to 6:00 AM (06:00) local time. */
    const val NIGHT_SYNC_START_HOUR = 0
    const val NIGHT_SYNC_END_HOUR = 6
    const val NIGHT_SYNC_TARGET_HOUR = 2
    const val DEFAULT_PERIODIC_INTERVAL_HOURS = 24L

    /**
     * Checks whether the given local time falls within the nightly background sync window
     * ([startHour]:00 to [endHour]:00, defaulting to 12:00 AM – 6:00 AM).
     */
    fun isWithinNightSyncWindow(
        calendar: java.util.Calendar = java.util.Calendar.getInstance(),
        startHour: Int = NIGHT_SYNC_START_HOUR,
        endHour: Int = NIGHT_SYNC_END_HOUR
    ): Boolean {
        val hour = calendar.get(java.util.Calendar.HOUR_OF_DAY)
        return if (startHour <= endHour) {
            hour in startHour until endHour
        } else {
            hour >= startHour || hour < endHour
        }
    }

    /**
     * Computes the millisecond delay from [nowCalendar] until the next nightly sync target time
     * ([targetHourOfDay]:00:00.000, defaulting to 2:00 AM local time).
     */
    fun computeInitialDelayUntilNextNightWindowMillis(
        nowCalendar: java.util.Calendar = java.util.Calendar.getInstance(),
        targetHourOfDay: Int = NIGHT_SYNC_TARGET_HOUR
    ): Long {
        val target = (nowCalendar.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, targetHourOfDay.coerceIn(0, 23))
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        if (target.timeInMillis <= nowCalendar.timeInMillis) {
            target.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return (target.timeInMillis - nowCalendar.timeInMillis).coerceAtLeast(0L)
    }

    /**
     * Builds WorkManager [Constraints] requiring active network connectivity (`NetworkType.CONNECTED`)
     * before a sync task is executed.
     */
    fun buildSyncWorkConstraints(requiresBatteryNotLow: Boolean = false): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(requiresBatteryNotLow)
            .build()
    }

    /**
     * Explicitly verifies that the device currently has an active network connection with
     * internet capability before attempting any Plex server sync request.
     */
    fun hasActiveInternetConnection(context: Context): Boolean {
        return try {
            val connectivityManager =
                context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return false
            val activeNetwork = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
            val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val hasActiveTransport =
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            hasInternet && hasActiveTransport
        } catch (e: Exception) {
            Log.w("PlexSyncScheduler", "Connectivity verification error: ${e.message}")
            false
        }
    }

    /**
     * Creates a configured [OneTimeWorkRequest] for immediate or delta library synchronization
     * with `NetworkType.CONNECTED` constraint and `BackoffPolicy.EXPONENTIAL`.
     */
    fun createImmediateSyncWorkRequest(
        serverId: String = "",
        serverUrl: String = "",
        token: String = "",
        sections: String = "",
        clearPreviousIndex: Boolean = false,
        deltaOnly: Boolean = false,
        nightOnly: Boolean = false
    ): OneTimeWorkRequest {
        val inputData = workDataOf(
            PlexLibrarySyncWorker.KEY_SERVER_ID to serverId,
            PlexLibrarySyncWorker.KEY_SERVER_URL to serverUrl,
            PlexLibrarySyncWorker.KEY_TOKEN to token,
            PlexLibrarySyncWorker.KEY_SECTIONS to sections,
            PlexLibrarySyncWorker.KEY_CLEAR_PREVIOUS_INDEX to clearPreviousIndex,
            PlexLibrarySyncWorker.KEY_DELTA_ONLY to deltaOnly,
            PlexLibrarySyncWorker.KEY_NIGHT_ONLY to nightOnly
        )

        return OneTimeWorkRequestBuilder<PlexLibrarySyncWorker>()
            .setInputData(inputData)
            .setConstraints(buildSyncWorkConstraints(requiresBatteryNotLow = false))
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                INITIAL_BACKOFF_DELAY_SECONDS,
                TimeUnit.SECONDS
            )
            .addTag(TAG_LIBRARY_SYNC)
            .build()
    }

    /**
     * Creates a configured [PeriodicWorkRequest] for recurring nightly background library synchronization
     * with `NetworkType.CONNECTED` constraint, initial delay targeting 2:00 AM, and `BackoffPolicy.EXPONENTIAL`.
     */
    fun createPeriodicSyncWorkRequest(
        intervalHours: Long = DEFAULT_PERIODIC_INTERVAL_HOURS,
        nowCalendar: java.util.Calendar = java.util.Calendar.getInstance()
    ): PeriodicWorkRequest {
        val initialDelayMs = computeInitialDelayUntilNextNightWindowMillis(nowCalendar)
        val inputData = workDataOf(
            PlexLibrarySyncWorker.KEY_DELTA_ONLY to true,
            PlexLibrarySyncWorker.KEY_NIGHT_ONLY to true
        )
        return PeriodicWorkRequestBuilder<PlexLibrarySyncWorker>(
            intervalHours,
            TimeUnit.HOURS
        )
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .setInputData(inputData)
            .setConstraints(buildSyncWorkConstraints(requiresBatteryNotLow = true))
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                PERIODIC_BACKOFF_DELAY_MINUTES,
                TimeUnit.MINUTES
            )
            .addTag(TAG_LIBRARY_SYNC)
            .build()
    }

    /**
     * Enqueues an immediate background sync worker that indexes the selected music libraries
     * into Room SQLite when connected to the internet, retrying with exponential backoff on failure.
     */
    fun enqueueImmediateSync(
        context: Context,
        serverId: String = "",
        serverUrl: String = "",
        token: String = "",
        sections: String = "",
        clearPreviousIndex: Boolean = false,
        deltaOnly: Boolean = false,
        nightOnly: Boolean = false
    ) {
        val syncRequest = createImmediateSyncWorkRequest(
            serverId = serverId,
            serverUrl = serverUrl,
            token = token,
            sections = sections,
            clearPreviousIndex = clearPreviousIndex,
            deltaOnly = deltaOnly,
            nightOnly = nightOnly
        )

        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_IMMEDIATE_SYNC_WORK,
                ExistingWorkPolicy.REPLACE,
                syncRequest
            )
        } catch (e: Exception) {
            Log.w("PlexSyncScheduler", "Could not enqueue immediate WorkManager sync: ${e.message}")
        }
    }

    /**
     * Schedules a recurring nightly WorkManager job to keep the local Room whole-library index
     * synchronized with the Plex server library during night hours while the app is in the background.
     */
    fun schedulePeriodicBackgroundSync(
        context: Context,
        intervalHours: Long = DEFAULT_PERIODIC_INTERVAL_HOURS
    ) {
        val periodicRequest = createPeriodicSyncWorkRequest(intervalHours)

        try {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_SYNC_WORK,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodicRequest
            )
        } catch (e: Exception) {
            Log.w("PlexSyncScheduler", "Could not schedule periodic WorkManager sync: ${e.message}")
        }
    }

    /**
     * Cancels periodic background sync.
     */
    fun cancelPeriodicBackgroundSync(context: Context) {
        try {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_PERIODIC_SYNC_WORK)
        } catch (_: Exception) {
        }
    }

    /**
     * Cancels all running and scheduled Plex library sync work.
     */
    fun cancelAllSyncWork(context: Context) {
        try {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(UNIQUE_IMMEDIATE_SYNC_WORK)
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_SYNC_WORK)
        } catch (_: Exception) {
        }
    }

    /**
     * Observes live WorkInfo updates for all library sync workers.
     */
    fun observeSyncWorkInfos(context: Context): Flow<List<WorkInfo>> {
        return try {
            WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG_LIBRARY_SYNC)
        } catch (_: Exception) {
            emptyFlow()
        }
    }
}
