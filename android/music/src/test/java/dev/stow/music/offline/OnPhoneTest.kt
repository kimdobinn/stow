package dev.stow.music.offline

import dev.stow.android.i18n.Korean
import dev.stow.music.library.Download
import dev.stow.music.library.DownloadState
import dev.stow.music.library.LibraryState
import dev.stow.music.library.PlayStat
import dev.stow.music.library.Song
import dev.stow.music.library.SongList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class OnPhoneTest {
    private val songs = listOf(
        Song("a", "Banana Boat", "The Fruits"), Song("b", "apple pie", "the fruits"), Song("c", "Cherry", "Another"),
        Song("d", "Only online", "Another"), Song("e", "Étoile", ""),
    )
    private val library = LibraryState(
        songs = songs.associateBy { it.id }, liked = listOf("d", "c"), recent = listOf("d", "b", "a"),
        lists = listOf(SongList("1", "Mixed", listOf("d", "a"), 0), SongList("2", "Online only", listOf("d"), 0), SongList("3", "New", emptyList(), 0)),
        stats = mapOf("a" to PlayStat(plays = 2), "c" to PlayStat(plays = 5), "d" to PlayStat(plays = 9), "b" to PlayStat(skips = 3)),
        downloads = mapOf("a" to Download(DownloadState.DONE, at = 1), "b" to Download(DownloadState.DONE, at = 3), "c" to Download(DownloadState.DONE, at = 2),
                          "e" to Download(DownloadState.DONE, at = 4), "d" to Download(DownloadState.QUEUED, at = 5)),
    )
    private fun ids(songs: List<Song>) = songs.joinToString("") { it.id }

    @Test fun onlyWhatsDownloaded() {
        assertEquals("ebca", ids(OnPhone.songs(library)))
        assertEquals("c", ids(OnPhone.favorites(library)))
        assertEquals(listOf("Mixed", "New"), OnPhone.lists(library).map { it.name })
        assertEquals("a", ids(OnPhone.songs(library, library.lists[0].songIds)))
    }

    @Test fun listsMadeByItself() {
        assertEquals("ebca", ids(OnPhone.auto(library, AutoList.ADDED)))
        assertEquals("ba", ids(OnPhone.auto(library, AutoList.PLAYED)))
        assertEquals("ca", ids(OnPhone.auto(library, AutoList.MOST)))
    }

    @Test fun sorting() {
        val all = OnPhone.songs(library)
        fun sorted(by: SortBy, up: Boolean) = ids(OnPhone.sorted(library, all, Order(by, up), Locale.US))
        assertEquals("bace", sorted(SortBy.NAME, true))
        assertEquals("ecab", sorted(SortBy.NAME, false))
        assertEquals("ecba", sorted(SortBy.ARTIST, true))
        assertEquals("acbe", sorted(SortBy.ADDED, true))
        assertEquals("ebca", sorted(SortBy.ADDED, false))
    }

    @Test fun theOrderIsKept() {
        SortBy.entries.forEach { by -> listOf(true, false).forEach { assertEquals(Order(by, it), Order.of(Order(by, it).toString())) } }
        assertEquals(Order(), Order.of(null))
        assertEquals(Order(), Order.of("SIZE up"))
    }

    @Test fun artistsWhateverTheirCapitals() {
        val artists = OnPhone.artists(OnPhone.songs(library), Locale.US)
        assertEquals(listOf("Another", "the fruits", ""), artists.map { it.name })
        assertEquals("ba", ids(artists[1].songs))
        assertEquals("ba", ids(OnPhone.byArtist(OnPhone.songs(library), "THE FRUITS")))
        assertEquals("e", ids(OnPhone.byArtist(OnPhone.songs(library), "")))
    }

    @Test fun oneArtistWithAndWithoutTheKoreanName() {
        val both = listOf(Song("x", "One", "NewJeans (뉴진스)"), Song("y", "Two", "NewJeans"), Song("z", "Three", "(여자)아이들"))
        assertEquals(listOf("NewJeans", "(여자)아이들"), OnPhone.artists(both, Locale.US).map { it.name }.sortedBy { it != "NewJeans" })
        assertEquals("xy", ids(OnPhone.byArtist(both, "NewJeans")))
        // Found by the name only one of the songs has, with both songs.
        assertEquals(listOf("NewJeans" to "xy"), OnPhone.searchArtists(both, "뉴진스", Locale.US).map { it.name to ids(it.songs) })
    }

    @Test fun searching() {
        val all = OnPhone.songs(library)
        assertEquals("a", ids(OnPhone.search(all, "fruits  BOAT")))
        assertEquals("e", ids(OnPhone.search(all, "etoile")))
        assertEquals("", ids(OnPhone.search(all, " ")))
        assertEquals("k", ids(OnPhone.search(listOf(Song("k", "사건의 지평선", "윤하")), "지평")))
        assertTrue(OnPhone.matches("Beyoncé", "beyonce"))
    }

    @Test fun lettersAtTheSide() {
        assertEquals(listOf("A", "E", "#", "#", "ㅅ", "ㄱ", "ㅎ"), listOf("apple", "Étoile", "24K", "", "사건의 지평선", "까만 안경", "힘").map(OnPhone::letter))
        assertEquals(listOf("#" to 0, "A" to 1, "B" to 3), OnPhone.letters(listOf("1", "a", "Ab", "b")))
        assertEquals(listOf(1, 5, 9), OnPhone.thinned((1..9).toList(), 3))
        assertEquals((1..3).toList(), OnPhone.thinned((1..3).toList(), 5))
    }

    /** White on it has to be readable (4.5:1), and a colour has to stay that colour. */
    @Test fun coloursFromPictures() {
        fun luminance(c: Int): Double {
            fun part(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            return 0.2126 * part(c shr 16 and 255) + 0.7152 * part(c shr 8 and 255) + 0.0722 * part(c and 255)
        }
        listOf(0xFFFFFFFF, 0xFF000000, 0xFFFFFF00, 0xFFFF0000, 0xFF00FFFF, 0xFF808080).forEach { color ->
            val tint = Tints.of(IntArray(9) { color.toInt() })
            assertTrue("%x".format(tint), 1.05 / (luminance(tint) + 0.05) >= 4.5)
        }
        // A red cover with white all round is red.
        val red = Tints.of(IntArray(100) { if (it < 20) 0xFFD01020.toInt() else -1 })
        assertTrue((red shr 16 and 255) > (red shr 8 and 255) * 1.4)
    }

    @Test fun everyLabelHasKorean() = (SortBy.entries.map { it.label } + AutoList.entries.map { it.title } + listOf("Favorites", "Playlists", "Tracks", "Artists"))
        .forEach { assertTrue(it, it in Korean.text) }
}
