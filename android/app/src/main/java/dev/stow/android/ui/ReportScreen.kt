package dev.stow.android.ui

import dev.stow.android.i18n.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.stow.android.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stow.android.data.Channel
import dev.stow.android.data.VideoItem
import dev.stow.android.data.WatchStats
import java.time.format.TextStyle
import java.util.Locale

/** This week's watching: total, per day and per channel. */
@Composable
fun ReportScreen(
    thisWeek: List<WatchStats.Day>, lastWeek: List<WatchStats.Day>, channels: List<Channel>,
    onBack: () -> Unit,
) {
    val total = thisWeek.sumOf { it.seconds }
    val previous = lastWeek.sumOf { it.seconds }
    val titles = channels.associate { it.id to it.title }
    val byChannel = thisWeek.flatMap { it.secondsByChannel.entries }.groupBy({ it.key }, { it.value })
        .mapValues { it.value.sum() }.entries.sortedByDescending { it.value }
    val finished = thisWeek.flatMap { it.finishedByChannel.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
    val most = (thisWeek.maxOfOrNull { it.seconds } ?: 0).coerceAtLeast(60)
    val channelMax = byChannel.firstOrNull()?.value?.coerceAtLeast(60) ?: 60
    // The bars grow up (and across) once when the page opens, read in the layer so it only redraws.
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, tween(450, easing = Motion.EmphasizedDecelerate)) }

    Column(Modifier.fillMaxSize()) {
        BackTopBar(tr("Your week"), onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = tabBarPadding()) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Text(Format.minutes(total), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Stow.colors.text)
                    val change = when {
                        previous == 0L -> tr("in the last 7 days")
                        total <= previous -> tr("%s less than the week before", Format.minutes(previous - total))
                        else -> tr("%s more than the week before", Format.minutes(total - previous))
                    }
                    Text(change, fontSize = 14.sp, color = Stow.colors.secondaryText)
                }
                // One bar per day; today is the last.
                Row(Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom) {
                    thisWeek.forEachIndexed { i, day ->
                        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                            // The bar and its minutes get what the day's name leaves (with large text, a
                            // bar sized from the whole height pushed the name down out of line).
                            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                                   verticalArrangement = Arrangement.Bottom) {
                                Text(if (day.seconds >= 60) "${day.seconds / 60}" else "", fontSize = 11.sp, color = Stow.colors.secondaryText)
                                val fraction = (day.seconds.toFloat() / most).coerceIn(0.02f, 1f)
                                Box(Modifier.fillMaxWidth().fillMaxHeight(fraction)
                                        .graphicsLayer { scaleY = grow.value; transformOrigin = TransformOrigin(0.5f, 1f) }.clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                        .background(if (i == thisWeek.lastIndex) Stow.colors.accent else Stow.colors.secondaryText.copy(alpha = 0.45f)))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(day.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), fontSize = 11.sp, color = Stow.colors.secondaryText)
                        }
                    }
                }
                Text(tr("Minutes per day"), fontSize = 11.sp, color = Stow.colors.secondaryText, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                SectionHeader(tr("By channel"))
                if (byChannel.isEmpty()) EmptyState(tr("Nothing watched this week yet."))
            }
            items(byChannel, key = { it.key }) { (channelId, seconds) ->
                Column(itemMotion().fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChannelAvatar(LocalChannelAvatars.current[channelId], 28.dp, name = titles[channelId].orEmpty())
                        Spacer(Modifier.width(10.dp))
                        Text(titles[channelId] ?: tr("Other"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Stow.colors.text, modifier = Modifier.weight(1f))
                        Text(listOfNotNull(Format.minutes(seconds), finished[channelId]?.let { Format.count(it, "video") }).joinToString(" · "),
                             fontSize = 13.sp, color = Stow.colors.secondaryText)
                    }
                    Box(Modifier.padding(start = 38.dp, top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Stow.colors.chip)) {
                        Box(Modifier.fillMaxWidth((seconds.toFloat() / channelMax).coerceIn(0.02f, 1f)).height(4.dp)
                                .graphicsLayer { scaleX = grow.value; transformOrigin = TransformOrigin(0f, 0.5f) }.background(Stow.colors.accent))
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
