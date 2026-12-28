package dev.stow.music.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stow.android.i18n.tr
import dev.stow.android.ui.Format
import dev.stow.android.ui.PillButton
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowType
import dev.stow.music.MusicApp
import dev.stow.music.karaoke.Choice
import dev.stow.music.karaoke.Karaoke
import dev.stow.music.karaoke.Making
import dev.stow.music.karaoke.Remover
import dev.stow.music.karaoke.Step
import dev.stow.music.library.Song
import dev.stow.music.lyrics.Lyrics
import kotlin.math.ceil

/** Opening the karaoke page is asking for karaoke; it goes on when the page closes, if there's something to go on with. */
@Composable
internal fun KaraokeWithPage(sheet: PlayerSheetState) {
    val app = LocalMusic.current
    if (sheet.page == PlayerPage.KARAOKE) DisposableEffect(Unit) {
        app.karaoke.turn(true)
        onDispose { if (app.player.current.value?.let(app.karaoke::has) != true) app.karaoke.turn(false) }
    }
}

/** Singing along: the song without its voice, and its words large. `ask`: look the words up right away. */
@Composable
fun KaraokePage(song: Song, modifier: Modifier, ask: Boolean = true) {
    val app = LocalMusic.current
    val karaoke = app.karaoke
    val songs by karaoke.songs.collectAsState()
    val making by karaoke.making.collectAsState()
    val made = songs[song.id]?.lag != null
    var early by remember(song.id) { mutableStateOf(false) }
    val mine = making?.takeIf { it.id == song.id }
    if (!made && !(early && mine != null)) return Make(song, mine, modifier) { early = true; karaoke.singEarly(song.id) }
    val choice = songs[song.id]?.choice ?: Choice()
    var choosing by remember(song.id) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        if (!made && mine != null) Text("${tr(mine.step.title)} · ${(mine.fraction * 100).toInt()}%", style = StowType.caption, color = Dim, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        WithLyrics(song, ask, Modifier.weight(1f), without = { why ->
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { why() }
                if (choosing) Parts(song, choice) { karaoke.choose(song.id, it) }
            }
        }) { lyrics, onShift ->
            Column(Modifier.fillMaxSize()) {
                if (!lyrics.follows) Lines(song, lyrics, Modifier.weight(1f))
                else if (choosing) Choose(song, lyrics, choice, Modifier.weight(1f)) { karaoke.choose(song.id, it) }
                else Sing(song, lyrics, choice, Modifier.weight(1f))
                if (choosing && !lyrics.follows) Parts(song, choice) { karaoke.choose(song.id, it) }
                // While singing, the room is for the words.
                if (lyrics.timed && (choosing || !lyrics.follows)) Timing(lyrics, onShift)
            }
        }
        Panel(choosing) { choosing = it }
    }
}

/** Says that a version is done, with a way to it; not when it's on the screen anyway. */
suspend fun karaokeNews(news: Karaoke.News, app: MusicApp, sheet: PlayerSheetState, snackbar: SnackbarHostState, sing: (Song) -> Unit) {
    if (sheet.open && sheet.page == PlayerPage.KARAOKE && app.player.current.value == news.song.id) return
    val text = if (news.why == null) tr("Karaoke is ready: %s", news.song.title) else tr("Couldn't make the karaoke version of %s", news.song.title)
    snackbar.currentSnackbarData?.dismiss()
    if (snackbar.showSnackbar(text, actionLabel = tr("Open"), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) sing(news.song)
}

/** On and off, whose lines, and how much of the voice stays. */
@Composable
private fun Panel(choosing: Boolean, onChoosing: (Boolean) -> Unit) {
    val app = LocalMusic.current
    val on by app.karaoke.on.collectAsState()
    val voice by app.prefs.karaokeVoice.state.collectAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        Pill(if (on) Icons.Rounded.Mic else Icons.Rounded.MicOff, tr("Karaoke"), on) { app.karaoke.turn(!on) }
        Pill(if (choosing) Icons.Rounded.Check else Icons.Rounded.TouchApp, if (choosing) tr("Done") else tr("My parts"), choosing) { onChoosing(!choosing) }
        val label = tr("The singer's voice")
        Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = if (on) Color.White else Dim, modifier = Modifier.padding(start = 6.dp).size(20.dp))
        Slider(voice, { app.prefs.karaokeVoice.value = it }, enabled = on, modifier = Modifier.weight(1f, fill = false).widthIn(max = 200.dp).semantics { contentDescription = label },
               colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                                              disabledThumbColor = Dim, disabledActiveTrackColor = Dim, disabledInactiveTrackColor = Color.White.copy(alpha = 0.16f)))
    }
}

/** A button that's on or off: white when on, so it isn't told by the picture alone. */
@Composable
private fun Pill(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val state = if (on) tr("On") else tr("Off")
    val ink = if (on) Color.Black else Color.White
    Row(Modifier.height(40.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.14f)).clickable(role = Role.Switch, onClick = onClick).semantics { stateDescription = state }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
    }
}

