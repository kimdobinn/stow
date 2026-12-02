package dev.stow.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import dev.stow.android.data.Repository
import dev.stow.android.player.PlayerConnection
import dev.stow.android.remote.AlarmNotification
import dev.stow.android.remote.RemoteClient
import dev.stow.android.sync.SyncWorker
import dev.stow.android.sync.YtDlp
import dev.stow.android.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import dev.stow.android.standalone.CheckWorker
import dev.stow.android.standalone.Trigger

class StowApplication : Application(), SingletonImageLoader.Factory {
    lateinit var repository: Repository
        private set
    /** Created on first use (it binds to the playback service). */
    private val playerConnection = lazy { PlayerConnection(this, repository) }
    val player: PlayerConnection by playerConnection
    /** The video loaded in the player, without starting the player for it (background work asks). */
    val playing: String? get() = if (playerConnection.isInitialized()) player.current.value else null
    /** The Mac's alarm remote, shared by the remote screen and the alarm notification. */
    val remoteClient: RemoteClient by lazy { RemoteClient(this, repository.prefs) }
    /** Checks GitHub for a newer version of the app and installs it. */
    val updater: Updater by lazy { Updater(this, repository.prefs) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Reads YouTube's feeds every few minutes while the app is on screen. */
    private var liveFeeds: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_DOWNLOADS, "Downloads", NotificationManager.IMPORTANCE_LOW))
        AlarmNotification.createChannel(this)
        dev.stow.android.account.AccountNotification.createChannel(this)
        repository = Repository(this)
        repository.start()
        // Thumbnails' loader is built here, off the main thread: building it on Home's first
        // thumbnail (okio's and Coil's set-up) was part of the main thread's long first frame.
        scope.launch { SingletonImageLoader.get(this@StowApplication) }
        // Also carries the daily update check; it reads nothing from Firebase unless paired.
        SyncWorker.schedule(this)
        if (!repository.isStandalone) CheckWorker.cancel(this)
        // What keeps the CPU busy waits for Home to draw (see Startup): the sync with the Mac (an
        // expedited job, whose onStartJob would land on the busy main thread), the launch check,
        // and yt-dlp's unpacking and daily update.
        scope.launch {
            Startup.settled()
            if (repository.isPaired) SyncWorker.runNow(this@StowApplication)
            if (repository.isStandalone) launch { repository.standalone.checkIfDue(Trigger.LAUNCH) }
            runCatching { repository.cleanUpWatchedDownloads(playing) }
            runCatching { YtDlp.ensureReady(this@StowApplication) }
            YtDlp.updateIfDue(this@StowApplication, repository.prefs)
        }
        // Back on screen: standalone checks the channels if it's been 15 minutes (not before the launch's own wait is over).
        // While on screen, YouTube's Home and Subscriptions are read here every few minutes, in either mode.
        ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                if (repository.isStandalone) scope.launch {
                    Startup.settled()
                    repository.standalone.checkIfDue(Trigger.FOREGROUND)
                }
                liveFeeds?.cancel()
                liveFeeds = scope.launch {
                    Startup.settled()
                    while (true) {
                        runCatching { repository.readFeedsHere() }
                        kotlinx.coroutines.delay(Repository.FEEDS_EVERY_MS)
                        if (repository.isStandalone) launch { repository.standalone.checkIfDue(Trigger.TICK) }
                    }
                }
            } else if (event == Lifecycle.Event.ON_STOP) {
                liveFeeds?.cancel()
                liveFeeds = null
            }
        })
    }

    /**
     * Every picture in the app (thumbnails, channel avatars, playlist covers) fades in over its
     * grey placeholder when it loads, like YouTube's, instead of popping in. Coil skips the fade
     * for pictures already in memory, so scrolling back up shows them at once.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).crossfade(dev.stow.android.ui.Motion.SHORT).build()

    companion object {
        const val CHANNEL_DOWNLOADS = "downloads"
    }
}
