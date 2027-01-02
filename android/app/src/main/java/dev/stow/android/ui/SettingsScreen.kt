package dev.stow.android.ui

import dev.stow.android.i18n.tr
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.border
import dev.stow.android.data.AppTheme
import dev.stow.android.data.DownloadQuality
import dev.stow.android.data.StreamQuality
import dev.stow.android.data.TitleLanguage
import dev.stow.android.data.VideoSize
import dev.stow.android.i18n.AppLanguage
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GridView
import dev.stow.android.data.WatchedCleanup
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.HideImage
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import dev.stow.android.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.stow.android.data.DownloadState
import dev.stow.android.data.Repository
import dev.stow.android.sync.YtDlp
import dev.stow.android.update.Updater
import androidx.compose.material.icons.rounded.SystemUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import dev.stow.android.standalone.AccountState
import dev.stow.android.standalone.Standalone
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.Sync
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings' groups, one showing at a time. */
private enum class SettingsTab(val label: String) {
    GENERAL("General"), ACCOUNT("Account"), PLAYBACK("Playback"), DOWNLOADS("Downloads"), ABOUT("About")
}

/**
 * The language and look, the account and channels, playback, downloads and the app itself, in
 * YouTube's plain settings style, a tab for each.
 */
@Composable
fun SettingsScreen(repository: Repository, updater: Updater, wifiOnly: Boolean, onReport: () -> Unit, onGroups: () -> Unit,
                   onUpdate: () -> Unit, onBack: () -> Unit,
                   onSignIn: () -> Unit = {}, onManageChannels: () -> Unit = {}, onImport: () -> Unit = {}, notify: (String) -> Unit = {},
                   /** The feed's first pictures, for the preview under Video size. */
                   previewThumbnails: List<String?> = emptyList(),
                   /** "account": open on the account's tab (the sign-in notification). */
                   initialTab: String? = null) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(if (initialTab == "account") SettingsTab.ACCOUNT else SettingsTab.GENERAL) }
    val language by repository.prefs.language.collectAsStateWithLifecycle()
    var pickLanguage by remember { mutableStateOf(false) }
    val titleLanguage by repository.prefs.titleLanguage.collectAsStateWithLifecycle()
    var pickTitleLanguage by remember { mutableStateOf(false) }
    val groups by repository.groups.collectAsStateWithLifecycle()
    val autoplay by repository.prefs.autoplay.collectAsStateWithLifecycle()
    val aheadOnMobile by repository.prefs.loadAheadOnMobile.collectAsStateWithLifecycle()
    val calm by repository.prefs.calm.collectAsStateWithLifecycle()
    val grayscale by repository.prefs.grayscale.collectAsStateWithLifecycle()
    val theme by repository.prefs.theme.collectAsStateWithLifecycle()
    val quality by repository.prefs.downloadQuality.collectAsStateWithLifecycle()
    var pickQuality by remember { mutableStateOf(false) }
    var pickStreamQuality by remember { mutableStateOf(false) }
    val videoSize by repository.prefs.videoSize.collectAsStateWithLifecycle()
    var pickVideoSize by remember { mutableStateOf(false) }
    val cleanup by repository.prefs.watchedCleanup.collectAsStateWithLifecycle()
    var pickCleanup by remember { mutableStateOf(false) }
    val streamQuality by repository.prefs.streamQuality.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var storage by remember { mutableStateOf<Long?>(null) }
    var ytdlp by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    var confirmDeleteWatched by remember { mutableStateOf(false) }
    var confirmDeleteAll by remember { mutableStateOf(false) }

    LaunchedEffect(updating) {
        if (!updating) {
            storage = withContext(Dispatchers.IO) { repository.storageUsedBytes() }
            ytdlp = withContext(Dispatchers.IO) { YtDlp.ensureReady(context); YtDlp.version(context) }
        }
    }

    Column(Modifier.fillMaxSize().background(Stow.colors.groupedBackground)) {
        BackTopBar(tr("Settings"), onBack)
        // One group at a time, picked from the chips, instead of everything in one long scroll.
        ChipRow { SettingsTab.entries.forEach { Chip(it.label, tab == it, onClick = { tab = it }) } }
        // Each tab scrolls by itself, from its top.
        androidx.compose.runtime.key(tab) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp + tabBarSpace())) {
            when (tab) {
                SettingsTab.GENERAL -> {
                    // Named in both languages, so it's found from either.
                    Section("Language · 언어", first = true) {
                        SettingRow(Icons.Rounded.Language, Blue, tr("Language"), language.label, onClick = { pickLanguage = true }, chevron = true)
                        SettingRow(Icons.Rounded.Title, Purple, tr("Video titles"), titleLanguage.label, onClick = { pickTitleLanguage = true }, chevron = true, last = true)
                    }
                    Section(tr("Appearance")) {
                        ThemePicker(theme, repository.prefs::setTheme)
                        HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = Stow.colors.divider)
                        SettingRow(Icons.Rounded.GridView, Blue, tr("Video size"),
                                   if (videoSize == VideoSize.LARGE) videoSize.label else tr("%s: more videos on a screen", tr(videoSize.label)),
                                   onClick = { pickVideoSize = true }, chevron = true)
                        SettingRow(Icons.Rounded.HideImage, Teal, tr("Calm mode"), tr("Titles only, no thumbnails"),
                                   onClick = { repository.prefs.setCalm(!calm) }) {
                            StowSwitch(calm, repository.prefs::setCalm)
                        }
                        SettingRow(Icons.Rounded.Contrast, Gray, tr("Black and white"), tr("The app in grayscale (videos stay in color)"),
                                   onClick = { repository.prefs.setGrayscale(!grayscale) }, last = true) {
                            StowSwitch(grayscale, repository.prefs::setGrayscale)
                        }
                    }
                }
                SettingsTab.ACCOUNT -> {
                    AccountSections(repository, onSignIn, onManageChannels, onImport, notify)
                    Section(tr("Channel groups")) {
                        SettingRow(Icons.Rounded.Folder, Orange, tr("Channel groups"),
                                   if (groups.isEmpty()) tr("Home can show just the channels you pick") else Format.count(groups.size, "group"),
                                   onClick = onGroups, chevron = true, last = true)
                    }
                }
                SettingsTab.PLAYBACK -> {
                    Section(tr("Playback"), first = true, footer = tr("On Wi-Fi, the start of videos on screen always loads ahead.")) {
                        SettingRow(Icons.Rounded.PlayArrow, Blue, tr("Autoplay next video"), if (autoplay) tr("Plays the next video in the list") else tr("Stops at the end of each video"),
                                   onClick = { repository.prefs.setAutoplay(!autoplay) }) {
                            StowSwitch(autoplay, repository.prefs::setAutoplay)
                        }
                        SettingRow(Icons.Rounded.HighQuality, Purple, tr("Streaming quality"),
                                   if (streamQuality == StreamQuality.AUTO) tr("Auto: by your connection") else streamQuality.label,
                                   onClick = { pickStreamQuality = true }, chevron = true)
                        // What it costs stands there whether it's on or off.
                        SettingRow(Icons.Rounded.Bolt, Orange, tr("Load ahead on mobile data"),
                                   tr("Videos start faster, but this uses more data: about %s MB for each video on screen.",
                                      dev.stow.android.player.LoadAheadRules.megabytes(streamQuality.height)),
                                   onClick = { repository.prefs.setLoadAheadOnMobile(!aheadOnMobile) }, last = true) {
                            StowSwitch(aheadOnMobile, repository.prefs::setLoadAheadOnMobile)
                        }
                    }
                    Section(tr("Watching")) {
                        SettingRow(Icons.Rounded.BarChart, Purple, tr("Your week"), tr("Time watched per day and channel"), onClick = onReport, chevron = true, last = true)
                    }
                }
                SettingsTab.DOWNLOADS -> {
                    Section(tr("Downloads"), footer = tr("Videos download when you tap the download button or add them to a playlist."), first = true) {
                        SettingRow(Icons.Rounded.Wifi, Blue, tr("Download on Wi-Fi only"), if (wifiOnly) tr("Waits for Wi-Fi") else tr("Also uses mobile data"),
                                   onClick = { repository.setWifiOnly(!wifiOnly) }) {
                            StowSwitch(wifiOnly, repository::setWifiOnly)
                        }
                        SettingRow(Icons.Rounded.HighQuality, Purple, tr("Quality"),
                                   if (quality == DownloadQuality.BEST) tr("Best available") else tr("Up to %s", tr(quality.label)),
                                   onClick = { pickQuality = true }, chevron = true)
                        SettingRow(Icons.Rounded.SdStorage, Gray, tr("Storage used"), storage?.let(Format::bytes) ?: "…", last = true)
                    }
                    Section(tr("Delete")) {
                        SettingRow(Icons.Rounded.AutoDelete, Orange, tr("Delete watched downloads after"),
                                   if (cleanup == WatchedCleanup.NEVER) tr("Never: they stay until you delete them") else tr("%s · videos stay in your lists", tr(cleanup.label)),
                                   onClick = { pickCleanup = true }, chevron = true)
                        SettingRow(Icons.Rounded.DeleteSweep, Orange, tr("Delete watched downloads"), tr("Frees space; videos stay in your lists"),
                                   onClick = { confirmDeleteWatched = true })
                        SettingRow(Icons.Rounded.DeleteForever, Red, tr("Delete all downloads"), tr("Every video on this phone, watched or not"),
                                   onClick = { confirmDeleteAll = true }, destructive = true, last = true)
                    }
                }
                SettingsTab.ABOUT -> {
                    Section(tr("About"), first = true) {
                        UpdateRow(updater, onUpdate)
                    }
                    Section(tr("Downloader")) {
                        SettingRow(Icons.Rounded.SystemUpdateAlt, Green, tr("Update yt-dlp"),
                                   if (updating) tr("Updating…") else tr("Version %s · checks daily by itself", ytdlp ?: "…"),
                                   onClick = if (updating) null else ({
                                       updating = true
                                       scope.launch {
                                           YtDlp.updateIfDue(context, repository.prefs, force = true)
                                           updating = false
                                       }
                                   }), last = true)
                    }
                }
            }
        }
        }
    }

    if (pickLanguage) {
        AlertDialog(
            onDismissRequest = { pickLanguage = false },
            title = { Text("Language · 언어") },
            text = {
                Column {
                    AppLanguage.entries.forEach { option ->
                        // The app changes as it's picked: no restart.
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .selectable(option == language, role = Role.RadioButton) {
                                    repository.prefs.setLanguage(option)
                                    pickLanguage = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(option == language, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Stow.colors.accent),
                                        modifier = Modifier.padding(horizontal = 8.dp))
                            Text(option.label, style = StowType.body, color = Stow.colors.text)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickLanguage = false }) { Text(tr("Done")) } },
        )
    }
    if (pickTitleLanguage) {
        AlertDialog(
            onDismissRequest = { pickTitleLanguage = false },
            title = { Text(tr("Video titles")) },
            text = {
                Column {
                    TitleLanguage.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .selectable(option == titleLanguage, role = Role.RadioButton) {
                                    repository.prefs.setTitleLanguage(option)
                                    pickTitleLanguage = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(option == titleLanguage, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Stow.colors.accent),
                                        modifier = Modifier.padding(horizontal = 8.dp))
                            Column {
                                Text(option.label, style = StowType.body, color = Stow.colors.text)
                                Text(option.detail, style = StowType.footnote, color = Stow.colors.secondaryText)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickTitleLanguage = false }) { Text(tr("Done")) } },
        )
    }
    if (pickQuality) {
        AlertDialog(
            onDismissRequest = { pickQuality = false },
            title = { Text(tr("Download quality")) },
            text = {
                Column {
                    Text(tr("The highest a download takes. Videos without it download at the next best. Videos already downloaded stay as they are."),
                         style = StowType.footnote, color = Stow.colors.secondaryText, modifier = Modifier.padding(bottom = 8.dp))
                    DownloadQuality.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .selectable(option == quality, role = Role.RadioButton) {
                                    repository.prefs.setDownloadQuality(option)
                                    pickQuality = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(option == quality, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Stow.colors.accent),
                                        modifier = Modifier.padding(horizontal = 8.dp))
                            Column {
                                Text(if (option == DownloadQuality.P1080) tr("%s (default)", tr(option.label)) else option.label,
                                     style = StowType.body, color = Stow.colors.text)
                                Text(option.detail, style = StowType.footnote, color = Stow.colors.secondaryText)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickQuality = false }) { Text(tr("Done")) } },
        )
    }
    if (pickVideoSize) {
        AlertDialog(
            onDismissRequest = { pickVideoSize = false },
            title = { Text(tr("Video size")) },
            text = {
                // It scrolls on a short screen (a phone on its side).
                Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    val config = androidx.compose.ui.platform.LocalConfiguration.current
                    FeedPreview(videoSize, previewThumbnails)
                    Text(tr("%s in Home, Subscriptions and search.", FeedPreviewRules.summary(videoSize, config.screenWidthDp, config.screenHeightDp)),
                         style = StowType.footnote, color = Stow.colors.secondaryText, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                         modifier = Modifier.padding(top = 10.dp, bottom = 8.dp))
                    VideoSize.entries.forEach { option ->
                        // Picking one shows it in the preview at once; Done closes.
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .selectable(option == videoSize, role = Role.RadioButton) { repository.prefs.setVideoSize(option) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(option == videoSize, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Stow.colors.accent),
                                        modifier = Modifier.padding(horizontal = 8.dp))
                            Column {
                                Text(if (option == VideoSize.LARGE) tr("%s (default)", tr(option.label)) else option.label, style = StowType.body, color = Stow.colors.text)
                                Text(option.detail, style = StowType.footnote, color = Stow.colors.secondaryText)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickVideoSize = false }) { Text(tr("Done")) } },
        )
    }
    if (pickStreamQuality) {
        AlertDialog(
            onDismissRequest = { pickStreamQuality = false },
            title = { Text(tr("Streaming quality")) },
            text = {
                Column {
                    Text(tr("For videos that aren't downloaded. The player's settings change it for one video."),
                         style = StowType.footnote, color = Stow.colors.secondaryText, modifier = Modifier.padding(bottom = 8.dp))
                    StreamQuality.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .selectable(option == streamQuality, role = Role.RadioButton) {
                                    repository.prefs.setStreamQuality(option)
                                    pickStreamQuality = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(option == streamQuality, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Stow.colors.accent),
                                        modifier = Modifier.padding(horizontal = 8.dp))
                            Column {
                                Text(if (option == StreamQuality.AUTO) tr("%s (default)", tr(option.label)) else option.label,
                                     style = StowType.body, color = Stow.colors.text)
                                Text(option.detail, style = StowType.footnote, color = Stow.colors.secondaryText)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickStreamQuality = false }) { Text(tr("Done")) } },
        )
    }
    if (pickCleanup) {
        AlertDialog(
            onDismissRequest = { pickCleanup = false },
            title = { Text(tr("Delete watched downloads after")) },
            text = {
                Column {
                    Text(tr("Downloads you've watched are deleted this long after you last played them. They stay in your lists, and can be downloaded again."),
                         style = StowType.footnote, color = Stow.colors.secondaryText, modifier = Modifier.padding(bottom = 8.dp))
                    WatchedCleanup.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .selectable(option == cleanup, role = Role.RadioButton) {
                                    repository.prefs.setWatchedCleanup(option)
                                    pickCleanup = false
                                    // Done now as well as with the regular background work.
                                    if (option != WatchedCleanup.NEVER) scope.launch {
                                        // Never the video loaded in the player.
                                        val playing = (context.applicationContext as? dev.stow.android.StowApplication)?.playing
                                        val deleted = withContext(Dispatchers.IO) { repository.cleanUpWatchedDownloads(playing) }
                                        if (deleted > 0) {
                                            notify(if (deleted == 1) tr("Deleted 1 watched download") else tr("Deleted %s watched downloads", deleted))
                                            storage = withContext(Dispatchers.IO) { repository.storageUsedBytes() }
                                        }
                                    }
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(option == cleanup, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Stow.colors.accent),
                                        modifier = Modifier.padding(horizontal = 8.dp))
                            Text(if (option == WatchedCleanup.NEVER) tr("%s (default)", tr(option.label)) else option.label, style = StowType.body, color = Stow.colors.text)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickCleanup = false }) { Text(tr("Done")) } },
        )
    }
    if (confirmDeleteAll) {
        val count = remember { repository.downloadIds().size }
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(tr("Delete all downloads?")) },
            text = {
                Text(tr("Deletes %s (%s) from this phone and stops downloads under way. Videos stay in your lists; they aren't downloaded again unless you ask.",
                        Format.count(count, "video"), storage?.let(Format::bytes) ?: "…"))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = false
                    repository.deleteAllDownloads()
                    storage = repository.storageUsedBytes()
                }) { Text(tr("Delete All")) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text(tr("Cancel")) } },
        )
    }
    if (confirmDeleteWatched) {
        AlertDialog(
            onDismissRequest = { confirmDeleteWatched = false },
            title = { Text(tr("Delete watched downloads?")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteWatched = false
                    repository.items.value.values
                        .filter { it.watched && it.state == DownloadState.DOWNLOADED }
                        .forEach { repository.deleteDownload(it.id) }
                    storage = repository.storageUsedBytes()
                }) { Text(tr("Delete")) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteWatched = false }) { Text(tr("Cancel")) } },
        )
    }
}

