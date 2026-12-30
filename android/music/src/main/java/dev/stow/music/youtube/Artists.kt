package dev.stow.music.youtube

import dev.stow.music.library.FavoriteArtist
import dev.stow.music.library.RemoteList
import dev.stow.music.library.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import kotlin.random.Random

/**
 * A song's artist and the songs like it, for the pages the player and a song's menu lead to. What was
 * read is kept while the app runs: going back to a page doesn't ask YouTube again.
 */
class Artists(private val youTube: YouTubeMusic, private val officialOnly: () -> Boolean = { false }, private val random: Random = Random.Default) {
    data class Page(
        val name: String, val artUrl: String?,
        /** As they put them out; any of theirs when none is known to be. */
        val songs: List<Song>,
        /** Albums and singles. Empty when the artist has no channel of their own. */
        val releases: List<RemoteList>,
        /** The one of them the song that led here is on. */
        val album: RemoteList?,
        /** Others' versions of their songs, stages, lyric videos. */
        val versions: List<Song> = emptyList(),
        val channel: String? = null,
    )

    private val pages = Kept<Page>()
    private val mixes = Kept<List<Song>>()

    fun known(song: Song, channel: Channel? = null): Page? = pages[channel?.id ?: song.id]

    /** The page of `song`'s artist, or of `channel` when that's known. */
    suspend fun page(song: Song, channel: Channel? = null): Page = known(song, channel) ?: coroutineScope {
        // The channel the song is on is the artist's own, or a label's: then the search has to find them.
        val about = if (channel == null) youTube.about(song.id) else null
        val own = channel ?: about?.owner?.takeIf { SongTitle.isTopic(it.name) || credits(SongTitle.artistOf(it.name), song.artist) }
        // "NewJeans (뉴진스)" finds less than "NewJeans".
        val name = own?.let { SongTitle.artistOf(it.name) } ?: song.artist.replace(BRACKETS, " ").trim().ifEmpty { song.artist }
        val found = async { youTube.search(name, YouTubeMusic.Kind.SONGS) }
        val early = own?.let { async { releases(it.id) } }
        val search = found.await()
        fun MusicPage.artist() = artists.firstOrNull { credits(SongTitle.artistOf(it.name), name) }
        // Among the songs their channel comes up only sometimes.
        val theirs = own ?: search.artist() ?: youTube.search(name, YouTubeMusic.Kind.CHANNELS).artist()
        val releases = if (early != null) early.await() else theirs?.let { releases(it.id) }
        val credited = search.songs.filter { credits(it.artist, name) || credits(it.artist, song.artist) }
        // A search for a name finds teasers and shows more than songs: some of their albums' make up for it.
        val official = credited.filter { it.official == true }.let { if (it.size < ENOUGH && !releases.isNullOrEmpty()) unlike(it + albumSongs(releases, name)) else it }
        val page = Page(name, theirs?.artUrl, official.ifEmpty { credited }.ifEmpty { search.songs }, releases.orEmpty(),
            releases.orEmpty().firstOrNull { it.title.trim().equals(about?.album?.trim(), ignoreCase = true) },
            if (official.isEmpty()) emptyList() else credited.filter { it.official != true }, theirs?.id)
        // Without its albums because they couldn't be read: asked for again next time.
        if (theirs == null || releases != null) pages[channel?.id ?: song.id] = page
        page
    }

    /** Official songs of a favorite artist, others each time: two of their albums'. Throws when they couldn't be read. */
    suspend fun songsOf(artist: FavoriteArtist): List<Song> {
        val releases = artist.channel?.let { youTube.releases(it) }
        if (!releases.isNullOrEmpty()) return unlike(albumSongs(releases, artist.name)).ifEmpty { throw IOException("none of ${artist.name}'s albums could be read") }
        return youTube.search(artist.name, YouTubeMusic.Kind.SONGS).songs.filter { it.official != false && credits(it.artist, artist.name) }
    }

    private suspend fun albumSongs(releases: List<RemoteList>, name: String): List<Song> = coroutineScope {
        // A compilation with one song of theirs is under someone else's name.
        val theirs = releases.filter { credits(it.byline.substringBeforeLast(" · "), name) }.ifEmpty { releases }
        // The first is what YouTube puts forward, the newest as a rule.
        (theirs.take(1) + theirs.drop(1).shuffled(random).take(1)).map { album ->
            async { try { youTube.list(album.id).songs } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() } }
        }.awaitAll().flatten().filterNot { Official.isInstrumental(it.title) }
    }

    /** Each song once: its video and its album's sound are one. */
    private fun unlike(songs: List<Song>) = songs.distinctBy { song -> song.title.replace(BRACKETS, " ").ifBlank { song.title }.lowercase().filter { it.isLetterOrDigit() } }

    /** Songs like `song`, without itself. */
    suspend fun like(song: Song): List<Song> = (mixes[song.id] ?: youTube.radio(song.id).filter { it.id != song.id }.also { if (it.isNotEmpty()) mixes[song.id] = it })
        .let { if (officialOnly()) Official.only(it, song) else it }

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
        /** Songs on a page before its albums are asked too. */
        private const val ENOUGH = 8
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
