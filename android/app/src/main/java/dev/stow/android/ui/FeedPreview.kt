package dev.stow.android.ui

import dev.stow.android.i18n.tr
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.stow.android.data.VideoSize
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The feed's measures at each [VideoSize], in dp of the real screen: what Settings' preview is
 * drawn from, to scale, so it shows about as many videos as the feed will.
 */
object FeedPreviewRules {
    /** One video in the feed: how many to a row, its share of the row, its picture and its whole height. */
    data class Item(val columns: Int, val cellWidth: Float, val thumbWidth: Float, val thumbHeight: Float, val height: Float)

    /** Above Home's list: the status bar, the title and the chips. */
    const val TOP_DP = 136f
    /** Under a Large card's picture: two lines of title beside the channel, who and when, and the gap to the next. */
    const val LARGE_TEXT_DP = 94f
    /** Under a Medium card's picture: the same in smaller text. */
    const val MEDIUM_TEXT_DP = 88f
    /** The least a Small row's text takes (its picture is usually taller). */
    const val SMALL_TEXT_DP = 77f

    fun item(size: VideoSize, widthDp: Int): Item {
        val columns = size.columns(widthDp)
        return when (size) {
            VideoSize.LARGE -> {
                val cell = widthDp.toFloat() / columns
                val thumb = cell - 32
                Item(columns, cell, thumb, thumb * 9 / 16, 8 + thumb * 9 / 16 + LARGE_TEXT_DP)
            }
            VideoSize.MEDIUM -> {
                val cell = (widthDp - 20f) / columns
                val thumb = cell - 12
                Item(columns, cell, thumb, thumb * 9 / 16, 6 + thumb * 9 / 16 + MEDIUM_TEXT_DP)
            }
            VideoSize.SMALL -> {
                val cell = widthDp.toFloat() / columns
                val thumb = minOf(cell * 0.4f, 260f)
                Item(columns, cell, thumb, thumb * 9 / 16, 16 + maxOf(thumb * 9 / 16, SMALL_TEXT_DP))
            }
        }
    }

    /** About how many videos one screen shows before scrolling. */
    fun visible(size: VideoSize, widthDp: Int, heightDp: Int): Float {
        val item = item(size, widthDp)
        return (heightDp - TOP_DP).coerceAtLeast(0f) / item.height * item.columns
    }

    /** Rows to draw so the preview's screen is filled past its end. */
    fun rows(size: VideoSize, widthDp: Int, heightDp: Int): Int =
        ceil((heightDp - TOP_DP).coerceAtLeast(0f) / item(size, widthDp).height).toInt() + 1

    /** The preview's size against the real screen: as big as fits in `maxWidth` × `maxHeight`. */
    fun scale(widthDp: Int, heightDp: Int, maxWidth: Float = 170f, maxHeight: Float = 290f): Float =
        minOf(maxWidth / widthDp, maxHeight / heightDp)

    /** "About 7 videos a screen". */
    fun summary(size: VideoSize, widthDp: Int, heightDp: Int): String {
        val count = visible(size, widthDp, heightDp)
        val low = count.toInt().coerceAtLeast(1)
        return when {
            count < 1.25f -> tr("About 1 video a screen")
            count - low < 0.25f -> tr("About %s videos a screen", low)
            else -> tr("%s to %s videos a screen", low, low + 1)
        }
    }
}

/**
 * Settings › Video size: this phone's screen in small, with Home as it will look at `size`. Drawn
 * to scale from [FeedPreviewRules]; the pictures are the feed's own (`thumbnails`, grey blocks past
 * its end), the text is bars.
 */
