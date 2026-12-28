package dev.stow.music.lyrics

import dev.stow.android.i18n.tr
import dev.stow.android.standalone.WebResponse
import dev.stow.music.BuildConfig
import dev.stow.music.library.Song
import dev.stow.music.youtube.Artists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Lyrics from LRCLIB, a free collection anyone can add to. It's asked only when someone opens a
 * song's lyrics or karaoke, with the title and artist and nothing else; what it has is kept on the phone.
 */
class LyricsFinder(private val folder: File, private val clock: () -> Long = System::currentTimeMillis, private val get: suspend (String) -> WebResponse = ::ask) {
    /** Null when there are none. `ask`: look them up when they aren't kept, else that's [NotKept]. */
    suspend fun find(song: Song, durationMs: Long = song.durationMs, ask: Boolean = true): Lyrics? = withContext(Dispatchers.IO) {
        val kept = runCatching { JSONObject(file(song).readText()) }.getOrNull()
        if (kept != null && kept.has("lines")) runCatching { Lyrics.decode(kept) }.getOrNull()?.let { return@withContext it }
        // Someone may have added them since.
        if (kept != null && clock() - kept.optLong("noneAt") in 0 until AGAIN_MS) return@withContext null
        if (!ask) throw NotKept()
        look(song, durationMs).also { write(song, it?.encode() ?: JSONObject().put("noneAt", clock())) }
    }

    suspend fun shift(song: Song, lyrics: Lyrics, ms: Long): Lyrics = withContext(Dispatchers.IO) { lyrics.copy(shiftMs = ms).also { write(song, it.encode()) } }

    private fun file(song: Song) = File(folder, "${song.id}.json")
    private fun write(song: Song, o: JSONObject) { runCatching { folder.mkdirs(); file(song).writeText(o.toString()) } }

    private suspend fun look(song: Song, durationMs: Long): Lyrics? {
        var found: Lyrics? = null
        for ((i, query) in queries(song).withIndex()) {
            if (i > 0) delay(300)
            val (title, artist) = query
            val answer = get("https://lrclib.net/api/search?track_name=${encode(title)}&artist_name=${encode(artist)}")
            if (answer.status == 429 || answer.status == 503) throw IOException(tr("The lyrics service is busy. Try again in a minute."))
            if (answer.status != 200) throw IOException(tr("The lyrics service answered %s", answer.status))
            val best = choose(JSONArray(answer.body), song, durationMs)
            if (best?.fits == true) return best
            // Times that don't fit are still worth more than none.
            if (found == null || (best?.timed == true && !found.timed)) found = best ?: found
        }
        return found
    }

    class NotKept : Exception()

    companion object {
        private const val AGAIN_MS = 3 * 86_400_000L
        /** Recordings this close in length are the same one. */
        private const val SAME_MS = 3_000L
        private val BRACKETS = Regex("""\s*[(\[（]([^)\]）]*)[)\]）]\s*""")

        /** The ways to ask for a song, best first: "밤편지(Through the Night)" by "IU(아이유)" is known by either name. */
        fun queries(song: Song): List<Pair<String, String>> {
            fun bare(text: String) = text.replace(BRACKETS, " ").trim().ifEmpty { text }
            fun inside(text: String) = BRACKETS.find(text)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
            // "A, B & C", "A feat. B": the first is enough.
            val artist = bare(song.artist).split(Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?|\bx\b|×)\s*""", RegexOption.IGNORE_CASE)).firstOrNull { it.isNotBlank() }?.trim() ?: song.artist
            val title = bare(song.title)
            return listOfNotNull(
                title to artist,
                inside(song.title)?.let { it to (inside(song.artist) ?: artist) },
                inside(song.artist)?.let { title to it },
                // "Santan Dave" is only "Dave" there.
                artist.split(' ').last().takeIf { it != artist && it.length > 2 }?.let { title to it },
            ).filter { it.first.isNotBlank() && it.second.isNotBlank() }.distinct()
        }

        /** The one for this recording, by its length; else any with this title by this artist. */
        fun choose(answer: JSONArray, song: Song, durationMs: Long): Lyrics? {
            val same = (0 until answer.length()).mapNotNull(answer::optJSONObject)
                .filter { Artists.credits(it.optString("artistName"), song.artist) && Artists.credits(it.optString("trackName"), song.title) }
                .sortedBy { abs(it.optDouble("duration", 0.0) * 1000 - durationMs) }
            fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).ifBlank { null }
            val timed = same.firstNotNullOfOrNull { o -> o.text("syncedLyrics")?.let(Lyrics::timed)?.takeIf { it.isNotEmpty() }?.let { o to it } }
            if (timed != null) return Lyrics(timed.second, fits = durationMs > 0 && abs(timed.first.optDouble("duration", 0.0) * 1000 - durationMs) <= SAME_MS)
            return same.firstNotNullOfOrNull { it.text("plainLyrics") }?.let { Lyrics(Lyrics.plain(it)) }
        }

        private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")

        private fun ask(url: String): WebResponse {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", "Stow Music/${BuildConfig.VERSION_NAME} (https://github.com/kimdobinn/stow-music)")
                val status = connection.responseCode
                val text = (if (status >= 400) connection.errorStream else connection.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                return WebResponse(status, text, url)
            } finally {
                connection.disconnect()
            }
        }
    }
}
