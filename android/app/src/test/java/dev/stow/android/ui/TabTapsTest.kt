package dev.stow.android.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

/** The tab you're on, tapped again: up first, a refresh once the list is at the top. */
class TabTapsTest {
    @Test fun aTapAwayFromTheTopGoesUp() {
        assertEquals(TabTaps.Action.TO_TOP, TabTaps.action(atTop = false, refreshes = true, refreshing = false))
        assertEquals(TabTaps.Action.TO_TOP, TabTaps.action(atTop = false, refreshes = false, refreshing = false))
        // Also while a refresh runs: the fresh videos land at the top.
        assertEquals(TabTaps.Action.TO_TOP, TabTaps.action(atTop = false, refreshes = true, refreshing = true))
    }

    @Test fun aTapAtTheTopRefreshes() {
        assertEquals(TabTaps.Action.REFRESH, TabTaps.action(atTop = true, refreshes = true, refreshing = false))
    }

    @Test fun aTapAtTheTopDoesNothingWithoutARefreshOrDuringOne() {
        assertEquals(TabTaps.Action.NOTHING, TabTaps.action(atTop = true, refreshes = false, refreshing = false))
        assertEquals(TabTaps.Action.NOTHING, TabTaps.action(atTop = true, refreshes = true, refreshing = true))
    }

    @Test fun aScreenHearsOnlyItsOwnTabAndOnlyWhileItListens() = runBlocking {
        val taps = TabTaps()
        // Nobody listening: not kept for whoever comes next.
        taps.tap("home")
        val heard = ArrayList<String>()
        val listening = launch(Dispatchers.Unconfined) { taps.of("home").toList(heard) }
        taps.tap("subscriptions")
        taps.tap("home")
        taps.tap("home")
        yield()
        listening.cancel()
        taps.tap("home")
        assertEquals(listOf("home", "home"), heard)
    }
}
