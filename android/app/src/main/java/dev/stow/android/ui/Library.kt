package dev.stow.android.ui

import dev.stow.android.i18n.tr
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import dev.stow.android.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.stow.android.data.Channel
import dev.stow.android.data.DownloadSort
import dev.stow.android.data.Playlist
import dev.stow.android.data.VideoItem
import dev.stow.android.data.WatchFilter

fun List<VideoItem>.sortedFor(sort: DownloadSort): List<VideoItem> = when (sort) {
    DownloadSort.RECENTLY_DOWNLOADED -> sortedByDescending { it.local?.downloadedAt ?: it.local?.updatedAt ?: 0 }
    DownloadSort.NEWEST -> sortedByDescending { it.video.publishedAt?.time ?: 0 }
    DownloadSort.OLDEST -> sortedBy { it.video.publishedAt?.time ?: Long.MAX_VALUE }
    DownloadSort.CHANNEL -> sortedWith(compareBy<VideoItem> { it.video.channelTitle.lowercase() }.thenByDescending { it.video.publishedAt?.time ?: 0 })
    DownloadSort.LONGEST -> sortedByDescending { it.durationMs }
    DownloadSort.SHORTEST -> sortedBy { it.durationMs }
    DownloadSort.TITLE -> sortedBy { it.video.title.lowercase() }
}

