package dev.stow.music.player

import android.content.Context
import android.net.ConnectivityManager
import dev.stow.android.data.Video
import dev.stow.android.sync.YtDlp
import dev.stow.android.sync.YtDlpMemory
import dev.stow.music.loudness.Loudness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** There's no connection to look a song up with. */
class Offline : IOException("no connection")

/** Where a song's sound is on YouTube's servers, for a few hours at a time. Asked for once by whoever needs it first. */
class SongLookups(private val context: Context, private val memory: YtDlpMemory, private val loudness: Loudness, private val scope: CoroutineScope) {
    data class Link(val url: String, val headers: Map<String, String>, val expiresAt: Long) {
        val fresh: Boolean get() = System.currentTimeMillis() < expiresAt - 5 * 60_000
    }

    private val links = ConcurrentHashMap<String, Link>()
    private val running = HashMap<String, Deferred<Link>>()
    /** Songs whose links from the direct request didn't load: yt-dlp looks those up. */
    private val notDirect = ConcurrentHashMap.newKeySet<String>()
    private val permits = Semaphore(2)

    suspend fun link(id: String): Link {
        links[id]?.takeIf { it.fresh }?.let { return it }
        val job = synchronized(running) {
            running.getOrPut(id) { scope.async { permits.withPermit { look(id) } }.also { job -> job.invokeOnCompletion { synchronized(running) { running.remove(id) } } } }
        }
        return job.await()
    }

    /** The link stopped working: the next one comes from yt-dlp. */
    fun forget(id: String) {
        links.remove(id)
        notDirect += id
    }

    private suspend fun look(id: String): Link {
        // Said at once: yt-dlp would take a good while to find out.
        if (context.getSystemService(ConnectivityManager::class.java).activeNetwork == null) throw Offline()
        val direct = id !in notDirect
        if (!direct) YtDlp.updateBeforeUse(context, memory)
        val video = Video(id, channelId = "", channelTitle = "", title = "", publishedAt = null, thumbnailUrl = null, isMembersOnly = false)
        val info = YtDlp.stream(context, video, cookies = null, direct = direct)
        info.loudnessDb?.let { loudness.reported(id, it) }
        // Held back for the ads before the video: asking sooner gets a refusal.
        val wait = info.availableAt - System.currentTimeMillis()
        if (wait > 0) delay(wait.coerceAtMost(30_000))
        val url = info.audioUrl ?: throw IOException("no separate sound")
        return Link(url, info.headers, info.expiresAt).also { links[id] = it }
    }
}
