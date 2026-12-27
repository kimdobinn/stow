package dev.stow.android

import dev.stow.android.i18n.tr
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import dev.stow.android.data.Repository
import dev.stow.android.player.PlayerConnection
import dev.stow.android.sync.SyncWorker
import dev.stow.android.sync.YtDlp
import dev.stow.android.update.UpdateSource
import dev.stow.android.update.Updater
import dev.stow.android.update.UpdatingApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import dev.stow.android.standalone.FeedPages
import dev.stow.android.standalone.Trigger

class StowApplication : Application(), SingletonImageLoader.Factory, UpdatingApp {
    lateinit var repository: Repository
        private set
    /** Created on first use (it binds to the playback service). */
    private val playerConnection = lazy { PlayerConnection(this, repository) }
    val player: PlayerConnection by playerConnection
    /** The video loaded in the player, without starting the player for it (background work asks). */
    val playing: String? get() = if (playerConnection.isInitialized()) player.current.value else null
    /** Checks GitHub for a newer version of the app and installs it. */
    override val updater: Updater by lazy {
        Updater(this, repository.prefs, UpdateSource("Stow", tagPrefix = "v", feedUrl = Updater.LATEST_URL, icon = R.drawable.ic_stat_stow))
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** What keeps the lists current while the app is on screen. */
    private var onScreen: Job? = null

    /** The phone's language changed while the app was running: follow it, unless one is picked. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::repository.isInitialized) dev.stow.android.i18n.Strings.use(repository.prefs.language.value, newConfig.locales[0])
    }

    override fun onCreate() {
        super.onCreate()
        repository = Repository(this)
        // Before anything writes text (the notification channels' names are the first).
        dev.stow.android.i18n.Strings.use(repository.prefs.language.value)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_DOWNLOADS, tr("Downloads"), NotificationManager.IMPORTANCE_LOW))
        // The alarm remote went in 0.9.16.
        getSystemService(NotificationManager::class.java).deleteNotificationChannel("alarm-remote")
        dev.stow.android.account.AccountNotification.createChannel(this)
        repository.start()
        // Thumbnails' loader is built here, off the main thread: building it on Home's first
        // thumbnail (okio's and Coil's set-up) was part of the main thread's long first frame.
        scope.launch { SingletonImageLoader.get(this@StowApplication) }
        SyncWorker.schedule(this)
        // What keeps the CPU busy waits for Home to draw (see Startup): the launch check, and
        // yt-dlp's unpacking and daily update.
        scope.launch {
            Startup.settled()
            if (!repository.demo) launch { repository.standalone.checkIfDue(Trigger.LAUNCH) }
            runCatching { repository.cleanUpWatchedDownloads(playing) }
            runCatching { YtDlp.ensureReady(this@StowApplication) }
            YtDlp.updateIfDue(this@StowApplication, repository.prefs)
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                onScreen?.cancel()
                onScreen = scope.launch { whileOnScreen() }
            } else if (event == Lifecycle.Event.ON_STOP) {
                onScreen?.cancel()
                onScreen = null
            }
        })
    }

    /** YouTube's Subscriptions every minute and Home every few, each on its own timer; the channels when they're due. */
    private suspend fun whileOnScreen() = coroutineScope {
        Startup.settled()
        launch { repository.takeOverFromMac() }
        launch {
            while (true) {
                runCatching { repository.refreshFeed(FeedPages.Feed.SUBSCRIPTIONS, Repository.FEED_FRESH_MS) }
                delay(Repository.SUBSCRIPTIONS_EVERY_MS)
            }
        }
        launch {
            while (true) {
                runCatching { repository.refreshFeed(FeedPages.Feed.HOME, Repository.FEED_FRESH_MS) }
                delay(Repository.HOME_EVERY_MS)
            }
        }
        if (!repository.demo) {
            var trigger = Trigger.FOREGROUND
            while (true) {
                // In the app's own scope: leaving the app doesn't stop a check half way.
                val now = trigger
                scope.launch { repository.standalone.checkIfDue(now) }
                trigger = Trigger.TICK
                delay(Repository.HOME_EVERY_MS)
            }
        }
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
