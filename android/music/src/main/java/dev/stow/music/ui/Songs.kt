package dev.stow.music.ui

import android.content.Intent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Format
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowType
import dev.stow.android.ui.Text
import dev.stow.music.MusicApp
import dev.stow.music.library.DownloadState
import dev.stow.music.library.LibraryState
import dev.stow.music.library.Song
import dev.stow.music.library.SongList

val LocalMusic = staticCompositionLocalOf<MusicApp> { error("no app") }
/** The library, collected once for every screen. */
val LocalLibrary = androidx.compose.runtime.compositionLocalOf { LibraryState() }

/** What the screens ask of the one around them (sheets, messages, going somewhere). */
class Shell(
    val menu: (Song, SongList?) -> Unit,
    val addToList: (List<Song>) -> Unit,
    val notify: (String) -> Unit,
    /** Plays the song and opens its karaoke page. */
    val karaoke: (Song) -> Unit,
    val open: (String) -> Unit,
    val back: () -> Unit,
)
val LocalShell = staticCompositionLocalOf<Shell> { error("no shell") }

/** Someone's own words (a title, an artist), never translated. */
fun plain(text: String) = AnnotatedString(text)

/** A song's picture, cut square; the downloaded copy when there is one. */
@Composable
fun Art(song: Song, modifier: Modifier = Modifier, corner: Dp = 8.dp, large: Boolean = false) {
    val app = LocalMusic.current
    val downloaded = LocalLibrary.current.isDownloaded(song.id)
    var failed by remember(song.id) { mutableStateOf(false) }
    val model: Any = remember(song.id, downloaded, large, failed) {
        app.files.art(song.id).takeIf { downloaded && it.exists() } ?: if (large && !failed) song.largeArt else if (large) song.fallbackArt else song.art
    }
    Picture(model, modifier, corner) { failed = true }
}

@Composable
fun Picture(model: Any?, modifier: Modifier = Modifier, corner: Dp = 8.dp, onError: () -> Unit = {}) {
    Box(modifier.clip(RoundedCornerShape(corner)).background(Stow.colors.chip), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Stow.colors.secondaryText.copy(alpha = 0.5f), modifier = Modifier.fillMaxSize(0.4f))
        if (model != null) AsyncImage(model, contentDescription = null, contentScale = ContentScale.Crop, onError = { onError() }, modifier = Modifier.fillMaxSize())
    }
}

/** A playlist's cover: its first four songs, or the first alone. */
@Composable
fun ListArt(songs: List<Song>, modifier: Modifier = Modifier, corner: Dp = 10.dp) {
    if (songs.size < 4) {
        val first = songs.firstOrNull()
        if (first != null) Art(first, modifier, corner, large = false) else Picture(null, modifier, corner)
        return
    }
    Column(modifier.clip(RoundedCornerShape(corner))) {
        for (row in 0..1) Row(Modifier.weight(1f)) {
            for (column in 0..1) Art(songs[row * 2 + column], Modifier.weight(1f).fillMaxHeight(), corner = 0.dp)
        }
    }
}

