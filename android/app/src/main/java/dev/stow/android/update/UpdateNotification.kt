package dev.stow.android.update

import dev.stow.android.i18n.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.stow.android.MainActivity
import dev.stow.android.R

/**
 * The update in the notification shade, so it doesn't need watching: its download's progress
 * (the notification [UpdateService] runs under), then, when Stow isn't in front, that it's ready to
 * install or failed. Tapping one opens Stow, which shows Android's install screen once it's ready.
 */
object UpdateNotification {
    private const val CHANNEL = "updates"
    const val PROGRESS_ID = 4300
    private const val RESULT_ID = 4301

    /** What to show for `state`; `inFront`: Stow is on screen (it shows the install screen itself). */
    fun show(context: Context, state: Updater.Install, inFront: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            if (state is Updater.Install.Downloading) manager.notify(PROGRESS_ID, progress(context, state)) else manager.cancel(PROGRESS_ID)
            val result = when (state) {
                is Updater.Install.Confirm -> if (inFront) null else builder(context)
                    .setContentTitle(tr("Stow %s is ready", state.release.version))
                    .setContentText(tr("Tap to install it."))
                    .setAutoCancel(true)
                    .build()
                is Updater.Install.Failed -> if (inFront) null else builder(context)
                    .setContentTitle(tr("Couldn't update Stow"))
                    .setContentText(state.message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(state.message))
                    .setAutoCancel(true)
                    .build()
                else -> null
            }
            if (result != null) manager.notify(RESULT_ID, result) else manager.cancel(RESULT_ID)
        }
    }

    /** The download's progress (0 % before it's known). */
    fun progress(context: Context, state: Updater.Install.Downloading?): Notification = builder(context)
        .setContentTitle(state?.let { tr("Downloading Stow %s", it.release.version) } ?: tr("Downloading the update"))
        .setProgress(100, state?.let(::percent) ?: 0, state == null)
        .setSubText(state?.let { "${percent(it)}%" })
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .build()

    fun percent(state: Updater.Install.Downloading): Int =
        (state.bytes * 100 / state.release.apkSize.coerceAtLeast(1)).toInt().coerceIn(0, 100)

    private fun builder(context: Context): NotificationCompat.Builder {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Updates"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, RESULT_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_stow).setContentIntent(open)
    }
}
