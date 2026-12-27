package dev.stow.music.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LibraryTest {
    private fun song(id: String, artist: String = "Artist $id", minutes: Double = 3.0) = Song(id, "Title $id", artist, (minutes * 60_000).toLong())
    private val day = 86_400_000L

    @Test fun theFileKeepsEverything() {
        var state = LibraryEdits.like(LibraryState(), song("a"), true)
        state = LibraryEdits.played(state, song("b"), 5)
        state = LibraryEdits.import(state, "Imported", "PL1", listOf(song("c"), song("a")), 7) { "list" }
        state = state.copy(downloads = mapOf("c" to Download(DownloadState.DONE, 100, 8), "a" to Download(DownloadState.FAILED, error = "no")),
                           queue = SavedQueue(listOf("a", "b"), listOf("b", "a"), 1, 900, true, "Imported", "list/list"))
        assertEquals(state, LibraryJson.decode(LibraryJson.encode(state)))
    }

    @Test fun anArtistsSongsKeptHereAreFoundOnce() {
        val songs = listOf(song("a", "Ann"), song("b", "Ben"), song("c", "Ann"), song("d", "Ann"))
        val state = LibraryState(songs.associateBy { it.id }, liked = listOf("a", "b"), lists = listOf(SongList("l", "L", listOf("a", "c"), 0)), recent = listOf("d"))
        assertEquals(listOf("a", "c"), state.kept { it == "Ann" }.map { it.id })
    }

    @Test fun aFileWithFieldsMissingStillReads() {
        val state = LibraryJson.decode("""{"songs":[{"id":"a","title":"T"}],"liked":["a","gone"],"queue":{"ids":["gone"]}}""")
        assertEquals(listOf("a"), state.liked)
        assertEquals(null, state.queue)
    }

    @Test fun likingAgainTakesItBackAndTheNewestIsFirst() {
        var state = LibraryEdits.like(LibraryState(), song("a"), true)
        state = LibraryEdits.like(state, song("b"), true)
        assertEquals(listOf("b", "a"), state.liked)
        assertEquals(listOf("a"), LibraryEdits.like(state, song("b"), false).liked)
    }

    @Test fun importingAgainBringsNewSongsAndKeepsYours() {
        var state = LibraryEdits.import(LibraryState(), "Mine", "PL1", listOf(song("a"), song("b")), 1) { "x" }
        state = state.copy(songs = state.songs + ("own" to song("own")), lists = state.lists.map { it.copy(name = "Renamed", songIds = it.songIds + "own") })
        state = LibraryEdits.import(state, "Mine", "PL1", listOf(song("c"), song("a")), 2) { "y" }
        assertEquals(1, state.lists.size)
        assertEquals("Renamed", state.lists[0].name)
        assertEquals(listOf("c", "a", "b", "own"), state.lists[0].songIds)
    }

    @Test fun songsNothingMentionsAreForgotten() {
        val state = LibraryState(songs = listOf("a", "b", "c").associateWith(::song), liked = listOf("a"), queue = SavedQueue(listOf("b"), emptyList(), 0, 0, false, ""))
        assertEquals(setOf("a", "b"), LibraryEdits.forget(state).songs.keys)
    }

    @Test fun seedsFollowWhatYouPlayAndDifferInArtist() {
        val songs = (1..10).map { song("s$it", artist = if (it <= 3) "Same" else "A$it") }
        val now = 100 * day
        val state = LibraryState(songs = songs.associateBy { it.id },
            stats = songs.associate { it.id to PlayStat(plays = 3, lastPlayed = now - day) } + ("s10" to PlayStat(skips = 5)))
        val seeds = QuickPicks.seeds(state, now, Random(1))
        assertEquals(5, seeds.size)
        assertEquals(seeds.size, seeds.map { it.artist }.toSet().size)
        assertFalse(seeds.any { it.id == "s10" })
        assertTrue(QuickPicks.seeds(LibraryState(), now, Random(1)).isEmpty())
    }

    @Test fun picksTakeTurnsWithoutRepeatsLongVideosOrSkippedSongs() {
        val one = (1..30).map { song("x$it", artist = "X${it / 3}") }
        val two = (1..30).map { song("y$it", artist = "Y$it") } + song("long", minutes = 60.0)
        val state = LibraryState(stats = mapOf("y1" to PlayStat(plays = 0, skips = 3)))
        val picks = QuickPicks.mix(state, listOf(one, two), 0, Random(3))
        assertEquals(QuickPicks.COUNT, picks.size)
        assertEquals(picks.size, picks.map { it.id }.toSet().size)
        assertFalse(picks.any { it.id == "long" || it.id == "y1" })
        assertTrue(picks.groupBy { it.artist }.values.all { it.size <= 2 })
        assertTrue(picks.take(8).count { it.id.startsWith("x") } in 3..5)
    }

    @Test fun mixesThatRunOutEndThePicks() = assertEquals(2, QuickPicks.mix(LibraryState(), listOf(listOf(song("a"), song("b"))), 0, Random(1)).size)
}
