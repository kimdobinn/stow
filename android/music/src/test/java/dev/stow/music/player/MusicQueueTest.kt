package dev.stow.music.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MusicQueueTest {
    private val queue = MusicQueue.of(listOf("a", "b", "c", "d", "e"))

    @Test fun shufflingKeepsTheSongPlayingAndEverySong() {
        val shuffled = queue.shuffle("c", Random(4))
        assertEquals("c", shuffled.ids.first())
        assertEquals(queue.ids.toSet(), shuffled.ids.toSet())
        assertTrue(shuffled.ids != queue.ids)
        assertEquals(queue.ids, shuffled.unshuffle().ids)
        // Shuffled twice, the first order is still the one to go back to.
        assertEquals(queue.ids, shuffled.shuffle("a", Random(9)).unshuffle().ids)
    }

    @Test fun songsAddedWhileShuffledStayWhenItsTurnedOff() {
        val added = queue.shuffle("c", Random(4)).playNext("c", listOf("x")).append(listOf("y", "a"))
        assertEquals("x", added.ids[1])
        assertEquals("y", added.ids.last())
        assertEquals(listOf("a", "b", "c", "x", "d", "e", "y"), added.unshuffle().ids)
    }

    @Test fun playNextMovesASongAlreadyThere() {
        assertEquals(listOf("a", "e", "b", "c", "d"), queue.playNext("a", listOf("e", "a")).ids)
        assertEquals(listOf("x", "a"), MusicQueue.of(listOf("a")).playNext(null, listOf("x")).ids)
    }

    @Test fun movingAndRemoving() {
        assertEquals(listOf("b", "c", "a", "d", "e"), queue.move(0, 2).ids)
        assertEquals(queue, queue.move(0, 9))
        assertEquals(listOf("a", "c", "d", "e"), queue.remove("b").ids)
    }

    @Test fun onlySomeKeepTheirOrderShuffledOrNot() {
        val some = queue.shuffle("c", Random(4)).only { it in setOf("e", "a", "c") }
        assertEquals("c", some.ids.first())
        assertEquals(setOf("a", "c", "e"), some.ids.toSet())
        assertEquals(listOf("a", "c", "e"), some.unshuffle().ids)
    }

    @Test fun whatGoesAroundTheSongPlaying() = assertEquals(listOf("a", "b") to listOf("d", "e"), MusicQueue.around(queue.ids, "c"))

    @Test fun halfASongCountsAndAQuickLeaveIsASkip() {
        var now = 0L
        val tracker = PlayTracker { now }
        tracker.start("a", playing = true)
        now = 60_000; tracker.playing(false)
        now = 500_000 // Paused: doesn't count.
        assertFalse(tracker.countsNow(200_000))
        tracker.playing(true); now += 45_000
        assertTrue(tracker.countsNow(200_000))
        assertFalse(tracker.countsNow(200_000))
        assertEquals(null, tracker.leave(chosen = true))
        tracker.start("b", playing = true); now += 8_000
        assertEquals(PlayTracker.Verdict.SKIPPED, tracker.leave(chosen = true))
        assertEquals(null, tracker.leave(chosen = false))
    }
}
