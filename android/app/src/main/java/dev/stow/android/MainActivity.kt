package dev.stow.android

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.layout.onSizeChanged
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.stow.android.data.PairState
import dev.stow.android.standalone.AppMode
import dev.stow.android.ui.ModeScreen
import dev.stow.android.data.VideoItem
import dev.stow.android.remote.RemoteModel
import dev.stow.android.ui.ChannelScreen
import dev.stow.android.ui.ChannelsScreen
import dev.stow.android.ui.DownloadsScreen
import dev.stow.android.ui.Format
import dev.stow.android.ui.HomeScreen
import dev.stow.android.ui.PairScreen
import dev.stow.android.ui.PlayerScreen
import dev.stow.android.ui.PlaylistScreen
import dev.stow.android.ui.RemoteScreen
import dev.stow.android.ui.SaveToPlaylistSheet
import dev.stow.android.ui.SearchScreen
import dev.stow.android.ui.SettingsScreen
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowTheme
import dev.stow.android.ui.SubscriptionsScreen
import dev.stow.android.ui.VideoActions
import dev.stow.android.ui.sortedFor
import androidx.compose.ui.zIndex
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import dev.stow.android.ui.ReportScreen
import dev.stow.android.ui.release
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as StowApplication
    private val repository get() = app.repository
    /** The alarm remote's state, here so the volume keys can reach it while its screen shows. */
    private val remote by lazy { RemoteModel(app, app.remoteClient, repository.prefs, lifecycleScope) }
    /** A screen to open from an intent (the alarm notification), taken by the NavHost. */
    private var openRoute by mutableStateOf<String?>(null)
    private var shownRoute: String? = null
    /**
     * The entry a tab switch just showed (the tab's root, or what was left open over it): the
     * switch is instant, as in YouTube, rather than sliding like a push or a back. Cleared by the
     * next move.
     */
    private var tabSwitchEntry: String? = null

    /** A tab switch, or back from another tab's root to Home: no slide. */
    private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabJump() =
        targetState.id == tabSwitchEntry ||
            (initialState.destination.route in Nav.TABS && targetState.destination.route in Nav.TABS)

    /**
     * The status and navigation bar icons follow the app's theme, not the phone's. The bars are set
     * up again on every configuration change (a rotation, as in full screen) with the style of the
     * first enableEdgeToEdge call, so that style asks the app's theme each time rather than holding
     * a fixed light or dark: a fixed one went back to the phone's theme after full screen (white
     * icons on the Light theme's white page, with the phone in dark mode).
     */
    private val barStyle by lazy {
        androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { res ->
            repository.prefs.theme.value.isDark(res.configuration.isNightModeActive)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        super.onCreate(savedInstanceState)
        handle(intent)
        setContent {
            val theme by repository.prefs.theme.collectAsStateWithLifecycle()
            val dark = theme.isDark(androidx.compose.foundation.isSystemInDarkTheme())
            // A change of theme sets the bars again (the style reads the new theme).
            LaunchedEffect(dark) { enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle) }
            StowTheme(theme) {
                Surface(Modifier.fillMaxSize(), color = Stow.colors.background) { App() }
            }
            // The launch's busy background work starts once this frame is up (see Startup).
            LaunchedEffect(Unit) {
                androidx.compose.runtime.withFrameNanos { }
                Startup.onFirstFrame()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.updater.setInFront(true)
        app.updater.checkIfDueInBackground()
    }

    override fun onStop() {
        super.onStop()
        app.updater.setInFront(false)
    }

    override fun onResume() {
        super.onResume()
        // Back from "Install unknown apps": carry on with the update.
        app.updater.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A pairing link that arrived in standalone mode, waiting for "Pair with this Mac?". */
    private var pendingPair by mutableStateOf<String?>(null)

    /** stow://pair?… opened from the phone's camera app, the alarm notification, or the sign-in notification. */
    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_OPEN_REMOTE) {
            if (repository.mode.value == AppMode.MAC) openRoute = "remote"
            // Not again when the activity is recreated with the same intent.
            intent.action = null
        }
        if (intent?.action == ACTION_OPEN_SETTINGS) {
            openRoute = "settings"
            intent.action = null
        }
        // Debug builds: `--es stow.route settings|account|channels|import|search` opens that screen.
        if (BuildConfig.DEBUG) intent?.getStringExtra(EXTRA_ROUTE)?.let { route ->
            openRoute = when (route) {
                "settings", "account" -> "settings"
                "channels" -> "channels-manage"
                "import" -> "import"
                "search" -> "search"
                else -> null
            }
            intent.removeExtra(EXTRA_ROUTE)
        }
        val data = intent?.data ?: return
        if (data.scheme == "stow" && data.host == "pair") {
            intent.data = null
            if (repository.mode.value == AppMode.STANDALONE) pendingPair = data.toString() else repository.pair(data.toString())
        }
    }

    /** On the alarm remote, the volume keys turn the Mac's speaker up and down instead of the phone's. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> true
            KeyEvent.KEYCODE_VOLUME_DOWN -> false
            else -> null
        }
        if (up != null && shownRoute == "remote" && remote.volumeControllable) {
            if (event.action == KeyEvent.ACTION_DOWN) remote.nudgeVolume(up)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Composable
    private fun App() {
        val pairState by repository.pairState.collectAsStateWithLifecycle()
        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
        // An update the package installer wants confirmed: show Android's screen (only while the app is in front).
        val install by app.updater.install.collectAsStateWithLifecycle()
        LaunchedEffect(install) {
            val confirm = install as? dev.stow.android.update.Updater.Install.Confirm ?: return@LaunchedEffect
            runCatching { startActivity(confirm.intent) }
            app.updater.confirmShown(confirm)
        }
        val mode by repository.mode.collectAsStateWithLifecycle()
        val screen = when {
            mode == AppMode.CHOOSING -> Root.MODE
            mode == AppMode.STANDALONE -> Root.STANDALONE_SHELL
            pairState != PairState.Paired -> Root.PAIR
            else -> Root.MAC_SHELL
        }
        // Choosing a mode, pairing and the app itself crossfade into each other instead of cutting.
        // Each mode gets its own Shell (a fresh start, as before), and one mode's Shell never fades
        // into the other's: the old one would keep running for the fade in a mode it doesn't belong to.
        AnimatedContent(screen, transitionSpec = {
            if (initialState.isShell && targetState.isShell) EnterTransition.None togetherWith ExitTransition.None
            else fadeIn(tween(dev.stow.android.ui.Motion.MEDIUM)) togetherWith fadeOut(tween(dev.stow.android.ui.Motion.MEDIUM))
        }, label = "root") { shown ->
            when (shown) {
                Root.MODE -> ModeScreen(onMac = repository::chooseMac, onStandalone = repository::chooseStandalone)
                Root.PAIR -> PairScreen(pairState, onScanned = repository::pair, onStandalone = repository::chooseStandalone)
                Root.MAC_SHELL, Root.STANDALONE_SHELL -> Shell()
            }
        }
        pendingPair?.let { link ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pendingPair = null },
                title = { Text("Pair with this Mac?") },
                text = { Text("Stow stops working on its own; your channels on this phone are kept for later.") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { pendingPair = null; repository.pair(link) }) { Text("Pair") }
                },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingPair = null }) { Text("Cancel") } },
            )
        }
    }

    @Composable
    private fun Shell() {
        val nav = rememberNavController()
        val player = app.player
        // At most every few frames: each change rebuilds every list below (see Repository.screenItems).
        val itemsById by repository.screenItems.collectAsStateWithLifecycle()
        val continueWatching by repository.continueWatching.collectAsStateWithLifecycle()
        val autoDownloadChannels by repository.prefs.autoDownloadChannels.collectAsStateWithLifecycle()
        val channels by repository.channels.collectAsStateWithLifecycle()
        val playlists by repository.playlists.collectAsStateWithLifecycle()
        val sort by repository.prefs.downloadSort.collectAsStateWithLifecycle()
        val group by repository.prefs.groupByChannel.collectAsStateWithLifecycle()
        val wifiOnly by repository.prefs.wifiOnly.collectAsStateWithLifecycle()
        val current by player.current.collectAsStateWithLifecycle()
        val queue by player.queue.collectAsStateWithLifecycle()
        val route = nav.currentBackStackEntryAsState().value?.destination?.route
        val backStack by nav.currentBackStack.collectAsStateWithLifecycle()
        val ownerTab = Nav.owningTab(backStack.map { it.destination.route })
        // Any other move (a push, back) makes the next transition a normal one again.
        DisposableEffect(nav) {
            val listener = androidx.navigation.NavController.OnDestinationChangedListener { _, _, _ -> tabSwitchEntry = null }
            nav.addOnDestinationChangedListener(listener)
            onDispose { nav.removeOnDestinationChangedListener(listener) }
        }
        val mode by repository.mode.collectAsStateWithLifecycle()
        val standaloneMode = mode == AppMode.STANDALONE
        // Cleared when Shell goes (e.g. the Mac unpaired this phone), so the volume keys work again.
        DisposableEffect(route) {
            shownRoute = route
            onDispose { shownRoute = null }
        }
        LaunchedEffect(openRoute) {
            openRoute?.let { nav.navigate(it) { launchSingleTop = true } }
            openRoute = null
        }
        val alarm by repository.prefs.alarm.collectAsStateWithLifecycle()
        val updater = app.updater
        val updateCheck by updater.check.collectAsStateWithLifecycle()
        val updateInstall by updater.install.collectAsStateWithLifecycle()
        val dismissedUpdate by repository.prefs.dismissedUpdate.collectAsStateWithLifecycle()
        val update = (updateCheck as? dev.stow.android.update.Updater.Check.Available)?.release
        var showUpdate by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val calm by repository.prefs.calm.collectAsStateWithLifecycle()
        val grayscale by repository.prefs.grayscale.collectAsStateWithLifecycle()
        val statsVersion by repository.stats.changes.collectAsStateWithLifecycle()
        val todaySeconds = remember(statsVersion) { repository.stats.day(java.time.LocalDate.now()).seconds }
        val history by repository.history.collectAsStateWithLifecycle()
        var saving by remember { mutableStateOf<VideoItem?>(null) }
        var storage by remember { mutableStateOf("") }
        val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        fun notify(message: String) {
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(message, duration = androidx.compose.material3.SnackbarDuration.Short)
            }
        }

        // Worked out again only when what they're made of changes, not on every recomposition of
        // this screen (the player's state, a snackbar, a dialog): sorting every video on the main
        // thread each time was much of what kept it busy at launch.
        val all = remember(itemsById) { itemsById.values.filterNot { it.onlyInYouTubeFeeds } }
        // Downloads also include videos from searches and YouTube's feeds (standalone never "sends" them).
        val downloads = remember(itemsById) { itemsById.values.filter { !it.onlyInYouTubeFeeds || it.state != null } }
        val youtubeFeeds by repository.youtubeFeeds.collectAsStateWithLifecycle()
        val feedPages by repository.feedPagesState.collectAsStateWithLifecycle()
        fun morePages(feed: dev.stow.android.standalone.FeedPages.Feed) = dev.stow.android.ui.MorePages(
            feed in feedPages.hasMore, feed in feedPages.loading, feed in feedPages.failed) { repository.loadMoreFeed(feed) }
        val groups by repository.groups.collectAsStateWithLifecycle()
        val feed = remember(all) { all.sortedByDescending { it.video.publishedAt?.time ?: it.sent?.sentAt?.time ?: 0 } }
        val everything = remember(itemsById) {
            itemsById.values.filterNot { it.fromSearch }.sortedByDescending { it.video.publishedAt?.time ?: it.sent?.sentAt?.time ?: 0 }
        }
        val recommended = remember(youtubeFeeds, itemsById) { youtubeFeeds.recommended.mapNotNull { itemsById[it.id] } }
        val subscriptionsFeed = remember(youtubeFeeds, itemsById, feed) {
            dev.stow.android.data.Feeds.subscriptions(youtubeFeeds.subscriptions.mapNotNull { itemsById[it.id] }, feed)
        }
        // The Mac's channels first (with their pictures), then the rest YouTube's feeds mention.
        val knownChannels = remember(channels, youtubeFeeds) {
            (channels.map { dev.stow.android.ui.SubscriptionChannel(it.id, it.title, it.avatarUrl) } +
                (youtubeFeeds.subscriptions + youtubeFeeds.recommended).filter { it.channelId.isNotEmpty() }
                    .map { dev.stow.android.ui.SubscriptionChannel(it.channelId, it.channelTitle, youtubeFeeds.channelAvatars[it.channelId]) }).distinctBy { it.id }
        }
        val subscribedChannels = remember(knownChannels, channels, youtubeFeeds) {
            val subscribed = channels.mapTo(HashSet()) { it.id } + youtubeFeeds.subscriptions.map { it.channelId }
            knownChannels.filter { it.id in subscribed }
        }
        // The Mac's channels' pictures, then the ones it looked up for channels only in YouTube's feeds.
        val channelPages by repository.channelPages.collectAsStateWithLifecycle()
        val avatars = remember(channelPages, youtubeFeeds, channels) {
            channelPages.mapNotNull { (id, page) -> page.avatarUrl?.let { id to it } }.toMap() +
                youtubeFeeds.channelAvatars + channels.mapNotNull { c -> c.avatarUrl?.let { c.id to it } }
        }
        var grouping by remember { mutableStateOf<dev.stow.android.data.GroupChannel?>(null) }
        var newGroup by remember { mutableStateOf(false) }
        var sizing by remember { mutableStateOf<VideoItem?>(null) }
        val groupActions = dev.stow.android.ui.GroupActions(
            create = repository::createGroup, rename = repository::renameGroup, delete = repository::deleteGroup,
            setChannel = repository::setInGroup, move = repository::moveGroup, standalone = standaloneMode,
        )
        val engine = repository.standalone
        val followedIds by engine.followedIds.collectAsStateWithLifecycle()
        val account by engine.account.collectAsStateWithLifecycle()
        val checkStatus by engine.checkStatus.collectAsStateWithLifecycle()
        val signInPrompt by repository.prefs.signInPrompt.collectAsStateWithLifecycle()
        val expiredDismissed by repository.prefs.expiredBannerDismissed.collectAsStateWithLifecycle()
        var addingChannel by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { repository.messages.collect { notify(it) } }
        val refresh: suspend () -> Unit = {
            when (repository.refresh()) {
                dev.stow.android.data.Repository.RefreshResult.DONE -> notify("Up to date")
                dev.stow.android.data.Repository.RefreshResult.NO_ANSWER -> notify("The Mac didn't answer. Is Stow running on it?")
                dev.stow.android.data.Repository.RefreshResult.FAILED -> notify("Couldn't reach the Mac's Firebase. Check the connection.")
                dev.stow.android.data.Repository.RefreshResult.YOUTUBE_FAILED -> notify("Couldn't reach YouTube. Check the connection.")
                dev.stow.android.data.Repository.RefreshResult.SLOWED_DOWN -> notify("YouTube asked Stow to slow down. It'll try again later.")
            }
        }
        val cookiesImport = if (standaloneMode) dev.stow.android.ui.rememberCookiesImport(engine, ::notify) {
            if (route == "account-signin") nav.popBackStack()
        } else null
        LaunchedEffect(all.count { it.isPlayable }) {
            storage = withContext(Dispatchers.IO) { "${Format.bytes(repository.storageUsedBytes())} used on this phone" }
        }

        val sheet = dev.stow.android.ui.rememberPlayerSheetState()
        var bottomBarHeight by remember { mutableStateOf(0.dp) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        // Nothing playing: the next video slides up from where the mini player sits.
        LaunchedEffect(current) { if (current == null) sheet.reset() }

        fun play(list: List<VideoItem>, start: VideoItem) {
            player.play(list, start)
            sheet.expand()
        }
        val actions = VideoActions(
            prefetch = player.lookups::prefetch,
            positionOf = player::positionOf,
            // The player's queue, like YouTube's: a short note says where it went.
            playNext = { item ->
                if (item.id == current) notify("Playing now") else if (player.playNext(item)) notify("Will play next")
            },
            addToQueue = { item ->
                if (item.id == current) notify("Playing now") else if (player.addToQueue(item)) notify("Added to queue")
            },
            play = { item ->
                // Plays within the list you're looking at: the rest of it becomes Up next.
                // A video that isn't downloaded streams on its own.
                val context = when {
                    !item.isPlayable -> listOf(item)
                    route == "downloads" -> downloads.filter { it.isPlayable }.sortedFor(sort)
                    else -> feed.filter { it.isPlayable }
                }
                play(context, item)
            },
            download = { item ->
                // Long videos (past streams especially) can be GBs: say the size first.
                if (item.durationMs >= LONG_VIDEO_MS && item.state != dev.stow.android.data.DownloadState.FAILED) {
                    sizing = item
                } else {
                    repository.download(item)
                    notify(if (item.state == dev.stow.android.data.DownloadState.FAILED) "Retrying download" else "Downloading")
                }
            },
            delete = { item ->
                if (item.id == current) player.stop()
                repository.deleteDownload(item.id)
                notify(if (item.isPlayable) "Deleted from downloads" else "Download canceled")
            },
            setWatched = { item, watched ->
                repository.setWatched(item.id, watched)
                notify(if (watched) "Marked as watched" else "Marked as unwatched")
            },
            saveToPlaylist = { saving = it },
            openChannel = { id -> if (id.isNotEmpty()) nav.push("channel/$id") },
            notify = ::notify,
            addToGroup = { item -> grouping = dev.stow.android.data.GroupChannel(item.video.channelId, item.video.channelTitle) },
            follow = if (standaloneMode) ({ item -> repository.follow(item.video.channelId, item.video.channelTitle, avatars[item.video.channelId]) }) else null,
            followed = followedIds,
            markAnyWatched = standaloneMode,
        )
        val standaloneHome = if (standaloneMode) dev.stow.android.ui.StandaloneHome(
            signedIn = account.state == dev.stow.android.standalone.AccountState.SIGNED_IN,
            expiredBanner = account.state == dev.stow.android.standalone.AccountState.EXPIRED && !expiredDismissed,
            signInPrompt = signInPrompt,
            followsNone = followedIds.isEmpty(),
            onSignIn = { repository.prefs.setSignInPrompt(false); nav.push("account-signin") },
            onDismissExpired = { repository.prefs.setExpiredBannerDismissed(true) },
            onDismissPrompt = { repository.prefs.setSignInPrompt(false) },
            onAddChannel = { addingChannel = true },
            onImport = { nav.push("import") },
        ) else null

        val tabs = listOf(
            Tab("home", "Home", Icons.Filled.Home, Icons.Outlined.Home),
            Tab("subscriptions", "Subscriptions", Icons.Filled.Subscriptions, Icons.Outlined.Subscriptions),
            Tab("downloads", "Downloads", Icons.Filled.Download, Icons.Outlined.Download),
            Tab("you", "You", Icons.Filled.AccountCircle, Icons.Outlined.AccountCircle),
        )
        val fullScreen = route == "remote" || route == "account-signin"

        val gray = if (grayscale) Modifier.graphicsLayer {
            renderEffect = android.graphics.RenderEffect.createColorFilterEffect(
                android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
            ).asComposeRenderEffect()
        } else Modifier
        androidx.compose.runtime.CompositionLocalProvider(dev.stow.android.ui.LocalCalm provides calm, dev.stow.android.ui.LocalUpdateAvailable provides (update != null), dev.stow.android.ui.LocalChannelAvatars provides avatars) {
        Box(Modifier.fillMaxSize().then(gray)) {
        // The tabs (and the mini player above them) float over the screens, as in iOS: the screens
        // run to the bottom of the screen and their lists scroll on under the tabs, ending with
        // room to clear them (LocalTabBarSpace).
        var tabBarSpace by remember { mutableStateOf(0.dp) }
        androidx.compose.runtime.CompositionLocalProvider(dev.stow.android.ui.LocalTabBarSpace provides tabBarSpace) {
            // Sideways, the navigation bar (with buttons) or a camera cutout can be at either side:
            // the screens stay clear of them, so no button is drawn under the bar's own. The strip
            // left beside them is the screen's own colour, following a pushed screen as it slides in.
            val behind by animateColorAsState(if (route in setOf("settings", "groups", "group/{id}")) Stow.colors.groupedBackground else Stow.colors.background,
                                              tween(PUSH_MS), label = "behind")
            Box(Modifier.fillMaxSize().drawBehind { drawRect(behind) }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                Snackbars(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = dev.stow.android.ui.tabBarSpace()).zIndex(1f))
                // Like YouTube: switching tabs is instant; a pushed screen (a channel, Settings, Search)
                // slides in from the right over the last one, which drifts left a little, and back
                // reverses it, following the back gesture on Android 14 and later.
                NavHost(nav, startDestination = "home",
                        enterTransition = {
                            if (isTabJump()) EnterTransition.None
                            else slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, dev.stow.android.ui.Motion.enter(PUSH_MS))
                        },
                        exitTransition = {
                            if (isTabJump()) ExitTransition.None
                            else slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Start, dev.stow.android.ui.Motion.enter(PUSH_MS)) { it / 4 }
                        },
                        // Back uses an even curve, so a back gesture moves the screens as far as the finger has gone.
                        popEnterTransition = {
                            if (isTabJump()) EnterTransition.None
                            else slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(PUSH_MS, easing = dev.stow.android.ui.Motion.Standard)) { it / 4 }
                        },
                        popExitTransition = {
                            if (isTabJump()) ExitTransition.None
                            else slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(PUSH_MS, easing = dev.stow.android.ui.Motion.Standard))
                        }) {
                    screen("home") {
                        HomeScreen(recommended, everything, groups, avatars, actions, todaySeconds = todaySeconds,
                                   onReport = { nav.push("report") },
                                   onSearch = { nav.push("search") }, onSettings = { nav.push("settings") },
                                   onRefresh = refresh, onNewGroup = { newGroup = true },
                                   onEditGroup = { nav.push("group/$it") },
                                   alarmMac = alarm?.takeIf { it.isRecent() && !standaloneMode }?.macName, onRemote = { nav.push("remote") },
                                   update = update?.version?.takeIf { it != dismissedUpdate }, onUpdate = { showUpdate = true },
                                   onHideUpdate = { update?.let { repository.prefs.dismissUpdate(it.version) } },
                                   standalone = standaloneHome,
                                   continueWatching = continueWatching,
                                   onRemoveFromContinueWatching = { item ->
                                       repository.removeFromContinueWatching(item.id)
                                       notify("Removed from Continue watching")
                                   },
                                   more = morePages(dev.stow.android.standalone.FeedPages.Feed.HOME))
                    }
                    screen("subscriptions") {
                        SubscriptionsScreen(subscriptionsFeed, subscribedChannels, actions,
                                            onAllChannels = { nav.push(if (standaloneMode) "channels-manage" else "channels") },
                                            onSearch = { nav.push("search") }, onSettings = { nav.push("settings") },
                                            onRefresh = refresh,
                                            emptyText = if (standaloneMode) {
                                                if (followedIds.isEmpty()) "Follow channels to see their new videos here." else "No videos yet. Pull down to check your channels."
                                            } else "No videos yet. Pull down to ask the Mac for new ones.",
                                            more = morePages(dev.stow.android.standalone.FeedPages.Feed.SUBSCRIPTIONS))
                    }
                    screen("groups") {
                        dev.stow.android.ui.GroupsScreen(groups, groupActions, onOpen = { nav.push("group/$it") }, onBack = { nav.back() })
                    }
                    screen("group/{id}") { entry ->
                        val group = groups.firstOrNull { it.id == entry.arguments?.getString("id") }
                        dev.stow.android.ui.GroupScreen(group, knownChannels.map { dev.stow.android.data.GroupChannel(it.id, it.title) },
                                                        avatars, groupActions, onBack = { nav.back() })
                    }
                    screen("downloads") {
                        DownloadsScreen(
                            all = downloads, channels = channels, playlists = playlists, byId = itemsById,
                            sort = sort, groupByChannel = group, storageText = storage, actions = actions,
                            onSort = repository.prefs::setDownloadSort, onGroup = repository.prefs::setGroupByChannel,
                            onOpenPlaylist = { nav.push("playlist/$it") },
                            onNewPlaylist = { repository.createPlaylist(it); notify("Created “$it”") },
                            onSettings = { nav.push("settings") },
                            onDeleteMany = { items ->
                                if (items.any { it.id == current }) player.stop()
                                items.forEach { repository.deleteDownload(it.id) }
                                notify(if (items.size == 1) "Deleted from downloads" else "Deleted ${items.size} videos from downloads")
                            },
                            backEnabled = !sheet.isExpanded,
                        )
                    }
                    screen("channels") {
                        val counts = everything.groupingBy { it.video.channelId }.eachCount()
                        ChannelsScreen(subscribedChannels, counts, onOpen = { nav.push("channel/$it") }, onBack = { nav.back() })
                    }
                    screen("channel/{id}") { entry ->
                        val id = entry.arguments?.getString("id")
                        val channel = channels.firstOrNull { it.id == id }
                        val page = id?.let { channelPages[it] }
                        var loading by remember(id) { mutableStateOf(false) }
                        var loadError by remember(id) { mutableStateOf<String?>(null) }
                        var attempt by remember(id) { mutableStateOf(0) }
                        // The last name and picture seen: after unfollowing, they stay while YouTube's page loads.
                        var knownTitle by remember(id) { mutableStateOf("") }
                        var knownAvatar by remember(id) { mutableStateOf<String?>(null) }
                        val followed = channel != null
                        // Not followed (on the Mac, or here): get its latest videos from YouTube here. Standalone,
                        // again when it stops being followed (removed from this page), so it shows them and Follow.
                        LaunchedEffect(id, dev.stow.android.ui.ChannelPageRules.loadKey(attempt, standaloneMode, followed)) {
                            if (id == null || !dev.stow.android.ui.ChannelPageRules.loads(followed)) return@LaunchedEffect
                            loading = true
                            loadError = null
                            try {
                                withContext(Dispatchers.IO) { repository.loadChannelPage(id) }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                loadError = e.message?.lineSequence()?.firstOrNull()?.removePrefix("ERROR: ")?.takeIf { it.isNotBlank() }
                                    ?: "Check the connection and try again."
                            } finally {
                                loading = false
                            }
                        }
                        // Its latest videos from YouTube first (in YouTube's order), then the rest you know of.
                        val known = everything.filter { it.video.channelId == id } +
                            itemsById.values.filter { it.fromSearch && it.video.channelId == id }
                        val loaded = page?.let { (it.videoIds + it.streamIds).mapNotNull { v -> itemsById[v] } }.orEmpty()
                        val videos = loaded + known.filterNot { k -> loaded.any { it.id == k.id } }
                        val currentTitle = channel?.title ?: knownChannels.firstOrNull { it.id == id }?.title ?: page?.title?.takeIf { it.isNotEmpty() }
                            ?: videos.firstOrNull()?.video?.channelTitle ?: id?.let(dev.stow.android.ui.ChannelHints::title).orEmpty()
                        val currentAvatar = channel?.avatarUrl ?: page?.avatarUrl ?: avatars[id] ?: id?.let(dev.stow.android.ui.ChannelHints::avatar)
                        LaunchedEffect(currentTitle) { if (currentTitle.isNotEmpty()) knownTitle = currentTitle }
                        LaunchedEffect(currentAvatar) { if (currentAvatar != null) knownAvatar = currentAvatar }
                        val title = dev.stow.android.ui.ChannelPageRules.title(currentTitle, knownTitle)
                        val avatar = currentAvatar ?: knownAvatar
                        ChannelScreen(channel, title, videos, actions.copy(play = { item -> play(videos, item) }),
                                      groupNames = groups.filter { g -> g.channels.any { it.id == id } }.map { it.name },
                                      onGroups = { if (id != null) grouping = dev.stow.android.data.GroupChannel(id, title) },
                                      onBack = { nav.back() },
                                      page = page, loading = loading, loadError = loadError, onRetry = { attempt++ },
                                      avatarUrl = avatar,
                                      follow = if (standaloneMode && id != null) dev.stow.android.ui.FollowState(
                                          followed = id in followedIds,
                                          onFollow = { repository.follow(id, title, avatar, page?.handle) },
                                          onUnfollow = { repository.unfollow(id) },
                                      ) else null,
                                      onRefresh = if (standaloneMode) refresh else null,
                                      // A followed channel's new videos can download by themselves.
                                      autoDownload = if (channel != null && id != null) id in autoDownloadChannels else null,
                                      onAutoDownload = { on ->
                                          if (id != null) repository.setAutoDownload(id, on)
                                          notify(if (on) "New videos from $title will download automatically" else "New videos from $title won't download automatically")
                                      })
                    }
                    screen("playlist/{id}") { entry ->
                        val playlist = playlists.firstOrNull { it.id == entry.arguments?.getString("id") }
                        val videos = playlist?.videoIds?.mapNotNull { itemsById[it] }.orEmpty()
                        PlaylistScreen(
                            playlist = playlist, videos = videos,
                            actions = actions.copy(
                                play = { item -> play(videos, item) },
                                removeFromPlaylist = { item ->
                                    playlist?.let { repository.playlistStore.remove(it.id, item.id); notify("Removed from ${it.name}") }
                                },
                                move = { item, by -> playlist?.let { repository.playlistStore.move(it.id, item.id, by) } },
                            ),
                            onPlayAll = { shuffle ->
                                val list = videos.filter { it.isPlayable }.let { if (shuffle) it.shuffled() else it }
                                list.firstOrNull()?.let { play(list, it) }
                            },
                            onRename = { name -> playlist?.let { repository.playlistStore.rename(it.id, name) } },
                            onDelete = {
                                playlist?.let { repository.playlistStore.delete(it.id); notify("Deleted “${it.name}”") }
                                nav.popBackStack()
                            },
                            onBack = { nav.back() },
                        )
                    }
                    screen("search") {
                        val recentSearches by repository.prefs.recentSearches.collectAsStateWithLifecycle()
                        SearchScreen(everything, itemsById, recentSearches, actions,
                                     onSearch = { query, filters -> withContext(Dispatchers.IO) { repository.searchYouTube(query, filters) } },
                                     onRemoveRecent = repository.prefs::removeRecentSearch,
                                     onPlay = { list, item -> play(list, item) },
                                     onBack = { nav.back() })
                    }
                    screen("settings") {
                        SettingsScreen(repository, updater, wifiOnly, onReport = { nav.push("report") },
                                       onRemote = { nav.push("remote") }, onGroups = { nav.push("groups") },
                                       onUpdate = { showUpdate = true }, onBack = { nav.back() },
                                       onSignIn = { nav.push("account-signin") }, onManageChannels = { nav.push("channels-manage") },
                                       onImport = { nav.push("import") }, notify = ::notify,
                                       onAutoDownloads = { nav.push("auto-downloads") })
                    }
                    screen("account-signin") {
                        dev.stow.android.ui.SignInScreen(engine, onImportFile = { cookiesImport?.start?.invoke() },
                                                         onDone = { message -> notify(message); nav.popBackStack() },
                                                         onCancel = { nav.back() })
                    }
                    screen("channels-manage") {
                        val errors = checkStatus.channelErrors
                        dev.stow.android.ui.ManageChannelsScreen(
                            channels, errors, signedIn = account.state == dev.stow.android.standalone.AccountState.SIGNED_IN,
                            onOpen = { nav.push("channel/$it") }, onMove = engine::moveChannel, onRemove = repository::unfollow,
                            onGroups = { grouping = it }, onAdd = { addingChannel = true }, onImport = { nav.push("import") },
                            onBack = { nav.back() })
                    }
                    screen("import") {
                        dev.stow.android.ui.ImportChannelsScreen(
                            followedIds, load = engine::loadSubscriptions,
                            onAdd = { picked ->
                                val added = engine.addChannels(picked)
                                notify(if (added == 1) "Added 1 channel" else "Added $added channels")
                                nav.popBackStack()
                            },
                            onSignIn = { nav.push("account-signin") }, onBack = { nav.back() })
                    }
                    screen("auto-downloads") {
                        dev.stow.android.ui.AutoDownloadsScreen(
                            channels = channels, on = autoDownloadChannels.keys, standalone = standaloneMode,
                            onToggle = repository::setAutoDownload, onOpen = { nav.push("channel/$it") },
                            onManageChannels = { nav.push("channels-manage") }, onBack = { nav.back() })
                    }
                    screen("remote") { RemoteScreen(remote, alarm?.macName, onBack = { nav.back() }) }
                    screen("you") {
                        val historyItems = remember(history) { history.map { it.first } }
                        val saved = downloads.filter { it.isPlayable }
                        val signedIn = account.state == dev.stow.android.standalone.AccountState.SIGNED_IN
                        dev.stow.android.ui.YouScreen(
                            account = when {
                                !standaloneMode -> dev.stow.android.ui.YouAccount.MAC
                                signedIn -> dev.stow.android.ui.YouAccount.SIGNED_IN
                                else -> dev.stow.android.ui.YouAccount.SIGNED_OUT
                            },
                            history = historyItems, playlists = playlists, byId = itemsById,
                            downloadsText = listOf(Format.count(saved.size, "video"), storage).filter { it.isNotEmpty() }.joinToString(" · "),
                            // With the Mac, the list also holds YouTube subscriptions the Mac doesn't follow.
                            channelsText = if (standaloneMode) Format.count(channels.size, "channel") + " followed"
                                           else Format.count(subscribedChannels.size, "channel"),
                            watchedToday = Format.minutes(todaySeconds) + " today",
                            actions = actions.copy(play = { item -> play(historyItems, item) }),
                            onSearch = { nav.push("search") }, onSettings = { nav.push("settings") },
                            onSignIn = { nav.push("account-signin") }, onHistory = { nav.push("history") },
                            onRemoveFromHistory = { item -> repository.removeFromHistory(item.id); notify("Removed from history") },
                            onOpenPlaylist = { nav.push("playlist/$it") },
                            onNewPlaylist = { repository.createPlaylist(it); notify("Created “$it”") },
                            onDownloads = {
                                tabSwitchEntry = nav.selectTab("downloads", toRoot = true)?.id
                            },
                            onChannels = { nav.push(if (standaloneMode) "channels-manage" else "channels") },
                            onReport = { nav.push("report") },
                        )
                    }
                    screen("history") {
                        val historyItems = remember(history) { history.map { it.first } }
                        dev.stow.android.ui.HistoryScreen(
                            history, actions.copy(play = { item -> play(historyItems, item) }),
                            onRemove = { item -> repository.removeFromHistory(item.id); notify("Removed from history") },
                            onClear = { repository.clearHistory(); notify("History cleared") },
                            onBack = { nav.back() })
                    }
                    screen("report") {
                        val week = remember(statsVersion) { repository.stats.week() }
                        val lastWeek = remember(statsVersion) { repository.stats.week(java.time.LocalDate.now().minusDays(7)) }
                        ReportScreen(week, lastWeek, channels, onBack = { nav.back() })
                    }
                }
            }
        }
        // What the tabs and the mini player cover, measured as it animates (0 once they've gone).
        // It holds nothing that takes touches outside the tabs themselves: a tap beside them, or in
        // the room kept for the mini player, reaches the screen under it.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onSizeChanged { tabBarSpace = with(density) { it.height.toDp() } }) {
            // The remote and the sign-in page take the whole screen: the tabs slide down out of the way
            // (and back up after), instead of vanishing.
            androidx.compose.animation.AnimatedVisibility(!fullScreen,
                enter = slideInVertically(dev.stow.android.ui.Motion.enter()) { it } + expandVertically(dev.stow.android.ui.Motion.enter()),
                exit = slideOutVertically(dev.stow.android.ui.Motion.exit()) { it } + shrinkVertically(dev.stow.android.ui.Motion.exit())) {
                Column {
                    // Room for the mini player, which is drawn over everything (it grows into the watch page);
                    // the lists' ends ease up or down as it comes and goes rather than jumping.
                    val miniSpace by animateDpAsState(if (current != null) dev.stow.android.ui.MiniPlayerHeight else 0.dp,
                                                      dev.stow.android.ui.Motion.enter(), label = "mini-space")
                    Spacer(Modifier.height(miniSpace))
                    // The tabs sink out of view as the watch page grows over them, and rise as it shrinks.
                    // A layer translation, so the measured height (where the mini player sits) stays put.
                    Box(Modifier.onSizeChanged { bottomBarHeight = with(density) { it.height.toDp() } }
                            .graphicsLayer { translationY = sheet.progress.value * size.height }) {
                        BottomBar(tabs, ownerTab) { tab -> tabSwitchEntry = nav.selectTab(tab)?.id }
                    }
                }
            }
        }
        val playing = current?.let { itemsById[it] }
        if (playing != null && !fullScreen) {
            val index = queue.indexOf(current)
            val upNext = if (index >= 0) queue.drop(index + 1).mapNotNull { itemsById[it] } else emptyList()
            PlayerScreen(
                connection = player, current = playing, upNext = upNext,
                channel = channels.firstOrNull { it.id == playing.video.channelId },
                actions = actions.copy(
                    // Up next: jump within the same queue.
                    play = { next -> player.play(queue.mapNotNull { itemsById[it] }, next) },
                    // Opening a channel from the watch page shrinks the player, like YouTube.
                    openChannel = { id -> if (id.isNotEmpty()) { sheet.collapse(); nav.push("channel/$id") } },
                ),
                sheet = sheet, bottomInset = bottomBarHeight,
                loadComments = { video, fresh -> repository.comments(video, fresh) },
            )
        }
        }
        }

        // The update's notes, then its download and install (shown while one is under way, too).
        val updating = updateInstall.release
        // Hidden while it downloads (it carries on, in the notification shade and Settings › About):
        // it comes back if it fails, and Android's install screen comes up by itself when it's done.
        var updateHidden by remember { mutableStateOf(false) }
        val updateDownloading = updateInstall is dev.stow.android.update.Updater.Install.Downloading
        LaunchedEffect(updateDownloading) { if (!updateDownloading) updateHidden = false }
        (updating ?: update?.takeIf { showUpdate })?.takeUnless { updateHidden && updateDownloading }?.let { release ->
            dev.stow.android.ui.UpdateDialog(updater, release, onDismiss = { showUpdate = false }, onHide = {
                updateHidden = true
                showUpdate = false
                notify("Downloading the update. It installs when it's done.")
            })
        }
        grouping?.let { channel ->
            dev.stow.android.ui.GroupPickerSheet(channel, groups, groupActions, notify = ::notify, onDismiss = { grouping = null })
        }
        if (addingChannel) {
            dev.stow.android.ui.AddChannelDialog(
                onAdd = { input -> engine.addChannel(input).title },
                onAdded = { title -> addingChannel = false; notify("Following $title") },
                onDismiss = { addingChannel = false },
            )
        }
        if (newGroup) {
            dev.stow.android.ui.NameDialog("New group", "", onDismiss = { newGroup = false }) { name ->
                newGroup = false
                val group = repository.createGroup(name)
                nav.push("group/${group.id}")
            }
        }
        sizing?.let { item ->
            var size by remember(item.id) { mutableStateOf<Long?>(null) }
            var checking by remember(item.id) { mutableStateOf(true) }
            LaunchedEffect(item.id) {
                val cookies = if (item.video.isMembersOnly) repository.cookiesFile() else null
                size = runCatching { dev.stow.android.sync.YtDlp.downloadSize(this@MainActivity, item.video, cookies, repository.prefs.downloadFormatSort) }.getOrNull()
                cookies?.delete()
                checking = false
            }
            dev.stow.android.ui.DownloadSizeDialog(
                item.video.title, item.durationMs, size, checking,
                onDownload = {
                    sizing = null
                    repository.download(item)
                    notify("Downloading")
                },
                onDismiss = { sizing = null },
            )
        }
        saving?.let { item ->
            SaveToPlaylistSheet(
                item = itemsById[item.id] ?: item, playlists = playlists,
                onToggle = { playlist, add ->
                    if (add) repository.addToPlaylist(playlist.id, item) else repository.playlistStore.remove(playlist.id, item.id)
                    notify(if (add) "Saved to ${playlist.name}" else "Removed from ${playlist.name}")
                },
                onCreate = { name -> repository.createPlaylist(name, item); notify("Saved to $name") },
                onDismiss = { saving = null },
            )
        }
    }

    /** Where the screens' own snackbars show: they rise from the bottom and fade away, like YouTube's. */
    @Composable
    private fun Snackbars(state: androidx.compose.material3.SnackbarHostState, modifier: Modifier) {
        val data = state.currentSnackbarData
        // The same timing SnackbarHost gives (a short one, longer with accessibility timeouts).
        val accessibility = androidx.compose.ui.platform.LocalAccessibilityManager.current
        LaunchedEffect(data) {
            if (data == null) return@LaunchedEffect
            val millis = when (data.visuals.duration) {
                androidx.compose.material3.SnackbarDuration.Indefinite -> return@LaunchedEffect
                androidx.compose.material3.SnackbarDuration.Long -> 10_000L
                androidx.compose.material3.SnackbarDuration.Short -> 4_000L
            }
            kotlinx.coroutines.delay(accessibility?.calculateRecommendedTimeoutMillis(
                millis, containsIcons = true, containsText = true, containsControls = data.visuals.actionLabel != null) ?: millis)
            data.dismiss()
        }
        AnimatedContent(data, modifier, contentAlignment = Alignment.BottomCenter, transitionSpec = {
            (slideInVertically(dev.stow.android.ui.Motion.enter()) { it } + fadeIn(tween(dev.stow.android.ui.Motion.SHORT))) togetherWith
                (fadeOut(tween(dev.stow.android.ui.Motion.SHORT)) + slideOutVertically(dev.stow.android.ui.Motion.exit()) { it / 2 }) using
                SizeTransform(clip = false)
        }, label = "snackbar") { shown ->
            if (shown != null) {
                // Read out and dismissable by accessibility services, as SnackbarHost's are.
                androidx.compose.material3.Snackbar(shown, containerColor = Color(0xFF323232),
                    contentColor = Color.White, shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.semantics {
                        liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                        dismiss { shown.dismiss(); true }
                    })
            }
        }
    }

    companion object {
        /** How far the tab labels grow with the phone's text size; past that they keep their size. */
        private const val MAX_TAB_LABEL_SCALE = 1.15f

        /** How long a pushed screen takes to slide in. */
        private const val PUSH_MS = dev.stow.android.ui.Motion.LONG

        /**
         * A screen in the app's navigation, on its own background: pushed screens slide over the
         * one before, which mustn't show through.
         */
        private fun NavGraphBuilder.screen(route: String, content: @Composable (NavBackStackEntry) -> Unit) =
            composable(route) { entry -> Box(Modifier.fillMaxSize().background(Stow.colors.background)) { content(entry) } }

        /** The alarm notification's tap: opens the remote. */
        const val ACTION_OPEN_REMOTE = "dev.stow.android.OPEN_REMOTE"
        /** The "YouTube signed you out" notification's tap: opens Settings. */
        const val ACTION_OPEN_SETTINGS = "dev.stow.android.OPEN_SETTINGS"
        /** Debug builds: a screen to open at launch. */
        const val EXTRA_ROUTE = "stow.route"
        /** Downloads longer than this ask first, with the size. */
        const val LONG_VIDEO_MS = 20 * 60 * 1000L
    }

    private enum class Root {
        MODE, PAIR, MAC_SHELL, STANDALONE_SHELL;
        val isShell: Boolean get() = this == MAC_SHELL || this == STANDALONE_SHELL
    }

    private data class Tab(val route: String, val label: String, val selected: ImageVector, val unselected: ImageVector)

    @Composable
    private fun BottomBar(tabs: List<Tab>, ownerTab: String, onSelect: (String) -> Unit) {
        // A floating capsule, as in iOS: filled symbols, the selected tab in the accent on a soft highlight.
        // Nothing is painted around it: the screen shows through on every side as it scrolls under.
        // The labels grow with the phone's text size only so far (and shrink to fit after that):
        // larger, "Subscriptions" would run out of its quarter of the bar.
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val labelSize = (11f * minOf(fontScale, MAX_TAB_LABEL_SCALE) / fontScale).sp
        // On a phone on its side, a lower bar with each label beside its icon (as iOS does there): the
        // screen is short, and the tabs are wide enough for it.
        val short = dev.stow.android.ui.isShortScreen
        val barHeight = if (short) 46.dp else 62.dp
        val capsule = RoundedCornerShape(barHeight / 2)
        // On a tablet it stays a phone's width, in the middle, instead of stretching edge to edge.
        Box(Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = if (short) 4.dp else 8.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.widthIn(max = dev.stow.android.ui.FloatingBarMaxWidth).fillMaxWidth().height(barHeight)
                    .shadow(10.dp, capsule, ambientColor = Color.Black.copy(alpha = 0.18f), spotColor = Color.Black.copy(alpha = 0.18f))
                    .clip(capsule).background(Stow.colors.raised)
                    .border(0.5.dp, Stow.colors.divider.copy(alpha = 0.6f), capsule)
                    .padding(4.dp)) {
                tabs.forEach { tab ->
                    // The tab whose stack is showing stays lit on the screens pushed over it.
                    val selected = ownerTab == tab.route
                    // The highlight and colour move to the new tab quickly; the screen itself switches at once.
                    val tint by animateColorAsState(if (selected) Stow.colors.accent else Stow.colors.text,
                                                    tween(dev.stow.android.ui.Motion.SHORT), label = "tab")
                    val highlight by animateColorAsState(if (selected) Stow.colors.chip else Color.Transparent,
                                                         tween(dev.stow.android.ui.Motion.SHORT), label = "tab-highlight")
                    val tabModifier = Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(barHeight / 2 - 4.dp))
                        .drawBehind { drawRect(highlight) }
                        .selectable(selected, role = androidx.compose.ui.semantics.Role.Tab) { onSelect(tab.route) }
                    // Its line height goes with its size (the default's is fixed, and with large text was
                    // taller than the room under the icon, which made the fitting shrink every label).
                    val label = @Composable { modifier: Modifier ->
                        Text(tab.label, fontSize = labelSize, lineHeight = 1.2.em, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1, softWrap = false,
                             autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = labelSize, stepSize = 0.5.sp),
                             modifier = modifier)
                    }
                    if (short) {
                        Row(tabModifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(tab.selected, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(6.dp))
                            label(Modifier.weight(1f, fill = false))
                        }
                    } else {
                        Column(tabModifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(tab.selected, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.height(2.dp))
                            label(Modifier.padding(horizontal = 2.dp))
                        }
                    }
                }
            }
        }
    }
}
