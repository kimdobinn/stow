package dev.stow.android.player

/**
 * The play order's rules, kept apart from the player so they can be tested. The order is one list
 * of video ids (no repeats): what played before, the video playing, then the queue (videos you
 * added with "Play next" and "Add to queue"), then the rest of the list you started from. Downloaded
 * and streamed videos mix freely; a streamed one is looked up when it comes up.
 */
data class PlayQueue(
    val ids: List<String> = emptyList(),
    /** The videos you queued yourself (shown first in Up next). */
    val queued: Set<String> = emptySet(),
) {
    /** Where the queue you added starts: right after `current`, before the rest of the list. */
    private fun queueEnd(current: Int): Int {
        var at = current + 1
        while (at < ids.size && ids[at] in queued) at++
        return at
    }

    /** `id` plays straight after `current` (moved there if it's already further on). */
    fun playNext(current: String?, id: String): PlayQueue {
        if (id == current) return this
        val rest = ids - id
        val at = rest.indexOf(current) + 1
        return PlayQueue(rest.take(at) + id + rest.drop(at), queued + id)
    }

    /** `id` goes at the end of the queue you added (before the rest of the list), unless it's already queued. */
    fun addToQueue(current: String?, id: String): PlayQueue {
        if (id == current) return this
        if (id in queued && ids.indexOf(id) > ids.indexOf(current)) return this
        val rest = PlayQueue(ids - id, queued)
        val at = rest.ids.indexOf(current).let { if (it < 0) rest.ids.size else rest.queueEnd(it) }
        return PlayQueue(rest.ids.take(at) + id + rest.ids.drop(at), queued + id)
    }

    fun remove(id: String) = PlayQueue(ids - id, queued - id)

    /**
     * Starting `start` from a new list (`context`, which may not hold it): the new list replaces
     * the old one, but videos you queued that haven't played yet stay, right after `start`.
     * Within the same list, it's a jump: nothing changes.
     */
    fun startWith(current: String?, context: List<String>, start: String): PlayQueue {
        val list = context.distinct().let { if (start in it) it else listOf(start) + it }
        if (list == ids) return this
        val at = ids.indexOf(current)
        val pending = ids.drop(at + 1).filter { it in queued && it != start }
        val rest = list - pending.toSet()
        val i = rest.indexOf(start) + 1
        return PlayQueue(rest.take(i) + pending + rest.drop(i), pending.toSet())
    }

    /** The videos after `current` that you queued, in play order (Up next shows these first). */
    fun queuedAfter(current: String?): List<String> {
        val at = ids.indexOf(current)
        if (at < 0) return emptyList()
        return ids.subList(at + 1, queueEnd(at))
    }

    companion object {
        /**
         * The run of videos around `index` that can play without waiting (downloaded, or streamed
         * and already looked up): the player is given these together, so it moves from one to
         * the next at once, from the lock screen too. Stops at the first that needs a lookup.
         */
        fun readyRun(ids: List<String>, index: Int, ready: (String) -> Boolean): IntRange {
            if (index !in ids.indices) return IntRange.EMPTY
            var first = index
            while (first > 0 && ready(ids[first - 1])) first--
            var last = index
            while (last < ids.lastIndex && ready(ids[last + 1])) last++
            return first..last
        }

        /**
         * The streamed video to look up while `index` plays: the first one after it, within
         * [LOOK_AHEAD] places (one further off would be looked up for nothing, its links can
         * expire before it comes up). Null when there's none or it's already looked up.
         */
        fun nextToLookUp(ids: List<String>, index: Int, downloaded: (String) -> Boolean, lookedUp: (String) -> Boolean): String? {
            if (index !in ids.indices) return null
            val next = ids.drop(index + 1).take(LOOK_AHEAD).firstOrNull { !downloaded(it) } ?: return null
            return next.takeUnless(lookedUp)
        }

        /**
         * How to turn the player's list (`have`) into `want` with the fewest changes: keep the
         * first `keep` (the same in both, so what's playing or buffered isn't touched), then put
         * `add` after them in place of the rest.
         */
        fun edit(have: List<String>, want: List<String>): Pair<Int, List<String>> {
            var keep = 0
            while (keep < have.size && keep < want.size && have[keep] == want[keep]) keep++
            return keep to want.drop(keep)
        }

        /** Three places ahead: the next video and a couple of downloads before it. */
        const val LOOK_AHEAD = 3
    }
}
