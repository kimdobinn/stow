package dev.stow.music.downloads

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Environment
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.stow.android.i18n.tr
import dev.stow.android.sync.YtDlp
import dev.stow.music.MusicApp
import dev.stow.music.R
import dev.stow.music.library.Download
import dev.stow.music.library.DownloadState
import dev.stow.music.library.Library
import dev.stow.music.library.MusicPrefs
import dev.stow.music.library.Song
import dev.stow.music.player.SongLookups
import dev.stow.music.player.SongSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Where downloaded songs and their pictures are. */
class SongFiles(context: Context) {
    private val songs = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "songs").apply { mkdirs() }
    private val pictures = File(context.filesDir, "art").apply { mkdirs() }
    fun song(id: String) = File(songs, "$id.m4a")
    fun art(id: String) = File(pictures, "$id.jpg")
    /** The song without its voice (see Karaoke). */
    fun karaoke(id: String) = File(songs, "$id.karaoke.m4a")
    fun delete(id: String) { song(id).delete(); art(id).delete(); File(songs, "$id.part").delete() }
    fun part(id: String) = File(songs, "$id.part")
}

/** Asks for downloads and takes them away; [DownloadWorker] does them, one song at a time. */
class SongDownloads(private val context: Context, private val library: Library, private val prefs: MusicPrefs, private val files: SongFiles,
                    /** Told which songs went. */ private val onRemoved: (List<String>) -> Unit) {
    private val _progress = MutableStateFlow<Pair<String, Float>?>(null)
    /** The song downloading and how far it is (0 to 1). */
    val progress: StateFlow<Pair<String, Float>?> = _progress.asStateFlow()
    fun report(id: String?, fraction: Float = 0f) { _progress.value = id?.let { it to fraction } }

    private val _held = MutableStateFlow(false)
    /** YouTube asked for fewer requests: the rest goes on in a while ([HOLD_MINUTES]). */
    val held: StateFlow<Boolean> = _held.asStateFlow()
    fun hold(on: Boolean) { _held.value = on }

    fun download(songs: List<Song>) {
        library.queueDownloads(songs)
        start()
    }

    fun remove(ids: List<String>) {
        library.edit { it.copy(downloads = it.downloads - ids.toSet()) }
        ids.forEach(files::delete)
        onRemoved(ids)
    }

    /** On a new phone Android's backup brings the library without the songs: those are downloaded again. */
    fun findMissing() {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) return
        val gone = library.now.downloads.filter { it.value.state == DownloadState.DONE && !files.song(it.key).exists() }.keys
        if (gone.isNotEmpty()) library.edit { state ->
            state.copy(downloads = state.downloads.mapValues { (id, download) -> if (id in gone) Download(DownloadState.QUEUED, at = download.at) else download })
        }
    }

    /** Goes on with what's waiting. `restart`: the Wi-Fi setting changed. */
    fun start(restart: Boolean = false) {
        if (library.now.downloads.values.none { it.state == DownloadState.QUEUED }) return
        val work = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (prefs.wifiOnly.value) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, HOLD_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE, work)
    }

    companion object {
        private const val WORK = "songs"
        const val HOLD_MINUTES = 10L
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as MusicApp

    override suspend fun doWork(): Result {
        var next = waiting() ?: return Result.success()
        // Refused when the app has been in the background for a while: it still runs, for some minutes.
        runCatching { setForeground(info(next, 0f)) }
        val tried = HashMap<String, Int>()
        app.downloads.hold(false)
        try {
            while (true) {
                val song = next
                // "Confirm you're not a bot": asking on would only make it worse, for what's playing too.
                if (YtDlp.holdsOff && !SongSource.isWhole(app, song.id)) {
                    app.downloads.hold(true)
                    return Result.retry()
                }
                try {
                    download(song)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "${song.id} didn't download: ${e.message}")
                    app.lookups.forget(song.id)
                    val times = (tried[song.id] ?: 0) + 1
                    tried[song.id] = times
                    // The network went: the rest waits for it too.
                    if (e is java.net.UnknownHostException) return Result.retry()
                    if (times >= 2) app.library.setDownload(song.id, Download(DownloadState.FAILED, at = System.currentTimeMillis(), error = e.message))
                }
                next = waiting() ?: return Result.success()
                // A playlist doesn't ask YouTube for all of its songs at once.
                if (!SongSource.isWhole(app, next.id)) delay(2_500)
            }
        } finally {
            app.downloads.report(null)
        }
    }

    /** The one asked for first. */
    private fun waiting(): Song? = app.library.now.let { state ->
        state.downloads.entries.filter { it.value.state == DownloadState.QUEUED }.minByOrNull { it.value.at }?.let { state.songs[it.key] }
    }

    private suspend fun download(song: Song) {
        var shown = 0L
        fun report(fraction: Float) {
            app.downloads.report(song.id, fraction)
            val now = System.currentTimeMillis()
            if (now - shown > 700) {
                shown = now
                runCatching { manager.notify(ID, notification(song, fraction)) }
            }
        }
        report(0f)
        val part = app.files.part(song.id)
        part.delete()
        try {
            // Played to its end already: it's all on the phone.
            if (!SongSource.copyWhole(app, song.id, part)) fetch(app.lookups.link(song.id), part, ::report)
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "${song.id}: YouTube's file didn't load, trying yt-dlp: ${e.message}")
            part.delete()
            YtDlp.updateBeforeUse(app, app.prefs)
            YtDlp.downloadAudio(app, song.id, part) { report(it / 100f) }
        }
        // Taken away while it was downloading.
        if (app.library.now.downloads[song.id] == null) { part.delete(); return }
        if (!part.renameTo(app.files.song(song.id))) throw IOException("couldn't keep the file")
        runCatching { picture(song) }
        app.library.setDownload(song.id, Download(DownloadState.DONE, app.files.song(song.id).length(), System.currentTimeMillis()))
    }

    /** In pieces, as YouTube's own players ask for it: one long request is slowed down. */
    private suspend fun fetch(link: SongLookups.Link, file: File, report: (Float) -> Unit) = withContext(Dispatchers.IO) {
        var at = 0L
        var total = Long.MAX_VALUE
        file.outputStream().use { output ->
            while (at < total) {
                val connection = URL(link.url).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 20_000
                    link.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                    connection.setRequestProperty("Range", "bytes=$at-${at + PIECE - 1}")
                    val status = connection.responseCode
                    if (status != 206 && status != 200) throw IOException("YouTube answered $status")
                    total = connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?: connection.contentLengthLong.takeIf { it > 0 } ?: throw IOException("no length")
                    val before = at
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            at += n
                            report(at.toFloat() / total)
                        }
                    }
                    if (at == before) throw IOException("the file stopped before its end")
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    private suspend fun picture(song: Song) = withContext(Dispatchers.IO) {
        URL(song.fallbackArt).openStream().use { input -> app.files.art(song.id).outputStream().use { input.copyTo(it) } }
    }

    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private fun info(song: Song, fraction: Float) = ForegroundInfo(ID, notification(song, fraction), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    private fun notification(song: Song, fraction: Float): Notification {
        val left = app.library.now.downloads.values.count { it.state == DownloadState.QUEUED }
        return NotificationCompat.Builder(app, MusicApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(song.title)
            .setContentText(if (left > 1) tr("Downloading · %s to go", left) else tr("Downloading"))
            .setProgress(100, (fraction * 100).toInt(), fraction == 0f)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .build()
    }

    private companion object {
        const val TAG = "StowMusic"
        const val ID = 7100
        const val PIECE = 4L * 1024 * 1024
    }
}
