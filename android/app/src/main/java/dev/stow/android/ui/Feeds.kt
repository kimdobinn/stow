package dev.stow.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Subscriptions
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Download
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stow.android.data.Channel
import dev.stow.android.data.ChannelGroup
import dev.stow.android.data.ChannelPage
import dev.stow.android.data.Feeds
import dev.stow.android.data.SearchFilters
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import dev.stow.android.data.VideoItem
import kotlinx.coroutines.delay

/** A tab's large title with its toolbar buttons (search, settings), as in iOS. */
@Composable
fun LargeTitleBar(title: String, onSearch: () -> Unit, onSettings: () -> Unit) {
    // On a phone on its side, a smaller title on a lower bar, as iOS does there.
    val short = isShortScreen
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 12.dp, top = if (short) 4.dp else 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = if (short) StowType.title2 else StowType.largeTitle, color = Stow.colors.text, modifier = Modifier.weight(1f),
             maxLines = 1, overflow = TextOverflow.Ellipsis)
        ToolbarButton(Icons.Rounded.Search, "Search", onSearch)
        Spacer(Modifier.width(10.dp))
        val update = LocalUpdateAvailable.current
        ToolbarButton(Icons.Rounded.Settings, if (update) "Settings, update available" else "Settings", onSettings, dot = update)
    }
}

/** A round toolbar button on a light fill, with an optional dot (an update is out). */
@Composable
fun ToolbarButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, dot: Boolean = false) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box {
        Box(Modifier.size(44.dp).pressScale(interaction).clip(CircleShape).background(Stow.colors.chip)
                .clickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current,
                           onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = Stow.colors.text, modifier = Modifier.size(22.dp))
        }
        if (dot) UpdateDot(Modifier.align(Alignment.TopEnd).offset(x = (-3).dp, y = 3.dp))
    }
}

