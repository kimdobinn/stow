package dev.stow.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The play order: your queue comes first after the video playing, and streams join it once looked up. */
class PlayQueueTest {
    private val list = PlayQueue(listOf("a", "b", "c", "d"))

    @Test fun playNextGoesStraightAfterThePlayingVideo() {
        val q = list.playNext("a", "x")
        assertEquals(listOf("a", "x", "b", "c", "d"), q.ids)
        assertEquals(setOf("x"), q.queued)
        // The newest "Play next" goes first, like YouTube's.
        assertEquals(listOf("a", "y", "x", "b", "c", "d"), q.playNext("a", "y").ids)
    }

    @Test fun playNextMovesAVideoAlreadyInTheList() {
        assertEquals(listOf("a", "d", "b", "c"), list.playNext("a", "d").ids)
        // The one playing stays where it is.
        assertEquals(list, list.playNext("a", "a"))
    }

    @Test fun addToQueueGoesAfterYourQueueBeforeTheRestOfTheList() {
        val q = list.addToQueue("a", "x").addToQueue("a", "y")
        assertEquals(listOf("a", "x", "y", "b", "c", "d"), q.ids)
        assertEquals(listOf("x", "y"), q.queuedAfter("a"))
        // Queued twice: it stays where it was.
        assertEquals(q, q.addToQueue("a", "x"))
    }

    @Test fun addingWithNothingInTheListStartsTheList() {
        val q = PlayQueue().addToQueue(null, "x")
        assertEquals(listOf("x"), q.ids)
    }

    @Test fun removingTakesItOutOfTheQueue() {
        val q = list.addToQueue("a", "x").remove("x")
        assertEquals(list.ids, q.ids)
        assertTrue(q.queued.isEmpty())
    }

    @Test fun aNewListKeepsWhatYouQueuedAfterTheNewVideo() {
        val q = list.addToQueue("a", "x").addToQueue("a", "y")
        val started = q.startWith("a", listOf("m", "n", "o"), "n")
        assertEquals(listOf("m", "n", "x", "y", "o"), started.ids)
        assertEquals(setOf("x", "y"), started.queued)
        // Starting one you'd queued: the rest of the queue follows it.
        assertEquals(listOf("x", "y"), q.startWith("a", listOf("x"), "x").ids)
    }

    @Test fun theSameListIsAJump() {
        val q = list.addToQueue("a", "x")
        assertEquals(q, q.startWith("a", q.ids, "c"))
    }

    @Test fun aNewListWithoutTheVideoStartsWithIt() {
        assertEquals(listOf("s", "a", "b"), PlayQueue().startWith(null, listOf("a", "b"), "s").ids)
    }

    @Test fun thePlayerGetsTheReadyVideosAroundTheOnePlaying() {
        val ids = listOf("d1", "s1", "d2", "d3", "s2", "d4")
        val ready = setOf("d1", "d2", "d3", "d4")
        // s2 isn't looked up yet: the player's list stops before it (and after s1, before).
        assertEquals(2..3, PlayQueue.readyRun(ids, 2) { it in ready })
        // Once it's looked up, it joins.
        assertEquals(2..5, PlayQueue.readyRun(ids, 2) { it in ready + "s2" })
        // Downloads only: all of them, as before.
        assertEquals(0..2, PlayQueue.readyRun(listOf("a", "b", "c"), 1) { true })
        assertTrue(PlayQueue.readyRun(ids, 9) { true }.isEmpty())
    }

    @Test fun theNextStreamedVideoIsLookedUpAhead() {
        val ids = listOf("now", "d1", "s1", "s2")
        val downloaded = { id: String -> id.startsWith("d") }
        assertEquals("s1", PlayQueue.nextToLookUp(ids, 0, downloaded) { false })
        // Already looked up: nothing to do.
        assertNull(PlayQueue.nextToLookUp(ids, 0, downloaded) { it == "s1" })
        // Too far off (its links could run out before it comes up).
        assertNull(PlayQueue.nextToLookUp(listOf("now", "d1", "d2", "d3", "s1"), 0, downloaded) { false })
        assertNull(PlayQueue.nextToLookUp(listOf("now"), 0, downloaded) { false })
    }

    @Test fun thePlayersListChangesOnlyWhereItDiffers() {
        assertEquals(1 to listOf("c"), PlayQueue.edit(listOf("b"), listOf("b", "c")))
        assertEquals(0 to listOf("x", "b"), PlayQueue.edit(listOf("b", "c"), listOf("x", "b")))
        assertEquals(2 to emptyList<String>(), PlayQueue.edit(listOf("b", "c", "d"), listOf("b", "c")))
    }
}
