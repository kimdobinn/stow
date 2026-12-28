package dev.stow.music.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LibraryMusic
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Format
import dev.stow.android.ui.Motion
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowType
import dev.stow.android.ui.SwapIcon
import dev.stow.android.ui.Text
import dev.stow.music.library.DownloadState
import dev.stow.music.library.Song
import dev.stow.music.player.MusicPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** How far the player is open: 0 the bar above the tabs, 1 the whole screen. A finger or a tap moves it. */
class PlayerSheetState(private val scope: kotlinx.coroutines.CoroutineScope) {
    val progress = Animatable(0f)
    var height by mutableFloatStateOf(1f)
    /** Opening or open. */
    var open by mutableStateOf(false)
        private set
    /** What the open player shows. */
    internal var page by mutableStateOf(PlayerPage.SONG)

    fun settle(open: Boolean, velocity: Float = 0f) {
        this.open = open
        scope.launch { progress.animateTo(if (open) 1f else 0f, Motion.Sheet, initialVelocity = velocity / height) }
    }
    fun drag(pixels: Float) { scope.launch { progress.snapTo((progress.value - pixels / height).coerceIn(0f, 1f)) } }
    fun release(velocity: Float, flick: Float) = settle(Motion.sheetTarget(progress.value, -velocity, flick) > 0.5f, -velocity)
}

@Composable
internal fun Modifier.sheetDrag(sheet: PlayerSheetState): Modifier {
    val flick = with(androidx.compose.ui.platform.LocalDensity.current) { Motion.FLICK_DP_PER_SECOND.dp.toPx() / 2 }
    return draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical, onDragStopped = { sheet.release(it, flick) })
}

/** The song's position, a few times a second while something shows it. */
@Composable
fun rememberPosition(player: MusicPlayer, song: Song, everyMs: Long = 250): State<Long> {
    val position = remember(song.id) { mutableLongStateOf(player.positionMs) }
    val playing by player.playing.collectAsState()
    LaunchedEffect(song.id, playing) {
        while (true) {
            position.longValue = player.positionMs
            if (!playing) { delay(1_000); continue }
            delay(everyMs)
        }
    }
    return position
}

@Composable
fun MiniPlayer(song: Song, sheet: PlayerSheetState, modifier: Modifier = Modifier) {
    val player = LocalMusic.current.player
    val playing by player.playing.collectAsState()
    val loading by player.loading.collectAsState()
    val position by rememberPosition(player, song)
    val accent = Stow.colors.accent
    Row(modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(14.dp)).background(Stow.colors.chip)
            .drawBehind {
                val total = player.durationMs.takeIf { it > 0 } ?: song.durationMs
                if (total > 0) drawRect(accent, Offset(0f, size.height - 2.dp.toPx()), Size(size.width * (position.toFloat() / total).coerceIn(0f, 1f), 2.dp.toPx()))
            }
            .sheetDrag(sheet).clickable(onClickLabel = tr("Open player")) { sheet.settle(true) }
            .padding(start = 8.dp, top = 7.dp, bottom = 7.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Art(song, Modifier.size(42.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(plain(song.title), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plain(song.artist), style = StowType.caption, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = player::toggle) {
            if (loading) CircularProgressIndicator(Modifier.size(22.dp), color = Stow.colors.text, strokeWidth = 2.dp)
            else SwapIcon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) tr("Pause") else tr("Play"), Stow.colors.text, Modifier.size(28.dp))
        }
        IconButton(onClick = player::next) { Icon(Icons.Rounded.SkipNext, contentDescription = tr("Next"), tint = Stow.colors.text, modifier = Modifier.size(28.dp)) }
    }
}

/** The whole-screen player over its own picture, blurred. White on dark in every theme, like the picture it's about. */
@Composable
fun PlayerSheet(song: Song, sheet: PlayerSheetState) {
    val page = sheet.page
    fun toggle(to: PlayerPage) { sheet.page = if (page == to) PlayerPage.SONG else to }
    KaraokeWithPage(sheet)
    BackHandler(sheet.open) { if (page != PlayerPage.SONG) sheet.page = PlayerPage.SONG else sheet.settle(false) }
    LaunchedEffect(sheet.open) { if (!sheet.open) sheet.page = PlayerPage.SONG }
    Box(Modifier.fillMaxSize().onSizeChanged { sheet.height = it.height.toFloat().coerceAtLeast(1f) }
            .graphicsLayer { translationY = (1f - sheet.progress.value) * size.height; alpha = if (sheet.progress.value == 0f) 0f else 1f }
            .background(Color(0xFF121212))
            .sheetDrag(sheet)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {}, enabled = sheet.open)) {
        AsyncImage(song.art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().blur(90.dp))
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Header(song, sheet, page, ::toggle)
            when (page) {
                PlayerPage.SONG -> SongPage(song, Modifier.weight(1f)) { sheet.page = it }
                PlayerPage.QUEUE -> Queue(Modifier.weight(1f))
                PlayerPage.LYRICS -> LyricsPage(song, Modifier.weight(1f))
                PlayerPage.KARAOKE -> KaraokePage(song, Modifier.weight(1f))
            }
            if (page != PlayerPage.SONG) Controls(song, compact = true)
        }
    }
}