/** A navigation bar: back on the left, the title centered, actions on the right. */
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp)) {
        Box(Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(44.dp).clip(CircleShape)
                .clickable(onClickLabel = "Back", role = androidx.compose.ui.semantics.Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, contentDescription = "Back", tint = Stow.colors.accent,
                 modifier = Modifier.size(22.dp).offset(x = 4.dp))
        }
        Text(title, style = StowType.headline, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
             textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp))
        Row(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

/**
 * Pull down at the top, or pull up at the end of the list: with the Mac, asks it to check every
 * channel and YouTube's feeds now and waits for it; on its own, the phone checks them. After a
 * pull at the end, the list goes back to the top, where the fresh batch is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(onRefresh: suspend () -> Unit = {}, content: @Composable (LazyListState) -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    var fromEnd by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val restPx = with(LocalDensity.current) { 96.dp.toPx() }
    val pullUp = remember(restPx) {
        PullUp(threshold = restPx, busy = { refreshing }, onPull = { fromEnd = true; refreshing = true })
    }
    pullUp.onArmed = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            onRefresh()
            if (fromEnd) listState.animateScrollToItem(0)
            refreshing = false
            fromEnd = false
        }
    }
    PullToRefreshBox(isRefreshing = refreshing && !fromEnd, onRefresh = { refreshing = true }, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clipToBounds().nestedScroll(pullUp)) {
            content(listState)
            // The spinner rises from the top of the tabs (which float over the list's end), not from under them.
            Box(Modifier.matchParentSize().padding(bottom = tabBarSpace()).clipToBounds()) {
                PullUpIndicator(pullUp, refreshing && fromEnd, restPx)
            }
        }
    }
}

/**
 * Like YouTube's Home: everything YouTube recommends, from any channel. Chips after "All" are your
 * channel groups: one shows only its channels, newest first, ending in "You're all caught up".
 * Long-press a group's chip to edit it; "+" makes one.
 */
@Composable
fun HomeScreen(
    recommended: List<VideoItem>, everything: List<VideoItem>, groups: List<ChannelGroup>, avatars: Map<String, String?>,
    actions: VideoActions, todaySeconds: Long,
    onReport: () -> Unit, onSearch: () -> Unit, onSettings: () -> Unit,
    onRefresh: suspend () -> Unit, onNewGroup: () -> Unit, onEditGroup: (String) -> Unit,
    alarmMac: String? = null, onRemote: () -> Unit = {},
    update: String? = null, onUpdate: () -> Unit = {}, onHideUpdate: () -> Unit = {},
    /** Standalone mode's banners and empty state; null with the Mac. */
    standalone: StandaloneHome? = null,
    /** Videos you're partway through, for the shelf above the feed (hidden when empty). */
    continueWatching: List<VideoItem> = emptyList(),
    onRemoveFromContinueWatching: (VideoItem) -> Unit = {},
    /** YouTube's next pages of recommendations; null when there's no asking for them. */
    more: MorePages? = null,
) {
    var groupId by rememberSaveable { mutableStateOf<String?>(null) }
    var showWatched by rememberSaveable { mutableStateOf(false) }
    val group = groups.firstOrNull { it.id == groupId }
    Column(Modifier.fillMaxSize()) {
        LargeTitleBar("Home", onSearch, onSettings)
        // The banners open and fold away (the feed slides with them) instead of popping; each keeps
        // its last text while it folds.
        val lastAlarm = rememberLast(alarmMac)
        Appear(alarmMac != null, enter = Motion.ExpandIn, exit = Motion.CollapseOut) { lastAlarm?.let { AlarmBanner(it, onRemote) } }
        val lastUpdate = rememberLast(update)
        Appear(update != null, enter = Motion.ExpandIn, exit = Motion.CollapseOut) { lastUpdate?.let { UpdateBanner(it, onUpdate, onHideUpdate) } }
        val lastStandalone = rememberLast(standalone)
        Appear(standalone?.expiredBanner == true, enter = Motion.ExpandIn, exit = Motion.CollapseOut) {
            lastStandalone?.let { ExpiredBanner(it.onSignIn, it.onDismissExpired) }
        }
        Appear(standalone != null && !standalone.expiredBanner && standalone.signInPrompt && !standalone.signedIn,
               enter = Motion.ExpandIn, exit = Motion.CollapseOut) {
            lastStandalone?.let { SignInPromptCard(it.onSignIn, it.onDismissPrompt) }
        }
        ChipRow {
            Chip("All", group == null, onClick = { groupId = null })
            groups.forEach { g ->
                Chip(g.name, group?.id == g.id, onClick = { groupId = if (group?.id == g.id) null else g.id },
                     onLongClick = { onEditGroup(g.id) })
            }
            Chip(if (groups.isEmpty()) "New group" else "", false, onClick = onNewGroup,
                 leading = { Icon(Icons.Filled.Add, contentDescription = "New group", tint = Stow.colors.text, modifier = Modifier.size(18.dp)) })
        }
        val columns = cardColumns
        // Only the recommendations go on and on, as on YouTube; a group ends at its channels' newest.
        val homeMore = more?.takeIf { group == null && recommended.isNotEmpty() }
        Refreshable(onRefresh) { listState ->
            LoadMoreNearEnd(listState, homeMore, recommended.size)
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = tabBarPadding()) {
                topAnchor()
                if (group == null) {
                    // Like YouTube's shelves: above the feed, scrolling sideways; gone when there's nothing to go back to.
                    if (continueWatching.isNotEmpty()) item(key = "continue-watching", contentType = "shelf") {
                        ContinueWatchingShelf(continueWatching, actions, onRemoveFromContinueWatching, itemMotion())
                    }
                    // YouTube's recommendations; your channels' newest until the Mac has shared them.
                    val videos = recommended.ifEmpty { everything.filter { !it.watched } }
                    if (standalone != null && standalone.followsNone && videos.isEmpty()) {
                        item(key = "follow-some") { Box(itemMotion()) { FollowSomeChannels(standalone, onSearch) } }
                        return@LazyColumn
                    }
                    if (recommended.isEmpty()) {
                        val note = when {
                            standalone == null -> "YouTube's recommendations come through the Mac: keep Stow there signed in to YouTube. Until then, here's what's new from your channels."
                            standalone.signedIn -> "YouTube's recommendations show here after the next check. Until then, here's what's new from your channels."
                            else -> "What's new from your channels. Sign in to YouTube in Settings to see its recommendations here too."
                        }
                        item(key = "no-recs") {
                            Text(note, style = StowType.footnote, color = Stow.colors.secondaryText, modifier = itemMotion().padding(horizontal = 16.dp, vertical = 4.dp))
                        }
                    }
                    // New videos after a refresh fade in while the rest slide down; switching chips fades one list into the other.
                    videoCards(videos, columns, { "all-" + it.id }) { v, m -> VideoCard(v, avatars[v.video.channelId], actions, m) }
                    moreOrEnd(homeMore) {
                        EndNote(modifier = itemMotion(), text = when {
                                    standalone != null && videos.isEmpty() -> "Nothing here yet. Pull down to check your channels."
                                    standalone != null -> "That's everything for now. Pull up to check for new videos."
                                    videos.isEmpty() -> "Nothing here yet. Pull down to ask the Mac for videos."
                                    else -> "That's everything for now. Pull up for a fresh batch."
                                })
                    }
                } else {
                    val videos = Feeds.group(group, everything)
                    val fresh = videos.filter { !it.watched }
                    val watched = videos.filter { it.watched }
                    if (group.channels.isEmpty()) {
                        item(key = "empty-group") {
                            Column(itemMotion().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                EmptyState("“${group.name}” has no channels yet.")
                                TextButton(onClick = { onEditGroup(group.id) }) { Text("Add channels", color = Color3D()) }
                            }
                        }
                    } else {
                        videoCards(fresh, columns, { "g-" + it.id }) { v, m -> VideoCard(v, avatars[v.video.channelId], actions, m) }
                        item(key = "caught-up") {
                            CaughtUp(todaySeconds, watched.size, showWatched, onToggle = { showWatched = !showWatched }, onReport = onReport,
                                     what = "That's everything new from ${group.name}.", modifier = itemMotion())
                        }
                        if (showWatched) videoCards(watched, columns, { "gw-" + it.id }) { v, m -> VideoCard(v, avatars[v.video.channelId], actions, m) }
                    }
                }
            }
        }
    }
}