/** No version yet: what it is, and how far it's being made. */
@Composable
private fun Make(song: Song, making: Making?, modifier: Modifier, onStart: () -> Unit) {
    val app = LocalMusic.current
    val wanted by app.karaoke.wanted.collectAsState()
    val problems by app.karaoke.problems.collectAsState()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val roomy = maxHeight > 340.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
            if (roomy) Icon(Icons.Rounded.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(56.dp))
            if (making == null && song.id !in wanted) {
                Text(tr("Sing it yourself"), style = StowType.title2, color = Color.White, textAlign = TextAlign.Center)
                Text(tr("Takes the voice out of this song, on your phone. It takes a few minutes, once; the result is kept with the song and works offline."), style = StowType.callout, color = Dim, textAlign = TextAlign.Center)
                val first = remember(song.id) { !Remover.isHere(app) }
                if (first) Text(tr("The first time, it downloads the voice remover too (%s).", Format.bytes(Remover.BYTES)), style = StowType.footnote, color = Dim, textAlign = TextAlign.Center)
                problems[song.id]?.let { Text(it, style = StowType.callout, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 14.dp, vertical = 10.dp)) }
                PillButton(if (song.id in problems) tr("Try again") else tr("Make the karaoke version"), Icons.Rounded.Mic, { app.karaoke.make(song) }, filled = true)
                Text(tr("Voice removal by the Ultimate Vocal Remover project"), style = StowType.caption, color = Dim, textAlign = TextAlign.Center)
            } else {
                val now = making ?: Making(song.id, Step.WAITING)
                Text(tr(now.step.title), style = StowType.title3, color = Color.White, textAlign = TextAlign.Center)
                val shown by animateFloatAsState(now.fraction, label = "made")
                if (now.fraction > 0) LinearProgressIndicator({ shown }, Modifier.widthIn(max = 420.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Color.White, trackColor = Color.White.copy(alpha = 0.25f), drawStopIndicator = {})
                else CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 2.5.dp)
                Text(now.secondsLeft?.let { tr("About %s left", Format.duration(it * 1000L)) } ?: tr("You can go on using the app."), style = StowType.footnote, color = Dim)
                if (now.ahead) PillButton(tr("Start singing now"), Icons.Rounded.Mic, onStart, filled = true)
                TextButton(onClick = { app.karaoke.cancel(song.id) }) { Text(tr("Cancel"), color = Color.White) }
            }
        }
    }
}

/** The words large, the line being sung brightest. Lines whose voice stays are smaller: those are the singer's. */
@Composable
private fun Sing(song: Song, lyrics: Lyrics, choice: Choice, modifier: Modifier) {
    val player = LocalMusic.current.player
    val playing by player.playing.collectAsState()
    val position by rememberPosition(player, song, everyMs = 80)
    val current by remember(lyrics) { derivedStateOf { lyrics.at(position) } }
    KeepScreenOn(playing)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val large = maxWidth > 600.dp
        FollowingList(song, lyrics, current, playing, PaddingValues(start = 20.dp, end = 20.dp, top = maxHeight / 3, bottom = maxHeight / 2)) { i, line, onTap ->
            val mine = choice.lines == null || line.ms in choice.lines
            val light by animateFloatAsState(if (i == current) 1f else if (i < current) 0.3f else 0.55f, label = "line")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = tr("Play from here"), onClick = onTap).padding(horizontal = 6.dp, vertical = if (mine) 11.dp else 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (mine && line.text.isNotEmpty() && startsAgain(lyrics, i)) {
                    // Three seconds' notice after an instrumental part; its room is always there, so nothing jumps.
                    val dots by remember(lyrics, i) { derivedStateOf { val left = (lyrics.position(i) ?: 0) - position; if (left in 1..3_000) ceil(left / 1000f).toInt() else 0 } }
                    Text(plain("●".repeat(dots).ifEmpty { " " }), fontSize = 14.sp, lineHeight = 22.sp, letterSpacing = 6.sp, color = Color.White)
                }
                Text(plain(line.text.ifEmpty { "♪" }), textAlign = TextAlign.Center, color = Color.White.copy(alpha = light), fontWeight = if (mine) FontWeight.Bold else FontWeight.Medium,
                     fontSize = if (mine) (if (large) 38 else 28).sp else (if (large) 26 else 19).sp, lineHeight = if (mine) (if (large) 48 else 36).sp else (if (large) 34 else 26).sp)
            }
        }
    }
}

/** The first line, or one after a pause of some length. */
private fun startsAgain(lyrics: Lyrics, i: Int): Boolean {
    val at = lyrics.lines[i].ms ?: return false
    val before = lyrics.lines.getOrNull(i - 1) ?: return at > 3_000
    return before.text.isEmpty() && at - (before.ms ?: at) > 4_000
}

