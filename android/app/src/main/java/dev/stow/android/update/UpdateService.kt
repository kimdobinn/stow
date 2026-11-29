package dev.stow.android.update

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import dev.stow.android.StowApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps Stow running while an update downloads, so you can leave the app: without it, Android
 * cuts an app in the background off the network (Android 15) and the download breaks. Runs under
 * the download's progress notification and stops when the download ends. The download itself is
 * [Updater]'s.
 */
class UpdateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val updater = (application as StowApplication).updater
        val state = updater.install.value as? Updater.Install.Downloading
        startForeground(UpdateNotification.PROGRESS_ID, UpdateNotification.progress(this, state), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            updater.install.first { it !is Updater.Install.Downloading }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** From Stow in front (tapping Update); if Android refuses, the download runs while you stay. */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, UpdateService::class.java)) }
                .onFailure { Log.w("StowUpdate", "Couldn't keep the update going in the background", it) }
        }
    }
}