internal enum class PlayerPage { SONG, QUEUE, LYRICS, KARAOKE }

val Dim = Color.White.copy(alpha = 0.65f)

@Composable
private fun Header(song: Song, sheet: PlayerSheetState, page: PlayerPage, onToggle: (PlayerPage) -> Unit) {
    val player = LocalMusic.current.player
    val shell = LocalShell.current
    val source by player.source.collectAsState()
    val from by player.from.collectAsState()
    // Not to a playlist deleted since.
    val lists = LocalLibrary.current.lists
    val route = from?.takeIf { !it.startsWith(Routes.LIST) || lists.any { list -> it == Routes.LIST + list.id } }
        // A queue left by a version that didn't keep the screen: by the playlist's name.
        ?: lists.firstOrNull { it.name == source }?.let { Routes.LIST + it.id }
    val words = page == PlayerPage.LYRICS || page == PlayerPage.KARAOKE
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { sheet.settle(false) }) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = tr("Close player"), tint = Color.White, modifier = Modifier.size(30.dp)) }
        Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).then(if (route != null && !words) Modifier.clickable(onClickLabel = tr("Open")) { shell.open(route) } else Modifier).padding(vertical = 4.dp),
               horizontalAlignment = Alignment.CenterHorizontally) {
            // Over the lyrics, what song they are.
            Text(if (words) plain(song.artist) else plain(if (page == PlayerPage.QUEUE) tr("Next songs") else tr("Playing from")), style = StowType.caption, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (words) Linked(song.title, StowType.subheadline, Color.White, false, FontWeight.SemiBold)
            else Linked(source.ifEmpty { "Stow Music" }, StowType.subheadline, Color.White, route != null, FontWeight.SemiBold)
        }
        // Short screens have no room for the song page's button.
        if (page == PlayerPage.LYRICS || with(LocalDensity.current) { sheet.height.toDp() } < 600.dp) IconButton(onClick = { onToggle(PlayerPage.LYRICS) }) {
            Icon(Icons.Rounded.Lyrics, contentDescription = tr("Lyrics"), tint = if (page == PlayerPage.LYRICS) Stow.colors.accent else Color.White)
        }
        if (page == PlayerPage.KARAOKE) IconButton(onClick = { onToggle(PlayerPage.KARAOKE) }) { Icon(Icons.Rounded.Mic, contentDescription = tr("Karaoke"), tint = Stow.colors.accent) }
        IconButton(onClick = { onToggle(PlayerPage.QUEUE) }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = tr("Queue"), tint = if (page == PlayerPage.QUEUE) Stow.colors.accent else Color.White) }
        IconButton(onClick = { shell.menu(song, null) }) { Icon(Icons.Rounded.MoreVert, contentDescription = tr("More"), tint = Color.White) }
    }
}

/** A name that leads somewhere, with the arrow that says so. */
@Composable
private fun Linked(name: String, style: TextStyle, color: Color, link: Boolean, weight: FontWeight? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(plain(name), style = style, fontWeight = weight, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (link) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Dim, modifier = Modifier.size(18.dp))
    }
}

/** Where to go from the song: its lyrics, karaoke, songs like it, and your playlists it's in. */
@Composable
private fun Ways(song: Song, onPage: (PlayerPage) -> Unit) {
    val karaoke = LocalMusic.current.karaoke
    val on by karaoke.on.collectAsState()
    val songs by karaoke.songs.collectAsState()
    val shell = LocalShell.current
    val places = places(song.id)
    var choosing by remember(song.id) { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Way(Icons.Rounded.Lyrics, tr("Lyrics")) { onPage(PlayerPage.LYRICS) }
        Way(Icons.Rounded.Mic, tr("Karaoke"), lit = on && songs[song.id]?.lag != null) { onPage(PlayerPage.KARAOKE) }
        Way(Icons.Rounded.AutoAwesome, tr("Similar songs")) { shell.open(Routes.similar(song)) }
        if (places.isNotEmpty()) Way(Icons.Rounded.LibraryMusic, places.singleOrNull()?.name ?: Format.count(places.size, "playlist"), Modifier.widthIn(max = 200.dp)) {
            if (places.size > 1) choosing = true else shell.open(places.single().route)
        }
    }
    if (choosing) PlacesSheet(places) { choosing = false }
}