/** Whose line is whose: the ticked ones are the listener's, and lose their voice. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Choose(song: Song, lyrics: Lyrics, choice: Choice, modifier: Modifier, onChange: (Choice) -> Unit) {
    val player = LocalMusic.current.player
    val position by rememberPosition(player, song, everyMs = 100)
    val current by remember(lyrics) { derivedStateOf { lyrics.at(position) } }
    val all = remember(lyrics) { lyrics.lines.filter { it.text.isNotEmpty() }.mapNotNull { it.ms }.toSet() }
    val picked = choice.lines ?: all
    var last by remember(lyrics) { mutableStateOf<Int?>(null) }
    fun set(lines: Set<Long>) = onChange(choice.copy(lines = lines.takeIf { it != all }))
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 28.dp)) {
            Text(tr("Tick the lines you'll sing"), style = StowType.headline, color = Color.White)
            Text(tr("Their voice is taken out. The others are heard as they are. Hold a line to do all of them from the last one."), style = StowType.footnote, color = Dim, modifier = Modifier.padding(top = 2.dp))
        }
        Row(Modifier.padding(horizontal = 16.dp)) {
            TextButton(onClick = { set(all) }) { Text(tr("All"), color = Color.White) }
            TextButton(onClick = { set(emptySet()) }) { Text(tr("None"), color = Color.White) }
            TextButton(onClick = { set(all - picked) }) { Text(tr("Swap"), color = Color.White) }
        }
        FollowingList(song, lyrics, current, playing = false, PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), Modifier.weight(1f)) { i, line, _ ->
            val ms = line.ms
            if (line.text.isNotEmpty() && ms != null) {
                val on = ms in picked
                val state = if (on) tr("Selected") else tr("Not selected")
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (i == current) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                        .combinedClickable(role = Role.Checkbox, onLongClickLabel = tr("Up to here"), onLongClick = {
                            val from = last ?: i
                            val lines = (minOf(from, i)..maxOf(from, i)).map { lyrics.lines[it] }.filter { it.text.isNotEmpty() }.mapNotNull { it.ms }.toSet()
                            // As the last one tapped is now.
                            set(if (lyrics.lines[from].ms in picked) picked + lines else picked - lines)
                            last = i
                        }) { set(if (on) picked - ms else picked + ms); last = i }
                        .semantics(mergeDescendants = true) { stateDescription = state }
                        .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        if (on) Icon(Icons.Rounded.Mic, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(plain(line.text), style = StowType.body, fontWeight = if (on) FontWeight.SemiBold else null, color = if (on) Color.White else Dim)
                }
            }
        }
    }
}

/** For songs without timed lyrics: parts marked while the song plays. */
@Composable
private fun Parts(song: Song, choice: Choice, onChange: (Choice) -> Unit) {
    val player = LocalMusic.current.player
    val position by rememberPosition(player, song, everyMs = 100)
    var began by remember(song.id) { mutableStateOf<Long?>(null) }
    val total = (player.durationMs.takeIf { it > 0 } ?: song.durationMs).coerceAtLeast(1)
    val parts = choice.parts.orEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (parts.isEmpty() && began == null) tr("The voice is out of the whole song. To take it out of your parts only, mark them while the song plays.") else tr("The voice is only taken out of your parts."), style = StowType.footnote, color = Dim)
        Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.14f)).drawBehind {
            val now = position
            (parts + listOfNotNull(began?.let { minOf(it, now)..maxOf(it, now) })).forEach { part ->
                val x = size.width * part.first / total
                drawRoundRect(Color.White.copy(alpha = 0.75f), Offset(x, 0f), Size((size.width * part.last / total - x).coerceAtLeast(2.dp.toPx()), size.height), CornerRadius(2.dp.toPx()))
            }
            drawRect(Color.White, Offset(size.width * now / total, 0f), Size(2.dp.toPx(), size.height))
        })
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill(Icons.Rounded.Mic, if (began == null) tr("My part starts") else tr("My part ends"), began != null) {
                val from = began
                if (from == null) began = position
                else {
                    began = null
                    val now = position
                    if (now != from) onChange(choice.copy(parts = joined(parts + listOf(minOf(from, now)..maxOf(from, now)))))
                }
            }
            parts.forEach { part ->
                Row(Modifier.height(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClickLabel = tr("Play from here")) { player.seekTo(part.first) }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(plain("${Format.duration(part.first)} – ${Format.duration(part.last)}"), style = StowType.subheadline, color = Color.White, maxLines = 1)
                    IconButton(onClick = { onChange(choice.copy(parts = (parts - listOf(part).toSet()).ifEmpty { null })) }) { Icon(Icons.Rounded.Close, contentDescription = tr("Remove"), tint = Dim, modifier = Modifier.size(18.dp)) }
                }
            }
        }
    }
}

/** In order, with those that touch as one. */
internal fun joined(parts: List<LongRange>): List<LongRange> = parts.sortedBy { it.first }.fold(emptyList()) { done, part ->
    val last = done.lastOrNull()
    if (last != null && part.first <= last.last) done.dropLast(1) + listOf(last.first..maxOf(last.last, part.last)) else done + listOf(part)
}
