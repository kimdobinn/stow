package dev.stow.music.library

import android.util.Log
import dev.stow.music.youtube.Artists
import dev.stow.music.youtube.Official
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/** Home: quick picks, songs of your favorite artists, a row for each of a few songs you play, and YouTube Music's charts (public playlists). */
class HomeFeed(private val file: File, private val library: Library, private val youTube: YouTubeMusic, private val artists: Artists,
               private val officialOnly: () -> Boolean, private val scope: CoroutineScope) {
    data class Row(val seed: Song, val songs: List<Song>)
    /** Songs of a favorite artist, in the order they're shown; gathered a few albums at a time. */
    data class Theirs(val artist: FavoriteArtist, val songs: List<Song>, val at: Long)
    data class Content(val picks: List<Song> = emptyList(), val rows: List<Row> = emptyList(), val chart: List<Song> = emptyList(),
                       val at: Long = 0, /** The picks are from what's played here, not the chart. */ val personal: Boolean = false,
                       val favorites: List<Theirs> = emptyList())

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

    /** A new favorite's songs are on Home at once, without asking for anything. */
    fun follow(artist: FavoriteArtist, songs: List<Song>) {
        library.addArtist(artist)
        val official = songs.filter { it.official != false && it.durationMs in QuickPicks.LENGTH_MS }
        change { content ->
            val random = Random(System.currentTimeMillis())
            content.copy(favorites = listOf(Theirs(artist, official.shuffled(random), System.currentTimeMillis())) + content.favorites.filterNot { it.artist.same(artist) },
                picks = if (content.picks.isEmpty()) content.picks else QuickPicks.favor(library.now, content.picks, listOf(official), random, content.picks.size))
        }
    }

    fun unfollow(artist: FavoriteArtist) {
        library.removeArtist(artist)
        change { content -> content.copy(favorites = content.favorites.filterNot { it.artist.same(artist) }) }
    }

    private fun change(edit: (Content) -> Content) {
        val content = _content.updateAndGet(edit)
        scope.launch { save(content) }
    }

    @Synchronized private fun save(content: Content) { if (content == _content.value) runCatching { file.writeText(encode(content)) } }

    /** More songs of the favorites asked about longest ago, two at a time; the others' as they are. */
    private suspend fun gather(state: LibraryState, now: Long, permits: Semaphore): List<Theirs> = coroutineScope {
        val had = state.artists.map { artist -> _content.value.favorites.firstOrNull { it.artist.same(artist) }?.copy(artist = artist) ?: Theirs(artist, emptyList(), 0) }
        val due = had.filter { it.at < now - GATHER_MS }.sortedBy { it.at }.take(2)
        had.map { theirs ->
            async {
                val more = if (theirs in due) attempt { permits.withPermit { artists.songsOf(theirs.artist) } } else null
                if (more == null) theirs else Theirs(theirs.artist, (more.filter { it.durationMs in QuickPicks.LENGTH_MS } + theirs.songs).distinctBy { it.id }.take(80), now)
            }
        }.awaitAll()
    }

    suspend fun refresh() {
        if (!lock.tryLock()) return
        _refreshing.value = true
        try {
            val now = System.currentTimeMillis()
            val random = Random(now)
            val state = library.now
            val two = Semaphore(2)
            coroutineScope {
                val favorites = gather(state, now, two)
                // Up to two of the mixes are for songs of favorites, played yet or not.
                val theirs = favorites.filter { it.songs.isNotEmpty() }.shuffled(random).take(2).map { it.songs.random(random) }
                val seeds = theirs + QuickPicks.seeds(state, now, random, QuickPicks.SEEDS - theirs.size).filter { seed -> theirs.none { it.id == seed.id } }
                val chart = async { attempt { two.withPermit { youTube.list(CHART_KOREA).songs } } }
                val mixes = seeds.map { seed -> async { seed to attempt { two.withPermit { youTube.radio(seed.id) } }.orEmpty().let { if (officialOnly()) Official.only(it, seed) else it }.filter { it.durationMs in QuickPicks.LENGTH_MS } } }
                    .awaitAll().filter { it.second.size > 3 }
                val top = chart.await() ?: _content.value.chart
                val picks = QuickPicks.mix(state, mixes.map { it.second }, now, random)
                    .ifEmpty { QuickPicks.mix(state, listOf(top), now, random) }
                    .let { QuickPicks.favor(state, it, favorites.map { one -> one.songs }, random) }
                if (picks.isEmpty()) { _error.value = failure; return@coroutineScope }
                _error.value = null
                val rows = mixes.take(3).map { (seed, songs) -> Row(seed, songs.filter { it.id != seed.id }.take(20)) }
                val shown = favorites.shuffled(random).map { it.copy(songs = it.songs.shuffled(random)) }
                change { was ->
                    // Followed or let go meanwhile.
                    val new = was.favorites.filter { one -> favorites.none { it.artist.same(one.artist) } }
                    Content(picks, rows, top, now, personal = mixes.isNotEmpty(), favorites = (new + shown).filter { one -> library.now.artists.any(one.artist::same) })
                }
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
        .put("favorites", JSONArray().also { a -> c.favorites.forEach { a.put(JSONObject().put("artist", LibraryJson.artist(it.artist)).put("songs", LibraryJson.songs(it.songs)).put("at", it.at)) } })
        .put("rows", JSONArray().also { a -> c.rows.forEach { a.put(JSONObject().put("seed", LibraryJson.song(it.seed)).put("songs", LibraryJson.songs(it.songs))) } }).toString()

    private fun load(): Content = runCatching {
        val o = JSONObject(file.readText())
        val rows = o.optJSONArray("rows") ?: JSONArray()
        Content(LibraryJson.songs(o.optJSONArray("picks")),
                (0 until rows.length()).mapNotNull { i -> rows.getJSONObject(i).let { r -> LibraryJson.song(r.getJSONObject("seed"))?.let { Row(it, LibraryJson.songs(r.optJSONArray("songs"))) } } },
                LibraryJson.songs(o.optJSONArray("chart")), o.optLong("at"), o.optBoolean("personal"),
                (o.optJSONArray("favorites") ?: JSONArray()).let { all -> (0 until all.length()).mapNotNull { i -> all.getJSONObject(i).let { f -> LibraryJson.artist(f.getJSONObject("artist"))?.let { Theirs(it, LibraryJson.songs(f.optJSONArray("songs")), f.optLong("at")) } } } })
    }.getOrDefault(Content())

    companion object {
        private const val FRESH_MS = 4 * 60 * 60 * 1000L
        /** How long a favorite's songs do before some more are asked for. */
        private const val GATHER_MS = 20 * 60 * 60 * 1000L
        /** "한국 인기곡 Top100" and "글로벌 인기곡 Top100", by YouTube Music Global Charts; updated weekly. */
        const val CHART_KOREA = "PL4fGSI1pDJn6jXS_Tv_N9B8Z0HTRVJE0m"
        const val CHART_GLOBAL = "PL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i"
    }
}
