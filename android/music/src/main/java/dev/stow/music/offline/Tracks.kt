package dev.stow.music.offline

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stow.android.i18n.Strings
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Format
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowType
import dev.stow.android.ui.Text
import dev.stow.music.library.Song
import dev.stow.music.library.SongList
import dev.stow.music.ui.Art
import dev.stow.music.ui.Bars
import dev.stow.music.ui.Confirm
import dev.stow.music.ui.LocalLibrary
import dev.stow.music.ui.LocalMusic
import dev.stow.music.ui.LocalShell
import dev.stow.music.ui.plain
import kotlinx.coroutines.launch

/** Songs being ticked, after one was held. `all`: the list they're in; `list`: the playlist that is, to take them out of. */
@Stable
class Picking {
    var on by mutableStateOf(false)
        private set
    var ids by mutableStateOf<Set<String>>(emptySet())
        private set
    var all by mutableStateOf<List<Song>>(emptyList())
        private set
    var list by mutableStateOf<SongList?>(null)
        private set

    fun start(all: List<Song>, list: SongList?, first: Song? = null) {
        this.all = all; this.list = list; ids = setOfNotNull(first?.id); on = true
    }
    fun tap(song: Song) { ids = if (song.id in ids) ids - song.id else ids + song.id }
    fun tapAll() { ids = if (ids.size == all.size) emptySet() else all.map { it.id }.toSet() }
    fun stop() { on = false; ids = emptySet() }
    /** In the order they're listed. */
    val songs: List<Song> get() = all.filter { it.id in ids }
}
val LocalPicking = staticCompositionLocalOf<Picking> { error("no picking") }

/**
 * Songs on their panel: how they're sorted, play and shuffle on top, and the letters at the side.
 * `sorting`: they can be sorted here (a playlist keeps its own order).
 */
@Composable
fun TrackList(songs: List<Song>, source: String, from: String?, bottom: Dp, modifier: Modifier = Modifier, sorting: Boolean = false, list: SongList? = null,
              empty: String, state: LazyListState = rememberLazyListState(), head: (@Composable () -> Unit)? = null) {
    val app = LocalMusic.current
    val library = LocalLibrary.current
    val picking = LocalPicking.current
    val order by app.prefs.offlineOrder.state.collectAsState()
    val locale = Strings.locale
    val shown = if (sorting) remember(songs, order, locale, library.downloads) { OnPhone.sorted(library, songs, order, locale) } else songs
    val extra = if (head != null) 2 else 1
    val letters = remember(shown, order, sorting) { if (sorting && order.by != SortBy.ADDED && shown.size > 30) OnPhone.letters(shown.map { if (order.by == SortBy.NAME) it.title else it.artist }) else emptyList() }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = bottom + 12.dp)) {
            head?.let { item(key = "head") { it() } }
            item(key = "bar") { ListBar(shown, source, from, order.takeIf { sorting }) }
            if (shown.isEmpty()) item(key = "empty") { Nothing(empty) }
            itemsIndexed(shown, key = { _, song -> song.id }) { i, song ->
                TrackRow(song, Modifier.animateItem(), last = i == shown.lastIndex, onHold = { picking.start(shown, list, song) }) { app.player.play(shown, song, source, from = from) }
            }
        }
        if (letters.size > 2 && !picking.on) Letters(letters, state, extra, Modifier.align(Alignment.CenterEnd).padding(top = 52.dp, bottom = bottom + 8.dp))
    }
}

@Composable
private fun ListBar(songs: List<Song>, source: String, from: String?, order: Order?) {
    val app = LocalMusic.current
    var choosing by remember { mutableStateOf(false) }
    val picking = LocalPicking.current
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 2.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (order != null) {
            Box {
                Row(Modifier.clip(CircleShape).clickable(role = Role.DropdownList, onClickLabel = tr("Sort by")) { choosing = true }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SwapVert, contentDescription = null, tint = Stow.colors.text, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(order.by.label, style = StowType.subheadline, color = Stow.colors.text)
                }
                OneMenu(choosing, { choosing = false }, SortBy.entries.map { by -> by.label to {
                    // The newest first to begin with; names from A.
                    if (by != order.by) app.prefs.offlineOrder.value = Order(by, up = by != SortBy.ADDED)
                } }, chosen = order.by.ordinal)
            }
            IconButton(onClick = { app.prefs.offlineOrder.value = order.copy(up = !order.up) }, modifier = Modifier.size(40.dp)) {
                Icon(if (order.up) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward, contentDescription = if (order.up) tr("Ascending") else tr("Descending"), tint = Stow.colors.text, modifier = Modifier.size(18.dp))
            }
        } else Text(Format.count(songs.size, "track"), style = StowType.subheadline, color = Stow.colors.secondaryText, modifier = Modifier.padding(start = 10.dp))
        Spacer(Modifier.weight(1f))
        if (songs.isNotEmpty() && !picking.on) {
            RoundButton(Icons.Rounded.Shuffle, tr("Shuffle")) { app.player.play(songs, source = source, shuffle = true, from = from) }
            Spacer(Modifier.width(8.dp))
            RoundButton(Icons.Rounded.PlayArrow, tr("Play")) { app.player.play(songs, source = source, from = from) }
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).background(Stow.colors.chip).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = Stow.colors.text, modifier = Modifier.size(22.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(song: Song, modifier: Modifier = Modifier, last: Boolean = false, onHold: () -> Unit, onPlay: () -> Unit) {
    val app = LocalMusic.current
    val picking = LocalPicking.current
    val haptics = LocalHapticFeedback.current
    val current by app.player.current.collectAsState()
    val playing by app.player.playing.collectAsState()
    val isCurrent = current == song.id
    val ticked = picking.on && song.id in picking.ids
    Column(modifier.background(if (ticked) Stow.colors.accent.copy(alpha = 0.10f) else Color.Transparent)
            .combinedClickable(onLongClickLabel = tr("Select"), onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                if (picking.on) picking.tap(song) else onHold()
            }) { if (picking.on) picking.tap(song) else onPlay() }
            .semantics { if (picking.on) selected = ticked }) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 24.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picking.on) {
                TickMark(ticked)
                Spacer(Modifier.width(14.dp))
            }
            Box(Modifier.size(46.dp)) {
                Art(song, Modifier.fillMaxSize(), corner = 11.dp)
                if (isCurrent) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) { Bars(playing, Color.White, Modifier.size(18.dp)) }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(plain(song.title), style = OneType.row, fontWeight = if (isCurrent) FontWeight.Bold else null, color = if (isCurrent) Stow.colors.accent else Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(plain(song.artist.ifEmpty { tr("Unknown artist") }), style = OneType.detail, color = if (isCurrent) Stow.colors.accent else Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!last) HorizontalDivider(color = Stow.colors.divider, thickness = 0.7.dp, modifier = Modifier.padding(start = if (picking.on) 120.dp else 82.dp, end = 24.dp))
    }
}

