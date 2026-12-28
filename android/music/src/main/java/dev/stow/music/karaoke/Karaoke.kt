package dev.stow.music.karaoke

import android.net.ConnectivityManager
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dev.stow.android.i18n.tr
import dev.stow.music.MusicApp
import dev.stow.music.library.DownloadState
import dev.stow.music.library.Song
import dev.stow.music.lyrics.Lyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.UnknownHostException

/** Where the listener wants the voice out. Null: everywhere. `lines` are the times lyrics have; `parts` are marked by hand, for songs without timed lyrics. */
data class Choice(val lines: Set<Long>? = null, val parts: List<LongRange>? = null)

/** What's kept of a song: its choice, and with a karaoke version, how many samples late that is ([SongSound.lag]). */
data class Kept(val lag: Int? = null, val choice: Choice = Choice()) {
    companion object {
        fun encode(songs: Map<String, Kept>): String = JSONArray().also { all ->
            songs.forEach { (id, kept) ->
                all.put(JSONObject().put("id", id).put("lag", kept.lag).put("lines", kept.choice.lines?.let { JSONArray(it.sorted()) })
                    .put("parts", kept.choice.parts?.let { parts -> JSONArray().also { a -> parts.forEach { a.put(JSONArray(listOf(it.first, it.last))) } } }))
            }
        }.toString()

        fun decode(text: String): Map<String, Kept> = JSONArray(text).let { all -> (0 until all.length()).map(all::getJSONObject) }.associate { o ->
            val lines = o.optJSONArray("lines"); val parts = o.optJSONArray("parts")
            o.getString("id") to Kept(if (o.has("lag")) o.getInt("lag") else null, Choice(
                lines?.let { a -> (0 until a.length()).map(a::getLong).toSet() },
                parts?.let { a -> (0 until a.length()).map(a::getJSONArray).map { it.getLong(0)..it.getLong(1) } }))
        }
    }
}

enum class Step(val title: String) {
    WAITING("Waiting"), SONG("Downloading the song"), MODEL("Downloading the voice remover"), READING("Reading the song"),
    TRYING("Finding the fastest way for this phone"), REMOVING("Taking the voice out"), KEEPING("Saving"),
}

/** The song being worked on. `fraction` of the step. `ahead`: so far along that it can be sung from the start already. */
data class Making(val id: String, val step: Step, val fraction: Float = 0f, val secondsLeft: Int? = null, val ahead: Boolean = false)

/**
 * Karaoke: songs without their voice, made on this phone and kept next to the songs, and heard in
 * their place while it's on. [KaraokeWorker] makes them, [KaraokeRenderer] plays them.
 */
class Karaoke(private val app: MusicApp, private val scope: CoroutineScope, /** The main thread's. */ private val main: CoroutineScope) {
    private val index = File(app.filesDir, "karaoke.json")
    private val prefs = app.getSharedPreferences("karaoke", 0)
    /** Plain sound, 10 MB a minute: the last few songs', ready to be mixed in. */
    private val folder = File(app.cacheDir, "karaoke")

    private val _songs = MutableStateFlow(load())
    val songs: StateFlow<Map<String, Kept>> = _songs.asStateFlow()
    private val _wanted = MutableStateFlow(prefs.getString("wanted", null).orEmpty().split(',').filter { it.isNotEmpty() })
    /** Songs to make a version of, in order. */
    val wanted: StateFlow<List<String>> = _wanted.asStateFlow()
    private val _making = MutableStateFlow<Making?>(null)
    val making: StateFlow<Making?> = _making.asStateFlow()
    private val _problems = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Why a song's version couldn't be made. */
    val problems: StateFlow<Map<String, String>> = _problems.asStateFlow()
    /** A version is done, or `why` it isn't. */
    data class News(val song: Song, val why: String?)
    private val _news = MutableSharedFlow<News>(extraBufferCapacity = 4)
    val news: SharedFlow<News> = _news.asSharedFlow()

    private val _on = MutableStateFlow(false)
    /** Songs that have a karaoke version are heard that way. Not kept: the app always opens with it off. */
    val on: StateFlow<Boolean> = _on.asStateFlow()
    fun turn(on: Boolean) { _on.value = on }
    /** How much of the voice stays where it's taken out, 0 to 1. */
    val voice: Float get() = app.prefs.karaokeVoice.value

    @Volatile private var stages: Map<String, Stage> = emptyMap()
    /** What's mixed into a song now; asked for on the player's thread. */
    fun stage(id: String): Stage? = stages[id]

