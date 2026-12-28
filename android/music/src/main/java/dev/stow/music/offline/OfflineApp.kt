package dev.stow.music.offline

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.stow.android.i18n.Strings
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Format
import dev.stow.android.ui.Motion
import dev.stow.android.ui.PillButton
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowType
import dev.stow.android.ui.Text
import dev.stow.music.library.Song
import dev.stow.music.ui.AddToListSheet
import dev.stow.music.ui.Art
import dev.stow.music.ui.Confirm
import dev.stow.music.ui.ListArt
import dev.stow.music.ui.LocalLibrary
import dev.stow.music.ui.LocalMusic
import dev.stow.music.ui.LocalShell
import dev.stow.music.ui.NameDialog
import dev.stow.music.ui.PlayerPage
import dev.stow.music.ui.karaokeNews
import dev.stow.music.ui.PlayerSheetState
import dev.stow.music.ui.Routes
import dev.stow.music.ui.SettingsScreen
import dev.stow.music.ui.Shelf
import dev.stow.music.ui.Shell
import dev.stow.music.ui.plain
import kotlinx.coroutines.launch

/** The offline mode's screens. */
object Offline {
    const val MAIN = "offline"
    const val SEARCH = "offline/search"
    const val LIST = "offline/list/"
    const val AUTO = "offline/auto/"
    const val ARTIST = "offline/artist?name="
    fun artist(name: String) = ARTIST + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
}

private enum class OfflineTab(val label: String) { FAVORITES("Favorites"), PLAYLISTS("Playlists"), TRACKS("Tracks"), ARTISTS("Artists") }

/**
 * The downloaded songs, laid out as Galaxy phones' own music app does: tabs along the top, lists on a
 * rounded panel, a small player floating over them. Nothing here asks YouTube for anything.
 * `first`: said as it opens. `goOnline`: to a screen that's only there, or as it was left.
 */
@Composable
fun OfflineApp(dark: Boolean, sheet: PlayerSheetState, first: String?, goOnline: (String?) -> Unit, onUpdate: () -> Unit) = OneUiTheme(dark) {
    val app = LocalMusic.current
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val picking = remember { Picking() }
    var adding by remember { mutableStateOf<List<Song>?>(null) }
    val notify: (String) -> Unit = { text -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(text) } }
    val online by rememberUpdatedState(goOnline)
    val shell = remember(nav) {
        Shell(menu = { _, _ -> }, addToList = { adding = it }, notify = notify, karaoke = { song -> app.player.bring(song); sheet.page = PlayerPage.KARAOKE; sheet.settle(true) }, open = { route ->
            if (sheet.open) sheet.settle(false)
            picking.stop()
            when {
                route.startsWith(Offline.MAIN) || route == Routes.SETTINGS -> nav.navigate(route) { launchSingleTop = true }
                else -> online(route)
            }
        }, back = { nav.popBackStack() })
    }
    LaunchedEffect(Unit) { first?.let(notify) }
    LaunchedEffect(Unit) { app.player.messages.collect { notify(it) } }
    LaunchedEffect(Unit) { app.karaoke.news.collect { karaokeNews(it, app, sheet, snackbar, shell.karaoke) } }
    CompositionLocalProvider(LocalShell provides shell, LocalPicking provides picking) {
        val current by app.player.current.collectAsState()
        val song = current?.let(LocalLibrary.current.songs::get)
        var barHeight by remember { mutableStateOf(0.dp) }
        val density = LocalDensity.current
        Box(Modifier.fillMaxSize().background(Stow.colors.background)) {
            NavHost(nav, Offline.MAIN, enterTransition = { fadeIn(Motion.fade()) }, exitTransition = { fadeOut(Motion.fade()) }) {
                composable(Offline.MAIN) { MainScreen(barHeight) }
                composable(Offline.SEARCH) { FindScreen(barHeight) }
                composable(Offline.LIST + "{id}") { MyListScreen(it.arguments?.getString("id").orEmpty(), barHeight) }
                composable(Offline.AUTO + "{id}") { AutoListScreen(AutoList.valueOf(it.arguments?.getString("id").orEmpty()), barHeight) }
                composable(Offline.ARTIST + "{name}", listOf(navArgument("name") { defaultValue = "" })) { ArtistSongsScreen(it.arguments?.getString("name").orEmpty(), barHeight) }
                composable(Routes.SETTINGS) { SettingsScreen(barHeight, onUpdate) }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { barHeight = with(density) { it.height.toDp() } }) {
                if (picking.on) PickingActions(picking)
                else AnimatedVisibility(song != null, enter = expandVertically(Motion.enter()) + fadeIn(), exit = shrinkVertically(Motion.exit()) + fadeOut()) {
                    song?.let { FloatingPlayer(it, sheet, { sheet.page = PlayerPage.QUEUE; sheet.settle(true) }, Modifier.navigationBarsPadding()) }
                }
                if (song == null && !picking.on) Spacer(Modifier.navigationBarsPadding())
            }
            // Ticking songs ends with back, or by going to another screen.
            BackHandler(picking.on && !sheet.open) { picking.stop() }
            val route = nav.currentBackStackEntryAsState().value?.destination?.route
            LaunchedEffect(route) { picking.stop() }
            song?.let { OfflinePlayer(it, sheet) }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = barHeight + 4.dp))
            adding?.let { songs -> AddToListSheet(songs) { adding = null } }
        }
    }
}

