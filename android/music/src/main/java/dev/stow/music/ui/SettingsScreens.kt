package dev.stow.music.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.stow.android.data.AppTheme
import dev.stow.android.i18n.AppLanguage
import dev.stow.android.i18n.Strings
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Format
import dev.stow.android.ui.PillButton
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowSwitch
import dev.stow.android.ui.StowType
import dev.stow.android.ui.Text
import dev.stow.android.update.Updater
import dev.stow.music.library.Backup
import dev.stow.music.library.DownloadState
import dev.stow.music.library.Importer
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

@Composable
fun SettingsScreen(bottom: Dp, onUpdate: () -> Unit) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val library = LocalLibrary.current
    val theme by app.prefs.theme.state.collectAsState()
    val language by app.prefs.language.state.collectAsState()
    val wifiOnly by app.prefs.wifiOnly.state.collectAsState()
    val autoplay by app.prefs.autoplay.state.collectAsState()
    val officialOnly by app.prefs.officialOnly.state.collectAsState()
    val even by app.prefs.evenLoudness.state.collectAsState()
    var removing by remember { mutableStateOf(false) }
    var removingKaraoke by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Stow.colors.groupedBackground)) {
        BackBar(tr("Settings"))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = bottom)) {
            Group(tr("Your music")) {
                Row(tr("Import from YouTube Music"), tr("Your playlists and liked songs, once"), onClick = { shell.open(Routes.IMPORT) })
                BackupRows()
            }
            Group(tr("Playback")) {
                Row(tr("Keep playing"), tr("When the queue ends, songs like the last one play")) { StowSwitch(autoplay) { app.prefs.autoplay.value = it } }
                Row(tr("Leave out covers and remixes"), tr("In quick picks, radio and what plays next. Search still has them.")) { StowSwitch(officialOnly) { app.prefs.officialOnly.value = it } }
                Row(tr("Even loudness"), tr("Loud songs are turned down to the level of the others"), last = true) { StowSwitch(even) { app.prefs.evenLoudness.value = it } }
            }
            Group(tr("Downloads")) {
                Row(tr("Only on Wi-Fi"), tr("Off: downloads use mobile data too, about 4 MB a song")) {
                    StowSwitch(wifiOnly) { app.prefs.wifiOnly.value = it; app.downloads.start(restart = true) }
                }
                val done = library.downloads.values.filter { it.state == DownloadState.DONE }
                Row(tr("Storage"), if (done.isEmpty()) tr("Nothing downloaded") else "${Format.count(done.size, "song")} · ${Format.bytes(done.sumOf { it.bytes })}", last = true) {
                    if (done.isNotEmpty()) TextButton(onClick = { removing = true }) { Text(tr("Remove all"), color = Stow.colors.accent) }
                }
            }
            val karaoke by app.karaoke.songs.collectAsState()
            val versions = karaoke.values.count { it.lag != null }
            if (versions > 0) Group(tr("Karaoke")) {
                val bytes = remember(karaoke) { app.karaoke.bytes() }
                Row(tr("Karaoke versions"), "${Format.count(versions, "song")} · ${Format.bytes(bytes)}", last = true) {
                    TextButton(onClick = { removingKaraoke = true }) { Text(tr("Remove all"), color = Stow.colors.accent) }
                }
            }
            Group("Language · 언어") {
                AppLanguage.entries.forEach { option ->
                    Row(option.label, null, onClick = { app.prefs.language.value = option; Strings.use(option) }, last = option == AppLanguage.entries.last()) { Tick(option == language) }
                }
            }
            Group(tr("Appearance")) {
                AppTheme.entries.forEach { option ->
                    Row(option.label, null, onClick = { app.prefs.theme.value = option }, last = option == AppTheme.entries.last()) { Tick(option == theme) }
                }
            }
            Group(tr("About")) { UpdateRow(app.updater, onUpdate) }
        }
    }
    if (removingKaraoke) Confirm(tr("Remove all karaoke versions?"), tr("The songs themselves stay, and so do the parts you chose. The versions can be made again."), tr("Remove"), { removingKaraoke = false }) { app.karaoke.removeAll() }
    if (removing) Confirm(tr("Remove all downloads?"), tr("The songs stay in your library and play from YouTube."), tr("Remove"), { removing = false }) {
        app.downloads.remove(library.downloads.keys.toList())
    }
}