    /** The song being made, sung along to already; and its sound so far. */
    private val early = MutableStateFlow<Pair<String, PcmFile>?>(null)
    private var singingEarly: String? = null
    private val lyricsChanged = MutableStateFlow(0)

    fun has(id: String) = _songs.value[id]?.lag != null

    // What's heard

    init {
        main.launch {
            combine(_on, app.player.current, app.player.queue, _songs, early) { on, current, queue, songs, early ->
                // The next one too, as it starts without a gap.
                val ids = if (on && current != null) listOfNotNull(current, queue.ids.getOrNull(queue.ids.indexOf(current) + 1)) else emptyList()
                ids.distinct().associateWith { id -> songs[id] to early?.takeIf { it.first == id }?.second }.filterValues { (kept, sound) -> kept?.lag != null || sound != null }
            }.combine(lyricsChanged, ::Pair).distinctUntilChanged().collectLatest { (wanted, _) ->
                stages = stages.filterKeys { it in wanted }
                for ((id, state) in wanted) try {
                    stage(id, state.first ?: Kept(), state.second)?.let { stages = stages + (id to it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "$id's karaoke version can't be played", e)
                }
            }
        }
    }

    private suspend fun stage(id: String, kept: Kept, sofar: PcmFile?): Stage? = withContext(Dispatchers.IO) {
        val song = app.library.now.songs[id] ?: return@withContext null
        val lyrics = runCatching { app.lyrics.find(song, ask = false) }.getOrNull()
        val sound: PcmFile
        val rate: Int
        if (kept.lag == null) { sound = sofar ?: return@withContext null; rate = Separator.RATE }
        else {
            val file = sound(id)
            if (!file.exists()) {
                room(keep = 4)
                val part = File(folder, "$id.part")
                try {
                    prefs.edit().putInt(RATE + id, SongSound.decode(app, app.files.karaoke(id), part, skip = kept.lag)).apply()
                    if (!part.renameTo(file)) throw IOException("couldn't keep the sound")
                } finally { part.delete() }
            }
            file.setLastModified(System.currentTimeMillis())
            sound = PcmFile(file)
            rate = prefs.getInt(RATE + id, Separator.RATE)
        }
        Stage(sound, rate, Cuts.of(kept.choice, lyrics, rate))
    }

    private fun sound(id: String) = File(folder, "$id.pcm")
    /** All but the sounds used last. */
    private fun room(keep: Int) {
        folder.mkdirs()
        folder.listFiles { f -> f.extension == "pcm" }.orEmpty().sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
    }

    fun choose(id: String, choice: Choice) = edit { it + (id to (it[id] ?: Kept()).copy(choice = choice)) }

    /** The lyrics were found, or moved against the song. */
    fun lyricsChanged() { lyricsChanged.value++ }

    // Making and taking away

    /** Why a song can't have a version, or null. */
    fun obstacle(song: Song): String? {
        val minutes = song.durationMs / 60_000
        val network = app.getSystemService(ConnectivityManager::class.java)
        val downloads = !Remover.isHere(app) || !app.library.now.isDownloaded(song.id)
        return when {
            minutes >= MAX_MINUTES -> tr("Karaoke is for songs of up to %s minutes.", MAX_MINUTES)
            app.cacheDir.usableSpace < 400_000_000L + (minutes + 1) * 35_000_000L -> tr("There isn't enough room on this phone.")
            downloads && network.activeNetwork == null -> tr("There's no internet connection.")
            downloads && network.isActiveNetworkMetered && app.prefs.wifiOnly.value -> tr("The first download is for Wi-Fi. You can change that in Settings.")
            else -> null
        }
    }

    fun make(song: Song) {
        _problems.update { it - song.id }
        obstacle(song)?.let { why -> _problems.update { it + (song.id to why) }; return }
        app.library.edit { dev.stow.music.library.LibraryEdits.know(it, listOf(song)) }
        want { if (song.id in it) it else it + song.id }
        start()
    }

    fun start() {
        if (_wanted.value.isEmpty()) return
        WorkManager.getInstance(app).enqueueUniqueWork("karaoke", ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<KaraokeWorker>().build())
    }

    private var working: Job? = null

    fun cancel(id: String) {
        want { it - id }
        if (_making.value?.id == id) working?.cancel()
    }

    fun remove(ids: Collection<String>) {
        ids.forEach { id ->
            cancel(id)
            app.files.karaoke(id).delete()
            sound(id).delete()
        }
        // Which lines are whose is the listener's own work: that stays.
        edit { songs -> songs.mapValues { (id, kept) -> if (id in ids) kept.copy(lag = null) else kept } }
    }

    /** All versions, and the model. */
    fun removeAll() {
        remove(_songs.value.filterValues { it.lag != null }.keys)
        _wanted.value.forEach(::cancel)
        Remover.file(app).delete()
        folder.deleteRecursively()
    }

    fun bytes(): Long = _songs.value.filterValues { it.lag != null }.keys.sumOf { app.files.karaoke(it).length() } + Remover.file(app).length()

    /** From the song's start, with what's made of it so far; the rest is made faster than it plays. */
    fun singEarly(id: String) {
        singingEarly = id
        early.value = id to PcmFile(File(folder, MADE))
        turn(true)
        app.player.jumpTo(id)
    }

    /** All that's asked for, one after the other. */
    suspend fun work(show: (Song, Making) -> Unit) = coroutineScope {
        while (true) {
            val id = _wanted.value.firstOrNull() ?: break
            val song = app.library.now.songs[id]
            // Still there from before: the app was ended in the middle of this song.
            val times = if (prefs.getString(BEGUN, null) == id) prefs.getInt(TIMES, 0) + 1 else 1
            // More than once: it's too much for this phone.
            if (song == null || times > 2) {
                prefs.edit().remove(BEGUN).apply()
                leftovers(id).forEach { it.delete() }
                if (song != null) failed(song, tr("This phone couldn't finish it: it may not have enough memory."))
                want { it - id }
                continue
            }
            prefs.edit().putString(BEGUN, id).putInt(TIMES, times).commit()
            val job = launch { one(song) { _making.value = it; show(song, it) } }
            working = job
            job.join()
            prefs.edit().remove(BEGUN).apply()
            _making.value = null
            early.value = null
            singingEarly = null
            want { it - id }
        }
    }

    private fun failed(song: Song, why: String) {
        _problems.update { it + (song.id to why) }
        _news.tryEmit(News(song, why))
    }

    private suspend fun one(song: Song, show: (Making) -> Unit) {
        try {
            if (!has(song.id)) version(song, show)
            _news.tryEmit(News(song, null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "${song.id}: no karaoke version", e)
            failed(song, when (e) {
                is RemoverProcess.Died -> tr("This phone couldn't finish it: it may not have enough memory.")
                is UnknownHostException -> tr("There's no internet connection.")
                is Refused -> tr("YouTube is limiting requests from this connection for a few minutes. Downloaded songs still play.")
                is NoSong -> tr("The song didn't download.")
                else -> tr("It didn't work: %s", e.message ?: e.javaClass.simpleName)
            })
        }
    }

    private class NoSong : IOException()
    private class Refused : IOException()

    /** What's only there while a version is made: the song's sound, room for a copy, the sound without its voice, and the file it becomes. */
    private fun leftovers(id: String) = listOf(File(folder, "song"), File(folder, "scratch"), File(folder, MADE), File(app.files.karaoke(id).path + ".part"))

    private suspend fun version(song: Song, show: (Making) -> Unit) = withContext(Dispatchers.IO) {
        fun step(step: Step, fraction: Float = 0f) = show(Making(song.id, step, fraction))
        if (!app.library.now.isDownloaded(song.id)) {
            step(Step.SONG)
            app.downloads.download(listOf(song))
            val watch = launch { app.downloads.progress.collect { if (it?.first == song.id) step(Step.SONG, it.second) } }
            val (state, held) = combine(app.library.state, app.downloads.held) { library, held -> library.downloads[song.id]?.state to held }.first { (state, held) -> state != DownloadState.QUEUED || held }
            watch.cancel()
            // The download goes on by itself later; waiting here for it would look stuck.
            if (held && state == DownloadState.QUEUED) throw Refused()
            if (state != DownloadState.DONE) throw NoSong()
        }
        if (!Remover.isHere(app)) { step(Step.MODEL); Remover.download(app) { step(Step.MODEL, it) } }
        room(keep = 3)
        val (original, scratch, made, coded) = leftovers(song.id)
        try {
            step(Step.READING)
            val rate = SongSound.decode(app, app.files.song(song.id), original)
            if (rate != Separator.RATE) {
                Resampler.convert(PcmFile(original), rate, scratch, Separator.RATE)
                if (!scratch.renameTo(original)) throw IOException("couldn't keep the sound")
            }
            val way = prefs.getString("way", null)?.let { name -> Way.entries.firstOrNull { it.name == name } }
                ?: RemoverProcess.fastest(app, scratch) { step(Step.TRYING, it) }.also { prefs.edit().putString("way", it.name).apply() }
            step(Step.REMOVING)
            // What's made so far is at the model's rate: it can only be sung to if that's the song's own.
            val early = rate == Separator.RATE
            removing(song.id, way, original, made) { show(it.copy(ahead = it.ahead && early)) }
            show(Making(song.id, Step.KEEPING, ahead = early))
            if (rate != Separator.RATE) {
                Resampler.convert(PcmFile(made), Separator.RATE, scratch, rate)
                if (!scratch.renameTo(made)) throw IOException("couldn't keep the sound")
            }
            original.delete()
            val sound = PcmFile(made)
            SongSound.encode(sound, rate, coded) { show(Making(song.id, Step.KEEPING, it, ahead = early)) }
            // Read back, to be sure of it, and to know where it begins.
            SongSound.decode(app, coded, scratch)
            val lag = SongSound.lag(sound, PcmFile(scratch)) ?: throw IOException("the saved sound is different")
            if (!coded.renameTo(app.files.karaoke(song.id))) throw IOException("couldn't keep the file")
            prefs.edit().putInt(RATE + song.id, rate).apply()
            made.renameTo(sound(song.id))
            edit { it + (song.id to (it[song.id] ?: Kept()).copy(lag = lag)) }
        } finally {
            leftovers(song.id).forEach { it.delete() }
        }
    }

    /** Follows how far the other process is, by the file it writes. */
    private suspend fun removing(id: String, way: Way, from: File, to: File, show: (Making) -> Unit) = coroutineScope {
        to.delete()
        val total = from.length()
        val job = async { RemoverProcess.separate(app, way, from, to) }
        val watch = launch {
            var began = 0L; var first = 0L; var before = 0L
            while (true) {
                delay(300)
                val done = to.length()
                if (done == before) continue
                before = done
                // Counted from the first part on: before it, the model was loading.
                if (began == 0L) { began = System.nanoTime(); first = done; show(Making(id, Step.REMOVING, done.toFloat() / total)); continue }
                val left = (total - done) * ((System.nanoTime() - began) / 1e9) / (done - first)
                val ahead = isAhead(done / BYTES_A_SECOND, total / BYTES_A_SECOND, left)
                show(Making(id, Step.REMOVING, done.toFloat() / total, left.toInt(), ahead))
                if (singingEarly == id) early.value = id to PcmFile(to)
            }
        }
        job.await()
        watch.cancel()
        // Whoever sings along already goes on with all of it until it's saved.
        if (singingEarly == id) early.value = id to PcmFile(to)
    }

    private fun want(change: (List<String>) -> List<String>) {
        _wanted.update(change)
        prefs.edit().putString("wanted", _wanted.value.joinToString(",")).apply()
    }

    private fun edit(change: (Map<String, Kept>) -> Map<String, Kept>) {
        _songs.update(change)
        scope.launch { save() }
    }

    @Synchronized private fun save() {
        val temp = File(index.path + ".tmp")
        runCatching { temp.writeText(Kept.encode(_songs.value.filterValues { it != Kept() })); if (!temp.renameTo(index)) throw IOException() }
            .onFailure { Log.e(TAG, "Couldn't save the karaoke choices", it) }
    }

    private fun load(): Map<String, Kept> = runCatching { Kept.decode(index.readText()) }.getOrDefault(emptyMap())
        .mapValues { (id, kept) -> if (kept.lag != null && !app.files.karaoke(id).exists()) kept.copy(lag = null) else kept }

    companion object {
        private const val TAG = "StowMusic"
        private const val RATE = "rate:"
        private const val MADE = "made"
        private const val BEGUN = "begun"
        private const val TIMES = "times"
        const val MAX_MINUTES = 15
        private const val BYTES_A_SECOND = Separator.RATE * 4.0

        /** Played from the start now, it's all made before it's needed, with a fifth to spare (a phone that gets hot slows down). */
        fun isAhead(doneSeconds: Double, totalSeconds: Double, secondsLeft: Double): Boolean = doneSeconds >= 10 && secondsLeft * 1.2 + 5 < totalSeconds
    }
}