/** Your downloads (sortable, groupable, filterable) and your playlists, like YouTube's You tab. */
@Composable
fun DownloadsScreen(
    all: List<VideoItem>, channels: List<Channel>, playlists: List<Playlist>, byId: Map<String, VideoItem>,
    sort: DownloadSort, groupByChannel: Boolean, storageText: String,
    actions: VideoActions, onSort: (DownloadSort) -> Unit, onGroup: (Boolean) -> Unit,
    onOpenPlaylist: (String) -> Unit, onNewPlaylist: (String) -> Unit, onSettings: () -> Unit,
    onDeleteMany: (List<VideoItem>) -> Unit,
    /** False while the watch page is open over the list. */
    backEnabled: Boolean = true,
) {
    var filter by rememberSaveable { mutableStateOf(WatchFilter.ALL) }
    // Searching the downloads (null: not searching); the list narrows as you type.
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    val searching = query != null
    fun shown(item: VideoItem) = query.let { it.isNullOrBlank() || dev.stow.android.data.DownloadSearch.matches(item, it) }
    // Picking downloads to delete: a long press on one starts it.
    var selecting by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var newPlaylist by remember { mutableStateOf(false) }
    val avatars = LocalChannelAvatars.current
    val downloading = all.filter { (it.isDownloading || it.state == dev.stow.android.data.DownloadState.FAILED) && shown(it) }
        .sortedByDescending { it.local?.updatedAt ?: 0 }
    val downloaded = all.filter { it.isPlayable && shown(it) }.filter {
        when (filter) {
            WatchFilter.ALL -> true
            WatchFilter.UNWATCHED -> !it.watched
            WatchFilter.WATCHED -> it.watched
        }
    }.sortedFor(sort)
    val pickedItems = all.filter { it.isPlayable && it.id in picked }
    fun toggle(ids: List<String>, on: Boolean) {
        selecting = true
        picked = if (on) (picked + ids).distinct() else picked - ids.toSet()
    }
    fun selection(item: VideoItem) = RowSelection(selecting, item.id in picked) { toggle(listOf(item.id), item.id !in picked) }
    fun stopSelecting() { selecting = false; picked = emptyList() }
    // Not while the watch page is open over the list: back closes that first. A selection made
    // while searching ends before the search does.
    androidx.activity.compose.BackHandler(enabled = searching && backEnabled) { query = null }
    androidx.activity.compose.BackHandler(enabled = selecting && backEnabled) { stopSelecting() }

    Column(Modifier.fillMaxSize()) {
        // Starting to pick crossfades the title into the selection bar (and back).
        val bar = when { selecting -> TitleBar.SELECTING; searching -> TitleBar.SEARCHING; else -> TitleBar.TITLE }
        AnimatedContent(bar, transitionSpec = {
            fadeIn(tween(Motion.SHORT)) togetherWith fadeOut(tween(100)) using SizeTransform(clip = false)
        }, label = "title") { shownBar ->
            if (shownBar == TitleBar.SELECTING) {
                SelectionBar(
                    count = pickedItems.size,
                    allPicked = downloaded.isNotEmpty() && downloaded.all { it.id in picked },
                    onAll = { all -> toggle(downloaded.map { it.id }, all) },
                    onDelete = { confirmDelete = true },
                    onClose = ::stopSelecting,
                )
            } else if (shownBar == TitleBar.SEARCHING) {
                DownloadsSearchBar(query.orEmpty(), onQuery = { query = it }, onClose = { query = null })
            } else {
                LargeTitleBar(tr("Downloads"), onSearch = { query = "" }, onSettings = onSettings)
            }
        }
        // Every row has a key and moves: picking folds the playlists and downloading sections away,
        // a finished download slides from Downloading to Downloaded, deleted ones collapse.
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        OnTabTap("downloads", listState)
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = tabBarPadding()) {
            if (!selecting && !searching) item(key = "playlists-header") { SectionHeader(tr("Playlists"), itemMotion()) }
            if (!selecting && !searching) item(key = "playlists") {
                LazyRow(itemMotion(), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { NewPlaylistCard { newPlaylist = true } }
                    items(playlists, key = { it.id }) { playlist ->
                        PlaylistCard(playlist, playlist.videoIds.firstNotNullOfOrNull { byId[it] }) { onOpenPlaylist(playlist.id) }
                    }
                }
            }
            if (downloading.isNotEmpty() && !selecting) {
                item(key = "downloading-header") { SectionHeader(tr("Downloading · %s", downloading.size), itemMotion()) }
                items(downloading, key = { "d-" + it.id }) { VideoRow(it, actions, modifier = itemMotion()) }
            }
            item(key = "downloaded-header") {
                SectionHeader(tr("Downloaded · %s", if (query.isNullOrBlank()) all.count { it.isPlayable } else downloaded.size), itemMotion()) {
                    Box {
                        TextButton(onClick = { sortMenu = true }) {
                            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, tint = Stow.colors.text, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(sort.label, color = Stow.colors.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            DownloadSort.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    trailingIcon = { if (option == sort) Icon(Icons.Filled.Check, contentDescription = null) },
                                    onClick = { sortMenu = false; onSort(option) },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(tr("Group by channel")) },
                                trailingIcon = { Checkbox(checked = groupByChannel, onCheckedChange = null) },
                                onClick = { sortMenu = false; onGroup(!groupByChannel) },
                            )
                        }
                    }
                }
            }
            item(key = "filters") {
                Box(itemMotion()) { ChipRow { WatchFilter.entries.forEach { f -> Chip(f.label, filter == f, onClick = { filter = f }) } } }
            }
            if (downloaded.isEmpty()) {
                item(key = "empty") { Box(itemMotion()) { EmptyState(when {
                    !query.isNullOrBlank() -> tr("No downloads match “%s”.", query!!.trim())
                    all.any { it.isPlayable } -> tr("Nothing matches this filter.")
                    else -> tr("No downloads yet. Tap any video to download it.")
                }) } }
            } else if (groupByChannel) {
                downloaded.groupBy { it.video.channelId }.entries
                    .sortedBy { (_, list) -> list.first().video.channelTitle.lowercase() }
                    .forEach { (channelId, list) ->
                        item(key = "g-$channelId") {
                            val allInGroup = list.all { it.id in picked }
                            Row(itemMotion().fillMaxWidth()
                                    .clickable { if (selecting) toggle(list.map { it.id }, !allInGroup) else actions.openChannel(channelId) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Appear(selecting, enter = fadeIn(tween(Motion.SHORT)) + expandHorizontally(Motion.enter(200)),
                                       exit = fadeOut(tween(100)) + shrinkHorizontally(Motion.exit(150))) {
                                    SelectionMark(allInGroup, Modifier.padding(end = 10.dp))
                                }
                                ChannelAvatar(avatars[channelId], 28.dp, name = list.first().video.channelTitle)
                                Spacer(Modifier.width(10.dp))
                                Text(plain(list.first().video.channelTitle), fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Stow.colors.text,
                                     modifier = Modifier.weight(1f))
                                Text("${list.size}", fontSize = 13.sp, color = Stow.colors.secondaryText)
                            }
                        }
                        items(list, key = { "v-" + it.id }) { VideoRow(it, actions, showChannel = false, selection = selection(it), modifier = itemMotion()) }
                    }
            } else {
                items(downloaded, key = { "v-" + it.id }) { VideoRow(it, actions, selection = selection(it), modifier = itemMotion()) }
            }
            item(key = "storage") {
                Text(storageText, fontSize = 12.sp, color = Stow.colors.secondaryText,
                     modifier = itemMotion().fillMaxWidth().padding(16.dp))
            }
        }
    }

    if (newPlaylist) NameDialog(tr("New playlist"), "", onDismiss = { newPlaylist = false }) { onNewPlaylist(it); newPlaylist = false }
    if (confirmDelete) {
        val bytes = pickedItems.sumOf { it.local?.sizeBytes ?: 0 }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("Delete %s?", Format.count(pickedItems.size, "video"))) },
            text = { Text(if (bytes > 0) tr("Frees %s on this phone.", Format.bytes(bytes)) else tr("They're removed from this phone.")) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDeleteMany(pickedItems); stopSelecting() }) {
                    Text(tr("Delete"), color = Stow.colors.accent)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Cancel")) } },
        )
    }
}

