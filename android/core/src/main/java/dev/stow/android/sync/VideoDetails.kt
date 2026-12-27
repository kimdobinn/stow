package dev.stow.android.sync

import dev.stow.android.i18n.tr
import org.json.JSONArray
import org.json.JSONObject

/** One of a video's chapters, as its uploader marked it (yt-dlp's `chapters`). */
data class Chapter(val startMs: Long, val endMs: Long, val title: String)

object Chapters {
    /** The chapter playing at `positionMs` (the last one started by then), or null when there are none. */
    fun indexAt(chapters: List<Chapter>, positionMs: Long): Int? {
        if (chapters.isEmpty()) return null
        val index = chapters.indexOfLast { it.startMs <= positionMs }
        return if (index >= 0) index else 0
    }

    fun at(chapters: List<Chapter>, positionMs: Long): Chapter? = indexAt(chapters, positionMs)?.let(chapters::get)

    /**
     * Where each chapter sits on the seek bar, as fractions of the video (start to end, in order),
     * so the bar can leave a small gap between them like YouTube's. One whole bar without chapters.
     */
    fun segments(chapters: List<Chapter>, durationMs: Long): List<Pair<Float, Float>> {
        if (chapters.size < 2 || durationMs <= 0) return listOf(0f to 1f)
        val starts = chapters.map { (it.startMs.toFloat() / durationMs).coerceIn(0f, 1f) }
        return starts.mapIndexed { i, start ->
            (if (i == 0) 0f else start) to (starts.getOrNull(i + 1) ?: 1f)
        }.filter { (start, end) -> end > start }
    }

    /** yt-dlp's chapters, in order; chapters without an end run to the next one (or the end of the video). */
    fun parse(array: JSONArray?, durationMs: Long): List<Chapter> {
        array ?: return emptyList()
        val raw = (0 until array.length()).mapNotNull { array.optJSONObject(it) }.mapNotNull { o ->
            if (!o.has("start_time") || o.isNull("start_time")) return@mapNotNull null
            val start = (o.optDouble("start_time") * 1000).toLong().coerceAtLeast(0)
            val end = if (o.has("end_time") && !o.isNull("end_time")) (o.optDouble("end_time") * 1000).toLong() else -1L
            Chapter(start, end, o.optString("title").takeIf { it.isNotEmpty() && it != "null" }.orEmpty())
        }.sortedBy { it.startMs }
        return raw.mapIndexed { i, chapter ->
            val next = raw.getOrNull(i + 1)?.startMs ?: durationMs.takeIf { it > 0 } ?: chapter.endMs
            chapter.copy(endMs = if (chapter.endMs > chapter.startMs) chapter.endMs else next,
                         title = chapter.title.ifEmpty { tr("Chapter %s", i + 1) })
        }
    }
}

/**
 * YouTube's seek-bar previews: sprite sheets of `rows` × `columns` small frames, one every
 * `intervalMs`, listed by yt-dlp as the "storyboard" formats (the Mac's Storyboard, in Kotlin).
 */
data class Storyboard(
    val frameWidth: Int,
    val frameHeight: Int,
    val rows: Int,
    val columns: Int,
    val intervalMs: Double,
    val durationMs: Long,
    /** The sheets' links, in order; each holds `rows * columns` frames. */
    val sheets: List<String>,
) {
    /** One frame: which sheet, and where in it (in the sheet's pixels, from the top left). */
    data class Frame(val sheet: Int, val x: Int, val y: Int)

    val framesPerSheet: Int get() = rows * columns

    /** The frame shown at `timeMs`: before the start, the first; past the last sheet, its last frame. */
    fun frame(timeMs: Long): Frame? {
        if (sheets.isEmpty() || framesPerSheet <= 0 || intervalMs <= 0) return null
        val total = minOf(sheets.size * framesPerSheet, maxOf(kotlin.math.ceil(durationMs / intervalMs).toInt(), 1))
        val index = (timeMs.coerceAtLeast(0) / intervalMs).toInt().coerceIn(0, total - 1)
        val cell = index % framesPerSheet
        return Frame(index / framesPerSheet, (cell % columns) * frameWidth, (cell / columns) * frameHeight)
    }

    fun toJson(): JSONObject = JSONObject().put("w", frameWidth).put("h", frameHeight).put("rows", rows).put("columns", columns)
        .put("interval", intervalMs).put("duration", durationMs).put("sheets", JSONArray(sheets))

    companion object {
        /** The sharpest storyboard in yt-dlp's video JSON, or null when it lists none. */
        fun parse(json: JSONObject): Storyboard? {
            val duration = json.optDouble("duration", 0.0).takeIf { !it.isNaN() && it > 0 } ?: return null
            val formats = json.optJSONArray("formats") ?: return null
            return (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }.mapNotNull { f ->
                if (f.optString("format_note") != "storyboard") return@mapNotNull null
                val width = f.optInt("width"); val height = f.optInt("height")
                val rows = f.optInt("rows"); val columns = f.optInt("columns")
                val fps = f.optDouble("fps", 0.0)
                val fragments = f.optJSONArray("fragments") ?: return@mapNotNull null
                val sheets = (0 until fragments.length()).mapNotNull { fragments.optJSONObject(it)?.optString("url")?.takeIf { u -> u.startsWith("http") } }
                if (width <= 0 || height <= 0 || rows <= 0 || columns <= 0 || fps.isNaN() || fps <= 0 ||
                    sheets.isEmpty() || sheets.size != fragments.length()) return@mapNotNull null
                Storyboard(width, height, rows, columns, 1000.0 / fps, (duration * 1000).toLong(), sheets)
            }.maxByOrNull { it.frameWidth }
        }

        fun fromJson(o: JSONObject?): Storyboard? = o?.let {
            val sheets = it.optJSONArray("sheets") ?: return null
            Storyboard(it.optInt("w"), it.optInt("h"), it.optInt("rows"), it.optInt("columns"), it.optDouble("interval"),
                       it.optLong("duration"), (0 until sheets.length()).map(sheets::getString)).takeIf { b -> b.frame(0) != null }
        }
    }
}