/** The library to a file and back, wherever the phone's file picker reaches (Drive too). */
@Composable
private fun BackupRows() {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching {
                (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()).use { it.write(Backup.encode(app.library.now).toByteArray()) }
            } }
            shell.notify(if (saved.isSuccess) tr("Backup saved") else tr("Couldn't save the backup"))
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val read = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }?.let(Backup::decode) }.getOrNull() }
            if (read == null) return@launch shell.notify(tr("That isn't a Stow Music backup"))
            app.library.restore(read)
            app.downloads.start()
            shell.notify(tr("Restored %s and %s", Format.count(read.songs.size, "song"), Format.count(read.lists.size, "playlist")))
        }
    }
    Row(tr("Save a backup"), tr("Playlists, likes and history, in a file you keep"), onClick = {
        runCatching { save.launch("Stow Music ${LocalDate.now()}.json") }.onFailure { shell.notify(tr("Couldn't save the backup")) }
    })
    Row(tr("Restore a backup"), tr("Adds what's missing here. Downloads come from YouTube again."), onClick = {
        // Some file apps call it text, or nothing.
        runCatching { open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
    }, last = true)
}

@Composable
private fun UpdateRow(updater: Updater, onUpdate: () -> Unit) {
    val check by updater.check.collectAsState()
    val current = "Stow Music ${updater.currentVersion}"
    val (title, detail) = when (val c = check) {
        is Updater.Check.Available -> tr("Update to %s", c.release.version) to tr("You have %s · see what's new", updater.currentVersion)
        Updater.Check.Checking -> current to tr("Checking for updates…")
        Updater.Check.UpToDate -> current to tr("Up to date · checks daily by itself")
        Updater.Check.Unknown -> current to tr("Tap to check for updates")
        is Updater.Check.Failed -> current to tr("%s Tap to try again.", c.message)
    }
    Row(title, detail, onClick = { if (check is Updater.Check.Available) onUpdate() else updater.checkInBackground() }, last = true)
}

@Composable
private fun Tick(on: Boolean) {
    Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = if (on) tr("Selected") else null, tint = if (on) Stow.colors.accent else Stow.colors.divider)
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, style = StowType.footnote, fontWeight = FontWeight.SemiBold, color = Stow.colors.secondaryText, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 7.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Stow.colors.raised), content = content)
}

@Composable
private fun Row(title: String, detail: String?, onClick: (() -> Unit)? = null, last: Boolean = false, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = StowType.callout, color = Stow.colors.text)
            if (detail != null) Text(detail, style = StowType.footnote, color = Stow.colors.secondaryText)
        }
        Spacer(Modifier.width(10.dp))
        trailing()
    }
    if (!last) HorizontalDivider(color = Stow.colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 16.dp))
}

