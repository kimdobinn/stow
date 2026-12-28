package dev.stow.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.stow.android.i18n.tr
import dev.stow.android.ui.PillButton
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowType
import dev.stow.android.ui.Text
import dev.stow.music.library.Song
import dev.stow.music.lyrics.LyricLine
import dev.stow.music.lyrics.Lyrics
import dev.stow.music.lyrics.LyricsFinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private sealed interface Words {
    data object Loading : Words
    data object None : Words
    data object NotKept : Words
    data class Failed(val message: String) : Words
    data class Found(val lyrics: Lyrics) : Words
}

/** The song's words, going along with it when they have times that fit. A tap on a line plays from there. `ask`: look them up right away. */
@Composable
fun LyricsPage(song: Song, modifier: Modifier, ask: Boolean = true) = WithLyrics(song, ask, modifier) { lyrics, onShift ->
    Column(Modifier.fillMaxSize()) {
        Lines(song, lyrics, Modifier.weight(1f))
        if (lyrics.timed) Timing(lyrics, onShift)
    }
}

/** Finds a song's words and shows them with `content`, or says why there are none (`without` puts that in its place). */
@Composable
internal fun WithLyrics(song: Song, ask: Boolean, modifier: Modifier, without: @Composable (why: @Composable () -> Unit) -> Unit = { it() }, content: @Composable (Lyrics, onShift: (Long) -> Unit) -> Unit) {
    val app = LocalMusic.current
    val scope = rememberCoroutineScope()
    var tries by remember(song.id) { mutableIntStateOf(0) }
    var words by remember(song.id) { mutableStateOf<Words>(Words.Loading) }
    LaunchedEffect(song.id, tries) {
        words = Words.Loading
        words = try {
            app.lyrics.find(song, ask = ask || tries > 0)?.let(Words::Found) ?: Words.None
        } catch (e: CancellationException) {
            throw e
        } catch (e: LyricsFinder.NotKept) {
            Words.NotKept
        } catch (e: Exception) {
            Words.Failed(why(e))
        }
        app.karaoke.lyricsChanged()
    }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        when (val w = words) {
            is Words.Found -> content(w.lyrics) { ms -> scope.launch { words = Words.Found(app.lyrics.shift(song, w.lyrics, ms)); app.karaoke.lyricsChanged() } }
            Words.Loading -> CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 2.5.dp)
            else -> without {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 28.dp)) {
                    Text(when (w) { is Words.Failed -> w.message; Words.NotKept -> tr("This song's lyrics aren't on the phone yet."); else -> tr("No lyrics for this song") }, style = StowType.callout, color = Dim, textAlign = TextAlign.Center)
                    if (w != Words.None) PillButton(if (w == Words.NotKept) tr("Get them online") else tr("Try again"), null, { tries++ })
                }
            }
        }
    }
}

@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    if (on) DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
}

/** Lines that keep the one being sung at the top of the room, until they're scrolled by hand; then they stay there for a while. */
@Composable
internal fun FollowingList(song: Song, lyrics: Lyrics, current: Int, playing: Boolean, padding: PaddingValues, modifier: Modifier = Modifier, end: LazyListScope.() -> Unit = {},
                           row: @Composable (Int, LyricLine, onTap: () -> Unit) -> Unit) {
    val player = LocalMusic.current.player
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var reading by remember(song.id) { mutableStateOf(false) }
    LaunchedEffect(dragged) { if (dragged) reading = true else if (reading) { delay(4_000); reading = false } }
    LaunchedEffect(current, reading, lyrics, playing) { if (current >= 0 && !reading) list.animateScrollToItem(current) }
    LazyColumn(modifier.fillMaxSize(), state = list, contentPadding = padding) {
        itemsIndexed(lyrics.lines) { i, line -> row(i, line) { lyrics.position(i)?.let(player::seekTo); reading = false } }
        end()
    }
}

@Composable
internal fun Lines(song: Song, lyrics: Lyrics, modifier: Modifier) {
    val player = LocalMusic.current.player
    val playing by player.playing.collectAsState()
    val position by rememberPosition(player, song, everyMs = 100)
    val current by remember(lyrics) { derivedStateOf { if (lyrics.follows) lyrics.at(position) else -1 } }
    KeepScreenOn(playing && lyrics.follows)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // The space above the first line keeps the one being sung a third of the way down.
        FollowingList(song, lyrics, current, playing, PaddingValues(start = 20.dp, end = 20.dp, top = if (lyrics.follows) maxHeight / 3 else 12.dp, bottom = if (lyrics.follows) maxHeight / 2 else 24.dp), end = {
            item(key = "credit") { Text(tr("Lyrics from %s", "LRCLIB"), style = StowType.caption, color = Dim, modifier = Modifier.padding(horizontal = 8.dp, vertical = 20.dp)) }
        }) { i, line, onTap ->
            val color by animateColorAsState(if (!lyrics.follows || i == current) Color.White else Color.White.copy(alpha = 0.42f), label = "line")
            Text(plain(line.text.ifEmpty { if (lyrics.timed) "♪" else " " }), style = if (lyrics.follows) StowType.title2 else StowType.body, fontWeight = if (lyrics.follows) FontWeight.Bold else null, color = color,
                 modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                     .then(if (lyrics.follows) Modifier.clickable(onClickLabel = tr("Play from here"), onClick = onTap) else Modifier)
                     .padding(horizontal = 8.dp, vertical = if (lyrics.follows) 9.dp else 3.dp))
        }
    }
}

/** The words and the song a little apart (a video with an intro, say): moved by hand, and kept. */
@Composable
internal fun Timing(lyrics: Lyrics, onShift: (Long) -> Unit) {
    val shift = lyrics.shiftMs ?: 0
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (!lyrics.follows) TextButton(onClick = { onShift(0) }, modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.14f))) { Text(tr("Follow the song"), color = Color.White, style = StowType.subheadline) }
        else {
            IconButton(onClick = { onShift(shift - 500) }) { Icon(Icons.Rounded.Remove, contentDescription = tr("Lyrics later"), tint = Dim, modifier = Modifier.size(20.dp)) }
            Text(tr("Lyrics %s s", String.format(Locale.US, "%+.1f", shift / 1000f)), style = StowType.caption, color = Dim)
            IconButton(onClick = { onShift(shift + 500) }) { Icon(Icons.Rounded.Add, contentDescription = tr("Lyrics earlier"), tint = Dim, modifier = Modifier.size(20.dp)) }
        }
    }
}