/** What Home shows only in standalone mode. */
data class StandaloneHome(
    val signedIn: Boolean,
    /** YouTube signed the phone out, and the banner wasn't closed. */
    val expiredBanner: Boolean,
    /** Just switched from the Mac: offer the phone's own sign-in. */
    val signInPrompt: Boolean,
    val followsNone: Boolean,
    val onSignIn: () -> Unit,
    val onDismissExpired: () -> Unit,
    val onDismissPrompt: () -> Unit,
    val onAddChannel: () -> Unit,
    val onImport: () -> Unit,
)

/** "YouTube signed you out": sign in again, or close it until the next time. */
@Composable
private fun ExpiredBanner(onSignIn: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(Stow.colors.chip).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("YouTube signed you out.", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Stow.colors.text,
             maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        TextButton(onClick = onSignIn) { Text("Sign in", color = Color3D(), fontWeight = FontWeight.SemiBold) }
        IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Stow.colors.secondaryText, modifier = Modifier.size(18.dp)) }
    }
}

/** After switching from the Mac: its sign-in stayed there. */
@Composable
private fun SignInPromptCard(onSignIn: () -> Unit, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
               .background(Stow.colors.chip).padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
        Text("Sign in to YouTube on this phone for Home, Subscriptions and members-only videos.",
             style = StowType.subheadline, color = Stow.colors.text, modifier = Modifier.padding(end = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDismiss) { Text("Not now", color = Stow.colors.secondaryText) }
            TextButton(onClick = onSignIn) { Text("Sign in", color = Color3D(), fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** Standalone Home before any channel is followed. */
@Composable
private fun FollowSomeChannels(standalone: StandaloneHome, onSearch: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Follow channels to see their new videos here", style = StowType.title3, color = Stow.colors.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        PillButton("Add a channel", Icons.Filled.Add, standalone.onAddChannel, filled = true)
        if (standalone.signedIn) {
            Spacer(Modifier.height(10.dp))
            PillButton("Import from YouTube", Icons.Rounded.Subscriptions, standalone.onImport)
        }
        Spacer(Modifier.height(10.dp))
        PillButton("Search YouTube", Icons.Rounded.Search, onSearch)
    }
}

/** While the Mac's alarm plays (its push came in the last two hours): one tap to the remote. */
@Composable
private fun AlarmBanner(macName: String, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(Stow.colors.chip).clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Alarm, contentDescription = null, tint = Stow.colors.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text("Alarm playing on $macName", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Stow.colors.text,
             maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(" · Open remote", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color3D(), maxLines = 1)
    }
}

/** The end of Home, instead of an endless feed. */
@Composable
private fun CaughtUp(todaySeconds: Long, watchedCount: Int, showingWatched: Boolean, onToggle: () -> Unit, onReport: () -> Unit,
                     what: String = "That's everything new from your channels.", modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(60.dp).clip(CircleShape).background(StowGradient), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("You're All Caught Up", style = StowType.title3, color = Stow.colors.text)
        Spacer(Modifier.height(4.dp))
        Text(what, style = StowType.subheadline, color = Stow.colors.secondaryText, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text("Watched today: ${Format.minutes(todaySeconds)}", style = StowType.footnote, color = Stow.colors.secondaryText,
             modifier = Modifier.clickable(onClick = onReport).padding(4.dp))
        if (watchedCount > 0) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onToggle) {
                Text(if (showingWatched) "Hide watched videos" else "Show watched videos ($watchedCount)", color = Color3D())
            }
        }
    }
}

/** A channel on the Subscriptions row: one of the Mac's, or one from YouTube's feed. */
data class SubscriptionChannel(val id: String, val title: String, val avatarUrl: String?)

/**
 * Like YouTube's Subscriptions: new videos from every channel you subscribe to (YouTube's feed) and
 * every channel on the Mac, newest first. Channel avatars on top filter it; "All" lists them.
 */
@Composable
fun SubscriptionsScreen(
    feed: List<VideoItem>, channels: List<SubscriptionChannel>, actions: VideoActions,
    onAllChannels: () -> Unit, onSearch: () -> Unit, onSettings: () -> Unit, onRefresh: suspend () -> Unit,
    emptyText: String = "No videos yet. Pull down to ask the Mac for new ones.",
    endText: String = "That's everything for now. Pull up for new videos.",
    /** YouTube's next pages of the feed (older videos); null when there's no asking for them. */
    more: MorePages? = null,
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val avatars = channels.associate { it.id to it.avatarUrl }
    val shown = feed.filter { selected == null || it.video.channelId == selected }
    Column(Modifier.fillMaxSize()) {
        LargeTitleBar("Subscriptions", onSearch, onSettings)
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(channels, key = { it.id }) { channel ->
                    Column(
                        Modifier.width(72.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                            .clickable { selected = if (selected == channel.id) null else channel.id }.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // The ring and the dimming of the other names change quickly rather than blinking.
                        val ring by animateColorAsState(if (selected == channel.id) Stow.colors.accent else Color.Transparent,
                                                        tween(Motion.SHORT), label = "ring")
                        val name by animateColorAsState(if (selected == null || selected == channel.id) Stow.colors.text else Stow.colors.secondaryText,
                                                        tween(Motion.SHORT), label = "name")
                        Box(Modifier.border(2.dp, ring, CircleShape).padding(3.dp)) { ChannelAvatar(channel.avatarUrl, 52.dp, name = channel.title) }
                        Spacer(Modifier.height(4.dp))
                        Text(channel.title, fontSize = 11.sp, color = name,
                             maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
            TextButton(onClick = onAllChannels) { Text("All", color = Color3D(), fontWeight = FontWeight.Medium) }
        }
        // The picked channel's row opens under the avatars (and folds away), keeping its name while it folds.
        val lastSelected = rememberLast(selected)
        Appear(selected != null, enter = Motion.ExpandIn, exit = Motion.CollapseOut) {
            val id = lastSelected.orEmpty()
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(channels.firstOrNull { it.id == id }?.title.orEmpty(), fontWeight = FontWeight.Medium, color = Stow.colors.text, modifier = Modifier.weight(1f))
                TextButton(onClick = { actions.openChannel(id) }) { Text("View channel", color = Color3D()) }
            }
        }
        val columns = cardColumns
        // One channel's row ends at what's loaded; the whole feed goes on into older pages.
        val feedMore = more?.takeIf { selected == null && shown.isNotEmpty() }
        Refreshable(onRefresh) { listState ->
            LoadMoreNearEnd(listState, feedMore, shown.size)
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = tabBarPadding()) {
                topAnchor()
                if (shown.isEmpty()) item(key = "empty") { Box(itemMotion()) { EmptyState(emptyText) } }
                videoCards(shown, columns, { it.id }) { v, m -> VideoCard(v, avatars[v.video.channelId], actions, m) }
                if (shown.isNotEmpty()) moreOrEnd(feedMore) { EndNote(endText, itemMotion()) }
            }
        }
    }
}

/** A feed's next pages from YouTube: whether there are more, being read, or failed; `load` asks for the next. */
class MorePages(val hasMore: Boolean, val loading: Boolean, val failed: Boolean, val load: () -> Unit)

/** Rows before the end at which the next page is asked for, so it's usually in before you get there. */
private const val LOAD_AHEAD = 6

/** Asks for the next page as the list's last rows come on screen, and again after each page while they still are. */
@Composable
private fun LoadMoreNearEnd(listState: LazyListState, more: MorePages?, size: Int) {
    val load by rememberUpdatedState(more?.load)
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 1 - LOAD_AHEAD
        }
    }
    val ask = more != null && more.hasMore && !more.failed && !more.loading
    LaunchedEffect(nearEnd, ask, size) { if (nearEnd && ask) load?.invoke() }
}

