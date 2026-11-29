package dev.stow.android.player

import android.content.Context
import android.util.Log
import dev.stow.android.data.Repository
import dev.stow.android.data.VideoItem
import dev.stow.android.sync.VideoDetails
import dev.stow.android.sync.YtDlp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * The watch page's details (description, counts, chapters, storyboards; see [VideoDetails]):
 * a streamed video's come with its lookup, a download's take one lookup of their own when its
 * watch page opens. Each is kept on the phone too, so a download's chapters are there offline
 * the next time. Never in playback's way: the page shows what it has meanwhile. Main thread only.
 */
class VideoDetailsStore(
    private val context: Context,
    private val repository: Repository,
    private val scope: CoroutineScope,
    private val lookups: StreamLookups,
) {
    /** The latest few, most recently used last. */
    private val memory = object : LinkedHashMap<String, VideoDetails>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VideoDetails>?) = size > MAX_IN_MEMORY
    }
    private val running = HashMap<String, Deferred<VideoDetails?>>()
    private val dir get() = File(context.cacheDir, "video-details")

    fun cached(id: String): VideoDetails? = memory[id]

    /** Details that came with something else (a stream lookup): kept, and written down for next time. */
    fun put(details: VideoDetails) {
        memory[details.id] = details
        scope.launch(Dispatchers.IO) { write(details) }
    }

    /**
     * The details of `item`: kept ones, then the stream lookup's (waiting for one under way), then
     * the copy on the phone if it's recent, else a lookup of its own (the old copy when that fails).
     * Null when nothing is known.
     */
    suspend fun get(item: VideoItem): VideoDetails? {
        memory[item.id]?.let { return it }
        lookups.peek(item.id)?.details?.let { put(it); return it }
        val (saved, savedAt) = withContext(Dispatchers.IO) { read(item.id) } ?: (null to 0L)
        if (saved != null && System.currentTimeMillis() - savedAt < FRESH_MS) {
            memory[item.id] = saved
            return saved
        }
        val fetched = try {
            (running[item.id] ?: fetch(item)).await()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("StowDetails", "${item.id}: ${e.message}")
            null
        }
        return (fetched ?: saved)?.also { memory[item.id] = it }
    }

    private fun fetch(item: VideoItem): Deferred<VideoDetails?> = scope.async {
        val cookies = if (item.video.isMembersOnly) repository.cookiesFile() else null
        try {
            YtDlp.details(context, item.video, cookies)?.also { details ->
                memory[item.id] = details
                withContext(Dispatchers.IO) { write(details) }
            }
        } finally {
            cookies?.delete()
            running.remove(item.id)
        }
    }.also { running[item.id] = it }

    private fun file(id: String) = File(dir, "$id.json")

    private fun write(details: VideoDetails) {
        runCatching {
            dir.mkdirs()
            file(details.id).writeText(JSONObject().put("savedAt", System.currentTimeMillis()).put("details", details.toJson()).toString())
        }
    }

    private fun read(id: String): Pair<VideoDetails?, Long>? = runCatching {
        val f = file(id).takeIf { it.exists() } ?: return null
        val o = JSONObject(f.readText())
        VideoDetails.fromJson(o.getJSONObject("details")) to o.optLong("savedAt")
    }.getOrNull()

    companion object {
        private const val MAX_IN_MEMORY = 30
        /** Views and likes go stale; a copy older than this is looked up again (and used if that fails). */
        private const val FRESH_MS = 24 * 60 * 60 * 1000L
    }
}
