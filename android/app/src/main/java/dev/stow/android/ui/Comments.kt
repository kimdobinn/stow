package dev.stow.android.ui

import dev.stow.android.i18n.tr
import kotlinx.coroutines.flow.first
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import dev.stow.android.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.stow.android.data.Comment
import dev.stow.android.data.CommentsPage
import dev.stow.android.data.Video
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The name and picture of channels opened from a comment, for their page's header: someone who
 * never uploaded has an empty channel that names nobody.
 */
object ChannelHints {
    private val known = androidx.compose.runtime.mutableStateMapOf<String, Pair<String, String?>>()
    fun remember(id: String, title: String, avatar: String?) { known[id] = title to avatar }
    fun title(id: String): String? = known[id]?.first
    fun avatar(id: String): String? = known[id]?.second
}

internal sealed interface CommentsState {
    data object Loading : CommentsState
    data class Loaded(val page: CommentsPage) : CommentsState
    data object Failed : CommentsState
}

/**
 * A video's comments, shared by the teaser card and the panel (so scrolling the card away keeps
 * them, and a refresh in the panel updates the card).
 */
@Stable
class CommentsHolder internal constructor() {
    internal var state by mutableStateOf<CommentsState>(CommentsState.Loading)
    internal var attempt by mutableIntStateOf(0)
    /** Fetching again with the old ones still shown. */
    internal var refreshing by mutableStateOf(false)
    /** The panel under the video is up. */
    var open by mutableStateOf(false)

    internal fun refresh() { attempt++ }
}

/**
 * The comments for `video` (null while nothing plays), loaded once `ready` (the video is playing:
 * the lookup and the first seconds of the stream go first), after a few seconds anyway, or at once
 * when the panel opens. Saved comments show at once.
 */
@Composable
fun rememberComments(video: Video?, ready: Boolean, load: suspend (Video, Boolean) -> CommentsPage): CommentsHolder {
    val holder = remember(video?.id) { CommentsHolder() }
    val isReady by androidx.compose.runtime.rememberUpdatedState(ready)
    LaunchedEffect(holder, holder.attempt) {
        if (video == null) return@LaunchedEffect
        if (holder.attempt == 0) {
            kotlinx.coroutines.withTimeoutOrNull(COMMENTS_WAIT_MS) {
                androidx.compose.runtime.snapshotFlow { isReady || holder.open }.first { it }
            }
        }
        val had = holder.state is CommentsState.Loaded
        if (had) holder.refreshing = true else holder.state = CommentsState.Loading
        val result = runCatching { load(video, holder.attempt > 0) }
        holder.refreshing = false
        result.fold({ holder.state = CommentsState.Loaded(it) }, { if (!had) holder.state = CommentsState.Failed })
    }
    return holder
}

/**
 * YouTube's comments teaser under the watch page's actions: the count and the top comment; tap
 * for all of them in the panel under the video ([CommentsPanel]).
 */