@Composable
private fun Way(icon: ImageVector, label: String, modifier: Modifier = Modifier, lit: Boolean = false, onClick: () -> Unit) {
    val ink = if (lit) Color.Black else Color.White
    Row(modifier.height(40.dp).clip(CircleShape).background(if (lit) Color.White else Color.White.copy(alpha = 0.14f)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = if (lit) tr("On") else null, tint = ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(plain(label), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SongPage(song: Song, modifier: Modifier, onPage: (PlayerPage) -> Unit) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val playing by app.player.playing.collectAsState()
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // The picture gets what's left of the height after the controls, on short and wide screens too.
        val ways = maxHeight > 480.dp
        val side = minOf(maxWidth - 56.dp, maxHeight - (if (ways) 350.dp else 290.dp), 520.dp).coerceAtLeast(120.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
            val inset by animateDpAsState(if (playing) 0.dp else 14.dp, Motion.enter(), label = "art")
            var pulled by remember(song.id) { mutableFloatStateOf(0f) }
            Box(Modifier.size(side).pointerInput(song.id) {
                    // Swiped sideways: the song before or after.
                    detectHorizontalDragGestures(onDragEnd = {
                        if (pulled < -size.width / 5f) app.player.next() else if (pulled > size.width / 5f) app.player.previous()
                        pulled = 0f
                    }, onDragCancel = { pulled = 0f }) { change, amount -> change.consume(); pulled += amount }
                }.graphicsLayer { translationX = pulled }.padding(inset)) {
                Art(song, Modifier.fillMaxSize(), corner = 14.dp, large = true)
            }
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(plain(song.title), style = StowType.title2, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (song.artist.isNotEmpty()) Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = tr("Go to artist")) { shell.open(Routes.artist(song)) }.padding(vertical = 4.dp)) {
                            Linked(song.artist, StowType.callout, Dim, link = true)
                        }
                    }
                    val done = library.downloads[song.id]?.state
                    IconButton(onClick = {
                        if (done == null || done == DownloadState.FAILED) { app.downloads.download(listOf(song)); shell.notify(downloadMessage(app, 1)) } else shell.menu(song, null)
                    }) {
                        val progress by app.downloads.progress.collectAsState()
                        when {
                            done == DownloadState.QUEUED && progress?.first == song.id -> CircularProgressIndicator({ progress?.second ?: 0f }, Modifier.size(22.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.25f), strokeWidth = 2.5.dp)
                            done == DownloadState.QUEUED -> CircularProgressIndicator(Modifier.size(22.dp), color = Dim, strokeWidth = 2.dp)
                            else -> Icon(if (done == DownloadState.DONE) Icons.Rounded.DownloadDone else Icons.Rounded.Download, contentDescription = if (done == DownloadState.DONE) tr("Downloaded") else tr("Download"), tint = Color.White)
                        }
                    }
                    val liked = song.id in library.liked
                    IconButton(onClick = { app.library.toggleLike(song) }) {
                        Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = tr("Like"), tint = if (liked) Stow.colors.accent else Color.White)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Controls(song, compact = false)
            }
            if (ways) Ways(song, onPage)
        }
    }
}

@Composable
private fun Controls(song: Song, compact: Boolean) {
    val player = LocalMusic.current.player
    val prefs = LocalMusic.current.prefs
    val playing by player.playing.collectAsState()
    val loading by player.loading.collectAsState()
    val queue by player.queue.collectAsState()
    val repeat by prefs.repeat.state.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
        SeekBar(song)
        Row(Modifier.fillMaxWidth().padding(vertical = if (compact) 4.dp else 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Toggle(Icons.Rounded.Shuffle, tr("Shuffle"), queue.shuffled, player::toggleShuffle)
            IconButton(onClick = player::previous, modifier = Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, contentDescription = tr("Previous"), tint = Color.White, modifier = Modifier.size(40.dp)) }
            Box(Modifier.size(if (compact) 56.dp else 72.dp).clip(CircleShape).background(Color.White).clickable(onClick = player::toggle), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator(Modifier.size(30.dp), color = Color.Black, strokeWidth = 3.dp)
                else SwapIcon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) tr("Pause") else tr("Play"), Color.Black, Modifier.size(if (compact) 32.dp else 42.dp))
            }
            IconButton(onClick = player::next, modifier = Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, contentDescription = tr("Next"), tint = Color.White, modifier = Modifier.size(40.dp)) }
            Toggle(if (repeat == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, tr("Repeat"), repeat != 0, player::cycleRepeat)
        }
    }
}