/** Tabs, and the list each one is. */
@Composable
private fun MainScreen(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val picking = LocalPicking.current
    val library = LocalLibrary.current
    val scope = rememberCoroutineScope()
    val asked by app.prefs.offlineTab.state.collectAsState()
    val tabs = OfflineTab.entries
    val pager = rememberPagerState(asked.coerceIn(tabs.indices)) { tabs.size }
    LaunchedEffect(asked) { if (pager.settledPage != asked) pager.scrollToPage(asked.coerceIn(tabs.indices)) }
    LaunchedEffect(pager.settledPage) { app.prefs.offlineTab.value = pager.settledPage }
    val songs = remember(library.downloads, library.songs) { OnPhone.songs(library) }
    val favorites = remember(library.downloads, library.songs, library.liked) { OnPhone.favorites(library) }
    val tracks = rememberLazyListState()
    val liked = rememberLazyListState()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (picking.on) PickingBar(picking)
        else Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 6.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(plain("Stow Music"), style = OneType.title, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            ModeSwitch(true)
            IconButton(onClick = { shell.open(Offline.SEARCH) }) { Icon(Icons.Rounded.Search, contentDescription = tr("Search"), tint = Stow.colors.text) }
            More(listOfNotNull(
                (tr("Select") to { picking.start(if (pager.currentPage == OfflineTab.FAVORITES.ordinal) favorites else OnPhone.sorted(library, songs, app.prefs.offlineOrder.value, Strings.locale), null) })
                    .takeIf { songs.isNotEmpty() && (pager.currentPage == OfflineTab.TRACKS.ordinal || pager.currentPage == OfflineTab.FAVORITES.ordinal && favorites.isNotEmpty()) },
                tr("Settings") to { shell.open(Routes.SETTINGS) },
            ))
        }
        if (!picking.on) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            tabs.forEachIndexed { i, tab ->
                val on = pager.targetPage == i
                Column(Modifier.clip(RoundedCornerShape(14.dp)).selectable(on, role = Role.Tab) {
                    scope.launch {
                        if (pager.currentPage != i) pager.animateScrollToPage(i)
                        else if (tab == OfflineTab.TRACKS) tracks.animateScrollToItem(0) else if (tab == OfflineTab.FAVORITES) liked.animateScrollToItem(0)
                    }
                }.padding(horizontal = 11.dp, vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tab.label, style = OneType.tab, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Stow.colors.text else Stow.colors.secondaryText, maxLines = 1)
                    Box(Modifier.padding(top = 4.dp).size(width = 22.dp, height = 2.5.dp).clip(CircleShape).background(if (on) Stow.colors.text else Color.Transparent))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Panel {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !picking.on, beyondViewportPageCount = 1) { at ->
                when (tabs[at]) {
                    OfflineTab.FAVORITES -> TrackList(favorites, tr("Favorites"), Routes.SHELF + Shelf.LIKED.name, bottom, empty = tr("Downloaded songs you give a heart are here."), state = liked)
                    OfflineTab.PLAYLISTS -> Playlists(bottom)
                    OfflineTab.TRACKS -> if (songs.isEmpty()) NoSongs() else TrackList(songs, tr("Tracks"), Routes.SHELF + Shelf.DOWNLOADS.name, bottom, sorting = true, empty = "", state = tracks)
                    OfflineTab.ARTISTS -> if (songs.isEmpty()) NoSongs() else Artists(songs, bottom)
                }
            }
        }
    }
}

/** The rounded sheet lists are on. */
@Composable
private fun Panel(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = PANEL, topEnd = PANEL)).background(Stow.colors.raised)) { content() }
}

@Composable
private fun More(choices: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = tr("More"), tint = Stow.colors.text) }
        OneMenu(open, { open = false }, choices)
    }
}

/** Nothing downloaded yet, and where that's done. */
@Composable
private fun NoSongs() {
    val shell = LocalShell.current
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Nothing(tr("No songs on this phone yet. The ones you download in the online mode are here."))
        PillButton(tr("Go online"), null, { shell.open(Routes.HOME) }, filled = true)
    }
}

