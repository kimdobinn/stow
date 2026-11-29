package dev.stow.android.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stow.android.data.Playlist
import dev.stow.android.data.VideoItem
import dev.stow.android.data.WatchHistory

/** Who you are, at the top of the You page. */
enum class YouAccount { SIGNED_IN, SIGNED_OUT, MAC }

/**
 * The You page, as in the YouTube app: your history and playlists, with your downloads, the
 * channels you follow and your watch time a tap away.
 */
@Composable
fun YouScreen(
    account: YouAccount, history: List<VideoItem>, playlists: List<Playlist>, byId: Map<String, VideoItem>,
    downloadsText: String, channelsText: String, watchedToday: String, actions: VideoActions,
    onSearch: () -> Unit, onSettings: () -> Unit, onSignIn: () -> Unit, onHistory: () -> Unit,
    onRemoveFromHistory: (VideoItem) -> Unit, onOpenPlaylist: (String) -> Unit, onNewPlaylist: (String) -> Unit,
    onDownloads: () -> Unit, onChannels: () -> Unit, onReport: () -> Unit,
) {
    var newPlaylist by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        LargeTitleBar("You", onSearch, onSettings)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            item(key = "account") { AccountHeader(account, onSignIn) }

            item(key = "history-header") {
                SectionHeader("History") { if (history.isNotEmpty()) ViewAll(onHistory) }
            }
            item(key = "history") {
                if (history.isEmpty()) {
                    EmptyState("Videos you watch show up here.", PaddingValues(horizontal = 32.dp, vertical = 20.dp))
                } else {
                    val shelfActions = actions.copy(removeFromHistory = onRemoveFromHistory)
                    LazyRow(state = rememberShelfState(history.firstOrNull()?.id), contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(history.take(SHELF), key = { "h-" + it.id }) { item ->
                            ShelfCard(item, shelfActions, null, 180.dp, itemMotion())
                        }
                    }
                }
            }

            item(key = "playlists-header") { SectionHeader("Playlists") }
            item(key = "playlists") {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    item(key = "new") { NewPlaylistCard { newPlaylist = true } }
                    items(playlists, key = { it.id }) { playlist ->
                        PlaylistCard(playlist, playlist.videoIds.firstNotNullOfOrNull { byId[it] }) { onOpenPlaylist(playlist.id) }
                    }
                }
            }

            item(key = "rows") {
                Column(Modifier.padding(top = 24.dp)) {
                    HorizontalDivider(thickness = 0.5.dp, color = Stow.colors.divider)
                    YouRow(Icons.Rounded.History, Color(0xFF8E8E93), "History", "Everything you've watched here", onHistory)
                    YouRow(Icons.Rounded.Download, Color(0xFF007AFF), "Your downloads", downloadsText, onDownloads)
                    YouRow(Icons.Rounded.Subscriptions, Color(0xFFFF3B30), "Your channels", channelsText, onChannels)
                    YouRow(Icons.Rounded.Timer, Color(0xFF34C759), "Time watched", watchedToday, onReport)
                    YouRow(Icons.Rounded.Settings, Color(0xFF8E8E93), "Settings", "Theme, downloads, the app", onSettings, last = true)
                }
            }
        }
    }
    if (newPlaylist) {
        NameDialog("New playlist", "", onDismiss = { newPlaylist = false }) { name ->
            newPlaylist = false
            onNewPlaylist(name)
        }
    }
}

/** A round picture and what this phone is to YouTube: signed in, not, or the Mac's. */
@Composable
private fun AccountHeader(account: YouAccount, onSignIn: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(StowGradient), contentAlignment = Alignment.Center) {
            Icon(if (account == YouAccount.MAC) Icons.Rounded.Laptop else Icons.Rounded.Person, contentDescription = null,
                 tint = Color.White, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(when (account) {
                YouAccount.SIGNED_IN -> "Signed in to YouTube"
                YouAccount.SIGNED_OUT -> "Not signed in"
                YouAccount.MAC -> "Paired with your Mac"
            }, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Stow.colors.text)
            Text(when (account) {
                YouAccount.SIGNED_IN -> "Your Home, Subscriptions and members-only videos"
                YouAccount.SIGNED_OUT -> "Optional: for Home, Subscriptions and members-only videos"
                YouAccount.MAC -> "Your Mac follows your channels and sends videos here"
            }, style = StowType.footnote, color = Stow.colors.secondaryText)
            if (account == YouAccount.SIGNED_OUT) {
                Spacer(Modifier.height(8.dp))
                PillButton("Sign in", null, onSignIn, filled = true)
            }
        }
    }
}

@Composable
private fun ViewAll(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text("View all", color = Stow.colors.accent, fontWeight = FontWeight.SemiBold) }
}

/** One of the page's links, in the Settings rows' style. */
@Composable
private fun YouRow(icon: ImageVector, tint: Color, title: String, subtitle: String, onClick: () -> Unit, last: Boolean = false) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = StowType.body, color = Stow.colors.text)
                Text(subtitle, style = StowType.footnote, color = Stow.colors.secondaryText)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Stow.colors.secondaryText,
                 modifier = Modifier.size(22.dp))
        }
        if (!last) HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = Stow.colors.divider)
    }
}

/**
 * Everything you've watched here, newest first, under Today, Yesterday, the weekday and then the
 * date. Each video's menu can take it out; the ⋮ menu clears it all.
 */
@Composable
fun HistoryScreen(history: List<Pair<VideoItem, Long>>, actions: VideoActions, onRemove: (VideoItem) -> Unit,
                  onClear: () -> Unit, onBack: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        BackTopBar("History", onBack) {
            if (history.isNotEmpty()) Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "History options", tint = Stow.colors.text)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Clear all history", color = Color(0xFFFF3B30)) },
                                     onClick = { menu = false; confirmClear = true })
                }
            }
        }
        if (history.isEmpty()) {
            EmptyState("No history yet. Videos you watch show up here.")
            return
        }
        val rowActions = actions.copy(removeFromHistory = onRemove)
        val today = java.time.LocalDate.now()
        val days = remember(history) { history.groupBy { (_, at) -> WatchHistory.dayLabel(at, today) }.entries.toList() }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            days.forEach { (day, entries) ->
                item(key = "d-$day") { SectionHeader(day, itemMotion()) }
                items(entries, key = { (item, _) -> "h-" + item.id }) { (item, _) -> VideoRow(item, rowActions, modifier = itemMotion()) }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all history?") },
            text = { Text("Every video leaves your history on this phone. Your downloads, playlists and where you left off stay.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClear() }) { Text("Clear", color = Color(0xFFFF3B30), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

/** How many videos the You page's history row shows. */
private const val SHELF = 12
