package dev.stow.music.lyrics

import dev.stow.android.standalone.WebResponse
import dev.stow.music.library.Song
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class LyricsTest {
    @get:Rule val folder = TemporaryFolder()
    private val song = Song("a", "Paper Moon(종이달)", "The Ann(앤)", 200_000)
    private fun record(seconds: Double, synced: String? = null, plain: String? = null, title: String = "Paper Moon", artist: String = "The Ann") = JSONObject()
        .put("trackName", title).put("artistName", artist).put("duration", seconds).put("syncedLyrics", synced ?: JSONObject.NULL).put("plainLyrics", plain ?: JSONObject.NULL)
    private fun lyrics(shift: Long? = null) = Lyrics(Lyrics.timed("[00:10.00] one\n[00:20.50] two\n[00:30] three"), fits = true, shiftMs = shift)

    @Test fun timesAreRead() {
        val lines = Lyrics.timed("[ti:Paper Moon]\n[00:01.5] <00:01.50> one\n[01:02.03][00:05.123] again\n[00:03.00]\n[00:04.00] \nno time")
        assertEquals(listOf(LyricLine(1_500, "one"), LyricLine(3_000, ""), LyricLine(5_123, "again"), LyricLine(62_030, "again")), lines)
    }

    @Test fun theLineBeingSung() {
        assertEquals(listOf(-1, 0, 1, 2), listOf(9_999L, 10_000L, 29_999L, 99_000L).map(lyrics()::at))
        // A video with an intro of 5 s: the words come 5 s later, and a tap goes there.
        val later = lyrics(-5_000)
        assertEquals(-1, later.at(14_999))
        assertEquals(0, later.at(15_000))
        assertEquals(15_000L, later.position(0))
    }

    @Test fun theRecordingOfTheSameLengthIsChosen() {
        val records = JSONArray(listOf(record(260.0, "[00:01.00] live"), record(201.0, "[00:02.00] studio"), record(200.0, "[00:03.00] other", artist = "Ben"), record(200.0)))
        val found = LyricsFinder.choose(records, song, 200_000)!!
        assertEquals("studio", found.lines.single().text)
        assertTrue(found.follows)
        val longer = LyricsFinder.choose(records, song, 230_000)!!
        assertFalse(longer.follows)
        assertTrue(longer.timed && longer.copy(shiftMs = 0).follows)
        assertNull(LyricsFinder.choose(JSONArray(), song, 200_000))
        assertFalse(LyricsFinder.choose(JSONArray(listOf(record(200.0, plain = "a\nb"))), song, 200_000)!!.timed)
    }

    @Test fun aSongIsAskedForByEachOfItsNames() {
        assertEquals(listOf("Paper Moon" to "The Ann", "종이달" to "앤", "Paper Moon" to "앤", "Paper Moon" to "Ann"), LyricsFinder.queries(song))
        assertEquals(listOf("T" to "Ann"), LyricsFinder.queries(Song("b", "T", "Ann & Ben")))
    }

    @Test fun whatWasFoundIsKeptAndWhatWasntIsAskedAgainLater() = runBlocking {
        var asked = 0
        var now = 1_000_000L
        var body = "[]"
        val finder = LyricsFinder(folder.root, { now }) { asked++; WebResponse(200, body, it) }
        val plain = Song("b", "Paper Moon", "Ann", 200_000)
        assertNull(finder.find(plain)); assertNull(finder.find(plain))
        assertEquals(1, asked)
        now += 4 * 86_400_000L
        body = JSONArray(listOf(record(200.0, "[00:02.00] one"))).toString()
        val found = finder.find(plain)!!
        assertEquals(500L, finder.shift(plain, found, 500).shiftMs)
        assertEquals(found.copy(shiftMs = 500), finder.find(plain))
        assertEquals(2, asked)
    }

    @Test fun aRefusalIsntTakenForNoLyrics() {
        var status = 429
        val finder = LyricsFinder(folder.root) { WebResponse(status, "[]", it) }
        assertThrows(IOException::class.java) { runBlocking { finder.find(song) } }
        status = 200
        assertNull(runBlocking { finder.find(song) })
    }
}