@Composable
private fun Playlists(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    var naming by remember { mutableStateOf(false) }
    val mine = remember(library.lists, library.downloads) { OnPhone.lists(library) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 10.dp, bottom = bottom + 12.dp)) {
        items(AutoList.entries, key = { it.name }) { list ->
            val songs = remember(library, list) { OnPhone.auto(library, list) }
            Row(Modifier.fillMaxWidth().clickable { shell.open(Offline.AUTO + list.name) }.padding(horizontal = 20.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Stow.colors.chip), contentAlignment = Alignment.Center) { Icon(list.icon, contentDescription = null, tint = Stow.colors.accent, modifier = Modifier.size(26.dp)) }
                Spacer(Modifier.width(16.dp))
                Named(tr(list.title), Format.count(songs.size, "track"))
            }
        }
        item(key = "mine") {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("My playlists"), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Stow.colors.secondaryText, modifier = Modifier.weight(1f))
                IconButton(onClick = { naming = true }) { Icon(Icons.Rounded.Add, contentDescription = tr("New playlist"), tint = Stow.colors.text) }
            }
        }
        if (mine.isEmpty()) item(key = "none") { Text(tr("Your playlists with downloaded songs are here."), style = StowType.subheadline, color = Stow.colors.secondaryText, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)) }
        items(mine, key = { it.id }) { list ->
            val songs = remember(library.downloads, list) { OnPhone.songs(library, list.songIds) }
            Row(Modifier.animateItem().fillMaxWidth().clickable { shell.open(Offline.LIST + list.id) }.padding(horizontal = 20.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                ListArt(songs.take(4), Modifier.size(56.dp), corner = 14.dp)
                Spacer(Modifier.width(16.dp))
                Named(list.name, Format.count(songs.size, "track"))
            }
        }
    }
    if (naming) NameDialog(tr("New playlist"), "", { naming = false }) { app.library.newList(it); naming = false }
}

private val AutoList.icon: ImageVector get() = when (this) { AutoList.ADDED -> Icons.Rounded.LibraryAdd; AutoList.PLAYED -> Icons.Rounded.History; AutoList.MOST -> Icons.Rounded.Whatshot }

