package dev.stow.music.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Chip
import dev.stow.android.ui.ChipRow
import dev.stow.android.ui.EmptyState
import dev.stow.android.ui.Format
import dev.stow.android.ui.OnTabTap
import dev.stow.android.ui.PillButton
import dev.stow.android.ui.SectionHeader
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowType
import dev.stow.android.ui.Text
import dev.stow.android.ui.UpdateBanner
import dev.stow.music.library.DownloadState
import dev.stow.music.library.HomeFeed
import dev.stow.music.library.RemoteList
import dev.stow.music.library.Song
import dev.stow.music.library.SongList
import dev.stow.music.offline.ModeSwitch
import dev.stow.music.library.FavoriteArtist
import dev.stow.music.youtube.Artists
import dev.stow.music.youtube.Channel
import dev.stow.music.youtube.Official
import dev.stow.music.youtube.SongTitle
import dev.stow.music.youtube.MusicPage
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where screens are, by name; an id goes after the slash. */
object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val IMPORT = "import"
    const val SIGN_IN = "signin"
    const val LIST = "list/"
    const val REMOTE = "remote/"
    const val SHELF = "shelf/"
    const val ARTIST = "artist/"
    const val SIMILAR = "similar/"
    const val FAVORITES = "favorites"
    /** After the two above: the song, whole, since the library may not know it. */
    const val SONG_ARGS = "{id}?title={title}&artist={artist}"
    fun remote(list: RemoteList) = REMOTE + list.id
    /** An artist's page has these too, for one that's known without a song. */
    const val ARTIST_ARGS = "$SONG_ARGS&channel={channel}&art={art}"
    fun artist(channel: Channel) = "$ARTIST-?artist=${encode(SongTitle.artistOf(channel.name))}&channel=${encode(channel.id)}&art=${encode(channel.artUrl.orEmpty())}"
    fun artist(favorite: FavoriteArtist) = favorite.channel?.let { artist(Channel(it, favorite.name, favorite.artUrl)) } ?: artist(Song(favorite.songId, "", favorite.name))
    /** The page of a song's artist. */
    fun artist(song: Song) = ARTIST + args(song)
    /** Songs like a song. */
    fun similar(song: Song) = SIMILAR + args(song)
    private fun args(song: Song) = "${song.id}?title=${encode(song.title)}&artist=${encode(song.artist)}"
    private fun encode(text: String) = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
}

/** The songs the phone keeps without a playlist of yours. */
enum class Shelf(val title: String, val icon: ImageVector) {
    LIKED("Liked songs", Icons.Rounded.Favorite), DOWNLOADS("Downloads", Icons.Rounded.DownloadDone),
    RECENT("Recently played", Icons.Rounded.History), PICKS("Quick picks", Icons.Rounded.LibraryMusic),
}

/** A tab's own title bar: its name, large, with what's beside it. */
@Composable
fun TabTitle(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = StowType.largeTitle, color = Stow.colors.text, modifier = Modifier.weight(1f))
        actions()
    }
}

/** A screen further in: back, and its name. */
@Composable
fun BackBar(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    val shell = LocalShell.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = shell.back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = tr("Back"), tint = Stow.colors.accent) }
        Text(plain(title), style = StowType.headline, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
    }
}

