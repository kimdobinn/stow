package dev.stow.android

import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController

/**
 * The tab bar's navigation, as in the YouTube app: each tab keeps its own stack of pushed screens;
 * tapping another tab shows its stack as it was left; tapping the tab you're in goes back to its
 * root, and at its root takes the list to the top (see `TabTaps`); back pops the stack, and from
 * another tab's root goes to Home.
 */
object Nav {
    /** The tab bar's routes. */
    val TABS = setOf("home", "subscriptions", "downloads", "you")

    /** The tab a back stack belongs to: its last tab root (Home when only Home's screens are there). */
    fun owningTab(routes: List<String?>): String = routes.lastOrNull { it in TABS } ?: "home"

    /** `tab`'s first screen is the one showing, with nothing pushed over it. */
    fun atRoot(routes: List<String?>, tab: String): Boolean = routes.lastOrNull() == tab

    /** A route with its arguments filled in ("channel/{id}" becomes "channel/UC1"), to compare screens. */
    fun concrete(pattern: String?, argument: (String) -> String?): String? =
        pattern?.let { Regex("""\{([^}]+)\}""").replace(it) { m -> argument(m.groupValues[1]) ?: m.value } }
}

private fun NavBackStackEntry.concreteRoute(): String? = Nav.concrete(destination.route) { arguments?.getString(it) }

/** No screen is sliding in or out: a second tap during a slide would push or pop twice. */
private fun NavHostController.settled(): Boolean = currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED

/** The tab whose stack is showing. */
fun NavHostController.owningTab(): String = Nav.owningTab(currentBackStack.value.map { it.destination.route })

/** `tab`'s first screen is the one showing. */
fun NavHostController.showsRootOf(tab: String): Boolean = Nav.atRoot(currentBackStack.value.map { it.destination.route }, tab)

/** Opens a screen from a tap: once (a double tap doesn't stack two), and not again over itself. */
fun NavHostController.push(route: String) {
    if (!settled() || currentBackStackEntry?.concreteRoute() == route) return
    navigate(route)
}

/** A back arrow's tap: pops one screen, once, and never the last. */
fun NavHostController.back() {
    if (!settled() || previousBackStackEntry == null) return
    popBackStack()
}

/**
 * Shows a tab. The tab you're in goes back to its root; another comes back as you left it, unless
 * `toRoot` (You › Your downloads: the list itself, not what was last open over it). Returns the
 * entry it shows when it switched, so the switch can be instant instead of sliding like a push.
 */
fun NavHostController.selectTab(route: String, toRoot: Boolean = false): NavBackStackEntry? {
    if (route == owningTab()) {
        popBackStack(route, inclusive = false)
        return null
    }
    if (toRoot) clearBackStack(route)
    navigate(route) {
        popUpTo("home") { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    return currentBackStackEntry
}
