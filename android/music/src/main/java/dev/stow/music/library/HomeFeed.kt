package dev.stow.music.library

import android.util.Log
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/** Home: quick picks, a row for each of a few artists you play, and YouTube Music's charts (public playlists). */
class HomeFeed(private val file: File, private val library: Library, private val youTube: YouTubeMusic) {
    data class Row(val seed: Song, val songs: List<Song>)
    data class Content(val picks: List<Song> = emptyList(), val rows: List<Row> = emptyList(), val chart: List<Song> = emptyList(),
                       val at: Long = 0, /** The picks are from what's played here, not the chart. */ val personal: Boolean = false)

    private val _content = MutableStateFlow(load())
    val content: StateFlow<Content> = _content.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val lock = Mutex()

    /** New picks when the last are a few hours old, or were made before there was anything to go by. */
    suspend fun refreshIfDue() {
        val content = _content.value
        val stale = System.currentTimeMillis() - content.at > FRESH_MS
        val firstPersonal = !content.personal && library.now.recent.size >= 3
        if (stale || content.picks.isEmpty() || firstPersonal) refresh()
    }

    suspend fun refresh() {
        if (!lock.tryLock()) return
        _refreshing.value = true
        try {
            val now = System.currentTimeMillis()
            val random = Random(now)
            val state = library.now
            val seeds = QuickPicks.seeds(state, now, random)
            val two = Semaphore(2)
            coroutineScope {
                val chart = async { attempt { two.withPermit { youTube.list(CHART_KOREA).songs } } }
                val mixes = seeds.map { seed -> async { seed to attempt { two.withPermit { youTube.radio(seed.id) } }.orEmpty().filter { it.durationMs in QuickPicks.LENGTH_MS } } }
                    .awaitAll().filter { it.second.size > 3 }
                val top = chart.await() ?: _content.value.chart
                val picks = QuickPicks.mix(state, mixes.map { it.second }, now, random)
                    .ifEmpty { QuickPicks.mix(state, listOf(top), now, random) }
                if (picks.isEmpty()) { _error.value = failure; return@coroutineScope }
                _error.value = null
                val content = Content(picks, mixes.take(3).map { (seed, songs) -> Row(seed, songs.filter { it.id != seed.id }.take(20)) }, top, now, personal = mixes.isNotEmpty())
                _content.value = content
                runCatching { file.writeText(encode(content)) }
            }
        } finally {
            _refreshing.value = false
            lock.unlock()
        }
    }

    private var failure: String? = null
    private suspend fun <T> attempt(read: suspend () -> T): T? = try { read() } catch (e: CancellationException) { throw e } catch (e: Exception) {
        Log.w("StowMusic", "Home: ${e.message}")
        failure = e.message
        null
    }

    private fun encode(c: Content) = JSONObject().put("picks", LibraryJson.songs(c.picks)).put("chart", LibraryJson.songs(c.chart)).put("at", c.at).put("personal", c.personal)
        .put("rows", JSONArray().also { a -> c.rows.forEach { a.put(JSONObject().put("seed", LibraryJson.song(it.seed)).put("songs", LibraryJson.songs(it.songs))) } }).toString()

    private fun load(): Content = runCatching {
        val o = JSONObject(file.readText())
        val rows = o.optJSONArray("rows") ?: JSONArray()
        Content(LibraryJson.songs(o.optJSONArray("picks")),
                (0 until rows.length()).mapNotNull { i -> rows.getJSONObject(i).let { r -> LibraryJson.song(r.getJSONObject("seed"))?.let { Row(it, LibraryJson.songs(r.optJSONArray("songs"))) } } },
                LibraryJson.songs(o.optJSONArray("chart")), o.optLong("at"), o.optBoolean("personal"))
    }.getOrDefault(Content())

    companion object {
        private const val FRESH_MS = 4 * 60 * 60 * 1000L
        /** "한국 인기곡 Top100" and "글로벌 인기곡 Top100", by YouTube Music Global Charts; updated weekly. */
        const val CHART_KOREA = "PL4fGSI1pDJn6jXS_Tv_N9B8Z0HTRVJE0m"
        const val CHART_GLOBAL = "PL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i"
    }
}
