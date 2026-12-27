package dev.stow.android.ui

import dev.stow.android.i18n.tr
import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import dev.stow.android.ui.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.stow.android.data.Video
import dev.stow.android.player.StoryboardSheets
import dev.stow.android.sync.Chapter
import dev.stow.android.sync.Chapters
import dev.stow.android.sync.VideoDetails
import kotlin.math.roundToInt

/** Opens the phone's share sheet with the video's YouTube link (from `atMs` when given). */
fun shareVideo(context: Context, video: Video, atMs: Long? = null) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, ShareLink.url(video.id, atMs))
        putExtra(Intent.EXTRA_SUBJECT, video.title)
    }
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Only a place past the first few seconds is worth sharing from. */
internal fun sharePosition(positionMs: Long?): Long? = positionMs?.takeIf { it >= 1_000 }

/**
 * The watch page's Share pill: straight to the share sheet, or, while the video plays, a choice
 * between the plain link and one from the current time (as YouTube's "Start at").
 */
@Composable
fun SharePill(video: Video, positionOf: () -> Long?) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf<Long?>(null) }
    Box {
        PillButton(tr("Share"), Icons.Outlined.Share, onClick = {
            val at = sharePosition(positionOf())
            if (at == null) shareVideo(context, video) else menu = at
        })
        DropdownMenu(expanded = menu != null, onDismissRequest = { menu = null }) {
            val at = menu ?: 0L
            DropdownMenuItem(text = { Text(tr("Share")) }, onClick = { menu = null; shareVideo(context, video) })
            DropdownMenuItem(text = { Text(tr("Share from %s", Format.duration(at))) }, onClick = { menu = null; shareVideo(context, video, at) })
        }
    }
}

/** YouTube's link blue, readable on the page's background. */
@Composable
private fun linkColor(): Color = if (Stow.colors.background.luminance() < 0.5f) Color(0xFF3EA6FF) else Color(0xFF065FD4)

/**
 * The description box under the actions, like YouTube's: a few lines and "…more"; tapped, the
 * exact counts and the whole text, its links opening and its times ("1:23") playing from there.
 */
@Composable
fun DescriptionCard(details: VideoDetails, onSeek: (Long) -> Unit) {
    var open by remember(details.id) { mutableStateOf(false) }
    val colors = Stow.colors
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.chip)
            .clickable(enabled = !open) { open = true }
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .animateContentSize(tween(Motion.MEDIUM, easing = Motion.Standard))) {
        if (open) {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                details.likeCount?.let { Stat(WatchText.exact(it), tr("Likes")) }
                details.viewCount?.let { Stat(WatchText.exact(it), tr("Views")) }
                details.uploadedAt?.let { at ->
                    val day = WatchText.day(at)
                    Stat(day.substringBeforeLast(","), day.substringAfterLast(", "))
                }
            }
            if (details.description.isNotEmpty()) {
                val link = linkColor()
                val styles = TextLinkStyles(SpanStyle(color = link))
                val text = remember(details.description, details.durationMs, link) {
                    buildAnnotatedString {
                        DescriptionText.parts(details.description, details.durationMs).forEach { part ->
                            when (part) {
                                is DescriptionText.Part.Plain -> append(part.text)
                                is DescriptionText.Part.Link -> withLink(LinkAnnotation.Url(part.url, styles)) { append(part.text) }
                                is DescriptionText.Part.Time -> withLink(LinkAnnotation.Clickable("t${part.ms}", styles) { onSeek(part.ms) }) { append(part.text) }
                            }
                        }
                    }
                }
                Text(text, style = StowType.subheadline, color = colors.text)
            }
            Text(tr("Show less"), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = colors.text,
                 modifier = Modifier.padding(top = 10.dp).clickable { open = false }.padding(vertical = 4.dp))
        } else {
            Text(details.description.ifEmpty { tr("No description") }, style = StowType.subheadline,
                 color = if (details.description.isEmpty()) colors.secondaryText else colors.text,
                 maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(tr("…more"), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = colors.text,
                 modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = StowType.headline, color = Stow.colors.text)
        Text(label, style = StowType.caption, color = Stow.colors.secondaryText)
    }
}

