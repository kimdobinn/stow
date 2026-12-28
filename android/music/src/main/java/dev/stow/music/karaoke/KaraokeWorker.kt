package dev.stow.music.karaoke

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dev.stow.android.i18n.tr
import dev.stow.music.MusicApp
import dev.stow.music.R
import dev.stow.music.library.Song

/** Makes karaoke versions, also with the app out of sight. */
class KaraokeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as MusicApp

    override suspend fun doWork(): Result {
        val first = app.karaoke.wanted.value.firstOrNull()?.let(app.library.now.songs::get) ?: return Result.success()
        // Refused when the app has been in the background for a while: it still runs, for some minutes.
        runCatching { setForeground(ForegroundInfo(ID, notification(first, Making(first.id, Step.WAITING)), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)) }
        var shown = 0L
        var step: Step? = null
        app.karaoke.work { song, making ->
            val now = System.currentTimeMillis()
            if (making.step != step || now - shown > 700) {
                shown = now
                step = making.step
                runCatching { app.getSystemService(NotificationManager::class.java).notify(ID, notification(song, making)) }
            }
        }
        return Result.success()
    }

    private fun notification(song: Song, making: Making): Notification = NotificationCompat.Builder(app, MusicApp.CHANNEL_DOWNLOADS)
        .setSmallIcon(R.drawable.ic_stat_music)
        .setContentTitle(tr("Karaoke: %s", song.title))
        .setContentText(tr(making.step.title))
        .setProgress(100, (making.fraction * 100).toInt(), making.fraction == 0f)
        .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
        .build()

    private companion object { const val ID = 7200 }
}