/** The end of a feed: a spinner while YouTube has more, "Try again" when reading it failed, else `end`. */
private fun LazyListScope.moreOrEnd(more: MorePages?, end: @Composable LazyItemScope.() -> Unit) {
    when {
        more != null && more.failed -> item(key = "more-failed") {
            Column(itemMotion().fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn't load more videos.", style = StowType.footnote, color = Stow.colors.secondaryText)
                TextButton(onClick = more.load) { Text("Try again", color = Color3D()) }
            }
        }
        more != null && more.hasMore -> item(key = "more") {
            Box(itemMotion().fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = Stow.colors.secondaryText)
            }
        }
        else -> item(key = "end", content = end)
    }
}

/** The line at the end of a feed. */
@Composable
private fun EndNote(text: String, modifier: Modifier = Modifier) {
    Text(text, style = StowType.footnote, color = Stow.colors.secondaryText, textAlign = TextAlign.Center,
         modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp))
}

/** Links and text buttons: the accent. */
@Composable
fun Color3D() = Stow.colors.accent

/** Every channel: the Mac's, then the rest you subscribe to. */
@Composable
fun ChannelsScreen(channels: List<SubscriptionChannel>, counts: Map<String, Int>, onOpen: (String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackTopBar("All channels", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = tabBarPadding()) {
            items(channels, key = { it.id }) { channel ->
                Row(itemMotion().fillMaxWidth().clickable { onOpen(channel.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ChannelAvatar(channel.avatarUrl, 48.dp, name = channel.title)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(channel.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1)
                        Text(Format.count(counts[channel.id] ?: 0, "recent video"), fontSize = 12.sp, color = Stow.colors.secondaryText, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** How many grey placeholder rows show while a list loads. */
private const val PLACEHOLDERS = 5

private enum class ChannelTab(val label: String) { VIDEOS("Videos"), LIVE("Live") }

/** What a channel's page loads and shows (pure, so it's tested). */
object ChannelPageRules {
    /**
     * What the page loads on: again on a retry, and in standalone when the channel stops being
     * followed (removed from its own page), so it shows YouTube's videos and Follow like any other
     * channel. `followed` is null with the Mac, whose channels come and go with its own checks.
     */
    data class LoadKey(val attempt: Int, val followed: Boolean?)

    fun loadKey(attempt: Int, standalone: Boolean, followed: Boolean) = LoadKey(attempt, followed.takeIf { standalone })

    /** A channel that isn't followed gets its latest videos from YouTube; a followed one has its own. */
    fun loads(followed: Boolean) = !followed

    /** The header (and Follow) shows for a followed channel, one with videos, or in standalone, one whose name is known (while loading). */
    fun showsHeader(followed: Boolean, hasVideos: Boolean, standalone: Boolean, title: String) =
        followed || hasVideos || (standalone && title.isNotEmpty())

    /** The name to show: the current one, or the last one seen (it stays after unfollowing). */
    fun title(current: String, lastSeen: String) = current.ifEmpty { lastSeen }
}

/** A channel's page: its header, then its videos, and its past live streams under Live, like YouTube. */
@Composable
fun ChannelScreen(
    channel: Channel?, title: String, videos: List<VideoItem>, actions: VideoActions,
    groupNames: List<String>, onGroups: () -> Unit, onBack: () -> Unit,
    /** For a channel the Mac doesn't follow: its latest videos, loaded from YouTube on the phone. */
    page: ChannelPage? = null, loading: Boolean = false, loadError: String? = null, onRetry: () -> Unit = {},
    /** Its picture, as last seen (kept after unfollowing while YouTube's page loads). */
    avatarUrl: String? = null,
    /** Standalone: Follow / Following, and pull to check the channels. */
    follow: FollowState? = null, onRefresh: (suspend () -> Unit)? = null,
    /** "Download new videos automatically": on or off, for a followed channel (null: not offered). */
    autoDownload: Boolean? = null, onAutoDownload: (Boolean) -> Unit = {},
) {
    var oldestFirst by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(ChannelTab.VIDEOS) }
    val (uploads, streams) = Feeds.split(videos)
    val listed = if (tab == ChannelTab.LIVE) streams else uploads
    Column(Modifier.fillMaxSize()) {
        BackTopBar(title, onBack)
        if (!ChannelPageRules.showsHeader(channel != null, videos.isNotEmpty(), follow != null, title)) {
            when {
                // Grey rows shaped like the videos while they load, so the page doesn't jump when they come.
                loading -> Column(Modifier.padding(top = 8.dp)) { repeat(PLACEHOLDERS) { PlaceholderRow() } }
                loadError != null -> LoadError(loadError, onRetry)
                else -> EmptyState("No videos from this channel.")
            }
            return
        }
        val list: @Composable (androidx.compose.foundation.lazy.LazyListState?) -> Unit = { listState -> LazyColumn(Modifier.fillMaxSize(), state = listState ?: rememberLazyListState(), contentPadding = tabBarPadding()) {
            item(key = "header") {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelAvatar(channel?.avatarUrl ?: page?.avatarUrl ?: avatarUrl ?: LocalChannelAvatars.current[videos.firstOrNull()?.video?.channelId], 72.dp, name = title)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Stow.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(channel?.handle ?: page?.handle, Format.count(videos.size, "recent video")).joinToString(" · "),
                             fontSize = 13.sp, color = Stow.colors.secondaryText)
                        Appear(autoDownload == true, enter = Motion.ExpandIn, exit = Motion.CollapseOut) {
                            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Download, contentDescription = null, tint = Stow.colors.secondaryText, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New videos download automatically", fontSize = 13.sp, color = Stow.colors.secondaryText)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            follow?.let { FollowPill(it) }
                            PillButton(if (groupNames.isEmpty()) "Add to group" else groupNames.joinToString(", "),
                                       if (groupNames.isEmpty()) Icons.Filled.Add else Icons.Rounded.Check, onGroups)
                        }
                    }
                    if (autoDownload != null) ChannelMenu(autoDownload, onAutoDownload)
                }
                if (channel == null) {
                    Text(when {
                             follow != null -> "Not followed yet: these are its latest videos on YouTube. Follow it and Stow checks it for new ones."
                             page != null -> "Not followed on the Mac yet. Add it to a group and the Mac follows it."
                             else -> "Not followed on the Mac yet: these are its videos from your YouTube feeds and searches. Add it to a group and the Mac follows it."
                         },
                         fontSize = 13.sp, color = Stow.colors.secondaryText, modifier = Modifier.padding(horizontal = 16.dp))
                }
                ChipRow {
                    ChannelTab.entries.forEach { t -> Chip(t.label, tab == t, onClick = { tab = t }) }
                    Spacer(Modifier.width(8.dp))
                    Chip("Latest", !oldestFirst, onClick = { oldestFirst = false })
                    Chip("Oldest", oldestFirst, onClick = { oldestFirst = true })
                }
            }
            val sorted = if (oldestFirst) listed.reversed() else listed
            if (loading) item("loading") {
                Row(itemMotion().fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.CircularProgressIndicator(color = Stow.colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Getting the latest videos from YouTube…", fontSize = 13.sp, color = Stow.colors.secondaryText)
                }
            } else if (loadError != null) item("error") { Box(itemMotion()) { LoadError(loadError, onRetry) } }
            if (sorted.isEmpty() && !loading) item("empty") { Box(itemMotion()) { EmptyState(if (tab == ChannelTab.LIVE) "No past live streams." else "No recent videos.") } }
            // Latest ↔ Oldest and Videos ↔ Live slide and fade the rows instead of swapping them.
            items(sorted, key = { it.id }) { item -> VideoRow(item, actions, showChannel = false, modifier = itemMotion()) }
        } }
        if (onRefresh != null) Refreshable(onRefresh) { list(it) } else list(null)
    }
}

/** A followed channel's ⋮ menu: "Download new videos automatically", ticked while it's on. */
@Composable
private fun ChannelMenu(autoDownload: Boolean, onAutoDownload: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(androidx.compose.material.icons.Icons.Filled.MoreVert, contentDescription = "Channel options", tint = Stow.colors.secondaryText)
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            androidx.compose.material3.DropdownMenuItem(
                text = {
                    Column {
                        Text("Download new videos automatically")
                        Text("Each new one, as if you tapped Download", style = StowType.footnote, color = Stow.colors.secondaryText)
                    }
                },
                leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                trailingIcon = { if (autoDownload) Icon(Icons.Rounded.Check, contentDescription = "On", tint = Stow.colors.accent) },
                onClick = {
                    open = false
                    onAutoDownload(!autoDownload)
                },
            )
        }
    }
}

/** Standalone: whether this phone follows the channel, and the two ways to change it. */
data class FollowState(val followed: Boolean, val onFollow: () -> Unit, val onUnfollow: () -> Unit)

/** "Follow" (the screen's primary action) or "Following", whose menu removes the channel. */
@Composable
private fun FollowPill(state: FollowState) {
    if (!state.followed) {
        PillButton("Follow", Icons.Filled.Add, state.onFollow, filled = true)
        return
    }
    var menu by remember { mutableStateOf(false) }
    Box {
        PillButton("Following", Icons.Rounded.Check, { menu = true })
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("Remove channel", color = androidx.compose.ui.graphics.Color(0xFFFF3B30)) },
                                                        onClick = { menu = false; state.onUnfollow() })
        }
    }
}

