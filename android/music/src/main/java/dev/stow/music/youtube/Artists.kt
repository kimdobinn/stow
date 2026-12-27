package dev.stow.music.youtube

import dev.stow.music.library.RemoteList
import dev.stow.music.library.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * A song's artist and the songs like it, for the pages the player and a song's menu lead to. What was
 * read is kept while the app runs: going back to a page doesn't ask YouTube again.
 */
class Artists(private val youTube: YouTubeMusic) {
    data class Page(
        val name: String, val artUrl: String?, val songs: List<Song>,
        /** Albums and singles, newest first. Empty when the artist has no channel of their own. */
        val releases: List<RemoteList>,
        /** The one of them the song that led here is on. */
        val album: RemoteList?,
    )

    private val pages = Kept<Page>()
    private val mixes = Kept<List<Song>>()

    fun known(song: Song): Page? = pages[song.id]

    suspend fun page(song: Song): Page = pages[song.id] ?: coroutineScope {
        // The channel the song is on is the artist's own, or a label's: then the search has to find them.
        val about = youTube.about(song.id)
        val own = about.owner?.takeIf { it.name.endsWith(" - Topic") || credits(SongTitle.artistOf(it.name), song.artist) }
        // "NewJeans (뉴진스)" finds less than "NewJeans".
        val name = own?.let { SongTitle.artistOf(it.name) } ?: song.artist.replace(BRACKETS, " ").trim().ifEmpty { song.artist }
        val found = async { youTube.search(name, YouTubeMusic.Kind.SONGS) }
        val early = own?.let { async { releases(it.id) } }
        val search = found.await()
        fun MusicPage.artist() = artists.firstOrNull { credits(SongTitle.artistOf(it.name), name) }
        // Among the songs their channel comes up only sometimes.
        val channel = own ?: search.artist() ?: youTube.search(name, YouTubeMusic.Kind.CHANNELS).artist()
        val releases = if (early != null) early.await() else channel?.let { releases(it.id) }
        val songs = search.songs.filter { credits(it.artist, name) || credits(it.artist, song.artist) }
        val page = Page(name, channel?.artUrl, songs.ifEmpty { search.songs }, releases.orEmpty(), releases.orEmpty().firstOrNull { it.title.trim().equals(about.album?.trim(), ignoreCase = true) })
        // Without its albums because they couldn't be read: asked for again next time.
        if (channel == null || releases != null) pages[song.id] = page
        page
    }

    /** Songs like `song`, without itself. */
    suspend fun like(song: Song): List<Song> = mixes[song.id] ?: youTube.radio(song.id).filter { it.id != song.id }.also { if (it.isNotEmpty()) mixes[song.id] = it }

    /** Null when they couldn't be read; the songs are worth showing without them. */
    private suspend fun releases(channel: String): List<RemoteList>? =
        try { youTube.releases(channel) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    /** The last few, by song. */
    private class Kept<T> {
        private val map = object : LinkedHashMap<String, T>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>) = size > 20
        }
        @Synchronized operator fun get(id: String): T? = map[id]
        @Synchronized operator fun set(id: String, value: T) { map[id] = value }
    }

    companion object {
        private val BRACKETS = Regex("""\s*[(\[][^)\]]*[)\]]\s*""")
        private val WORD = Regex("""[\p{L}\p{N}]+""")

        /** One names the other, by whole words: "Dave" and "Santan Dave", "IU(아이유)" and "아이유", but not "IU" and "Sirius". */
        fun credits(a: String, b: String): Boolean {
            val (x, y) = listOf(a, b).map { text -> WORD.findAll(text.lowercase()).map { it.value }.toList() }
            if (x.isEmpty() || y.isEmpty()) return false
            // "JustinBieberVEVO" has no spaces.
            return x.joinToString("") == y.joinToString("") || x.windowed(y.size).any { it == y } || y.windowed(x.size).any { it == x }
        }
    }
}
