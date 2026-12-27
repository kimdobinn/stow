package dev.stow.music.offline

import dev.stow.music.library.DownloadState
import dev.stow.music.library.LibraryState
import dev.stow.music.library.Song
import dev.stow.music.library.SongList
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

enum class SortBy(val label: String) { NAME("Name"), ARTIST("Artist"), ADDED("Date added") }

data class Order(val by: SortBy = SortBy.NAME, val up: Boolean = true) {
    override fun toString() = "$by ${if (up) "up" else "down"}"
    companion object {
        fun of(text: String?): Order = text?.split(' ')?.let { (by, way) -> SortBy.entries.firstOrNull { it.name == by }?.let { Order(it, way == "up") } } ?: Order()
    }
}

/** The lists the offline mode makes by itself. */
enum class AutoList(val title: String) { ADDED("Recently added"), PLAYED("Recently played"), MOST("Most played") }

class ArtistSongs(val name: String, val songs: List<Song>)

/** What the offline mode shows: the downloaded songs, and nothing that would need a connection. */
object OnPhone {
    private const val AUTO = 100

    fun songs(library: LibraryState): List<Song> = library.songs(library.downloaded)
    fun songs(library: LibraryState, ids: List<String>): List<Song> = library.songs(ids.filter(library::isDownloaded))
    fun favorites(library: LibraryState): List<Song> = songs(library, library.liked)

    /** Your playlists with something in them here. One with no songs at all is new, and shown too. */
    fun lists(library: LibraryState): List<SongList> = library.lists.filter { list -> list.songIds.isEmpty() || list.songIds.any(library::isDownloaded) }

    fun auto(library: LibraryState, list: AutoList): List<Song> = when (list) {
        AutoList.ADDED -> songs(library)
        AutoList.PLAYED -> songs(library, library.recent)
        AutoList.MOST -> songs(library).filter { (library.stats[it.id]?.plays ?: 0) > 0 }.sortedByDescending { library.stats.getValue(it.id).plays }
    }.take(AUTO)

    fun sorted(library: LibraryState, songs: List<Song>, order: Order, locale: Locale): List<Song> {
        val names = Collator.getInstance(locale)
        val byName = compareBy(names) { song: Song -> song.title }
        val compare = when (order.by) {
            SortBy.NAME -> byName.thenBy(names) { it.artist }
            SortBy.ARTIST -> compareBy(names) { song: Song -> song.artist }.then(byName)
            SortBy.ADDED -> compareBy { song: Song -> library.downloads[song.id]?.takeIf { it.state == DownloadState.DONE }?.at ?: 0 }
        }
        return songs.sortedWith(if (order.up) compare else compare.reversed())
    }

    private val BRACKETS = Regex("\\s*[(\\[（][^)\\]）]*[)\\]）]\\s*")
    /** "NewJeans" and "newjeans (뉴진스)" are one artist. */
    private fun who(artist: String) = artist.replace(BRACKETS, " ").ifBlank { artist }.trim().lowercase(Locale.ROOT)

    /** By artist, under the shortest name the songs have for it. */
    fun artists(songs: List<Song>, locale: Locale): List<ArtistSongs> {
        val names = Collator.getInstance(locale)
        return songs.groupBy { who(it.artist) }.values
            .map { theirs -> ArtistSongs(theirs.minBy { it.artist.trim().length }.artist.trim(), theirs.sortedWith(compareBy(names) { it.title })) }
            // Songs with no artist last.
            .sortedWith(compareBy<ArtistSongs> { it.name.isEmpty() }.thenBy(names) { it.name })
    }

    fun byArtist(songs: List<Song>, name: String): List<Song> = who(name).let { key -> songs.filter { who(it.artist) == key } }

    /** Every word somewhere in the title or the artist. */
    fun search(songs: List<Song>, text: String): List<Song> {
        val words = bare(text).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return songs.filter { song -> bare("${song.title} ${song.artist}").let { all -> words.all(all::contains) } }
    }

    fun matches(name: String, text: String): Boolean = text.isNotBlank() && bare(name).contains(bare(text).trim())

    /** Artists by any of their names, each with all their songs. */
    fun searchArtists(songs: List<Song>, text: String, locale: Locale): List<ArtistSongs> = artists(songs, locale).filter { artist -> artist.songs.any { matches(it.artist, text) } }

    private val MARKS = Regex("\\p{Mn}+")
    /** Small letters without accents ("Beyoncé" is found by "beyonce"). */
    private fun bare(text: String) = Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, ""), Normalizer.Form.NFC).lowercase(Locale.ROOT)

    private const val INITIALS = "ㄱㄱㄴㄷㄷㄹㅁㅂㅂㅅㅅㅇㅈㅈㅊㅋㅌㅍㅎ"

    /** The letter a name is under in the strip beside a list: A to Z, ㄱ to ㅎ, or #. */
    fun letter(name: String): String {
        val first = name.trim().firstOrNull() ?: return "#"
        if (first in '가'..'힣') return INITIALS[(first - '가') / (21 * 28)].toString()
        val plain = bare(first.toString()).uppercase(Locale.ROOT).firstOrNull() ?: return "#"
        return if (plain in 'A'..'Z') plain.toString() else "#"
    }

    /** Each letter once, with the row it starts at. */
    fun letters(names: List<String>): List<Pair<String, Int>> = names.mapIndexed { i, name -> letter(name) to i }.distinctBy { it.first }

    /** As many of them as there's room for, evenly, the first and last among them. */
    fun <T> thinned(all: List<T>, room: Int): List<T> = when {
        all.size <= room -> all
        room < 2 -> emptyList()
        else -> (0 until room).map { all[it * (all.size - 1) / (room - 1)] }
    }
}