/** Couldn't reach YouTube: the reason and a way to try again. */
@Composable
private fun LoadError(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Couldn't get this channel's videos from YouTube.", style = StowType.subheadline, color = Stow.colors.text, textAlign = TextAlign.Center)
        Text(message, style = StowType.footnote, color = Stow.colors.secondaryText, textAlign = TextAlign.Center,
             maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        TextButton(onClick = onRetry) { Text("Try Again", color = Stow.colors.accent) }
    }
}

/**
 * Search, as in the YouTube app: as you type it suggests your recent searches and matching videos
 * you already have; search (the keyboard's button) looks through all of YouTube. The results have
 * YouTube's filter chips (upload date, length, sort); a new search starts without them.
 */
@Composable
fun SearchScreen(
    yourVideos: List<VideoItem>, itemsById: Map<String, VideoItem>, recent: List<String>, actions: VideoActions,
    onSearch: suspend (String, SearchFilters) -> List<String>, onRemoveRecent: (String) -> Unit,
    onPlay: (List<VideoItem>, VideoItem) -> Unit, onBack: () -> Unit,
) {
    var field by rememberSaveable(stateSaver = androidx.compose.ui.text.input.TextFieldValue.Saver) {
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(""))
    }
    var submitted by rememberSaveable { mutableStateOf<String?>(null) }
    var resultIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var uploadDate by rememberSaveable { mutableStateOf(SearchFilters.UploadDate.ANY) }
    var length by rememberSaveable { mutableStateOf(SearchFilters.Length.ANY) }
    var sort by rememberSaveable { mutableStateOf(SearchFilters.Sort.RELEVANCE) }
    val filters = SearchFilters(uploadDate, length, sort)

    /** Searches YouTube for `text` with `with` (a new search: none; a chip: the changed set). */
    fun search(text: String, with: SearchFilters = SearchFilters()) {
        val q = text.trim()
        if (q.isEmpty()) return
        uploadDate = with.uploadDate
        length = with.length
        sort = with.sort
        field = androidx.compose.ui.text.input.TextFieldValue(q, androidx.compose.ui.text.TextRange(q.length))
        submitted = q
        resultIds = emptyList()
        error = null
        loading = true
        keyboard?.hide()
        focusManager.clearFocus()
        job?.cancel()
        job = scope.launch {
            try {
                resultIds = onSearch(q, with)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive) return@launch
                error = e.message?.lineSequence()?.firstOrNull()?.removePrefix("ERROR: ")?.takeIf { it.isNotBlank() } ?: "Check the connection and try again."
            } finally {
                // A newer search replaced this one: it's still loading.
                if (isActive) loading = false
            }
        }
    }

    // The keyboard comes up when Search opens, not each time it shows again (another tab, a screen over it).
    var focusedOnce by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val last = submitted
        when {
            last == null -> if (!focusedOnce) { focusedOnce = true; focus.requestFocus() }
            // Back after the app was closed: the results are gone, so search again (with the same chips).
            resultIds.none { it in itemsById } && !loading -> search(last, filters)
        }
    }

    val query = field.text.trim()
    val showingResults = submitted != null && query == submitted
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Stow.colors.text) }
            Row(Modifier.weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(50)).background(Stow.colors.chip)
                    .padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.text.BasicTextField(
                    value = field, onValueChange = { field = it }, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = Stow.colors.text),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Stow.colors.text),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { search(field.text) }),
                    modifier = Modifier.weight(1f).focusRequester(focus).padding(vertical = 10.dp),
                    decorationBox = { inner ->
                        if (field.text.isEmpty()) Text("Search YouTube", color = Stow.colors.secondaryText, fontSize = 16.sp)
                        inner()
                    },
                )
                // The clear button fades in with the first letter (and out with the last).
                Appear(field.text.isNotEmpty(), enter = fadeIn(tween(100)) + scaleIn(tween(Motion.SHORT), initialScale = 0.8f),
                       exit = fadeOut(tween(100))) {
                    IconButton(onClick = { field = androidx.compose.ui.text.input.TextFieldValue(""); focus.requestFocus(); keyboard?.show() },
                               modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = Stow.colors.secondaryText, modifier = Modifier.size(20.dp))
                    }
                }
                if (field.text.isEmpty()) Spacer(Modifier.height(36.dp))
            }
        }
        // YouTube's filters, over the results only; changing one searches again at once.
        Appear(showingResults, enter = Motion.ExpandIn, exit = Motion.CollapseOut) {
            ChipRow {
                FilterChip("Upload date", uploadDate, SearchFilters.UploadDate.entries, SearchFilters.UploadDate.ANY, { it.label }) {
                    submitted?.let { q -> search(q, filters.copy(uploadDate = it)) }
                }
                FilterChip("Length", length, SearchFilters.Length.entries, SearchFilters.Length.ANY, { it.label }) {
                    submitted?.let { q -> search(q, filters.copy(length = it)) }
                }
                FilterChip("Sort by", sort, SearchFilters.Sort.entries, SearchFilters.Sort.RELEVANCE, { it.label }) {
                    submitted?.let { q -> search(q, filters.copy(sort = it)) }
                }
            }
        }
        val columns = cardColumns
        LazyColumn(Modifier.fillMaxSize(), contentPadding = tabBarPadding()) {
            topAnchor()
            when {
                showingResults -> {
                    val results = resultIds.mapNotNull { itemsById[it] }
                    when {
                        // Grey cards shaped like the results while YouTube answers; the real ones fade in over them.
                        loading -> items(PLACEHOLDERS, key = { "ph-$it" }) { PlaceholderCard(itemMotion()) }
                        error != null -> item("error") {
                            Column(itemMotion().fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Couldn't search YouTube.", style = StowType.subheadline, color = Stow.colors.text)
                                Text(error.orEmpty(), style = StowType.footnote, color = Stow.colors.secondaryText, textAlign = TextAlign.Center,
                                     maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                                TextButton(onClick = { submitted?.let { search(it, filters) } }) { Text("Try Again", color = Stow.colors.accent) }
                            }
                        }
                        results.isEmpty() -> item("none") {
                            Box(itemMotion()) {
                                EmptyState(if (filters.isDefault) "No videos found for “$submitted”." else "No videos found for “$submitted” with these filters.")
                            }
                        }
                        else -> {
                            val resultActions = actions.copy(play = { onPlay(results, it) })
                            videoCards(results, columns, { "r-" + it.id }) { v, m -> VideoCard(v, LocalChannelAvatars.current[v.video.channelId], resultActions, m) }
                            item("note") { Box(itemMotion()) { EmptyState("Shorts and live streams are left out.", PaddingValues(24.dp)) } }
                        }
                    }
                }
                query.isEmpty() -> {
                    if (recent.isEmpty()) {
                        item("hint") { Box(itemMotion()) { EmptyState("Search all of YouTube. Shorts and live streams are left out.") } }
                    }
                    items(recent, key = { "h-$it" }) { text -> SuggestionRow(text, history = true, onClick = { search(text) }, onRemove = { onRemoveRecent(text) }, modifier = itemMotion()) }
                }
                else -> {
                    // What you're typing: these change with every letter, so they update at once (as
                    // YouTube's suggestions do) rather than fading and sliding on each keystroke.
                    item("search-for") { SuggestionRow(query, history = false, onClick = { search(query) }) }
                    val words = query.lowercase().split(" ").filter { it.isNotEmpty() }
                    val pastMatches = recent.filter { r -> !r.equals(query, ignoreCase = true) && words.all { it in r.lowercase() } }.take(5)
                    items(pastMatches, key = { "h-$it" }) { text -> SuggestionRow(text, history = true, onClick = { search(text) }, onRemove = { onRemoveRecent(text) }) }
                    val yours = yourVideos.filter { item ->
                        val text = (item.video.title + " " + item.video.channelTitle).lowercase()
                        words.all { it in text }
                    }
                    if (yours.isNotEmpty()) {
                        item("yours") {
                            Text("Your videos", style = StowType.footnote, fontWeight = FontWeight.SemiBold, color = Stow.colors.secondaryText,
                                 modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp))
                        }
                        items(yours, key = { "y-" + it.id }) { VideoRow(it, actions) }
                    }
                }
            }
        }
    }
}