/** Playlists from YouTube: signed in for all of yours, or by a link. */
@Composable
fun ImportScreen(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    val state by app.importer.state.collectAsState()
    // The sign-in goes with the screen (to the sign-in screen, there's none yet).
    DisposableEffect(Unit) { onDispose { app.importer.leave() } }
    Column(Modifier.fillMaxSize()) {
        BackBar(tr("Import from YouTube Music"))
        when (val s = state) {
            Importer.State.Idle -> Start(bottom)
            is Importer.State.Choosing -> Choose(s, bottom)
            is Importer.State.Importing -> Column(Modifier.fillMaxWidth().padding(28.dp)) {
                Text(plain(s.name.ifEmpty { tr("Playlist") }), style = StowType.headline, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${s.done + 1} / ${s.total} · ${Format.count(s.songs, "song")}", style = StowType.footnote, color = Stow.colors.secondaryText, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
                LinearProgressIndicator({ s.done.toFloat() / s.total }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Stow.colors.accent, trackColor = Stow.colors.chip, drawStopIndicator = {})
                Spacer(Modifier.height(16.dp))
                Text(tr("You can go on using the app."), style = StowType.footnote, color = Stow.colors.secondaryText)
                TextButton(onClick = app.importer::cancel) { Text(tr("Cancel"), color = Stow.colors.accent) }
            }
            is Importer.State.Done -> Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (s.lists > 0) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Stow.colors.accent, modifier = Modifier.size(56.dp))
                    Text(tr("Imported %s", Format.count(s.songs, "song")), style = StowType.title3, color = Stow.colors.text, modifier = Modifier.padding(vertical = 12.dp))
                }
                if (s.failed.isNotEmpty()) Text(tr("Not imported: %s", s.failed.joinToString(", ")), style = StowType.footnote, color = Stow.colors.secondaryText, modifier = Modifier.padding(bottom = 16.dp))
                PillButton(tr("Done"), null, { app.importer.leave(); shell.back() }, filled = true)
            }
        }
    }
}

@Composable
private fun Start(bottom: Dp) {
    val app = LocalMusic.current
    val shell = LocalShell.current
    var link by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = bottom)) {
        Text(tr("All of your playlists"), style = StowType.title3, color = Stow.colors.text, modifier = Modifier.padding(top = 16.dp))
        Text(tr("Sign in to YouTube and pick what to bring over. The sign-in is only used for this and isn't kept, and nothing in your account changes."),
             style = StowType.subheadline, color = Stow.colors.secondaryText, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
        PillButton(tr("Sign in to YouTube"), null, { shell.open(Routes.SIGN_IN) }, filled = true)
        HorizontalDivider(color = Stow.colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 26.dp))
        Text(tr("One playlist, by its link"), style = StowType.title3, color = Stow.colors.text)
        Text(tr("In YouTube Music, open the playlist and tap Share. It has to be public or unlisted."), style = StowType.subheadline, color = Stow.colors.secondaryText, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
        OutlinedTextField(link, { link = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), placeholder = { Text(plain("https://music.youtube.com/playlist?list=…"), color = Stow.colors.secondaryText, maxLines = 1) })
        val id = YouTubeMusic.listId(link)
        if (link.isNotBlank() && id == null) Text(tr("That isn't a playlist's link."), style = StowType.footnote, color = Stow.colors.accent, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(14.dp))
        PillButton(tr("Import"), null, { if (id != null) app.importer.link(id) }, filled = id != null)
    }
}

@Composable
private fun ColumnScope.Choose(state: Importer.State.Choosing, bottom: Dp) {
    val importer = LocalMusic.current.importer
    val all = state.picked.size == state.lists.size
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("%s selected", state.picked.size), style = StowType.subheadline, color = Stow.colors.secondaryText, modifier = Modifier.weight(1f))
        TextButton(onClick = { importer.pickAll(!all) }) { Text(if (all) tr("Select none") else tr("Select all"), color = Stow.colors.accent) }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        items(state.lists, key = { it.id }) { list ->
            val on = list.id in state.picked
            Row(Modifier.fillMaxWidth().clickable { importer.pick(list.id, !on) }.padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Picture(list.artUrl, Modifier.size(52.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(plain(list.title), style = StowType.callout, color = Stow.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(plain(listOf(list.byline, list.countText).filter { it.isNotEmpty() }.joinToString(" · ")), style = StowType.footnote, color = Stow.colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Tick(on)
            }
        }
    }
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = bottom + 10.dp), contentAlignment = Alignment.Center) {
        PillButton(tr("Import"), null, importer::start, filled = state.picked.isNotEmpty())
    }
}
