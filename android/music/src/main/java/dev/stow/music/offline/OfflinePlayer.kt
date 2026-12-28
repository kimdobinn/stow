package dev.stow.music.offline

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Motion
import dev.stow.android.ui.StowType
import dev.stow.android.ui.SwapIcon
import dev.stow.android.ui.Text
import dev.stow.music.library.Song
import dev.stow.music.ui.Art
import dev.stow.music.ui.Dim
import dev.stow.music.ui.LocalLibrary
import dev.stow.music.ui.LocalMusic
import dev.stow.music.ui.LocalShell
import dev.stow.music.ui.KaraokePage
import dev.stow.music.ui.KaraokeWithPage
import dev.stow.music.ui.LyricsPage
import dev.stow.music.ui.PlayerPage
import dev.stow.music.ui.PlayerSheetState
import dev.stow.music.ui.Queue
import dev.stow.music.ui.Routes
import dev.stow.music.ui.SeekBar
import dev.stow.music.ui.Toggle
import dev.stow.music.ui.plain
import dev.stow.music.ui.sheetDrag

/** The small player: a rounded bar in the song's colour, floating over the list. */
@Composable
fun FloatingPlayer(song: Song, sheet: PlayerSheetState, onQueue: () -> Unit, modifier: Modifier = Modifier) {
    val player = LocalMusic.current.player
    val playing by player.playing.collectAsState()
    val color = songColor(song)
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 640.dp).clip(RoundedCornerShape(PANEL)).drawBehind { drawRect(color) }
            .sheetDrag(sheet).swipeSongs(song.id, player::previous, player::next)
            .clickable(onClickLabel = tr("Open player")) { sheet.settle(true) }
            .padding(start = 10.dp, top = 9.dp, bottom = 9.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(song, Modifier.size(44.dp), corner = 14.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(plain(song.title), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plain(song.artist), style = OneType.detail, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Small(Icons.Rounded.SkipPrevious, tr("Previous"), player::previous)
        IconButton(onClick = player::toggle, modifier = Modifier.size(44.dp)) { SwapIcon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) tr("Pause") else tr("Play"), Color.White, Modifier.size(30.dp)) }
        Small(Icons.Rounded.SkipNext, tr("Next"), player::next)
        Small(Icons.AutoMirrored.Rounded.QueueMusic, tr("Queue"), onQueue)
    }
}

@Composable
private fun Small(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) { Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(25.dp)) }
}

/** Swiped sideways: the song before or after. */
@Composable
private fun Modifier.swipeSongs(id: String, before: () -> Unit, after: () -> Unit): Modifier {
    var pulled by remember(id) { mutableFloatStateOf(0f) }
    return pointerInput(id) {
        detectHorizontalDragGestures(onDragEnd = {
            if (pulled < -size.width / 5f) after() else if (pulled > size.width / 5f) before()
            pulled = 0f
        }, onDragCancel = { pulled = 0f }) { change, amount -> change.consume(); pulled += amount }
    }.graphicsLayer { translationX = pulled * 0.6f }
}

/** The whole-screen player, in the colour of the song's picture. A tap on the picture shows the lyrics. */
@Composable
internal fun OfflinePlayer(song: Song, sheet: PlayerSheetState) {
    val page = sheet.page
    val onPage: (PlayerPage) -> Unit = { sheet.page = it }
    fun toggle(to: PlayerPage) = onPage(if (page == to) PlayerPage.SONG else to)
    KaraokeWithPage(sheet)
    BackHandler(sheet.open) { if (page != PlayerPage.SONG) onPage(PlayerPage.SONG) else sheet.settle(false) }
    LaunchedEffect(sheet.open) { if (!sheet.open) onPage(PlayerPage.SONG) }
    val color = songColor(song)
    BoxWithConstraints(Modifier.fillMaxSize().onSizeChanged { sheet.height = it.height.toFloat().coerceAtLeast(1f) }
            .graphicsLayer { translationY = (1f - sheet.progress.value) * size.height; alpha = if (sheet.progress.value == 0f) 0f else 1f }
            .drawBehind { drawRect(Brush.verticalGradient(listOf(color, lerp(color, Color.Black, 0.55f)))) }
            .sheetDrag(sheet)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {}, enabled = sheet.open)) {
        val wide = maxWidth > maxHeight
        val short = maxHeight < 620.dp
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            TopRow(song, sheet)
            if (wide) Row(Modifier.weight(1f).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Middle(song, page, onPage, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f)) { Below(song, page, ::toggle, small = true) }
            } else {
                Middle(song, page, onPage, Modifier.weight(1f).fillMaxWidth())
                Below(song, page, ::toggle, small = short || page == PlayerPage.KARAOKE)
            }
        }
    }
}

