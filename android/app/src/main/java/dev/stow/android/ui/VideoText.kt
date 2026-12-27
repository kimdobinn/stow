package dev.stow.android.ui

import dev.stow.android.data.VideoItem
import dev.stow.android.i18n.tr

/** "Channel · 3 days ago" (· "Members only"). */
fun Format.meta(item: VideoItem, withDuration: Boolean = false): String =
    listOf(item.video.channelTitle, whenText(item),
           if (withDuration && item.durationMs > 0) duration(item.durationMs) else "",
           if (item.video.isMembersOnly) tr("Members only") else "")
        .filter { it.isNotEmpty() }.joinToString(" · ")

/** "3 days ago", or "Streamed 3 days ago" for a past live stream. */
fun Format.whenText(item: VideoItem): String {
    val ago = ago(item.video.publishedAt)
    return if (item.video.isPastStream && ago.isNotEmpty()) tr("Streamed %s", ago.replaceFirstChar { it.lowercase() }) else ago
}
