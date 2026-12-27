package dev.stow.android.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.stow.android.sync.StreamChoice
import dev.stow.android.sync.StreamInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** When the start of a video is loaded before it's tapped, and how much of it (pure, so it's tested). */
object LoadAheadRules {
    /**
     * Always on Wi-Fi; on a metered network (mobile data, a hotspot) only when that's turned on in
     * Settings, and never with Data Saver.
     */
    fun loads(connected: Boolean, metered: Boolean, dataSaver: Boolean, onMobile: Boolean): Boolean =
        connected && (!metered || (onMobile && !dataSaver))

    /** How much of the picture's file: its index and the first few seconds. `height` null: yt-dlp's own pick, up to 1080p. */
    fun videoBytes(height: Int?): Long = when {
        height == null || height > 720 -> 1_500_000
        height > 480 -> 900_000
        else -> 500_000
    }

    /** The same of the sound's file. */
    const val AUDIO_BYTES = 100_000L

    /** Where data costs nothing, once every video waiting has its first seconds: about 10 s of them. */
    fun moreVideoBytes(height: Int?): Long = videoBytes(height) * 3
    const val MORE_AUDIO_BYTES = 200_000L

    /**
     * A video you're partway through starts further in, at a place in the file only its index
     * tells: just that part is loaded, not a start that wouldn't be played.
     */
    const val INDEX_BYTES = 60_000L

    /** What Settings says one video costs on mobile data, in whole MB. `height`: the quality picked, null for Auto (720p there). */
    fun megabytes(height: Int?): Int = kotlin.math.ceil((videoBytes(height ?: 720) + AUDIO_BYTES) / 1_000_000.0).toInt()
}

/**
 * Loads the first seconds of the videos resting on screen, once their streams are looked up, so a
 * tap has them already and the player only goes to the network for what comes after. One video at a
 * time, the newest first, and never while a tap is waiting: [stop] gives it the connection. With all
 * of them started, an unmetered connection goes on to load more of each.
 * Main thread only.
 */
@OptIn(UnstableApi::class)
class LoadAhead(private val context: Context, private val scope: CoroutineScope, private val onMobile: () -> Boolean,
                /** The player is waiting for data itself: nothing else gets in its way. */
                private val playerWaits: () -> Boolean,
                /** The files a tap would play now (the quality picked, or Auto's for this connection). */
                private val choose: (StreamInfo) -> StreamChoice) {
    private class Wanted(val id: String, val info: StreamInfo, val fromStart: Boolean, val more: Boolean = false)

    private val pending = ArrayDeque<Wanted>()
    /** The ones whose first seconds are here, to load more of. */
    private val started = ArrayDeque<Wanted>()
    private var worker: Job? = null
    @Volatile private var writing: CacheWriter? = null

    /** `fromStart` false: you're partway through it, and a tap goes on from there. */
    fun want(id: String, info: StreamInfo, fromStart: Boolean) {
        if (!allowed()) return
        pending.removeAll { it.id == id }
        pending.addLast(Wanted(id, info, fromStart))
        while (pending.size > MAX_PENDING) pending.removeFirst()
        if (worker?.isActive != true) worker = scope.launch { drain() }
    }

    /** A video was tapped: what's loaded so far of it is kept, the rest is the player's. */
    fun stop() {
        pending.clear()
        started.clear()
        worker?.cancel()
        worker = null
        writing?.cancel()
    }

    private suspend fun drain() {
        while (pending.isNotEmpty() || started.isNotEmpty()) {
            if (!allowed()) { pending.clear(); started.clear(); return }
            if (playerWaits()) { delay(500); continue }
            val next = pending.removeLastOrNull() ?: started.removeLast()
            if (next.more && metered()) continue
            // Links YouTube holds back (ads before the video) answer 403 until then.
            val wait = next.info.availableAt - System.currentTimeMillis()
            if (wait > MAX_WAIT_MS) continue
            if (wait > 0) delay(wait + 250)
            if (!next.info.isFresh()) continue
            val choice = choose(next.info)
            val (soundBytes, pictureBytes) = when {
                !next.fromStart -> LoadAheadRules.INDEX_BYTES to LoadAheadRules.INDEX_BYTES
                next.more -> LoadAheadRules.MORE_AUDIO_BYTES to LoadAheadRules.moreVideoBytes(choice.height)
                else -> LoadAheadRules.AUDIO_BYTES to LoadAheadRules.videoBytes(choice.height)
            }
            val began = System.currentTimeMillis()
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    // The sound first: it's small, and the picture can't start without it.
                    val sound = choice.audioUrl?.let { write(it, soundBytes, next.info.headers) } ?: 0L
                    // Stopped between the two: the tap has the connection now.
                    ensureActive()
                    sound + write(choice.videoUrl, pictureBytes, next.info.headers)
                }.onFailure { Log.i("StowStream", "${next.id}: not loaded ahead: ${it.message}") }.getOrNull()
            }
            if (loaded == null) continue
            if (loaded > 0) Log.i("StowStream", "${next.id}: ${loaded / 1000} KB loaded ahead in ${System.currentTimeMillis() - began} ms")
            if (next.fromStart && !next.more && !metered()) {
                started.removeAll { it.id == next.id }
                started.addLast(Wanted(next.id, next.info, fromStart = true, more = true))
                while (started.size > MAX_PENDING) started.removeFirst()
            }
        }
    }

    /** Loads the first `bytes` of `url` (less what's there); how many came over the network. */
    private fun write(url: String, bytes: Long, headers: Map<String, String>): Long {
        var fetched = 0L
        val source = CacheDataSource.Factory().setCache(cache(context)).setUpstreamDataSourceFactory(http(headers)).createDataSourceForDownloading()
        val writer = CacheWriter(source, DataSpec(Uri.parse(url), 0, bytes), null) { _, _, new -> fetched += new }
        writing = writer
        try {
            writer.cache()
        } finally {
            writing = null
        }
        return fetched
    }

    /** Mobile data, a hotspot: data that may cost something. */
    private fun metered(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
    }

    private fun allowed(): Boolean {
        if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return false
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        return LoadAheadRules.loads(
            connected = network != null,
            metered = metered(),
            dataSaver = connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
            onMobile = onMobile(),
        )
    }

    companion object {
        private const val MAX_PENDING = 3
        private const val MAX_WAIT_MS = 15_000L
        private const val MAX_CACHE_BYTES = 120L * 1024 * 1024

        @Volatile private var made: SimpleCache? = null

        /** What was loaded ahead. Emptied at each start: the links it's kept by are only known while the app runs. */
        private fun cache(context: Context): SimpleCache = made ?: synchronized(this) {
            made ?: run {
                val folder = File(context.applicationContext.cacheDir, "ahead")
                val database = StandaloneDatabaseProvider(context.applicationContext)
                SimpleCache.delete(folder, database)
                SimpleCache(folder, LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES), database).also { made = it }
            }
        }

        fun http(headers: Map<String, String>): DataSource.Factory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setUserAgent(headers["User-Agent"])
            .setAllowCrossProtocolRedirects(true)

        /** What the player reads a stream through: what's loaded ahead, then the network (in [Parts]). It adds nothing to the store itself. */
        fun source(headers: Map<String, String>): DataSource.Factory {
            val http = PartSource.Factory(http(headers))
            val cache = made ?: return http
            return CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(http).setCacheWriteDataSinkFactory(null)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }
    }
}
