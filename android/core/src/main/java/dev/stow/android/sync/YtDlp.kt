package dev.stow.android.sync

import android.content.Context
import android.os.Environment
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dev.stow.android.data.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** When yt-dlp was last updated, kept between launches (the app's settings). */
interface YtDlpMemory {
    var lastYtDlpUpdate: Long
}

/** yt-dlp (with its own Python, ffmpeg and QuickJS) from youtubedl-android. */
object YtDlp {
    private val mutex = Mutex()
    @Volatile private var ready = false
    /** Flat listings have no dates unless asked: this turns YouTube's "3 days ago" into an approximate timestamp. */
    private const val APPROXIMATE_DATES = "youtubetab:approximate_date"
    private const val UPDATE_INTERVAL_MS = 24 * 60 * 60 * 1000L

    /**
     * yt-dlp's cache: YouTube's player script and the answers to its challenges, worked out once
     * and reused (solving them again in QuickJS took most of every lookup). Without this option
     * youtubedl-android runs every request with --no-cache-dir.
     */
    fun cacheDir(context: Context) = File(context.cacheDir, "yt-dlp")

    /** Unpacks Python and ffmpeg the first time (a few seconds). */
    suspend fun ensureReady(context: Context) = mutex.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            YoutubeDL.getInstance().init(context.applicationContext)
            FFmpeg.getInstance().init(context.applicationContext)
        }
        ready = true
    }

    private val updateLock = Mutex()
    @Volatile private var lastUpdateAttempt = 0L
    /** After a failed update (no network yet at launch), standalone's runs try again at most this often. */
    private const val UPDATE_RETRY_MS = 60 * 1000L

    /** YouTube changes often; keep yt-dlp at the newest stable release (checked daily). */
    suspend fun updateIfDue(context: Context, memory: YtDlpMemory, force: Boolean = false): String? = updateLock.withLock {
        if (!force && System.currentTimeMillis() - memory.lastYtDlpUpdate < UPDATE_INTERVAL_MS) null else update(context, memory)
    }

    /**
     * Before standalone's own yt-dlp runs (checks, seeds): the daily update when it's due, so a
     * fresh install doesn't read YouTube with the bundled, older yt-dlp (no dates, no stream
     * states) because the launch-time update had no network. Tried at most once a minute; runs
     * that come while it updates wait for it.
     */
    suspend fun updateBeforeUse(context: Context, memory: YtDlpMemory) {
        fun fresh() = System.currentTimeMillis() - memory.lastYtDlpUpdate < UPDATE_INTERVAL_MS
        if (fresh()) return
        updateLock.withLock {
            if (fresh() || System.currentTimeMillis() - lastUpdateAttempt < UPDATE_RETRY_MS) return@withLock
            update(context, memory)
        }
    }

    private suspend fun update(context: Context, memory: YtDlpMemory): String? {
        ensureReady(context)
        lastUpdateAttempt = System.currentTimeMillis()
        return withContext(Dispatchers.IO) {
            runCatching {
                val status = YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.STABLE)
                memory.lastYtDlpUpdate = System.currentTimeMillis()
                status?.name
            }.onFailure { Log.w("Stow", "yt-dlp update failed", it) }.getOrNull()
        }
    }

    fun version(context: Context): String? = runCatching { YoutubeDL.getInstance().version(context.applicationContext) }.getOrNull()

    fun downloadDir(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "stow").apply { mkdirs() }

    fun deleteFiles(context: Context, id: String) {
        downloadDir(context).listFiles { file -> file.name.startsWith("$id.") }?.forEach { it.delete() }
    }

    /** Streams: H.264 up to 1080p, preferring 60 fps (downloads follow the quality setting instead). */
    private const val STREAM_SORT = "res:1080,fps,vcodec:h264,acodec:m4a"

    /**
     * Downloads the video in `formatSort`'s order (see Stow's DownloadQuality)
     * with the best audio, merged into an MP4. `cookies` (members-only videos) is a Netscape
     * cookies.txt. Returns the file.
     */
    suspend fun download(context: Context, video: Video, cookies: File?, formatSort: String, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            ensureReady(context)
            val dir = downloadDir(context)
            val request = YoutubeDLRequest(video.watchUrl).apply {
                addOption("--cache-dir", cacheDir(context).absolutePath)
                addOption("-o", File(dir, "%(id)s.%(ext)s").absolutePath)
                addOption("-S", formatSort)
                addOption("-f", "bv*+ba/b")
                addOption("--merge-output-format", "mp4")
                addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--newline")
                if (cookies != null) addOption("--cookies", cookies.absolutePath)
            }
            var last = -1
            val response = YoutubeDL.getInstance().execute(request, video.id) { progress, _, _ ->
                val percent = progress.toInt().coerceIn(0, 100)
                if (percent != last) {
                    last = percent
                    onProgress(percent)
                }
            }
            if (response.exitCode != 0) error(summary(response.err))
            dir.listFiles { file ->
                file.name.startsWith("${video.id}.") && file.extension in setOf("mp4", "mkv", "webm") && !file.name.contains(".f")
            }?.maxByOrNull { it.length() } ?: error("yt-dlp finished but no file was found")
        }

    /** Just the sound of a video, as the file YouTube has (AAC in an .m4a when there is one), into `file`. */
    suspend fun downloadAudio(context: Context, videoId: String, file: File, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        ensureReady(context)
        val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId").apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("-o", file.absolutePath)
            addOption("-f", "ba[ext=m4a]/ba")
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--newline")
        }
        val response = YoutubeDL.getInstance().execute(request, "audio-$videoId") { progress, _, _ -> onProgress(progress.toInt().coerceIn(0, 100)) }
        if (response.exitCode != 0) error(summary(response.err))
        if (file.length() == 0L) error("yt-dlp finished but no file was found")
    }

    /**
     * When YouTube last asked for a sign-in to prove this isn't a bot, as it does after too many
     * requests: of the direct request, and of yt-dlp too (either can be let through alone).
     */
    @Volatile private var directRefusedAt = 0L
    @Volatile private var refusedAt = 0L

    /** With yt-dlp refused too, looking ahead stops for a while, so it doesn't make things worse. */
    val holdsOff: Boolean get() = isRecent(refusedAt)
    private fun isRecent(refusal: Long) = System.currentTimeMillis() - refusal < HOLD_OFF_MS
    private const val HOLD_OFF_MS = 10 * 60 * 1000L

    /**
     * Looks up everything needed to stream a video (see [StreamInfo]): one lookup serves every
     * quality. yt-dlp's own pick (the best up to 1080p, H.264 first) is the fallback. `direct`
     * false: yt-dlp only (links from the direct request that stopped working).
     */
    suspend fun stream(context: Context, video: Video, cookies: File?, direct: Boolean = true): StreamInfo {
        // The fast client first: it takes no cookies (members-only videos) and doesn't do live.
        if (cookies == null && video.liveStatus !in LIVE) {
            // YouTube asked directly first: a fraction of a second, where a yt-dlp run takes 2-3 s.
            if (direct && !isRecent(directRefusedAt)) try {
                val started = System.currentTimeMillis()
                return DirectLookup.stream(video.id).also {
                    Log.i("StowStream", "${video.id} looked up in ${System.currentTimeMillis() - started} ms (direct)")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if ((e as? DirectLookup.Refused)?.tooMany == true) directRefusedAt = System.currentTimeMillis()
                Log.w("StowStream", "${video.id}: YouTube didn't answer directly, trying yt-dlp: ${e.message}")
            }
            try {
                return streamOnce(context, video, null, FAST_CLIENT).also { require(it.videos.isNotEmpty() && it.audioUrl != null) { "no separate streams" } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if ("not a bot" in e.message.orEmpty()) refusedAt = System.currentTimeMillis()
                Log.w("StowStream", "${video.id}: the fast lookup failed, trying YouTube's usual clients: ${e.message}")
            }
        }
        return streamOnce(context, video, cookies, null)
    }

    private suspend fun streamOnce(context: Context, video: Video, cookies: File?, extractorArgs: String?): StreamInfo = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        ensureReady(context)
        val request = YoutubeDLRequest(video.watchUrl).apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("-j")
            addOption("-S", STREAM_SORT)
            addOption("-f", "bv*+ba/b")
            addOption("--no-playlist")
            if (extractorArgs != null) addOption("--extractor-args", extractorArgs)
            if (cookies != null) addOption("--cookies", cookies.absolutePath)
        }
        val response = YoutubeDL.getInstance().execute(request, "stream-${video.id}-$started")
        Log.i("StowStream", "${video.id} looked up in ${System.currentTimeMillis() - started} ms${if (extractorArgs != null) " (fast)" else ""}")
        if (response.exitCode != 0) error(summary(response.err))
        StreamInfo.parse(org.json.JSONObject(response.out.lineSequence().first { it.trimStart().startsWith("{") }))
    }

    /**
     * The watch page's details for a video that wasn't streamed (a download): one `-J` run without
     * picking formats, which still lists the storyboards. `cookies` for members-only videos.
     */
    suspend fun details(context: Context, video: Video, cookies: File?): VideoDetails? = withContext(Dispatchers.IO) {
        ensureReady(context)
        val request = YoutubeDLRequest(video.watchUrl).apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("-J")
            addOption("--skip-download")
            addOption("--no-playlist")
            addOption("--ignore-no-formats-error")
            addOption("--no-warnings")
            if (cookies != null) addOption("--cookies", cookies.absolutePath)
        }
        val response = YoutubeDL.getInstance().execute(request, "details-${video.id}")
        if (response.exitCode != 0) throw java.io.IOException(summary(response.err))
        VideoDetails.parse(org.json.JSONObject(response.out.lineSequence().first { it.trimStart().startsWith("{") }))
    }

    /** What a download would take, in bytes (yt-dlp's figure for the format it would pick); null when it doesn't say. */
    suspend fun downloadSize(context: Context, video: Video, cookies: File?, formatSort: String): Long? = withContext(Dispatchers.IO) {
        ensureReady(context)
        val request = YoutubeDLRequest(video.watchUrl).apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("-j")
            addOption("-S", formatSort)
            addOption("-f", "bv*+ba/b")
            addOption("--no-playlist")
            if (cookies != null) addOption("--cookies", cookies.absolutePath)
        }
        val response = YoutubeDL.getInstance().execute(request, "size-${video.id}")
        if (response.exitCode != 0) return@withContext null
        val info = org.json.JSONObject(response.out.lineSequence().first { it.trimStart().startsWith("{") })
        fun size(o: org.json.JSONObject) = o.optLong("filesize").takeIf { it > 0 } ?: o.optLong("filesize_approx").takeIf { it > 0 }
        val formats = info.optJSONArray("requested_formats")
        if (formats != null && formats.length() > 0) {
            val sizes = (0 until formats.length()).map { size(formats.getJSONObject(it)) }
            if (sizes.any { it == null }) null else sizes.sumOf { it!! }
        } else size(info)
    }

    /**
     * YouTube's search results for `query` as yt-dlp's JSON (a second or two; no cookies, so not
     * personalized). `resultsUrl` (YouTube's results page with its filters, see
     * Stow's SearchFilters) is listed instead of a plain search when given.
     */
    suspend fun search(context: Context, query: String, count: Int, resultsUrl: String? = null): String = withContext(Dispatchers.IO) {
        ensureReady(context)
        // One search at a time: a new one stops the last. Each has its own id, since the stopped
        // one's cleanup would otherwise clear the new one's.
        val id = "search-${searches.incrementAndGet()}"
        lastSearch.getAndSet(id)?.let(::cancel)
        val request = YoutubeDLRequest(resultsUrl ?: "ytsearch$count:$query").apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("--flat-playlist")
            addOption("-J")
            addOption("--extractor-args", APPROXIMATE_DATES)
            // The results page goes on for as long as you scroll.
            if (resultsUrl != null) addOption("--playlist-end", count.toString())
        }
        val response = try {
            YoutubeDL.getInstance().execute(request, id)
        } finally {
            lastSearch.compareAndSet(id, null)
        }
        if (response.exitCode != 0) throw java.io.IOException(summary(response.err))
        response.out.lineSequence().first { it.trimStart().startsWith("{") }
    }

    /** A channel's latest `count` videos (`tab` "videos") or past streams ("streams") as yt-dlp's JSON (a second or two). */
    suspend fun channelTab(context: Context, channelId: String, tab: String, count: Int): String = withContext(Dispatchers.IO) {
        ensureReady(context)
        val request = YoutubeDLRequest("https://www.youtube.com/channel/$channelId/$tab").apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("--flat-playlist")
            addOption("-J")
            addOption("--extractor-args", APPROXIMATE_DATES)
            addOption("--playlist-end", count.toString())
        }
        val response = YoutubeDL.getInstance().execute(request, "channel-${searches.incrementAndGet()}")
        // A channel without live streams has no Live tab: yt-dlp says so as an error.
        if (response.exitCode != 0) throw java.io.IOException(summary(response.err))
        response.out.lineSequence().first { it.trimStart().startsWith("{") }
    }

    private val searches = java.util.concurrent.atomic.AtomicLong()
    private val lastSearch = java.util.concurrent.atomic.AtomicReference<String?>(null)

    /** yt-dlp's max_comments: in all, top-level, replies in all, replies per thread. */
    const val COMMENT_LIMITS = "80,40,60,6"

    /**
     * yt-dlp's ios_producer client (2026.11.23 and later): H.264 and AAC up to 1080p60 with no
     * JavaScript challenge to solve and no wait. YouTube's usual clients (tv_samsung) need the
     * player's JavaScript run in QuickJS, and their links refuse to load for about 5 s on videos
     * with ads. It takes no cookies, so members-only videos use the usual ones.
     */
    private const val FAST_CLIENT_ARGS = "player_client=ios_producer;skip=hls"
    private const val FAST_CLIENT = "youtube:$FAST_CLIENT_ARGS"
    private val LIVE = setOf("is_live", "is_upcoming", "post_live", "live", "upcoming")

    /** The video's top comments as yt-dlp's JSON answer, trimmed to the comments (about 5-10 s). */
    suspend fun comments(context: Context, videoId: String, cookies: File?): String = withContext(Dispatchers.IO) {
        ensureReady(context)
        val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId").apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("-j")
            addOption("--skip-download")
            addOption("--write-comments")
            addOption("--no-playlist")
            addOption("--ignore-no-formats-error")
            addOption("--extractor-args", "youtube:max_comments=$COMMENT_LIMITS;comment_sort=top" +
                      if (cookies == null) ";$FAST_CLIENT_ARGS" else "")
            if (cookies != null) addOption("--cookies", cookies.absolutePath)
        }
        val response = YoutubeDL.getInstance().execute(request, "comments-$videoId")
        if (response.exitCode != 0) throw java.io.IOException(summary(response.err))
        dev.stow.android.data.Comments.trim(response.out.lineSequence().first { it.trimStart().startsWith("{") })
    }

    /** One video's own details as yt-dlp's JSON (what a download made before 0.9.0 is of). */
    suspend fun videoInfo(context: Context, videoId: String): String = withContext(Dispatchers.IO) {
        ensureReady(context)
        val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId").apply {
            addOption("--cache-dir", cacheDir(context).absolutePath)
            addOption("-J")
            addOption("--skip-download")
            addOption("--no-playlist")
            addOption("--ignore-no-formats-error")
            addOption("--no-warnings")
        }
        val response = YoutubeDL.getInstance().execute(request, "info-$videoId")
        if (response.exitCode != 0) throw java.io.IOException(summary(response.err))
        response.out.lineSequence().first { it.trimStart().startsWith("{") }
    }

    fun cancel(id: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
    }

    /** yt-dlp's ERROR lines, short enough for a status. */
    fun summary(stderr: String?): String {
        val lines = stderr.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val errors = lines.filter { it.startsWith("ERROR:") }
        return (errors.ifEmpty { lines.takeLast(2) }).joinToString("\n").take(300).ifEmpty { "yt-dlp failed" }
    }
}
