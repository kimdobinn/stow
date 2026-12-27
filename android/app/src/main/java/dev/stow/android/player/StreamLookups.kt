package dev.stow.android.player

import android.content.Context
import android.net.ConnectivityManager
import dev.stow.android.data.Repository
import dev.stow.android.data.VideoItem
import dev.stow.android.sync.StreamInfo
import dev.stow.android.sync.YtDlp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Stream lookups (a fraction of a second, or a few when yt-dlp has to do it), kept until YouTube's links expire and shared by
 * playing and looking ahead: a video looked up while it sat on screen starts at once when tapped,
 * and one played again (to pick up where you left off) needs no second lookup. A tap on a video
 * being looked up ahead waits for that lookup instead of starting another. Main thread only.
 */
class StreamLookups(private val context: Context, private val repository: Repository, private val scope: CoroutineScope) {
    private val cache = HashMap<String, StreamInfo>()
    private val running = HashMap<String, Deferred<StreamInfo>>()
    /** Videos to look up ahead, newest last; only the latest few are kept. */
    private val pending = ArrayDeque<VideoItem>()
    private var worker: Job? = null
    private val recentPrefetches = ArrayDeque<Long>()
    /** A tap is waiting for a lookup: looking ahead holds off so it gets the phone to itself. */
    private var waiting = 0

    fun cached(id: String): StreamInfo? = cache[id]?.takeIf { it.isFresh() }

    /** Told each time a lookup comes in (the player adds a queued video it was waiting for). */
    var onFound: ((String) -> Unit)? = null

    /** Told of a video on screen (or up next) whose stream is known, to load its start (see [LoadAhead]). */
    var onAhead: ((String, StreamInfo) -> Unit)? = null

    /** The lookup for `id` if one is here or under way (never starts one); null otherwise or when it fails. */
    suspend fun peek(id: String): StreamInfo? =
        cached(id) ?: running[id]?.let {
            try { it.await() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
        }

    /** Videos whose direct links stopped working: yt-dlp looks those up. */
    private val notDirect = HashSet<String>()

    /** After a stream stopped working (its links expired early): the next play looks it up again, with yt-dlp. */
    fun forget(id: String) {
        cache.remove(id)
        notDirect += id
    }

    /** The lookup for `item`: from the cache, the one already running, or a new one. */
    suspend fun get(item: VideoItem): StreamInfo {
        cached(item.id)?.let { return it }
        waiting++
        try {
            return (running[item.id] ?: start(item)).await()
        } finally {
            waiting--
        }
    }

    /**
     * Looks `item` up ahead (it's on screen), so tapping it plays at once. Skipped for downloads,
     * live streams and members-only videos (those need the cookies written out), with Data Saver
     * on, and past [MAX_PER_MINUTE].
     */
    fun prefetch(item: VideoItem) {
        val video = item.video
        if (item.isPlayable || video.isMembersOnly || video.liveStatus in NOT_PREFETCHED) return
        cached(item.id)?.let { onAhead?.invoke(item.id, it); return }
        if (item.id in running || pending.any { it.id == item.id }) return
        if (dataSaverOn() || YtDlp.holdsOff) return
        pending.addLast(item)
        while (pending.size > MAX_PENDING) pending.removeFirst()
        if (worker?.isActive != true) worker = scope.launch { drain() }
    }

    private suspend fun drain() {
        while (pending.isNotEmpty()) {
            if (waiting > 0) { kotlinx.coroutines.delay(500); continue }
            if (YtDlp.holdsOff) { pending.clear(); return }
            val now = System.currentTimeMillis()
            while (recentPrefetches.isNotEmpty() && now - recentPrefetches.first() > 60_000) recentPrefetches.removeFirst()
            if (recentPrefetches.size >= MAX_PER_MINUTE) { pending.clear(); return }
            val item = pending.removeLast()
            if (cached(item.id) != null || item.id in running) continue
            recentPrefetches.addLast(now)
            runCatching { start(item).await() }.onSuccess { onAhead?.invoke(item.id, it) }
        }
    }

    private fun start(item: VideoItem): Deferred<StreamInfo> = scope.async {
        val cookies = if (item.video.isMembersOnly) repository.cookiesFile() else null
        try {
            YtDlp.stream(context, item.video, cookies, direct = item.id !in notDirect).also { cache[item.id] = it }
        } finally {
            cookies?.delete()
            running.remove(item.id)
            // Expired ones aren't worth keeping.
            cache.entries.removeAll { !it.value.isFresh() }
        }
    }.also { running[item.id] = it; it.invokeOnCompletion { e -> if (e == null) scope.launch { onFound?.invoke(item.id) } } }

    private fun dataSaverOn(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return connectivity.isActiveNetworkMetered &&
            connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }

    companion object {
        // The fast client makes a lookup cheap enough to look a little further ahead.
        private const val MAX_PENDING = 3
        private const val MAX_PER_MINUTE = 10
        private val NOT_PREFETCHED = setOf("is_live", "is_upcoming", "post_live", "live", "upcoming")
    }
}