private val Purple = Color(0xFFAF52DE)
private val Blue = Color(0xFF007AFF)
private val Teal = Color(0xFF30B0C7)
private val Gray = Color(0xFF8E8E93)
private val Orange = Color(0xFFFF9500)
private val Red = Color(0xFFFF3B30)
private val Green = Color(0xFF34C759)

/** The phone's YouTube sign-in and channels. */
@Composable
private fun AccountSections(repository: Repository, onSignIn: () -> Unit, onManageChannels: () -> Unit, onImport: () -> Unit,
                               notify: (String) -> Unit) {
    val engine = repository.standalone
    val account by engine.account.collectAsStateWithLifecycle()
    val sync by remember { engine.state.map { it.syncWatchedWithYouTube } }.collectAsStateWithLifecycle(true)
    val syncError by engine.watchSyncError.collectAsStateWithLifecycle()
    val status by engine.checkStatus.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf(false) }
    val cookies = rememberCookiesImport(engine::signInFrom, notify)
    val since = account.since.takeIf { it > 0 }?.let { java.text.SimpleDateFormat(tr("d MMM"), dev.stow.android.i18n.Strings.locale).format(java.util.Date(it)) }
    Section(tr("YouTube account"), first = true) {
        when (account.state) {
            AccountState.SIGNED_OUT -> {
                SettingRow(Icons.Rounded.AccountCircle, Red, tr("Sign in to YouTube"),
                           tr("Not signed in. Optional: for Home, Subscriptions and members-only videos."), onClick = onSignIn, chevron = true)
                SettingRow(Icons.Rounded.Description, Gray, tr("Use a cookies.txt file"), tr("From a desktop browser"), onClick = cookies.start, last = true)
            }
            AccountState.SIGNED_IN -> {
                SettingRow(Icons.Rounded.AccountCircle, Red, "YouTube",
                           listOfNotNull(tr("Signed in"), since?.let { tr("since %s", it) }).joinToString(" · ") +
                               if (account.source == Standalone.SOURCE_FILE) tr(" · from a cookies.txt file") else "")
                SettingRow(Icons.Rounded.Sync, Green, tr("Sync watched with YouTube"),
                           syncError?.let { tr("Couldn't sync: %s", it) } ?: if (sync) tr("Watched here shows on YouTube, and back") else tr("Off"),
                           onClick = { engine.setSyncWatched(!sync) }) {
                    StowSwitch(sync, engine::setSyncWatched)
                }
                SettingRow(Icons.Rounded.Description, Gray, tr("Use a cookies.txt file"), tr("Replaces the sign-in"), onClick = cookies.start)
                SettingRow(Icons.AutoMirrored.Rounded.Logout, Red, tr("Sign out"), tr("Deletes the sign-in from this phone"),
                           onClick = { confirmSignOut = true }, destructive = true, last = true)
            }
            AccountState.EXPIRED -> {
                SettingRow(Icons.Rounded.AccountCircle, Red, tr("YouTube signed you out. Sign in again."),
                           tr("Home, Subscriptions and members-only videos wait for a new sign-in"), destructive = true)
                SettingRow(Icons.Rounded.Login, Blue, tr("Sign in again"), tr("Google's sign-in page"), onClick = onSignIn, chevron = true)
                SettingRow(Icons.Rounded.Description, Gray, tr("Use a cookies.txt file"), tr("Replaces the sign-in"), onClick = cookies.start)
                SettingRow(Icons.AutoMirrored.Rounded.Logout, Red, tr("Sign out"), tr("Deletes the sign-in from this phone"),
                           onClick = { confirmSignOut = true }, destructive = true, last = true)
            }
        }
    }
    val signedIn = account.state == AccountState.SIGNED_IN
    Section(tr("Channels"), footer = if (signedIn) tr("While Stow is open, YouTube's Subscriptions is read every minute, and each channel here is also checked about every 15 minutes.")
                               else tr("Stow checks your channels about every 15 minutes, and when you pull down to refresh.")) {
        SettingRow(Icons.Rounded.Subscriptions, Orange, tr("Your channels (%s)", status.channelCount), checkStatusText(status),
                   onClick = onManageChannels, chevron = true, last = !signedIn)
        if (signedIn) {
            SettingRow(Icons.Rounded.CloudDownload, Red, tr("Import from YouTube"), tr("Pick from your subscriptions"), onClick = onImport,
                       chevron = true, last = true)
        }
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(tr("Sign out of YouTube?")) },
            text = { Text(tr("Home and Subscriptions empty, and members-only videos hide until you sign in again. Downloads stay.")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    engine.signOut()
                    notify(tr("Signed out of YouTube"))
                }) { Text(tr("Sign Out"), color = Red) }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(tr("Cancel")) } },
        )
    }
}