@Composable
fun FeedPreview(size: VideoSize, thumbnails: List<String?>, modifier: Modifier = Modifier) {
    val config = LocalConfiguration.current
    val width = config.screenWidthDp
    val height = config.screenHeightDp
    // A tablet's dialog is wider, and its screen needs the room to show anything.
    val s = FeedPreviewRules.scale(width, height, maxWidth = if (width >= 600) 300f else 170f)
    val colors = Stow.colors
    val frame = RoundedCornerShape(18.dp)
    Box(modifier.size((width * s).dp, (height * s).dp).clip(frame).background(colors.background).border(1.5.dp, colors.divider, frame)
            .clearAndSetSemantics { contentDescription = tr("Preview: %s", FeedPreviewRules.summary(size, width, height)) }) {
        Column(Modifier.fillMaxSize()) {
            // The title with its two buttons, then the chips: FeedPreviewRules.TOP_DP in all.
            Row(Modifier.fillMaxWidth().padding(start = (16 * s).dp, end = (12 * s).dp, top = (38 * s).dp, bottom = (4 * s).dp),
                verticalAlignment = Alignment.CenterVertically) {
                Bar((96 * s).dp, (28 * s).dp, colors.text)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size((44 * s).dp).clip(CircleShape).background(colors.chip))
                Spacer(Modifier.width((10 * s).dp))
                Box(Modifier.size((44 * s).dp).clip(CircleShape).background(colors.chip))
            }
            Row(Modifier.padding(horizontal = (16 * s).dp, vertical = (8 * s).dp), horizontalArrangement = Arrangement.spacedBy((8 * s).dp)) {
                Bar((48 * s).dp, (34 * s).dp, colors.text)
                Bar((120 * s).dp, (34 * s).dp, colors.chip)
            }
            // One size fades into the next as it's picked.
            Crossfade(size, animationSpec = tween(Motion.MEDIUM), label = "feed-preview") { shown ->
                PreviewFeed(shown, thumbnails, width, height, s)
            }
        }
        // The tabs float over the list's end.
        val tabs = RoundedCornerShape(percent = 50)
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = (14 * s).dp)
                .size((minOf(width - 40, 420) * s).dp, (62 * s).dp)
                .shadow(4.dp, tabs).clip(tabs).background(colors.raised).border(0.5.dp, colors.divider, tabs),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            repeat(4) { Box(Modifier.size((22 * s).dp).clip(CircleShape).background(if (it == 0) colors.accent else colors.secondaryText.copy(alpha = 0.5f))) }
        }
    }
}

@Composable
private fun PreviewFeed(size: VideoSize, thumbnails: List<String?>, width: Int, height: Int, s: Float) {
    val item = FeedPreviewRules.item(size, width)
    val rows = FeedPreviewRules.rows(size, width, height)
    val colors = Stow.colors
    val title = colors.text.copy(alpha = 0.8f)
    val meta = colors.secondaryText.copy(alpha = 0.55f)
    // Not scrollable: only so the rows keep their height past the end of the little screen.
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = false)) {
        repeat(rows) { row ->
            Row(Modifier.padding(horizontal = if (size == VideoSize.MEDIUM) (TileRowEdge.value * s).dp else 0.dp)) {
                repeat(item.columns) { column ->
                    val url = thumbnails.getOrNull(row * item.columns + column)
                    val cell = Modifier.size((item.cellWidth * s).dp, (item.height * s).dp)
                    when (size) {
                        VideoSize.LARGE -> Column(cell.padding(horizontal = (16 * s).dp)) {
                            Picture(url, Modifier.padding(top = (8 * s).dp).fillMaxWidth(), (14 * s).dp)
                            Row(Modifier.padding(top = (12 * s).dp)) {
                                Box(Modifier.size((36 * s).dp).clip(CircleShape).background(colors.chip))
                                Spacer(Modifier.width((12 * s).dp))
                                Lines(s, 15f, 12f, title, meta)
                            }
                        }
                        VideoSize.MEDIUM -> Column(cell.padding(horizontal = (6 * s).dp)) {
                            Picture(url, Modifier.padding(top = (6 * s).dp).fillMaxWidth(), (10 * s).dp)
                            Spacer(Modifier.height((9 * s).dp))
                            Lines(s, 13f, 11f, title, meta)
                        }
                        VideoSize.SMALL -> Row(cell.padding(start = (16 * s).dp, end = (16 * s).dp, top = (8 * s).dp)) {
                            Picture(url, Modifier.width((item.thumbWidth * s).dp), (10 * s).dp)
                            Spacer(Modifier.width((12 * s).dp))
                            Lines(s, 13f, 11f, title, meta)
                        }
                    }
                }
            }
        }
    }
}

/** A video's picture, or a grey block where the feed has none to show. */
@Composable
private fun Picture(url: String?, modifier: Modifier, corner: Dp) {
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(corner)).background(Stow.colors.chip)) {
        if (url != null && !LocalCalm.current) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** Two lines of title and one of who and when, as bars. */
@Composable
private fun Lines(s: Float, titleDp: Float, metaDp: Float, title: Color, meta: Color) {
    Column(Modifier.fillMaxWidth()) {
        Bar(null, (titleDp * s).dp, title, 0.92f)
        Spacer(Modifier.height((titleDp * 0.45f * s).dp))
        Bar(null, (titleDp * s).dp, title, 0.6f)
        Spacer(Modifier.height((titleDp * 0.6f * s).dp))
        Bar(null, (metaDp * s).dp, meta, 0.75f)
    }
}

/** A rounded bar: `width` wide, or `fraction` of the room there is. */
@Composable
private fun Bar(width: Dp?, height: Dp, color: Color, fraction: Float = 1f) {
    Box((if (width != null) Modifier.width(width) else Modifier.fillMaxWidth(fraction)).height(height)
            .clip(RoundedCornerShape(percent = 50)).background(color))
}