/** Replaces the title while picking downloads: close, how many, all, and delete. */
@Composable
private fun SelectionBar(count: Int, allPicked: Boolean, onAll: (Boolean) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = tr("Done"), tint = Stow.colors.text) }
        Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onAll(!allPicked) }.padding(horizontal = 8.dp, vertical = 2.dp),
               horizontalAlignment = Alignment.CenterHorizontally) {
            SelectionMark(allPicked)
            Text(tr("All"), fontSize = 11.sp, color = Stow.colors.secondaryText)
        }
        Text(if (count == 0) tr("Select videos") else tr("%s selected", count), style = StowType.title3, fontWeight = FontWeight.Bold,
             color = Stow.colors.text, modifier = Modifier.weight(1f).padding(start = 8.dp))
        IconButton(onClick = onDelete, enabled = count > 0) {
            Icon(Icons.Filled.Delete, contentDescription = tr("Delete"),
                 tint = if (count > 0) Stow.colors.accent else Stow.colors.secondaryText.copy(alpha = 0.5f))
        }
    }
}

@Composable
internal fun NewPlaylistCard(onClick: () -> Unit) {
    Column(Modifier.width(150.dp).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Stow.colors.chip),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = Stow.colors.text, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(tr("New playlist"), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Stow.colors.text)
    }
}

@Composable
internal fun PlaylistCard(playlist: Playlist, cover: VideoItem?, onClick: () -> Unit) {
    Column(Modifier.width(150.dp).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Stow.colors.chip)) {
            AsyncImage(model = cover?.video?.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                       modifier = Modifier.fillMaxSize())
            Row(Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(2.dp))
                Text("${playlist.videoIds.size}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(plain(playlist.name), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Format.count(playlist.videoIds.size, "video"), fontSize = 12.sp, color = Stow.colors.secondaryText)
    }
}