/** "Checked 4 min ago · 23 channels", or what's wrong. */
private fun checkStatusText(status: Standalone.CheckStatus, now: Long = System.currentTimeMillis()): String {
    val errors = status.channelErrors.size
    return when {
        status.isChecking -> tr("Checking now…")
        status.failedCheckStreak >= Standalone.FAILING_STREAK && status.lastCheck?.errors?.isNotEmpty() == true ->
            tr("Checks are failing: %s", status.lastCheck.errors.first())
        status.backoffUntil > now -> tr("YouTube asked Stow to slow down. It'll try again later.")
        status.channelCount == 0 -> tr("Add channels to check them for new videos")
        status.lastCheck?.offline == true && status.lastCheck.finishedAt >= status.lastReadAt -> listOf(
            tr("Couldn't reach YouTube %s", Format.ago(java.util.Date(status.lastCheck.finishedAt), now).replaceFirstChar { it.lowercase() }),
            Format.count(status.channelCount, "channel"),
        ).joinToString(" · ")
        status.lastReadAt <= 0 -> tr("Not checked yet")
        else -> listOfNotNull(
            tr("Checked %s", Format.ago(java.util.Date(status.lastReadAt), now).replaceFirstChar { it.lowercase() }),
            Format.count(status.channelCount, "channel"),
            (if (errors == 1) tr("1 channel had errors") else tr("%s channels had errors", errors)).takeIf { errors > 0 },
        ).joinToString(" · ")
    }
}

