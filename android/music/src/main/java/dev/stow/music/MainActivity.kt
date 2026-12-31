package dev.stow.music

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.stow.android.i18n.tr
import dev.stow.android.ui.LocalTabTaps
import dev.stow.android.ui.Motion
import dev.stow.android.ui.SignInScreen
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowTheme
import dev.stow.android.ui.StowType
import dev.stow.android.ui.TabTaps
import dev.stow.android.ui.Text
import dev.stow.android.ui.UpdateDialog
import dev.stow.android.ui.release
import dev.stow.android.ui.rememberCookiesImport
import dev.stow.android.update.Updater
import dev.stow.music.library.Song
import dev.stow.music.library.SongList
import dev.stow.music.offline.OfflineApp
import dev.stow.music.ui.AddToListSheet
import dev.stow.music.ui.ArtistScreen
import dev.stow.music.ui.FavoritesScreen
import dev.stow.music.ui.HomeScreen
import dev.stow.music.ui.ImportScreen
import dev.stow.music.ui.LibraryScreen
import dev.stow.music.ui.ListScreen
import dev.stow.music.ui.LocalLibrary
import dev.stow.music.ui.LocalMusic
import dev.stow.music.ui.LocalShell
import dev.stow.music.ui.MiniPlayer
import dev.stow.music.ui.PlayerPage
import dev.stow.music.ui.PlayerSheet
import dev.stow.music.ui.karaokeNews
import dev.stow.music.ui.PlayerSheetState
import dev.stow.music.ui.RemoteScreen
import dev.stow.music.ui.Routes
import dev.stow.music.ui.SearchScreen
import dev.stow.music.ui.SettingsScreen
import dev.stow.music.ui.Shelf
import dev.stow.music.ui.ShelfScreen
import dev.stow.music.ui.Shell
import dev.stow.music.ui.SimilarScreen
import dev.stow.music.ui.SongMenu
import dev.stow.music.youtube.Channel
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as MusicApp

    /** A link shared to the app, until it's opened. */
    private var shared by mutableStateOf<String?>(null)

    /** It opened offline for want of a connection: said once. */
    private var noConnection = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) shared = intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            take(intent)
            noConnection = app.pickMode()
        }
        setContent {
            val theme by app.prefs.theme.state.collectAsStateWithLifecycle()
            val dark = theme.isDark(isSystemInDarkTheme())
            StowTheme(theme) {
                val library by app.library.state.collectAsStateWithLifecycle()
                val sheet = rememberCoroutineScope().let { scope -> remember { PlayerSheetState(scope) } }
                // The open player is dark whatever the theme.
                val lightIcons = dark || sheet.open
                SideEffect {
                    val style = if (lightIcons) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    enableEdgeToEdge(style, style)
                }
                CompositionLocalProvider(LocalMusic provides app, LocalLibrary provides library) { App(sheet, dark) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.updater.setInFront(true)
    }

    override fun onResume() {
        super.onResume()
        app.updater.onResume()
    }

    override fun onPause() {
        app.updater.onPause()
        super.onPause()
    }

    override fun onStop() {
        app.updater.setInFront(false)
        super.onStop()
    }

    /** The online mode or the offline one; each is as it was left when it comes back. */
    @Composable
    private fun App(sheet: PlayerSheetState, dark: Boolean) {
        val offline by app.offline.collectAsState()
        val kept = rememberSaveableStateHolder()
        var going by remember { mutableStateOf<String?>(null) }
        val updating by app.updater.install.collectAsStateWithLifecycle()
        var showUpdate by remember { mutableStateOf(false) }
        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
        // Links are YouTube's.
        LaunchedEffect(shared) { if (shared != null) app.setOffline(false, keep = false) }
        LaunchedEffect(offline) { sheet.settle(false) }
        Box(Modifier.fillMaxSize().background(Stow.colors.background)) {
            kept.SaveableStateProvider(offline) {
                if (offline) {
                    val first = remember { tr("No connection: these are the songs on this phone").takeIf { noConnection }.also { noConnection = false } }
                    OfflineApp(dark, sheet, first, goOnline = { going = it; app.setOffline(false) }) { showUpdate = true }
                } else OnlineApp(sheet, going, { going = null }) { showUpdate = true }
            }
            Update(updating, showUpdate) { showUpdate = false }
        }
    }

    /** `going`: where the offline mode sent it. */
    @Composable
    private fun OnlineApp(sheet: PlayerSheetState, going: String?, onGone: () -> Unit, onUpdate: () -> Unit) {
        val nav = rememberNavController()
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        val taps = remember { TabTaps() }
        var menu by remember { mutableStateOf<Pair<Song, SongList?>?>(null) }
        var adding by remember { mutableStateOf<List<Song>?>(null) }
        val notify: (String) -> Unit = { text -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(text) } }
        val shell = remember(nav) {
            Shell(menu = { song, list -> menu = song to list }, addToList = { adding = it }, notify = notify,
                  karaoke = { song -> app.player.bring(song); sheet.page = PlayerPage.KARAOKE; sheet.settle(true) },
                  open = { route ->
                      // From the open player: it makes way for the screen.
                      if (sheet.open) sheet.settle(false)
                      if (route in TABS.map { it.route }) nav.tab(route)
                      // Not again when it's the one on show; another artist's page goes on top of this one's.
                      else if (nav.currentBackStackEntry?.savedStateHandle?.get<String>(OPENED) != route) {
                          nav.navigate(route)
                          nav.currentBackStackEntry?.savedStateHandle?.set(OPENED, route)
                      }
                  },
                  back = { nav.popBackStack() })
        }
        LaunchedEffect(Unit) { app.player.messages.collect { notify(it) } }
        LaunchedEffect(Unit) { app.karaoke.news.collect { karaokeNews(it, app, sheet, snackbar, shell.karaoke) } }
        if (BuildConfig.DEBUG) LaunchedEffect(Unit) { intent?.getStringExtra("route")?.let(shell.open) }
        LaunchedEffect(going) { if (going != null) { shell.open(going); onGone() } }
        LaunchedEffect(shared) {
            val text = shared ?: return@LaunchedEffect
            shared = null
            val list = YouTubeMusic.listId(text)
            val video = YouTubeMusic.videoId(text)
            if (list != null && video == null) shell.open(Routes.REMOTE + list)
            else if (video != null) scope.launch {
                // Its mix starts with the song itself, title and all.
                runCatching { app.youTube.radio(video).firstOrNull { it.id == video } }.getOrNull()?.let { menu = it to null } ?: notify(tr("Couldn't open that link."))
            } else notify(tr("Couldn't open that link."))
        }

        CompositionLocalProvider(LocalShell provides shell, LocalTabTaps provides taps) {
            val current by app.player.current.collectAsState()
            val song = current?.let(LocalLibrary.current.songs::get)
            val route = nav.currentBackStackEntryAsState().value?.destination?.route
            var barHeight by remember { mutableStateOf(0.dp) }
            val density = LocalDensity.current
            Box(Modifier.fillMaxSize().background(Stow.colors.background)) {
                Screens(nav, barHeight, onUpdate)
                if (route != Routes.SIGN_IN) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Stow.colors.background)
                        .onSizeChanged { barHeight = with(density) { it.height.toDp() } }) {
                    AnimatedVisibility(song != null, enter = expandVertically(Motion.enter()) + fadeIn(), exit = shrinkVertically(Motion.exit()) + fadeOut()) {
                        song?.let { MiniPlayer(it, sheet, Modifier.padding(top = 6.dp)) }
                    }
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 4.dp, bottom = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TABS.forEach { tab ->
                            TabButton(tab, nav.currentBackStackEntryAsState().value != null && nav.owner() == tab.route) {
                                if (route == tab.route) taps.tap(tab.route)
                                // From further in, its own tab leads back to its start.
                                else if (nav.owner() == tab.route) nav.popBackStack(tab.route, inclusive = false)
                                else nav.tab(tab.route)
                            }
                        }
                    }
                }
                song?.let { PlayerSheet(it, sheet) }
                // Over the open player too: it asks for things as well.
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = barHeight + 4.dp))
                menu?.let { (song, list) -> SongMenu(song, list, onAdd = { menu = null; adding = listOf(song) }, onDismiss = { menu = null }) }
                adding?.let { songs -> AddToListSheet(songs) { adding = null } }
            }
        }
    }

    @Composable
    private fun Update(install: Updater.Install, asked: Boolean, onDone: () -> Unit) {
        val check by app.updater.check.collectAsStateWithLifecycle()
        LaunchedEffect(install) {
            val confirm = install as? Updater.Install.Confirm ?: return@LaunchedEffect
            app.updater.confirmShown(confirm, shown = runCatching { startActivity(confirm.intent) }.isSuccess)
        }
        // Hidden while it downloads (it's in the shade); back when it fails or is ready.
        var hidden by remember { mutableStateOf(false) }
        val downloading = install is Updater.Install.Downloading
        LaunchedEffect(downloading) { if (!downloading) hidden = false }
        val release = install.release ?: (check as? Updater.Check.Available)?.release?.takeIf { asked } ?: return
        if (!(hidden && downloading)) UpdateDialog(app.updater, release, onDismiss = onDone, onHide = { hidden = true; onDone() })
    }

    @Composable
    private fun Screens(nav: NavHostController, bottom: Dp, onUpdate: () -> Unit) {
        NavHost(nav, Routes.HOME, enterTransition = { fadeIn(Motion.fade()) }, exitTransition = { fadeOut(Motion.fade()) }) {
            composable(Routes.HOME) { HomeScreen(bottom, onUpdate) }
            composable(Routes.SEARCH) { SearchScreen(bottom) }
            composable(Routes.LIBRARY) { LibraryScreen(bottom) }
            composable(Routes.LIST + "{id}") { ListScreen(it.arguments?.getString("id").orEmpty(), bottom) }
            composable(Routes.REMOTE + "{id}") { RemoteScreen(it.arguments?.getString("id").orEmpty(), bottom) }
            composable(Routes.SHELF + "{id}") { ShelfScreen(Shelf.valueOf(it.arguments?.getString("id").orEmpty()), bottom) }
            composable(Routes.ARTIST + Routes.ARTIST_ARGS, SONG_ARGS + navArgument("channel") { defaultValue = "" } + navArgument("art") { defaultValue = "" }) { entry ->
                val channel = entry.arguments?.getString("channel")?.ifEmpty { null }?.let { Channel(it, entry.song().artist, entry.arguments?.getString("art")?.ifEmpty { null }) }
                ArtistScreen(entry.song(), bottom, channel)
            }
            composable(Routes.FAVORITES) { FavoritesScreen(bottom) }
            composable(Routes.SIMILAR + Routes.SONG_ARGS, SONG_ARGS) { SimilarScreen(it.song(), bottom) }
            composable(Routes.SETTINGS) { SettingsScreen(bottom, onUpdate) }
            composable(Routes.IMPORT) {
                ImportScreen(bottom)
            }
            composable(Routes.SIGN_IN) {
                val notify = LocalShell.current.notify
                val file = rememberCookiesImport(app.importer::signIn, notify) { nav.popBackStack() }
                SignInScreen(app.importer::signIn, onImportFile = { file.start() }, onDone = { nav.popBackStack() }, onCancel = { nav.popBackStack() })
            }
        }
    }

    @Composable
    private fun TabButton(tab: Tab, selected: Boolean, onClick: () -> Unit) {
        val tint = if (selected) Stow.colors.accent else Stow.colors.secondaryText
        Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 26.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
            Text(tab.label, style = StowType.caption, fontWeight = FontWeight.SemiBold, color = tint)
        }
    }

    private class Tab(val route: String, val label: String, val icon: ImageVector)

    /** The tab the screen on show was opened from. */
    private fun NavHostController.owner(): String? = currentBackStack.value.lastOrNull { entry -> TABS.any { it.route == entry.destination.route } }?.destination?.route

    private fun NavHostController.tab(route: String) = navigate(route) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    private fun NavBackStackEntry.song() = Song(arguments?.getString("id").orEmpty(), arguments?.getString("title").orEmpty(), arguments?.getString("artist").orEmpty())

    private companion object {
        /** The route a screen was opened with, kept with it. */
        const val OPENED = "opened"
        val SONG_ARGS = listOf(navArgument("title") { defaultValue = "" }, navArgument("artist") { defaultValue = "" })
        val TABS = listOf(Tab(Routes.HOME, "Home", Icons.Rounded.Home), Tab(Routes.SEARCH, "Search", Icons.Rounded.Search), Tab(Routes.LIBRARY, "Library", Icons.Rounded.LibraryMusic))
    }
}
