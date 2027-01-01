package dev.stow.android.ui

import dev.stow.android.data.VideoItem
import dev.stow.android.i18n.tr

/** "Channel · 1.2M views · 3 days ago" (· "Members only"), as on YouTube; only what's known. */
fun Format.meta(item: VideoItem, withDuration: Boolean = false): String =
    (listOf(item.video.channelTitle) + metaParts(item, withDuration)).filter { it.isNotEmpty() }.joinToString(" · ")

/** Without the channel (on a channel's own page): "1.2M views · 3 days ago". */
fun Format.metaWithoutChannel(item: VideoItem, withDuration: Boolean = false): String =
    metaParts(item, withDuration).filter { it.isNotEmpty() }.joinToString(" · ")

private fun metaParts(item: VideoItem, withDuration: Boolean): List<String> =
    listOf(item.video.viewCount?.let(WatchText::views).orEmpty(), Format.whenText(item),
           if (withDuration && item.durationMs > 0) Format.duration(item.durationMs) else "",
           if (item.video.isMembersOnly) tr("Members only") else "")

/** "3 days ago", or "Streamed 3 days ago" for a past live stream. */
fun Format.whenText(item: VideoItem): String {
    val ago = ago(item.video.publishedAt)
    return if (item.video.isPastStream && ago.isNotEmpty()) tr("Streamed %s", ago.replaceFirstChar { it.lowercase() }) else ago
}