/** A song in a list: tap to play, hold (or ⋮) for the rest. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(song: Song, onPlay: () -> Unit, modifier: Modifier = Modifier, list: SongList? = null, number: Int? = null, trailing: (@Composable () -> Unit)? = null) {
    val shell = LocalShell.current
    val app = LocalMusic.current
    val library = LocalLibrary.current
    val current by app.player.current.collectAsState()
    val playing by app.player.playing.collectAsState()
    val isCurrent = current == song.id
    Row(modifier.fillMaxWidth().combinedClickable(onClick = onPlay, onLongClick = { shell.menu(song, list) }, onLongClickLabel = tr("More"))
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (number != null) Text(plain("$number"), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Stow.colors.secondaryText,
                                 maxLines = 1, softWrap = false, modifier = Modifier.width(32.dp))
        Box(Modifier.size(52.dp)) {
            Art(song, Modifier.fillMaxSize())
            if (isCurrent) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                Bars(playing, Color.White, Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(plain(song.title), style = StowType.callout, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                 color = if (isCurrent) Stow.colors.accent else Stow.colors.text)
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (library.downloads[song.id]?.state) {
                    DownloadState.DONE -> Mark(Icons.Rounded.DownloadDone, tr("Downloaded"))
                    DownloadState.QUEUED -> Mark(Icons.Rounded.Download, tr("Waiting to download"))
                    else -> {}
                }
                Text(plain(listOf(song.artist, if (song.durationMs > 0) Format.duration(song.durationMs) else "").filter { it.isNotEmpty() }.joinToString(" · ")),
                     style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke()
        IconButton(onClick = { shell.menu(song, list) }) { Icon(Icons.Rounded.MoreVert, contentDescription = tr("More"), tint = Stow.colors.secondaryText) }
    }
}

@Composable
private fun Mark(icon: ImageVector, label: String) {
    Icon(icon, contentDescription = label, tint = Stow.colors.secondaryText, modifier = Modifier.padding(end = 4.dp).size(14.dp))
}

/** The song playing: three bars that move with it. */
@Composable
fun Bars(moving: Boolean, color: Color, modifier: Modifier = Modifier) {
    val motion = rememberInfiniteTransition(label = "bars")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        listOf(420, 560, 480).forEachIndexed { i, ms ->
            val height by motion.animateFloat(0.3f, 1f, infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Reverse), label = "bar$i")
            Box(Modifier.weight(1f).fillMaxHeight().graphicsLayer { scaleY = if (moving) height else 0.35f; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f) }
                    .background(color, RoundedCornerShape(1.dp)))
        }
    }
}

/** Everything a song can do. `list`: the playlist it's shown in, to take it out of. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongMenu(song: Song, list: SongList?, onAdd: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val context = LocalContext.current
    val places = places(song.id).filter { it.route != list?.let { mine -> Routes.LIST + mine.id } }
    var choosing by remember { mutableStateOf(false) }
    if (choosing) return PlacesSheet(places, onDismiss)
    Sheet(onDismiss) { close ->
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(song, Modifier.size(48.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(plain(song.title), style = StowType.headline, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(plain(song.artist), style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val liked = song.id in library.liked
            IconButton(onClick = { app.library.toggleLike(song) }) {
                Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = tr("Like"), tint = if (liked) Stow.colors.accent else Stow.colors.text)
            }
        }
        HorizontalDivider(color = Stow.colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 6.dp))
        SheetRow(Icons.Rounded.Sensors, tr("Start radio")) { app.player.radio(song); close() }
        SheetRow(Icons.AutoMirrored.Rounded.PlaylistPlay, tr("Play next")) { app.player.playNext(listOf(song)); shell.notify(tr("Playing next")); close() }
        SheetRow(Icons.AutoMirrored.Rounded.QueueMusic, tr("Add to queue")) { app.player.append(listOf(song)); shell.notify(tr("Added to the queue")); close() }
        SheetRow(Icons.AutoMirrored.Rounded.PlaylistAdd, tr("Add to playlist")) { onAdd() }
        if (song.artist.isNotEmpty()) SheetRow(Icons.Rounded.Person, tr("Go to artist")) { close(); shell.open(Routes.artist(song)) }
        if (places.isNotEmpty()) SheetRow(Icons.Rounded.LibraryMusic, places.singleOrNull()?.let { tr("Go to %s", it.name) } ?: tr("Go to playlist")) {
            if (places.size > 1) choosing = true else { close(); shell.open(places.single().route) }
        }
        SheetRow(Icons.Rounded.AutoAwesome, tr("Similar songs")) { close(); shell.open(Routes.similar(song)) }
        SheetRow(Icons.Rounded.Mic, tr("Karaoke")) { close(); shell.karaoke(song) }
        if (app.karaoke.has(song.id)) SheetRow(Icons.Rounded.MicOff, tr("Delete the karaoke version")) { app.karaoke.remove(listOf(song.id)); close() }
        val download = library.downloads[song.id]?.state
        if (download == DownloadState.DONE || download == DownloadState.QUEUED) {
            SheetRow(Icons.Rounded.DownloadDone, if (download == DownloadState.DONE) tr("Remove download") else tr("Cancel download")) { app.downloads.remove(listOf(song.id)); close() }
        } else SheetRow(Icons.Rounded.Download, tr("Download")) { app.downloads.download(listOf(song)); shell.notify(downloadMessage(app, 1)); close() }
        if (list != null) SheetRow(Icons.Rounded.RemoveCircleOutline, tr("Remove from this playlist")) { app.library.removeFrom(list.id, song.id); close() }
        SheetRow(Icons.Rounded.Share, tr("Share")) {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, song.shareUrl), null))
            close()
        }
    }
}

/** A playlist of yours with a song in it, or the liked songs. */
class Place(val name: String, val route: String, val songIds: List<String>)

