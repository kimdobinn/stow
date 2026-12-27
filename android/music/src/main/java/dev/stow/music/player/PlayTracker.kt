package dev.stow.music.player

/** Whether a song counts as played (half of it, or a minute and a half) or as skipped (left within its first 20 seconds). */
class PlayTracker(private val clock: () -> Long) {
    enum class Verdict { PLAYED, SKIPPED }

    private var id: String? = null
    private var heardMs = 0L
    private var since: Long? = null
    private var counted = false

    fun start(id: String?, playing: Boolean) {
        this.id = id
        heardMs = 0
        counted = false
        since = if (playing) clock() else null
    }

    fun playing(on: Boolean) {
        since?.let { heardMs += clock() - it }
        since = if (on) clock() else null
    }

    val heard: Long get() = heardMs + (since?.let { clock() - it } ?: 0)

    /** Asked now and then while it plays: true once, when it has been heard for long enough. */
    fun countsNow(durationMs: Long): Boolean {
        if (id == null || counted || heard < enough(durationMs)) return false
        counted = true
        return true
    }

    /** Going to another song: `chosen` when a person did it, not the song ending. */
    fun leave(chosen: Boolean): Verdict? = when {
        id == null || counted -> null
        chosen && heard in 1_000..20_000 -> Verdict.SKIPPED
        else -> null
    }

    private fun enough(durationMs: Long) = if (durationMs > 0) minOf(durationMs / 2, 90_000L) else 90_000L
}