/** The app's version and whether there's a newer one (tap: check now, or see the update). */
@Composable
private fun UpdateRow(updater: Updater, onUpdate: () -> Unit) {
    val check by updater.check.collectAsStateWithLifecycle()
    val install by updater.install.collectAsStateWithLifecycle()
    val current = updater.currentVersion
    val downloading = install as? Updater.Install.Downloading
    val (title, subtitle) = when {
        downloading != null -> tr("Update to %s", downloading.release.version) to
            tr("Downloading… %s%%", (downloading.bytes * 100 / downloading.release.apkSize.coerceAtLeast(1)).coerceIn(0, 100))
        install is Updater.Install.Installing || install is Updater.Install.Confirm -> tr("Update to %s", install.release?.version) to tr("Installing…")
        else -> when (val c = check) {
            is Updater.Check.Available -> tr("Update to %s", c.release.version) to tr("You have %s · see what's new", current)
            Updater.Check.Checking -> "Stow $current" to tr("Checking for updates…")
            Updater.Check.UpToDate -> "Stow $current" to tr("Up to date · checks daily by itself")
            Updater.Check.Unknown -> "Stow $current" to tr("Tap to check for updates")
            is Updater.Check.Failed -> "Stow $current" to tr("%s Tap to try again.", c.message)
        }
    }
    val available = check is Updater.Check.Available
    SettingRow(Icons.Rounded.SystemUpdate, Blue, title, subtitle,
               onClick = when {
                   available || install != Updater.Install.Idle -> onUpdate
                   check == Updater.Check.Checking -> null
                   else -> updater::checkInBackground
               },
               chevron = available, last = true) {
        if (available) UpdateDot(Modifier.padding(end = 6.dp))
    }
}