@Composable
fun CommentsCard(comments: CommentsHolder) {
    val current = comments.state
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip12().background(Stow.colors.chip)
            .clickable {
                when (current) {
                    is CommentsState.Loaded -> if (current.page.threads.isNotEmpty()) comments.open = true
                    CommentsState.Failed -> comments.refresh()
                    CommentsState.Loading -> {}
                }
            }
            .padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Comments"), style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = Stow.colors.text)
            (current as? CommentsState.Loaded)?.page?.shownCount?.let {
                Spacer(Modifier.width(6.dp))
                Text(Format.shortCount(it), style = StowType.subheadline, color = Stow.colors.secondaryText)
            }
        }
        Spacer(Modifier.height(8.dp))
        // Loading → the top comment (or the error) fades over, and the card grows smoothly to fit,
        // so Up next below eases down instead of jumping.
        AnimatedContent(current, contentKey = { it::class }, transitionSpec = {
            fadeIn(tween(Motion.SHORT)) togetherWith fadeOut(tween(100)) using
                SizeTransform(clip = false) { _, _ -> tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate) }
        }, label = "comments") { shown ->
            when (shown) {
                CommentsState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Stow.colors.secondaryText)
                    Spacer(Modifier.width(8.dp))
                    Text(tr("Loading comments…"), style = StowType.footnote, color = Stow.colors.secondaryText)
                }
                CommentsState.Failed ->
                    Text(tr("Couldn't load the comments. Tap to try again."), style = StowType.footnote, color = Stow.colors.secondaryText)
                is CommentsState.Loaded -> {
                    val top = shown.page.threads.firstOrNull()
                    if (top == null) {
                        Text(tr("No comments yet, or they're turned off."), style = StowType.footnote, color = Stow.colors.secondaryText)
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                        ChannelAvatar(top.authorThumbnail, 24.dp, name = top.author.removePrefix("@"))
                        Spacer(Modifier.width(10.dp))
                        Text(plain(top.text), style = StowType.footnote, color = Stow.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * All the comments, as on YouTube: a panel that slides up over the page under the video (which
 * keeps playing in view), not a sheet over the whole screen. Drag it down by its top, or pull the
 * list down from its start, to put it away; back and the close button do too. `modifier` places it
 * over the area under the video.
 */
@Composable
fun CommentsPanel(comments: CommentsHolder, onOpenChannel: (String) -> Unit, modifier: Modifier = Modifier) {
    val page = rememberLast((comments.state as? CommentsState.Loaded)?.page)
    // Shown from the moment it opens until it has slid away.
    var shown by remember(comments) { mutableStateOf(false) }
    if (comments.open) shown = true
    BackHandler(enabled = comments.open) { comments.open = false }
    if (!shown || page == null) return
    BoxWithConstraints(modifier.clipToBounds()) {
        val full = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val density = LocalDensity.current
        val flick = with(density) { Motion.FLICK_DP_PER_SECOND.dp.toPx() }
        val scope = rememberCoroutineScope()
        // How far down it is: `slide` for opening, closing and settling; `drag` follows the finger.
        val slide = remember { Animatable(full) }
        var drag by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(comments.open) {
            if (comments.open) slide.animateTo(0f, Motion.enter(Motion.LONG))
            else {
                slide.snapTo(slide.value + drag); drag = 0f
                slide.animateTo(full, Motion.exit(200))
                shown = false
            }
        }
        fun settle(velocity: Float) {
            val down = drag
            if (down <= 0f) return
            if (down > full * 0.25f || velocity > flick) {
                scope.launch {
                    slide.snapTo(slide.value + drag); drag = 0f
                    slide.animateTo(full, Motion.Fling, initialVelocity = velocity)
                    comments.open = false
                }
            } else scope.launch {
                slide.snapTo(slide.value + drag); drag = 0f
                slide.animateTo(0f, Motion.SnapBack, initialVelocity = velocity)
            }
        }
        // The list pulled down past its start takes the panel with it; pushed back up, the panel
        // returns first, then the list scrolls.
        val pull = remember(comments) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (available.y < 0 && drag > 0f) {
                        val used = maxOf(available.y, -drag)
                        drag += used
                        return Offset(0f, used)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                    drag += available.y
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (drag <= 0f) return Velocity.Zero
                    settle(available.y)
                    return available
                }
            }
        }
        Column(Modifier.fillMaxSize().offset { IntOffset(0, (slide.value + drag).roundToInt()) }
                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)).background(Stow.colors.raised)) {
            // The top: a handle and the title, dragged to move the panel.
            Column(Modifier.fillMaxWidth().draggable(
                    rememberDraggableState { delta -> drag = (drag + delta).coerceAtLeast(0f) }, Orientation.Vertical,
                    onDragStopped = { velocity -> settle(velocity) })) {
                Box(Modifier.padding(top = 8.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp))
                        .background(Stow.colors.secondaryText.copy(alpha = 0.4f)).align(Alignment.CenterHorizontally))
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Comments"), style = StowType.headline, color = Stow.colors.text)
                    Spacer(Modifier.width(8.dp))
                    Text(page.shownCount?.let(Format::shortCount) ?: tr("Top"), style = StowType.subheadline,
                         color = Stow.colors.secondaryText, modifier = Modifier.weight(1f))
                    if (comments.refreshing) {
                        CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(18.dp), strokeWidth = 2.dp,
                                                  color = Stow.colors.secondaryText)
                    } else IconButton(onClick = { comments.refresh() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = tr("Refresh"), tint = Stow.colors.text)
                    }
                    IconButton(onClick = { comments.open = false }) {
                        Icon(Icons.Rounded.Close, contentDescription = tr("Close comments"), tint = Stow.colors.text)
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = Stow.colors.divider)
            // The panel reaches the bottom of the screen: the last comment scrolls clear of the
            // navigation bar (the gesture handle or the buttons) rather than ending under it.
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LazyColumn(Modifier.fillMaxSize().nestedScroll(pull), verticalArrangement = Arrangement.spacedBy(18.dp),
                       contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + navBottom)) {
                items(page.threads, key = { it.id }) { CommentThread(it, onOpenChannel) }
            }
        }
    }
}