@Composable
fun TickMark(on: Boolean) = Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
    tint = if (on) Stow.colors.accent else Stow.colors.secondaryText, modifier = Modifier.size(24.dp))

@Composable
fun Nothing(text: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 90.dp), contentAlignment = Alignment.Center) {
        Text(text, style = OneType.row, color = Stow.colors.secondaryText, textAlign = TextAlign.Center)
    }
}

/** A to Z beside a list: a finger on it goes there, with the letter shown large. */
@Composable
private fun Letters(all: List<Pair<String, Int>>, state: LazyListState, before: Int, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf<String?>(null) }
    val latest by rememberUpdatedState(all)
    BoxWithConstraints(modifier.fillMaxHeight()) {
        val shown = OnPhone.thinned(all, (maxHeight / 17.dp).toInt())
        Column(Modifier.align(Alignment.CenterEnd).width(26.dp).clip(CircleShape)
                // For fingers and eyes; a screen reader has the list itself.
                .clearAndSetSemantics {}
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun go(y: Float) {
                            val (letter, row) = latest.getOrNull((y / size.height * latest.size).toInt().coerceIn(latest.indices)) ?: return
                            if (letter != held) { held = letter; scope.launch { state.scrollToItem(row + before) } }
                        }
                        down.consume()
                        go(down.position.y)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            go(change.position.y)
                        }
                        held = null
                    }
                }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            shown.forEach { (letter, _) -> Text(plain(letter), fontSize = 10.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = Stow.colors.secondaryText) }
        }
        held?.let {
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 48.dp).size(64.dp).clip(CircleShape).background(Stow.colors.accent), contentAlignment = Alignment.Center) {
                Text(plain(it), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

/** In place of a screen's top bar while songs are ticked: all of them, and how many. */
@Composable
fun PickingBar(picking: Picking) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Checkbox, onClick = picking::tapAll).padding(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            TickMark(picking.all.isNotEmpty() && picking.ids.size == picking.all.size)
            Text(tr("All"), style = StowType.caption, color = Stow.colors.secondaryText)
        }
        Spacer(Modifier.width(18.dp))
        Text(if (picking.ids.isEmpty()) tr("Select tracks") else tr("%s selected", picking.ids.size), style = OneType.title, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(onClick = picking::stop) { Text(tr("Cancel"), color = Stow.colors.text, fontWeight = FontWeight.SemiBold) }
    }
}

/** What's done with the ticked songs, along the bottom. */
@Composable
fun PickingActions(picking: Picking, modifier: Modifier = Modifier) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val context = LocalContext.current
    var deleting by remember { mutableStateOf<List<Song>?>(null) }
    val some = picking.ids.isNotEmpty()
    Row(modifier.fillMaxWidth().background(Stow.colors.background).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        PickAction(Icons.AutoMirrored.Rounded.PlaylistPlay, tr("Play next"), some) { app.player.playNext(picking.songs); shell.notify(tr("Playing next")); picking.stop() }
        PickAction(Icons.AutoMirrored.Rounded.PlaylistAdd, tr("Add"), some) { shell.addToList(picking.songs); picking.stop() }
        PickAction(Icons.Rounded.Share, tr("Share"), some) { share(context, picking.songs); picking.stop() }
        picking.list?.let { list ->
            PickAction(Icons.Rounded.RemoveCircleOutline, tr("Remove"), some) { picking.songs.forEach { app.library.removeFrom(list.id, it.id) }; picking.stop() }
        }
        PickAction(Icons.Rounded.Delete, tr("Delete"), some) { deleting = picking.songs }
    }
    deleting?.let { songs -> DeleteSongs(songs, { deleting = null }) { picking.stop() } }
}

@Composable
private fun PickAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val tint = Stow.colors.text.copy(alpha = if (enabled) 1f else 0.35f)
    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, style = StowType.caption, color = tint, maxLines = 1)
    }
}

/** Off the phone; they stay in the library, for the online mode. */
@Composable
fun DeleteSongs(songs: List<Song>, onDismiss: () -> Unit, onDone: () -> Unit = {}) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val name = songs.singleOrNull()?.title ?: Format.count(songs.size, "track")
    Confirm(tr("Delete %s from this phone?", name), tr("Still there in the online mode, to play or download again."), tr("Delete"), onDismiss) {
        songs.forEach { app.player.remove(it.id) }
        app.downloads.remove(songs.map { it.id })
        shell.notify(tr("Deleted from this phone"))
        onDone()
    }
}

fun share(context: android.content.Context, songs: List<Song>) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, songs.joinToString("\n") { it.shareUrl }), null))