/** One of your playlists: Play all, Shuffle, and its videos in order. */
@Composable
fun PlaylistScreen(
    playlist: Playlist?, videos: List<VideoItem>, actions: VideoActions,
    onPlayAll: (shuffle: Boolean) -> Unit, onRename: (String) -> Unit, onDelete: () -> Unit, onBack: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        BackTopBar(playlist?.name.orEmpty(), onBack) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = tr("More"), tint = Stow.colors.text) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { menu = false; rename = true })
                    DropdownMenuItem(text = { Text(tr("Delete playlist")) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        }
        if (playlist == null) {
            EmptyState(tr("This playlist was deleted."))
            return
        }
        val totalMs = videos.sumOf { it.durationMs }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = tabBarPadding()) {
            item(key = "header") {
                Column(Modifier.padding(16.dp)) {
                    videos.firstOrNull()?.let { Thumbnail(it, Modifier.fillMaxWidth(), rounded = 12.dp) }
                    Spacer(Modifier.height(12.dp))
                    Text(plain(playlist.name), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Stow.colors.text)
                    Text(listOfNotNull(Format.count(videos.size, "video"), totalMs.takeIf { it > 0 }?.let(Format::duration)).joinToString(" · "),
                         fontSize = 13.sp, color = Stow.colors.secondaryText)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(tr("Play all"), Icons.Filled.PlayArrow, onClick = { onPlayAll(false) }, filled = true)
                        PillButton(tr("Shuffle"), Icons.Filled.Shuffle, onClick = { onPlayAll(true) })
                    }
                }
            }
            if (videos.isEmpty()) item(key = "empty") { Box(itemMotion()) { EmptyState(tr("Add videos with ⋮ › Save to playlist.")) } }
            // Move up / down and Remove slide the rows into their new places.
            items(videos, key = { it.id }) { VideoRow(it, actions, modifier = itemMotion()) }
        }
    }
    if (rename && playlist != null) NameDialog(tr("Rename playlist"), playlist.name, onDismiss = { rename = false }) { onRename(it); rename = false }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("Delete “%s”?", playlist?.name)) },
            text = { Text(tr("The videos stay downloaded.")) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(tr("Delete")) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, placeholder = { Text(tr("Name")) }) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onDone(name) }) { Text(tr("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

/** "Save video to…": tick playlists, or make a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveToPlaylistSheet(
    item: VideoItem, playlists: List<Playlist>,
    onToggle: (Playlist, Boolean) -> Unit, onCreate: (String) -> Unit, onDismiss: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Stow.colors.raised) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(tr("Save video to…"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Stow.colors.text,
                 modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            playlists.forEach { playlist ->
                val contains = item.id in playlist.videoIds
                Row(Modifier.fillMaxWidth().clickable { onToggle(playlist, !contains) }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = contains, onCheckedChange = { onToggle(playlist, it) })
                    Text(plain(playlist.name), color = Stow.colors.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("${playlist.videoIds.size}", color = Stow.colors.secondaryText, fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(Modifier.fillMaxWidth().clickable { creating = true }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = Stow.colors.text)
                Spacer(Modifier.width(16.dp))
                Text(tr("New playlist"), color = Stow.colors.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
            if (!item.isPlayable) {
                Text(tr("Saving it also downloads it."), fontSize = 12.sp, color = Stow.colors.secondaryText,
                     modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
    }
    if (creating) NameDialog(tr("New playlist"), "", onDismiss = { creating = false }) { onCreate(it); creating = false }
}


private enum class TitleBar { TITLE, SEARCHING, SELECTING }

/** Replaces the title while searching the downloads: back, the field (focused when it opens), clear. */
@Composable
private fun DownloadsSearchBar(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Only when the search opens, not each time the tab shows again.
    var focusedOnce by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!focusedOnce) { focusedOnce = true; focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Close search"), tint = Stow.colors.text) }
        Row(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(Stow.colors.chip).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.text.BasicTextField(
                value = query, onValueChange = onQuery, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = Stow.colors.text),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Stow.colors.text),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.weight(1f).focusRequester(focus).padding(vertical = 10.dp),
                decorationBox = { inner ->
                    if (query.isEmpty()) Text(tr("Search downloads"), color = Stow.colors.secondaryText, fontSize = 16.sp)
                    inner()
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery(""); focus.requestFocus(); keyboard?.show() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = tr("Clear"), tint = Stow.colors.secondaryText, modifier = Modifier.size(20.dp))
                }
            } else Spacer(Modifier.height(36.dp))
        }
    }
}
