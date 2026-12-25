package dev.stow.android.ui

import dev.stow.android.i18n.tr
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import dev.stow.android.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stow.android.data.ContinueWatching
import dev.stow.android.data.VideoItem

/**
 * Home's "Continue watching" shelf, like YouTube's: the videos you're partway through, scrolling
 * sideways, each with its progress bar. Tapping one picks up where you left off; its menu can take
 * it off the shelf.
 */
@Composable
fun ContinueWatchingShelf(videos: List<VideoItem>, actions: VideoActions, onRemove: (VideoItem) -> Unit, modifier: Modifier = Modifier) {
    val shelfActions = actions.copy(removeFromContinueWatching = onRemove)
    Column(modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) {
        Text(tr("Continue watching"), style = StowType.title3, fontWeight = FontWeight.Bold, color = Stow.colors.text,
             modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp))
        LazyRow(state = rememberShelfState(videos.firstOrNull()?.id), contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // A removed card fades out and the rest slide over, as in a list.
            items(videos, key = { "cw-" + it.id }) { item -> ShelfCard(item, shelfActions, left(item), CARD_WIDTH, itemMotion()) }
        }
    }
}

/**
 * One video on a sideways shelf (Continue watching, the You page's history): its thumbnail with
 * the progress bar, the title, the channel and `detail` (how much is left), and its menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfCard(item: VideoItem, actions: VideoActions, detail: String?, width: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    // On screen for a moment: its stream is looked up ahead, so the tap plays at once.
    if (!item.isPlayable) LaunchedEffect(item.id) {
        kotlinx.coroutines.delay(800)
        actions.prefetch(item)
    }
    Column(modifier.width(width).clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = { actions.open(item) }, onLongClick = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        menu = true
    })) {
        if (LocalCalm.current) {
            // Calm mode: no thumbnail, the progress as a line.
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Stow.colors.chip)) {
                Box(Modifier.fillMaxWidth(item.progress).height(4.dp).background(Stow.colors.accent))
            }
        } else {
            Thumbnail(item, Modifier.fillMaxWidth(), rounded = 14.dp)
        }
        // Clear of the card's rounded bottom corners, which the press is clipped to: the last line
        // reached into them, and a letter hanging left at its start (the j of "jawed") was cut off.
        Row(Modifier.padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                Text(plain(item.video.title), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp,
                     maxLines = 2, overflow = TextOverflow.Ellipsis, color = Stow.colors.text)
                Spacer(Modifier.height(2.dp))
                Text(listOfNotNull(item.video.channelTitle.takeIf { it.isNotEmpty() }, detail).joinToString(" · "),
                     style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.MoreVert, contentDescription = tr("More"), tint = Stow.colors.secondaryText, modifier = Modifier.size(20.dp))
                }
                VideoMenu(item, actions, menu) { menu = false }
            }
        }
    }
}

/**
 * A shelf's scroll position that goes back to the start when a video joins at the front (the one
 * you just played), unless you've scrolled along: a list otherwise keeps the card that was first
 * in place, leaving the new one cut off at the left edge.
 */
@Composable
internal fun rememberShelfState(firstId: String?): androidx.compose.foundation.lazy.LazyListState {
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(firstId) { if (state.firstVisibleItemIndex <= 1) state.animateScrollToItem(0) }
    return state
}

/** "12 min left". */
private fun left(item: VideoItem): String? {
    val place = ContinueWatching.place(item) ?: return null
    return tr("%s left", Format.minutes(((place.durationMs - place.positionMs) / 1000).coerceAtLeast(1)))
}

private val CARD_WIDTH = 240.dp