// Home

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(bottom: Dp, onUpdate: () -> Unit) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val content by app.home.content.collectAsState()
    val refreshing by app.home.refreshing.collectAsState()
    val error by app.home.error.collectAsState()
    val check by app.updater.check.collectAsState()
    val dismissed by app.prefs.dismissedUpdate.state.collectAsState()
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val refresh: () -> Unit = { scope.launch { app.home.refresh() } }
    LaunchedEffect(Unit) { app.home.refreshIfDue() }
    OnTabTap(Routes.HOME, list, refreshing, refresh)
    PullToRefreshBox(refreshing && content.picks.isNotEmpty(), refresh, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottom)) {
            item(key = "title") {
                TabTitle(tr("Home")) { ModeSwitch(false); IconButton(onClick = { shell.open(Routes.SETTINGS) }) { Icon(Icons.Rounded.Settings, contentDescription = tr("Settings"), tint = Stow.colors.text) } }
            }
            (check as? dev.stow.android.update.Updater.Check.Available)?.release?.takeIf { it.version != dismissed }?.let { release ->
                item(key = "update") { UpdateBanner(release.version, onUpdate, { app.prefs.dismissedUpdate.value = release.version }, appName = "Stow Music") }
            }
            if (content.picks.isEmpty()) item(key = "empty") {
                if (error != null && !refreshing) Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error.orEmpty(), style = StowType.subheadline, color = Stow.colors.secondaryText)
                    Spacer(Modifier.height(12.dp))
                    PillButton(tr("Try again"), null, refresh)
                } else Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Stow.colors.accent) }
            } else item(key = "picks") {
                Header(tr("Quick picks"), if (content.personal && library.artists.isNotEmpty()) tr("From what you listen to and your favorite artists") else if (content.personal) tr("From what you listen to") else tr("Popular now, until you've played a few songs")) {
                    PillButton(tr("Play all"), Icons.Rounded.PlayArrow, { app.player.play(content.picks, source = tr("Quick picks"), from = Routes.SHELF + Shelf.PICKS.name) })
                }
                PickGrid(content.picks) { app.player.play(content.picks, it, tr("Quick picks"), from = Routes.SHELF + Shelf.PICKS.name) }
            }
            if (content.picks.isNotEmpty()) item(key = "artists") {
                Header(tr("Favorite artists"), if (library.artists.isEmpty()) tr("Pick a few to hear more of them") else null, onMore = { shell.open(Routes.FAVORITES) })
                SideRow(88.dp, library.artists.firstOrNull()?.name) { width ->
                    items(library.artists, key = { it.channel ?: it.name }) { ArtistTile(it, width) }
                    item(key = "add") {
                        Column(Modifier.width(width).clickable { shell.open(Routes.FAVORITES) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(width).clip(CircleShape).background(Stow.colors.chip), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, contentDescription = null, tint = Stow.colors.accent) }
                            Text(tr("Add"), style = StowType.footnote, color = Stow.colors.text, modifier = Modifier.padding(top = 7.dp))
                        }
                    }
                }
            }
            items(content.favorites.filter { it.songs.size > 2 }.take(5), key = { "favorite-${it.artist.channel ?: it.artist.name}" }) { theirs ->
                val songs = theirs.songs.take(20)
                val title = tr("Songs by %s", theirs.artist.name)
                Header(title, onMore = { shell.open(Routes.artist(theirs.artist)) })
                Tiles(songs) { app.player.play(songs, it, title, from = Routes.artist(theirs.artist)) }
            }
            val recent = library.songs(library.recent.take(20))
            if (recent.isNotEmpty()) item(key = "again") {
                Header(tr("Listen again"), onMore = { shell.open(Routes.SHELF + Shelf.RECENT.name) })
                Tiles(recent) { app.player.play(recent, it, tr("Listen again"), from = Routes.SHELF + Shelf.RECENT.name) }
            }
            if (library.lists.isNotEmpty()) item(key = "lists") {
                Header(tr("Your playlists"), onMore = { shell.open(Routes.LIBRARY) })
                SideRow(136.dp, library.lists.first().id) { width ->
                    items(library.lists, key = { it.id }) { ListTile(it, width) }
                }
            }
            items(content.rows, key = { "row-${it.seed.id}" }) { row ->
                Header(tr("More like %s", row.seed.artist), row.seed.title, onMore = { shell.open(Routes.similar(row.seed)) })
                Tiles(row.songs) { app.player.play(row.songs, it, tr("More like %s", row.seed.artist), from = Routes.similar(row.seed)) }
            }
            if (content.chart.isNotEmpty()) item(key = "chart") {
                Header(tr("Top songs in Korea"), onMore = { shell.open(Routes.REMOTE + HomeFeed.CHART_KOREA) })
                PickGrid(content.chart.take(40), numbered = true) { app.player.play(content.chart, it, tr("Top songs in Korea"), from = Routes.REMOTE + HomeFeed.CHART_KOREA) }
            }
            if (content.chart.isNotEmpty()) item(key = "global") {
                Row(Modifier.fillMaxWidth().clickable { shell.open(Routes.REMOTE + HomeFeed.CHART_GLOBAL) }.padding(horizontal = 16.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Top songs worldwide"), style = StowType.title3, color = Stow.colors.text, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Stow.colors.secondaryText)
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, detail: String? = null, onMore: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onMore != null) Modifier.clickable(onClick = onMore) else Modifier).padding(start = 16.dp, end = 12.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(plain(title), style = StowType.title2, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(plain(detail), style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
        if (onMore != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = tr("See all"), tint = Stow.colors.secondaryText)
    }
}

/** How much of the next tile or column shows at the edge, to say there's more. */
private val PEEK = 20.dp

/**
 * Tiles side by side, coming to rest with a tile at the start: as many whole ones as fit at [least] wide, and a bit of the next.
 * [first] is the first tile's key: a row nobody has moved stays at its start when a new one comes in before it.
 */
@Composable
private fun SideRow(least: Dp, first: Any?, content: LazyListScope.(width: Dp) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val state = rememberLazyListState()
        val room = maxWidth - 16.dp - PEEK
        val width = room / (room / (least + 16.dp)).toInt().coerceAtLeast(1) - 16.dp
        LaunchedEffect(first) { if (!state.lastScrolledForward && !state.lastScrolledBackward) state.requestScrollToItem(0) }
        // The room after the last tile lets it come to rest like the others. The gap is as wide as the margin, so nothing of the one before shows.
        LazyRow(state = state, contentPadding = PaddingValues(start = 16.dp, end = 16.dp + PEEK), horizontalArrangement = Arrangement.spacedBy(16.dp),
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start)) { content(width) }
    }
}