/** A storyboard's frame at `timeMs`, filling `modifier` (nothing until its sheet has come). */
@Composable
fun StoryboardFrame(sheets: StoryboardSheets, timeMs: Long, modifier: Modifier = Modifier) {
    val found = sheets.frame(timeMs) ?: return
    val (image, frame) = found
    val board = sheets.storyboard
    Canvas(modifier) {
        drawImage(image, srcOffset = IntOffset(frame.x, frame.y), srcSize = IntSize(board.frameWidth, board.frameHeight),
                  dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }
}

/** One chapter's picture (its first frame, when there are storyboards) with its start time on it. */
@Composable
private fun ChapterPicture(chapter: Chapter, sheets: StoryboardSheets?, width: Dp, current: Boolean) {
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.width(width).aspectRatio(16f / 9f).clip(shape).background(Stow.colors.divider)
            .then(if (current) Modifier.border(2.dp, Stow.colors.accent, shape) else Modifier)) {
        // The frame a moment in, which is less often the black between scenes.
        if (sheets != null) StoryboardFrame(sheets, chapter.startMs + 1_000, Modifier.fillMaxSize())
        Text(Format.duration(chapter.startMs), style = StowType.caption, fontWeight = FontWeight.SemiBold, color = Color.White,
             modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                 .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
    }
}

/** The watch page's chapters: a row of them to swipe through, the playing one marked; tap one to play from there. */
@Composable
fun ChaptersRow(chapters: List<Chapter>, positionMs: () -> Long, sheets: StoryboardSheets?, onSeek: (Long) -> Unit) {
    // Read here, so the page around it isn't redrawn as the video plays: only a new chapter redraws the row.
    val playing by remember(chapters) { androidx.compose.runtime.derivedStateOf { Chapters.indexAt(chapters, positionMs()) ?: 0 } }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = playing)
    // The row follows along as the video moves into a new chapter.
    LaunchedEffect(playing) { if (playing !in list.layoutInfo.visibleItemsInfo.map { it.index }) list.animateScrollToItem(playing) }
    Column(Modifier.padding(top = 10.dp, bottom = 6.dp)) {
        Text(tr("Chapters"), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Stow.colors.text,
             modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(8.dp))
        LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(chapters, key = { i, c -> "$i-${c.startMs}" }) { i, chapter ->
                Column(Modifier.width(150.dp).clip(RoundedCornerShape(8.dp)).clickable { onSeek(chapter.startMs) }) {
                    ChapterPicture(chapter, sheets, 150.dp, current = i == playing)
                    Spacer(Modifier.height(6.dp))
                    Text(plain(chapter.title), style = StowType.footnote, fontWeight = if (i == playing) FontWeight.SemiBold else FontWeight.Normal,
                         color = Stow.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** All the chapters in a sheet (from the chapter's name on the video); tap one to play from there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChaptersSheet(chapters: List<Chapter>, positionMs: Long, sheets: StoryboardSheets?, onSeek: (Long) -> Unit, onDismiss: () -> Unit) {
    val playing = Chapters.indexAt(chapters, positionMs) ?: 0
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                     containerColor = Stow.colors.raised) {
        Column(Modifier.fillMaxWidth()) {
            Text(tr("Chapters"), style = StowType.headline, color = Stow.colors.text, modifier = Modifier.padding(start = 16.dp, bottom = 10.dp))
            HorizontalDivider(thickness = 0.5.dp, color = Stow.colors.divider)
            LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = (playing - 1).coerceAtLeast(0)),
                       modifier = Modifier.navigationBarsPadding()) {
                itemsIndexed(chapters, key = { i, c -> "$i-${c.startMs}" }) { i, chapter ->
                    Row(Modifier.fillMaxWidth().background(if (i == playing) Stow.colors.chip else Color.Transparent)
                            .clickable { onSeek(chapter.startMs); onDismiss() }
                            .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChapterPicture(chapter, sheets, 112.dp, current = false)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(plain(chapter.title), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Stow.colors.text,
                                 maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(Format.duration(chapter.startMs), style = StowType.footnote, color = Stow.colors.secondaryText)
                        }
                    }
                }
            }
        }
    }
}
