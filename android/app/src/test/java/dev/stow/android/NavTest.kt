package dev.stow.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** The tab bar's rules: which tab a stack belongs to, and how screens are told apart. */
class NavTest {
    @Test fun aStackBelongsToItsLastTab() {
        // The graph's own entry (no route) sits at the bottom.
        assertEquals("home", Nav.owningTab(listOf(null, "home")))
        assertEquals("home", Nav.owningTab(listOf(null, "home", "search", "channel/{id}")))
        assertEquals("downloads", Nav.owningTab(listOf(null, "home", "downloads")))
        assertEquals("downloads", Nav.owningTab(listOf(null, "home", "downloads", "playlist/{id}", "settings")))
        assertEquals("you", Nav.owningTab(listOf(null, "home", "you", "history")))
        assertEquals("home", Nav.owningTab(emptyList()))
    }

    @Test fun aTabIsAtItsRootWithNothingPushedOverIt() {
        assertEquals(true, Nav.atRoot(listOf(null, "home"), "home"))
        assertEquals(true, Nav.atRoot(listOf(null, "home", "you"), "you"))
        assertEquals(false, Nav.atRoot(listOf(null, "home", "search"), "home"))
        assertEquals(false, Nav.atRoot(listOf(null, "home", "you", "history"), "you"))
        // Another tab's root isn't this one's.
        assertEquals(false, Nav.atRoot(listOf(null, "home", "you"), "home"))
        assertEquals(false, Nav.atRoot(emptyList(), "home"))
    }

    @Test fun everyTabIsATab() {
        assertEquals(setOf("home", "subscriptions", "downloads", "you"), Nav.TABS)
    }

    @Test fun routesAreComparedWithTheirArguments() {
        val args = mapOf("id" to "UC1")
        assertEquals("channel/UC1", Nav.concrete("channel/{id}") { args[it] })
        assertEquals("search", Nav.concrete("search") { null })
        assertEquals(null, Nav.concrete(null) { null })
    }
}