/** Songs four to a column, the columns side by side and coming to rest at the start: as many as fit, and a bit of the next to say there's more. */
@Composable
private fun PickGrid(songs: List<Song>, numbered: Boolean = false, onPlay: (Song) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 340.dp).toInt().coerceAtLeast(1)
        val width = (maxWidth - 16.dp - PEEK) / columns
        val state = rememberLazyGridState()
        LaunchedEffect(songs.firstOrNull()?.id) { if (!state.lastScrolledForward && !state.lastScrolledBackward) state.requestScrollToItem(0) }
        // A swipe goes one column on, however fast, so that none is skipped.
        val snap = remember(state) {
            val each = SnapLayoutInfoProvider(state, SnapPosition.Start)
            object : SnapLayoutInfoProvider by each { override fun calculateApproachOffset(velocity: Float, decayOffset: Float) = 0f }
        }
        val rows = minOf(4, songs.size)
        LazyHorizontalGrid(GridCells.Fixed(rows), Modifier.fillMaxWidth().height(64.dp * rows), state, contentPadding = PaddingValues(end = 16.dp + PEEK),
            flingBehavior = rememberSnapFlingBehavior(snap)) {
            gridItems(songs, key = { it.id }) { song -> SongRow(song, { onPlay(song) }, Modifier.width(width), number = if (numbered) songs.indexOf(song) + 1 else null) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tiles(songs: List<Song>, onPlay: (Song) -> Unit) {
    val shell = LocalShell.current
    SideRow(136.dp, songs.firstOrNull()?.id) { width ->
        items(songs, key = { it.id }) { song ->
            Column(Modifier.width(width).combinedClickable(onClick = { onPlay(song) }, onLongClick = { shell.menu(song, null) })) {
                Art(song, Modifier.size(width), corner = 10.dp, large = true)
                Spacer(Modifier.height(7.dp))
                Text(plain(song.title), style = StowType.subheadline, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(plain(song.artist), style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ListTile(list: SongList, width: Dp) {
    val shell = LocalShell.current
    val library = LocalLibrary.current
    Column(Modifier.width(width).clickable { shell.open(Routes.LIST + list.id) }) {
        ListArt(library.songs(list.songIds.take(4)), Modifier.size(width))
        Spacer(Modifier.height(7.dp))
        Text(plain(list.name), style = StowType.subheadline, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Format.count(list.songIds.size, "song"), style = StowType.footnote, color = Stow.colors.secondaryText)
    }
}

@Composable
private fun ArtistTile(artist: FavoriteArtist, width: Dp) {
    val shell = LocalShell.current
    Column(Modifier.width(width).clickable { shell.open(Routes.artist(artist)) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Picture(artist.artUrl, Modifier.size(width), corner = width / 2)
        Text(plain(artist.name), style = StowType.footnote, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
    }
}

/** An artist in a list. */
@Composable
private fun ArtistRow(name: String, artUrl: String?, detail: String? = null, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(artUrl, Modifier.size(52.dp), corner = 26.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(plain(name), style = StowType.callout, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(plain(detail), style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

/** The artists you picked, and ones to pick: found by name, or whose songs you have. */
@Composable
fun FavoritesScreen(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val keyboard = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    // Whom you have most of, once under each name.
    val yours = remember(library.songs, library.artists) {
        library.songs(library.stats.entries.sortedByDescending { it.value.plays }.map { it.key } + library.liked).filter { it.artist.isNotEmpty() && !Official.isVersion(it) }
            .distinctBy { it.artist.lowercase() }.filter { song -> library.artists.none { Artists.credits(it.name, song.artist) } }
            .fold(emptyList<Song>()) { all, song -> if (all.size == 12 || all.any { Artists.credits(it.artist, song.artist) }) all else all + song }
    }
    Column(Modifier.fillMaxSize()) {
        BackBar(tr("Favorite artists"))
        SearchField(text, { text = it; if (it.isEmpty()) query = "" }, tr("Find an artist"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { query = text.trim(); keyboard.clearFocus() }
        if (query.isNotEmpty()) FoundArtists(query, rememberLazyListState(), bottom)
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
            items(library.artists, key = { it.channel ?: it.name }) { artist ->
                ArtistRow(artist.name, artist.artUrl, trailing = {
                    IconButton(onClick = { app.home.unfollow(artist) }) { Icon(Icons.Rounded.Favorite, contentDescription = tr("Remove from favorites"), tint = Stow.colors.accent) }
                }) { shell.open(Routes.artist(artist)) }
            }
            if (library.artists.isEmpty()) item(key = "none") { EmptyState(tr("Open an artist and tap Favorite. Home then plays you more of their songs.")) }
            if (yours.isNotEmpty()) {
                item(key = "yours") { SectionHeader(tr("Artists you listen to")) }
                items(yours, key = { "song-${it.id}" }) { song -> ArtistRow(song.artist, song.art) { shell.open(Routes.artist(song)) } }
            }
        }
    }
}

/** The artists with a name. */
@Composable
private fun FoundArtists(name: String, list: androidx.compose.foundation.lazy.LazyListState, bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    // Only the first page: past it come fans' channels.
    val (artists, failure, retry) = once(name, null) { app.youTube.search(name, YouTubeMusic.Kind.CHANNELS).artists }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottom)) {
        items(artists.orEmpty(), key = { it.id }) { channel ->
            val artist = SongTitle.artistOf(channel.name)
            ArtistRow(artist, channel.artUrl, trailing = if (library.artists.any { it.same(channel.id, artist) }) ({ Icon(Icons.Rounded.Favorite, contentDescription = tr("Favorite"), tint = Stow.colors.accent, modifier = Modifier.padding(12.dp)) }) else null) {
                shell.open(Routes.artist(channel))
            }
        }
        if (artists != null && artists.isEmpty()) item { EmptyState(tr("Nothing found")) }
        if (artists == null) end(loading = failure == null, failure, retry, null) {}
    }
}

// Search

/** Official songs and the rest are one answer, told apart here. */
private enum class Found(val label: String) { OFFICIAL("Official"), VERSIONS("Other versions"), ARTISTS("Artists"), LISTS("Playlists") }

@Composable
private fun SearchField(text: String, onText: (String) -> Unit, hint: String, modifier: Modifier = Modifier, field: Modifier = Modifier, onSearch: () -> Unit) {
    Row(modifier.fillMaxWidth().clip(CircleShape).background(Stow.colors.chip).padding(start = 14.dp, end = 4.dp).height(46.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = Stow.colors.secondaryText)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(hint, style = StowType.callout, color = Stow.colors.secondaryText)
            BasicTextField(text, onText, singleLine = true, textStyle = StowType.callout.copy(color = Stow.colors.text), cursorBrush = SolidColor(Stow.colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }), modifier = field.fillMaxWidth())
        }
        if (text.isNotEmpty()) IconButton(onClick = { onText("") }) { Icon(Icons.Rounded.Close, contentDescription = tr("Clear"), tint = Stow.colors.secondaryText) }
    }
}

@Composable
fun SearchScreen(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }
    /** What's searched for (null: still typing). */
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(Found.OFFICIAL) }
    var typing by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    val list = rememberLazyListState()
    fun search(what: String) {
        if (what.isBlank()) return
        text = what
        query = what.trim()
        keyboard.clearFocus()
    }
    LaunchedEffect(Unit) { if (query == null) runCatching { focus.requestFocus() } }
    LaunchedEffect(text, typing) {
        if (!typing || text.isBlank()) { suggestions = emptyList(); return@LaunchedEffect }
        delay(200)
        suggestions = try { app.youTube.suggestions(text.trim()) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    OnTabTap(Routes.SEARCH, list, onRefresh = { runCatching { focus.requestFocus() } })
    Column(Modifier.fillMaxSize()) {
        SearchField(text, { text = it; if (it.isEmpty()) { query = null; runCatching { focus.requestFocus() } } }, tr("Songs, artists, playlists"), Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
            Modifier.focusRequester(focus).onFocusChanged { typing = it.isFocused }) { search(text) }
        val shown = query
        if (typing || shown == null) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
            items(suggestions) { word ->
                Row(Modifier.fillMaxWidth().clickable { search(word) }.padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = Stow.colors.secondaryText, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(plain(word), style = StowType.callout, color = Stow.colors.text)
                }
            }
        } else {
            ChipRow {
                Found.entries.forEach { one -> Chip(tr(one.label), tab == one, { if (tab != one) { tab = one; list.requestScrollToItem(0) } }) }
            }
            val kind = if (tab == Found.LISTS) YouTubeMusic.Kind.LISTS else YouTubeMusic.Kind.SONGS
            if (tab == Found.ARTISTS) FoundArtists(shown, list, bottom)
            else Paged(shown to kind, { app.youTube.search(shown, kind) }, { app.youTube.more(it, search = true) }) { page, loading, failure, retry, more ->
                val songs = remember(page, tab) { page?.songs.orEmpty().filter { (it.official == true) == (tab == Found.OFFICIAL) } }
                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottom)) {
                    if (kind == YouTubeMusic.Kind.SONGS) items(songs, key = { it.id }) { song ->
                        // One song picked from a search goes on with songs like it, not with the search's other versions of it.
                        SongRow(song, { app.player.radio(song) })
                    }
                    if (page != null && kind == YouTubeMusic.Kind.LISTS) items(page.lists, key = { it.id }) { RemoteRow(it) { shell.open(Routes.remote(it)) } }
                    if (page != null && !loading && (if (kind == YouTubeMusic.Kind.SONGS) songs.isEmpty() else page.lists.isEmpty())) item {
                        if (tab == Found.OFFICIAL && page.songs.isNotEmpty()) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            EmptyState(tr("No official version among these."))
                            PillButton(tr("Show other versions"), null, { tab = Found.VERSIONS })
                        } else EmptyState(tr("Nothing found"))
                    }
                    // With few of the kind asked for on a page, the next ones wait to be asked for.
                    end(loading, failure, retry, page?.next, byItself = kind == YouTubeMusic.Kind.LISTS || page == null || page.songs.size < 30 || songs.size * 4 >= page.songs.size, more)
                }
            }
        }
    }
}

@Composable
private fun RemoteRow(list: RemoteList, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(list.artUrl, Modifier.size(56.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(plain(list.title), style = StowType.callout, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plain(listOf(list.byline, list.countText).filter { it.isNotEmpty() }.joinToString(" · ")), style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

/** An answer that comes in pages: the first by itself, the next when the list's end comes up. */
@Composable
private fun Paged(
    key: Any, first: suspend () -> MusicPage, next: suspend (String) -> MusicPage,
    content: @Composable (page: MusicPage?, loading: Boolean, failure: String?, retry: () -> Unit, more: () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var page by remember(key) { mutableStateOf<MusicPage?>(null) }
    var loading by remember(key) { mutableStateOf(true) }
    var failure by remember(key) { mutableStateOf<String?>(null) }
    var attempt by remember(key) { mutableStateOf(0) }
    suspend fun load(read: suspend () -> MusicPage) {
        loading = true
        failure = null
        try {
            val new = read()
            val old = page
            page = if (old == null) new else old.copy(songs = (old.songs + new.songs).distinctBy { it.id }, lists = (old.lists + new.lists).distinctBy { it.id },
                next = new.next?.takeIf { it != old.next && (new.songs.isNotEmpty() || new.lists.isNotEmpty()) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = why(e)
        }
        loading = false
    }
    LaunchedEffect(key, attempt) { if (page == null) load(first) }
    content(page, loading, failure, { if (page == null) attempt++ else page?.next?.let { scope.launch { load { next(it) } } } }) {
        val token = page?.next
        if (!loading && failure == null && token != null) scope.launch { load { next(token) } }
    }
}

fun why(e: Exception): String = if (e is java.net.UnknownHostException) tr("No connection.") else e.message ?: tr("Something went wrong.")

/** A list's end: the next page on its way, why it isn't, or nothing. */
private fun LazyListScope.end(loading: Boolean, failure: String?, retry: () -> Unit, next: String?, byItself: Boolean = true, more: () -> Unit) {
    if (failure != null) item(key = "failure") {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(failure, style = StowType.subheadline, color = Stow.colors.secondaryText)
            Spacer(Modifier.height(10.dp))
            PillButton(tr("Try again"), null, retry)
        }
    } else if (!loading && next != null && !byItself) item(key = "more") {
        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { PillButton(tr("Show more"), null, more) }
    } else if (loading || next != null) item(key = "end-$next") {
        LaunchedEffect(next) { more() }
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), color = Stow.colors.accent, strokeWidth = 2.5.dp) }
    }
}

// Library

@Composable
fun LibraryScreen(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    var naming by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    OnTabTap(Routes.LIBRARY, list)
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottom)) {
        item(key = "title") {
            TabTitle(tr("Library")) { ModeSwitch(false); IconButton(onClick = { shell.open(Routes.SETTINGS) }) { Icon(Icons.Rounded.Settings, contentDescription = tr("Settings"), tint = Stow.colors.text) } }
        }
        items(listOf(Shelf.LIKED, Shelf.DOWNLOADS, Shelf.RECENT, null), key = { it?.name ?: "artists" }) { shelf ->
            val count = when (shelf) { Shelf.LIKED -> library.liked.size; Shelf.DOWNLOADS -> library.downloaded.size; null -> library.artists.size; else -> library.recent.size }
            Row(Modifier.fillMaxWidth().clickable { shell.open(if (shelf == null) Routes.FAVORITES else Routes.SHELF + shelf.name) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(Stow.colors.chip), contentAlignment = Alignment.Center) {
                    Icon(shelf?.icon ?: Icons.Rounded.Person, contentDescription = null, tint = Stow.colors.accent)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr(shelf?.title ?: "Favorite artists"), style = StowType.callout, fontWeight = FontWeight.Medium, color = Stow.colors.text)
                    Text(Format.count(count, if (shelf == null) "artist" else "song"), style = StowType.footnote, color = Stow.colors.secondaryText)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Stow.colors.secondaryText)
            }
        }
        item(key = "playlists") {
            SectionHeader(tr("Playlists")) {
                TextButton(onClick = { naming = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = Stow.colors.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("New playlist"), color = Stow.colors.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        items(library.lists, key = { it.id }) { mine ->
            Row(Modifier.animateItem().fillMaxWidth().clickable { shell.open(Routes.LIST + mine.id) }.padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                ListArt(library.songs(mine.songIds.take(4)), Modifier.size(56.dp), corner = 8.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(plain(mine.name), style = StowType.callout, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Format.count(mine.songIds.size, "song"), style = StowType.footnote, color = Stow.colors.secondaryText)
                }
            }
        }
        item(key = "import") {
            Row(Modifier.fillMaxWidth().clickable { shell.open(Routes.IMPORT) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = Stow.colors.accent, modifier = Modifier.padding(horizontal = 14.dp).size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(tr("Import from YouTube Music"), style = StowType.callout, fontWeight = FontWeight.Medium, color = Stow.colors.text)
                    Text(tr("Your playlists and liked songs, once"), style = StowType.footnote, color = Stow.colors.secondaryText)
                }
            }
        }
    }
    if (naming) NameDialog(tr("New playlist"), "", { naming = false }) { app.library.newList(it); naming = false }
}

/** A list of songs' head: its cover, name, and what's done with all of it. */
@Composable
private fun ListHead(name: String, songs: List<Song>, detail: String, from: String, extra: @Composable () -> Unit = {}) {
    val app = LocalMusic.current
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ListArt(songs.take(4), Modifier.padding(top = 8.dp).size(190.dp), corner = 14.dp)
        Spacer(Modifier.height(14.dp))
        Text(plain(name), style = StowType.title2, color = Stow.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
        Text(plain(detail), style = StowType.footnote, color = Stow.colors.secondaryText, modifier = Modifier.padding(top = 3.dp))
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton(tr("Play"), Icons.Rounded.PlayArrow, { app.player.play(songs, source = name, from = from) }, filled = true)
            PillButton(tr("Shuffle"), Icons.Rounded.Shuffle, { app.player.play(songs, source = name, shuffle = true, from = from) })
            extra()
        }
    }
}

private fun detail(songs: List<Song>): String =
    listOf(Format.count(songs.size, "song"), Format.minutes(songs.sumOf { it.durationMs } / 1000)).joinToString(" · ")

/** Downloads what isn't yet, or takes the downloads away. */
@Composable
private fun DownloadAll(songs: List<Song>) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val left = songs.filter { library.downloads[it.id]?.state.let { state -> state == null || state == DownloadState.FAILED } }
    val waiting = songs.count { library.downloads[it.id]?.state == DownloadState.QUEUED }
    var asking by remember { mutableStateOf(false) }
    Box(Modifier.size(42.dp).clip(CircleShape).background(Stow.colors.chip).clickable {
        if (left.isNotEmpty()) { app.downloads.download(left); shell.notify(downloadMessage(app, left.size)) } else asking = true
    }, contentAlignment = Alignment.Center) {
        if (left.isEmpty() && waiting > 0) CircularProgressIndicator({ 1f - waiting.toFloat() / songs.size }, Modifier.size(22.dp), color = Stow.colors.accent, trackColor = Stow.colors.divider, strokeWidth = 2.5.dp)
        else Icon(if (left.isEmpty()) Icons.Rounded.DownloadDone else Icons.Rounded.Download, contentDescription = if (left.isEmpty()) tr("Downloaded") else tr("Download all"), tint = if (left.isEmpty()) Stow.colors.accent else Stow.colors.text)
    }
    // Stopping keeps what's here already.
    if (asking && waiting > 0) Confirm(tr("Stop downloading?"), tr("Songs already downloaded stay."), tr("Stop"), { asking = false }) {
        app.downloads.remove(songs.map { it.id }.filter { library.downloads[it]?.state == DownloadState.QUEUED })
    }
    else if (asking) Confirm(tr("Remove these downloads?"), tr("The songs stay in the playlist and play from YouTube."), tr("Remove"), { asking = false }) {
        app.downloads.remove(songs.map { it.id })
    }
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(action, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } })
}

/** A playlist of yours. */
@Composable
fun ListScreen(id: String, bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val mine = library.lists.firstOrNull { it.id == id }
    var more by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    // Deleted: nothing to show, and the way back is on its way.
    if (mine == null) return
    val songs = library.songs(mine.songIds)
    Column(Modifier.fillMaxSize()) {
        BackBar("") { IconButton(onClick = { more = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = tr("More"), tint = Stow.colors.text) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
            item(key = "head") { ListHead(mine.name, songs, detail(songs), Routes.LIST + id) { if (songs.isNotEmpty()) DownloadAll(songs) } }
            if (songs.isEmpty()) item { EmptyState(tr("Add songs from their ⋮ menu.")) }
            items(songs, key = { it.id }) { song -> SongRow(song, { app.player.play(songs, song, mine.name, from = Routes.LIST + id) }, Modifier.animateItem(), mine) }
        }
    }
    if (more) Sheet({ more = false }) { close ->
        SheetRow(Icons.Rounded.Edit, tr("Rename")) { renaming = true; close() }
        SheetRow(Icons.AutoMirrored.Rounded.PlaylistAdd, tr("Add to another playlist")) { close(); shell.addToList(songs) }
        SheetRow(Icons.Rounded.Delete, tr("Delete playlist"), accent = true) { deleting = true; close() }
    }
    if (renaming) NameDialog(tr("Rename"), mine.name, { renaming = false }) { app.library.rename(id, it); renaming = false }
    if (deleting) Confirm(tr("Delete %s?", mine.name), tr("Its songs' likes and downloads stay."), tr("Delete"), { deleting = false }) { shell.back(); app.library.deleteList(id) }
}

/** Liked songs, downloads, or what was played. */
@Composable
fun ShelfScreen(shelf: Shelf, bottom: Dp) {
    val app = LocalMusic.current
    val library = LocalLibrary.current
    val picks by app.home.content.collectAsState()
    val held by app.downloads.held.collectAsState()
    val songs = when (shelf) {
        Shelf.LIKED -> library.songs(library.liked)
        Shelf.DOWNLOADS -> library.songs(library.downloaded)
        Shelf.RECENT -> library.songs(library.recent)
        Shelf.PICKS -> picks.picks
    }
    val waiting = if (shelf == Shelf.DOWNLOADS) library.downloads.filterValues { it.state != DownloadState.DONE }.entries.sortedBy { it.value.at }.mapNotNull { library.songs[it.key] } else emptyList()
    val title = tr(shelf.title)
    Column(Modifier.fillMaxSize()) {
        BackBar("")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
            if (songs.isNotEmpty()) item(key = "head") { ListHead(title, songs, detail(songs), Routes.SHELF + shelf.name) { if (shelf == Shelf.LIKED) DownloadAll(songs) } }
            if (songs.isEmpty() && waiting.isEmpty()) item {
                EmptyState(when (shelf) {
                    Shelf.LIKED -> tr("Songs you give a heart are here.")
                    Shelf.DOWNLOADS -> tr("Downloaded songs play without a connection. Download one from its ⋮ menu.")
                    else -> tr("What you play is here.")
                })
            }
            if (waiting.isNotEmpty()) {
                item(key = "waiting") {
                    SectionHeader(tr("Waiting to download"))
                    if (held) Text(tr("YouTube asked to slow down. The rest continues by itself in about 10 minutes."), style = StowType.footnote, color = Stow.colors.secondaryText,
                                   modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp))
                }
                items(waiting, key = { "waiting-${it.id}" }) { song -> WaitingRow(song) }
                if (songs.isNotEmpty()) item(key = "done") { SectionHeader(tr("Downloaded")) }
            }
            itemsIndexed(songs, key = { _, song -> song.id }) { _, song -> SongRow(song, { app.player.play(songs, song, title, from = Routes.SHELF + shelf.name) }, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun WaitingRow(song: Song) {
    val app = LocalMusic.current
    val library = LocalLibrary.current
    val progress by app.downloads.progress.collectAsState()
    val failed = library.downloads[song.id]?.state == DownloadState.FAILED
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(song, Modifier.size(44.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(plain(song.title), style = StowType.subheadline, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (failed) tr("Couldn't download") else if (progress?.first == song.id) "${((progress?.second ?: 0f) * 100).toInt()}%" else tr("Waiting"),
                 style = StowType.footnote, color = if (failed) Stow.colors.accent else Stow.colors.secondaryText)
        }
        if (failed) TextButton(onClick = { app.downloads.download(listOf(song)) }) { Text(tr("Try again"), color = Stow.colors.accent) }
        IconButton(onClick = { app.downloads.remove(listOf(song.id)) }) { Icon(Icons.Rounded.Close, contentDescription = tr("Cancel download"), tint = Stow.colors.secondaryText) }
    }
}

/** A playlist on YouTube, before it's yours. */
@Composable
fun RemoteScreen(id: String, bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val scope = rememberCoroutineScope()
    val saved = library.lists.firstOrNull { it.sourceId == id }
    var saving by remember { mutableStateOf(false) }
    Paged(id, { app.youTube.list(id) }, { app.youTube.more(it, search = false) }) { page, loading, failure, retry, more ->
        val songs = page?.songs.orEmpty()
        val title = page?.title ?: tr("Playlist")
        Column(Modifier.fillMaxSize()) {
            BackBar("")
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
                if (songs.isNotEmpty()) item(key = "head") {
                    ListHead(title, songs, if (page?.next == null) detail(songs) else tr("%s and more", Format.count(songs.size, "song")), Routes.REMOTE + id) {
                        PillButton(if (saved != null) tr("Saved") else if (saving) tr("Saving…") else tr("Save"), if (saved != null) Icons.Rounded.DownloadDone else Icons.Rounded.Add, {
                            if (saved != null) shell.open(Routes.LIST + saved.id)
                            else if (!saving) scope.launch {
                                saving = true
                                try {
                                    // All of it, not just the part on screen.
                                    app.library.import(title, id, app.youTube.wholeList(id).songs)
                                    shell.notify(tr("Saved to your library"))
                                } catch (e: CancellationException) { throw e } catch (e: Exception) { shell.notify(e.message ?: tr("Something went wrong.")) } finally { saving = false }
                            }
                        })
                    }
                }
                itemsIndexed(songs, key = { _, song -> song.id }) { i, song ->
                    SongRow(song, { app.player.play(songs, song, title, from = Routes.REMOTE + id) }, number = if (id == HomeFeed.CHART_KOREA || id == HomeFeed.CHART_GLOBAL) i + 1 else null)
                }
                if (page != null && songs.isEmpty() && !loading) item { EmptyState(tr("There are no songs in it.")) }
                end(loading, failure, retry, page?.next, more = more)
            }
        }
    }
}

/** What's read once for a screen: null until it's here, and why it isn't. */
@Composable
private fun <T> once(key: Any, known: T?, read: suspend () -> T): Triple<T?, String?, () -> Unit> {
    var value by remember(key) { mutableStateOf(known) }
    var failure by remember(key) { mutableStateOf<String?>(null) }
    var attempt by remember(key) { mutableStateOf(0) }
    LaunchedEffect(key, attempt) {
        if (value != null) return@LaunchedEffect
        failure = null
        try { value = read() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = why(e) }
    }
    return Triple(value, failure) { attempt++ }
}

/** The artist of `song`, or whose `channel` it is: their songs, albums and singles, and what of theirs is kept here (that part without a connection too). */
@Composable
fun ArtistScreen(song: Song, bottom: Dp, channel: Channel? = null) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val (page, failure, retry) = once(channel?.id ?: song.id, app.artists.known(song, channel)) { app.artists.page(song, channel) }
    val name = page?.name ?: song.artist
    val from = channel?.let(Routes::artist) ?: Routes.artist(song)
    val favorite = library.artists.firstOrNull { it.same(page?.channel ?: channel?.id, name) }
    val kept = remember(library, name) { library.kept { Artists.credits(it, name) || Artists.credits(it, song.artist) } }
    Column(Modifier.fillMaxSize()) {
        BackBar("")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
            item(key = "head") {
                Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Picture(page?.artUrl ?: channel?.artUrl, Modifier.padding(top = 8.dp).size(170.dp), corner = 85.dp)
                    Spacer(Modifier.height(14.dp))
                    Text(plain(name), style = StowType.title2, color = Stow.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
                    val songs = page?.songs ?: kept
                    if (songs.isNotEmpty()) Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(tr("Play"), Icons.Rounded.PlayArrow, { app.player.play(songs, source = name, from = from) }, filled = true)
                        PillButton(tr("Shuffle"), Icons.Rounded.Shuffle, { app.player.play(songs, source = name, shuffle = true, from = from) })
                    }
                    if (page != null || favorite != null) Box(Modifier.padding(top = 10.dp)) {
                        PillButton(if (favorite != null) tr("In your favorites") else tr("Favorite"), if (favorite != null) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, {
                            if (favorite != null) app.home.unfollow(favorite)
                            else if (page != null) {
                                app.home.follow(FavoriteArtist(name, page.channel, page.artUrl ?: channel?.artUrl, if (channel == null) song.id else page.songs.firstOrNull()?.id.orEmpty()), page.songs)
                                shell.notify(tr("You'll hear more of %s on Home", name))
                            }
                        }, iconTint = if (favorite != null) Stow.colors.accent else null)
                    }
                }
            }
            page?.album?.let { album ->
                item(key = "album") {
                    Header(tr("The album"), song.title)
                    RemoteRow(album) { shell.open(Routes.remote(album)) }
                }
            }
            if (page != null && page.songs.isNotEmpty()) item(key = "songs") {
                Header(tr("Songs"))
                PickGrid(page.songs) { app.player.play(page.songs, it, name, from = from) }
            }
            if (page != null && page.releases.isNotEmpty()) item(key = "releases") {
                Header(tr("Albums and singles"))
                SideRow(136.dp, page.releases.first().id) { width ->
                    items(page.releases, key = { it.id }) { release ->
                        Column(Modifier.width(width).clickable { shell.open(Routes.remote(release)) }) {
                            Picture(release.artUrl, Modifier.size(width), corner = 10.dp)
                            Spacer(Modifier.height(7.dp))
                            Text(plain(release.title), style = StowType.subheadline, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // "Artist · Album": whose it is is said above.
                            Text(plain(release.byline.substringAfterLast(" · ")), style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (page != null && page.versions.isNotEmpty()) item(key = "versions") {
                Header(tr("Other versions"), tr("Covers, remixes, stages and lyric videos"))
                PickGrid(page.versions) { app.player.play(page.versions, it, name, from = from) }
            }
            if (page == null) end(loading = failure == null, failure, retry, null) {}
            if (kept.isNotEmpty()) {
                item(key = "kept") { Header(tr("In your library")) }
                items(kept, key = { "kept-${it.id}" }) { mine -> SongRow(mine, { app.player.play(kept, mine, name, from = from) }) }
            }
        }
    }
}

/** Songs like one song: YouTube's mix for it. */
@Composable
fun SimilarScreen(song: Song, bottom: Dp) {
    val app = LocalMusic.current
    val (songs, failure, retry) = once(song.id, null) { app.artists.like(song) }
    val title = tr("More like %s", song.artist.ifEmpty { song.title })
    val from = Routes.similar(song)
    Column(Modifier.fillMaxSize()) {
        BackBar("")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
            if (!songs.isNullOrEmpty()) item(key = "head") { ListHead(title, songs, song.title, from) }
            items(songs.orEmpty(), key = { it.id }) { one -> SongRow(one, { app.player.play(songs.orEmpty(), one, title, from = from) }) }
            if (songs != null && songs.isEmpty()) item { EmptyState(tr("Nothing found")) }
            if (songs == null) end(loading = failure == null, failure, retry, null) {}
        }
    }
}