@Composable
private fun TopRow(song: Song, sheet: PlayerSheetState) {
    val shell = LocalShell.current
    val context = LocalContext.current
    val onPhone = LocalLibrary.current.isDownloaded(song.id)
    var open by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton(onClick = { sheet.settle(false) }) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = tr("Close player"), tint = Color.White, modifier = Modifier.size(32.dp)) }
        Box {
            IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = tr("More"), tint = Color.White) }
            OneMenu(open, { open = false }, listOfNotNull(
                (tr("Go to artist") to { shell.open(Offline.artist(song.artist)) }).takeIf { onPhone },
                tr("Share") to { share(context, listOf(song)) },
                (tr("Delete") to { deleting = true }).takeIf { onPhone },
                tr("Settings") to { shell.open(Routes.SETTINGS) },
            ))
        }
    }
    if (deleting) DeleteSongs(listOf(song), { deleting = false })
}

/** The picture, or the lyrics or the queue in its place. */
@Composable
private fun Middle(song: Song, page: PlayerPage, onPage: (PlayerPage) -> Unit, modifier: Modifier) {
    val player = LocalMusic.current.player
    val playing by player.playing.collectAsState()
    when (page) {
        PlayerPage.QUEUE -> Queue(modifier)
        PlayerPage.LYRICS -> LyricsPage(song, modifier, ask = false)
        PlayerPage.KARAOKE -> KaraokePage(song, modifier, ask = false)
        PlayerPage.SONG -> BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
            val side: Dp = minOf(maxWidth - 56.dp, maxHeight - 24.dp, 520.dp).coerceAtLeast(80.dp)
            val inset by animateDpAsState(if (playing) 0.dp else 12.dp, Motion.enter(), label = "art")
            Box(Modifier.size(side).swipeSongs(song.id, player::previous, player::next).padding(inset).clip(RoundedCornerShape(PANEL)).clickable(onClickLabel = tr("Lyrics")) { onPage(PlayerPage.LYRICS) }) {
                Art(song, Modifier.fillMaxSize(), corner = PANEL, large = true)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Below(song: Song, page: PlayerPage, onToggle: (PlayerPage) -> Unit, small: Boolean) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val player = app.player
    val playing by player.playing.collectAsState()
    val queue by player.queue.collectAsState()
    val repeat by app.prefs.repeat.state.collectAsState()
    val gap = if (small) 2.dp else 12.dp
    Column(Modifier.fillMaxWidth().padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(plain(song.title), style = OneType.title, color = Color.White, maxLines = 1, modifier = Modifier.padding(top = gap).basicMarquee())
        Text(plain(song.artist.ifEmpty { tr("Unknown artist") }), style = OneType.row, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
             modifier = Modifier.clip(CircleShape).clickable(library.isDownloaded(song.id), onClickLabel = tr("Go to artist")) { shell.open(Offline.artist(song.artist)) }.padding(horizontal = 12.dp, vertical = 5.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = gap / 2), horizontalArrangement = Arrangement.SpaceBetween) {
            val liked = song.id in library.liked
            IconButton(onClick = { app.library.toggleLike(song) }) { Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = if (liked) tr("%s, on", tr("Favorites")) else tr("Favorites"), tint = if (liked) HeartRed else Color.White, modifier = Modifier.size(26.dp)) }
            Lit(Icons.Rounded.Lyrics, tr("Lyrics"), page == PlayerPage.LYRICS) { onToggle(PlayerPage.LYRICS) }
            Lit(Icons.Rounded.Mic, tr("Karaoke"), page == PlayerPage.KARAOKE) { onToggle(PlayerPage.KARAOKE) }
            Lit(Icons.AutoMirrored.Rounded.QueueMusic, tr("Queue"), page == PlayerPage.QUEUE) { onToggle(PlayerPage.QUEUE) }
            IconButton(onClick = { shell.addToList(listOf(song)) }) { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = tr("Add to playlist"), tint = Color.White, modifier = Modifier.size(28.dp)) }
        }
        SeekBar(song)
        Row(Modifier.fillMaxWidth().padding(top = gap / 2, bottom = if (small) 4.dp else 24.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Toggle(Icons.Rounded.Shuffle, tr("Shuffle"), queue.shuffled, player::toggleShuffle, lit = Color.White, unlit = Dim)
            IconButton(onClick = player::previous, modifier = Modifier.size(60.dp)) { Icon(Icons.Rounded.SkipPrevious, contentDescription = tr("Previous"), tint = Color.White, modifier = Modifier.size(42.dp)) }
            IconButton(onClick = player::toggle, modifier = Modifier.size(76.dp)) { SwapIcon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) tr("Pause") else tr("Play"), Color.White, Modifier.size(60.dp)) }
            IconButton(onClick = player::next, modifier = Modifier.size(60.dp)) { Icon(Icons.Rounded.SkipNext, contentDescription = tr("Next"), tint = Color.White, modifier = Modifier.size(42.dp)) }
            Toggle(if (repeat == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, tr("Repeat"), repeat != 0, player::cycleRepeat, lit = Color.White, unlit = Dim)
        }
    }
}

/** A page's button: on a light patch while that page is open. */
@Composable
private fun Lit(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(CircleShape).background(if (on) Color.White.copy(alpha = 0.22f) else Color.Transparent)) {
        IconButton(onClick = onClick) { Icon(icon, contentDescription = if (on) tr("%s, on", label) else label, tint = Color.White, modifier = Modifier.size(26.dp)) }
    }
}
