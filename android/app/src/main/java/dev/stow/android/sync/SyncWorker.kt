package dev.stow.android.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.stow.android.StowApplication
import java.util.concurrent.TimeUnit

/**
 * The hourly housekeeping: the daily update check and deleting watched downloads. (Named for what
 * it once did, syncing with the Mac: WorkManager finds scheduled work by its class name.)
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as StowApplication
        // At most once a day, so the dot on the settings button is there before you open the app.
        app.updater.checkIfDue()
        // Settings › "Delete watched downloads after".
        runCatching { app.repository.cleanUpWatchedDownloads(app.playing) }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("sync-hourly", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