@Composable
private fun Named(name: String, detail: String) {
    Column {
        Text(plain(name), style = OneType.row, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(plain(detail), style = OneType.detail, color = Stow.colors.secondaryText, maxLines = 1)
    }
}

@Composable
private fun Artists(songs: List<Song>, bottom: Dp) {
    val shell = LocalShell.current
    val locale = Strings.locale
    val artists = remember(songs, locale) { OnPhone.artists(songs, locale) }
    LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = bottom + 16.dp),
                     horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        items(artists, key = { it.name.lowercase() }) { artist ->
            Column(Modifier.clip(RoundedCornerShape(20.dp)).clickable { shell.open(Offline.artist(artist.name)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Art(artist.songs.first(), Modifier.fillMaxWidth().aspectRatio(1f), corner = 20.dp)
                Text(plain(artist.name.ifEmpty { tr("Unknown artist") }), style = StowType.subheadline, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp))
                Text(plain(Format.count(artist.songs.size, "track")), style = OneType.detail, color = Stow.colors.secondaryText, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
    }
}

/** A screen further in: its cover and name over its songs. `from`: where they are in the online mode, for its player. */
@Composable
private fun Inside(name: String, songs: List<Song>, from: String?, bottom: Dp, list: dev.stow.music.library.SongList? = null, empty: String, menu: List<Pair<String, () -> Unit>> = emptyList()) {
    val shell = LocalShell.current
    val picking = LocalPicking.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (picking.on) PickingBar(picking)
        else Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = shell.back) { Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, contentDescription = tr("Back"), tint = Stow.colors.text, modifier = Modifier.padding(start = 6.dp).size(20.dp)) }
            Spacer(Modifier.weight(1f))
            More(listOfNotNull((tr("Select") to { picking.start(songs, list) }).takeIf { songs.isNotEmpty() }) + menu)
        }
        Panel {
            TrackList(songs, name, from, bottom, list = list, empty = empty) {
                Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ListArt(songs.take(4), Modifier.size(116.dp), corner = 20.dp)
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text(plain(name), style = OneType.title, color = Stow.colors.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(plain(Format.minutes(songs.sumOf { it.durationMs } / 1000)), style = StowType.subheadline, color = Stow.colors.secondaryText, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MyListScreen(id: String, bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val list = library.lists.firstOrNull { it.id == id } ?: return
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val songs = remember(list, library.downloads) { OnPhone.songs(library, list.songIds) }
    Inside(list.name, songs, Routes.LIST + id, bottom, list, tr("Nothing here yet. Hold a song under Tracks, then tap Add."),
        listOf(tr("Rename") to { renaming = true }, tr("Delete playlist") to { deleting = true }))
    if (renaming) NameDialog(tr("Rename"), list.name, { renaming = false }) { app.library.rename(id, it); renaming = false }
    // It's the same playlist as online's, with songs that may not show here.
    if (deleting) Confirm(tr("Delete %s?", list.name), tr("It goes from the online mode too. Its songs' likes and downloads stay."), tr("Delete"), { deleting = false }) { shell.back(); app.library.deleteList(id) }
}

@Composable
private fun AutoListScreen(auto: AutoList, bottom: Dp) {
    val library = LocalLibrary.current
    val songs = remember(library.downloads, library.recent, library.stats, auto) { OnPhone.auto(library, auto) }
    Inside(tr(auto.title), songs, Routes.SHELF + (if (auto == AutoList.PLAYED) Shelf.RECENT else Shelf.DOWNLOADS).name, bottom, empty = tr("What you play is here."))
}

@Composable
private fun ArtistSongsScreen(name: String, bottom: Dp) {
    val library = LocalLibrary.current
    val songs = remember(library.downloads, library.songs, name) { OnPhone.artists(OnPhone.byArtist(OnPhone.songs(library), name), Strings.locale).flatMap { it.songs } }
    Inside(name.ifEmpty { tr("Unknown artist") }, songs, songs.firstOrNull()?.let(Routes::artist), bottom, empty = tr("Nothing left here."))
}

/** Among what's on the phone, as it's typed. */
@Composable
private fun FindScreen(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val picking = LocalPicking.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { if (text.isEmpty()) runCatching { focus.requestFocus() } }
    val all = remember(library.downloads, library.songs) { OnPhone.songs(library) }
    val songs = remember(all, text) { OnPhone.search(all, text) }
    val artists = remember(all, text) { OnPhone.searchArtists(all, text, Strings.locale) }
    val lists = remember(library.lists, library.downloads, text) { OnPhone.lists(library).filter { OnPhone.matches(it.name, text) } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (picking.on) PickingBar(picking)
        else Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = shell.back) { Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, contentDescription = tr("Back"), tint = Stow.colors.text, modifier = Modifier.padding(start = 6.dp).size(20.dp)) }
            Row(Modifier.weight(1f).height(46.dp).clip(CircleShape).background(Stow.colors.chip).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text(tr("Search songs on this phone"), style = OneType.row, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), textStyle = OneType.row.copy(color = Stow.colors.text), singleLine = true,
                        cursorBrush = SolidColor(Stow.colors.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard.clearFocus() }))
                }
                if (text.isNotEmpty()) IconButton(onClick = { text = ""; focus.requestFocus() }) { Icon(Icons.Rounded.Close, contentDescription = tr("Clear"), tint = Stow.colors.secondaryText, modifier = Modifier.size(20.dp)) }
            }
        }
        Panel {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = bottom + 12.dp)) {
                if (text.isNotBlank() && songs.isEmpty() && artists.isEmpty() && lists.isEmpty()) item(key = "none") { Nothing(tr("Nothing found")) }
                if (artists.isNotEmpty() && !picking.on) {
                    item(key = "artists") { Section(tr("Artists")) }
                    items(artists, key = { "artist-${it.name.lowercase()}" }) { artist ->
                        Row(Modifier.fillMaxWidth().clickable { keyboard.clearFocus(); shell.open(Offline.artist(artist.name)) }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Art(artist.songs.first(), Modifier.size(46.dp), corner = 23.dp)
                            Spacer(Modifier.width(16.dp))
                            Named(artist.name, Format.count(artist.songs.size, "track"))
                        }
                    }
                }
                if (lists.isNotEmpty() && !picking.on) {
                    item(key = "lists") { Section(tr("Playlists")) }
                    items(lists, key = { "list-${it.id}" }) { list ->
                        val theirs = OnPhone.songs(library, list.songIds)
                        Row(Modifier.fillMaxWidth().clickable { keyboard.clearFocus(); shell.open(Offline.LIST + list.id) }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ListArt(theirs.take(4), Modifier.size(46.dp), corner = 11.dp)
                            Spacer(Modifier.width(16.dp))
                            Named(list.name, Format.count(theirs.size, "track"))
                        }
                    }
                }
                if (songs.isNotEmpty()) item(key = "songs") { Section(tr("Tracks")) }
                items(songs, key = { it.id }) { song ->
                    TrackRow(song, last = song == songs.last(), onHold = { keyboard.clearFocus(); picking.start(songs, null, song) }) { keyboard.clearFocus(); app.player.play(songs, song, tr("Search"), from = null) }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) = Text(title, style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Stow.colors.secondaryText, modifier = Modifier.padding(start = 22.dp, top = 14.dp, bottom = 4.dp))
