package dev.stow.android.ui

import dev.stow.android.i18n.tr
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import dev.stow.android.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stow.android.update.Release
import dev.stow.android.update.UpdateHelp
import dev.stow.android.update.Updater

/** A newer version is out: the settings buttons get a dot. */
val LocalUpdateAvailable = compositionLocalOf { false }

/** The release an update in progress is for (null when none is). */
val Updater.Install.release: Release?
    get() = when (this) {
        Updater.Install.Idle -> null
        is Updater.Install.NeedsPermission -> release
        is Updater.Install.Downloading -> release
        is Updater.Install.Installing -> release
        is Updater.Install.Confirm -> release
        is Updater.Install.Failed -> release
    }

/**
 * The update, from its release notes to Android's installer: what's new (Update / Not now), the
 * "allow from this source" step, the download's progress, then waiting on Android's confirm screen.
 */
@Composable
fun UpdateDialog(updater: Updater, release: Release, onDismiss: () -> Unit, onHide: () -> Unit = onDismiss) {
    val install by updater.install.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val close = { updater.dismiss(); onDismiss() }
    val help = UpdateHelp.here
    when (val state = install) {
        Updater.Install.Idle -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("${updater.source.appName} ${release.version}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(tr("You have %s. The download is %s.", updater.currentVersion, Format.bytes(release.apkSize)),
                         style = StowType.footnote, color = Stow.colors.secondaryText)
                    if (release.notes.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(release.notes, fontSize = 15.sp, lineHeight = 21.sp, color = Stow.colors.text,
                             modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
                    }
                    // Only where updates are known to be stopped; elsewhere it comes when one fails.
                    if (help == UpdateHelp.GALAXY) UpdateHelpFold(help, updater)
                }
            },
            confirmButton = { TextButton(onClick = { updater.update(release) }) { Text(tr("Update"), fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Not now")) } },
        )
        is Updater.Install.NeedsPermission -> AlertDialog(
            onDismissRequest = close,
            title = { Text(tr("Allow updates")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(tr("Turn on “Allow from this source” for Stow, then come back here to install."))
                    if (help == UpdateHelp.GALAXY) UpdateHelpFold(help, updater, title = tr("Can't turn it on?"))
                }
            },
            confirmButton = {
                TextButton(onClick = { context.startActivity(updater.allowInstallsIntent()) }) {
                    Text(tr("Open settings"), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = close) { Text(tr("Cancel")) } },
        )
        is Updater.Install.Downloading -> AlertDialog(
            // Closing it (Hide, back, a tap outside) leaves the download going; only Cancel stops it.
            onDismissRequest = onHide,
            title = { Text(tr("Downloading %s", state.release.version)) },
            text = {
                Column {
                    // Fills steadily between the download's updates instead of stepping.
                    val shown by animateFloatAsState((state.bytes.toFloat() / state.release.apkSize).coerceIn(0f, 1f), Motion.Progress, label = "update")
                    LinearProgressIndicator(
                        progress = { shown },
                        color = Stow.colors.accent, trackColor = Stow.colors.chip,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        drawStopIndicator = {},
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(tr("%s of %s", Format.bytes(state.bytes), Format.bytes(state.release.apkSize)),
                         style = StowType.footnote, color = Stow.colors.secondaryText)
                    Spacer(Modifier.height(10.dp))
                    Text(tr("You can keep using Stow. It installs when the download is done."),
                         style = StowType.footnote, color = Stow.colors.secondaryText)
                }
            },
            confirmButton = { TextButton(onClick = onHide) { Text(tr("Hide"), fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(onClick = { updater.cancel() }) { Text(tr("Cancel")) } },
        )
        is Updater.Install.Installing, is Updater.Install.Confirm -> AlertDialog(
            onDismissRequest = close,
            title = { Text(tr("Installing %s", state.release?.version.orEmpty())) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(tr("Confirm on Android's screen. Stow closes to update; open it again when it's done."))
                    UpdateHelpFold(help, updater)
                }
            },
            confirmButton = { TextButton(onClick = close) { Text(tr("Close")) } },
        )
        is Updater.Install.Failed -> AlertDialog(
            onDismissRequest = close,
            title = { Text(tr("Couldn't update")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(state.message)
                    if (state.refused) {
                        Spacer(Modifier.height(16.dp))
                        UpdateHelpSteps(help, updater)
                        // What always works where the app was first installed that way.
                        TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(state.release.apkUrl))) } }) {
                            Text(tr("Download it in the browser"), fontWeight = FontWeight.SemiBold)
                        }
                        // For whoever has to find out why.
                        state.detail?.takeIf { it.isNotBlank() && it !in state.message }?.let {
                            Text(it, style = StowType.footnote, color = Stow.colors.secondaryText)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { updater.update(state.release) }) { Text(tr("Try again"), fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(onClick = close) { Text(tr("Close")) } },
        )
    }
}

/** [UpdateHelp] under a line to tap, for before anything has gone wrong. */
@Composable
private fun UpdateHelpFold(help: UpdateHelp, updater: Updater, title: String = help.title) {
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(Motion.SHORT), label = "update-help")
    Column(Modifier.padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Stow.colors.accent, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ExpandMore, contentDescription = if (open) tr("Hide") else tr("Show"), tint = Stow.colors.accent,
                 modifier = Modifier.size(22.dp).rotate(turn))
        }
        AnimatedVisibility(open) { UpdateHelpSteps(help, updater) }
    }
}

/** Why Android stops an update on this phone and the steps past it, with the settings page to start from. */
@Composable
private fun UpdateHelpSteps(help: UpdateHelp, updater: Updater) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Stow.colors.chip).padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 4.dp)) {
        Text(help.why, fontSize = 15.sp, lineHeight = 21.sp, color = Stow.colors.text)
        help.steps.forEachIndexed { index, step ->
            Row(Modifier.padding(top = 10.dp)) {
                Text("${index + 1}", fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = Stow.colors.accent,
                     modifier = Modifier.width(20.dp))
                Text(step, fontSize = 15.sp, lineHeight = 21.sp, color = Stow.colors.text)
            }
        }
        TextButton(onClick = { help.openSettings(context, updater) }, modifier = Modifier.align(Alignment.End)) {
            Text(help.settingsLabel, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Home's one line about a newer version; closing it hides it until the next one. */
@Composable
fun UpdateBanner(version: String, onOpen: () -> Unit, onDismiss: () -> Unit, appName: String = "Stow") {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp))
            .background(Stow.colors.chip).clickable(onClick = onOpen).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = Stow.colors.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(tr("%s is out", "$appName $version"), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Stow.colors.text,
             maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(tr("See what's new"), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Stow.colors.accent, maxLines = 1)
        Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = tr("Hide"), onClick = onDismiss), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Close, contentDescription = tr("Hide"), tint = Stow.colors.secondaryText, modifier = Modifier.size(18.dp))
        }
    }
}

/** The small dot on a button or row that says there's an update. */
@Composable
fun UpdateDot(modifier: Modifier = Modifier) {
    Box(modifier.size(9.dp).clip(CircleShape).background(Stow.colors.accent))
}
