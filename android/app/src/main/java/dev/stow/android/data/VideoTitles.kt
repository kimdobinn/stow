package dev.stow.android.data

import android.util.Log
import dev.stow.android.standalone.SlowDown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Which of a video's titles shows: channels can give one in several languages. */
enum class TitleLanguage(val label: String, val detail: String, val hl: String) {
    /** Asked for in Zulu: hardly any video has a title in it, and YouTube then gives the one the channel wrote. */
    ORIGINAL("Original titles", "As the channel wrote them", "zu"),
    ENGLISH("English titles", "The channel's English titles, when it has them", "en");

    companion object {
        /** The one picked, or by the app's language: in Korean, a Korean video's English title is only in the way. */
        fun of(picked: String?, korean: Boolean): TitleLanguage =
            entries.firstOrNull { it.name == picked } ?: if (korean) ORIGINAL else ENGLISH
    }
}

/**
 * Videos' titles in the language picked. The lists bring either one: YouTube's pages and yt-dlp
 * (both read in English) the English title, the channels' RSS feeds the original. So each video is
 * asked about once per language ([ask], up to [BATCH] at a time), and the answer kept.
 */
class VideoTitles(
    private val file: File,
    private val ask: suspend (ids: List<String>, hl: String) -> Map<String, String?>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** A video's title in one language (null: YouTube has the video no more), and the last titles its lists had. */
    data class Known(val title: String?, val listed: List<String>, val at: Long)

    data class Wanted(val videos: List<Video>, val language: TitleLanguage)

    private val _known = MutableStateFlow(load())
    val known: StateFlow<Map<TitleLanguage, Map<String, Known>>> = _known.asStateFlow()

    /** Looks up what the latest of `wanted` needs, a batch at a time, for as long as it's collected. */
    suspend fun keepUp(wanted: Flow<Wanted>) = coroutineScope {
        val latest = wanted.stateIn(this)
        var failures = 0
        while (true) {
            val now = latest.value
            val batch = now.videos.filter { needs(it, _known.value[now.language]?.get(it.id), now.language, clock()) }.take(BATCH)
            if (batch.isEmpty()) {
                latest.first { it !== now }
                continue
            }
            val wait = try {
                val answer = ask(batch.map { it.id }, now.language.hl)
                remember(batch, answer, now.language)
                failures = 0
                BETWEEN_MS
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("StowTitles", "Couldn't look up titles: ${e.message}")
                afterFailure(refused = e is SlowDown, ++failures)
            }
            delay(wait)
        }
    }

    private fun remember(asked: List<Video>, answer: Map<String, String?>, language: TitleLanguage) {
        val now = clock()
        val before = _known.value[language].orEmpty()
        val entries = LinkedHashMap(before)
        for (video in asked) {
            val old = entries.remove(video.id)
            entries[video.id] = Known(answer[video.id] ?: old?.title, (old?.listed.orEmpty() + video.title).distinct().takeLast(LISTED), now)
        }
        // In the order they were asked: the oldest go first.
        while (entries.size > LIMIT) entries.remove(entries.keys.first())
        _known.value = _known.value + (language to entries)
        write()
    }

    private fun write() {
        val json = JSONObject()
        for ((language, entries) in _known.value) {
            val list = JSONArray()
            for ((id, k) in entries) list.put(JSONObject().put("id", id).put("title", k.title ?: JSONObject.NULL).put("listed", JSONArray(k.listed)).put("at", k.at))
            json.put(language.name, list)
        }
        runCatching {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(json.toString())
            temp.renameTo(file)
        }
    }

    private fun load(): Map<TitleLanguage, Map<String, Known>> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val json = JSONObject(file.readText())
            TitleLanguage.entries.associateWith { language ->
                val list = json.optJSONArray(language.name) ?: JSONArray()
                (0 until list.length()).associate { i ->
                    val o = list.getJSONObject(i)
                    val listed = o.getJSONArray("listed")
                    o.getString("id") to Known(if (o.isNull("title")) null else o.getString("title"), (0 until listed.length()).map(listed::getString), o.getLong("at"))
                }
            }
        }.getOrDefault(emptyMap())
    }

    companion object {
        const val BATCH = 50
        const val BETWEEN_MS = 1_500L
        private const val REFUSED_MS = 15 * 60_000L
        private const val LIMIT = 3_000
        private const val LISTED = 3
        /** A title that changed since (the channel renamed the video) is asked about again, but not at every read. */
        const val RENAMED_AFTER_MS = 60 * 60_000L
        const val GONE_AGAIN_MS = 7 * 24 * 60 * 60_000L

        /** No connection (often just at launch) is tried again soon, then less and less; YouTube saying no waits. */
        fun afterFailure(refused: Boolean, failures: Int): Long =
            if (refused) REFUSED_MS else (10_000L shl (failures - 1).coerceIn(0, 7)).coerceAtMost(REFUSED_MS)

        /** Already in the language: nothing in it that English doesn't write. */
        private fun settled(title: String, language: TitleLanguage) =
            language == TitleLanguage.ENGLISH && title.none { it.isLetter() && it.code > 127 }

        fun shown(video: Video, known: Map<TitleLanguage, Map<String, Known>>, language: TitleLanguage): String =
            if (settled(video.title, language)) video.title else known[language]?.get(video.id)?.title ?: video.title

        fun needs(video: Video, known: Known?, language: TitleLanguage, now: Long): Boolean = when {
            // Not to be had without the account; and the download that isn't known yet isn't a title.
            video.isMembersOnly || video.id.length != 11 || DownloadBackfill.isPlaceholder(video) || settled(video.title, language) -> false
            known == null -> true
            known.title == null -> now - known.at > GONE_AGAIN_MS
            video.title == known.title || video.title in known.listed -> false
            else -> now - known.at > RENAMED_AFTER_MS
        }
    }
}