@Composable
private fun CommentThread(thread: Comment, onOpenChannel: (String) -> Unit) {
    var showReplies by remember(thread.id) { mutableStateOf(false) }
    Column {
        CommentRow(thread, 32, onOpenChannel)
        if (thread.replies.isNotEmpty()) {
            Row(Modifier.padding(start = 42.dp, top = 6.dp).clip12().clickable { showReplies = !showReplies }
                    .padding(vertical = 4.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (showReplies) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null,
                     tint = Stow.colors.accent, modifier = Modifier.size(20.dp))
                Text(if (thread.replies.size == 1) tr("1 reply") else tr("%s replies", thread.replies.size), style = StowType.footnote,
                     fontWeight = FontWeight.SemiBold, color = Stow.colors.accent)
            }
            // The thread opens downward and the replies fade in as it grows (and fold away the same way).
            Appear(showReplies, enter = Motion.ExpandIn, exit = Motion.CollapseOut) {
                Column(Modifier.padding(start = 42.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    thread.replies.forEach { CommentRow(it, 24, onOpenChannel) }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: Comment, avatar: Int, onOpenChannel: (String) -> Unit) {
    var showAll by remember(comment.id) { mutableStateOf(false) }
    val long = comment.text.length > 300 || comment.text.count { it == '\n' } >= 5
    Row {
        // Their picture and name go to their channel, as on YouTube.
        val toChannel = comment.authorId?.let { id ->
            Modifier.clickable(onClickLabel = tr("Go to channel")) {
                ChannelHints.remember(id, comment.author, comment.authorThumbnail)
                onOpenChannel(id)
            }
        } ?: Modifier
        ChannelAvatar(comment.authorThumbnail, avatar.dp, Modifier.clip(CircleShape).then(toChannel), name = comment.author.removePrefix("@"))
        Spacer(Modifier.width(10.dp))
        // Read more / Show less grows and shrinks the comment smoothly.
        Column(Modifier.weight(1f).animateContentSize(tween(Motion.MEDIUM, easing = Motion.Standard))) {
            if (comment.isPinned) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.PushPin, contentDescription = null, tint = Stow.colors.secondaryText, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("Pinned"), style = StowType.caption, color = Stow.colors.secondaryText)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val name = toChannel.then(if (comment.byUploader) Modifier.clip12().background(Stow.colors.chip).padding(horizontal = 6.dp) else Modifier)
                Text(plain(comment.author), style = StowType.caption, fontWeight = FontWeight.SemiBold, color = Stow.colors.text, modifier = name)
                comment.postedAt?.let {
                    Text("  ·  " + Format.ago(java.util.Date(it * 1000)), style = StowType.caption, color = Stow.colors.secondaryText)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(plain(comment.text), style = StowType.subheadline, color = Stow.colors.text,
                 maxLines = if (long && !showAll) 5 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
            if (long) {
                Text(if (showAll) tr("Show less") else tr("Read more"), style = StowType.footnote, fontWeight = FontWeight.SemiBold,
                     color = Stow.colors.secondaryText, modifier = Modifier.clickable { showAll = !showAll }.padding(vertical = 3.dp))
            }
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ThumbUp, contentDescription = tr("Likes"), tint = Stow.colors.secondaryText, modifier = Modifier.size(14.dp))
                if (comment.likes > 0) {
                    Spacer(Modifier.width(5.dp))
                    Text(Format.shortCount(comment.likes), style = StowType.caption, color = Stow.colors.secondaryText)
                }
                if (comment.isHearted) {
                    Spacer(Modifier.width(12.dp))
                    Icon(Icons.Rounded.Favorite, contentDescription = tr("Hearted by the channel"), tint = Color(0xFFFF3B30), modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

private fun Modifier.clip12() = clip(RoundedCornerShape(12.dp))

/** How long the comments wait for the video to start before loading anyway. */
private const val COMMENTS_WAIT_MS = 5_000L