/**
 * One of the search results' filter chips: its name until something is picked ("Upload date"),
 * then the pick ("This week"), filled. Tapping opens its choices, the current one checked.
 */
@Composable
private fun <T> FilterChip(name: String, value: T, options: List<T>, none: T, label: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Chip(if (value == none) name else label(value), value != none, onClick = { open = true }, trailing = {
            Icon(androidx.compose.material.icons.Icons.Filled.ArrowDropDown, contentDescription = null,
                 tint = if (value != none) Stow.colors.chipSelectedText else Stow.colors.text, modifier = Modifier.size(18.dp))
        })
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label(option)) },
                    trailingIcon = { if (option == value) Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = Stow.colors.accent) },
                    onClick = {
                        open = false
                        if (option != value) onPick(option)
                    },
                )
            }
        }
    }
}

/** A search suggestion: a past search (with a clock, removable) or "search for what you typed". */
@Composable
private fun SuggestionRow(text: String, history: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp).height(52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (history) Icons.Rounded.History else Icons.Rounded.Search, contentDescription = null,
             tint = Stow.colors.secondaryText, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(text, fontSize = 16.sp, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(Icons.Rounded.Close, contentDescription = "Remove “$text”", tint = Stow.colors.secondaryText, modifier = Modifier.size(18.dp))
            }
        }
    }
}
