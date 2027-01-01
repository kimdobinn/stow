package dev.stow.android.ui

import dev.stow.android.i18n.tr
import dev.stow.android.data.Video
import dev.stow.android.sync.VideoDetails
import java.util.Date

/** The watch page's words about a video: its counts and when it went up, as YouTube puts them. */
object WatchText {
    /** "No views", "1 view", "950 views", "1.2M views". */
    fun views(n: Long): String = when (n) {
        0L -> tr("No views")
        1L -> tr("1 view")
        else -> tr("%s views", Format.shortCount(n))
    }

    /** "1 like", "45K likes". */
    fun likes(n: Long): String = if (n == 1L) tr("1 like") else tr("%s likes", Format.shortCount(n))

    /** 1234567 → "1,234,567" (the opened description's exact counts). */
    fun exact(n: Long): String = "%,d".format(java.util.Locale.US, n)

    /** "3 years ago", or "Streamed 3 years ago" for a past live stream. */
    fun ago(video: Video, details: VideoDetails?, now: Long = System.currentTimeMillis()): String {
        val ago = Format.ago(details?.uploadedAt?.let(::Date) ?: video.publishedAt, now)
        return if (video.isPastStream && ago.isNotEmpty()) tr("Streamed %s", ago.replaceFirstChar { it.lowercase() }) else ago
    }

    /** Under the title: "1.2M views · 45K likes · 3 years ago" (only what's known). */
    fun meta(video: Video, details: VideoDetails?, now: Long = System.currentTimeMillis()): String =
        listOfNotNull((details?.viewCount ?: video.viewCount)?.let(::views), details?.likeCount?.takeIf { it > 0 }?.let(::likes),
                      ago(video, details, now).takeIf { it.isNotEmpty() },
                      tr("Members only").takeIf { video.isMembersOnly })
            .joinToString(" · ")

    /** The day it went up, as the opened description says it: "Mar 15, 2024". */
    fun day(epochMs: Long): String =
        java.text.SimpleDateFormat(tr("MMM d, yyyy"), dev.stow.android.i18n.Strings.locale).format(Date(epochMs))
}

/** A description's text, cut into what's plain, what's a link, and what's a time in the video. */
object DescriptionText {
    sealed interface Part {
        val text: String
        data class Plain(override val text: String) : Part
        data class Link(override val text: String, val url: String) : Part
        /** "1:23" in the description: tapping it plays from there. */
        data class Time(override val text: String, val ms: Long) : Part
    }

    private val link = Regex("""(?:https?://|www\.)[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val time = Regex("""(?<![\w:.])(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?![\w:])""")

    /** Splits `text`; times past `durationMs` (when known) stay plain, as they can't be a place in this video. */
    fun parts(text: String, durationMs: Long = 0): List<Part> {
        val parts = ArrayList<Part>()
        var at = 0
        for (match in link.findAll(text)) {
            val url = trimLink(match.value)
            if (match.range.first > at) parts += times(text.substring(at, match.range.first), durationMs)
            parts += Part.Link(url, if (url.startsWith("www.", ignoreCase = true)) "https://$url" else url)
            at = match.range.first + url.length
        }
        if (at < text.length) parts += times(text.substring(at), durationMs)
        // Neighbouring plain runs (around a time left plain) are joined.
        return parts.fold(ArrayList()) { out, part ->
            val last = out.lastOrNull()
            if (part is Part.Plain && last is Part.Plain) out[out.lastIndex] = Part.Plain(last.text + part.text) else out += part
            out
        }
    }

    /** A time like "1:23" or "1:02:03" in milliseconds; null when it isn't one. */
    fun timeMs(text: String): Long? {
        val match = time.matchEntire(text) ?: return null
        val (h, m, s) = match.destructured
        val hours = h.toLongOrNull() ?: 0
        val minutes = m.toLong()
        val seconds = s.toLong()
        if (seconds >= 60 || (h.isNotEmpty() && minutes >= 60)) return null
        return ((hours * 60 + minutes) * 60 + seconds) * 1000
    }

    private fun times(text: String, durationMs: Long): List<Part> {
        val parts = ArrayList<Part>()
        var at = 0
        for (match in time.findAll(text)) {
            val ms = timeMs(match.value) ?: continue
            if (durationMs > 0 && ms > durationMs) continue
            if (match.range.first > at) parts += Part.Plain(text.substring(at, match.range.first))
            parts += Part.Time(match.value, ms)
            at = match.range.last + 1
        }
        if (at < text.length) parts += Part.Plain(text.substring(at))
        return parts
    }

    /** A link ends before the punctuation after it ("see example.com." or "(https://x.y)"). */
    private fun trimLink(url: String): String {
        var end = url.length
        while (end > 0) {
            val c = url[end - 1]
            val unmatchedClose = c == ')' && url.substring(0, end).count { it == '(' } < url.substring(0, end).count { it == ')' }
            if (c in ".,;:!?'\"" || unmatchedClose) end-- else break
        }
        return url.substring(0, end)
    }
}

/** A video's link to share. */
object ShareLink {
    /** The YouTube link; from `atMs` (whole seconds, "&t=83s") when it's past the first second. */
    fun url(videoId: String, atMs: Long? = null): String {
        val base = "https://www.youtube.com/watch?v=$videoId"
        val seconds = (atMs ?: 0) / 1000
        return if (seconds > 0) "$base&t=${seconds}s" else base
    }
}
