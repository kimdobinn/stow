package dev.stow.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import java.io.File

/** Home's "Continue watching" shelf: videos you stopped partway through, as on YouTube. */
object ContinueWatching {
    /** At most this many on the shelf. */
    const val LIMIT = 10
    /** Less than this is a peek, not a start. */
    const val MIN_FRACTION = 0.03
    /** From here on it counts as finished (the end screen, credits), as [SavedPosition] resumes it. */
    const val MAX_FRACTION = 0.95

    /** Where you are in a video and when that was. */
    data class Place(val positionMs: Long, val durationMs: Long, val at: Long)

    /**
     * Partway through (between 3 % and 95 %), not marked watched, not live: the most recently
     * played first, at most [LIMIT].
     */
    fun shelf(items: Collection<VideoItem>, limit: Int = LIMIT): List<VideoItem> =
        items.mapNotNull { item ->
            if (item.watched || item.video.liveStatus == "is_live") return@mapNotNull null
            val place = place(item) ?: return@mapNotNull null
            if (!isPartway(place.positionMs, place.durationMs)) null else item to place.at
        }.sortedByDescending { it.second }.take(limit).map { it.first }

    /** The download's own place, else the streamed one; null when there's none or the length isn't known. */
    fun place(item: VideoItem): Place? {
        val local = item.local
        if (local != null) {
            val duration = local.durationMs.takeIf { it > 0 } ?: item.durationMs
            if (local.positionMs <= 0 || duration <= 0) return null
            return Place(local.positionMs, duration, local.updatedAt)
        }
        val saved = item.saved ?: return null
        val duration = saved.durationMs.takeIf { it > 0 } ?: item.durationMs
        if (saved.positionMs <= 0 || duration <= 0) return null
        return Place(saved.positionMs, duration, saved.updatedAt)
    }

    fun isPartway(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        val fraction = positionMs.toDouble() / durationMs
        return fraction >= MIN_FRACTION && fraction < MAX_FRACTION
    }
}

/**
 * The videos of streamed positions (search results and channel pages are only kept while the app
 * runs), so they're still on the Continue watching shelf after a relaunch. Only the [LIMIT] most
 * recent are kept.
 */
class WatchingVideos(private val file: File) {
    private val _videos = MutableStateFlow(load())
    val videos: StateFlow<Map<String, Video>> = _videos.asStateFlow()

    fun remember(video: Video) {
        if (_videos.value[video.id] == video && _videos.value.keys.lastOrNull() == video.id) return
        _videos.update { current ->
            LinkedHashMap(current).apply {
                remove(video.id)
                put(video.id, video)
                while (size > LIMIT) remove(keys.first())
            }
        }
        write()
    }

    fun forget(id: String) {
        if (id !in _videos.value) return
        _videos.update { it - id }
        write()
    }

    @Synchronized
    private fun write() {
        // A list, oldest first: the order says which go first.
        val json = JSONArray()
        for (video in _videos.value.values) json.put(VideoJson.encode(video))
        runCatching {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(json.toString())
            temp.renameTo(file)
        }
    }

    private fun load(): Map<String, Video> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val json = JSONArray(file.readText())
            val result = LinkedHashMap<String, Video>()
            for (i in 0 until json.length()) json.optJSONObject(i)?.let(VideoJson::decode)?.let { result[it.id] = it }
            result
        }.getOrDefault(emptyMap())
    }

    companion object {
        const val LIMIT = 30
    }
}
