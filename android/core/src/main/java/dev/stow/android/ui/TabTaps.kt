package dev.stow.android.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter

/**
 * Taps on the tab you're already on, at its first screen. As in the YouTube app: the list goes back
 * to the top, and a tap once it's there refreshes it (Home and Subscriptions; Downloads and You
 * only go up). Only the screen showing hears a tap; none is kept for later.
 */
class TabTaps {
    private val taps = MutableSharedFlow<String>(extraBufferCapacity = 4)

    fun tap(tab: String) { taps.tryEmit(tab) }
    fun of(tab: String): Flow<String> = taps.filter { it == tab }

    enum class Action { TO_TOP, REFRESH, NOTHING }

    companion object {
        /** `refreshes`: the list can be refreshed at all; `refreshing`: it is being, now. */
        fun action(atTop: Boolean, refreshes: Boolean, refreshing: Boolean): Action = when {
            !atTop -> Action.TO_TOP
            refreshes && !refreshing -> Action.REFRESH
            else -> Action.NOTHING
        }

        /** From further down than this many rows the list jumps most of the way, then slides the rest. */
        const val SLIDE_ROWS = 3
    }
}

val LocalTabTaps = staticCompositionLocalOf<TabTaps?> { null }

/** The first screen of `tab`: its tab tapped again takes `listState` to the top, or refreshes there. */
@Composable
fun OnTabTap(tab: String?, listState: LazyListState, refreshing: Boolean = false, onRefresh: (() -> Unit)? = null) {
    val taps = LocalTabTaps.current
    if (tab == null || taps == null) return
    val refresh by rememberUpdatedState(onRefresh)
    val busy by rememberUpdatedState(refreshing)
    LaunchedEffect(taps, tab, listState) {
        // A second tap takes over from the first one's slide.
        taps.of(tab).collectLatest {
            when (TabTaps.action(atTop = !listState.canScrollBackward, refreshes = refresh != null, refreshing = busy)) {
                TabTaps.Action.TO_TOP -> listState.slideToTop()
                TabTaps.Action.REFRESH -> refresh?.invoke()
                TabTaps.Action.NOTHING -> {}
            }
        }
    }
}

/** To the top quickly from however far down: a long list isn't scrolled through row by row. */
suspend fun LazyListState.slideToTop() {
    if (firstVisibleItemIndex > TabTaps.SLIDE_ROWS) scrollToItem(TabTaps.SLIDE_ROWS)
    animateScrollToItem(0)
}
