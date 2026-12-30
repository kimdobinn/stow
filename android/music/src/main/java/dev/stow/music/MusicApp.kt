package dev.stow.music

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import dev.stow.android.i18n.Strings
import dev.stow.android.i18n.tr
import dev.stow.android.standalone.YouTubeWeb
import dev.stow.android.sync.YtDlp
import dev.stow.android.ui.Motion
import dev.stow.android.update.UpdateSource
import dev.stow.android.update.Updater
import dev.stow.android.update.UpdatingApp
import dev.stow.music.downloads.SongDownloads
import dev.stow.music.downloads.SongFiles
import dev.stow.music.karaoke.Karaoke
import dev.stow.music.library.HomeFeed
import dev.stow.music.library.Importer
import dev.stow.music.library.Library
import dev.stow.music.library.MusicPrefs
import dev.stow.music.loudness.Loudness
import dev.stow.music.lyrics.LyricsFinder
import dev.stow.music.player.MusicPlayer
import dev.stow.music.player.SongLookups
import dev.stow.music.youtube.Artists
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Stow Music: songs from YouTube, on their own. Shares its insides with Stow (the :core module), nothing else. */
class MusicApp : Application(), SingletonImageLoader.Factory, UpdatingApp {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var prefs: MusicPrefs private set
    lateinit var library: Library private set
    val files by lazy { SongFiles(this) }
    val youTube by lazy { YouTubeMusic(YouTubeWeb(timeoutMs = 15_000)) }
    val artists by lazy { Artists(youTube, prefs.officialOnly::value) }
    val loudness by lazy { Loudness(this, prefs) }
    val lyrics by lazy { LyricsFinder(File(filesDir, "lyrics")) }
    val lookups by lazy { SongLookups(this, prefs, loudness, scope) }
    val downloads by lazy { SongDownloads(this, library, prefs, files) { karaoke.remove(it) } }
    val home by lazy { HomeFeed(File(filesDir, "home.json"), library, youTube, artists, prefs.officialOnly::value, scope) }
    val importer by lazy { Importer(library, youTube, scope) }
    val karaoke by lazy { Karaoke(this, scope, MainScope()) }
    /** Main thread only. */
    val player by lazy { MusicPlayer(this, library, prefs, files, lookups, youTube, MainScope()) }
    private val _offline = MutableStateFlow(false)
    /** Only what's on the phone, looking like the phone's own music app ([dev.stow.music.offline.OfflineApp]). */
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    /** `keep`: picked by hand, so the app opens in it from now on. */
    fun setOffline(on: Boolean, keep: Boolean = true) {
        if (keep) prefs.offline.value = on
        if (_offline.value == on) return
        _offline.value = on
        player.setOffline(on, trim = keep)
    }

    /** The app opens as it was left, or offline when there's no connection. True when it's for that. */
    fun pickMode(): Boolean {
        val forced = !prefs.offline.value && !connected() && library.now.downloaded.isNotEmpty()
        setOffline(prefs.offline.value || forced, keep = false)
        return forced
    }

    private fun connected(): Boolean {
        val manager = getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    override val updater by lazy {
        Updater(this, prefs, UpdateSource("Stow Music", feedUrl = Updater.MUSIC_URL, icon = R.drawable.ic_stat_music))
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::prefs.isInitialized) Strings.use(prefs.language.value, newConfig.locales[0])
    }

    override fun onCreate() {
        super.onCreate()
        // The process karaoke versions are made in (RemoverProcess) needs nothing of this.
        if (getProcessName() != packageName) return
        prefs = MusicPrefs(this)
        // Before anything writes text (the notification channel's name is the first).
        Strings.use(prefs.language.value)
        library = Library(File(filesDir, "library.json"), scope)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_DOWNLOADS, tr("Downloads"), NotificationManager.IMPORTANCE_LOW))
        scope.launch {
            // After the first screen has drawn: unpacking yt-dlp keeps the phone busy.
            delay(4_000)
            downloads.findMissing()
            downloads.start()
            runCatching { YtDlp.ensureReady(this@MusicApp) }
            YtDlp.updateIfDue(this@MusicApp, prefs)
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) scope.launch {
                updater.checkIfDue()
            } else if (event == Lifecycle.Event.ON_STOP) scope.launch { library.save() }
        })
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context).crossfade(Motion.SHORT).build()

    companion object {
        const val CHANNEL_DOWNLOADS = "downloads"
    }
}