/** The four themes as little phone screens in their colors; tap one to switch. */
@Composable
private fun ThemePicker(selected: AppTheme, onSelect: (AppTheme) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp)) {
        AppTheme.entries.forEach { theme ->
            val isSelected = theme == selected
            // The picked theme's frame thickens and takes the accent quickly instead of jumping.
            val ringWidth by animateDpAsState(if (isSelected) 2.5.dp else 1.dp, tween(Motion.SHORT), label = "theme-ring")
            val inset by animateDpAsState(if (isSelected) 4.dp else 1.dp, tween(Motion.SHORT), label = "theme-inset")
            val corner by animateDpAsState(if (isSelected) 8.dp else 11.dp, tween(Motion.SHORT), label = "theme-corner")
            val ring by animateColorAsState(if (isSelected) Stow.colors.accent else Stow.colors.divider, tween(Motion.SHORT), label = "theme-color")
            val label by animateColorAsState(if (isSelected) Stow.colors.accent else Stow.colors.text, tween(Motion.SHORT), label = "theme-label")
            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { onSelect(theme) }.padding(vertical = 4.dp),
                   horizontalAlignment = Alignment.CenterHorizontally) {
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.size(width = 62.dp, height = 92.dp)
                        .border(ringWidth, ring, shape)
                        .padding(inset)
                        .clip(RoundedCornerShape(corner))) {
                    if (theme == AppTheme.SYSTEM) {
                        Row(Modifier.fillMaxSize()) {
                            MiniScreen(stowColors(AppTheme.LIGHT, false), Modifier.weight(1f))
                            MiniScreen(stowColors(AppTheme.DARK, true), Modifier.weight(1f))
                        }
                    } else {
                        MiniScreen(stowColors(theme, false), Modifier.fillMaxSize())
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(theme.label, style = StowType.footnote, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                     color = label)
            }
        }
    }
}