/**
 * What the watch page shows about a video besides playing it: the description, views, likes,
 * when it went up, its chapters and its seek-bar previews. From the stream lookup (which already
 * has it all) or one lookup of its own for downloads.
 */
data class VideoDetails(
    val id: String,
    val description: String,
    val viewCount: Long?,
    val likeCount: Long?,
    /** When it went up, in epoch milliseconds (yt-dlp's timestamp, else its upload day). */
    val uploadedAt: Long?,
    val durationMs: Long,
    val chapters: List<Chapter>,
    val storyboard: Storyboard?,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("description", description)
        viewCount?.let { put("views", it) }
        likeCount?.let { put("likes", it) }
        uploadedAt?.let { put("uploadedAt", it) }
        put("duration", durationMs)
        put("chapters", JSONArray(chapters.map { JSONObject().put("s", it.startMs).put("e", it.endMs).put("t", it.title) }))
        storyboard?.let { put("storyboard", it.toJson()) }
    }

    companion object {
        /** Reads yt-dlp's `-j`/`-J` answer for one video; null when it isn't one. */
        fun parse(json: JSONObject): VideoDetails? {
            val id = json.optString("id").takeIf { it.isNotEmpty() } ?: return null
            fun long(key: String) = if (json.has(key) && !json.isNull(key)) json.optDouble(key).takeIf { !it.isNaN() }?.toLong() else null
            val durationMs = (json.optDouble("duration", 0.0).takeIf { !it.isNaN() } ?: 0.0).times(1000).toLong()
            return VideoDetails(
                id = id,
                description = json.optString("description").takeIf { json.has("description") && !json.isNull("description") }.orEmpty().trim(),
                viewCount = long("view_count"),
                likeCount = long("like_count"),
                uploadedAt = (long("timestamp") ?: long("release_timestamp"))?.times(1000) ?: uploadDay(json.optString("upload_date")),
                durationMs = durationMs,
                chapters = Chapters.parse(json.optJSONArray("chapters"), durationMs),
                storyboard = Storyboard.parse(json),
            )
        }

        /** yt-dlp's "20240315", as noon that day in UTC (so "3 years ago" never lands a day off). */
        fun uploadDay(text: String?): Long? {
            val match = Regex("^(\\d{4})(\\d{2})(\\d{2})$").find(text.orEmpty()) ?: return null
            val (y, m, d) = match.destructured
            return runCatching {
                java.time.LocalDate.of(y.toInt(), m.toInt(), d.toInt()).atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
            }.getOrNull()
        }

        /** What [toJson] wrote (the copy kept on the phone). */
        fun fromJson(o: JSONObject): VideoDetails? {
            val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return null
            val chapters = o.optJSONArray("chapters")
            return VideoDetails(
                id = id,
                description = o.optString("description"),
                viewCount = if (o.has("views")) o.optLong("views") else null,
                likeCount = if (o.has("likes")) o.optLong("likes") else null,
                uploadedAt = if (o.has("uploadedAt")) o.optLong("uploadedAt") else null,
                durationMs = o.optLong("duration"),
                chapters = chapters?.let { a ->
                    (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Chapter(it.optLong("s"), it.optLong("e"), it.optString("t")) }
                }.orEmpty(),
                storyboard = Storyboard.fromJson(o.optJSONObject("storyboard")),
            )
        }
    }
}