@Composable
fun places(songId: String): List<Place> {
    val library = LocalLibrary.current
    return remember(library.lists, library.liked, songId) {
        library.lists.filter { songId in it.songIds }.map { Place(it.name, Routes.LIST + it.id, it.songIds) } +
            listOfNotNull(Place(tr(Shelf.LIKED.title), Routes.SHELF + Shelf.LIKED.name, library.liked).takeIf { songId in library.liked })
    }
}

/** Which of the playlists a song is in to go to. */
@Composable
fun PlacesSheet(places: List<Place>, onDismiss: () -> Unit) {
    val shell = LocalShell.current
    val library = LocalLibrary.current
    Sheet(onDismiss) { close ->
        Text(tr("Go to playlist"), style = StowType.headline, color = Stow.colors.text, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        places.forEach { place -> ListRow(place.name, library.songs(place.songIds.take(4)), place.songIds.size) { close(); shell.open(place.route) } }
    }
}

/** A playlist in a sheet. */
@Composable
private fun ListRow(name: String, first: List<Song>, count: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        ListArt(first, Modifier.size(44.dp), corner = 8.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(plain(name), style = StowType.callout, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Format.count(count, "song"), style = StowType.footnote, color = Stow.colors.secondaryText)
        }
    }
}

/** What was asked for, and that it waits when it does. */
fun downloadMessage(app: MusicApp, count: Int): String {
    val metered = app.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered
    return if (app.prefs.wifiOnly.value && metered) tr("Downloads when you're on Wi-Fi") else if (count == 1) tr("Downloading") else tr("Downloading %s", Format.count(count, "song"))
}

/** Which playlist: a new one, or one of yours. */
@Composable
fun AddToListSheet(songs: List<Song>, onDismiss: () -> Unit) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        NameDialog(tr("New playlist"), "", onDismiss) { name ->
            app.library.newList(name, songs)
            shell.notify(tr("Added to %s", name))
            onDismiss()
        }
        return
    }
    Sheet(onDismiss) { close ->
        Text(tr("Add to playlist"), style = StowType.headline, color = Stow.colors.text, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        SheetRow(Icons.Rounded.Add, tr("New playlist"), accent = true) { naming = true }
        library.lists.forEach { list ->
            ListRow(list.name, library.songs(list.songIds.take(4)), list.songIds.size) {
                val added = app.library.addTo(list.id, songs)
                shell.notify(if (added == 0) tr("Already in %s", list.name) else tr("Added to %s", list.name))
                close()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.(close: () -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = Stow.colors.raised) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 8.dp)) { content(onDismiss) }
    }
}

@Composable
fun SheetRow(icon: ImageVector, label: String, accent: Boolean = false, onClick: () -> Unit) {
    val tint = if (accent) Stow.colors.accent else Stow.colors.text
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Text(label, style = StowType.callout, color = tint)
    }
}

@Composable
fun NameDialog(title: String, name: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(name) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(focus)) },
        confirmButton = { TextButton(onClick = { onDone(text.trim()) }, enabled = text.isNotBlank()) { Text(tr("Save"), fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } })
}
