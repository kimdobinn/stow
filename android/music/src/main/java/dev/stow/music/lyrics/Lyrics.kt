package dev.stow.music.lyrics

import org.json.JSONArray
import org.json.JSONObject

/** One line, and when it's sung (null when the lyrics have no times). */
data class LyricLine(val ms: Long?, val text: String)

/** A song's words. `fits`: made for a recording as long as this one, so the times are right for it. */
data class Lyrics(val lines: List<LyricLine>, val fits: Boolean = false, /** How far the listener moved the times; null: they didn't. */ val shiftMs: Long? = null) {
    val timed: Boolean get() = lines.isNotEmpty() && lines.all { it.ms != null }
    /** The lines go along with the song: their times fit, or the listener said so. */
    val follows: Boolean get() = timed && (fits || shiftMs != null)

    /** The line being sung at `positionMs`; -1 before the first. */
    fun at(positionMs: Long): Int = lines.indexOfLast { (it.ms ?: return -1) <= positionMs + (shiftMs ?: 0) }

    /** Where in the song a line is. */
    fun position(line: Int): Long? = lines[line].ms?.let { (it - (shiftMs ?: 0)).coerceAtLeast(0) }

    fun encode(): JSONObject = JSONObject().put("fits", fits).put("shift", shiftMs)
        .put("lines", JSONArray().also { a -> lines.forEach { a.put(JSONObject().put("ms", it.ms).put("text", it.text)) } })

    companion object {
        private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        private val WORD_TIME = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

        fun decode(o: JSONObject): Lyrics {
            val lines = o.getJSONArray("lines")
            return Lyrics((0 until lines.length()).map { lines.getJSONObject(it) }.map { LyricLine(if (it.has("ms")) it.getLong("ms") else null, it.optString("text")) },
                          o.optBoolean("fits"), if (o.has("shift")) o.getLong("shift") else null)
        }

        /** The LRC format: "[01:23.45] a line". A line sung more than once can have several times. */
        fun timed(lrc: String): List<LyricLine> = lrc.lines().flatMap { line ->
            val times = generateSequence(TIME.matchAt(line.trimStart(), 0)) { last -> TIME.matchAt(line.trimStart(), last.range.last + 1) }.toList()
            val text = if (times.isEmpty()) "" else line.trimStart().substring(times.last().range.last + 1).replace(WORD_TIME, "").trim()
            times.map { time ->
                val (minutes, seconds, part) = time.destructured
                LyricLine(minutes.toLong() * 60_000 + seconds.toLong() * 1000 + part.padEnd(3, '0').toLong(), text)
            }
        }.sortedBy { it.ms }.let { lines -> lines.filterIndexed { i, line -> line.text.isNotEmpty() || (i > 0 && lines[i - 1].text.isNotEmpty()) } }

        fun plain(text: String): List<LyricLine> = text.trim().lines().map { LyricLine(null, it.trim()) }
    }
}