/** A tiny screen in a theme's colors: a title, a thumbnail, a line of text and an accent dot. */
@Composable
private fun MiniScreen(colors: StowColors, modifier: Modifier) {
    Column(modifier.fillMaxHeight().background(colors.background).padding(7.dp)) {
        Box(Modifier.width(28.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(colors.text))
        Spacer(Modifier.height(7.dp))
        Box(Modifier.width(44.dp).height(24.dp).clip(RoundedCornerShape(4.dp)).background(colors.chip))
        Spacer(Modifier.height(5.dp))
        Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.secondaryText))
        Spacer(Modifier.weight(1f))
        Box(Modifier.width(44.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(colors.raised)) {
            Box(Modifier.padding(start = 6.dp).size(6.dp).align(Alignment.CenterStart).clip(RoundedCornerShape(3.dp)).background(colors.accent))
        }
    }
}

/** An inset grouped section: a small header, rounded rows, and an optional note under it. */
@Composable
private fun Section(title: String, footer: String? = null, first: Boolean = false, content: @Composable () -> Unit) {
    // A tab's first section sits right under the chips.
    Text(title, style = StowType.footnote, fontWeight = FontWeight.SemiBold, color = Stow.colors.secondaryText,
         modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = if (first) 10.dp else 24.dp, bottom = 7.dp))
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Stow.colors.raised)) {
        content()
    }
    if (footer != null) {
        Text(footer, style = StowType.footnote, color = Stow.colors.secondaryText,
             modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 7.dp))
    }
}

/** A row: a white symbol on a colored rounded square, the title and a line under it, then a control. */
@Composable
private fun SettingRow(icon: ImageVector, tint: Color, title: String, subtitle: String, onClick: (() -> Unit)? = null,
                       chevron: Boolean = false, destructive: Boolean = false, last: Boolean = false,
                       trailing: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = StowType.body, color = if (destructive) Red else Stow.colors.text)
                Text(subtitle, style = StowType.footnote, color = Stow.colors.secondaryText)
            }
            if (trailing != null) Spacer(Modifier.width(10.dp))
            trailing?.invoke()
            if (chevron) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Stow.colors.secondaryText,
                     modifier = Modifier.size(22.dp))
            }
        }
        if (!last) HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = Stow.colors.divider)
    }
}
