package dev.stow.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File

/** Where you left off in a video, and how long it is (0 when not known yet). */
data class SavedPosition(val positionMs: Long, val durationMs: Long, val updatedAt: Long = System.currentTimeMillis()) {
    /** Where to start: where you left off, or the start when that was the end (or nearly). */
    val resumeMs: Long get() = resumeFrom(positionMs, durationMs)

    companion object {
        /** Within the last 5 % (the end screen, credits) counts as finished: it starts over. */
        fun resumeFrom(positionMs: Long, durationMs: Long): Long = when {
            positionMs <= 0 -> 0
            durationMs > 0 && positionMs >= durationMs * 0.95 -> 0
            else -> positionMs
        }
    }
}

/**
 * Where you left off in videos that were streamed, not downloaded (a download keeps its own, in
 * [LocalStore]). Only the [LIMIT] most recent are kept.
 */
class PositionStore(private val file: File) {
    private val _positions = MutableStateFlow(load())
    val positions: StateFlow<Map<String, SavedPosition>> = _positions.asStateFlow()

    operator fun get(id: String): SavedPosition? = _positions.value[id]

    fun save(id: String, positionMs: Long, durationMs: Long) {
        _positions.update { positions ->
            val known = positions[id]
            val saved = SavedPosition(positionMs.coerceAtLeast(0), if (durationMs > 0) durationMs else known?.durationMs ?: 0)
            trim(positions + (id to saved))
        }
        write()
    }

    fun remove(id: String) {
        if (id !in _positions.value) return
        _positions.update { it - id }
        write()
    }

    @Synchronized
    private fun write() {
        val json = JSONObject()
        for ((id, saved) in _positions.value) {
            json.put(id, JSONObject().put("positionMs", saved.positionMs).put("durationMs", saved.durationMs).put("updatedAt", saved.updatedAt))
        }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.toString())
        temp.renameTo(file)
    }

    private fun load(): Map<String, SavedPosition> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val json = JSONObject(file.readText())
            json.keys().asSequence().associateWith { id ->
                val o = json.getJSONObject(id)
                SavedPosition(o.optLong("positionMs"), o.optLong("durationMs"), o.optLong("updatedAt"))
            }
        }.getOrDefault(emptyMap())
    }

    companion object {
        const val LIMIT = 500

        fun trim(positions: Map<String, SavedPosition>): Map<String, SavedPosition> =
            if (positions.size <= LIMIT) positions
            else positions.entries.sortedByDescending { it.value.updatedAt }.take(LIMIT).associate { it.key to it.value }
    }
}