/** On is in the accent with a dot under it, so it isn't told by colour alone. */
@Composable
internal fun Toggle(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit, lit: Color = Stow.colors.accent, unlit: Color = Color.White) {
    IconButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = if (on) tr("%s, on", label) else label, tint = if (on) lit else unlit)
            Box(Modifier.padding(top = 2.dp).size(4.dp).clip(CircleShape).background(if (on) lit else Color.Transparent))
        }
    }
}

@Composable
internal fun SeekBar(song: Song) {
    val player = LocalMusic.current.player
    val position by rememberPosition(player, song)
    var dragged by remember(song.id) { mutableStateOf<Float?>(null) }
    val total = (player.durationMs.takeIf { it > 0 } ?: song.durationMs).coerceAtLeast(1)
    val fraction = dragged ?: (position.toFloat() / total).coerceIn(0f, 1f)
    val label = tr("Position")
    Column {
        Box(Modifier.fillMaxWidth().height(32.dp)
                .semantics {
                    contentDescription = label
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { player.seekTo((it * total).toLong()); true }
                }
                .pointerInput(song.id, total) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        dragged = (down.position.x / size.width).coerceIn(0f, 1f)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            dragged = (change.position.x / size.width).coerceIn(0f, 1f)
                            change.consume()
                            if (!change.pressed) break
                        }
                        dragged?.let { player.seekTo((it * total).toLong()) }
                        dragged = null
                    }
                }
                .drawBehind {
                    val bar = (if (dragged != null) 7.dp else 4.dp).toPx()
                    val top = (size.height - bar) / 2
                    val round = CornerRadius(bar / 2)
                    drawRoundRect(Color.White.copy(alpha = 0.28f), Offset(0f, top), Size(size.width, bar), round)
                    drawRoundRect(Color.White, Offset(0f, top), Size(size.width * fraction, bar), round)
                    drawCircle(Color.White, (if (dragged != null) 9.dp else 6.dp).toPx(), Offset(size.width * fraction, size.height / 2))
                })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(plain(Format.duration((fraction * total).toLong())), style = StowType.caption, color = Dim)
            Text(plain(Format.duration(total)), style = StowType.caption, color = Dim)
        }
    }
}

/** The order it all plays in: tap to jump, hold the handle to move, × to take out. */
@Composable
internal fun Queue(modifier: Modifier) {
    val player = LocalMusic.current.player
    val library = LocalLibrary.current
    val queue by player.queue.collectAsState()
    val current by player.current.collectAsState()
    val playing by player.playing.collectAsState()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (queue.ids.indexOf(current) - 1).coerceAtLeast(0))
    var moving by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var order by remember(queue.ids) { mutableStateOf(queue.ids) }
    val latest by rememberUpdatedState(queue.ids)
    LazyColumn(modifier.fillMaxWidth().padding(top = 8.dp), state = list) {
        itemsIndexed(order, key = { _, id -> id }) { _, id ->
            val song = library.songs[id] ?: return@itemsIndexed
            val held = moving == id
            Row((if (held) Modifier.zIndex(1f).graphicsLayer { translationY = offset } else Modifier.animateItem())
                    .fillMaxWidth().background(if (held) Color.White.copy(alpha = 0.16f) else if (id == current) Color.White.copy(alpha = 0.1f) else Color.Transparent)
                    .clickable { player.jumpTo(id) }.padding(start = 20.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp)) {
                    Art(song, Modifier.fillMaxSize())
                    if (id == current) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) { Bars(playing, Color.White, Modifier.size(18.dp)) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(plain(song.title), style = StowType.subheadline, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(plain(song.artist), style = StowType.caption, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (id != current) IconButton(onClick = { player.remove(id) }) { Icon(Icons.Rounded.Close, contentDescription = tr("Remove from the queue"), tint = Dim, modifier = Modifier.size(20.dp)) }
                Box(Modifier.size(44.dp).pointerInput(id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { moving = id; offset = 0f },
                        onDragEnd = {
                            val from = latest.indexOf(id)
                            val to = order.indexOf(id)
                            moving = null
                            if (from >= 0 && from != to) player.move(from, to)
                        },
                        onDragCancel = { moving = null; order = latest },
                    ) { change, amount ->
                        change.consume()
                        offset += amount.y
                        val rows = list.layoutInfo.visibleItemsInfo
                        val mine = rows.firstOrNull { it.key == id } ?: return@detectDragGesturesAfterLongPress
                        val steps = (offset / mine.size).roundToInt()
                        val at = order.indexOf(id)
                        val to = (at + steps).coerceIn(order.indices)
                        if (to != at) {
                            order = order.toMutableList().apply { add(to, removeAt(at)) }
                            offset -= (to - at) * mine.size
                        }
                    }
                }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.DragHandle, contentDescription = tr("Hold to move"), tint = Dim) }
            }
        }
    }
}
