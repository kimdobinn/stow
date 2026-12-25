package dev.stow.android.data

import dev.stow.android.i18n.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A video you played, and when (epoch milliseconds). */
data class HistoryEntry(val video: Video, val watchedAt: Long)

/**
 * Your watch history, as on YouTube's You page: every video you play, newest first. Playing one
 * again moves it to the top. Only the [LIMIT] most recent are kept. The videos are kept whole, so
 * the history lists them after a relaunch even when nothing else does.
 */
class WatchHistory(private val file: File) {
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    fun record(video: Video, at: Long = System.currentTimeMillis()) {
        _entries.value = listOf(HistoryEntry(video, at)) + _entries.value.filter { it.video.id != video.id }.take(LIMIT - 1)
        write()
    }

    fun remove(id: String) {
        if (_entries.value.none { it.video.id == id }) return
        _entries.value = _entries.value.filter { it.video.id != id }
        write()
    }

    fun clear() {
        _entries.value = emptyList()
        write()
    }

    @Synchronized
    private fun write() {
        val json = JSONArray()
        for (entry in _entries.value) json.put(JSONObject().put("video", VideoJson.encode(entry.video)).put("at", entry.watchedAt))
        runCatching {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(json.toString())
            temp.renameTo(file)
        }
    }

    private fun load(): List<HistoryEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val json = JSONArray(file.readText())
            (0 until json.length()).mapNotNull { i ->
                val o = json.optJSONObject(i) ?: return@mapNotNull null
                val video = o.optJSONObject("video")?.let(VideoJson::decode) ?: return@mapNotNull null
                HistoryEntry(video, o.optLong("at"))
            }.distinctBy { it.video.id }.take(LIMIT)
        }.getOrDefault(emptyList())
    }

    companion object {
        const val LIMIT = 500

        /** Section names for the history: Today, Yesterday, the weekday this week, then the date. */
        fun dayLabel(watchedAt: Long, today: java.time.LocalDate = java.time.LocalDate.now(),
                     zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
            val day = java.time.Instant.ofEpochMilli(watchedAt).atZone(zone).toLocalDate()
            val daysAgo = java.time.temporal.ChronoUnit.DAYS.between(day, today)
            return when {
                daysAgo <= 0L -> tr("Today")
                daysAgo == 1L -> tr("Yesterday")
                daysAgo < 7 -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, dev.stow.android.i18n.Strings.locale)
                day.year == today.year -> day.format(java.time.format.DateTimeFormatter.ofPattern(tr("d MMMM"), dev.stow.android.i18n.Strings.locale))
                else -> day.format(java.time.format.DateTimeFormatter.ofPattern(tr("d MMMM yyyy"), dev.stow.android.i18n.Strings.locale))
            }
        }
    }
}
